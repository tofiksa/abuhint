package no.josefus.abuhint.secretary

import no.josefus.abuhint.dto.PhoneCalendarRequest
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.service.AiServices
import no.josefus.abuhint.conversation.Assistant
import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.ConversationMemory
import no.josefus.abuhint.conversation.ConversationTurns
import no.josefus.abuhint.conversation.InMemoryConversationLog
import no.josefus.abuhint.conversation.RecordingListener
import no.josefus.abuhint.conversation.ScriptedModel
import no.josefus.abuhint.privacy.PrivacyCheckFailedException
import no.josefus.abuhint.privacy.ScriptedPrivacy
import no.josefus.abuhint.repository.ConcretePineconeChatMemoryStore
import no.josefus.abuhint.repository.SecretaryAssistant
import no.josefus.abuhint.service.MemoryContextService
import no.josefus.abuhint.service.SimpleTokenizer
import no.josefus.abuhint.service.TokenUsageContext
import no.josefus.abuhint.service.TokenUsageContextHolder
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecretaryChatServiceTest {

    private val model = ScriptedModel()
    private val conversationLog = InMemoryConversationLog()
    private val pinecone = mock<ConcretePineconeChatMemoryStore>()
    private val memoryContext = mock<MemoryContextService> {
        on { recap(any(), any(), any(), any()) } doReturn "Tidligere: liker te"
    }
    private val assistant = AiServices.builder(SecretaryAssistant::class.java)
        .chatModel(model)
        .streamingChatModel(model.streaming)
        .chatMemoryProvider { ConversationMemory(ConversationId.fromMemoryId(it as String)!!, conversationLog) }
        .build()
    private val service = service(ScriptedPrivacy(conversationLog, enabled = false))
    private val privacy = ScriptedPrivacy(conversationLog, enabled = true)
    private val checkedService = service(privacy)

    private val alice = ConversationId("alice", Assistant.ABU_HINT)
    private val usageContext = TokenUsageContext("alice", "chat", "ABU_HINT", "web")

    @Test
    fun `vanlig tur får minnesammendrag, logges uendret og blir søkbar i Pinecone`() {
        model.replies += AiMessage.from("Hei!")

        assertEquals("Hei!", service.chat(usageContext, "hei", null))

        assertTrue(model.requests.single().first().toString().contains("liker te"))
        assertEquals(listOf(UserMessage.from("hei"), AiMessage.from("Hei!")), conversationLog.recentMessages(alice))
        verify(pinecone).rememberTurn("ABU_HINT:alice", "hei", "Hei!")
    }

    @Test
    fun `strømmet tur blir søkbar i Pinecone`() {
        model.replies += AiMessage.from("Hei!")
        val listener = RecordingListener()

        service.chatStream(usageContext, "hei", null, listener)

        assertEquals(listOf("Hei!"), listener.replies)
        verify(pinecone).rememberTurn("ABU_HINT:alice", "hei", "Hei!")
    }

    @Test
    fun `svar på en oppgave logges, men går verken til minnesøk eller Pinecone`() {
        model.replies += AiMessage.from("Det blir sol.")
        val note = "[Oppgaveresultat]\nOppgave: Vær"

        assertEquals("Det blir sol.", service.answerTaskResult(usageContext, note))

        assertEquals(
            listOf(UserMessage.from(note), AiMessage.from("Det blir sol.")),
            conversationLog.recentMessages(alice),
        )
        verifyNoInteractions(memoryContext, pinecone)
    }

    @Test
    fun `turen stopper når loggen ikke kan lagres`() {
        conversationLog.failing = { true }

        assertThrows<IllegalStateException> { service.chat(usageContext, "hei", null) }

        assertTrue(model.requests.isEmpty())
        verifyNoInteractions(pinecone)
    }

    @Test
    fun `konteksten for tokenbruk er ryddet etter turen`() {
        model.replies += AiMessage.from("Hei!")

        service.chat(usageContext, "hei", null)

        assertNull(TokenUsageContextHolder.get())
    }

    @Test
    fun `for personlig melding får svar fra EU uten minnesøk, Pinecone eller vanlig modell`() {
        privacy.classifier.replies += AiMessage.from("PRIVAT")
        privacy.euModel.replies += AiMessage.from("Ta en rolig prat.")

        assertEquals("Ta en rolig prat.", checkedService.chat(usageContext, "Kari er sykmeldt", null))

        assertTrue(model.requests.isEmpty())
        verifyNoInteractions(memoryContext, pinecone)
    }

    @Test
    fun `samtalen fortsetter i EU uten ny sjekk etter en for personlig melding`() {
        privacy.classifier.replies += AiMessage.from("PRIVAT")
        privacy.euModel.replies += listOf(AiMessage.from("Ta en rolig prat."), AiMessage.from("Bare hyggelig."))
        val listener = RecordingListener()

        checkedService.chat(usageContext, "Kari er sykmeldt", null)
        checkedService.chatStream(usageContext, "Takk!", null, listener)

        assertEquals(listOf("Bare hyggelig."), listener.replies)
        assertEquals(1, privacy.classifier.requests.size)
        assertTrue(privacy.euModel.requests.last().toString().contains("Kari er sykmeldt"))
        assertTrue(model.requests.isEmpty())
        verifyNoInteractions(memoryContext, pinecone)
    }

    @Test
    fun `strømmen stopper uten tekst når sjekken feiler, og meldingen kan sendes på nytt`() {
        privacy.classifier.failure = RuntimeException("Nede")
        val listener = RecordingListener()

        checkedService.chatStream(usageContext, "Kari er sykmeldt", null, listener)

        assertTrue(listener.errors.single() is PrivacyCheckFailedException)
        assertTrue(listener.tokens.isEmpty())
        assertTrue(conversationLog.recentMessages(alice).isEmpty())
        assertTrue(model.requests.isEmpty() && privacy.euModel.requests.isEmpty())
        verifyNoInteractions(memoryContext, pinecone)
    }

    @Test
    fun `tur med kalendertilgang går til kalendermodellen uten sjekk, også når lista er tom`() {
        privacy.calendarModel.replies += AiMessage.from("Hei!")

        assertEquals("Hei!", checkedService.chat(usageContext, "hei", calendar("on")))

        val tools = privacy.calendarModel.offeredTools.single()
        assertEquals(setOf("readPhoneCalendar", "proposePhoneCalendarEvent"), tools)
        assertEquals(listOf(UserMessage.from("hei"), AiMessage.from("Hei!")), conversationLog.recentMessages(alice))
        assertTrue(privacy.classifier.requests.isEmpty() && model.requests.isEmpty())
        verifyNoInteractions(memoryContext, pinecone)
    }

    @Test
    fun `strømmet tur i låst samtale bruker kalendermodellen når kalenderen er med`() {
        conversationLog.lockToEu(alice)
        privacy.calendarModel.replies += AiMessage.from("Du har tannlege.")
        val listener = RecordingListener()

        checkedService.chatStream(usageContext, "Hva skjer?", calendar("on"), listener)

        assertEquals(listOf("Du har tannlege."), listener.replies)
        assertTrue(privacy.euModel.requests.isEmpty())
        verifyNoInteractions(memoryContext, pinecone)
    }

    @Test
    fun `tur uten tilgang til kalenderen går gjennom vanlig sjekk`() {
        for (access in listOf("off", "unavailable")) {
            privacy.classifier.replies += AiMessage.from("OK")
            model.replies += AiMessage.from("Hei!")

            checkedService.chat(usageContext, "hei, $access", calendar(access))
        }

        assertEquals(2, privacy.classifier.requests.size)
        assertEquals(2, model.requests.size)
        assertTrue(privacy.calendarModel.requests.isEmpty())
    }

    private fun calendar(access: String) = PhoneCalendarTurn.from(
        PhoneCalendarRequest(
            access = access,
            timezone = "Europe/Oslo",
            from = "2027-01-02T00:00:00+01:00",
            to = "2027-02-02T00:00:00+01:00",
            events = emptyList(),
        ),
    )

    private fun service(privacy: ScriptedPrivacy) =
        SecretaryChatService(
            assistant,
            memoryContext,
            SimpleTokenizer(),
            ConversationTurns(),
            pinecone,
            privacy.router,
            privacy.euAssistants,
        )
}
