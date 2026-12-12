package app.kite

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceRankingTests {
    @Test
    fun ranksHighQualityNeuralVoicesFirst() {
        val voices = listOf(
            VoiceOption("cs-offline-low", "Čeština · Offline 1", "cs-CZ", quality = 300, network = false),
            VoiceOption("cs-neural-high", "Čeština · Neural 1", "cs-CZ", quality = 500, network = true),
            VoiceOption("cs-local-high", "Čeština · HD 1", "cs-CZ", quality = 500, network = false),
        )
        val ranked = rankVoiceOptions(voices)
        assertEquals(listOf("cs-neural-high", "cs-local-high", "cs-offline-low"), ranked.map { it.id })
    }
}
