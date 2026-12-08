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

// Only serialize the visible table from the subject-journal page. Never read login forms, links or cookies.
private const val readJournal = """
(() => {
  function extract(w, depth) {
    try {
      const u = w.location;
      if (u.origin !== 'https://isu1.khmnu.edu.ua') return null;
      if (u.pathname.endsWith('/journals.php')) {
        const d = w.document;
        const heading = d.body.innerText.split('\n').map(s => s.trim()).find(s => /^Дисципліна\s*:/i.test(s));
        const table = Array.from(d.querySelectorAll('th,td')).find(c => c.textContent.trim() === 'Студенти')?.closest('table');
        if (heading && table) {
          const result = d.createElement('section');
          const name = d.createElement('b'); name.textContent = heading; result.append(name);
          const copy = d.createElement('table'); result.append(copy);
          for (const row of table.rows) {
            const r = copy.insertRow();
            for (const c of row.cells) {
              const cell = r.insertCell(); cell.rowSpan = c.rowSpan; cell.colSpan = c.colSpan;
              const mark = c.querySelector('s,del,strike') ? d.createElement('s') : d.createElement('span');
              mark.textContent = c.innerText; cell.append(mark);
            }
          }
          const html = result.innerHTML;
          return html.length <= 2000000 ? html : null;
        }
      }
      if (depth < 3) for (let i=0; i<w.frames.length; i++) {
        const value = extract(w.frames[i], depth+1); if (value) return value;
      }
    } catch (_) {}
    return null;
  }
  return extract(window,0);
})()
"""

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun JournalPortal(close: () -> Unit, onImport: (String) -> Unit, error: String?, busy: Boolean) {
    var browser by remember { mutableStateOf<WebView?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    fun previous() {
        val view = browser
        if (view?.canGoBack() == true) view.goBack() else close()
    }
    PageScaffold("University journal", onBack = ::previous, scroll = false) {
        FamilyButton("Import this subject", {
            browser?.evaluateJavascript(readJournal) { result ->
                val html = runCatching { JSONTokener(result).nextValue() as? String }.getOrNull()
                if (html == null) notice = "Open a subject's grade table first."
                else { notice = null; onImport(html) }
            }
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
