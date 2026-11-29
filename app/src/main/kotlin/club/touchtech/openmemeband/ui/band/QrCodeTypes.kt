package club.touchtech.openmemeband.ui.band

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.BandCodes
import club.touchtech.openmemeband.ui.theme.Omb
import java.net.URI
import java.net.URLDecoder

/** What a saved code holds, for its badge; the first five are the kinds you can make. */
internal enum class CodeType(@DrawableRes val icon: Int, @StringRes val label: Int) {
    LINK(R.drawable.ic_link, R.string.qrc_type_link),
    APP_LINK(R.drawable.ic_open_in_new, R.string.qrc_type_app),
    TEXT(R.drawable.ic_edit, R.string.qrc_type_text),
    WIFI(R.drawable.ic_wifi, R.string.qrc_type_wifi),
    BARCODE(R.drawable.ic_credit_card, R.string.qrc_type_barcode),
    UPI(R.drawable.ic_credit_card, R.string.qrc_type_upi),
    CONTACT(R.drawable.ic_contacts, R.string.qrc_type_contact),
    EMAIL(R.drawable.ic_send, R.string.qrc_type_email),
    PHONE(R.drawable.ic_phone, R.string.qrc_type_phone),
    ;

    companion object {
        /** The kinds the add sheet makes, in its order. */
        val makeable = listOf(LINK, APP_LINK, TEXT, WIFI, BARCODE)

        private val MATRIX = setOf("QR_CODE", "AZTEC", "DATA_MATRIX")
        private val APP_SCHEME = Regex("^([a-zA-Z][a-zA-Z0-9+.\\-]*)://\\S+$")

        fun of(text: String, format: String): CodeType {
            if (format !in MATRIX) return BARCODE
            val lower = text.trim().lowercase()
            return when {
                lower.startsWith("http://") || lower.startsWith("https://") -> LINK
                lower.startsWith("wifi:") -> WIFI
                lower.startsWith("upi://") -> UPI
                lower.startsWith("begin:vcard") || lower.startsWith("mecard:") -> CONTACT
                lower.startsWith("mailto:") -> EMAIL
                lower.startsWith("tel:") -> PHONE
                isAppLink(text) -> APP_LINK
                else -> TEXT
            }
        }

        /** A link that opens an app: its own scheme (myapp://home), or an Android `intent:` link. */
        fun isAppLink(text: String): Boolean {
            val t = text.trim()
            if (t.isEmpty() || t.any { it.isWhitespace() }) return false
            if (t.startsWith("intent:", ignoreCase = true)) return true
            val scheme = APP_SCHEME.find(t)?.groupValues?.get(1)?.lowercase() ?: return false
            return scheme != "http" && scheme != "https"
        }
    }
}

/** The useful part of a code for its row: the site, network, payee, number… */
internal fun codeDetail(type: CodeType, text: String): String? = when (type) {
    CodeType.LINK -> runCatching { URI(text.trim()).host }.getOrNull()?.removePrefix("www.") ?: text
    CodeType.WIFI -> BandCodes.wifiName(text)
    CodeType.UPI -> upiPayee(text)
    CodeType.EMAIL -> text.drop(7).substringBefore('?')
    CodeType.PHONE -> text.drop(4)
    CodeType.CONTACT -> null
    CodeType.APP_LINK, CodeType.BARCODE -> text.trim().take(60)
    CodeType.TEXT -> text.lineSequence().firstOrNull()?.take(60)
}

/** A name to start from: the payee, the network, the site, the app, or the start of the text. */
internal fun suggestedName(text: String, format: String): String {
    val type = CodeType.of(text, format)
    val base = when (type) {
        CodeType.APP_LINK -> text.trim().substringBefore("://").substringBefore(':').replaceFirstChar { it.uppercase() }
        else -> codeDetail(type, text) ?: text
    }
    return base.trim().take(BandCodes.NAME_MAX)
}

/** The payee's name in a UPI payment link (`pn=`). */
private fun upiPayee(text: String): String? =
    text.substringAfter('?', "").split('&').firstOrNull { it.startsWith("pn=", ignoreCase = true) }
        ?.substring(3)?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }?.takeIf { it.isNotBlank() }

@Composable
private fun typeColours(type: CodeType): Pair<Color, Color> {
    val c = Omb.colors
    return when (type) {
        CodeType.LINK, CodeType.EMAIL, CodeType.PHONE, CodeType.CONTACT -> c.primaryContainer to c.onPrimaryContainer
        CodeType.APP_LINK -> c.sunContainer to c.onSunContainer
        CodeType.WIFI -> c.mintContainer to c.onMintContainer
        CodeType.BARCODE, CodeType.UPI -> c.roseContainer to c.onRoseContainer
        CodeType.TEXT -> c.surfaceContainer to c.text
    }
}

/** The small type badge on a code's row: icon and kind on the type's colour. */
@Composable
internal fun TypeBadge(type: CodeType, modifier: Modifier = Modifier) {
    val (bg, fg) = typeColours(type)
    Row(
        modifier.height(22.dp).clip(CircleShape).background(if (type == CodeType.TEXT) Omb.colors.surface else bg).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(painterResource(type.icon), null, Modifier.size(12.dp), tint = fg)
        Text(stringResource(type.label), style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = fg, maxLines = 1)
    }
}

/** A type to pick in the add sheet: filled in its colour when chosen, outlined otherwise. */
@Composable
internal fun TypeChoice(type: CodeType, selected: Boolean, onClick: () -> Unit) {
    val c = Omb.colors
    val (bg, fg) = typeColours(type)
    Row(
        Modifier
            .height(40.dp)
            .clip(CircleShape)
            .then(if (selected) Modifier.background(if (type == CodeType.TEXT) c.primary else bg) else Modifier.border(BorderStroke(1.dp, c.textSecondary.copy(alpha = 0.4f)), CircleShape))
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val tint = when {
            !selected -> c.text
            type == CodeType.TEXT -> c.onPrimary
            else -> fg
        }
        Icon(painterResource(type.icon), null, Modifier.size(16.dp), tint = tint)
        Text(stringResource(type.label), style = Omb.text.chip, color = tint, maxLines = 1)
    }
}
