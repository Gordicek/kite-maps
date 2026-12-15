package app.kite.core

/** Interpret only explicit qualifiers. Unknown words and street numbers stay in the provider query. */
data class SmartMapQuery(
    val term: String, val town: String? = null, val open: Boolean = false,
    val rated: Boolean = false, val nearest: Boolean = false, val cheap: Boolean = false,
) {
    companion object {
        private val whitespace = Regex("\\s+")
        private val towns = mapOf("opave" to "Opava", "olomouci" to "Olomouc", "ostrave" to "Ostrava",
            "praze" to "Praha", "brne" to "Brno", "plzni" to "Plzeň", "hlucine" to "Hlučín")
        private val category = Regex("^(pizza|pizzerie|kavarna|cafe|coffee|restaurace|restaurant|hotel|lekarna|pharmacy|bar|parkovani|parking|benzinka|lidl|albert|tesco|kaufland|shell|mcdonalds|kfc|billa|ikea|dm|pekarna|pub)$")
        private val name = Regex("[\\p{L}.-]{3,}")
        private val fillers = setOf("mi","prosim","please","me","ted","nyni","jeste","prave","now","still","near","nearby","pobliz","okoli","mne","kolem","meho")
        private val aroundMe = Regex("""(?:^|\s)(?:u m[eě]|kolem m[eě]|v (?:m[eé]m |m[eé]m bl[ií]zk[eé]m )?okol[ií]|near me|around me)(?=\s|$)""", RegexOption.IGNORE_CASE)
        private val imperative = setOf("najdi","vyhledej","ukaz","find","show","hledej")
        fun parse(input: String): SmartMapQuery {
            val raw = input.trim()
            if (raw.contains("://") || raw.none(Char::isWhitespace)) return SmartMapQuery(raw)
            val nearby = aroundMe.containsMatchIn(raw)
            val words = aroundMe.replace(raw, " ").trim().trimEnd('?', '!').split(whitespace)
            if (words.isEmpty() || words.first().isBlank()) return SmartMapQuery(raw)
            var open = false
            var rated = false
            var near = nearby
            var cheap = false
            val tokens = words.map { Place.fold(it.trim(',')) }
            val left = words.filterIndexed { i, _ ->
                val token = tokens[i]
                when {
                    token in setOf("otevreno","otevrena","otevrene","otevreny","otevrenou","otevrenych") ||
                        token == "open" && tokens.any { it == "now" || it == "still" } -> open = true
                    token in setOf("nejlepsi","dobry","dobra","dobre","dobrou","best","good","top-rated") -> rated = true
                    token in setOf("nejblizsi","nejbliz","nearest","closest","nearby","pobliz") ||
                        token == "near" && tokens.getOrNull(i+1) == "me" -> near = true
                    token in setOf("levna","levne","levnou","levny","nejlevnejsi","cheap","affordable") -> cheap = true
                    i == 0 && token in imperative -> Unit
                    else -> return@filterIndexed true
                }
                false
            }.filterNot { (near || open || tokens.first() in imperative) && Place.fold(it) in fillers }
            if (left.isEmpty()) return SmartMapQuery(input.trim())
            val split = left.indexOfLast { Place.fold(it) in setOf("v","ve","in") }
            val townStart = when {
                split > 0 && split < left.lastIndex && left.size - split <= 5 -> split + 1
                left.size in 2..5 && (left.size == 2 || left[1].firstOrNull()?.isUpperCase() == true) && category.matches(Place.fold(left.first().trimEnd(','))) -> 1
                else -> -1
            }
            val town = if (townStart > 0 && left.drop(townStart).all { name.matches(it) || Place.fold(it) in setOf("u","nad","pod","na","de","la") })
                left.drop(townStart).joinToString(" ").let { towns[Place.fold(it)] ?: it } else null
            val term = (if (town == null) left else left.take(if (split > 0) split else 1)).joinToString(" ").trimEnd(',')
            if (term.isBlank()) return SmartMapQuery(input.trim())
            val normalized = when (Place.fold(term)) {
                "lekarnu" -> "lékárna"
                "kavarnu" -> "kavárna"
                "restauraci" -> "restaurace"
                "benzinku" -> "benzínka"
                "pizzu" -> "pizza"
                "kavu" -> "káva"
                "pekarnu" -> "pekárna"
                "cerpaci stanici" -> "čerpací stanice"
                else -> term
            }
            return SmartMapQuery(normalized, town, open, rated, near, cheap)
        }
        fun branchesFirst(query: String, near: LatLng, places: List<Place>): List<Place> {
            if (places.size < 2) return places
            val key = Place.fold(query).trim()
            if (key.length < 2) return places
            val indices = places.indices.filter { Place.fold(places[it].name).let { n -> n == key || n.startsWith("$key ") } }
            if (indices.size < 2) return places
            val ranked = indices.map { places[it] }.sortedBy { it.location.distanceTo(near) }
            return places.toMutableList().apply { indices.forEachIndexed { index, pos -> this[pos] = ranked[index] } }
        }
    }
}
