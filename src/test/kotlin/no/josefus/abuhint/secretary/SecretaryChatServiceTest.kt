package no.josefus.abuhint.secretary

import no.josefus.abuhint.dto.PhoneCalendarRequest
import dev.langchain4j.agent.tool.ToolExecutionRequest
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
import org.mockito.kotlin.whenever
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecretaryChatServiceTest {

    private val model = ScriptedModel()
    private val conversationLog = InMemoryConversationLog()
    private val pinecone = mock<ConcretePineconeChatMemoryStore>()
    private val memoryContext = mock<MemoryContextService> {
        on { recap(any(), any(), any(), any()) } doReturn "Tidligere: liker te"
    }
    private val taskService = mock<SecretaryTaskService>()
    private val assistant = AiServices.builder(SecretaryAssistant::class.java)
        .chatModel(model)
        .streamingChatModel(model.streaming)
        .chatMemoryProvider { ConversationMemory(ConversationId.fromMemoryId(it as String)!!, conversationLog) }
        .tools(SecretaryTaskTool(taskService), PhoneCalendarTool())
        .toolExecutionErrorHandler(StopTurnOnPrivacyError)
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
    fun `oppgave som er slettet mens svaret ventet på tur, skriver ikke til samtalen`() {
        assertNull(service.answerTaskResult(usageContext) { null })

        assertTrue(model.requests.isEmpty())
        assertTrue(conversationLog.recentMessages(alice).isEmpty())
    }

    @Test
    fun `svar på en oppgave logges, men går verken til minnesøk eller Pinecone`() {
        model.replies += AiMessage.from("Det blir sol.")
        val note = "[Oppgaveresultat]\nOppgave: Vær"

        assertEquals("Det blir sol.", service.answerTaskResult(usageContext) { note })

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
    fun `tur med kalendertilgang går til kalendermodellen også når tidsrommet mangler`() {
        privacy.calendarModel.replies += AiMessage.from("Hei!")

        assertEquals("Hei!", checkedService.chat(usageContext, "hei", calendar("on", from = null)))

        assertTrue(privacy.classifier.requests.isEmpty() && model.requests.isEmpty())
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
    fun `samtalen blir i EU uten ny sjekk etter at kalenderen er lest`() {
        privacy.calendarModel.replies += callTool("readPhoneCalendar", READ_JANUARY)
        privacy.calendarModel.replies += AiMessage.from("Du har ingen avtaler.")
        privacy.euModel.replies += AiMessage.from("Nei, ingenting.")

        checkedService.chat(usageContext, "Hva skjer i januar?", calendar("on"))

        assertEquals("Nei, ingenting.", checkedService.chat(usageContext, "Helt sikkert?", null))
        assertTrue(privacy.classifier.requests.isEmpty() && model.requests.isEmpty())
    }

    @Test
    fun `strømmet tur låser samtalen til EU når en avtale er foreslått`() {
        privacy.calendarModel.replies += callTool("proposePhoneCalendarEvent", PROPOSE_DENTIST)
        privacy.calendarModel.replies += AiMessage.from("Her er et forslag.")
        val listener = RecordingListener()

        checkedService.chatStream(usageContext, "Foreslå tannlege", calendar("on"), listener)

        assertEquals(listOf("Her er et forslag."), listener.replies)
        assertTrue(conversationLog.isLockedToEu(alice))
    }

    @Test
    fun `kalendertilgang alene låser ikke samtalen`() {
        privacy.calendarModel.replies += AiMessage.from("Hei!")

        checkedService.chat(usageContext, "hei", calendar("on"))

        assertFalse(conversationLog.isLockedToEu(alice))
    }

    @Test
    fun `avtaleforslag låser samtalen også når kalenderen ikke er delt`() {
        privacy.classifier.replies += AiMessage.from("OK")
        model.replies += callTool("proposePhoneCalendarEvent", PROPOSE_DENTIST)
        model.replies += AiMessage.from("Her er et forslag.")

        checkedService.chat(usageContext, "Foreslå tannlege", calendar("off"))

        assertTrue(conversationLog.isLockedToEu(alice))
    }

    @Test
    fun `kalenderoppslag låser ikke samtalen når sjekken er av`() {
        model.replies += callTool("readPhoneCalendar", READ_JANUARY)
        model.replies += AiMessage.from("Du har ingen avtaler.")

        assertEquals("Du har ingen avtaler.", service.chat(usageContext, "Hva skjer?", calendar("on")))

        assertFalse(conversationLog.isLockedToEu(alice))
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

    private fun calendar(access: String, from: String? = "2027-01-02T00:00:00+01:00") = PhoneCalendarTurn.from(
        PhoneCalendarRequest(
            access = access,
            timezone = "Europe/Oslo",
            from = from,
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

    @Test
    fun `godkjent oppgavesvar gir vanlig svar som ikke blir søkbart i Pinecone`() {
        finishedTask("Sol i Oslo")
        privacy.classifier.replies += listOf(AiMessage.from("OK"), AiMessage.from("OK"))
        model.replies += listOf(callGetTask(), AiMessage.from("Det blir sol."))

        assertEquals("Det blir sol.", checkedService.chat(usageContext, "hent svaret", null))

        assertTrue(privacy.classifier.requests.last().toString().contains("Sol i Oslo"))
        assertTrue(privacy.euModel.requests.isEmpty())
        verifyNoInteractions(pinecone)
    }

    @Test
    fun `for personlig oppgavesvar skrives av EU-modellen og låser samtalen`() {
        finishedTask("Kari har diabetes")
        privacy.classifier.replies += listOf(AiMessage.from("OK"), AiMessage.from("PRIVAT"))
        model.replies += callGetTask()
        privacy.euModel.replies += AiMessage.from("Her er svaret.")

        assertEquals("Her er svaret.", checkedService.chat(usageContext, "hent svaret", null))

        assertTrue(privacy.euModel.requests.single().toString().contains("Kari har diabetes"))
        assertFalse(model.requests.toString().contains("Kari har diabetes"))
        assertTrue(conversationLog.isLockedToEu(alice))
        verifyNoInteractions(pinecone)
    }

    @Test
    fun `strømmen fortsetter fra EU-modellen når oppgavesvaret er for personlig`() {
        finishedTask("Kari har diabetes")
        privacy.classifier.replies += listOf(AiMessage.from("OK"), AiMessage.from("PRIVAT"))
        model.replies += callGetTask(text = "Et øyeblikk. ")
        privacy.euModel.replies += AiMessage.from("Her er svaret.")
        val listener = RecordingListener()

        checkedService.chatStream(usageContext, "hent svaret", null, listener)

        assertEquals(listOf("Et øyeblikk. ", "Her er svaret."), listener.tokens)
        assertEquals(listOf("Her er svaret."), listener.replies)
        assertTrue(listener.errors.isEmpty())
        assertFalse(model.requests.toString().contains("Kari har diabetes"))
    }

    @Test
    fun `turen stopper når oppgavesvaret ikke kan sjekkes`() {
        finishedTask("Kari har diabetes")
        privacy.classifier.replies += listOf(AiMessage.from("OK"), AiMessage.from("vet ikke"))
        model.replies += callGetTask()

        assertThrows<PrivacyCheckFailedException> { checkedService.chat(usageContext, "hent svaret", null) }

        assertFalse(model.requests.toString().contains("Kari har diabetes"))
        assertTrue(privacy.euModel.requests.isEmpty())
    }

    @Test
    fun `strømmen får sendefeil og neste tur slipper til når EU-modellen feiler etter oppgavesvaret`() {
        finishedTask("Kari har diabetes")
        privacy.classifier.replies += listOf(AiMessage.from("OK"), AiMessage.from("PRIVAT"))
        model.replies += callGetTask()
        privacy.euModel.failure = IllegalStateException("nede")
        val listener = RecordingListener()

        checkedService.chatStream(usageContext, "hent svaret", null, listener)
        assertEquals(1, listener.errors.size)

        privacy.euModel.failure = null
        privacy.euModel.replies += AiMessage.from("Hei igjen!")
        assertEquals("Hei igjen!", checkedService.chat(usageContext, "hei", null))
    }

    @Test
    fun `med sjekken av når oppgavesvaret den vanlige modellen, men ikke Pinecone`() {
        finishedTask("Kari har diabetes")
        model.replies += listOf(callGetTask(), AiMessage.from("Her er svaret."))

        assertEquals("Her er svaret.", service.chat(usageContext, "hent svaret", null))

        assertTrue(model.requests.last().toString().contains("Kari har diabetes"))
        verifyNoInteractions(pinecone)
    }

    @Test
    fun `for personlig oppfølgingssvar skrives av EU-modellen og låser samtalen`() {
        privacy.classifier.replies += AiMessage.from("PRIVAT")
        privacy.euModel.replies += AiMessage.from("Her er svaret.")

        assertEquals("Her er svaret.", checkedService.answerTaskResult(usageContext) { "[Oppgaveresultat]\nKari har diabetes" })

        assertTrue(model.requests.isEmpty())
        assertTrue(conversationLog.isLockedToEu(alice))
    }

    @Test
    fun `godkjent oppfølgingssvar skrives av den vanlige modellen`() {
        privacy.classifier.replies += AiMessage.from("OK")
        model.replies += AiMessage.from("Det blir sol.")

        assertEquals("Det blir sol.", checkedService.answerTaskResult(usageContext) { "[Oppgaveresultat]\nSol" })

        assertTrue(privacy.euModel.requests.isEmpty())
        verifyNoInteractions(memoryContext, pinecone)
    }

    @Test
    fun `oppfølgingssvar i en låst samtale blir i EU`() {
        conversationLog.lockToEu(alice)
        privacy.euModel.replies += AiMessage.from("Det blir sol.")

        assertEquals("Det blir sol.", checkedService.answerTaskResult(usageContext) { "[Oppgaveresultat]\nSol" })

        assertTrue(model.requests.isEmpty())
    }

    private val taskId = UUID.randomUUID()

    private fun finishedTask(result: String) {
        whenever(taskService.getTask(taskId, "alice")) doReturn SecretaryTaskEntity(
            id = taskId,
            userId = "alice",
            chatId = "chat",
            title = "Oppslag",
            description = null,
            status = SecretaryTaskStatus.done,
            assignedAgentId = "research",
            delegatedBrief = null,
            resultSummary = result,
            errorMessage = null,
            acceptanceCriteria = null,
        )
    }

    private fun callGetTask(text: String? = null): AiMessage =
        callTool("getSecretaryTask", """{"taskId":"$taskId"}""", text)

    private fun callTool(name: String, arguments: String, text: String? = null): AiMessage {
        val call = ToolExecutionRequest.builder().id("1").name(name).arguments(arguments).build()
        return AiMessage.builder().text(text).toolExecutionRequests(listOf(call)).build()
    }

    private companion object {
        const val READ_JANUARY = """{"from":"2027-01-05T00:00:00","to":"2027-01-06T00:00:00"}"""
        const val PROPOSE_DENTIST =
            """{"title":"Tannlege","start":"2027-01-05T10:00:00","end":"2027-01-05T11:00:00","allDay":false}"""
    }
}
