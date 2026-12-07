package com.abdelrahmanashraf.horizonplan.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import com.abdelrahmanashraf.horizonplan.data.local.AnchorDao
import com.abdelrahmanashraf.horizonplan.data.local.HorizonDatabase
import com.abdelrahmanashraf.horizonplan.data.local.LearningDao
import com.abdelrahmanashraf.horizonplan.data.local.ScheduleDao
import com.abdelrahmanashraf.horizonplan.data.local.TaskDao
import com.abdelrahmanashraf.horizonplan.data.prefs.DataStoreSettingsRepository
import com.abdelrahmanashraf.horizonplan.data.repository.RoomAnchorRepository
import com.abdelrahmanashraf.horizonplan.data.repository.RoomLearningRepository
import com.abdelrahmanashraf.horizonplan.data.repository.RoomScheduleRepository
import com.abdelrahmanashraf.horizonplan.data.repository.RoomTaskRepository
import com.abdelrahmanashraf.horizonplan.data.solver.NativeSchedulerBridge
import com.abdelrahmanashraf.horizonplan.data.time.SystemTimeProvider
import com.abdelrahmanashraf.horizonplan.domain.engine.SchedulerEngine
import com.abdelrahmanashraf.horizonplan.domain.planning.PlanningCoordinator
import com.abdelrahmanashraf.horizonplan.domain.repository.AnchorRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.LearningRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.ScheduleRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.SettingsRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TaskRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TimeProvider
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

@Qualifier @Retention(AnnotationRetention.BINARY) annotation class IoDispatcher
@Qualifier @Retention(AnnotationRetention.BINARY) annotation class DefaultDispatcher

@Module
@InstallIn(SingletonComponent::class)
object DispatchersModule {
    @Provides @IoDispatcher fun ioDispatcher(): CoroutineDispatcher = Dispatchers.IO
    @Provides @DefaultDispatcher fun defaultDispatcher(): CoroutineDispatcher = Dispatchers.Default
}

@Module
@InstallIn(SingletonComponent::class)
object StorageModule {
    @Provides @Singleton
    fun database(@ApplicationContext context: Context): HorizonDatabase =
        Room.databaseBuilder(context, HorizonDatabase::class.java, HorizonDatabase.NAME)
            .addMigrations(com.abdelrahmanashraf.horizonplan.data.local.MIGRATION_1_2, com.abdelrahmanashraf.horizonplan.data.local.MIGRATION_2_3, com.abdelrahmanashraf.horizonplan.data.local.MIGRATION_3_4)
            .build()

    @Provides fun taskDao(db: HorizonDatabase): TaskDao = db.taskDao()
    @Provides fun anchorDao(db: HorizonDatabase): AnchorDao = db.anchorDao()
    @Provides fun learningDao(db: HorizonDatabase): LearningDao = db.learningDao()
    @Provides fun scheduleDao(db: HorizonDatabase): ScheduleDao = db.scheduleDao()
    @Provides fun phoneUsageDao(db: HorizonDatabase): com.abdelrahmanashraf.horizonplan.data.local.PhoneUsageDao = db.phoneUsageDao()

    @Provides @Singleton
    fun preferences(@ApplicationContext context: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("horizon_settings") }
}

@Module
@InstallIn(SingletonComponent::class)
object PlanningModule {
    @Provides @Singleton
    fun coordinator(engine: SchedulerEngine, time: TimeProvider): PlanningCoordinator =
        PlanningCoordinator(engine) { time.millis() }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {
    @Binds abstract fun engine(impl: NativeSchedulerBridge): SchedulerEngine
    @Binds abstract fun time(impl: SystemTimeProvider): TimeProvider
    @Binds abstract fun settings(impl: DataStoreSettingsRepository): SettingsRepository
    @Binds abstract fun tasks(impl: RoomTaskRepository): TaskRepository
    @Binds abstract fun learning(impl: RoomLearningRepository): LearningRepository
    @Binds abstract fun anchors(impl: RoomAnchorRepository): AnchorRepository
    @Binds abstract fun schedule(impl: RoomScheduleRepository): ScheduleRepository
    @Binds abstract fun corrections(impl: com.abdelrahmanashraf.horizonplan.data.ai.FileCorrectionLog): com.abdelrahmanashraf.horizonplan.domain.voice.CorrectionLog
    @Binds abstract fun typeGuesser(impl: com.abdelrahmanashraf.horizonplan.data.ai.AssetTypeGuesser): com.abdelrahmanashraf.horizonplan.domain.voice.TypeGuesser
    @Binds abstract fun voiceAi(impl: com.abdelrahmanashraf.horizonplan.data.ai.LocalVoiceAi): com.abdelrahmanashraf.horizonplan.domain.voice.VoiceAi
    @Binds abstract fun voice(impl: com.abdelrahmanashraf.horizonplan.data.voice.DataStoreVoiceRepository): com.abdelrahmanashraf.horizonplan.domain.voice.VoiceRepository
    @Binds abstract fun phone(impl: com.abdelrahmanashraf.horizonplan.data.phone.RoomPhoneUsageRepository): com.abdelrahmanashraf.horizonplan.domain.repository.PhoneUsageRepository
}
