package club.touchtech.openmemeband.health

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import androidx.health.connect.client.records.ExerciseSessionRecord as E
import club.touchtech.openmemeband.BuildConfig
import club.touchtech.openmemeband.data.KeyVault
import club.touchtech.openmemeband.diagnostics.LogBook
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Sends workouts to Strava as FIT files, through the user's own Strava API app.
 *
 * Strava's token exchange needs the app's client secret, and an open-source APK can't keep one,
 * so each user creates a free API app at strava.com/settings/api and enters its ID and secret
 * here. Strava lets such an app serve its owner ("single player mode"), which is all we need.
 *
 * The secret and the refresh token are sealed with the phone's Keystore and left out of backups.
 * Nothing goes to Strava until the user connects; after that, new workouts go automatically if
 * they leave auto-upload on, and any workout can be sent from its page.
 */
class StravaSync(context: Context, private val store: HealthStore) {
    data class Status(
        val clientId: String? = null,
        val hasSecret: Boolean = false,
        val connected: Boolean = false,
        val athlete: String? = null,
        val autoUpload: Boolean = true,
        val busy: Boolean = false,
        val lastMillis: Long? = null,
        val lastResult: String? = null,
        /** Workout start → Strava activity id, for workouts that are on Strava. */
        val uploaded: Map<Long, Long> = emptyMap(),
    ) {
        val hasApp: Boolean get() = clientId != null && hasSecret
    }

    /** What happened to one workout. */
    sealed interface Upload {
        data class Done(val activityId: Long) : Upload

        /** Strava already had it (the same file, or another activity at the same time). */
        data class AlreadyThere(val activityId: Long?) : Upload

        /** Worth trying again later: no network, rate limit, Strava busy. */
        data class Later(val reason: String) : Upload

        /** Strava refused this workout; trying again won't help. */
        data class Refused(val reason: String) : Upload

        data object NotConnected : Upload
    }

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val lock = Mutex()

    /** Held by the automatic run, so a sync that ends during one doesn't start another. */
    private val autoRun = Mutex()
    private val _status = MutableStateFlow(read())
    val status: StateFlow<Status> = _status.asStateFlow()

    private fun read(busy: Boolean = false) = Status(
        clientId = prefs.getString(K_CLIENT_ID, null),
        hasSecret = prefs.contains(K_SECRET),
        connected = prefs.contains(K_REFRESH),
        athlete = prefs.getString(K_ATHLETE, null),
        autoUpload = prefs.getBoolean(K_AUTO, true),
        busy = busy,
        lastMillis = prefs.getLong(K_LAST, 0L).takeIf { it > 0 },
        lastResult = prefs.getString(K_RESULT, null),
        uploaded = decodeUploaded(prefs.getString(K_UPLOADED, null)),
    )

    private fun refresh() {
        _status.value = read(_status.value.busy)
    }

    private fun busy(on: Boolean) {
        _status.value = _status.value.copy(busy = on)
    }

    // ------------------------------------------------------------------ Setup

    /** Saves the user's Strava API app. A different app signs out of the old one. */
    fun saveApp(clientId: String, secret: String) {
        val id = clientId.trim()
        val s = secret.trim()
        require(id.isNotEmpty() && s.isNotEmpty())
        val changed = id != prefs.getString(K_CLIENT_ID, null)
        prefs.edit().apply {
            putString(K_CLIENT_ID, id)
            putString(K_SECRET, KeyVault.seal(s))
            if (changed) clearTokens(this)
        }.apply()
        refresh()
    }

    /** Forgets the API app and the sign-in. Upload history is kept, so nothing is sent twice. */
    fun forgetApp() {
        prefs.edit().apply {
            remove(K_CLIENT_ID)
            remove(K_SECRET)
            clearTokens(this)
        }.apply()
        refresh()
    }

    fun setAutoUpload(on: Boolean) {
        prefs.edit().putBoolean(K_AUTO, on).apply()
        refresh()
    }

    /** Opens Strava's consent page: the Strava app when installed, the browser otherwise. */
    fun authorizeIntent(): Intent? {
        val id = prefs.getString(K_CLIENT_ID, null) ?: return null
        val state = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        prefs.edit().putString(K_STATE, state).apply()
        val uri = Uri.parse(AUTHORIZE).buildUpon()
            .appendQueryParameter("client_id", id)
            .appendQueryParameter("redirect_uri", REDIRECT)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("approval_prompt", "auto")
            .appendQueryParameter("scope", SCOPE)
            .appendQueryParameter("state", state)
            .build()
        return Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Whether [uri] is Strava sending the user back to us. */
    fun isCallback(uri: Uri?): Boolean = uri != null && uri.scheme == BuildConfig.STRAVA_SCHEME && uri.host == REDIRECT_HOST

    /** Finishes signing in from Strava's redirect. Returns a line for the user. */
    suspend fun finishAuthorization(uri: Uri): String = lock.withLock {
        val expected = prefs.getString(K_STATE, null)
        prefs.edit().remove(K_STATE).apply()
        val message = when {
            uri.getQueryParameter("error") != null -> "Strava sign-in was cancelled"
            expected == null || uri.getQueryParameter("state") != expected -> "Strava sign-in didn't match; try again"
            uri.getQueryParameter("scope")?.split(',', ' ')?.contains("activity:write") != true ->
                "Allow \"Upload your activities\" on Strava's page to connect"
            else -> {
                val code = uri.getQueryParameter("code")
                if (code == null) {
                    "Strava sign-in didn't finish; try again"
                } else {
                    busy(true)
                    try {
                        exchange(code)
                    } finally {
                        busy(false)
                    }
                }
            }
        }
        result(message)
        message
    }

    private suspend fun exchange(code: String): String {
        val id = prefs.getString(K_CLIENT_ID, null) ?: return "Enter your Strava API app first"
        val secret = secret() ?: return "Enter your Strava client secret again"
        val response = runCatching {
            withContext(Dispatchers.IO) {
                post(TOKEN, mapOf("client_id" to id, "client_secret" to secret, "code" to code, "grant_type" to "authorization_code"))
            }
        }.getOrElse { return "Couldn't reach Strava: ${it.javaClass.simpleName}" }
        if (response.code != 200) {
            LogBook.w("Strava: token exchange failed with HTTP ${response.code}")
            return if (response.code == 400 || response.code == 401) {
                "Strava refused the sign-in. Check the client ID and secret, and that the app's callback domain is localhost"
            } else {
                "Strava sign-in failed (HTTP ${response.code})"
            }
        }
        val json = runCatching { JSONObject(response.body) }.getOrElse { return "Strava sent an unexpected answer" }
        val athlete = json.optJSONObject("athlete")?.let { a ->
            listOf(a.optString("firstname"), a.optString("lastname")).filter { it.isNotBlank() }.joinToString(" ").ifBlank { null }
        }
        saveTokens(json)
        prefs.edit().apply {
            if (athlete != null) putString(K_ATHLETE, athlete) else remove(K_ATHLETE)
            putLong(K_CONNECTED_AT, System.currentTimeMillis() / 1000)
        }.apply()
        refresh()
        LogBook.i("Strava: connected")
        // Without the name: the last result goes into the log the user can share.
        return "Connected to Strava"
    }

    /** Signs out: tells Strava to drop our tokens, then forgets them here. */
    suspend fun disconnect(): String = lock.withLock {
        busy(true)
        try {
            val id = prefs.getString(K_CLIENT_ID, null)
            val secret = secret()
            val token = prefs.getString(K_REFRESH, null)?.let(KeyVault::open)
            if (id != null && secret != null && token != null) {
                // Best effort: if it fails the tokens still go from this phone, and the user can
                // revoke access on strava.com.
                runCatching {
                    val basic = Base64.encodeToString("$id:$secret".toByteArray(), Base64.NO_WRAP)
                    withContext(Dispatchers.IO) { post(REVOKE, mapOf("token" to token, "token_type_hint" to "refresh_token"), "Basic $basic") }
                }.onFailure { LogBook.w("Strava: revoke failed", it) }
            }
            prefs.edit().apply { clearTokens(this) }.apply()
            refresh()
            LogBook.i("Strava: disconnected")
            "Disconnected from Strava"
        } finally {
            busy(false)
        }
    }

    // ------------------------------------------------------------------ Uploads

    /**
     * After a sync: sends workouts that ended since the user connected and aren't on Strava yet.
     * Older workouts only go when sent by hand, so connecting never floods Strava with history.
     */
    suspend fun uploadNew() {
        if (!autoRun.tryLock()) return
        try {
            uploadDue()
        } finally {
            autoRun.unlock()
        }
    }

    private suspend fun uploadDue() {
        val s = _status.value
        if (!s.connected || !s.autoUpload) return
        val since = prefs.getLong(K_CONNECTED_AT, Long.MAX_VALUE)
        val skipped = prefs.getStringSet(K_SKIPPED, emptySet()).orEmpty()
        val now = System.currentTimeMillis() / 1000
        val due = withContext(Dispatchers.IO) { store.workouts() }
            .filter { it.end >= since && it.end <= now - SETTLE_S && it.start !in s.uploaded && it.start.toString() !in skipped }
            .sortedBy { it.start }
            .take(MAX_PER_RUN)
        if (due.isEmpty()) return
        var sent = 0
        var already = 0
        var lastProblem: String? = null
        for (w in due) {
            when (val r = upload(w.start, auto = true)) {
                is Upload.Done -> sent++
                is Upload.AlreadyThere -> already++
                is Upload.Refused -> lastProblem = r.reason
                is Upload.Later -> {
                    lastProblem = r.reason
                    break
                }
                Upload.NotConnected -> return
            }
        }
        val parts = listOfNotNull(
            "Sent $sent workout${if (sent == 1) "" else "s"} to Strava".takeIf { sent > 0 },
            "$already already there".takeIf { already > 0 },
            lastProblem,
        )
        if (parts.isNotEmpty()) result(parts.joinToString("; "))
    }

    /** Sends one workout. [auto] marks refusals so the automatic run doesn't retry them. */
    suspend fun upload(workoutStart: Long, auto: Boolean = false): Upload = lock.withLock {
        if (prefs.getString(K_REFRESH, null) == null) return@withLock Upload.NotConnected
        busy(true)
        try {
            val r = runCatching { send(workoutStart) }.getOrElse {
                LogBook.w("Strava: upload failed", it)
                if (it is IOException) Upload.Later("Couldn't reach Strava") else Upload.Refused("Upload failed: ${it.javaClass.simpleName}")
            }
            when (r) {
                is Upload.Done -> remember(workoutStart, r.activityId)
                is Upload.AlreadyThere -> remember(workoutStart, r.activityId ?: 0L)
                is Upload.Refused -> if (auto) {
                    prefs.edit().putStringSet(K_SKIPPED, prefs.getStringSet(K_SKIPPED, emptySet()).orEmpty() + workoutStart.toString()).apply()
                }
                else -> Unit
            }
            if (!auto) result(describe(r))
            LogBook.i("Strava: workout ${r.javaClass.simpleName}")
            r
        } finally {
            busy(false)
        }
    }

    fun describe(r: Upload): String = when (r) {
        is Upload.Done -> "Sent to Strava"
        is Upload.AlreadyThere -> "Already on Strava"
        is Upload.Later -> r.reason
        is Upload.Refused -> r.reason
        Upload.NotConnected -> "Connect Strava first"
    }

    private suspend fun send(workoutStart: Long): Upload {
        val (w, fit) = withContext(Dispatchers.IO) {
            val w = store.workout(workoutStart) ?: return@withContext null
            val route = if (Sports.hasRoute(w)) store.route(w.start) else emptyList()
            w to RouteExport.fit(w, route, store.samples(w.start))
        } ?: return Upload.Refused("This workout is no longer on the phone")
        val fields = mapOf(
            "data_type" to "fit",
            "external_id" to "openmemeband-${w.start}.fit",
            "sport_type" to sportType(Sports.of(w)),
        )
        var response = authorized { token -> multipart(UPLOADS, fields, "workout.fit", fit, token) } ?: return Upload.NotConnected
        if (response.code == 429) return Upload.Later("Strava's rate limit was reached; workouts will go later")
        if (response.code >= 500) return Upload.Later("Strava is busy (HTTP ${response.code}); workouts will go later")
        val json = runCatching { JSONObject(response.body) }.getOrNull()
        if (response.code != 201 || json == null) {
            return outcome(json) ?: Upload.Refused("Strava refused the workout (HTTP ${response.code})")
        }
        outcome(json)?.let { return it }
        val uploadId = json.optString("id_str").ifEmpty { json.optLong("id").toString() }
        // Strava processes the file in the background, usually within 2 seconds.
        repeat(POLLS) {
            delay(POLL_MS)
            response = authorized { token -> get("$UPLOADS/$uploadId", token) } ?: return Upload.NotConnected
            if (response.code == 429) return Upload.Later("Strava's rate limit was reached; check Strava later")
            if (response.code == 200) {
                runCatching { JSONObject(response.body) }.getOrNull()?.let { outcome(it) }?.let { return it }
            }
        }
        return Upload.Later("Strava is still processing the workout; check Strava in a minute")
    }

    /** Reads an upload's state: done, duplicate, refused, or null while processing. */
    private fun outcome(json: JSONObject?): Upload? {
        if (json == null) return null
        val error = json.optString("error").takeIf { it.isNotBlank() && it != "null" }
        if (error != null) {
            DUPLICATE.find(error)?.let { return Upload.AlreadyThere(it.groupValues[1].toLongOrNull()) }
            return Upload.Refused("Strava: $error")
        }
        val activity = json.optLong("activity_id", 0L)
        return if (activity > 0) Upload.Done(activity) else null
    }

    private fun remember(workoutStart: Long, activityId: Long) {
        val map = decodeUploaded(prefs.getString(K_UPLOADED, null)) + (workoutStart to activityId)
        prefs.edit().putString(K_UPLOADED, map.entries.joinToString(",") { "${it.key}:${it.value}" }).apply()
        refresh()
    }

    private fun result(line: String) {
        prefs.edit().putLong(K_LAST, System.currentTimeMillis()).putString(K_RESULT, line).apply()
        refresh()
    }

    // ------------------------------------------------------------------ Tokens

    private fun secret(): String? = prefs.getString(K_SECRET, null)?.let(KeyVault::open)

    /** Runs [call] with a fresh access token, refreshing once if Strava says it's no longer valid. */
    private suspend fun authorized(call: (String) -> Response): Response? {
        val token = accessToken(force = false) ?: return null
        val first = withContext(Dispatchers.IO) { call(token) }
        if (first.code != 401) return first
        val again = accessToken(force = true) ?: return null
        return withContext(Dispatchers.IO) { call(again) }
    }

    /** A valid access token, refreshed when it has under 5 minutes left; null when signed out. */
    private suspend fun accessToken(force: Boolean): String? {
        val expires = prefs.getLong(K_EXPIRES, 0L)
        val cached = prefs.getString(K_ACCESS, null)?.let(KeyVault::open)
        if (!force && cached != null && expires - 300 > System.currentTimeMillis() / 1000) return cached
        val id = prefs.getString(K_CLIENT_ID, null) ?: return null
        val secret = secret() ?: return null
        val refresh = prefs.getString(K_REFRESH, null)?.let(KeyVault::open) ?: return null
        val response = withContext(Dispatchers.IO) {
            post(TOKEN, mapOf("client_id" to id, "client_secret" to secret, "grant_type" to "refresh_token", "refresh_token" to refresh))
        }
        if (response.code == 400 || response.code == 401) {
            // The user revoked access on strava.com, or the API app changed.
            LogBook.w("Strava: refresh refused (HTTP ${response.code}); signed out")
            prefs.edit().apply { clearTokens(this) }.apply()
            result("Strava access ended; connect again")
            return null
        }
        if (response.code != 200) throw IOException("token refresh HTTP ${response.code}")
        saveTokens(JSONObject(response.body))
        return prefs.getString(K_ACCESS, null)?.let(KeyVault::open)
    }

    /**
     * Strava may hand out a new refresh token at any refresh, and the old one stops working at once,
     * so this writes synchronously: losing it to a crash would sign the user out.
     */
    private fun saveTokens(json: JSONObject) {
        prefs.edit()
            .putString(K_ACCESS, KeyVault.seal(json.getString("access_token")))
            .putString(K_REFRESH, KeyVault.seal(json.getString("refresh_token")))
            .putLong(K_EXPIRES, json.getLong("expires_at"))
            .commit()
    }

    private fun clearTokens(edit: android.content.SharedPreferences.Editor) {
        edit.remove(K_ACCESS).remove(K_REFRESH).remove(K_EXPIRES).remove(K_ATHLETE).remove(K_CONNECTED_AT).remove(K_STATE)
    }

    // ------------------------------------------------------------------ HTTP

    private class Response(val code: Int, val body: String)

    private fun open(url: String, method: String, auth: String?): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("User-Agent", "OpenMemeBand")
            setRequestProperty("Accept", "application/json")
            if (auth != null) setRequestProperty("Authorization", auth)
        }

    private fun finish(conn: HttpURLConnection): Response = try {
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        Response(code, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
    } finally {
        conn.disconnect()
    }

    private fun post(url: String, form: Map<String, String>, auth: String? = null): Response {
        val body = form.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }.toByteArray()
        val conn = open(url, "POST", auth).apply {
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setFixedLengthStreamingMode(body.size)
        }
        conn.outputStream.use { it.write(body) }
        return finish(conn)
    }

    private fun get(url: String, token: String): Response = finish(open(url, "GET", "Bearer $token"))

    private fun multipart(url: String, fields: Map<String, String>, fileName: String, file: ByteArray, token: String): Response {
        val boundary = "omb" + System.nanoTime().toString(16)
        val body = ByteArrayOutputStream().apply {
            fun line(text: String) = write("$text\r\n".toByteArray())
            fields.forEach { (k, v) ->
                line("--$boundary")
                line("Content-Disposition: form-data; name=\"$k\"")
                line("")
                line(v)
            }
            line("--$boundary")
            line("Content-Disposition: form-data; name=\"file\"; filename=\"$fileName\"")
            line("Content-Type: application/octet-stream")
            line("")
            write(file)
            line("")
            line("--$boundary--")
        }.toByteArray()
        val conn = open(url, "POST", "Bearer $token").apply {
            doOutput = true
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setFixedLengthStreamingMode(body.size)
        }
        conn.outputStream.use { it.write(body) }
        return finish(conn)
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    companion object {
        private const val PREFS = "strava"
        private const val K_CLIENT_ID = "client_id"
        private const val K_SECRET = "client_secret"
        private const val K_ACCESS = "access"
        private const val K_REFRESH = "refresh"
        private const val K_EXPIRES = "expires_at"
        private const val K_ATHLETE = "athlete"
        private const val K_AUTO = "auto"
        private const val K_CONNECTED_AT = "connected_at"
        private const val K_STATE = "state"
        private const val K_LAST = "last"
        private const val K_RESULT = "result"
        private const val K_UPLOADED = "uploaded"
        private const val K_SKIPPED = "skipped"

        private const val AUTHORIZE = "https://www.strava.com/oauth/mobile/authorize"
        private const val TOKEN = "https://www.strava.com/oauth/token"
        private const val REVOKE = "https://www.strava.com/oauth/revoke"
        private const val UPLOADS = "https://www.strava.com/api/v3/uploads"
        private const val SCOPE = "read,activity:write"
        private const val REDIRECT_HOST = "localhost"

        /** Strava sends the user back here; the callback domain of the user's API app must be "localhost". */
        val REDIRECT: String = "${BuildConfig.STRAVA_SCHEME}://$REDIRECT_HOST/strava"

        /** The callback domain users enter on Strava's API settings page. */
        const val CALLBACK_DOMAIN = REDIRECT_HOST
        const val API_SETTINGS_URL = "https://www.strava.com/settings/api"

        private const val MAX_PER_RUN = 10
        private const val SETTLE_S = 60L
        private const val POLLS = 8
        private const val POLL_MS = 1_500L

        /** "x.fit duplicate of activity 123", sometimes with the id inside an HTML link. */
        private val DUPLICATE = Regex("duplicate of\\D*?(\\d+)")

        fun activityUrl(id: Long) = "https://www.strava.com/activities/$id"

        private fun decodeUploaded(text: String?): Map<Long, Long> = text.orEmpty().split(',').mapNotNull { e ->
            val (k, v) = e.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
            (k.toLongOrNull() ?: return@mapNotNull null) to (v.toLongOrNull() ?: 0L)
        }.toMap()

        /** Strava's sport_type for one of our sports; "Workout" when Strava has no match. */
        internal fun sportType(sport: Sports.Sport): String = BY_NAME[sport.name] ?: when (sport.healthConnect) {
            E.EXERCISE_TYPE_RUNNING, E.EXERCISE_TYPE_RUNNING_TREADMILL -> "Run"
            E.EXERCISE_TYPE_WALKING -> "Walk"
            E.EXERCISE_TYPE_HIKING -> "Hike"
            E.EXERCISE_TYPE_BIKING, E.EXERCISE_TYPE_BIKING_STATIONARY -> "Ride"
            E.EXERCISE_TYPE_SWIMMING_POOL, E.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "Swim"
            E.EXERCISE_TYPE_ELLIPTICAL -> "Elliptical"
            E.EXERCISE_TYPE_ROWING, E.EXERCISE_TYPE_ROWING_MACHINE -> "Rowing"
            E.EXERCISE_TYPE_STAIR_CLIMBING, E.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE -> "StairStepper"
            E.EXERCISE_TYPE_YOGA -> "Yoga"
            E.EXERCISE_TYPE_PILATES -> "Pilates"
            E.EXERCISE_TYPE_STRENGTH_TRAINING, E.EXERCISE_TYPE_WEIGHTLIFTING, E.EXERCISE_TYPE_CALISTHENICS -> "WeightTraining"
            E.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING, E.EXERCISE_TYPE_BOOT_CAMP -> "HighIntensityIntervalTraining"
            E.EXERCISE_TYPE_ROCK_CLIMBING -> "RockClimbing"
            E.EXERCISE_TYPE_SKIING -> "AlpineSki"
            E.EXERCISE_TYPE_SNOWBOARDING -> "Snowboard"
            E.EXERCISE_TYPE_ICE_SKATING -> "IceSkate"
            E.EXERCISE_TYPE_SKATING -> "InlineSkate"
            E.EXERCISE_TYPE_SURFING -> "Surfing"
            E.EXERCISE_TYPE_PADDLING -> "Kayaking"
            E.EXERCISE_TYPE_SAILING -> "Sail"
            E.EXERCISE_TYPE_GOLF -> "Golf"
            E.EXERCISE_TYPE_TENNIS -> "Tennis"
            E.EXERCISE_TYPE_TABLE_TENNIS -> "TableTennis"
            E.EXERCISE_TYPE_BADMINTON -> "Badminton"
            E.EXERCISE_TYPE_SQUASH -> "Squash"
            E.EXERCISE_TYPE_SOCCER -> "Soccer"
            else -> "Workout"
        }

        /** Sports whose Health Connect type is broader than what Strava can tell apart. */
        private val BY_NAME = mapOf(
            "Trail run" to "TrailRun",
            "Cross-country skiing" to "NordicSki",
            "Paddleboarding" to "StandUpPaddling",
            "Skateboarding" to "Skateboard",
            "Kitesurfing" to "Kitesurf",
            "Water skiing" to "Workout",
            "Rafting" to "Workout",
        )
    }
}
