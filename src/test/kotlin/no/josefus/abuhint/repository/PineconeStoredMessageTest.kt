package no.josefus.abuhint.repository

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.UserMessage
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PineconeStoredMessageTest {

    @Test
    fun `tailNewMessages finner nye meldinger naar vinduet er fullt`() {
        val previous = (1..100).map { UserMessage("m$it") }
        val current = previous.drop(1) + UserMessage("m101")

        val tail = PineconeStoredMessage.tailNewMessages(previous, current)

        assertEquals(1, tail.size)
        assertEquals("m101", tail.single().let { (it as UserMessage).singleText() })
    }

    @Test
    fun `tailNewMessages ignorerer endret systemprompt ved sammenligning`() {
        val previous = listOf(SystemMessage("dag 1"), UserMessage("a"), UserMessage("b"))
        val current = listOf(SystemMessage("dag 2"), UserMessage("b"), UserMessage("c"))

        val tail = PineconeStoredMessage.tailNewMessages(previous, current)

        assertEquals(1, tail.size)
        assertEquals("c", (tail.single() as UserMessage).singleText())
    }

    @Test
    fun `tailNewMessages lagrer kun siste tur under lang simulering`() {
        var previous = emptyList<ChatMessage>()
        var window = emptyList<ChatMessage>()
        var totalTail = 0
        repeat(80) { turn ->
            val day = SystemMessage("dag ${turn + 1}")
            val user = UserMessage("u${turn + 1}")
            val ai = AiMessage("a${turn + 1}")
            window = (window + day + user + ai).takeLast(100)
            if (previous.isNotEmpty()) {
                val tail = PineconeStoredMessage.tailNewMessages(previous, window)
                assertTrue(tail.size in 1..3, "turn ${turn + 1} tail=${tail.size}")
                totalTail += tail.size
            }
            previous = window
        }
        assertTrue(totalTail < 250, "for mange lagrede rader simulert: $totalTail")
    }

    @Test
    fun `tailNewMessages lagrer ikke hele historikken ved ugjenkjennelig glide`() {
        val previous = listOf(UserMessage("a"), UserMessage("b"))
        val current = listOf(UserMessage("x"), UserMessage("y"))

        val tail = PineconeStoredMessage.tailNewMessages(previous, current)

        assertTrue(tail.isEmpty())
    }

    @Test
    fun `parser hopper over korrupt AI og gamle systemprompter`() {
        assertNull(PineconeStoredMessage.parseFormattedText("SYSTEM: You are a coach"))
        assertNull(PineconeStoredMessage.parseFormattedText("AI: AiMessage { text = \"Hei"))
        assertTrue(
            PineconeStoredMessage.parseFormattedTextForWarmLoad(
                "${PineconeStoredMessage.SUMMARY_PREFIX} (turn 1): hello",
            ) is UserMessage,
        )
    }
}