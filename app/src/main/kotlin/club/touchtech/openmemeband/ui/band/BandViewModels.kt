package club.touchtech.openmemeband.ui.band

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.StringRes
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.batteryHistory
import club.touchtech.openmemeband.communityStore
import club.touchtech.openmemeband.data.BatteryCharges
import club.touchtech.openmemeband.data.LastSeen
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.AlarmBook
import club.touchtech.openmemeband.features.BundledApp
import club.touchtech.openmemeband.features.BundledApps
import club.touchtech.openmemeband.features.City
import club.touchtech.openmemeband.features.ConfirmInstall
import club.touchtech.openmemeband.features.Downloads
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.OutsideFile
import club.touchtech.openmemeband.features.Picture
import club.touchtech.openmemeband.features.TaskBook
import club.touchtech.openmemeband.features.TaskDuplicates
import club.touchtech.openmemeband.features.WorldCities
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.BandTask
import club.touchtech.openmemeband.protocol.features.StorageSpace
import club.touchtech.openmemeband.protocol.features.TaskDraft
import club.touchtech.openmemeband.protocol.features.WatchFace
import club.touchtech.openmemeband.protocol.features.WorldClocks
import club.touchtech.openmemeband.ui.nav.Route
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A one-off message for the snackbar, with an optional action. With [quantity], [text] is a plurals
 * resource. [long] keeps it up longer, for an Undo.
 */
class BandMessage(
    val text: Int,
    val args: List<Any> = emptyList(),
    @StringRes val action: Int? = null,
    val quantity: Int? = null,
    val long: Boolean = false,
    val onAction: (() -> Unit)? = null,
)

/** "Deleted" with an Undo that runs [undo]. */
private fun undoable(@StringRes text: Int, args: List<Any> = emptyList(), undo: () -> Unit) =
    BandMessage(text, args, action = R.string.band_undo, long = true, onAction = undo)

/** Shared plumbing for the band screens: the hub, one-off messages, and "send, then wait for the band". */
abstract class BandScreenViewModel(application: Application) : AndroidViewModel(application) {
    protected val hub = application.features
    protected val manager = application.bandManager
    val link: StateFlow<LinkState> = manager.link

    private val _messages = Channel<BandMessage>(Channel.BUFFERED)
    val messages: Flow<BandMessage> = _messages.receiveAsFlow()

    protected fun say(message: BandMessage) {
        _messages.trySend(message)
    }

    protected fun say(@StringRes text: Int) = say(BandMessage(text))

    /**
     * Runs [send]; if it went out, waits for [watch] to change (the band re-sends its list after
     * a change) and reports [ok], or [failed] with a Retry when the band stays quiet.
     */
    protected fun <T : Any> sendAndConfirm(watch: StateFlow<T?>, @StringRes ok: Int, @StringRes failed: Int, send: () -> Boolean) =
        sendAndConfirm(watch, BandMessage(ok), failed, send)

    /** As above, reporting [ok] (which may carry an Undo) once the band has taken the change. */
    protected fun <T : Any> sendAndConfirm(watch: StateFlow<T?>, ok: BandMessage, @StringRes failed: Int, send: () -> Boolean) {
        val before = watch.value
        viewModelScope.launch {
            val changed = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeoutOrNull(CONFIRM_MS) { watch.first { it != null && it != before } }
            }
            if (!send()) {
                changed.cancel()
                say(R.string.band_not_connected)
                return@launch
            }
            if (changed.await() != null) {
                say(ok)
            } else {
                say(BandMessage(failed, action = R.string.band_retry) { sendAndConfirm(watch, ok, failed, send) })
            }
        }
    }

    protected companion object {
        const val CONFIRM_MS = 8_000L
    }
}

/** How the current run of connection attempts is going, for the errors sheet. */
data class Attempts(val lastTriedAt: Long? = null, val count: Int = 0)

/** The Band tab: device card, quick actions and the live subtitles of "On your band". */
class BandTabViewModel(application: Application) : BandScreenViewModel(application) {
    val settings = hub.state
    val findingBand = hub.find.findingBand
    val phoneRinging = hub.find.phoneRinging
    val wearingMode = hub.wearingMode
    val weather = hub.weather.snapshot
    val bandSettings = hub.bandSettings.values
    val unsupportedSettings = hub.bandSettings.unsupported

    /** The saved band's device profile (by model code once it has connected, else by name). */
    val profile = hub.support.profile

    /** Feature key → what the saved band answered before; see [club.touchtech.openmemeband.features.BandSupport]. */
    val support = hub.support.known

    /** The last model, firmware and battery seen, kept across restarts (app-wide store). */
    val lastSeen: StateFlow<LastSeen> = application.lastSeen.value

    /** The battery readings and the last charge they show; null until they have been read from storage. */
    val batteryLife: StateFlow<BatteryLife?> = combine(application.batteryHistory.samples, manager.link, lastSeen) { samples, link, seen ->
        val chargingNow = (link as? LinkState.Connected)?.battery?.charging == true
        samples?.let { BatteryLife(it, BatteryCharges.last(it, seen.lastChargeAt, chargingNow, System.currentTimeMillis() / 1000), chargingNow) }
    }.distinctUntilChanged().flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _attempts = MutableStateFlow(Attempts())
    val attempts: StateFlow<Attempts> = _attempts.asStateFlow()

    /** The saved band's address; a new one means the lists below are about a band no longer chosen. */
    private val bandAddress = manager.settings.settings.map { it.band?.address?.uppercase() }.distinctUntilChanged()

    /** The lists as last read from this band, so the tiles keep their values while disconnected. */
    val alarms: StateFlow<AlarmBook?> = remembered(hub.alarms.book)
    val tasks: StateFlow<TaskBook?> = remembered(hub.schedule.tasks)
    val clocks: StateFlow<List<String>?> = remembered(hub.schedule.clocks)
    val faces: StateFlow<List<WatchFace>?> = remembered(hub.files.faces)
    val apps: StateFlow<List<BandApp>?> = remembered(hub.files.apps)
    val facePreviews: StateFlow<Map<String, Picture>> = hub.files.previews.faces

    private val _cities = MutableStateFlow<Map<String, City>>(emptyMap())
    val cities: StateFlow<Map<String, City>> = _cities.asStateFlow()

    init {
        viewModelScope.launch {
            manager.link.collect { state ->
                when (state) {
                    LinkState.Connecting -> _attempts.value = Attempts(System.currentTimeMillis(), _attempts.value.count + 1)
                    is LinkState.Connected -> _attempts.value = Attempts()
                    else -> Unit
                }
            }
        }
        viewModelScope.launch {
            _cities.value = withContext(Dispatchers.IO) { runCatching { WorldCities.byCode(application) }.getOrDefault(emptyMap()) }
        }
    }

    private fun <T : Any> remembered(live: StateFlow<T?>): StateFlow<T?> {
        val last = MutableStateFlow(live.value)
        viewModelScope.launch { live.collect { if (it != null) last.value = it } }
        // Another band was chosen: start empty until it answers.
        viewModelScope.launch { bandAddress.drop(1).collect { last.value = null } }
        return last.asStateFlow()
    }

    fun findBand(start: Boolean) {
        if (!hub.find.findBand(start)) say(R.string.band_not_connected)
    }

    fun stopRinging() = hub.find.stopRinging(tellBand = true)

    /**
     * Erases the band and its pairing. The saved key stops working
     * once the band is erased, so the background connection is switched off and the key cleared.
     */
    fun eraseAndUnpair() {
        if (!hub.bandSettings.eraseAndUnpair()) return say(R.string.band_not_connected)
        viewModelScope.launch {
            // Give the command time to leave the phone before the link goes down.
            delay(ERASE_SETTLE_MS)
            manager.setKeepConnected(false)
            manager.settings.clearAuthKey()
            LogBook.i("Erase and unpair sent; background connection off, key cleared")
            say(BandMessage(R.string.band_erase_done, long = true))
        }
    }

    private companion object {
        const val ERASE_SETTLE_MS = 2_000L
    }
}

class AlarmsViewModel(application: Application) : BandScreenViewModel(application) {
    val book = hub.alarms.book

    fun refresh() = hub.alarms.refresh()

    fun save(alarm: BandAlarm) =
        sendAndConfirm(book, R.string.band_alarm_saved, R.string.band_save_no_answer) { hub.alarms.save(alarm) }

    fun setEnabled(alarm: BandAlarm, enabled: Boolean) {
        if (!hub.alarms.setEnabled(alarm, enabled)) say(R.string.band_not_connected)
    }

    /** Deletes [alarm]; the snackbar's Undo puts the same alarm back (under a new id). */
    fun delete(alarm: BandAlarm) =
        sendAndConfirm(book, undoable(R.string.band_alarm_deleted) { restore(alarm) }, R.string.band_delete_no_answer) { hub.alarms.delete(alarm) }

    private fun restore(alarm: BandAlarm) =
        sendAndConfirm(book, R.string.band_alarm_restored, R.string.band_restore_no_answer) { hub.alarms.save(alarm.copy(id = null)) }

    fun full(max: Int) = say(BandMessage(R.string.band_full, listOf(max)))
}

/**
 * The Tasks screen: the band's own task list, read and changed directly (the band is the only
 * store). Every change goes out, then the band's list is read back to confirm it.
 */
class TasksViewModel(application: Application) : BandScreenViewModel(application) {
    val book: StateFlow<TaskBook?> = hub.schedule.tasks

    fun refresh() = hub.schedule.refresh()

    /** A new task ([task] null) or an edit of [task] as the band sent it. */
    fun save(task: BandTask?, draft: TaskDraft) =
        sendAndConfirm(book, R.string.band_task_saved, R.string.band_save_no_answer) { hub.schedule.saveTask(task, draft) }

    /** Deletes [task]; the snackbar's Undo puts it back exactly as it was (under a new id). */
    fun delete(task: BandTask) =
        sendAndConfirm(book, undoable(R.string.band_task_deleted) { restore(task) }, R.string.band_delete_no_answer) {
            hub.schedule.deleteTasks(listOf(task.id))
        }

    private fun restore(task: BandTask) =
        sendAndConfirm(book, R.string.band_task_restored, R.string.band_restore_no_answer) { hub.schedule.restoreTask(task) }

    fun setDone(task: BandTask, done: Boolean) {
        if (!hub.schedule.setDone(task, done)) say(R.string.band_not_connected)
    }

    fun full(max: Int) = say(BandMessage(R.string.band_full, listOf(max)))

    private val _cleaning = MutableStateFlow(false)

    /** True while duplicates are being removed. */
    val cleaning: StateFlow<Boolean> = _cleaning.asStateFlow()

    /**
     * Deletes every extra copy of a task (see [TaskDuplicates]) in one go, keeping one of each,
     * then checks the band's list to see which went. Anything left gets a Retry.
     */
    fun removeDuplicates() {
        if (_cleaning.value) return
        val before = book.value ?: return
        val ids = TaskDuplicates.extras(before.tasks, ZoneId.systemDefault()).map { it.id }.toSet()
        if (ids.isEmpty()) return
        _cleaning.value = true
        viewModelScope.launch {
            try {
                val changed = async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeoutOrNull(CONFIRM_MS) { book.first { it != null && it != before } }
                }
                if (!hub.schedule.deleteTasks(ids.toList())) {
                    changed.cancel()
                    say(R.string.band_not_connected)
                    return@launch
                }
                if (changed.await() == null) {
                    // No new list yet: ask once more before deciding.
                    val again = async(start = CoroutineStart.UNDISPATCHED) {
                        withTimeoutOrNull(REREAD_MS) { book.first { it != null && it != before } }
                    }
                    hub.schedule.refresh()
                    again.await()
                }
                val after = book.value
                val left = after?.tasks?.count { it.id in ids } ?: ids.size
                val removed = ids.size - left
                LogBook.i("Duplicate tasks: asked to delete ${ids.size}, $removed gone")
                when {
                    after == null -> say(BandMessage(R.string.band_dupes_failed, action = R.string.band_retry, onAction = ::removeDuplicates))
                    left == 0 -> say(BandMessage(R.plurals.band_dupes_removed, listOf(removed), quantity = removed))
                    removed > 0 -> say(BandMessage(R.string.band_dupes_partial, listOf(removed, ids.size), action = R.string.band_retry, onAction = ::removeDuplicates))
                    else -> say(BandMessage(R.string.band_dupes_failed, action = R.string.band_retry, onAction = ::removeDuplicates))
                }
            } finally {
                _cleaning.value = false
            }
        }
    }

    private companion object {
        const val REREAD_MS = 4_000L
    }
}

class WorldClocksViewModel(application: Application) : BandScreenViewModel(application) {
    val codes = hub.schedule.clocks
    val max = WorldClocks.MAX

    private val _cities = MutableStateFlow<List<City>>(emptyList())
    val cities: StateFlow<List<City>> = _cities.asStateFlow()

    init {
        viewModelScope.launch {
            _cities.value = withContext(Dispatchers.IO) { runCatching { WorldCities.all(application) }.getOrDefault(emptyList()) }
        }
    }

    fun refresh() = hub.schedule.refresh()

    fun full() = say(BandMessage(R.string.band_full, listOf(max)))

    fun add(city: City) {
        if ((codes.value?.size ?: 0) >= max) return full()
        sendAndConfirm(codes, R.string.band_city_added, R.string.band_save_no_answer) { hub.schedule.addClock(city.code) }
    }

    /** Removes the clock for [code]; the snackbar's Undo adds the city back. */
    fun remove(code: String) {
        val name = _cities.value.firstOrNull { it.code == code }?.name ?: code
        sendAndConfirm(codes, undoable(R.string.band_city_removed, listOf(name)) { restore(code) }, R.string.band_delete_no_answer) {
            hub.schedule.removeClock(code)
        }
    }

    private fun restore(code: String) {
        if ((codes.value?.size ?: 0) >= max) return full()
        sendAndConfirm(codes, R.string.band_city_restored, R.string.band_restore_no_answer) { hub.schedule.addClock(code) }
    }
}

/** A face or app from outside the store waiting for the user's OK. */
class InstallConfirm(val file: OutsideFile, internal val answer: CompletableDeferred<Boolean>)

/**
 * A picked file looks bigger than the room the band says it has left. The band decides in the end
 * (its storage figure isn't yet confirmed on hardware), so the user can still go ahead. A
 * [bundled] app came with this app, so it isn't asked about as a file from outside the store.
 */
data class RoomHint(val uri: Uri, val app: Boolean, val name: String?, val size: Long, val free: Long, val bundled: Boolean = false)

class FacesAppsViewModel(application: Application) : BandScreenViewModel(application) {
    val faces = hub.files.faces
    val apps = hub.files.apps
    val job = hub.files.job
    val settings = hub.state

    /** Whether the community face store is turned on, for its row's subtitle. */
    val storeEnabled: StateFlow<Boolean> = application.communityStore.enabled

    /** The saved band's device profile, so the AI face prompt names the right device. */
    val profile = hub.support.profile

    /** Room left on the band; null when it hasn't answered on this connection (the line is hidden then). */
    val storage: StateFlow<StorageSpace?> = hub.storage.space

    private val _roomHint = MutableStateFlow<RoomHint?>(null)
    val roomHint: StateFlow<RoomHint?> = _roomHint.asStateFlow()

    /** The faces page opened: check the band's faces against the list, once. */
    fun onOpen() = hub.files.onFacesScreenOpen()

    /** The faces page is open with the band connected: read the room left, once. */
    fun refreshStorage() = hub.storage.refresh("faces page opened")

    /** The room the band has left when a file of [size] bytes won't fit in it, else null. */
    private fun tooBig(size: Long?): StorageSpace? = storage.value?.takeIf { size != null && size > it.free }

    /** True (and the hint shown) when the file at [uri] looks bigger than the room left; only on the faces page. */
    private fun holdForRoom(uri: Uri, app: Boolean, name: String?, size: Long?, from: Route, bundled: Boolean = false): Boolean {
        if (from != Route.FacesApps || job.value is FileJob.Working) return false
        val space = tooBig(size) ?: return false
        LogBook.i("${if (app) "App" else "Face"} file ($size bytes) is bigger than the band's free space (${space.free} bytes); asking the user first")
        _roomHint.value = RoomHint(uri, app, name, size ?: 0, space.free, bundled)
        return true
    }

    /** "Install anyway" on the room hint. */
    fun installAnyway(from: Route) {
        val hint = _roomHint.value ?: return
        _roomHint.value = null
        LogBook.i("Installing anyway, past the free-space hint")
        // Our own bundled apps skip the outside-the-store question, as they do without the hint.
        val confirm = if (hint.bundled) null else askFirst
        if (start(from, hint.name)) if (hint.app) hub.files.installApp(hint.uri, confirm) else hub.files.installFace(hint.uri, confirm)
    }

    fun dismissRoomHint() {
        _roomHint.value = null
    }

    /** The saved band can't take band apps: install offers are hidden and explained instead. */
    val bandAppsUnavailable = hub.support.bandAppsUnavailable

    /** Face ID → preview, and package → icon, from files that went through this app. */
    val facePreviews: StateFlow<Map<String, Picture>> = hub.files.previews.faces
    val appIcons: StateFlow<Map<String, Picture>> = hub.files.previews.apps

    /** The name of the file being installed, for the progress card; kept only in memory. */
    private val _fileName = MutableStateFlow<String?>(null)
    val fileName: StateFlow<String?> = _fileName.asStateFlow()

    /** A face or app from outside the store, waiting for the user's OK before it goes to the band. */
    private val _confirm = MutableStateFlow<InstallConfirm?>(null)
    val confirm: StateFlow<InstallConfirm?> = _confirm.asStateFlow()

    /**
     * Faces & apps screens showing now; the question is only asked while one is there to show it. A
     * screen going away only to be recreated (on rotation) still counts, until its new one shows.
     */
    private val screens = AtomicInteger(0)

    /** Screens gone for a recreation whose new one hasn't shown yet; guarded by [screens]. */
    private var recreating = 0

    @Volatile private var cleared = false

    private val askFirst: ConfirmInstall = ask@{ file ->
        if (cleared || screens.get() == 0) {
            LogBook.i("Faces & apps was left before the install question came up; not installing")
            return@ask false
        }
        val answer = CompletableDeferred<Boolean>()
        _confirm.value = InstallConfirm(file, answer)
        // Left in the meantime: nobody can answer.
        if (cleared || screens.get() == 0) answer.complete(false)
        try {
            answer.await()
        } finally {
            _confirm.value = null
        }
    }

    /** The user's answer to [confirm]: install anyway, or not. */
    fun answerConfirm(install: Boolean) {
        _confirm.value?.answer?.complete(install)
    }

    /** Faces & apps is showing. */
    fun onScreenShown() {
        synchronized(screens) {
            // The new screen of a recreation takes the place of the old one, which still counts.
            if (recreating > 0) recreating-- else screens.incrementAndGet()
        }
    }

    /**
     * Faces & apps is gone. Unless it's only being recreated ([recreating], e.g. on rotation),
     * leaving with the question open means no, so the install doesn't wait forever.
     */
    fun onScreenGone(recreating: Boolean) {
        val left = synchronized(screens) {
            if (recreating) {
                this.recreating++
                return
            }
            screens.decrementAndGet()
        }
        if (left <= 0) answerConfirm(false)
    }

    override fun onCleared() {
        cleared = true
        _confirm.value?.answer?.complete(false)
        super.onCleared()
    }

    fun refresh() = hub.files.refresh()

    /** Asks for the band app list on its own, when the faces came in but the apps didn't. */
    fun refreshApps() = hub.files.refreshAppList()

    private val _bundledNav = MutableStateFlow<BundledApp?>(null)
    private val _bundledQr = MutableStateFlow<BundledApp?>(null)

    /** The Navigate .rpk inside this APK; null until read, and in builds without it. */
    val bundledNav: StateFlow<BundledApp?> = _bundledNav.asStateFlow()

    /** The QR codes .rpk inside this APK; null until read, and in builds without it. */
    val bundledQr: StateFlow<BundledApp?> = _bundledQr.asStateFlow()

    init {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                _bundledNav.value = BundledApps.nav(application)?.also { keepIcon(it) }
                _bundledQr.value = BundledApps.qr(application)?.also { keepIcon(it) }
            }
        }
    }

    /** Our apps' icons are in the APK, so they can show even if the app went on the band some other way. */
    private fun keepIcon(app: BundledApp) {
        val previews = hub.files.previews
        if (!previews.hasAppIcon(app.manifest.packageName)) {
            runCatching { getApplication<Application>().assets.open(app.asset).use { it.readBytes() } }.getOrNull()
                ?.let { previews.saveAppIcon(app.manifest.packageName, it) }
        }
    }

    /** The screen that started the current or last job; only that screen shows its card. */
    private val _jobFrom = MutableStateFlow<Route?>(null)
    val jobFrom: StateFlow<Route?> = _jobFrom.asStateFlow()

    /** Notes who started a job and what file it's for, unless one is already running (that one keeps its card). */
    private fun start(from: Route, name: String?): Boolean {
        if (job.value is FileJob.Working) return false
        _jobFrom.value = from
        _fileName.value = name
        return true
    }

    /** Installs (or updates) one of the apps bundled in this APK, through the same path as a picked .rpk. */
    fun installBundled(app: BundledApp?, from: Route) {
        app ?: return
        if (job.value is FileJob.Working) return
        val context = getApplication<Application>()
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) { runCatching { BundledApps.toCacheFile(context, app) }.getOrNull() }
            if (file == null) {
                say(R.string.band_install_failed)
                return@launch
            }
            val uri = Uri.fromFile(file)
            if (holdForRoom(uri, app = true, app.manifest.name, file.length(), from, bundled = true)) return@launch
            if (start(from, app.manifest.name)) hub.files.installApp(uri)
        }
    }

    /** A face or app file opened from another app. */
    fun installOpened(uri: Uri, from: Route) {
        viewModelScope.launch {
            val (name, _) = nameAndSize(uri)
            if (start(from, name)) hub.files.installFile(uri, askFirst, appsAllowed = !bandAppsUnavailable.value)
        }
    }

    fun installFace(uri: Uri, from: Route) {
        viewModelScope.launch {
            val (name, size) = nameAndSize(uri)
            if (holdForRoom(uri, app = false, name, size, from)) return@launch
            if (start(from, name)) hub.files.installFace(uri, askFirst)
        }
    }

    fun installApp(uri: Uri, from: Route) {
        viewModelScope.launch {
            val (name, size) = nameAndSize(uri)
            if (holdForRoom(uri, app = true, name, size, from)) return@launch
            if (start(from, name)) hub.files.installApp(uri, askFirst)
        }
    }

    /** Downloads the face or app file at [url], an https link, and installs it. */
    fun installFromLink(url: String, from: Route) {
        val context = getApplication<Application>()
        if (start(from, url.toUri().lastPathSegment)) {
            hub.files.installDownload(askFirst, appsAllowed = !bandAppsUnavailable.value) { progress ->
                Downloads.fetch(context, url, "link", sha256 = null, followRedirects = true, progress)
            }
        }
    }

    fun setFace(face: WatchFace, from: Route) {
        if (start(from, null)) hub.files.setCurrentFace(face)
    }

    fun deleteFace(face: WatchFace, from: Route) {
        if (start(from, null)) hub.files.deleteFace(face)
    }

    fun uninstallApp(app: BandApp, from: Route) {
        if (start(from, null)) hub.files.uninstallApp(app)
    }

    fun clearResult() {
        hub.files.clearResult()
        _fileName.value = null
    }

    /** The picked file's name and size, each null when the provider doesn't say. Asks the provider off the main thread. */
    private suspend fun nameAndSize(uri: Uri): Pair<String?, Long?> = withContext(Dispatchers.IO) {
        runCatching {
            getApplication<Application>().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use null
                val name = if (c.isNull(0)) null else c.getString(0)
                val size = if (c.isNull(1)) null else c.getLong(1).takeIf { it > 0 }
                name to size
            }
        }.getOrNull() ?: (null to null)
    }
}
