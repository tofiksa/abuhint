package no.josefus.abuhint.service

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.service.AiServices
import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.ConversationMemory
import no.josefus.abuhint.conversation.ConversationTurns
import no.josefus.abuhint.conversation.InMemoryConversationLog
import no.josefus.abuhint.conversation.RecordingListener
import no.josefus.abuhint.conversation.ScriptedModel
import no.josefus.abuhint.repository.ConcretePineconeChatMemoryStore
import no.josefus.abuhint.repository.TechAdvisorAssistant
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatServiceTest {

    private val model = ScriptedModel()
    private val conversationLog = InMemoryConversationLog()
    private val pinecone = mock<ConcretePineconeChatMemoryStore>()
    private val memoryContext = mock<MemoryContextService> { on { recap(any(), any(), any(), any()) } doReturn "" }
    private val assistant = AiServices.builder(TechAdvisorAssistant::class.java)
        .chatModel(model)
        .streamingChatModel(model.streaming)
        .chatMemoryProvider { ConversationMemory(ConversationId.fromMemoryId(it as String)!!, conversationLog) }
        .build()

    @Test
    fun `vanlig tur blir søkbar i Pinecone under brukerens egen samtale`() {
        model.replies += AiMessage.from("Hei!")

        service().processGeminiChat("hei", usageContext("alice"))

        verify(pinecone).rememberTurn("ABDIKVERRULANT:alice", "hei", "Hei!")
    }

    @Test
    fun `brukere med samme chatId ser ikke hverandres meldinger`() {
        model.replies += listOf(AiMessage.from("Hei Alice"), AiMessage.from("Hei Bob"))

        service().processGeminiChat("hemmelig", usageContext("alice"))
        service().processGeminiChat("hei", usageContext("bob"))

        assertFalse(model.requests.last().toString().contains("hemmelig"))
    }

    @Test
    fun `turen stopper når loggen ikke kan lagres`() {
        conversationLog.failing = { true }

        assertThrows<IllegalStateException> { service().processGeminiChat("hei", usageContext("alice")) }

        assertTrue(model.requests.isEmpty())
        verifyNoInteractions(pinecone)
    }

    @Test
    fun `strømmen gir et trygt svar når modellen dikter opp et verktøy`() {
        model.failure = RuntimeException("no such tool exists, see hallucinatedToolNameStrategy")
        val listener = RecordingListener()

        service().processGeminiChatStream("hei", usageContext("alice"), listener)

        assertTrue(listener.tokens.single().contains("nettsøk"))
        assertFalse(listener.tokens.single().contains("hallucinatedToolNameStrategy"))
    }

    @Test
    fun `strømmen gir en vennlig tekst når modellen feiler før første ord`() {
        model.failure = RuntimeException("Nede")
        val listener = RecordingListener()

        service().processGeminiChatStream("hei", usageContext("alice"), listener)

        assertEquals(listOf(""), listener.replies)
        assertTrue(listener.tokens.single().startsWith("Beklager"))
    }

    private fun service() =
        ChatService(assistant, memoryContext, SimpleTokenizer(), ConversationTurns(), pinecone)

    private fun usageContext(userId: String) = TokenUsageContext(userId, "samme-chat", "TECH_ADVISOR", "web")
}
