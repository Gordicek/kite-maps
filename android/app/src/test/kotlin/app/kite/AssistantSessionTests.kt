package app.kite

import app.kite.core.AiProfile
import app.kite.core.AiProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AssistantSessionTests {
    private fun session() = AssistantSession(AiProfile(AiProvider.GEMINI, "test-model", "test-key"))

    @Test fun disablingAiCancelsTheCurrentOperationAndPreventsNewOnes() = runBlocking {
        withTimeout(3_000) {
            val session = session()
            val started = CompletableDeferred<Unit>()
            val request = async {
                session.run {
                    started.complete(Unit)
                    awaitCancellation()
                }
            }
            started.await()
            session.close()
            request.join()
            assertTrue(request.isCancelled)
            var called = false
            assertFailsWith<CancellationException> { session.run { called = true } }
            assertFalse(called)
        }
    }

    @Test fun summariesAreCachedByPlaceContentAndLanguage() = runBlocking {
        val session = session()
        var calls = 0
        suspend fun summary(language: String, review: String) = session.snippet(language, "place-1" to review) {
            listOf("summary ${++calls}")
        }
        assertEquals(listOf("summary 1"), summary("cs", "first"))
        assertEquals(listOf("summary 1"), summary("cs", "first"))
        assertEquals(listOf("summary 2"), summary("en", "first"))
        assertEquals(listOf("summary 3"), summary("cs", "changed"))
    }
}
