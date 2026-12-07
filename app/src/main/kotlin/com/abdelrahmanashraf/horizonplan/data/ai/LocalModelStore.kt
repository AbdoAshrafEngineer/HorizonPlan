package com.abdelrahmanashraf.horizonplan.data.ai

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

/** Where the optional on-device model lives and how it gets there. */
sealed interface ModelState {
    data object Missing : ModelState
    /** [unpacking] = copying the model that ships inside the app (no internet). */
    data class Downloading(val percent: Int, val unpacking: Boolean = false) : ModelState
    data class Ready(val enabled: Boolean, val builtIn: Boolean = false) : ModelState
    data object Failed : ModelState
}

@Singleton
class LocalModelStore @Inject constructor(@ApplicationContext private val context: Context) {

    private val dir: File get() = File(context.filesDir, "models")

    /** The installed model: whatever .litertlm is in the folder (downloaded or imported), else the download target. */
    val file: File get() = dir.listFiles { f -> f.name.endsWith(".litertlm") && f.length() >= MIN_BYTES }?.maxByOrNull { it.lastModified() }
        ?: File(dir, MODEL_FILE)
    private val prefs = context.getSharedPreferences("ai", Context.MODE_PRIVATE)
    private val enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, true))
    private val changed = MutableStateFlow(0)
    private val failed = MutableStateFlow(false)

    fun installed(): Boolean = file.exists() && file.length() >= MIN_BYTES

    /** True when this APK carries the model in its assets (the published build does). */
    fun bundled(): Boolean = runCatching { context.assets.list("models")?.contains(MODEL_FILE) == true }.getOrDefault(false)

    /** On app start: unpack the built-in model once, in the background. Nothing to tap. */
    fun prepare() {
        if (!installed() && bundled()) download()
    }
    fun isEnabled(): Boolean = enabled.value

    val state: Flow<ModelState> = combine(
        changed, enabled, failed, WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(WORK),
    ) { _, on, bad, infos ->
        val work = infos.firstOrNull()
        when {
            work?.state == WorkInfo.State.RUNNING || work?.state == WorkInfo.State.ENQUEUED ->
                ModelState.Downloading(work.progress.getInt(KEY_PROGRESS, 0), unpacking = bundled())
            installed() -> ModelState.Ready(on, builtIn = bundled())
            bad || work?.state == WorkInfo.State.FAILED -> ModelState.Failed
            else -> ModelState.Missing
        }
    }

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, on).apply()
        enabled.value = on
    }

    fun download() {
        failed.value = false
        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresStorageNotLow(true).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, request)
    }

    fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }

    fun delete() {
        cancel()
        dir.listFiles()?.forEach { it.delete() }
        changed.value++
    }

    /** Copies a .litertlm the user picked (e.g. downloaded on a PC). False when it is not a model file. */
    suspend fun import(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val (name, size) = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0).orEmpty() to c.getLong(1) else "" to 0L
        } ?: ("" to 0L)
        if (!name.endsWith(".litertlm", ignoreCase = true) || (size in 1 until MIN_BYTES)) {
            failed.value = true
            return@withContext false
        }
        val part = partFile()
        part.parentFile?.mkdirs()
        val ok = runCatching {
            resolver.openInputStream(uri)!!.use { input -> part.outputStream().use { input.copyTo(it, 1 shl 16) } }
            val target = File(dir, name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
            dir.listFiles()?.filter { it.name.endsWith(".litertlm") }?.forEach { it.delete() }   // one model at a time
            part.length() >= MIN_BYTES && part.renameTo(target)
        }.getOrDefault(false)
        if (!ok) part.delete()
        failed.value = !ok
        changed.value++
        ok
    }

    internal fun partFile() = File(dir, "$MODEL_FILE.part")
    internal fun target() = File(dir, MODEL_FILE)
    internal fun finished() { changed.value++ }

    companion object {
        /** LFM2.5 350M fine-tuned on HorizonPlan sentences (ml/finetune.py), published by the training workflow. */
        const val MODEL_FILE = "HorizonPlan-understand-350M.litertlm"
        const val MODEL_URL = "https://github.com/AbdoAshrafEngineer/HorizonPlan/releases/download/ai-model/$MODEL_FILE"
        /** Same file, copied to this repo's release by the "AI model mirror" workflow; used when Hugging Face fails. */
        const val MIRROR_URL = "https://github.com/AbdoAshrafEngineer/HorizonPlan/releases/download/ai-model/$MODEL_FILE"
        const val MIN_BYTES = 100L * 1024 * 1024
        const val WORK = "ai_model_download"
        const val KEY_PROGRESS = "p"
        private const val KEY_ENABLED = "enabled"
    }
}

/** Resumable download: a stopped or failed run picks up where it left off (HTTP Range). */
class ModelDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val store = dagger.hilt.android.EntryPointAccessors.fromApplication(applicationContext, AiEntryPoint::class.java).store()
        val part = store.partFile()
        part.parentFile?.mkdirs()
        if (store.bundled()) return@withContext unpack(store, part)
        try {
            var have = if (part.exists()) part.length() else 0L
            // Hugging Face first; on odd attempts (after a failure) the GitHub copy.
            val source = if (runAttemptCount % 2 == 0) LocalModelStore.MODEL_URL else LocalModelStore.MIRROR_URL
            val conn = (URL(source).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                if (have > 0) setRequestProperty("Range", "bytes=$have-")
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_OK) have = 0L // server ignored Range: start over
            else if (code != HttpURLConnection.HTTP_PARTIAL) return@withContext if (runAttemptCount < 6) Result.retry() else Result.failure()
            val total = have + conn.contentLengthLong.coerceAtLeast(0)
            conn.inputStream.use { input ->
                java.io.FileOutputStream(part, have > 0).use { out ->
                    val buf = ByteArray(1 shl 16)
                    var done = have
                    var lastPct = -1
                    while (true) {
                        if (isStopped) return@withContext Result.retry()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val pct = if (total > 0) (done * 100 / total).toInt() else 0
                        if (pct != lastPct) { setProgress(workDataOf(LocalModelStore.KEY_PROGRESS to pct)); lastPct = pct }
                    }
                }
            }
            if (part.length() < LocalModelStore.MIN_BYTES || (total > 0 && part.length() != total)) {
                part.delete()
                return@withContext Result.failure()
            }
            if (!verify(part)) {
                part.delete()
                return@withContext Result.failure()
            }
            if (!part.renameTo(store.target())) return@withContext Result.failure()
            store.finished()
            Result.success()
        } catch (e: java.io.IOException) {
            if (runAttemptCount < 20) Result.retry() else Result.failure()
        }
    }

    /** Copies the model that ships inside the APK; no network. */
    private suspend fun unpack(store: LocalModelStore, part: File): Result = try {
        val path = "models/${LocalModelStore.MODEL_FILE}"
        val total = runCatching { applicationContext.assets.openFd(path).use { it.length } }.getOrDefault(0L)
        applicationContext.assets.open(path).use { input ->
            part.outputStream().use { out ->
                val buf = ByteArray(1 shl 20)
                var done = 0L
                var lastPct = -1
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    val pct = if (total > 0) (done * 100 / total).toInt() else 0
                    if (pct != lastPct) { setProgress(workDataOf(LocalModelStore.KEY_PROGRESS to pct)); lastPct = pct }
                }
            }
        }
        if (part.length() >= LocalModelStore.MIN_BYTES && part.renameTo(store.target())) {
            store.finished()
            Result.success()
        } else {
            part.delete()
            Result.retry()
        }
    } catch (e: java.io.IOException) {
        part.delete()
        Result.retry()
    }

    /** Checks the published SHA-256 when the release has one. */
    private fun verify(f: File): Boolean {
        val expected = runCatching {
            URL(LocalModelStore.MIRROR_URL + ".sha256").openStream().bufferedReader().use { it.readText() }.trim().split(Regex("\\s+")).first()
        }.getOrNull()?.takeIf { it.length == 64 } ?: return true
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }.equals(expected, ignoreCase = true)
    }
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface AiEntryPoint {
    fun store(): LocalModelStore
}
