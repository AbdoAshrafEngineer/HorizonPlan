package com.abdelrahmanashraf.horizonplan.data.local

import androidx.room.TypeConverter
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import org.json.JSONArray
import org.json.JSONObject

/** Enums are stored by name (stable across reordering); diagnostics lists as JSON (org.json, no codegen). */
class Converters {

    @TypeConverter fun categoryToString(value: Category): String = value.name
    @TypeConverter fun stringToCategory(value: String): Category =
        Category.entries.firstOrNull { it.name == value } ?: Category.ADMIN

    @TypeConverter fun anchorKindToString(value: AnchorKind): String = value.name
    @TypeConverter fun stringToAnchorKind(value: String): AnchorKind =
        AnchorKind.entries.firstOrNull { it.name == value } ?: AnchorKind.OTHER

    @TypeConverter fun blockTypeToString(value: BlockType): String = value.name
    @TypeConverter fun stringToBlockType(value: String): BlockType =
        BlockType.entries.firstOrNull { it.name == value } ?: BlockType.TASK

    @TypeConverter fun blockStatusToString(value: BlockStatus): String = value.name
    @TypeConverter fun stringToBlockStatus(value: String): BlockStatus =
        BlockStatus.entries.firstOrNull { it.name == value } ?: BlockStatus.PLANNED

    @TypeConverter fun deferredToJson(value: List<DeferredItemDto>): String = JSONArray().apply {
        value.forEach { d ->
            put(JSONObject().put("title", d.title).put("minutes", d.minutes).put("priority", d.priority).put("status", d.status).put("reason", d.reason))
        }
    }.toString()

    @TypeConverter fun jsonToDeferred(value: String): List<DeferredItemDto> = runCatching {
        val array = JSONArray(value)
        List(array.length()) { i ->
            val o = array.getJSONObject(i)
            DeferredItemDto(o.getString("title"), o.getInt("minutes"), o.getInt("priority"), o.getString("status"), o.getInt("reason"))
        }
    }.getOrDefault(emptyList())
}
