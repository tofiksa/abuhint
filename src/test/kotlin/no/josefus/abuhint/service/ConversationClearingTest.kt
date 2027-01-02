package no.josefus.abuhint.service

import dev.langchain4j.data.message.UserMessage
import no.josefus.abuhint.conversation.Assistant
import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.ConversationTurns
import no.josefus.abuhint.conversation.InMemoryConversationLog
import no.josefus.abuhint.repository.ConcretePineconeChatMemoryStore
import no.josefus.abuhint.secretary.SecretaryTaskService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class ConversationClearingTest {
    private val log = InMemoryConversationLog()
    private val turns = ConversationTurns()
    private val memoryStore = mock<ConcretePineconeChatMemoryStore>()
    private val taskService = mock<SecretaryTaskService>()
    private val clearing = ConversationClearing(turns, log, memoryStore, taskService)

    private val abuHint = ConversationId("alice", Assistant.ABU_HINT)
    private val abdikverrulant = ConversationId("alice", Assistant.ABDIKVERRULANT)

    init {
        listOf(abuHint, abdikverrulant).forEach {
            log.append(it, UserMessage.from("Hei"))
            log.lockToEu(it)
        }
    }

    @Test
    fun `tømming av Abu-Hint sletter logg, lås, minne og oppgaver`() {
        clearing.clear(abuHint)

        assertTrue(log.recentMessages(abuHint).isEmpty())
        assertFalse(log.isLockedToEu(abuHint))
        verify(memoryStore).forget(abuHint.memoryId)
        verify(taskService).deleteTasks("alice")
    }

    @Test
    fun `tømming av Abdikverrulant lar Abu-Hint og oppgavene stå`() {
        clearing.clear(abdikverrulant)

        assertTrue(log.recentMessages(abdikverrulant).isEmpty())
        assertEquals(1, log.recentMessages(abuHint).size)
        assertTrue(log.isLockedToEu(abuHint))
        verify(memoryStore, never()).forget(abuHint.memoryId)
        verify(taskService, never()).deleteTasks(any())
    }

    @Test
    fun `EU-låsen står når minnet ikke kan slettes`() {
        whenever(memoryStore.forget(abuHint.memoryId)).thenThrow(IllegalStateException("Pinecone svarer ikke"))

        assertThrows<IllegalStateException> { clearing.clear(abuHint) }

        assertTrue(log.isLockedToEu(abuHint))
        assertEquals(1, log.recentMessages(abuHint).size)
    }

    @Test
    fun `tømming venter på turen som pågår, så svaret ikke blir liggende igjen`() {
        val turnStarted = CountDownLatch(1)
        val finishTurn = CountDownLatch(1)
        val turn = CompletableFuture.runAsync {
            turns.run(abuHint) {
                turnStarted.countDown()
                assertTrue(finishTurn.await(5, TimeUnit.SECONDS))
                log.append(abuHint, UserMessage.from("Sent svar"))
            }
        }
        assertTrue(turnStarted.await(5, TimeUnit.SECONDS))

        val clear = CompletableFuture.runAsync { clearing.clear(abuHint) }
        assertThrows<TimeoutException> { clear.get(200, TimeUnit.MILLISECONDS) }
        finishTurn.countDown()
        CompletableFuture.allOf(turn, clear).get(5, TimeUnit.SECONDS)

        assertTrue(log.recentMessages(abuHint).isEmpty())
    }
}
