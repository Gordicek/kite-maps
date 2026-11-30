package app.kite.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.View.MeasureSpec
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import app.kite.rejectOptionalGoogleCookies
import app.kite.czechUi
import app.kite.core.GooglePlaceMedia
import app.kite.core.PlaceReview
import app.kite.core.PublicPlaceReviews
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Collects the public review list on request and keeps the reader in the native place card. */
@SuppressLint("SetJavaScriptEnabled")
internal suspend fun fetchPublicReviews(
    context: Context, featureId: String, onReviews: (PublicPlaceReviews) -> Unit,
): Boolean = withContext(Dispatchers.Main.immediate) {
    val cid = GooglePlaceMedia.cid(featureId) ?: return@withContext false
    val collected = LinkedHashMap<String, PlaceReview>()
    var histogram = emptyList<Int>()
    var failed = false
    val web = WebView(context)
    try {
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            loadsImagesAutomatically = false
            allowFileAccess = false
            allowContentAccess = false
        }
        val density = web.resources.displayMetrics.density
        val width = (1050 * density).toInt()
        val height = (760 * density).toInt()
        web.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
        web.layout(0, 0, width, height)
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame && (request.url.scheme != "https" ||
                    request.url.host !in setOf("www.google.com", "consent.google.com"))

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                failed = true
                return true
            }

            override fun onPageFinished(view: WebView, url: String?) {
                view.rejectOptionalGoogleCookies(url)
            }
        }
        val language = if (czechUi) "hl=cs&gl=cz" else "hl=en&gl=us"
        web.loadUrl("https://www.google.com/maps?cid=$cid&$language")
        var idleTicks = 0
        repeat(30) {
            delay(850)
            if (failed) return@withContext collected.isNotEmpty()
            if (web.url?.startsWith(MAPS_URL) != true) return@repeat
            val reply = withTimeoutOrNull(1_500L) {
                suspendCancellableCoroutine<String?> { continuation ->
                    web.evaluateJavascript(COLLECT_REVIEWS) { data ->
                        if (continuation.isActive) continuation.resume(data)
                    }
                }
            } ?: return@repeat
            val batch = withContext(Dispatchers.Default) { GooglePlaceMedia.publicReviewDetails(reply) }
            val previousCount = collected.size
            val previousHistogram = histogram
            batch.reviews.forEach { review ->
                val key = review.id ?: "${review.author}|${review.stars}|${review.relativeTime}"
                val previous = collected[key]
                if (previous == null || review.text.orEmpty().length > previous.text.orEmpty().length) collected[key] = review
            }
            if (batch.histogram.isNotEmpty()) histogram = batch.histogram
            if (batch.reviews.isNotEmpty() || previousHistogram != histogram) {
                if (previousCount != collected.size || previousHistogram != histogram) onReviews(PublicPlaceReviews(collected.values.toList(), histogram))
                idleTicks = if (previousCount == collected.size) idleTicks + 1 else 0
            }
            if (collected.size >= 45 || collected.size > 5 && idleTicks >= 8) return@withContext true
        }
        collected.isNotEmpty()
    } finally {
        web.destroy()
    }
}

private const val MAPS_URL = "https://www.google.com/maps"

private const val COLLECT_REVIEWS = """(() => {
    const label = element => (element.getAttribute('aria-label') || element.textContent || '').trim();
    const tab = [...document.querySelectorAll('[role="tab"]')].find(element => /^(?:reviews(?: for .+)?|recenze(?: pro .+)?)$/i.test(label(element)));
    if (tab && tab.getAttribute('aria-selected') !== 'true') tab.click();
    window.kiteReviewTicks = (window.kiteReviewTicks || 0) + 1;
    if (window.kiteReviewTicks >= 4 && !window.kiteReviewExpanded) {
        const all = [...document.querySelectorAll('button')].find(element => /^(?:(?:see |show |read )?(?:more|all) (?:[\d,]+ )?reviews\b|(?:zobrazit |přečíst )?(?:další|všechny) recenze)/i.test(label(element)));
        if (all) { all.click(); window.kiteReviewExpanded = true; }
    }
    const text = (card, selector) => card.querySelector(selector)?.textContent?.trim() || null;
    const reviews = Array.from(document.querySelectorAll('.jJc9Ad')).slice(0, 100).flatMap(card => {
        if (!card.matches('[data-review-id]') && !card.querySelector('[data-review-id]')) return [];
        const author = text(card, '.d4r55,.Vpc5Fe,.TSUbDb');
        if (!author) return [];
        const stars = Array.from(card.querySelectorAll('[role="img"][aria-label]'))
            .map(el => el.getAttribute('aria-label')?.match(/^([1-5])(?:\.0)?\s/))
            .find(Boolean);
        const photos = Array.from(card.querySelectorAll('img,button[style],div[style]')).flatMap(el => {
            const urls = Array.from((el.style.backgroundImage || '').matchAll(/url\(["']?([^"')]+)["']?\)/g), match => match[1]);
            if (el instanceof HTMLImageElement && (el.currentSrc || el.src)) urls.push(el.currentSrc || el.src);
            return urls;
        });
        const avatar = card.querySelector('img[src*="/a/"], img[src*="/a-"], img[src*="/a0-"]')?.src || null;
        const likeButton = [...card.querySelectorAll('button[aria-label]')].find(button =>
            /^(like|helpful|líbí)/i.test(button.getAttribute('aria-label') || ''));
        const likeText = likeButton?.querySelector('.pkWtMe')?.textContent?.trim() || likeButton?.textContent?.trim() || '';
        const likes = /^\d+$/.test(likeText) ? Number(likeText) : null;
        return [{author, id: card.getAttribute('data-review-id') || card.querySelector('[data-review-id]')?.getAttribute('data-review-id'),
            avatar, likes, rating: stars ? Number(stars[1]) : null,
            text: text(card, '.wiI7pd'), time: text(card, '.rsqaWe'), photos: [...new Set(photos)].slice(0, 16)}];
    });
    const stars = new Map();
    for (const element of document.querySelectorAll('tr[aria-label]')) {
        const match = element.getAttribute('aria-label')?.match(/^\s*([1-5])\s+stars?[,\s]+([\d,\s]+)\s+reviews?\b/i);
        if (match) stars.set(Number(match[1]), Number(match[2].replace(/[^\d]/g, '')));
    }
    const histogram = [1,2,3,4,5].map(score => stars.get(score) ?? null);
    const lastCard = [...document.querySelectorAll('.jJc9Ad')].pop();
    for (let pane = lastCard?.parentElement; pane; pane = pane.parentElement) {
        if (pane.scrollHeight <= pane.clientHeight + 12 || !/auto|scroll/.test(getComputedStyle(pane).overflowY)) continue;
        pane.scrollTop += Math.max(220, pane.clientHeight * 0.75);
        break;
    }
    return {reviews, histogram: histogram.every(count => count !== null) ? histogram : []};
})();"""
