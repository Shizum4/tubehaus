package app.tubehaus.data

import app.tubehaus.engine.Sys
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
internal data class PeerLibraryEntry(val changedAt: Long, val value: JsonElement = JsonNull)

internal typealias PeerLibrary = Map<String, Map<String, PeerLibraryEntry>>

private val mapFields = setOf("subs", "pos", "playlists")
private val listKeys = mapOf("hist" to "id", "wl" to "id", "likes" to "id", "dislikes" to "", "groups" to "name")
private val fields = mapFields + listKeys.keys

private fun Library.peerValues(): Map<String, Map<String, JsonElement>> {
    val json = storeJson.encodeToJsonElement(Library.serializer(), this).jsonObject
    return fields.associateWith { field ->
        when (val value = json[field]) {
            is JsonObject -> value
            is JsonArray -> {
                val key = listKeys.getValue(field)
                value.associateBy { if (key.isEmpty()) it.jsonPrimitive.content else it.jsonObject.getValue(key).jsonPrimitive.content }
            }
            else -> emptyMap()
        }
    }
}

internal fun PeerLibrary.capture(library: Library): PeerLibrary = library.peerValues().mapValues { (field, values) ->
    val before = this[field].orEmpty()
    (before.keys + values.keys).associateWith { key ->
        val value = values[key] ?: JsonNull
        val previous = before[key]
        if (previous?.value == value) previous
        else PeerLibraryEntry(
            if (field !in this) initialTimestamp(field, value)
            else maxOf(Sys.nowMs(), (previous?.changedAt ?: 0).coerceAtMost(Long.MAX_VALUE - 1) + 1),
            value,
        )
    }
}

private fun initialTimestamp(field: String, value: JsonElement): Long {
    val seconds = when (value) {
        is JsonObject -> value[if (field == "playlists") "updated" else "at"]?.jsonPrimitive?.content?.toLongOrNull()
        is JsonArray -> if (field == "pos") value.getOrNull(2)?.jsonPrimitive?.content?.toLongOrNull() else null
        else -> null
    }
    return seconds?.takeIf { it in 1..(Sys.nowMs() / 1_000) }?.times(1_000) ?: 0
}

internal fun PeerLibrary.merge(other: PeerLibrary): PeerLibrary = fields.associateWith { field ->
    val left = this[field].orEmpty()
    val right = other[field].orEmpty()
    (left.keys + right.keys).associateWith { key ->
        val a = left[key]
        val b = right[key]
        when {
            a == null -> checkNotNull(b)
            b == null -> a
            a.changedAt != b.changedAt -> if (a.changedAt > b.changedAt) a else b
            a.value == JsonNull -> a
            b.value == JsonNull -> b
            else -> if (a.value.toString() >= b.value.toString()) a else b
        }
    }
}

internal fun PeerLibrary.toLibrary(current: Library): Library {
    val json = JsonObject(fields.associateWith { field ->
        val entries = get(field).orEmpty().filterValues { it.value != JsonNull }
        if (field in mapFields) JsonObject(entries.mapValues { it.value.value })
        else JsonArray(entries.entries.sortedWith(
            compareByDescending<Map.Entry<String, PeerLibraryEntry>> {
                it.value.value.let { value ->
                    ((value as? JsonObject)?.get("at")?.jsonPrimitive?.content?.toLongOrNull() ?: it.value.changedAt)
                }
            }.thenBy { it.key },
        ).map { it.value.value })
    })
    return storeJson.decodeFromJsonElement(Library.serializer(), json).copy(profile = current.profile)
}
