package club.touchtech.openmemeband

import android.app.Application
import club.touchtech.openmemeband.data.BandManager
import club.touchtech.openmemeband.data.CompanionLink
import club.touchtech.openmemeband.data.LastSeenStore
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features.FeatureHub

class OpenMemeBandApp : Application() {
    val manager: BandManager by lazy { BandManager(this) }
    val features: FeatureHub by lazy { FeatureHub(this, manager) }
    val lastSeen: LastSeenStore by lazy { LastSeenStore(this, manager.link) }

    override fun onCreate() {
        super.onCreate()
        LogBook.init(this)
        features.start()
        lastSeen
        CompanionLink.observeAll(this)
        manager.resumeIfEnabled()
    }
}

val android.content.Context.bandManager: BandManager
    get() = (applicationContext as OpenMemeBandApp).manager

val android.content.Context.features: FeatureHub
    get() = (applicationContext as OpenMemeBandApp).features

val android.content.Context.lastSeen: LastSeenStore
    get() = (applicationContext as OpenMemeBandApp).lastSeen
