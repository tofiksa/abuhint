package no.josefus.abuhint.repository

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.agent.tool.ToolExecutionRequest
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
    fun `parser hopper over korrupt AI og gamle systemprompter`() {
        assertNull(PineconeStoredMessage.parseFormattedText("SYSTEM: You are a coach"))
        assertNull(PineconeStoredMessage.parseFormattedText("AI: AiMessage { text = \"Hei"))
        assertTrue(
            PineconeStoredMessage.parseFormattedText(
                "SYSTEM: Summary (turn 1): hello",
                summaryAsUserMessage = true,
            ) is UserMessage,
        )
    }
}