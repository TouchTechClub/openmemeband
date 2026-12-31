package club.touchtech.openmemeband.features

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.communityStore
import club.touchtech.openmemeband.data.BandManager
import club.touchtech.openmemeband.data.LinkOwner
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.HealthHub
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.devices.BandLanguage
import club.touchtech.openmemeband.protocol.features.DeviceSettings
import club.touchtech.openmemeband.protocol.features.FaceEvent
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.WearMode
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Owns every band feature beyond the link itself, routes what the band sends to the right one,
 * and lets each push its state after login.
 */
class FeatureHub(private val context: Context, private val manager: BandManager) {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> LogBook.w("Feature task failed", e) },
    )
    val store = FeatureSettings(context)
    val state: StateFlow<FeatureState> = store.state.stateIn(scope, SharingStarted.Eagerly, FeatureState())
    private val current: () -> FeatureState = { state.value }

    private val connection = manager.connection

    /** What the saved band has answered before, so features it doesn't offer stay hidden. */
    val support = BandSupport(
        context,
        scope,
        manager.settings.settings.map { it.band?.address },
        context.lastSeen.value.map { it.model },
        manager.settings.settings.map { it.band?.name },
        connection.capabilityReport,
        { connection.owner },
    )
    val notifications = NotificationForwarder(context, connection, scope, current)

    /** The language the band was last sent, or the one it would be. */
    private val bandLocale: () -> Locale = {
        val s = state.value
        BandLanguage.locale(s.bandLanguage) ?: AppLocales.bandLocale(context, s.matchAppLanguageOnBand)
    }
    val calls = CallAlerts(context, connection, current, bandLocale)
    val find = FindAndSilent(context, connection, scope, current)
    val weather = WeatherFeed(context, connection, scope, current, ::update, bandLocale)
    val music = MusicControl(context, connection, current)
    val alarms = BandAlarms(connection)
    val schedule = BandSchedule(connection, scope, { connection.capabilities.value?.tasks }) { support.never(BandSupport.WORLD_CLOCKS) }
    val bandSettings = BandSettingsSync(connection, scope, support) { matchApp -> AppLocales.bandLocale(context, matchApp) }

    /**
     * How the band is worn: the wear mode setting once the band has answered its read, else what
     * the band last reported on its own (2/42). Null when neither is known.
     */
    val wearingMode: StateFlow<Int?> = combine(bandSettings.values, find.wearingMode) { values, pushed ->
        values[SettingKind.WEAR_MODE]?.let { WearMode.read(it)?.mode } ?: pushed
    }.stateIn(scope, SharingStarted.Eagerly, null)
    val icons = AppIcons(context, connection) { notifications.recentApps.value + state.value.allowedApps }
    val files = BandFiles(
        context,
        connection,
        scope,
        screen = { support.profile.value?.screen },
        iconUploadBusy = { icons.busy },
        giveUpIconUpload = { icons.giveUp() },
        // A store face's note goes once the face is deleted or another file replaces it.
        faceChanged = { id -> context.communityStore.forgetInstalled((manager.link.value as? LinkState.Connected)?.address, id) },
    )
    val storage = StorageLeft(connection, scope) { bandSettings.awaitConnectReads() }
    val bandApps = BandAppLink(connection, scope, files.apps)
    val navigation = MapsNavigation(context, bandApps, connection, scope, current)
    val qrCodes = QrCodes(context, bandApps, scope)
    val health = HealthHub(context, connection, scope)
    val calendar = CalendarFeed(context, connection, scope, current)
    val contacts = BandContacts(context, connection, scope, current)
    val sos = EmergencyContacts(connection, scope, support)
    val cycle = CycleTracker(context, connection, scope) { cycleAllowed(state.value) }
    val camera = CameraRemoteSwitch(connection, scope, support)

    private var holidayAsks = 0

    /** The band's 23/17 and 23/18 (phone-usage stats for sleep detection) are logged once per run. */
    @Volatile private var phoneUsageLogged = false

    private val ringerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (connection.isReady) find.sendSilentMode()
        }
    }

    /** When the phone's language changes, the band follows. Android sends the app this for its own language too. */
    private val localeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (connection.isReady) syncLanguage()
        }
    }

    /** Sends the chosen language (phone by default, or app when toggled on) if it differs from what we last sent to this band. */
    private fun syncLanguage() {
        val sent = state.value
        val to = (manager.link.value as? LinkState.Connected)?.address
        if (bandSettings.bandLanguageCode(sent.matchAppLanguageOnBand) == sent.bandLanguage && to != null && to.equals(sent.bandLanguageFor, ignoreCase = true)) return
        sendBandLanguage()
    }

    /**
     * Sends the band its language (the phone's, or the app's with [matchApp]) and remembers which band
     * got it; returns the code sent, or null when not connected.
     */
    fun sendBandLanguage(matchApp: Boolean = state.value.matchAppLanguageOnBand): String? {
        val to = (manager.link.value as? LinkState.Connected)?.address
        val code = bandSettings.matchBandLanguage(matchApp) ?: return null
        update { it.copy(bandLanguage = code, bandLanguageFor = to) }
        // The update above lands later, so the entry is told the new language instead of reading it.
        BandLanguage.locale(code)?.let { calls.syncAnswerEntry(force = true, locale = it) }
        return code
    }

    /** Toggles whether the band follows the app's per-app language override instead of the phone's system language. */
    fun setMatchAppLanguageOnBand(on: Boolean) {
        update { it.copy(matchAppLanguageOnBand = on) }
        if (connection.isReady) sendBandLanguage(on)
    }

    /** Called after the user picks a new in-app language. Re-syncs the band only if the toggle is on. */
    fun onAppLanguageChanged() {
        if (state.value.matchAppLanguageOnBand && connection.isReady) syncLanguage()
    }

    /** Sends the saved profile and goals (never anything before the user has saved one). */
    fun sendProfile(): Boolean {
        val profile = state.value.profile ?: return false
        return connection.send(DeviceSettings.userInfo(profile), "profile and goals")
    }

    fun start() {
        calls.start()
        find.start()
        music.start()
        ContextCompat.registerReceiver(
            context,
            ringerReceiver,
            IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION),
            ContextCompat.RECEIVER_EXPORTED,
        )
        ContextCompat.registerReceiver(context, localeReceiver, IntentFilter(Intent.ACTION_LOCALE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
        manager.addReporter(::report)
        health.start()
        calendar.start()
        contacts.start()
        // 0.0.16 kept a phone copy of the band's to-dos; the band is the only store now.
        scope.launch { listOf("todos.json", "todos.json.tmp").forEach { File(context.filesDir, it).delete() } }

        scope.launch {
            connection.incoming.collect { (owner, event) ->
                runCatching { dispatch(event, owner) }.onFailure { LogBook.w("Handling ${event.javaClass.simpleName} failed", it) }
            }
        }
        scope.launch {
            // A newer login drops a burst still waiting on the last one.
            connection.ready.collectLatest {
                // Give the band a moment after login; it sends its own burst of requests first.
                delay(POST_LOGIN_DELAY_MS)
                // The link may have dropped meanwhile: the next login fires its own burst.
                if (!connection.isReady) return@collectLatest
                runCatching { weather.onReady() }.onFailure { LogBook.w("Weather setup failed", it) }
                runCatching { find.sendSilentMode() }
                runCatching { notifications.onReady() }.onFailure { LogBook.w("Sending missed notifications failed", it) }
                runCatching { alarms.refresh() }
                runCatching { schedule.refresh() }
                runCatching { files.refresh() }
                // The camera read goes after the settings reads: the band drops a second System request sent in a burst.
                runCatching { bandSettings.refreshAll { runCatching { camera.onReady() } } }
                runCatching { calls.onReady() }
                runCatching { sendProfile() }
                runCatching { syncLanguage() }
                runCatching { calendar.onReady() }.onFailure { LogBook.w("Calendar sync failed", it) }
                runCatching { contacts.onReady() }.onFailure { LogBook.w("Contacts sync failed", it) }
                runCatching { sos.onReady() }.onFailure { LogBook.w("SOS read failed", it) }
                runCatching { cycle.onReady() }.onFailure { LogBook.w("Cycle sync failed", it) }
                // Waits a little first: a newer login cancels that wait, which is no failure.
                runCatching { health.onReady() }.onFailure { if (it !is CancellationException) LogBook.w("Activity sync start failed", it) }
            }
        }
        scope.launch {
            // Another band was chosen: what the old one reported on its own isn't about the new one.
            manager.settings.settings.map { it.band?.address?.uppercase() }.distinctUntilChanged().drop(1).collect { find.onBandChanged() }
        }
        scope.launch {
            manager.link.collect {
                if (it !is LinkState.Connected) {
                    alarms.onDisconnected()
                    schedule.onDisconnected()
                    files.onDisconnected()
                    storage.onDisconnected()
                    bandApps.onDisconnected()
                    bandSettings.onDisconnected()
                    icons.reset()
                    health.onDisconnected()
                    calendar.onDisconnected()
                    contacts.onDisconnected()
                    sos.onDisconnected()
                    cycle.onDisconnected()
                    camera.onDisconnected()
                }
            }
        }
        scope.launch {
            // An install or delete changed what's on the band: re-read the room left (only if the band answered it before).
            files.job.collect { if (it is FileJob.Done) storage.refreshAfterChange() }
        }
        scope.launch {
            // Refresh while connected; the band also asks on its own (10/3).
            while (true) {
                delay(WEATHER_REFRESH_MS)
                if (connection.isReady) weather.pushFresh()
            }
        }
        scope.launch {
            // Weather place or units changed (follow mode moves the place too): redo the band setup right away.
            state.distinctUntilChangedBy { Triple(it.weatherOn, it.weatherPlace, it.fahrenheit) }.drop(1).collect {
                // onReady re-reads the band's list; its answer triggers one push (fetching if the place changed).
                if (connection.isReady) weather.onReady()
            }
        }
    }

    init {
        scope.launch {
            state.distinctUntilChangedBy { it.calendarOn }.drop(1).collect { calendar.refresh() }
        }
        scope.launch {
            state.distinctUntilChangedBy { it.favouritesOn }.drop(1).collect { contacts.refresh() }
        }
        scope.launch {
            // Profile edited in the app: send it right away.
            state.distinctUntilChangedBy { it.profile }.drop(1).collect { if (connection.isReady) sendProfile() }
        }
        scope.launch {
            // Profile no longer male: cycle tracking may send again (it stops by itself the other way).
            state.distinctUntilChangedBy { cycleAllowed(it) }.drop(1).collect { if (cycleAllowed(it) && connection.isReady) cycle.onReady() }
        }
    }

    /**
     * Developer probe for the display settings the Band 10 doesn't answer: logs the capability word
     * and reads always-on display, raise to wake and sleep mode again, one at a time. Codes only.
     */
    fun probeDisplay(): Boolean {
        if (!connection.isReady) return false
        val caps = connection.capabilities.value
        LogBook.i("Probe: capabilities ${caps ?: "none"}; always-on display bit ${caps?.alwaysOnDisplay ?: "unknown"}, tasks bit ${caps?.tasks ?: "unknown"}")
        bandSettings.probe(listOf(SettingKind.ALWAYS_ON_DISPLAY, SettingKind.RAISE_TO_WAKE, SettingKind.SLEEP_MODE))
        return true
    }

    fun update(change: (FeatureState) -> FeatureState) {
        scope.launch { store.update(change) }
    }

    private fun dispatch(event: Incoming, from: LinkOwner) {
        // Queued before its connection ended: what it says is about a link that's gone (maybe to another band).
        if (connection.owner != from) return LogBook.i("Dropped a ${event.javaClass.simpleName} from a connection that has ended")
        rememberListAnswer(event, from)
        when (event) {
            is Incoming.DismissedOnBand, is Incoming.OpenOnPhone -> notifications.onBand(event)
            is Incoming.UploadAnswer -> if (files.awaitingUploadAnswer && !icons.isLate(event.ack)) files.onBand(event, from) else icons.onBand(event)
            is Incoming.IconRequest -> if (files.busy) LogBook.i("Skipped an icon request during a face/app upload") else icons.onBand(event)
            is Incoming.IconQuery -> icons.onBand(event)
            Incoming.UploadCancelled, is Incoming.FaceList, is Incoming.FaceAnswer, is Incoming.FacePrepared, is Incoming.FaceInstalled,
            is Incoming.AppList -> {
                files.onBand(event, from)
                bandApps.onBand(event)
                navigation.onBandAppsChanged()
            }
            is Incoming.AppPrepared, is Incoming.AppChanged, is Incoming.FaceInfo -> files.onBand(event, from)
            is Incoming.FaceChanged -> {
                files.onBand(event, from)
                // A face removed or added on the band changes the room left, as an install or delete here does.
                if (event.event.type != FaceEvent.SWITCHED) storage.refreshAfterChange()
            }
            is Incoming.Storage -> storage.onBand(event)
            is Incoming.AppStatusRequest, is Incoming.AppMessage -> bandApps.onBand(event)
            Incoming.RejectCall, Incoming.MuteCall, is Incoming.SmsReply, is Incoming.CannedReplies -> calls.onBand(event)
            Incoming.BandFound, is Incoming.FindPhone, Incoming.SilentModeQuery, is Incoming.SilentModeSet -> find.onBand(event)
            is Incoming.WearingMode -> {
                find.onBand(event)
                bandSettings.onBand(event, from)
            }
            is Incoming.WeatherRequest, is Incoming.WeatherLocations -> weather.onBand(event)
            Incoming.MusicRequest, is Incoming.MediaButton -> music.onBand(event)
            is Incoming.AlarmList, is Incoming.AlarmsChanged -> alarms.onBand(event)
            is Incoming.WorldClockList, is Incoming.WorldClocksChanged, is Incoming.TaskList, is Incoming.TasksChanged, is Incoming.TaskMarked ->
                schedule.onBand(event)
            is Incoming.EmergencyInfo, is Incoming.EmergencyChanged, is Incoming.SosHelp, Incoming.SosHelpEnded -> sos.onBand(event, from)
            is Incoming.CycleRecords -> cycle.onBand(event)
            is Incoming.Ignored -> Unit // read and left unanswered on purpose, see the specs
            // Known, not supported, and no reply is expected (spec-band-settings-extra.md §9).
            is Incoming.PhoneUsageRequest -> if (!phoneUsageLogged) {
                phoneUsageLogged = true
                LogBook.i(
                    "Band asked to ${if (event.start) "start" else "stop"} phone-usage stats (23/${if (event.start) 17 else 18}) " +
                        "for its sleep detection; not supported, no reply sent. Logged once per run.",
                )
            }
            is Incoming.VibrationList, is Incoming.VibrationPlayed -> Unit // only asked for by the 0.0.20-alpha1 probe
            is Incoming.Setting -> bandSettings.onBand(event, from)
            is Incoming.Ack -> {
                bandSettings.onBand(event, from)
                camera.onBand(event, from)
                if (event.status != null && event.status != 0) LogBook.w("Band answered ${event.type}/${event.subtype} with status ${event.status}")
            }
            is Incoming.HolidayCalendarRequest -> holidayAsks++ // deliberately unanswered, see the spec
            is Incoming.ActivityFileIds, is Incoming.Realtime, is Incoming.Workout -> health.onBand(event)
            is Incoming.ContactLookup -> contacts.onBand(event)
            is Incoming.CameraRemoteState -> camera.onBand(event, from)
        }
    }

    /**
     * Remembers per band whether it offers alarms, world clocks, tasks and band apps, from the list
     * reads the app sends anyway. Only an explicit "not supported" with no list hides one; any
     * other status, or no answer, changes nothing. Stored for the band on login [from].
     */
    private fun rememberListAnswer(event: Incoming, from: LinkOwner) {
        val (key, status, empty) = when (event) {
            is Incoming.AlarmList -> Triple(BandSupport.ALARMS, event.status, event.alarms.isEmpty())
            is Incoming.WorldClockList -> Triple(BandSupport.WORLD_CLOCKS, event.status, event.codes.isEmpty())
            is Incoming.TaskList -> Triple(BandSupport.TASKS, event.status, event.tasks.isEmpty())
            is Incoming.AppList -> Triple(BandSupport.BAND_APPS, event.status, event.apps.isEmpty())
            else -> return
        }
        when (Incoming.listAnswer(status, empty)) {
            true -> support.record(key, offered = true, from)
            false -> {
                LogBook.i("Band said it doesn't offer $key (status $status)")
                support.record(key, offered = false, from)
            }
            null -> LogBook.w("Band answered the $key list with status $status; not remembered")
        }
    }

    private fun report(): List<String> =
        notifications.report() + calls.report() + find.report() + weather.report() + music.report() + alarms.report() + schedule.report() + icons.report() + files.report() + storage.report() + bandApps.report() + navigation.report() + qrCodes.report() + bandSettings.report() + health.report() +
            calendar.report() + contacts.report() + sos.report() + cycle.report() + camera.report() + support.report() +
            listOf(
                "Holiday calendar requests (unanswered on purpose): $holidayAsks",
                "Profile saved: ${state.value.profile != null}; units: ${state.value.unitSystem.name.lowercase()} (°F ${state.value.fahrenheit}); band language last sent: ${state.value.bandLanguage ?: "never"}",
            )

    companion object {
        /** Cycle tracking shows and sends unless the saved profile says male (1). */
        fun cycleAllowed(state: FeatureState): Boolean = state.profile?.sex != MALE

        private const val MALE = 1
        private const val POST_LOGIN_DELAY_MS = 1_500L
        private const val WEATHER_REFRESH_MS = 30 * 60_000L
    }
}
