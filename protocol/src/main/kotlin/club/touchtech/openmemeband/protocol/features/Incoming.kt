package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.activity.LiveWorkout
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.wire.ProtoDump
import club.touchtech.openmemeband.protocol.wire.ProtoMessage

/**
 * Things the band sends on its own (or in answer to a feature request), decoded from the
 * command the session couldn't handle itself. Anything not listed stays raw for the inspector.
 */
public sealed interface Incoming {
    // Notifications and calls
    public data class DismissedOnBand(val refs: List<NotificationRef>) : Incoming
    public data class OpenOnPhone(val ref: NotificationRef) : Incoming
    public data object RejectCall : Incoming
    public data object MuteCall : Incoming

    /**
     * 7/13: a quick reply chosen on the band, for a call or (being tested) a notification.
     * [values] and [texts] are every number and every text field of the reply, by field number,
     * to find which notification it answers; [shape] is the reply with text replaced by its
     * length, safe to log. Nothing else of it may be logged: it holds the reply and numbers.
     */
    public class SmsReply(
        public val number: String?,
        public val message: String?,
        public val values: Map<Int, Long> = emptyMap(),
        public val texts: Map<Int, String> = emptyMap(),
        public val shape: String = "",
    ) : Incoming {
        override fun toString(): String = "SmsReply(fields ${(values.keys + texts.keys).sorted()})"
    }
    public data class IconQuery(val packageName: String) : Incoming
    public data class IconRequest(val ok: Boolean, val pixelFormat: Int, val size: Int) : Incoming
    public data class CannedReplies(val replies: List<String>, val min: Int, val max: Int) : Incoming

    /** The current value of a band setting, as raw bytes to read with the setting's typed view. */
    public class Setting(public val kind: SettingKind, public val raw: ByteArray) : Incoming {
        override fun toString(): String = "Setting($kind, ${raw.size} bytes)"
        override fun equals(other: Any?): Boolean = other is Setting && other.kind == kind && other.raw.contentEquals(raw)
        override fun hashCode(): Int = kind.hashCode() * 31 + raw.contentHashCode()
    }

    /** 22/0: the band accepted (errno 0) or refused an upload we announced. */
    public data class UploadAnswer(val ack: UploadAck) : Incoming

    /** 22/1 with control 3: the band cancelled the upload in progress. */
    public data object UploadCancelled : Incoming

    // Watch faces and quick apps

    /**
     * Reply to 4/0. [nextIndex] is non-zero when the band has more faces to send: ask again from
     * there (see [FaceListPages]). [status] is the reply's `Command.100`, null when absent.
     */
    public data class FaceList(val faces: List<WatchFace>, val nextIndex: Int = 0, val status: Int? = null) : Incoming {
        /** The band answered with an error: there is no list, not an empty one. */
        public val failed: Boolean get() = status != null && status != 0
    }

    /** Reply to 4/1 (set current) or 4/2 (delete). */
    public data class FaceAnswer(val subtype: Int, val ok: Boolean) : Incoming

    /**
     * Reply to 4/4. [status] 0 means go ahead; [canReplace] means the band could replace the current
     * face. [partSize] is the upload part size the band asked for, null when it gave none. [id] is the
     * face it answers, null in the older status-only form.
     */
    public data class FacePrepared(val status: Int, val canReplace: Boolean, val partSize: Int? = null, val id: String? = null) : Incoming

    /**
     * 4/5 after a face upload: [code] `Watchfaces.RESULT_INSTALLED` or `RESULT_INSTALLED_CURRENT`
     * means installed. [id] is the face it is about, empty when the band left it out.
     */
    public data class FaceInstalled(val id: String, val code: Int) : Incoming

    /**
     * Reply to 4/7 (current face) or 4/14 (one face): [face] is null when the reply carried none,
     * then [status] (`Command.100`) may say why.
     */
    public data class FaceInfo(val subtype: Int, val face: WatchFace?, val status: Int? = null) : Incoming

    /** 4/15: a face was switched, removed or changed on the band itself. */
    public data class FaceChanged(val event: FaceEvent) : Incoming

    /** Reply to 20/0. [status] is the reply's `Command.100`, null when absent (see [listAnswer]). */
    public data class AppList(val apps: List<BandApp>, val status: Int? = null) : Incoming {
        /** The band answered with an error: there is no list, not an empty one. */
        public val failed: Boolean get() = status != null && status != 0
    }

    /** Reply to 20/1. [status] 0 means go ahead. [partSize] is the upload part size the band asked for, null when it gave none. */
    public data class AppPrepared(val status: Int, val partSize: Int? = null) : Incoming

    /**
     * 20/2 after an app upload, or a 20/3 answer to an uninstall. For 20/2, [code] is the install
     * result (`QuickApps.INSTALL_*`) and [packageName] the app it is about, each null when the band
     * left it out. A failed install names the app on its own; a successful one names it inside the
     * installed app's entry.
     */
    public data class AppChanged(val subtype: Int, val code: Int? = null, val packageName: String? = null) : Incoming

    /** 20/6: a band app started and asks whether its phone side is there. Answer with 20/7. */
    public class AppStatusRequest(public val packageName: String, public val fingerprint: ByteArray?) : Incoming {
        override fun toString(): String = "AppStatusRequest($packageName)"
        override fun equals(other: Any?): Boolean =
            other is AppStatusRequest && other.packageName == packageName && other.fingerprint.contentEquals(fingerprint)
        override fun hashCode(): Int = packageName.hashCode()
    }

    /** 20/9: a band app sent us [payload] through `system.interconnect`. */
    public class AppMessage(public val packageName: String, public val payload: ByteArray) : Incoming {
        // Length only: the payload can be anything the app shows, including private text.
        override fun toString(): String = "AppMessage($packageName, ${payload.size} bytes)"
        override fun equals(other: Any?): Boolean = other is AppMessage && other.packageName == packageName && other.payload.contentEquals(payload)
        override fun hashCode(): Int = packageName.hashCode() * 31 + payload.contentHashCode()
    }

    // Find
    public data class FindPhone(val start: Boolean) : Incoming
    public data object BandFound : Incoming

    // Phone silent mode
    public data object SilentModeQuery : Incoming
    public data class SilentModeSet(val silent: Boolean) : Incoming

    // Weather and music

    /** The band wants weather for this location (10/3). */
    public data class WeatherRequest(val location: WeatherLocation) : Incoming

    /** Reply to 10/5. [status] 1 means the firmware keeps a single location. */
    public data class WeatherLocations(val locations: List<WeatherLocation>, val status: Int?) : Incoming
    public data object MusicRequest : Incoming
    public data class MediaButton(val key: Int, val volume: Int?) : Incoming

    // Schedule and misc

    /** 17/7: the band asks for the public-holiday calendar of [year]. We don't answer (spec §3.2). */
    public data class HolidayCalendarRequest(val year: Int) : Incoming

    /** Reply to 17/0. [status] is the reply's `Command.100`, null when absent (see [listAnswer]). */
    public data class AlarmList(val alarms: List<BandAlarm>, val max: Int, val status: Int? = null) : Incoming

    /** The band answered an alarm change (or reported one); re-read the list. */
    public data class AlarmsChanged(val subtype: Int, val status: Int?) : Incoming

    /** Reply to 17/10: the band's world clocks as Xiaomi city codes, in its order. [status] as in [AlarmList]. */
    public data class WorldClockList(val codes: List<String>, val status: Int? = null) : Incoming

    /** Reply to 17/11 (add) or 17/13 (remove). [status] 0 OK, 1 failed, 2 full; null when missing. */
    public data class WorldClocksChanged(val subtype: Int, val status: Int?) : Incoming

    /** Reply to 17/14: every entry of the band's task list (reminders and tasks share it). [status] as in [AlarmList]. */
    public data class TaskList(val tasks: List<BandTask>, val max: Int, val status: Int? = null) : Incoming

    /** 17/20 from the band: a task was ticked or unticked there. */
    public data class TaskMarked(val mark: Tasks.Mark) : Incoming

    /** Reply to a task create (17/15: [newId] or [error]), edit (17/17) or delete (17/18). */
    public data class TasksChanged(val subtype: Int, val newId: Int?, val error: Int?) : Incoming

    /**
     * Band messages we read and deliberately leave unanswered: 17/21 (send your MIUI to-dos), a 17/20
     * we couldn't read, and 21/8 (sync MIUI's SOS contacts). See spec-worldclock-reminders.md §4.
     */
    public data class Ignored(val type: Int, val subtype: Int) : Incoming

    /**
     * The band acknowledging something we sent (only type, subtype and a status). [status] 0 is OK.
     * Seen for weather setup (10/6, 10/7, 10/8, 10/10) and as an echo of find band (2/18 with 0).
     */
    public data class Ack(val type: Int, val subtype: Int, val status: Int?) : Incoming

    // Activity sync

    /** Reply to 8/1 ([today]) or 8/2. [ids] is null when the list was malformed. */
    public data class ActivityFileIds(val today: Boolean, val ids: List<ActivityFileId>?) : Incoming
    public data class Realtime(val stats: RealtimeStats) : Incoming

    /** A workout running on the band: GPS request, status or live stats. */
    public data class Workout(val message: WorkoutMessage) : Incoming

    /** 21/2: the band asks for the contact name behind a phone number. */
    public data class ContactLookup(val number: String) : Incoming

    /** Reply to 21/0. [setup] is null when the band sent no emergency setup. */
    public data class EmergencyInfo(val setup: EmergencySetup?) : Incoming

    /** Reply to 21/1. */
    public data class EmergencyChanged(val status: Int?) : Incoming

    /**
     * 21/10: SOS was set off on the band ([sosButton]) or by a fall, and the band asks the phone to text
     * [contacts] numbers its location. Counts only: the numbers are private and we don't text them.
     */
    public data class SosHelp(val contacts: Int, val sosButton: Boolean) : Incoming

    /** 21/11: the band ended a fall-detection alert. */
    public data object SosHelpEnded : Incoming

    /** Reply to 8/20: the band's period history, or null when the reply had none (with [status] if it sent one). */
    public data class CycleRecords(val periods: List<BandPeriod>?, val status: Int?) : Incoming

    /**
     * 23/17 ([start]) or 23/18: the band asks the phone to start or stop sending phone-usage stats
     * (23/19), which it uses for sleep detection. Known, not supported: no reply is sent, and none
     * is expected (spec-band-settings-extra.md §9).
     */
    public data class PhoneUsageRequest(val start: Boolean) : Incoming

    /** 2/42: the wearing mode was changed on the band ([WearMode]: 0 wrist, 1 shoe clip, 2 necklace). */
    public data class WearingMode(val mode: Int) : Incoming

    /** Reply to 2/7: whether the band's camera app works as a Bluetooth (HID) shutter for the phone. */
    public data class CameraRemoteState(val enabled: Boolean) : Incoming

    /** Reply to 2/46. [settings] is null when it carried no System.38 (e.g. a status-only refusal, then [status] says why). */
    public data class VibrationList(val settings: VibrationSettings?, val status: Int?) : Incoming

    /** Reply to 2/59 (play now): the command [status] and the System.43 [ack], whichever the band sent. */
    public data class VibrationPlayed(val status: Int?, val ack: Int?) : Incoming

    /** Reply to 2/62. [space] is null when it carried no usable System.44; then [status] may say why. */
    public data class Storage(val space: StorageSpace?, val status: Int?) : Incoming

    public companion object {
        /** `Command.100` for "not supported" (0 is OK; spec-weather-music-schedule.md). */
        public const val STATUS_NOT_SUPPORTED: Int = 1

        /**
         * What a list read's reply says about the feature: true when the band answered with a list
         * (no status, or 0), false only when it said "not supported" and sent no list, null for any
         * other status (busy, a failure whose meaning isn't known, or a list that came with an error).
         */
        public fun listAnswer(status: Int?, empty: Boolean): Boolean? = when {
            status == null || status == 0 -> true
            status == STATUS_NOT_SUPPORTED && empty -> false
            else -> null
        }

        /** Returns null for commands no feature handles yet, or ones that don't carry what we expect. */
        public fun parse(type: Int, subtype: Int, command: ByteArray): Incoming? = runCatching {
            val cmd = ProtoMessage.parse(command)
            specific(type, subtype, cmd) ?: ack(type, subtype, cmd)
        }.getOrNull()

        private fun ack(type: Int, subtype: Int, cmd: ProtoMessage): Incoming? {
            val fields = cmd.fieldNumbers
            if (fields - setOf(1, 2, STATUS) == emptySet<Int>() && cmd.has(STATUS)) return Ack(type, subtype, cmd.int(STATUS))
            // A setting read answered with an error, even next to an (empty) envelope, is a refusal, not a value.
            val status = cmd.int(STATUS)
            if (SettingKind.forGet(type, subtype) != null && status != null && status != 0) return Ack(type, subtype, status)
            // Setting writes and the quick-reply write are answered with an (often empty) echo of the body.
            if (SettingKind.forSet(type, subtype) != null ||
                (type == Alerts.TYPE_NOTIFICATION && subtype == Alerts.SUB_CANNED_SET)
            ) {
                return Ack(type, subtype, cmd.int(STATUS) ?: 0)
            }
            // Camera remote write: answered with a status, maybe with an echo of the body.
            if (type == Alerts.TYPE_SYSTEM && subtype == CameraRemote.SUB_SET) return Ack(type, subtype, cmd.int(STATUS) ?: 0)
            // Find band: the band echoes our start (SYS_FIND_DEVICE = 0) straight back.
            if (type == Alerts.TYPE_SYSTEM && subtype == Alerts.SYS_FIND_BAND &&
                cmd.message(Alerts.F_COMMAND_SYSTEM)?.int(Alerts.SYS_FIND_DEVICE) == 0
            ) {
                return Ack(type, subtype, 0)
            }
            return null
        }

        private fun specific(type: Int, subtype: Int, cmd: ProtoMessage): Incoming? = run {
            SettingKind.forGet(type, subtype)?.let { kind ->
                // A read the band refuses comes back with a status, maybe with an empty setting message.
                return@run DeviceSettings.parse(kind, cmd)?.let { Setting(kind, it) }
                    ?: cmd.int(STATUS)?.takeIf { it != 0 }?.let { Ack(type, subtype, it) }
            }
            if (type == ActivitySync.TYPE) {
                when (subtype) {
                    ActivitySync.SUB_TODAY, ActivitySync.SUB_PAST ->
                        return@run ActivityFileIds(subtype == ActivitySync.SUB_TODAY, ActivitySync.parseIds(cmd))
                    ActivitySync.SUB_REALTIME -> return@run ActivitySync.parseRealtime(cmd)?.let(::Realtime)
                    LiveWorkout.SUB_OPEN, LiveWorkout.SUB_STATUS, LiveWorkout.SUB_STATS -> return@run LiveWorkout.parse(subtype, cmd)?.let(::Workout)
                    CycleSync.SUB_RECORDS -> return@run CycleRecords(CycleSync.parseRecords(cmd.message(ActivitySync.F_HEALTH)), cmd.int(STATUS))
                    // Sleep results and HRV written to the band: a status, maybe with an echo of the body.
                    BandSleep.SUB_RESULT, BandSleep.SUB_HRV -> return@run Ack(type, subtype, cmd.int(STATUS) ?: 0)
                    CycleSync.SUB_CONFIG, CycleSync.SUB_PREDICT, CycleSync.SUB_REMINDERS -> return@run Ack(type, subtype, cmd.int(STATUS) ?: 0)
                }
            }
            if (type == Alerts.TYPE_SYSTEM) {
                when (subtype) {
                    Vibration.SUB_LIST -> return@run VibrationList(Vibration.parse(cmd.message(Alerts.F_COMMAND_SYSTEM)), cmd.int(STATUS))
                    Vibration.SUB_PLAY -> return@run VibrationPlayed(cmd.int(STATUS), Vibration.ack(cmd.message(Alerts.F_COMMAND_SYSTEM)))
                    BandStorage.SUB_GET -> return@run Storage(BandStorage.parse(cmd.message(Alerts.F_COMMAND_SYSTEM)), cmd.int(STATUS))
                }
            }
            when (type) {
                Alerts.TYPE_NOTIFICATION -> notification(subtype, cmd.message(Alerts.F_COMMAND_NOTIFICATION))
                Alerts.TYPE_SYSTEM -> system(subtype, cmd.message(Alerts.F_COMMAND_SYSTEM))
                Weather.TYPE -> weather(subtype, cmd.message(Weather.F_COMMAND), cmd.int(STATUS))
                Music.TYPE -> music(subtype, cmd.message(Music.F_COMMAND))
                Phonebook.TYPE -> phonebook(subtype, cmd.message(Phonebook.F_COMMAND), cmd.int(STATUS))
                DataUpload.TYPE -> when (subtype) {
                    DataUpload.SUB_UPLOAD -> DataUpload.parseAck(cmd)?.let(::UploadAnswer)
                    DataUpload.SUB_CONTROL ->
                        UploadCancelled.takeIf { cmd.message(DataUpload.F_COMMAND)?.message(3)?.int(1) == DataUpload.CONTROL_BAND_CANCELLED }
                    else -> null
                }
                Watchfaces.TYPE -> cmd.message(Watchfaces.F_COMMAND).let { f ->
                    when (subtype) {
                        Watchfaces.SUB_LIST -> FaceList(Watchfaces.parseList(f), Watchfaces.parseNextIndex(f), cmd.int(STATUS))
                        Watchfaces.SUB_SET, Watchfaces.SUB_DELETE -> FaceAnswer(subtype, f?.bool(Watchfaces.F_OK) ?: false)
                        Watchfaces.SUB_PREPARE -> {
                            val reply = f?.message(Watchfaces.F_PREPARE_REPLY)
                            FacePrepared(
                                status = f?.int(Watchfaces.F_STATUS) ?: reply?.int(2) ?: cmd.int(STATUS) ?: -1,
                                canReplace = reply?.bool(5) ?: false,
                                partSize = reply?.int(4)?.takeIf { it > 0 },
                                id = reply?.string(1)?.takeIf { it.isNotEmpty() },
                            )
                        }
                        Watchfaces.SUB_RESULT -> f?.message(Watchfaces.F_RESULT)?.let { FaceInstalled(it.string(1).orEmpty(), it.int(2) ?: -1) }
                        Watchfaces.SUB_GET_CURRENT, Watchfaces.SUB_GET_ONE ->
                            FaceInfo(subtype, f?.message(Watchfaces.F_FACE)?.let(Watchfaces::parseFace), cmd.int(STATUS))
                        Watchfaces.SUB_FACE_EVENT -> Watchfaces.parseEvent(f)?.let(::FaceChanged)
                        else -> null
                    }
                }
                QuickApps.TYPE -> cmd.message(QuickApps.F_COMMAND).let { r ->
                    when (subtype) {
                        QuickApps.SUB_LIST -> AppList(QuickApps.parseList(r), cmd.int(STATUS))
                        QuickApps.SUB_PREPARE -> r?.message(3).let { p ->
                            AppPrepared(p?.int(1) ?: cmd.int(STATUS) ?: -1, p?.int(2)?.takeIf { it > 0 })
                        }
                        QuickApps.SUB_INSTALLED -> r?.message(QuickApps.F_INSTALL_RESULT).let {
                            AppChanged(subtype, it?.int(1), it?.string(2) ?: it?.message(3)?.string(1))
                        }
                        QuickApps.SUB_UNINSTALL -> AppChanged(subtype)
                        QuickApps.SUB_STATUS_REQUEST -> r?.message(5)?.let { ref -> ref.string(1)?.let { AppStatusRequest(it, ref.bytes(2)) } }
                        QuickApps.SUB_UNKNOWN_10 -> Ignored(type, subtype)
                        QuickApps.SUB_MESSAGE_FROM_BAND -> r?.message(9)?.let { m ->
                            m.message(1)?.string(1)?.let { AppMessage(it, m.bytes(2) ?: ByteArray(0)) }
                        }
                        else -> null
                    }
                }
                TYPE_INTERCONNECTION -> when (subtype) {
                    SUB_REGISTER_PHONE_USAGE -> PhoneUsageRequest(start = true)
                    SUB_UNREGISTER_PHONE_USAGE -> PhoneUsageRequest(start = false)
                    else -> null
                }
                TYPE_SCHEDULE -> when (subtype) {
                    SUB_HOLIDAY -> cmd.message(F_SCHEDULE)?.message(F_HOLIDAY)?.int(1)?.let(::HolidayCalendarRequest)
                    Alarms.SUB_LIST -> Alarms.parseList(cmd.message(F_SCHEDULE) ?: return@run AlarmList(emptyList(), 0, cmd.int(STATUS)))
                        .let { (alarms, max) -> AlarmList(alarms, max, cmd.int(STATUS)) }
                    in ALARM_CHANGES -> AlarmsChanged(subtype, cmd.int(STATUS))
                    WorldClocks.SUB_LIST -> WorldClockList(WorldClocks.parseList(cmd.message(F_SCHEDULE)), cmd.int(STATUS))
                    WorldClocks.SUB_ADD, WorldClocks.SUB_REMOVE ->
                        WorldClocksChanged(subtype, cmd.message(F_SCHEDULE)?.int(WorldClocks.F_STATUS) ?: cmd.int(STATUS))
                    Tasks.SUB_LIST -> Tasks.parseList(cmd.message(F_SCHEDULE), java.time.ZoneId.systemDefault())
                        .let { (list, max) -> TaskList(list, max, cmd.int(STATUS)) }
                    Tasks.SUB_CREATE, Tasks.SUB_EDIT, Tasks.SUB_DELETE -> cmd.message(F_SCHEDULE).let {
                        TasksChanged(subtype, it?.int(Tasks.F_ACK_ID), it?.int(Tasks.F_ERROR) ?: cmd.int(STATUS))
                    }
                    Tasks.SUB_MARK -> Tasks.parseMark(cmd.message(F_SCHEDULE))?.let(::TaskMarked) ?: Ignored(type, subtype)
                    SUB_TODO_REQUEST -> Ignored(type, subtype)
                    else -> null
                }
                else -> null
            }
        }

        private fun notification(subtype: Int, n: ProtoMessage?): Incoming? = when (subtype) {
            Alerts.SUB_CALL_REJECT -> RejectCall
            Alerts.SUB_CALL_MUTE -> MuteCall
            Alerts.SUB_DISMISS -> n?.message(Alerts.F_DISMISS)?.messages(1)?.map(::ref)?.let(::DismissedOnBand)
            Alerts.SUB_OPEN_ON_PHONE -> n?.message(Alerts.F_OPEN_ON_PHONE)?.let { OpenOnPhone(ref(it)) }
            Alerts.SUB_SMS_REPLY -> smsReply(n)
            Alerts.SUB_ICON_QUERY -> n?.message(Alerts.F_ICON_QUERY)?.string(1)?.let(::IconQuery)
            Alerts.SUB_ICON -> n?.message(Alerts.F_ICON_REQUEST)?.let {
                IconRequest(ok = (it.int(1) ?: 0) == 0, pixelFormat = it.int(2) ?: -1, size = it.int(3) ?: 0)
            }
            Alerts.SUB_CANNED_GET -> n?.message(Alerts.F_CANNED)?.let {
                CannedReplies(replies = it.strings(2), min = it.int(1) ?: 0, max = it.int(3) ?: 0)
            }
            else -> null
        }

        private fun smsReply(n: ProtoMessage?): SmsReply {
            val bytes = n?.bytes(Alerts.F_SMS_REPLY) ?: return SmsReply(null, null, shape = "no reply field; notification fields ${n?.fieldNumbers?.sorted()}")
            val r = ProtoMessage.parse(bytes)
            val values = r.fieldNumbers.mapNotNull { f -> r.uint(f)?.let { f to it } }.toMap()
            val texts = r.fieldNumbers.filter { it !in values }.mapNotNull { f -> r.string(f)?.let { f to it } }.toMap()
            val others = (n.fieldNumbers - Alerts.F_SMS_REPLY).sorted()
            val shape = ProtoDump.describe(bytes, redact = true).replace('\n', ' ') + if (others.isEmpty()) "" else "; also notification fields $others"
            return SmsReply(number = r.string(4), message = r.string(2), values = values, texts = texts, shape = shape)
        }

        private fun phonebook(subtype: Int, p: ProtoMessage?, status: Int?): Incoming? = when (subtype) {
            Phonebook.SUB_LOOKUP -> p?.string(Phonebook.F_NUMBER)?.let(::ContactLookup)
            EmergencySos.SUB_GET -> EmergencyInfo(EmergencySos.parse(p))
            EmergencySos.SUB_SET -> EmergencyChanged(status)
            EmergencySos.SUB_HELP -> p?.message(EmergencySos.F_HELP)?.let { SosHelp(it.strings(1).size, it.int(2) == 1) }
            EmergencySos.SUB_HELP_ENDED -> SosHelpEnded
            // "Sync the phone's MIUI SOS contacts": MIUI only.
            EmergencySos.SUB_MIUI_SOS -> Ignored(Phonebook.TYPE, subtype)
            else -> null
        }

        private fun system(subtype: Int, s: ProtoMessage?): Incoming? = when (subtype) {
            Alerts.SYS_FIND_PHONE -> s?.int(Alerts.SYS_FIND_DEVICE)?.let { FindPhone(start = it == 0) }
            // The band's own 2/18 means the user tapped "found it"; a 0 would just echo our start.
            Alerts.SYS_FIND_BAND -> BandFound.takeIf { s != null && s.int(Alerts.SYS_FIND_DEVICE) != 0 }
            Alerts.SYS_SILENT_QUERY -> SilentModeQuery
            Alerts.SYS_SILENT_FROM_BAND ->
                // proto2 may leave out a false bool, so a present mode without the field means "not silent".
                s?.message(Alerts.SYS_SILENT_SET)?.message(1)?.let { SilentModeSet(it.bool(1) ?: false) }
            SYS_MISC_FROM_BAND -> s?.message(SYS_MISC)?.message(3)?.let { WearingMode(it.int(1) ?: 0) }
            CameraRemote.SUB_GET -> CameraRemote.enabled(s)?.let(::CameraRemoteState)
            else -> null
        }

        private fun weather(subtype: Int, w: ProtoMessage?, status: Int?): Incoming? = when (subtype) {
            Weather.SUB_REQUEST -> w?.message(Weather.F_LOCATION)?.let { WeatherRequest(location(it)) }
            Weather.SUB_GET_LOCATIONS ->
                WeatherLocations(w?.message(Weather.F_LOCATIONS)?.messages(1)?.map(::location).orEmpty(), status)
            else -> null
        }

        private fun music(subtype: Int, m: ProtoMessage?): Incoming? = when (subtype) {
            Music.SUB_REQUEST -> MusicRequest
            Music.SUB_KEY -> m?.message(2)?.let { MediaButton(key = it.int(1) ?: -1, volume = it.int(2)) }
            else -> null
        }

        private fun location(m: ProtoMessage) = WeatherLocation(code = m.string(1).orEmpty(), name = m.string(2).orEmpty())

        private const val STATUS = 100
        private const val TYPE_SCHEDULE = 17
        private const val TYPE_INTERCONNECTION = 23
        private const val SUB_REGISTER_PHONE_USAGE = 17
        private const val SUB_UNREGISTER_PHONE_USAGE = 18
        private val ALARM_CHANGES = setOf(Alarms.SUB_CREATE, Alarms.SUB_EDIT, 3, Alarms.SUB_DELETE, Alarms.SUB_TOGGLE)
        private const val SUB_HOLIDAY = 7
        private const val SUB_TODO_REQUEST = 21
        private const val F_SCHEDULE = 19
        private const val F_HOLIDAY = 7
        private const val SYS_MISC_FROM_BAND = 42
        private const val SYS_MISC = 35

        private fun ref(m: ProtoMessage) =
            NotificationRef(id = m.int(1) ?: -1, packageName = m.string(2).orEmpty(), key = m.string(4)?.takeIf { it.isNotEmpty() })
    }
}
