package no.josefus.abuhint.repository

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.SystemMessage
import org.junit.jupiter.api.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PineconeStoredMessageTest {

    @Test
    fun `parser hopper over korrupt AI og gamle systemprompter`() {
        assertNull(PineconeStoredMessage.parseFormattedText("SYSTEM: You are a coach"))
        assertNull(PineconeStoredMessage.parseFormattedText("AI: AiMessage { text = \"Hei"))
        assertTrue(
            PineconeStoredMessage.parseFormattedText(
                "${PineconeStoredMessage.SUMMARY_PREFIX} (turn 1): hello",
            ) is SystemMessage,
        )
    }
}