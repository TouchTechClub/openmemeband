package club.touchtech.openmemeband

import android.app.Application
import club.touchtech.openmemeband.backup.AppBackup
import club.touchtech.openmemeband.data.BandManager
import club.touchtech.openmemeband.data.BatteryHistory
import club.touchtech.openmemeband.data.CompanionLink
import club.touchtech.openmemeband.data.LastSeenStore
import club.touchtech.openmemeband.data.StarNudge
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features.CommunityStore
import club.touchtech.openmemeband.features.FeatureHub
import club.touchtech.openmemeband.update.AppUpdater

class OpenMemeBandApp : Application() {
    val manager: BandManager by lazy { BandManager(this) }
    val features: FeatureHub by lazy { FeatureHub(this, manager) }
    val lastSeen: LastSeenStore by lazy { LastSeenStore(this, manager.link) }
    val batteryHistory: BatteryHistory by lazy { BatteryHistory(this, manager.connection.battery, lastSeen) }
    val starNudge: StarNudge by lazy { StarNudge(this, manager.link) }
    val updater: AppUpdater by lazy { AppUpdater(this) }
    val store: CommunityStore by lazy { CommunityStore(this) }

    override fun onCreate() {
        super.onCreate()
        LogBook.init(this)
        // Before anything opens the database or reads settings.
        AppBackup.applyPending(this)
        features.start()
        lastSeen
        batteryHistory
        starNudge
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

val android.content.Context.batteryHistory: BatteryHistory
    get() = (applicationContext as OpenMemeBandApp).batteryHistory

val android.content.Context.starNudge: StarNudge
    get() = (applicationContext as OpenMemeBandApp).starNudge

val android.content.Context.updater: AppUpdater
    get() = (applicationContext as OpenMemeBandApp).updater

val android.content.Context.communityStore: CommunityStore
    get() = (applicationContext as OpenMemeBandApp).store
