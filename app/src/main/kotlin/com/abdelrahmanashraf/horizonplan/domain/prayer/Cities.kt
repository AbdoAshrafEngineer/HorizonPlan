package com.abdelrahmanashraf.horizonplan.domain.prayer

import kotlin.math.cos
import kotlin.math.sqrt

data class City(
    val id: String,
    val nameEn: String,
    val nameAr: String,
    val latitude: Double,
    val longitude: Double,
    val zoneId: String,
    val countryCode: String,
) {
    fun toLocation() = PrayerLocation(id, latitude, longitude, zoneId, countryCode)
}

/** Offline city list (Egypt, Gulf and nearby). Coordinates are city centres. */
object Cities {
    const val MY_LOCATION_ID = "my_location"

    val all: List<City> = listOf(
        // Egypt
        City("cairo", "Cairo", "القاهرة", 30.0444, 31.2357, "Africa/Cairo", "EG"),
        City("giza", "Giza", "الجيزة", 30.0131, 31.2089, "Africa/Cairo", "EG"),
        City("new_cairo", "New Cairo", "القاهرة الجديدة", 30.0300, 31.4700, "Africa/Cairo", "EG"),
        City("sixth_october", "6th of October", "السادس من أكتوبر", 29.9381, 30.9136, "Africa/Cairo", "EG"),
        City("alexandria", "Alexandria", "الإسكندرية", 31.2001, 29.9187, "Africa/Cairo", "EG"),
        City("mansoura", "Mansoura", "المنصورة", 31.0409, 31.3785, "Africa/Cairo", "EG"),
        City("tanta", "Tanta", "طنطا", 30.7865, 31.0004, "Africa/Cairo", "EG"),
        City("zagazig", "Zagazig", "الزقازيق", 30.5877, 31.5020, "Africa/Cairo", "EG"),
        City("port_said", "Port Said", "بورسعيد", 31.2653, 32.3019, "Africa/Cairo", "EG"),
        City("ismailia", "Ismailia", "الإسماعيلية", 30.5965, 32.2715, "Africa/Cairo", "EG"),
        City("suez", "Suez", "السويس", 29.9668, 32.5498, "Africa/Cairo", "EG"),
        City("damietta", "Damietta", "دمياط", 31.4165, 31.8133, "Africa/Cairo", "EG"),
        City("faiyum", "Faiyum", "الفيوم", 29.3084, 30.8428, "Africa/Cairo", "EG"),
        City("beni_suef", "Beni Suef", "بني سويف", 29.0661, 31.0994, "Africa/Cairo", "EG"),
        City("minya", "Minya", "المنيا", 28.1099, 30.7503, "Africa/Cairo", "EG"),
        City("asyut", "Asyut", "أسيوط", 27.1783, 31.1859, "Africa/Cairo", "EG"),
        City("sohag", "Sohag", "سوهاج", 26.5591, 31.6957, "Africa/Cairo", "EG"),
        City("qena", "Qena", "قنا", 26.1551, 32.7160, "Africa/Cairo", "EG"),
        City("luxor", "Luxor", "الأقصر", 25.6872, 32.6396, "Africa/Cairo", "EG"),
        City("aswan", "Aswan", "أسوان", 24.0889, 32.8998, "Africa/Cairo", "EG"),
        City("hurghada", "Hurghada", "الغردقة", 27.2579, 33.8116, "Africa/Cairo", "EG"),
        City("sharm", "Sharm El Sheikh", "شرم الشيخ", 27.9158, 34.3300, "Africa/Cairo", "EG"),
        City("marsa_matruh", "Marsa Matruh", "مرسى مطروح", 31.3543, 27.2373, "Africa/Cairo", "EG"),
        // Saudi Arabia
        City("riyadh", "Riyadh", "الرياض", 24.7136, 46.6753, "Asia/Riyadh", "SA"),
        City("jeddah", "Jeddah", "جدة", 21.4858, 39.1925, "Asia/Riyadh", "SA"),
        City("makkah", "Makkah", "مكة المكرمة", 21.3891, 39.8579, "Asia/Riyadh", "SA"),
        City("madinah", "Madinah", "المدينة المنورة", 24.5247, 39.5692, "Asia/Riyadh", "SA"),
        City("dammam", "Dammam", "الدمام", 26.4207, 50.0888, "Asia/Riyadh", "SA"),
        City("khobar", "Al Khobar", "الخبر", 26.2172, 50.1971, "Asia/Riyadh", "SA"),
        City("taif", "Taif", "الطائف", 21.2854, 40.4241, "Asia/Riyadh", "SA"),
        City("tabuk", "Tabuk", "تبوك", 28.3835, 36.5662, "Asia/Riyadh", "SA"),
        City("abha", "Abha", "أبها", 18.2164, 42.5053, "Asia/Riyadh", "SA"),
        City("buraidah", "Buraidah", "بريدة", 26.3592, 43.9818, "Asia/Riyadh", "SA"),
        City("hail", "Hail", "حائل", 27.5114, 41.7208, "Asia/Riyadh", "SA"),
        City("jazan", "Jazan", "جازان", 16.8892, 42.5511, "Asia/Riyadh", "SA"),
        City("najran", "Najran", "نجران", 17.5656, 44.2289, "Asia/Riyadh", "SA"),
        // Gulf and nearby
        City("dubai", "Dubai", "دبي", 25.2048, 55.2708, "Asia/Dubai", "AE"),
        City("abu_dhabi", "Abu Dhabi", "أبوظبي", 24.4539, 54.3773, "Asia/Dubai", "AE"),
        City("sharjah", "Sharjah", "الشارقة", 25.3463, 55.4209, "Asia/Dubai", "AE"),
        City("kuwait", "Kuwait City", "مدينة الكويت", 29.3759, 47.9774, "Asia/Kuwait", "KW"),
        City("doha", "Doha", "الدوحة", 25.2854, 51.5310, "Asia/Qatar", "QA"),
        City("manama", "Manama", "المنامة", 26.2285, 50.5860, "Asia/Bahrain", "BH"),
        City("muscat", "Muscat", "مسقط", 23.5880, 58.3829, "Asia/Muscat", "OM"),
        City("amman", "Amman", "عمّان", 31.9454, 35.9284, "Asia/Amman", "JO"),
        City("khartoum", "Khartoum", "الخرطوم", 15.5007, 32.5599, "Africa/Khartoum", "SD"),
    )

    fun byId(id: String): City? = all.firstOrNull { it.id == id }

    /** Nearest known city (for the country / method when using GPS). */
    fun nearest(latitude: Double, longitude: Double): City = all.minBy { c ->
        val dLat = c.latitude - latitude
        val dLng = (c.longitude - longitude) * cos(Math.toRadians(latitude))
        sqrt(dLat * dLat + dLng * dLng)
    }
}
