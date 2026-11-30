package app.kite

import android.content.Context
import android.webkit.WebView

/** Reuses the warmed headless Chromium session for reliable `[84]` Popular Times without cold-start UI hitches. */
internal object PlacePopularTimes {
    suspend fun fetch(context: Context, @Suppress("UNUSED_PARAMETER") listing: String, lookupUrl: String): String? =
        GoogleWebSession.fetchPopularTimes(context, lookupUrl)
}

/** Leave optional cookies off when an anonymous Google Maps WebView encounters its consent page. */
internal fun WebView.rejectOptionalGoogleCookies(url: String?): Boolean {
    val page = url?.let(android.net.Uri::parse) ?: return false
    if (page.scheme != "https" || page.host != "consent.google.com") return false
    evaluateJavascript("""
        (() => {
            const buttons = [...document.querySelectorAll('button,input[type="submit"]')];
            const reject = buttons.find(button => /^(reject all|odmítnout vše)$/i.test(
                (button.getAttribute('aria-label') || button.value || button.textContent || '').trim()));
            reject?.click();
        })()
    """.trimIndent(), null)
    return true
}
