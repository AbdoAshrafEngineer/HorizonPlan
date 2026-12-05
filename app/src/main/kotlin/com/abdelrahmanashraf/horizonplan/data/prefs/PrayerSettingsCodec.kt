package com.abdelrahmanashraf.horizonplan.data.prefs

import com.abdelrahmanashraf.horizonplan.domain.prayer.CalcMethod
import com.abdelrahmanashraf.horizonplan.domain.prayer.Prayer
import com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerLocation
import com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerSettings
import org.json.JSONArray
import org.json.JSONObject

/** JSON (org.json, no code generation) for the prayer settings stored in DataStore. */
object PrayerSettingsCodec {

    fun encode(s: PrayerSettings): String = JSONObject().apply {
        put("enabled", s.enabled)
        s.location?.let { l ->
            put("location", JSONObject().put("name", l.name).put("lat", l.latitude).put("lng", l.longitude).put("zone", l.zoneId).put("country", l.countryCode))
        }
        put("method", s.method.name)
        put("hanafi", s.hanafiAsr)
        put("prayers", JSONArray(s.enabledPrayers.map { it.name }))
        put("prayerMinutes", s.prayerMinutes)
        put("jumuahEnabled", s.jumuahEnabled)
        put("jumuahMinutes", s.jumuahMinutes)
        put("before", s.beforeMinutes)
        put("after", s.afterMinutes)
        put("offsets", JSONObject().apply { s.offsets.forEach { (k, v) -> put(k.name, v) } })
        put("suhoor", s.suhoorEnabled).put("suhoorMinutes", s.suhoorMinutes)
        put("iftar", s.iftarEnabled).put("iftarMinutes", s.iftarMinutes)
        put("taraweeh", s.taraweehEnabled).put("taraweehMinutes", s.taraweehMinutes)
        put("ramadanEnabled", s.ramadanEnabled).put("ramadanLowerCap", s.ramadanLowerCap).put("ramadanCapPercent", s.ramadanCapPercent)
    }.toString()

    fun decode(json: String): PrayerSettings = runCatching {
        val o = JSONObject(json)
        val d = PrayerSettings()
        val loc = o.optJSONObject("location")?.let {
            PrayerLocation(it.getString("name"), it.getDouble("lat"), it.getDouble("lng"), it.getString("zone"), it.optString("country"))
        }
        val prayers = o.optJSONArray("prayers")?.let { arr ->
            (0 until arr.length()).mapNotNull { i -> runCatching { Prayer.valueOf(arr.getString(i)) }.getOrNull() }.toSet()
        } ?: d.enabledPrayers
        val offsets = o.optJSONObject("offsets")?.let { obj ->
            Prayer.entries.filter { obj.has(it.name) }.associateWith { obj.getInt(it.name) }
        } ?: emptyMap()
        PrayerSettings(
            enabled = o.optBoolean("enabled", d.enabled),
            location = loc,
            method = runCatching { CalcMethod.valueOf(o.getString("method")) }.getOrDefault(d.method),
            hanafiAsr = o.optBoolean("hanafi", d.hanafiAsr),
            enabledPrayers = prayers,
            prayerMinutes = o.optInt("prayerMinutes", d.prayerMinutes),
            jumuahEnabled = o.optBoolean("jumuahEnabled", d.jumuahEnabled),
            jumuahMinutes = o.optInt("jumuahMinutes", d.jumuahMinutes),
            beforeMinutes = o.optInt("before", d.beforeMinutes),
            afterMinutes = o.optInt("after", d.afterMinutes),
            offsets = offsets,
            suhoorEnabled = o.optBoolean("suhoor", d.suhoorEnabled),
            suhoorMinutes = o.optInt("suhoorMinutes", d.suhoorMinutes),
            iftarEnabled = o.optBoolean("iftar", d.iftarEnabled),
            iftarMinutes = o.optInt("iftarMinutes", d.iftarMinutes),
            taraweehEnabled = o.optBoolean("taraweeh", d.taraweehEnabled),
            taraweehMinutes = o.optInt("taraweehMinutes", d.taraweehMinutes),
            ramadanEnabled = o.optBoolean("ramadanEnabled", d.ramadanEnabled),
            ramadanLowerCap = o.optBoolean("ramadanLowerCap", d.ramadanLowerCap),
            ramadanCapPercent = o.optInt("ramadanCapPercent", d.ramadanCapPercent),
        )
    }.getOrDefault(PrayerSettings())
}
