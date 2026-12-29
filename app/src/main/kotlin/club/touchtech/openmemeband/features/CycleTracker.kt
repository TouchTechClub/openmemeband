package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.cycle.CycleSettings
import club.touchtech.openmemeband.protocol.cycle.Period
import club.touchtech.openmemeband.protocol.features.CycleMerge
import club.touchtech.openmemeband.protocol.features.CycleReminders
import club.touchtech.openmemeband.protocol.features.CycleSync
import club.touchtech.openmemeband.protocol.features.Incoming
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Everything the cycle screen keeps. Off by default. [modified] is when the logged periods last
 * changed (Unix seconds), used to decide whether the band's or the phone's history is newer.
 */
data class CycleData(
    val enabled: Boolean = false,
    val periods: List<Period> = emptyList(),
    val settings: CycleSettings = CycleSettings(),
    val bandReminders: Boolean = false,
    val modified: Long = 0L,
) {
    // Dates and lengths stay out of logs.
    override fun toString(): String = "CycleData(enabled=$enabled, periods=${periods.size})"
}

/** How the band was last filled on this connection. */
enum class CycleBandStatus { NOT_SENT, READING, SENT_HISTORY, SENT_TABLE, TOOK_BAND }

/**
 * Cycle tracking: logged here, kept in a private file, and sent to the band's Cycles app when
 * switched on (spec-sos-todo-cycle.md §3). Nothing goes to the band while it's off. Bands that keep
 * their own history are read first and merged; others get a day-by-day table.
 * Logs on/off, counts and status codes only.
 *
 * [allowed] is false when the saved profile says male: then nothing is sent at all, and the
 * logged data stays on the phone untouched.
 */
class CycleTracker(
    context: Context,
    private val connection: BandLink,
    private val scope: CoroutineScope,
    private val allowed: () -> Boolean,
) {
    private val file = File(context.filesDir, "cycle.json")

    private val _data = MutableStateFlow(load())
    val data: StateFlow<CycleData> = _data.asStateFlow()

    private val _status = MutableStateFlow(CycleBandStatus.NOT_SENT)
    val status: StateFlow<CycleBandStatus> = _status.asStateFlow()

    /** Null until known on this connection: true when the band answered 8/20 (keeps its own history). */
    private var keepsHistory: Boolean? = null
    private var awaiting = false
    private var timeout: Job? = null

    fun onReady() {
        keepsHistory = null
        _status.value = CycleBandStatus.NOT_SENT
        sync()
    }

    fun onDisconnected() {
        keepsHistory = null
        stopWaiting()
        _status.value = CycleBandStatus.NOT_SENT
    }

    /** Forgets the 8/20 request under way: neither its answer nor its timer sends anything any more. */
    private fun stopWaiting() {
        awaiting = false
        timeout?.cancel()
    }

    fun setEnabled(on: Boolean) = change(touchHistory = false) { it.copy(enabled = on) }

    /** Logs a period starting on [start] (still going). */
    fun periodStarted(start: LocalDate) = change { d ->
        d.copy(periods = (d.periods.filter { it.start != start } + Period(start, null, now())).sortedBy { it.start })
    }

    /** Ends the ongoing period on [end]. */
    fun periodEnded(end: LocalDate) = change { d ->
        val latest = d.periods.maxByOrNull { it.start } ?: return@change d
        if (latest.end != null || end.isBefore(latest.start)) return@change d
        d.copy(periods = d.periods.map { if (it === latest) it.copy(end = end, updated = now()) else it })
    }

    fun deletePeriod(p: Period) = change { d -> d.copy(periods = d.periods.filter { it != p }) }

    fun restorePeriod(p: Period) = change { d -> d.copy(periods = (d.periods.filter { it.start != p.start } + p).sortedBy { it.start }) }

    fun setSettings(settings: CycleSettings) = change(touchHistory = false) { it.copy(settings = settings) }

    fun setBandReminders(on: Boolean) = change(touchHistory = false) { it.copy(bandReminders = on) }

    /** Removes every logged period and setting from the phone and switches tracking off. */
    fun clearAll() = change(touchHistory = false) { CycleData() }

    private fun change(touchHistory: Boolean = true, edit: (CycleData) -> CycleData) {
        val before = _data.value
        _data.update { d -> edit(d).let { if (touchHistory && it != d) it.copy(modified = now()) else it } }
        val after = _data.value
        if (after == before) return
        save(after)
        if (!after.enabled || !allowed()) {
            stopWaiting()
            _status.update { if (it == CycleBandStatus.READING) CycleBandStatus.NOT_SENT else it }
            return
        }
        if (before.enabled && after.settings.predictions != before.settings.predictions && connection.isReady) {
            connection.send(CycleSync.setPredictions(after.settings.predictions), "cycle predictions ${if (after.settings.predictions) "on" else "off"}")
        }
        if (before.enabled && after.bandReminders != before.bandReminders && connection.isReady) {
            connection.send(CycleSync.setReminders(reminders(after)), "cycle reminders ${if (after.bandReminders) "on" else "off"}")
        }
        sync()
    }

    private fun sync() {
        val d = _data.value
        if (!d.enabled || !allowed() || !connection.isReady) return
        if (keepsHistory == false) {
            sendTable(d)
            return
        }
        awaiting = true
        _status.value = CycleBandStatus.READING
        connection.send(CycleSync.recordsRequest(), "cycle records request")
        timeout?.cancel()
        timeout = scope.launch {
            delay(RECORDS_WAIT_MS)
            if (awaiting) {
                awaiting = false
                keepsHistory = false
                LogBook.i("Cycle: band didn't answer 8/20; sending the day table")
                sendTable(_data.value)
            }
        }
    }

    fun onBand(event: Incoming) {
        if (event !is Incoming.CycleRecords) return
        if (!awaiting) return
        awaiting = false
        timeout?.cancel()
        val d = _data.value
        if (!d.enabled || !allowed()) return
        val band = event.periods
        if (band == null || (event.status != null && event.status != 0)) {
            keepsHistory = false
            LogBook.i("Cycle: band answered 8/20 without a history (status ${event.status}); sending the day table")
            sendTable(d)
            return
        }
        keepsHistory = true
        val today = LocalDate.now()
        when (val decision = CycleMerge.decide(band, d.modified, today, now())) {
            CycleMerge.SendPhone -> sendHistory(d)
            is CycleMerge.TakeBand -> {
                val kept = d.periods.filter { it.start.isBefore(decision.since) }
                val merged = (kept + decision.periods).distinctBy { it.start }.sortedBy { it.start }
                val bandModified = band.maxOf { it.updated }
                val next = d.copy(periods = merged, modified = maxOf(d.modified, bandModified))
                _data.value = next
                save(next)
                _status.value = CycleBandStatus.TOOK_BAND
                LogBook.i("Cycle: band history is newer; took ${decision.periods.size} periods from it")
            }
        }
    }

    /** Sends only while it's on and allowed: it may have been switched off since the send was decided. */
    private fun send(message: ByteArray, label: String, sent: CycleBandStatus) {
        if (_data.value.enabled && allowed() && connection.send(message, label)) _status.value = sent
    }

    private fun sendHistory(d: CycleData) = send(
        CycleSync.configWithHistory(d.periods, d.settings, reminders(d), LocalDate.now()),
        "cycle settings and history",
        CycleBandStatus.SENT_HISTORY,
    )

    private fun sendTable(d: CycleData) = send(
        CycleSync.configWithTable(d.periods, d.settings, reminders(d), LocalDate.now(), ZoneId.systemDefault()),
        "cycle day table",
        CycleBandStatus.SENT_TABLE,
    )

    private fun reminders(d: CycleData) = if (d.bandReminders) CycleReminders() else null

    private fun now() = System.currentTimeMillis() / 1000

    private fun load(): CycleData = runCatching {
        if (!file.exists()) return CycleData()
        val o = JSONObject(file.readText())
        val list = o.optJSONArray("periods") ?: JSONArray()
        CycleData(
            enabled = o.optBoolean("enabled"),
            periods = (0 until list.length()).mapNotNull { i ->
                val p = list.optJSONObject(i) ?: return@mapNotNull null
                Period(
                    start = LocalDate.parse(p.getString("start")),
                    end = p.optString("end").takeIf { it.isNotEmpty() }?.let(LocalDate::parse),
                    updated = p.optLong("updated"),
                )
            }.sortedBy { it.start },
            settings = CycleSettings(
                periodDays = o.optInt("periodDays", CycleSettings.DEFAULT_PERIOD_DAYS).coerceIn(CycleSettings.PERIOD_RANGE),
                cycleDays = o.optInt("cycleDays", CycleSettings.DEFAULT_CYCLE_DAYS).coerceIn(CycleSettings.CYCLE_RANGE),
                predictions = o.optBoolean("predictions", true),
            ),
            bandReminders = o.optBoolean("bandReminders"),
            modified = o.optLong("modified"),
        )
    }.getOrElse {
        LogBook.w("Reading cycle data failed", it)
        CycleData()
    }

    private fun save(d: CycleData) = runCatching { write(d) }.onFailure { LogBook.w("Saving cycle data failed", it) }

    private fun write(d: CycleData) {
        if (d == CycleData()) {
            file.delete()
            return
        }
        val list = JSONArray()
        d.periods.forEach { p ->
            list.put(JSONObject().put("start", p.start.toString()).apply { p.end?.let { put("end", it.toString()) } }.put("updated", p.updated))
        }
        val o = JSONObject()
            .put("enabled", d.enabled)
            .put("periods", list)
            .put("periodDays", d.settings.periodDays)
            .put("cycleDays", d.settings.cycleDays)
            .put("predictions", d.settings.predictions)
            .put("bandReminders", d.bandReminders)
            .put("modified", d.modified)
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(file)) file.writeText(o.toString())
    }

    fun report(): List<String> = listOf(
        // Whether cycle tracking is used is health data: shared logs only say what the band supports.
        "Cycle tracking: band keeps its own history: ${keepsHistory ?: "unknown"}",
    )

    private companion object {
        const val RECORDS_WAIT_MS = 5_000L
    }
}
