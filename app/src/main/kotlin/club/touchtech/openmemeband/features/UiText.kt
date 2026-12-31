package club.touchtech.openmemeband.features

import android.content.Context
import androidx.annotation.StringRes
import java.util.Locale

/** A message kept as its string and arguments: shown in the app's language, logged in English. */
class UiText(@param:StringRes private val id: Int, private vararg val args: Any) {
    fun text(context: Context): String = context.getString(id, *args)

    fun english(context: Context): String = AppLocales.forLocale(context, Locale.ENGLISH).getString(id, *args)
}
