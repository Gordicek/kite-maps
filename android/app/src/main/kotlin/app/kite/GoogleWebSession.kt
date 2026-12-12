package app.kite

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import app.kite.core.FuelPrices
import app.kite.core.GoogleClient
import app.kite.core.GoogleTransitParser
import app.kite.core.LatLng
import app.kite.core.TransitTrip
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Dedicated hidden Chromium WebViews matching real desktop Chrome (UA + Client Hints + stripped
 * X-Requested-With header) for:
 * 1. [fetchPopularTimes] — stays parked on `google.com/maps` after a 2-step NID warmup so `[84]`
 *    histograms are returned without TLS-fingerprint degradation.
 * 2. [planTransit] — dedicated directions WebView loading Google Maps `!3e3` transit pages
 *    worldwide (Malta, Istanbul, etc.) and extracting `window.APP_INITIALIZATION_STATE`.
 *
 * Both views stay paused (`onPause()`) whenever idle so they consume zero CPU/GPU behind the map.
 */
internal object GoogleWebSession {
    private const val BRIDGE = "KiteGoogleBridge"
    private const val WARM_HOME = "https://www.google.com/?hl=en&gl=us"
    private const val WARM_MAPS = "https://www.google.com/maps?hl=en&gl=us"

    private val popularMutex = Mutex()
    private val transitMutex = Mutex()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<String>>()

    private var popularView: WebView? = null
    private var popularWarmed = false
    private var popularOnPageFinished: ((WebView, String?) -> Unit)? = null

    private var transitView: WebView? = null
    private var transitOnPageFinished: ((WebView, String?) -> Unit)? = null
    private var transitOnError: ((WebView) -> Unit)? = null

    private class Bridge {
        @JavascriptInterface
        fun onResult(id: String?, payload: String?) {
            if (id.isNullOrBlank()) return
            pending.remove(id)?.complete(payload.orEmpty())
        }
    }

    private fun seedConsentCookies(view: WebView) {
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(view, true)
        for (domain in listOf("https://www.google.com", "https://google.com", "https://maps.google.com")) {
            cm.setCookie(domain, "SOCS=CAESHAgBEhIaAB; Domain=.google.com; Path=/; Secure")
            cm.setCookie(domain, "CONSENT=YES+; Domain=.google.com; Path=/; Secure")
        }
        runCatching { cm.flush() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun applyDesktopIdentity(view: WebView) {
        val s = view.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.setGeolocationEnabled(false)
        s.userAgentString = GoogleClient.userAgent
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            runCatching { WebSettingsCompat.setRequestedWithHeaderOriginAllowList(s, emptySet()) }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            runCatching {
                val brands = listOf(
                    UserAgentMetadata.BrandVersion.Builder().setBrand("Not:A-Brand").setMajorVersion("8").setFullVersion("8.0.0.0").build(),
                    UserAgentMetadata.BrandVersion.Builder().setBrand("Chromium").setMajorVersion("156").setFullVersion("156.0.0.0").build(),
                    UserAgentMetadata.BrandVersion.Builder().setBrand("Google Chrome").setMajorVersion("156").setFullVersion("156.0.0.0").build(),
                )
                val meta = UserAgentMetadata.Builder()
                    .setBrandVersionList(brands)
                    .setFullVersion("156.0.0.0")
                    .setFormFactors(listOf("Desktop"))
                    .setPlatform("Windows")
                    .setPlatformVersion("15.0.0")
                    .setArchitecture("x86")
                    .setBitness(64)
                    .setModel("")
                    .setMobile(false)
                    .setWow64(false)
                    .build()
                WebSettingsCompat.setUserAgentMetadata(s, meta)
            }
        }
    }

    private fun isAllowedGoogleUrl(uri: Uri?): Boolean {
        val scheme = uri?.scheme?.lowercase() ?: return false
        if (scheme != "https" && scheme != "http") return false
        val host = uri.host?.lowercase() ?: return false
        return host == "google.com" || host.endsWith(".google.com") ||
            host.startsWith("www.google.") || host.startsWith("maps.google.") || host.startsWith("consent.google.")
    }

    private fun ensurePopularView(context: Context): WebView {
        popularView?.let { return it }
        val view = WebView(context.applicationContext)
        applyDesktopIdentity(view)
        seedConsentCookies(view)
        view.addJavascriptInterface(Bridge(), BRIDGE)
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean =
                !isAllowedGoogleUrl(request.url)

            override fun onPageFinished(v: WebView, url: String?) {
                popularOnPageFinished?.invoke(v, url)
            }

            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (popularView === v) {
                    popularView = null
                    popularWarmed = false
                    popularOnPageFinished = null
                    runCatching { v.destroy() }
                }
                return true
            }
        }
        popularView = view
        return view
    }

    private fun ensureTransitView(context: Context): WebView {
        transitView?.let { return it }
        val view = WebView(context.applicationContext)
        view.layout(0, 0, 1024, 768)
        applyDesktopIdentity(view)
        seedConsentCookies(view)
        view.addJavascriptInterface(Bridge(), BRIDGE)
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean =
                !isAllowedGoogleUrl(request.url)

            override fun onPageFinished(v: WebView, url: String?) {
                transitOnPageFinished?.invoke(v, url)
            }

            override fun onReceivedError(v: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) transitOnError?.invoke(v)
            }

            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (transitView === v) {
                    transitView = null
                    transitOnPageFinished = null
                    transitOnError = null
                    runCatching { v.destroy() }
                }
                return true
            }
        }
        transitView = view
        return view
    }

    private suspend fun ensurePopularWarmed(view: WebView): Boolean {
        if (popularWarmed) return true
        val done = CompletableDeferred<Boolean>()
        var loadedMaps = false
        withContext(Dispatchers.Main) {
            popularOnPageFinished = { v, url ->
                val u = url.orEmpty()
                if (u.contains("consent.google.")) {
                    v.evaluateJavascript(
                        "(function(){var b=document.querySelector('form button[type=\"submit\"],button[aria-label*=\"Accept\"],button[aria-label*=\"Přijmout\"]');if(b)b.click();})();",
                        null,
                    )
                } else if (!loadedMaps && u.startsWith("https://www.google.") && !u.contains("/maps")) {
                    loadedMaps = true
                    v.postDelayed({ v.loadUrl(WARM_MAPS) }, 350L)
                } else if (u.contains("/maps")) {
                    popularWarmed = true
                    done.complete(true)
                }
            }
            view.loadUrl(WARM_HOME)
        }
        val ok = withTimeoutOrNull(14_000L) { done.await() } == true
        withContext(Dispatchers.Main) { popularOnPageFinished = null }
        return ok
    }

    /**
     * Fetches Popular Times for a place using our warmed desktop Chromium session:
     * 1) If a direct Google Maps CID [listingUrl] is provided, loads the real listing page and extracts
     *    `window.APP_INITIALIZATION_STATE` (returns `"maps-bootstrap:..."`, which reliably contains `[84]`!).
     * 2) Falls back to same-origin `fetch()` of [lookupUrl] using the WebView's active origin (avoids google.cz CORS errors).
     */
    suspend fun fetchPopularTimes(context: Context, listingUrl: String, lookupUrl: String): String? = popularMutex.withLock {
        val view = withContext(Dispatchers.Main) {
            ensurePopularView(context).also {
                it.layout(0, 0, 1024, 768)
                it.onResume()
            }
        }
        val id = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<String>()
        pending[id] = deferred
        try {
            if (listingUrl.isNotBlank()) {
                val target = if ("hl=" in listingUrl) listingUrl else "$listingUrl&hl=en&gl=us"
                var injected = false
                withContext(Dispatchers.Main) {
                    popularOnPageFinished = { v, url ->
                        val u = url.orEmpty()
                        if (u.contains("consent.google.")) {
                            v.evaluateJavascript(
                                "(function(){var b=document.querySelector('form button[type=\"submit\"],button[aria-label*=\"Accept\"],button[aria-label*=\"Přijmout\"],button[aria-label*=\"Reject\"]');if(b)b.click();})();",
                                null,
                            )
                        } else if (!injected && u.contains("/maps")) {
                            injected = true
                            val extractJs = """
                                (function(){
                                  var id = ${JSONObject.quote(id)};
                                  var tries = 0;
                                  function poll(){
                                    try {
                                      var s = window.APP_INITIALIZATION_STATE;
                                      if (s && s[3] && typeof s[3][6] === 'string' && s[3][6].length > 500) {
                                        $BRIDGE.onResult(id, 'maps-bootstrap:' + s[3][6].slice(0, 2000000));
                                        return;
                                      }
                                      if (s && s[3] && typeof s[3][5] === 'string' && s[3][5].length > 500) {
                                        $BRIDGE.onResult(id, 'maps-bootstrap:' + s[3][5].slice(0, 2000000));
                                        return;
                                      }
                                    } catch(e){}
                                    if (++tries < 22) setTimeout(poll, 350);
                                    else $BRIDGE.onResult(id, '');
                                  }
                                  poll();
                                })();
                            """.trimIndent()
                            v.evaluateJavascript(extractJs, null)
                        }
                    }
                    view.evaluateJavascript("window.APP_INITIALIZATION_STATE = null;", null)
                    view.loadUrl(target)
                }
                val bootstrap = withTimeoutOrNull(11_000L) { deferred.await() }
                withContext(Dispatchers.Main) { popularOnPageFinished = null }
                if (!bootstrap.isNullOrBlank()) return@withLock bootstrap
            }

            // Fallback: same-origin fetch inside the warmed Maps page (rewrites host to active origin to avoid CORS).
            val fallbackId = UUID.randomUUID().toString()
            val fallbackDeferred = CompletableDeferred<String>()
            pending[fallbackId] = fallbackDeferred
            try {
                if (!ensurePopularWarmed(view)) return@withLock null
                val pathAndQuery = runCatching {
                    val u = java.net.URI(lookupUrl)
                    (u.rawPath ?: "/search") + (u.rawQuery?.let { "?$it" } ?: "")
                }.getOrDefault(lookupUrl)
                val js = """
                    (function(){
                      var id = ${JSONObject.quote(fallbackId)};
                      var url = location.origin + ${JSONObject.quote(pathAndQuery)};
                      fetch(url, {credentials:'include'})
                        .then(function(r){ return r.text(); })
                        .then(function(t){ $BRIDGE.onResult(id, t.slice(0, 2000000)); })
                        .catch(function(){ $BRIDGE.onResult(id, ''); });
                    })();
                """.trimIndent()
                withContext(Dispatchers.Main) { view.evaluateJavascript(js, null) }
                val text = withTimeoutOrNull(10_000L) { fallbackDeferred.await() }
                text?.takeIf { it.isNotBlank() }
            } finally {
                pending.remove(fallbackId)
            }
        } finally {
            pending.remove(id)
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                popularOnPageFinished = null
                runCatching { view.onPause() }
            }
        }
    }

    /**
     * Loads a gas station's Google Maps CID page in the warmed headless session and extracts
     * today's live per-fuel prices (Natural 95 / Nafta / Diesel) directly from the rendered page.
     */
    suspend fun fetchFuelPrices(context: Context, listingUrl: String): FuelPrices.Quote? {
        if (listingUrl.isBlank()) return null
        return popularMutex.withLock {
            val view = withContext(Dispatchers.Main) {
                ensurePopularView(context).also {
                    it.layout(0, 0, 1024, 900)
                    it.onResume()
                }
            }
            val id = UUID.randomUUID().toString()
            val deferred = CompletableDeferred<String>()
            pending[id] = deferred
            try {
                val target = if ("hl=" in listingUrl) listingUrl else "$listingUrl&hl=cs&gl=cz"
                var injected = false
                withContext(Dispatchers.Main) {
                    popularOnPageFinished = { v, url ->
                        val u = url.orEmpty()
                        if (u.contains("consent.google.")) {
                            v.evaluateJavascript(
                                "(function(){var b=document.querySelector('form button[type=\"submit\"],button[aria-label*=\"Accept\"],button[aria-label*=\"Přijmout\"],button[aria-label*=\"Reject\"]');if(b)b.click();})();",
                                null,
                            )
                        } else if (!injected && u.contains("/maps")) {
                            injected = true
                            val js = """
                                (function(){
                                  var id = ${JSONObject.quote(id)};
                                  var tries = 0;
                                  function poll(){
                                    try {
                                      var txt = (document.body && document.body.innerText) ? document.body.innerText : '';
                                      if (/(?:Kč|CZK)/.test(txt) && /(?:Natural|Nafta|Diesel|Benz|Regular|95)/i.test(txt)) {
                                        $BRIDGE.onResult(id, txt.slice(0, 12000));
                                        return;
                                      }
                                      var s = window.APP_INITIALIZATION_STATE;
                                      var raw = (s && s[3] && typeof s[3][6] === 'string') ? s[3][6] : '';
                                      if (raw.length > 500 && /(?:Kč|CZK)/.test(raw) && /(?:Natural|Nafta|Diesel|95)/i.test(raw)) {
                                        $BRIDGE.onResult(id, raw.slice(0, 180000));
                                        return;
                                      }
                                    } catch(e){}
                                    if (++tries < 14) setTimeout(poll, 350);
                                    else $BRIDGE.onResult(id, (document.body && document.body.innerText || '').slice(0, 8000));
                                  }
                                  poll();
                                })();
                            """.trimIndent()
                            v.evaluateJavascript(js, null)
                        }
                    }
                    view.loadUrl(target)
                }
                val text = withTimeoutOrNull(8_500L) { deferred.await() }
                text?.let { FuelPrices.parseGoogleFuelSnapshot(it) }
            } finally {
                pending.remove(id)
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                    popularOnPageFinished = null
                    runCatching { view.onPause() }
                }
            }
        }
    }

    /**
     * Loads a Google Maps transit directions URL (`!3e3`) in a dedicated desktop hidden WebView
     * and parses `window.APP_INITIALIZATION_STATE` into Kite [TransitTrip]s (Malta, Istanbul, worldwide).
     */
    suspend fun planTransit(
        context: Context,
        origin: LatLng,
        destination: LatLng,
        timeMillis: Long?,
        arriveBy: Boolean,
        lang: String = "en",
        options: app.kite.core.TransitOptions = app.kite.core.TransitOptions(),
        tzOffsetSeconds: Long? = null,
    ): GoogleTransitParser.GoogleTransitResult = transitMutex.withLock {
        val targetUrl = GoogleTransitParser.buildTransitUrl(origin, destination, timeMillis, arriveBy, lang, options, tzOffsetSeconds)
        val view = withContext(Dispatchers.Main) {
            ensureTransitView(context).also { it.onResume() }
        }
        val id = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<String>()
        pending[id] = deferred
        try {
            // Recursively scan window.APP_INITIALIZATION_STATE (depth <= 6) for the LONGEST
            // `)]}'`-guarded payload (> 5000 chars) so we never grab the 1.7 KB stub that appears first.
            val extractJs = """
                (function(){
                  var id = ${JSONObject.quote(id)};
                  var tries = 0;
                  function findBest(){
                    var s = window.APP_INITIALIZATION_STATE, best = '';
                    function scan(x, d){
                      if (d > 6 || x == null) return;
                      if (typeof x === 'string'){
                        if (x.indexOf(")]}'") === 0 && x.length > best.length) best = x;
                        return;
                      }
                      if (typeof x === 'object'){
                        for (var k in x) scan(x[k], d + 1);
                      }
                    }
                    try { scan(s, 0); } catch(e){}
                    return best;
                  }
                  function attempt(){
                    var best = findBest();
                    if (best && best.length > 5000){
                      $BRIDGE.onResult(id, best.slice(0, 6000000));
                      return;
                    }
                    if (++tries < 14) { setTimeout(attempt, 600); }
                    else { $BRIDGE.onResult(id, best ? best.slice(0, 6000000) : ''); }
                  }
                  setTimeout(attempt, 1800);
                })();
            """.trimIndent()
            var injected = false
            withContext(Dispatchers.Main) {
                view.stopLoading()
                // Clear any previous page's APP_INITIALIZATION_STATE so a residual event never reads stale trips.
                runCatching { view.evaluateJavascript("try{window.APP_INITIALIZATION_STATE=null;}catch(e){}", null) }
                transitOnError = { deferred.complete("") }
                transitOnPageFinished = { v, loadedUrl ->
                    val u = loadedUrl.orEmpty()
                    if (u.contains("consent.google.")) {
                        v.evaluateJavascript(
                            "(function(){var b=document.querySelector('form button[type=\"submit\"],button[aria-label*=\"Accept\"],button[aria-label*=\"Přijmout\"]');if(b)b.click();})();",
                            null,
                        )
                    } else if (!injected && u.contains("/maps/dir/") && pending.containsKey(id)) {
                        injected = true
                        v.evaluateJavascript(extractJs, null)
                    }
                }
                view.loadUrl(targetUrl)
            }
            val payload = withTimeoutOrNull(20_000L) { deferred.await() }.orEmpty()
            if (payload.isBlank()) GoogleTransitParser.GoogleTransitResult(emptyList(), tzOffsetSeconds)
            else withContext(Dispatchers.Default) {
                val parsed = GoogleTransitParser.parseWithMeta(payload, origin, destination)
                parsed.copy(trips = parsed.trips.filter { trip ->
                    options.accepts(trip) && (timeMillis == null ||
                        if (arriveBy) trip.arrive?.let { it <= timeMillis } == true else trip.depart?.let { it >= timeMillis } == true)
                })
            }
        } finally {
            pending.remove(id)
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                transitOnPageFinished = null
                transitOnError = null
                runCatching {
                    view.stopLoading()
                    view.onPause()
                }
            }
        }
    }
}
