package no.josefus.abuhint.conversation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class ConversationTurnsTest {
    private val turns = ConversationTurns()
    private val id = ConversationId("alice", Assistant.ABU_HINT)

    @Test
    fun `neste tur i samtalen venter til det strømmede svaret er ferdig`() {
        lateinit var openStream: ReplyListener
        turns.stream(id, RecordingListener()) { openStream = it }

        val next = CompletableFuture.supplyAsync { turns.run(id) { "ferdig" } }
        Thread.sleep(100)
        assertFalse(next.isDone)

        openStream.onComplete("svar")
        assertEquals("ferdig", next.get(5, TimeUnit.SECONDS))
    }

    @Test
    fun `to samtaler venter ikke på hverandre`() {
        turns.stream(id, RecordingListener()) { }

        assertEquals("ferdig", turns.run(ConversationId("alice", Assistant.ABDIKVERRULANT)) { "ferdig" })
    }

    @Test
    fun `en feil frigir samtalen og sendes til mottakeren én gang`() {
        val listener = RecordingListener()

        turns.stream(id, listener) {
            it.onError(IllegalStateException("modellen feilet"))
            error("startet ikke")
        }
        assertThrows(IllegalStateException::class.java) { turns.run(id) { error("synkron feil") } }

        assertEquals("ferdig", turns.run(id) { "ferdig" })
        assertEquals(listOf("modellen feilet"), listener.errors.map { it.message })
    }
}
