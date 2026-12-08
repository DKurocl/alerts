package ua.olex.alerts

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONTokener
import ua.olex.family.FamilyButton
import ua.olex.family.PageScaffold

private const val portal = "https://isu1.khmnu.edu.ua/isu/"

private fun university(url: Uri) = url.scheme == "https" && url.host == "isu1.khmnu.edu.ua" && url.port in listOf(-1, 443)

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun JournalPortal(close: () -> Unit, onImport: (String) -> Unit, error: String?, busy: Boolean) {
    var pageLoad by remember { mutableIntStateOf(0) }
    var browser by remember { mutableStateOf<WebView?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val script = remember(context) { context.assets.open("journal-table.js").bufferedReader().use { it.readText() } }
    val latestImport by rememberUpdatedState(onImport)
    val importing by rememberUpdatedState(busy)
    fun extract(view: WebView, manual: Boolean) {
        if (importing) return
        view.evaluateJavascript(script) { result ->
            if (browser !== view || importing) return@evaluateJavascript
            val html = runCatching { JSONTokener(result).nextValue() as? String }.getOrNull()
            if (html != null) { notice = null; latestImport(html) }
            else if (manual) notice = "Could not match the student rows to their grade columns. Wait for the journal to finish loading and try again."
        }
    }
    LaunchedEffect(browser, pageLoad) {
        val view = browser ?: return@LaunchedEffect
        if (pageLoad > 0) {
            // The university may lay out the grade grid after the document finishes loading.
            for (delayMillis in listOf(150L, 650L, 1600L)) {
                kotlinx.coroutines.delay(delayMillis)
                if (importing || browser !== view) break
                extract(view, false)
            }
        }
    }
    fun previous() {
        val view = browser
        if (view?.canGoBack() == true) view.goBack() else close()
    }
    PageScaffold("University journal", onBack = ::previous, scroll = false) {
        FamilyButton("Import this subject", {
            browser?.let { extract(it, true) }
        }, enabled = !busy)
        (error ?: notice)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { context ->
            WebView(context).apply {
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.javaScriptEnabled = true
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        notice = null
                        pageLoad++
                    }
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        !university(request.url)
                }
                browser = this
                loadUrl(portal)
            }
        }, onRelease = { it.stopLoading(); it.destroy(); browser = null })
    }
    BackHandler { previous() }
}
