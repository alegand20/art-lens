package it.artlens.mobile.measure

import java.util.Locale

/** One line for every photo of every session, with empty cells for what is not known. The edge and the cloud are joined with `request_id`. */
fun List<MeasureSession>.toCsv(): String = buildString {
    appendLine(COLUMNS.joinToString(",") { it.first })
    for (session in this@toCsv) for (row in session.rows) {
        appendLine(COLUMNS.joinToString(",") { (_, value) -> cell(value(session, row)) })
    }
}

private val COLUMNS: List<Pair<String, (MeasureSession, MeasureRow) -> Any?>> = listOf(
    "session_id" to { s, _ -> s.start.id },
    "configuration" to { s, _ -> s.start.configuration.label },
    "dataset_version" to { s, _ -> s.start.datasetVersion },
    "mock" to { s, _ -> s.start.mock },
    "sample_id" to { _, r -> r.sampleId },
    "request_id" to { _, r -> r.requestId },
    "started_at" to { _, r -> r.startedAt },
    "mode" to { _, r -> r.mode },
    "status" to { _, r -> r.status },
    "artwork_id" to { _, r -> r.artworkId },
    "artwork_name" to { _, r -> r.artworkName },
    "resolved_by" to { _, r -> r.resolvedBy },
    "error" to { _, r -> r.error },
    "attempts" to { _, r -> r.attempts },
    "recovered" to { _, r -> r.recovered },
    "redone_after" to { s, r -> s.replaced.filter { it.sampleId == r.sampleId }.joinToString("; ") { it.error ?: it.status } },
    "phone_outcome" to { _, r -> r.phoneOutcome },
    "phone_best_id" to { _, r -> r.phoneBestId },
    "phone_best_similarity" to { _, r -> r.phoneBestSimilarity },
    "phone_second_similarity" to { _, r -> r.phoneSecondSimilarity },
    "quality_problem" to { _, r -> r.qualityProblem },
    "total_ms" to { _, r -> r.totalMs },
    "open_ms" to { _, r -> r.openMs },
    "embed_ms" to { _, r -> r.embedMs },
    "compare_ms" to { _, r -> r.compareMs },
    "search_ms" to { _, r -> r.searchMs },
    "edge_ms" to { _, r -> r.edgeMs },
    "cloud_ms" to { _, r -> r.cloudMs },
    "polls" to { _, r -> r.traffic?.polls },
    "edge_up_bytes" to { _, r -> r.traffic?.edgeUp },
    "edge_down_bytes" to { _, r -> r.traffic?.edgeDown },
    "cloud_up_bytes" to { _, r -> r.traffic?.cloudUp },
    "cloud_down_bytes" to { _, r -> r.traffic?.cloudDown },
    "node_id" to { s, _ -> s.start.nodeId },
    "catalog_version" to { _, r -> r.catalogVersion },
    "catalog_version_start" to { s, _ -> s.start.catalogVersion },
    "catalog_version_end" to { s, _ -> s.closed?.catalogVersion },
    "catalog_ms" to { _, r -> r.catalogMs },
    "catalog_bytes" to { _, r -> r.catalogBytes },
    "network" to { _, r -> r.network },
    "device" to { s, _ -> s.start.device },
    "app_version" to { s, _ -> s.start.appVersion },
)

private fun cell(value: Any?): String {
    val text = when (value) {
        null -> ""
        is Float, is Double -> "%.3f".format(Locale.ROOT, value)
        else -> value.toString()
    }
    return if (text.any { it in ",\"\r\n" }) "\"" + text.replace("\"", "\"\"") + "\"" else text
}

/** Rows of a CSV with commas, where a cell between quotes may contain commas, quotes and new lines. */
fun parseCsv(text: String): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val cell = StringBuilder()
    var quoted = false
    var i = 0
    fun endCell() {
        row += cell.toString()
        cell.clear()
    }
    fun endRow() {
        endCell()
        if (row != listOf("")) rows += row
        row = mutableListOf()
    }
    while (i < text.length) {
        val c = text[i]
        when {
            quoted && c == '"' && text.getOrNull(i + 1) == '"' -> {
                cell.append('"')
                i++
            }
            c == '"' -> quoted = !quoted
            quoted -> cell.append(c)
            c == ',' -> endCell()
            c == '\n' -> endRow()
            c != '\r' -> cell.append(c)
        }
        i++
    }
    endRow()
    return rows
}
