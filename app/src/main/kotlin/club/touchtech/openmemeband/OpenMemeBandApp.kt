package club.touchtech.openmemeband

import android.app.Application
import club.touchtech.openmemeband.data.BandManager
import club.touchtech.openmemeband.data.CompanionLink

class OpenMemeBandApp : Application() {
    val manager: BandManager by lazy { BandManager(this) }

    override fun onCreate() {
        super.onCreate()
        CompanionLink.observeAll(this)
        manager.resumeIfEnabled()
    }
}

val android.content.Context.bandManager: BandManager
    get() = (applicationContext as OpenMemeBandApp).manager
