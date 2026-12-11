package club.touchtech.openmemeband.ui.band

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.CommunityStore
import club.touchtech.openmemeband.ui.components.BandCard
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbTopBar
import club.touchtech.openmemeband.ui.components.PermissionSheetContent
import club.touchtech.openmemeband.ui.components.PermissionSpec
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import org.json.JSONArray

/** Community faces: the store website at [path], after a one-time opt-in. */
@Composable
fun StoreScreen(path: String, vm: StoreViewModel = viewModel()) {
    val navigator = nav
    val enabled by vm.enabled.collectAsStateWithLifecycle()
    if (enabled) {
        StorePage(path, vm)
    } else {
        PushedScreen(title = stringResource(R.string.store_title), onBack = { navigator.back() }) {
            item(key = "optin") { OptIn(onAllow = { vm.setEnabled(true) }, onLater = { navigator.back() }) }
        }
    }
}

@Composable
private fun StorePage(path: String, vm: StoreViewModel) {
    val navigator = nav
    val context = LocalContext.current
    val dark = Omb.colors.isDark
    val surface = Omb.colors.surface.toArgb()
    var url by rememberSaveable { mutableStateOf(CommunityStore.BASE_URL + path) }
    var failed by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    val web = remember(dark) {
        storeWebView(context, dark, vm, onPage = { view, now ->
            url = now
            canGoBack = view.canGoBack()
        }, onFailed = { failed = true }).apply {
            setBackgroundColor(surface)
            loadUrl(url)
        }
    }
    DisposableEffect(web) { onDispose { web.destroy() } }
    LaunchedEffect(web) { vm.installs.collect { web.dispatch("omb:install", it.json()) } }
    LaunchedEffect(web) { vm.bandChanges.collect { web.dispatch("omb:band", "null") } }
    BackHandler(enabled = canGoBack) { web.goBack() }
    val retry = {
        failed = false
        web.reload()
    }

    Column(Modifier.fillMaxSize().background(Omb.colors.surface).windowInsetsPadding(WindowInsets.statusBars)) {
        OmbTopBar(stringResource(R.string.store_title), onBack = { navigator.back() })
        Box(Modifier.fillMaxWidth().weight(1f).windowInsetsPadding(WindowInsets.navigationBars)) {
            key(web) { AndroidView(factory = { web }, modifier = Modifier.fillMaxSize()) }
            if (failed) {
                Column(Modifier.fillMaxSize().background(Omb.colors.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    BandCard(stringResource(R.string.store_title), where = null) {
                        ListRow(
                            title = stringResource(R.string.store_failed_title),
                            subtitle = stringResource(R.string.store_failed_sub),
                            trailing = { PillButton(stringResource(R.string.store_retry), retry) },
                        )
                    }
                }
            }
        }
    }
}

/** A WebView that stays on the store and, only there, gives the page `window.OmbApp`. */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
private fun storeWebView(context: Context, dark: Boolean, vm: StoreViewModel, onPage: (WebView, String) -> Unit, onFailed: () -> Unit): WebView {
    // The page's prefers-color-scheme follows the theme's isLightTheme, so it matches the app.
    val themed = ContextThemeWrapper(context, if (dark) android.R.style.Theme_DeviceDefault else android.R.style.Theme_DeviceDefault_Light)
    val web = WebView(themed)
    val bridge = StoreBridge(context, vm, trusted = true)
    web.settings.javaScriptEnabled = true
    web.settings.domStorageEnabled = true
    web.settings.allowFileAccess = false
    if (Build.VERSION.SDK_INT >= 33) web.settings.isAlgorithmicDarkeningAllowed = false
    web.addJavascriptInterface(bridge, "OmbApp")
    web.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (isStore(request.url)) return false
            if (request.isForMainFrame) openExternal(context, request.url)
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            bridge.trusted = isStore(url.toUri())
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            bridge.trusted = isStore(url.toUri())
            onPage(view, url)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) onFailed()
        }
    }
    return web
}

/** `window.OmbApp`, answering only while the page is on the store; [trusted] is set from the main thread. */
private class StoreBridge(private val context: Context, private val vm: StoreViewModel, @Volatile var trusted: Boolean) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun deviceId(): String = if (trusted) vm.deviceId else ""

    @JavascriptInterface
    fun bandConnected(): Boolean = trusted && vm.connected

    @JavascriptInterface
    fun installedBandIds(): String = if (trusted) JSONArray(vm.bandIds).toString() else "[]"

    @JavascriptInterface
    fun install(request: String): String = if (trusted) vm.install(request) else UNTRUSTED

    @JavascriptInterface
    fun openExternal(url: String) {
        if (trusted) main.post { openExternal(context, url.toUri()) }
    }
}

private const val UNTRUSTED = "{\"ok\":false}"

private fun isStore(uri: Uri): Boolean = uri.scheme == "https" && uri.host == CommunityStore.HOST

private fun openExternal(context: Context, uri: Uri) {
    if (uri.scheme != "https" && uri.scheme != "http") return
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (_: ActivityNotFoundException) {
    }
}

private fun WebView.dispatch(event: String, detail: String) =
    evaluateJavascript("window.dispatchEvent(new CustomEvent('$event',{detail:$detail}))", null)

@Composable
private fun OptIn(onAllow: () -> Unit, onLater: () -> Unit) {
    val spec = PermissionSpec(
        icon = R.drawable.ic_public,
        eyebrow = stringResource(R.string.store_optin_eyebrow),
        title = stringResource(R.string.store_optin_title),
        body = stringResource(R.string.store_optin_body),
        reasons = listOf(
            stringResource(R.string.store_optin_reason_previews),
            stringResource(R.string.store_optin_reason_install),
            stringResource(R.string.store_optin_reason_update),
        ),
        privacy = stringResource(R.string.store_optin_privacy),
        allowLabel = stringResource(R.string.store_optin_allow),
        laterLabel = stringResource(R.string.store_optin_later),
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PermissionSheetContent(spec, onAllow = onAllow, onLater = onLater)
    }
}
