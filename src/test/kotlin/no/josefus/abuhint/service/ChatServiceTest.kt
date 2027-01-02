package no.josefus.abuhint.service

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.service.AiServices
import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.ConversationMemory
import no.josefus.abuhint.conversation.ConversationTurns
import no.josefus.abuhint.conversation.InMemoryConversationLog
import no.josefus.abuhint.conversation.RecordingListener
import no.josefus.abuhint.conversation.ScriptedModel
import no.josefus.abuhint.privacy.PrivacyCheckFailedException
import no.josefus.abuhint.privacy.ScriptedPrivacy
import no.josefus.abuhint.repository.ConcretePineconeChatMemoryStore
import no.josefus.abuhint.repository.TechAdvisorAssistant
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@ExtendWith(OutputCaptureExtension::class)
class ChatServiceTest {

    private val model = ScriptedModel()
    private val conversationLog = InMemoryConversationLog()
    private val privacy = ScriptedPrivacy(conversationLog, enabled = true)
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

    @Test
    fun `feilmeldingen fra modellen logges ikke`(output: CapturedOutput) {
        model.failure = RuntimeException("Avviste teksten: Kari har diabetes")

        service().processGeminiChatStream("hei", usageContext("alice"), RecordingListener())

        assertTrue("RuntimeException" in output.all)
        assertFalse("Kari har diabetes" in output.all)
    }

    @Test
    fun `godkjent melding går til vanlig modell, og svaret blir søkbart`() {
        privacy.classifier.replies += AiMessage.from("OK")
        model.replies += AiMessage.from("Hei!")

        assertEquals("Hei!", service(privacy).processGeminiChat("hei", usageContext("alice")))

        assertTrue(privacy.euModel.requests.isEmpty())
        verify(pinecone).rememberTurn("ABDIKVERRULANT:alice", "hei", "Hei!")
    }

    @Test
    fun `for personlig melding får svar fra EU uten minnesøk, Pinecone eller vanlig modell`() {
        privacy.classifier.replies += AiMessage.from("PRIVAT")
        privacy.euModel.replies += AiMessage.from("Ta en rolig prat.")

        val reply = service(privacy).processGeminiChat("Kari er sykmeldt", usageContext("alice"))

        assertEquals("Ta en rolig prat.", reply)
        assertTrue(model.requests.isEmpty())
        verifyNoInteractions(memoryContext, pinecone)
    }

    @Test
    fun `strømmen blir værende i EU når EU-modellen feiler`() {
        privacy.classifier.replies += AiMessage.from("PRIVAT")
        privacy.euModel.failure = RuntimeException("Nede")
        val listener = RecordingListener()

        service(privacy).processGeminiChatStream("Kari er sykmeldt", usageContext("alice"), listener)

        assertTrue(listener.tokens.single().startsWith("Beklager"))
        assertEquals(2, privacy.euModel.requests.size)
        assertTrue(model.requests.isEmpty())
        verifyNoInteractions(memoryContext, pinecone)
    }

    @Test
    fun `strømmen stopper uten tekst når sjekken feiler`() {
        privacy.classifier.failure = RuntimeException("Nede")
        val listener = RecordingListener()

        service(privacy).processGeminiChatStream("Kari er sykmeldt", usageContext("alice"), listener)

        assertTrue(listener.errors.single() is PrivacyCheckFailedException)
        assertTrue(listener.tokens.isEmpty())
        assertTrue(model.requests.isEmpty() && privacy.euModel.requests.isEmpty())
        verifyNoInteractions(memoryContext, pinecone)
    }

    private fun service(privacy: ScriptedPrivacy = ScriptedPrivacy(conversationLog, enabled = false)) =
        ChatService(
            assistant,
            memoryContext,
            SimpleTokenizer(),
            ConversationTurns(),
            pinecone,
            privacy.router,
            privacy.euAssistants,
        )

    private fun usageContext(userId: String) = TokenUsageContext(userId, "samme-chat", "TECH_ADVISOR", "web")
}
