package com.abdelrahmanashraf.horizonplan.data.local

import androidx.room.TypeConverter
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Enums are stored by name (stable across reordering); diagnostics lists as JSON. */
class Converters {
    private val json = Json { ignoreUnknownKeys = true }
    private val deferredSerializer = ListSerializer(DeferredItemDto.serializer())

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

    @TypeConverter fun deferredToJson(value: List<DeferredItemDto>): String = json.encodeToString(deferredSerializer, value)
    @TypeConverter fun jsonToDeferred(value: String): List<DeferredItemDto> =
        runCatching { json.decodeFromString(deferredSerializer, value) }.getOrDefault(emptyList())
}
