package it.artlens.mobile.history

import it.artlens.mobile.network.contractJson
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Filters and days of the history. */
class HistoryListTest {
    private val example = contractJson.decodeFromString<HistoryEntryDto>(File("../../contracts/fixtures/history_entry.json").readText())
    private val live = example.copy(mode = "on_site", status = "recognized")
    private val picture = live.copy(mode = "image_only")
    private val maybe = live.copy(status = "uncertain")
    private val maybePicture = picture.copy(status = "uncertain")
    private val all = listOf(live, picture, maybe, maybePicture)

    @Test
    fun `every filter shows its entries`() {
        assertEquals(all, all.filter(HistoryFilter.ALL::accepts))
        assertEquals(listOf(live, maybe), all.filter(HistoryFilter.LIVE::accepts))
        assertEquals(listOf(maybe, maybePicture), all.filter(HistoryFilter.MAYBE::accepts))
    }

    @Test
    fun `a status of a future version is not a confirmation`() = assertEquals(false, live.copy(status = "guessed").confirmed)

    @Test
    fun `the days are the ones of the user and keep the order`() {
        val items = listOf("2026-12-30T10:00:00Z", "2026-12-29T23:30:00Z", "2026-12-29T22:30:00Z", "2026-12-24T12:00:00Z").map(::item)
        assertEquals(
            listOf(LocalDate.of(2026, 12, 30) to items.take(2), LocalDate.of(2026, 12, 29) to items.slice(2..2), LocalDate.of(2026, 12, 24) to items.takeLast(1)),
            items.byDay(ZoneId.of("Europe/Rome")).toList(),
        )
        assertEquals(listOf(1, 2, 1), items.byDay(ZoneId.of("UTC")).values.map { it.size })
    }

    @Test
    fun `an empty history has no days`() = assertEquals(0, emptyList<HistoryItem>().byDay(ZoneId.of("UTC")).size)

    private fun item(time: String) =
        HistoryItem(time, Instant.parse(time), live, mock = false, simulatedPosition = false, HistoryState.SENT)
}
