package app.tubehaus.engine

import kotlinx.serialization.json.JsonElement

data class Heat(val points: List<Float> = emptyList(), val spanMs: Long = 0, val peakMs: Long? = null)

fun heatOf(next: JsonElement?): Heat {
    for (m in next.at("frameworkUpdates.entityBatchUpdate.mutations").arr) {
        val ml = m.at("payload.macroMarkersListEntity.markersList") ?: continue
        if (ml.at("markerType").str != "MARKER_TYPE_HEATMAP") continue
        var end = 0L
        val pts = ml.at("markers").arr.take(400).map { mk ->
            val s = mk.at("startMillis").long ?: 0
            val d = mk.at("durationMillis").long ?: 0
            end = maxOf(end, s + d)
            (mk.at("intensityScoreNormalized").str?.toFloatOrNull() ?: 0f).coerceIn(0f, 1f)
        }
        val peak = ml.at("markersDecoration.timedMarkerDecorations.0.decorationTimeMillis").long
        if (pts.size >= 10 && end > 0) return Heat(pts, end, peak)
    }
    return Heat()
}
