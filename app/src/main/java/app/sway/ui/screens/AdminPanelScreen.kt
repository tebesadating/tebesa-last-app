package app.sway.ui.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import app.sway.data.LiveApi
import app.sway.ui.components.TopBar

/** The Tebesa admin page, opened inside the app. Only admins see the button (server status "is_admin"); the server checks again on every call. */
const val ADMIN_URL = "https://tebesadating.github.io/tebesa-last-web/admin-panel/"
private const val ADMIN_HOST = "tebesadating.github.io"
private const val ADMIN_PATH = "/tebesa-last-web/admin-panel"

private fun isAdminPage(url: String?): Boolean {
    val u = runCatching { Uri.parse(url) }.getOrNull() ?: return false
    return u.scheme == "https" && u.host == ADMIN_HOST && (u.path ?: "").startsWith(ADMIN_PATH)
}

/** Hands the app's sign-in to the admin page (no second sign-in), and only while the admin page itself is open. */
private class AdminBridge {
    @Volatile var onAdminPage = false
    @JavascriptInterface fun session(): String = if (onAdminPage) LiveApi.session.orEmpty() else ""
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AdminPanelScreen(onBack: () -> Unit) {
    var web by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    // Back goes one step inside the admin page (detail → list → overview), then closes it.
    BackHandler { val w = web; if (w != null && w.canGoBack()) w.goBack() else onBack() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        TopBar("Admin panel", onBack)
        Box(Modifier.weight(1f)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    val bridge = AdminBridge()
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        // Always the newest admin page (no stored copy after an update).
                        settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
                        clearCache(true)
                        addJavascriptInterface(bridge, "TebesaApp")
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                val url = request.url.toString()
                                if (isAdminPage(url)) return false
                                // Anything else (receipt pictures, Telegram links) opens outside the app, without the sign-in.
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                return true
                            }
                            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                bridge.onAdminPage = isAdminPage(url); loading = true
                            }
                            override fun onPageFinished(view: WebView, url: String?) { loading = false }
                        }
                        loadUrl(ADMIN_URL + "?v=" + System.currentTimeMillis())
                        web = this
                    }
                },
                onRelease = { it.removeJavascriptInterface("TebesaApp"); it.destroy() },
            )
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}
