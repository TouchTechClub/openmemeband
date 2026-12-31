package club.touchtech.openmemeband.features

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandContact
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.Phonebook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Favourite contacts on the band are the phone's starred contacts (up to 10, 21/7), resent when they
 * change. Also answers the band's "whose number is this?" (21/2). Logs counts only, never names or numbers.
 */
class BandContacts(
    private val context: Context,
    private val connection: BandConnection,
    private val scope: CoroutineScope,
    private val state: () -> FeatureState,
) {
    private var lastSent: List<BandContact>? = null
    private var pending: Job? = null
    private var observing = false
    private var sends = 0
    private var lastCount = 0
    private var lookups = 0

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            pending?.cancel()
            pending = scope.launch {
                delay(SETTLE_MS)
                if (connection.isReady) sync()
            }
        }
    }

    fun canRead() = context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun start() {
        if (canRead()) observe()
    }

    private fun observe() {
        if (observing) return
        runCatching {
            context.contentResolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, observer)
            observing = true
        }
    }

    fun onReady() {
        lastSent = null
        sync()
    }

    fun onDisconnected() {
        lastSent = null
    }

    fun refresh() {
        if (canRead()) observe()
        lastSent = null
        if (connection.isReady) sync()
    }

    fun onBand(event: Incoming) {
        if (event !is Incoming.ContactLookup) return
        lookups++
        // Always answer: an empty name tells the band the number isn't a contact.
        val name = contactName(context, event.number)
        connection.send(Phonebook.lookupReply(BandContact(name.orEmpty(), event.number)), "contact lookup reply")
    }

    /** Off leaves the band's list alone (another app may have set it); on replaces it with starred contacts. */
    private fun sync() {
        if (!state().favouritesOn || !canRead()) return
        val contacts = runCatching { starred() }.getOrElse {
            LogBook.w("Reading starred contacts failed", it)
            return
        }
        if (contacts == lastSent) return
        if (connection.send(Phonebook.setFavourites(contacts), "favourite contacts (${contacts.size})")) {
            lastSent = contacts
            lastCount = contacts.size
            sends++
        }
    }

    /** Starred contacts with a phone number, primary number first, in the phone's display order. */
    private fun starred(): List<BandContact> {
        val out = LinkedHashMap<Long, BandContact>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
            ),
            "${ContactsContract.CommonDataKinds.Phone.STARRED} = 1",
            null,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} COLLATE LOCALIZED ASC, " +
                "${ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY} DESC, ${ContactsContract.CommonDataKinds.Phone.IS_PRIMARY} DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val number = c.getString(2)?.takeIf { it.isNotBlank() } ?: continue
                if (id !in out) out[id] = BandContact(c.getString(1).orEmpty().ifBlank { number }, number)
            }
        }
        return out.values.take(Phonebook.MAX_FAVOURITES)
    }

    /** How many starred contacts have a number, for the settings screen. */
    fun starredCount(): Int = if (canRead()) runCatching { starred().size }.getOrDefault(0) else 0

    fun report(): List<String> = listOf(
        "Favourite contacts on: ${state().favouritesOn}; permission: ${canRead()}; sends since start: $sends, last count: $lastCount; " +
            "band lookups: $lookups",
    )

    private companion object {
        const val SETTLE_MS = 5_000L
    }
}

/** The name [number] is saved under on the phone; null when it isn't, or without access to contacts. */
internal fun contactName(context: Context, number: String): String? {
    if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
    return runCatching {
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()
}
