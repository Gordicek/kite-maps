package app.kite.core

/** A geotagged article is accepted only when its title identifies the selected place. */
object PlaceReference {
    data class Article(val title: String, val url: String, val extract: String)
    private val client = Http.client(5)
    private val headers = mapOf("User-Agent" to OSRM.userAgent)

    suspend fun find(place: Place, locale: String): Article? {
        val language = locale.substringBefore('-').takeIf { it.matches(Regex("[a-z]{2,3}")) } ?: "en"
        val api = "https://$language.wikipedia.org/w/api.php"
        val geo = urlEnc("${place.location.lat}|${place.location.lng}")
        val search = Http.getOrNull("$api?action=query&list=geosearch&gscoord=$geo&gsradius=900&gslimit=25&format=json",
            headers, client) ?: return null
        val entries = Json.obj(search.body)?.get("query").asMap()?.get("geosearch").asMaps().orEmpty()
        val name = comparable(place.name)
        if (name.length < 3) return null
        val best = entries.firstOrNull { (it["title"] as? String)?.let(::comparable) == name } ?: return null
        val id = best["pageid"].long() ?: return null
        val detail = Http.getOrNull("$api?action=query&prop=extracts&exintro=1&explaintext=1&exchars=1000&pageids=$id&format=json",
            headers, client) ?: return null
        val page = Json.obj(detail.body)?.get("query").asMap()?.get("pages").asMap()?.get(id.toString()).asMap()
        val extract = (page?.get("extract") as? String)?.trim()?.takeIf(String::isNotBlank) ?: return null
        return Article(best["title"] as String, "https://$language.wikipedia.org/?curid=$id", extract.take(1100))
    }

    private fun comparable(name: String): String = Place.fold(name).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
}
