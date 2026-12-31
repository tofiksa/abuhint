package no.josefus.abuhint.service

import dev.langchain4j.agent.tool.ToolExecutionRequest
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.ToolExecutionResultMessage
import dev.langchain4j.data.message.UserMessage
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class ChatMessageUtilsTest {

    @Test
    fun `AI-tekst med komma og parentes lagres helt`() {
        val text = "Hei, dette (er) svaret"
        assertEquals(text, ChatMessageUtils.getMessageText(AiMessage(text)))
    }

    @Test
    fun `rent verktøykall uten tekst`() {
        val toolCall = AiMessage.from(
            ToolExecutionRequest.builder()
                .id("call-1")
                .name("searchWeb")
                .arguments("{}")
                .build(),
        )
        assertEquals("", ChatMessageUtils.getMessageText(toolCall))
    }

    @Test
    fun `verktøyresultat har ingen tekst som kan lagres`() {
        val toolResult = ToolExecutionResultMessage.from("call-1", "readPhoneCalendar", """{"events":[{"title":"Tannlege"}]}""")
        assertEquals("", ChatMessageUtils.getMessageText(toolResult))
    }

    @Test
    fun `system og brukermelding`() {
        assertEquals("summary", ChatMessageUtils.getMessageText(SystemMessage("summary")))
        assertEquals("spørsmål", ChatMessageUtils.getMessageText(UserMessage("spørsmål")))
    }
}