package no.josefus.abuhint.conversation

import dev.langchain4j.agent.tool.Tool
import dev.langchain4j.agent.tool.ToolExecutionRequest
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.ToolExecutionResultMessage
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.service.AiServices
import dev.langchain4j.service.MemoryId
import dev.langchain4j.service.TokenStream
import dev.langchain4j.service.V
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import dev.langchain4j.service.SystemMessage as SystemPrompt
import dev.langchain4j.service.UserMessage as UserPrompt

/** Kjører en ekte LangChain4j-assistent mot minnet, med en skriptet modell i stedet for OpenAI. */
class ConversationMemoryTest {
    private val id = ConversationId("alice", Assistant.ABU_HINT)
    private val log = InMemoryConversationLog()
    private val model = ScriptedModel()

    private val assistant = AiServices.builder(TestAssistant::class.java)
        .chatModel(model)
        .streamingChatModel(model.streaming)
        .tools(ClockTool())
        .chatMemoryProvider { ConversationMemory(ConversationId.fromMemoryId(it as String)!!, log) }
        .build()

    @Test
    fun `modellen ser tidligere turer, men instruksen lagres ikke i loggen`() {
        model.replies += listOf(AiMessage.from("Hei!"), AiMessage.from("Fint."))

        assistant.chat(id.memoryId, "instruks 1", "Hallo")
        assistant.chat(id.memoryId, "instruks 2", "Hvordan går det?")

        assertEquals(
            listOf(
                SystemMessage.from("instruks 2"),
                UserMessage.from("Hallo"),
                AiMessage.from("Hei!"),
                UserMessage.from("Hvordan går det?"),
            ),
            model.requests.last(),
        )
        assertEquals(4, log.recentMessages(id).size)
    }

    @Test
    fun `verktøyresultater blir med i loggen`() {
        model.replies += listOf(AiMessage.from(CLOCK_REQUEST), AiMessage.from("Klokka er tolv."))

        assistant.chat(id.memoryId, "instruks", "Hva er klokka?")

        assertEquals(
            listOf(
                UserMessage.from("Hva er klokka?"),
                AiMessage.from(CLOCK_REQUEST),
                ToolExecutionResultMessage.builder().id("1").toolName("clock").text("12:00").isError(false).build(),
                AiMessage.from("Klokka er tolv."),
            ),
            log.recentMessages(id),
        )
    }

    @Test
    fun `et avbrutt verktøykall sendes ikke til modellen på nytt`() {
        log.append(id, UserMessage.from("Hva er klokka?"))
        log.append(id, AiMessage.from(CLOCK_REQUEST))
        model.replies += AiMessage.from("Hei!")

        assistant.chat(id.memoryId, "instruks", "Er du der?")

        assertEquals(
            listOf(SystemMessage.from("instruks"), UserMessage.from("Hva er klokka?"), UserMessage.from("Er du der?")),
            model.requests.last(),
        )
    }

    @Test
    fun `en lang samtale starter alltid med en brukermelding`() {
        log.append(id, AiMessage.from("Hei"))
        repeat(60) {
            log.append(id, UserMessage.from("Spørsmål $it"))
            log.append(id, AiMessage.from("Svar $it"))
        }
        model.replies += AiMessage.from("Hei!")

        assistant.chat(id.memoryId, "instruks", "Er du der?")

        assertInstanceOf(UserMessage::class.java, model.requests.last()[1])
    }

    @Test
    fun `nytt forsøk etter modellfeil lagrer ikke spørsmålet to ganger`() {
        assertThrows(RuntimeException::class.java) { assistant.chat(id.memoryId, "instruks", "Hallo") }
        model.replies += AiMessage.from("Hei!")

        assistant.chat(id.memoryId, "instruks", "Hallo")

        assertEquals(listOf(UserMessage.from("Hallo"), AiMessage.from("Hei!")), log.recentMessages(id))
    }

    @Test
    fun `turen stopper før modellen kalles når loggen ikke kan lagres`() {
        log.failing = { true }

        assertThrows(RuntimeException::class.java) { assistant.chat(id.memoryId, "instruks", "Hallo") }

        assertEquals(0, model.requests.size)
    }

    @Test
    fun `strømmet svar som ikke kan lagres, ender med feil`() {
        log.failing = { it is AiMessage }
        model.replies += AiMessage.from("Hei!")
        val error = CompletableFuture<Throwable?>()

        assistant.chatStream(id.memoryId, "instruks", "Hallo")
            .onPartialResponse { }
            .onCompleteResponse { error.complete(null) }
            .onError { error.complete(it) }
            .start()

        assertEquals("Kan ikke lagre", error.get(5, TimeUnit.SECONDS)?.message)
    }
}

private val CLOCK_REQUEST = ToolExecutionRequest.builder().id("1").name("clock").arguments("{}").build()

private class ClockTool {
    @Tool fun clock(): String = "12:00"
}

private interface TestAssistant {
    @SystemPrompt("{{prompt}}")
    fun chat(@MemoryId id: String, @V("prompt") prompt: String, @UserPrompt message: String): String

    @SystemPrompt("{{prompt}}")
    fun chatStream(@MemoryId id: String, @V("prompt") prompt: String, @UserPrompt message: String): TokenStream
}
