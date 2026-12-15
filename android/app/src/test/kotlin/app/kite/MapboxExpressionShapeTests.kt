package app.kite

import app.kite.core.Json
import org.junit.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Mapbox reads the map's zoom only as the input of a top-level "step" or "interpolate"; anywhere
 * else in an expression it refuses the layer. MapLibre takes a zoom anywhere, so such a layer
 * works on one engine and is refused on the other, and the refusal once cost the whole Mapbox
 * map. Every raw expression that goes into a layer is checked here for that one rule.
 */
class MapboxExpressionShapeTests {
    private val expressions: Map<String, String> = mapOf(
        "NET_CLASS_WEIGHT" to KiteMap.NET_CLASS_WEIGHT,
        "NET_EDGE" to KiteMap.NET_EDGE,
        "NET_CORE" to KiteMap.NET_CORE,
        "NET_OFFSET" to KiteMap.NET_OFFSET,
        "NET_CASE_ALPHA" to KiteMap.NET_CASE_ALPHA,
        "NET_CORE_ALPHA" to KiteMap.NET_CORE_ALPHA,
        "NET_CASE_ALPHA_DIM" to KiteMap.NET_CASE_ALPHA_DIM,
        "NET_CORE_ALPHA_DIM" to KiteMap.NET_CORE_ALPHA_DIM,
        "network colour, day" to KiteMap.transitPaint(dark = false),
        "network colour, night" to KiteMap.transitPaint(dark = true),
        "route width" to KiteMap.routeFillWidth(),
        "route edge width" to KiteMap.routeEdgeWidth(),
        "congestion" to KiteMap.CONGESTION_PAINT,
        "arrow scale" to KiteMap.ARROW_SCALE,
        "arrow width" to KiteMap.ARROW_WIDTH,
        "arrow fill" to KiteMap.ARROW_FILL,
        "arrow edge" to KiteMap.ARROW_EDGE,
        "puck scale" to KiteMap.PUCK_SCALE,
        "stop radius" to KiteMap.TRANSIT_STOP_RADIUS,
        "stop stroke" to KiteMap.TRANSIT_STOP_STROKE,
        "vehicle badge" to KiteMap.LIVE_BADGE_SIZE,
        "alternative route" to KiteMap.alternativePaint("#5EEAD4"),
        "ambient icon size" to KiteMap.ambientIconSize(1.0),
    )

    /** Where the rule is broken in [expression], in words, or null where it holds. */
    private fun zoomMisuse(expression: String): String? {
        @Suppress("UNCHECKED_CAST")
        val root = Json.obj("{\"e\":$expression}")?.get("e")
        // A constant (a number, a colour, true) reads no zoom at all.
        if (root !is List<*>) return null
        val offender = root[0] as? String ?: return "does not start with an operator"
        val misused = mutableListOf<String>()
        fun walk(node: Any?, path: List<Int>) {
            if (node !is List<*>) return
            node.forEachIndexed { index, item ->
                if (item == "zoom") {
                    val holder = path
                    val allowed = (holder == listOf(1) && offender == "step") ||
                        (holder == listOf(2) && offender.startsWith("interpolate"))
                    if (!allowed) misused += "zoom at ${path + index}"
                }
                walk(item, path + index)
            }
        }
        walk(root, emptyList())
        return misused.firstOrNull()
    }

    @Test fun noExpressionReadsTheZoomOutsideATopLevelStepOrInterpolate() {
        assertTrueAtLeast(expressions.size, 20)
        for ((name, expression) in expressions) assertNull(zoomMisuse(expression), "$name: $expression")
    }

    @Test fun theExpressionsThatTookTheMapboxMapDownAreCaught() {
        assertNotNull(zoomMisuse("""["*",["coalesce",["get","lane"],0],["interpolate",["linear"],["zoom"],11,1.0,16,3.2]]"""),
            "zoom inside a multiplication, as the network's offset once was")
        assertNotNull(zoomMisuse("""["*",["interpolate",["linear"],["zoom"],10.0,0.55,10.6,0.9],0.16]"""),
            "a zoom expression multiplied to dim it")
        assertNotNull(zoomMisuse("""["case",[">=",["zoom"],13],1,0]"""), "zoom compared inside a case")
        assertNotNull(zoomMisuse("""["step",["get","level"],["step",["zoom"],1,2]]"""),
            "a zoom expression nested as an output")
    }

    @Test fun theRuleAllowsWhatMapboxAllows() {
        assertNull(zoomMisuse("""["interpolate",["linear"],["zoom"],11,["*",["coalesce",["get","lane"],0],1.0],16,3.2]"""),
            "zoom as the input, with the feature read inside the outputs")
        assertNull(zoomMisuse("""["step",["zoom"],["case",["==",["get","focused"],true],1.15,0],13,1]"""))
        assertNull(zoomMisuse("""["match",["get","cls"],"tram",0.86,0.66]"""), "no zoom at all")
        assertNull(zoomMisuse("true"))
        // The rule is not empty: most of the real expressions do read the zoom, at the top.
        kotlin.test.assertTrue(expressions.count { it.value.contains("\"zoom\"") } >= 10,
            "only ${expressions.count { it.value.contains("\"zoom\"") }} of the layer expressions read the zoom")
    }

    private fun assertTrueAtLeast(size: Int, minimum: Int) = kotlin.test.assertTrue(size >= minimum, "only $size expressions listed")
}
