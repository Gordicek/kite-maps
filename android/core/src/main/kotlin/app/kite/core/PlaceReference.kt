package app.kite.core

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

object PlaceReference {
    data class Chapter(val title: String, val excerpt: String)
    data class Article(val title: String, val url: String, val extract: String, val chapters: List<Chapter>)
    data class Reference(val title: String, val url: String, val location: LatLng, val language: String, val id: Long,
                         val item: String?)
    private val client = Http.client(6)
    private val headers = mapOf("User-Agent" to OSRM.userAgent)
    private val languageCode = Regex("[a-z]{2,3}")
    private val wikidataItem = Regex("Q[1-9][0-9]{0,15}")
    private val headings = Regex("""(?m)^={2,4}\s*([^=\n]+?)\s*={2,4}\s*$""")
    private val excluded = listOf("reference", "literatur", "external link", "odkaz", "poznamk", "see also", "gallery", "galerie")

    private fun language(locale: String) = locale.substringBefore('-').lowercase().takeIf(languageCode::matches) ?: "en"

    suspend fun nearby(at: LatLng, locale: String, radius: Int = 1500): List<Reference> {
        val lang = language(locale)
        val geo = urlEnc("${at.lat}|${at.lng}")
        val pages = query(lang, "generator=geosearch&ggscoord=$geo&ggsradius=${radius.coerceIn(100, 10_000)}" +
            "&ggslimit=30&prop=coordinates%7Cpageprops").orEmpty()
        return pages.mapNotNull { page ->
            val coord = page["coordinates"].asMaps()?.firstOrNull() ?: return@mapNotNull null
            val point = LatLng(coord["lat"].num() ?: return@mapNotNull null, coord["lon"].num() ?: return@mapNotNull null)
            val id = page["pageid"].long() ?: return@mapNotNull null
            val title = page["title"] as? String ?: return@mapNotNull null
            val props = page["pageprops"].asMap().orEmpty()
            if ("disambiguation" in props) return@mapNotNull null
            Reference(title, articleUrl(lang, id), point, lang, id, props["wikibase_item"] as? String)
        }.sortedBy { it.location.distanceTo(at) }
    }

    suspend fun find(place: Place, locale: String): Article? {
        val lang = language(locale)
        if (place.wikipediaPageId != null && place.wikipediaLanguage?.matches(languageCode) == true) {
            load(place.wikipediaLanguage, "pageids=${place.wikipediaPageId}")?.let { return it }
        }
        val tagged = place.wikipediaTag?.split(':', limit = 2)
        val item = place.wikidataId?.takeIf(wikidataItem::matches)
        if (item != null && tagged?.firstOrNull() != lang) {
            localArticle(item, lang)?.let { return it }
        }
        if (tagged?.size == 2 && tagged[0].matches(languageCode) && tagged[1].isNotBlank()) {
            load(tagged[0], "titles=${urlEnc(tagged[1])}&redirects=1")?.let { return it }
        }
        val name = comparable(place.name)
        if (name.length < 3) return null
        val languages = listOf(lang, "en").distinct()
        val nearby = coroutineScope { languages.map { code -> async { nearby(place.location, code) } }.map { it.await() }.flatten() }
        val best = nearby.firstOrNull { comparable(it.title.substringBefore(" (")) == name }
            ?: aliasMatch(nearby, place, lang, name) ?: return null
        return (if (best.language != lang) best.item?.let { localArticle(it, lang) } else null)
            ?: load(best.language, "pageids=${best.id}")
    }

    private suspend fun aliasMatch(nearby: List<Reference>, place: Place, lang: String, name: String): Reference? {
        val candidates = nearby.filter { it.location.distanceTo(place.location) <= 300 && it.item?.matches(wikidataItem) == true }
            .distinctBy { it.item }.take(12)
        if (candidates.isEmpty()) return null
        val ids = candidates.joinToString("|") { requireNotNull(it.item) }
        val entities = wikidata("ids=${urlEnc(ids)}&props=labels%7Caliases&languages=$lang%7Cen") ?: return null
        return candidates.firstOrNull { candidate ->
            val data = entities[candidate.item].asMap().orEmpty()
            val labels = data["labels"].asMap().orEmpty().values.mapNotNull { it.asMap()?.get("value") as? String }
            val aliases = data["aliases"].asMap().orEmpty().values.flatMap { it.asMaps().orEmpty() }
                .mapNotNull { it["value"] as? String }
            (labels + aliases).any { comparable(it) == name }
        }
    }

    private suspend fun localArticle(item: String, lang: String): Article? {
        if (!item.matches(wikidataItem)) return null
        val entity = wikidata("ids=$item&props=sitelinks&sitefilter=${lang}wiki")?.get(item).asMap()
        val title = entity?.get("sitelinks").asMap()?.get("${lang}wiki").asMap()?.get("title") as? String ?: return null
        return load(lang, "titles=${urlEnc(title)}&redirects=1")
    }

    private suspend fun wikidata(query: String): Map<String, Any?>? {
        val response = Http.getOrNull("https://www.wikidata.org/w/api.php?action=wbgetentities&format=json&$query", headers, client)
        return response?.takeIf { it.ok }?.let { Json.obj(it.body)?.get("entities").asMap() }
    }

    private suspend fun load(lang: String, selector: String): Article? {
        val page = query(lang, "$selector&prop=extracts%7Cpageprops&explaintext=1&exsectionformat=wiki")?.firstOrNull() ?: return null
        if ("disambiguation" in page["pageprops"].asMap().orEmpty()) return null
        val text = (page["extract"] as? String)?.trim()?.takeIf(String::isNotBlank)?.take(45_000) ?: return null
        val id = page["pageid"].long() ?: return null
        val title = page["title"] as? String ?: return null
        return article(title, articleUrl(lang, id), text)
    }

    internal fun article(title: String, url: String, text: String): Article {
        val matches = headings.findAll(text).toList()
        val intro = shorten(text.take(matches.firstOrNull()?.range?.first ?: text.length).trim(), 1300)
        val chapters = matches.mapIndexedNotNull { i, heading ->
            val name = heading.groupValues[1].trim()
            if (excluded.any { comparable(name).startsWith(it) }) return@mapIndexedNotNull null
            val end = matches.getOrNull(i + 1)?.range?.first ?: text.length
            val body = text.substring(heading.range.last + 1, end).trim()
            Chapter(name, shorten(body, 1550)).takeIf { body.length >= 70 }
        }.sortedByDescending {
            val name = comparable(it.title)
            listOf("histor", "legend", "povest", "archite", "zajim").any(name::contains)
        }.take(6)
        return Article(title, url, intro.ifBlank { chapters.firstOrNull()?.excerpt.orEmpty() }, chapters)
    }

    private fun shorten(text: String, limit: Int): String =
        if (text.length <= limit) text else text.take(limit).substringBeforeLast(' ').trimEnd() + "…"

    private suspend fun query(lang: String, query: String): List<Map<String, Any?>>? {
        val response = Http.getOrNull("https://$lang.wikipedia.org/w/api.php?action=query&format=json&formatversion=2&$query",
            headers, client)
        return response?.takeIf { it.ok }?.let { Json.obj(it.body)?.get("query").asMap()?.get("pages").asMaps() }
    }

    private fun articleUrl(lang: String, id: Long) = "https://$lang.wikipedia.org/?curid=$id"
    private fun comparable(name: String) = Place.fold(name).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
}
