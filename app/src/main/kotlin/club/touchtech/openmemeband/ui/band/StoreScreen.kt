package club.touchtech.openmemeband.ui.band

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import club.touchtech.openmemeband.BuildConfig
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features.CommunityStore
import club.touchtech.openmemeband.ui.LocalSnackbar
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
import org.json.JSONObject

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
    var loading by remember { mutableStateOf(true) }
    var canGoBack by remember { mutableStateOf(false) }
    val bridge = remember { StoreBridge(context, vm, dark) }
    // The first WebView in a process can take a moment to start, so the bar and the loading state
    // draw first and the WebView comes a frame later. It's made once: a theme change is sent to the
    // page instead, so you keep your place in the store. Only if its page process goes away is a
    // new one made, on Retry.
    var web by remember { mutableStateOf<WebView?>(null) }
    var made by remember { mutableIntStateOf(0) }
    LaunchedEffect(made) {
        withFrameNanos { }
        web = storeWebView(
            context, dark, bridge,
            onPage = { view, now ->
                url = now
                canGoBack = view.canGoBack()
            },
            onLoading = { loading = it },
            onFailed = { failed = true },
            onGone = {
                web = null
                loading = false
                failed = true
            },
        ).apply {
            setBackgroundColor(surface)
            loadUrl(url)
        }
    }
    val page = web
    DisposableEffect(page) {
        onDispose {
            bridge.detach()
            page?.let(::release)
        }
    }
    LaunchedEffect(page, dark) {
        page?.setBackgroundColor(surface)
        bridge.setDark(dark)
    }
    LaunchedEffect(Unit) { vm.installs.collect { bridge.send("install", JSONObject(it.json())) } }
    val snackbar = LocalSnackbar.current
    val note by vm.note.collectAsStateWithLifecycle()
    // Cleared only once the snackbar is done: clearing it first would restart this effect and
    // cancel the snackbar.
    LaunchedEffect(note) {
        val text = note ?: return@LaunchedEffect
        snackbar.showSnackbar(text, duration = SnackbarDuration.Long)
        vm.noteShown()
    }
    LaunchedEffect(Unit) { vm.bandChanges.collect { bridge.send("band", bridge.band()) } }
    // Back steps back through the store's pages; while a page is still loading it leaves the store.
    BackHandler(enabled = page != null && canGoBack && !loading && !failed) { page?.goBack() }
    val retry = {
        failed = false
        loading = true
        if (page != null) page.reload() else made++
        Unit
    }

    Column(Modifier.fillMaxSize().background(Omb.colors.surface).windowInsetsPadding(WindowInsets.statusBars)) {
        OmbTopBar(stringResource(R.string.store_title), onBack = { navigator.back() })
        Box(Modifier.fillMaxWidth().weight(1f).windowInsetsPadding(WindowInsets.navigationBars)) {
            if (page != null) key(page) { AndroidView(factory = { page }, modifier = Modifier.fillMaxSize()) }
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
            } else if (loading || page == null) {
                StoreLoading()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun StoreLoading() {
    Column(
        Modifier.fillMaxSize().background(Omb.colors.surface).padding(bottom = 64.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LoadingIndicator(Modifier.size(56.dp), color = Omb.colors.primary)
        Text(stringResource(R.string.store_loading), style = Omb.text.body, color = Omb.colors.textSecondary)
    }
}

/**
 * A WebView that stays on the store and gives only the store's own top-level page `window.OmbApp`.
 * The object is injected by WebView for that origin alone, so a frame from anywhere else (an embed,
 * an ad) never sees it. Without WebView support for that, the store still opens, without installs.
 */
@SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
private fun storeWebView(
    context: Context,
    dark: Boolean,
    bridge: StoreBridge,
    onPage: (WebView, String) -> Unit,
    onLoading: (Boolean) -> Unit,
    onFailed: () -> Unit,
    onGone: () -> Unit,
): WebView {
    // The page's prefers-color-scheme follows the theme's isLightTheme; later changes go to the page as `theme` events.
    val themed = ContextThemeWrapper(context, if (dark) android.R.style.Theme_DeviceDefault else android.R.style.Theme_DeviceDefault_Light)
    val web = WebView(themed)
    web.settings.javaScriptEnabled = true
    web.settings.domStorageEnabled = true
    web.settings.allowFileAccess = false
    web.settings.allowContentAccess = false
    // So the page knows it's in the app even when this WebView can't give it OmbApp.
    web.settings.userAgentString = web.settings.userAgentString + " OpenMemeBand/" + BuildConfig.VERSION_NAME
    if (Build.VERSION.SDK_INT >= 33) web.settings.isAlgorithmicDarkeningAllowed = false
    if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
        WebViewCompat.addWebMessageListener(web, "OmbApp", setOf(CommunityStore.BASE_URL), bridge)
    } else {
        LogBook.w("Store: this WebView can't limit the app bridge to the store, so installs are off")
    }
    web.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (isStore(request.url)) return false
            if (request.isForMainFrame) openExternal(context, request.url)
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            onLoading(true)
        }

        // Not onPageCommitVisible: the store is a script-built page, blank until its scripts have run.
        override fun onPageFinished(view: WebView, url: String) {
            onLoading(false)
            onPage(view, url)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            onPage(view, url)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) {
                onLoading(false)
                onFailed()
            }
        }

        // The page's process crashed or was stopped for memory: this WebView can't be used again.
        // Handling it keeps the app running; the screen drops the WebView and offers Retry.
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            LogBook.w("Store: the page's process ${if (detail.didCrash()) "crashed" else "was stopped"}")
            onGone()
            return true
        }
    }
    return web
}

/** Takes the store WebView apart: no bridge, out of its parent, then destroyed. */
@SuppressLint("RequiresFeature")
private fun release(web: WebView) {
    if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
        runCatching { WebViewCompat.removeWebMessageListener(web, "OmbApp") }
    }
    (web.parent as? ViewGroup)?.removeView(web)
    web.stopLoading()
    web.destroy()
}

/**
 * `window.OmbApp` on the store page (docs/community-store.md §5). The page posts JSON requests
 * `{id, method, params}` and gets `{id, result}` back; the app also posts `{event, detail}`
 * events. Messages come on the main thread, and only from the store's top-level page.
 */
private class StoreBridge(private val context: Context, private val vm: StoreViewModel, private var dark: Boolean) :
    WebViewCompat.WebMessageListener {
    /** Where events go: the reply channel of the page that last posted, so a new page must post once first. */
    private var page: JavaScriptReplyProxy? = null

    @SuppressLint("RequiresFeature")
    override fun onPostMessage(view: WebView, message: WebMessageCompat, sourceOrigin: Uri, isMainFrame: Boolean, replyProxy: JavaScriptReplyProxy) {
        // Only text: reading data from a binary message throws.
        if (!isMainFrame || !isStore(sourceOrigin) || message.type != WebMessageCompat.TYPE_STRING) return
        page = replyProxy
        val request = message.data?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return
        val params = request.optJSONObject("params")
        val result: Any = when (request.optString("method")) {
            "deviceId" -> vm.deviceId
            "bandConnected" -> vm.connected
            "installedBandIds" -> JSONArray(vm.bandIds)
            "faceTarget" -> faceTarget()
            "theme" -> theme()
            "install" -> JSONObject(vm.install(params?.toString().orEmpty()))
            "openExternal" -> {
                params?.optString("url")?.takeIf { it.isNotEmpty() }?.let { openExternal(context, it.toUri()) }
                JSONObject.NULL
            }
            else -> JSONObject.NULL
        }
        replyProxy.postMessage(JSONObject().put("id", request.opt("id") ?: JSONObject.NULL).put("result", result).toString())
    }

    /** What the `band` event says: whether a band is connected, the faces on it and its face build. */
    fun band(): JSONObject = JSONObject().put("bandConnected", vm.connected).put("installedBandIds", JSONArray(vm.bandIds))
        .put("faceTarget", faceTarget())

    /** `{target, device}` for the saved band's face build, or null when none fits it. */
    // Never a bare null: older apps answer null to unknown methods, and the page reads that as a Band 10.
    private fun faceTarget(): JSONObject = vm.faceTarget().let { (target, device) ->
        JSONObject().put("target", target ?: JSONObject.NULL).put("device", device ?: JSONObject.NULL)
    }

    /** The page is gone: no more events. */
    fun detach() {
        page = null
    }

    fun setDark(dark: Boolean) {
        if (dark == this.dark) return
        this.dark = dark
        send("theme", theme())
    }

    @SuppressLint("RequiresFeature")
    fun send(event: String, detail: Any) {
        page?.postMessage(JSONObject().put("event", event).put("detail", detail).toString())
    }

    private fun theme(): String = if (dark) "dark" else "light"
}

private fun isStore(uri: Uri): Boolean = uri.scheme == "https" && uri.host == CommunityStore.HOST && (uri.port == -1 || uri.port == 443)

private fun openExternal(context: Context, uri: Uri) {
    if (uri.scheme != "https" && uri.scheme != "http") return
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (_: ActivityNotFoundException) {
    }
}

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
