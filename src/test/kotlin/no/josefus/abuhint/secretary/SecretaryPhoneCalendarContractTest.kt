package no.josefus.abuhint.secretary

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import dev.langchain4j.agent.tool.ToolExecutionRequest
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ToolExecutionResultMessage
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.memory.chat.ChatMemoryProvider
import dev.langchain4j.memory.chat.MessageWindowChatMemory
import dev.langchain4j.model.chat.ChatModel
import dev.langchain4j.model.chat.StreamingChatModel
import dev.langchain4j.model.chat.request.ChatRequest
import dev.langchain4j.model.chat.response.ChatResponse
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler
import no.josefus.abuhint.service.MemoryContextResult
import no.josefus.abuhint.service.MemoryContextService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.MediaType
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.json.JsonCompareMode
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import java.util.UUID

private const val REPLY = "Jeg foreslår tannlege tirsdag."
private const val TEXT_ONLY = """[{"type":"text","text":"$REPLY","image_url":null}]"""
private const val CALENDAR_OFF = """{"access":"off","timezone":"Europe/Oslo"}"""
private const val TANNLEGE =
    """{"title":"Tannlege","start":"2027-01-05T10:00:00+01:00","end":"2027-01-05T11:00:00+01:00","allDay":false,"location":"Storgata 1"}"""
private const val EVENT_PROPOSAL =
    """{"type":"event_proposal","title":"Tannlege","start":"2027-01-05T10:00:00+01:00","end":"2027-01-05T11:00:00+01:00","timezone":"Europe/Oslo","allDay":false,"location":"Storgata 1"}"""

/**
 * Kontrakten med appen, testet gjennom hele applikasjonen: ekte kontroller, JSON-oppsett, sikkerhet og verktøy.
 * Bare språkmodellen og minnet er byttet ut, så testen verken trenger nett eller nøkler.
 */
@SpringBootTest
@TestPropertySource(
    properties = [
        "spring.jwt.secret=YWh1aGludC1jb250ZXh0LWxvYWQtdGVzdC1qd3Qtc2VjcmV0LWF0LWxlYXN0LTMyLWJ5dGVzISE=",
        "github.repository-url=https://github.com/example/repo",
        "github.repo-token=test-github-token",
        "langchain4j.open-ai.chat-model.api-key=test-openai-key",
        "langchain4j.open-ai.streaming-chat-model.api-key=test-openai-key",
        "langchain4j.gemini.api-key=test-gemini-key",
        "langchain4j.gemini.project-id=test-gcp-project",
        "langchain4j.gemini.location=us-central1",
        "pinecone.api-key=test-pinecone-key",
        "resend.api-key=test-resend-key",
        "resend.from=test@example.com",
        "web-search.enabled=false",
    ],
)
class SecretaryPhoneCalendarContractTest(@Autowired context: WebApplicationContext) {

    @MockitoBean(name = "openAiChatModel")
    lateinit var chatModel: ChatModel

    @MockitoBean(name = "openAiStreamingChatModel")
    lateinit var streamingChatModel: StreamingChatModel

    @MockitoBean(name = "chatMemoryProvider")
    lateinit var chatMemoryProvider: ChatMemoryProvider

    @MockitoBean
    lateinit var memoryContextService: MemoryContextService

    private val mockMvc = MockMvcBuilders.webAppContextSetup(context)
        .apply<DefaultMockMvcBuilder>(springSecurity())
        .build()
    private val json = jacksonObjectMapper()

    /** Verktøykallene modellen ber om før den svarer med tekst. */
    private var toolCalls = emptyList<ToolExecutionRequest>()
    private val modelRequests = mutableListOf<ChatRequest>()

    private val readCalendar = toolCall("readPhoneCalendar", """{"from":"2027-01-01T00:00:00","to":"2027-01-10T00:00:00"}""")
    private val proposeEvent = toolCall(
        "proposePhoneCalendarEvent",
        """{"title":"Tannlege","start":"2027-01-05T10:00:00","end":"2027-01-05T11:00:00","allDay":false,"location":"Storgata 1"}""",
    )

    @BeforeEach
    fun setUp() {
        whenever(chatMemoryProvider.get(any())).doAnswer { MessageWindowChatMemory.withMaxMessages(20) }
        whenever(memoryContextService.buildFinalUserMessage(any(), any(), any(), any())).doAnswer {
            MemoryContextResult(effectiveChatId = it.getArgument(0), finalUserMessage = it.getArgument(1))
        }
        whenever(chatModel.chat(any<ChatRequest>())).doAnswer { response(nextMessage(it.getArgument(0))) }
        whenever(streamingChatModel.chat(any<ChatRequest>(), any<StreamingChatResponseHandler>())).doAnswer {
            val handler = it.getArgument<StreamingChatResponseHandler>(1)
            val message = nextMessage(it.getArgument(0))
            if (!message.hasToolExecutionRequests()) {
                handler.onPartialResponse("Jeg foreslår")
                handler.onPartialResponse(" tannlege tirsdag.")
            }
            handler.onCompleteResponse(response(message))
        }
    }

    @Test
    fun `uten feltet svarer sekretæren bare med tekst`() {
        chat(phoneCalendar = null).andExpect(content().json(TEXT_ONLY, JsonCompareMode.STRICT))
    }

    @Test
    fun `uten feltet sendes aldri vedlegg og kalenderen er ikke tilgjengelig`() {
        toolCalls = listOf(readCalendar, proposeEvent)

        chat(phoneCalendar = null).andExpect(content().json(TEXT_ONLY, JsonCompareMode.STRICT))

        assertThat(toolResult("readPhoneCalendar")["status"].asText()).isEqualTo("unavailable")
        assertThat(toolResult("proposePhoneCalendarEvent")["status"].asText()).isEqualTo("unavailable")
    }

    @Test
    fun `med tilgang på får modellen avtalene fra verktøyet og aldri i meldingen eller systemprompten`() {
        toolCalls = listOf(readCalendar)

        chat(calendarOn(TANNLEGE)).andExpect(content().json(TEXT_ONLY, JsonCompareMode.STRICT))

        val result = toolResult("readPhoneCalendar")
        assertThat(result["status"].asText()).isEqualTo("ok")
        assertThat(result["coverage"].asText()).isEqualTo("full")
        assertThat(result["truncated"].asBoolean()).isFalse()
        assertThat(result["events"]).containsExactly(json.readTree(TANNLEGE))
        val otherMessages = modelRequests.flatMap { it.messages() }.filterNot { it is ToolExecutionResultMessage }
        assertThat(otherMessages).noneMatch { it.toString().contains("Tannlege") }
    }

    @Test
    fun `med tilgang av gir kalenderspørsmål snarvei til innstillingene`() {
        toolCalls = listOf(readCalendar)

        chat(CALENDAR_OFF).andExpect(
            content().json(
                """[{"type":"text","text":"$REPLY","image_url":null},{"type":"calendar_settings"}]""",
                JsonCompareMode.STRICT,
            ),
        )

        assertThat(toolResult("readPhoneCalendar")["status"].asText()).isEqualTo("access_off")
    }

    @Test
    fun `med tilgang av gir andre spørsmål ingen snarvei`() {
        chat(CALENDAR_OFF).andExpect(content().json(TEXT_ONLY, JsonCompareMode.STRICT))
    }

    @ParameterizedTest
    @ValueSource(strings = ["unavailable", "en-verdi-fra-en-nyere-app"])
    fun `utilgjengelig eller ukjent tilgang gir verken avtaler eller snarvei`(access: String) {
        toolCalls = listOf(readCalendar)

        chat("""{"access":"$access","timezone":"Europe/Oslo"}""")
            .andExpect(content().json(TEXT_ONLY, JsonCompareMode.STRICT))

        assertThat(toolResult("readPhoneCalendar")["status"].asText()).isEqualTo("unavailable")
    }

    @Test
    fun `for lang liste og for lange tekster kortes ned og lista regnes som avkortet`() {
        toolCalls = listOf(readCalendar)
        val longTitle = "a".repeat(600)
        val events = (1..201).joinToString(",") {
            """{"title":"$longTitle","start":"2027-01-05T10:00:00+01:00","end":"2027-01-05T11:00:00+01:00","allDay":false}"""
        }

        chat(calendarOn(events)).andExpect(content().json(TEXT_ONLY, JsonCompareMode.STRICT))

        val result = toolResult("readPhoneCalendar")
        assertThat(result["events"]).hasSize(200)
        assertThat(result["events"]).allMatch { it["title"].asText().length == 500 }
        assertThat(result["truncated"].asBoolean()).isTrue()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{}""",
            """{"access":"on"}""",
            """{"access":null,"timezone":"Ingen/Sone","from":"i går","events":null,"truncated":null}""",
            """{"access":"on","timezone":"Europe/Oslo","from":"2026-12-24T00:00:00+01:00","to":"2027-01-30T00:00:00+01:00","events":[{"title":null},{}]}""",
        ],
    )
    fun `ufullstendig kalenderfelt stopper aldri meldingen`(phoneCalendar: String) {
        toolCalls = listOf(readCalendar)

        chat(phoneCalendar).andExpect(content().json(TEXT_ONLY, JsonCompareMode.STRICT))
    }

    @Test
    fun `tom plass i avtalelista hoppes over og stopper ikke meldingen`() {
        toolCalls = listOf(readCalendar)

        chat(calendarOn("null,$TANNLEGE")).andExpect(content().json(TEXT_ONLY, JsonCompareMode.STRICT))

        val result = toolResult("readPhoneCalendar")
        assertThat(result["events"]).hasSize(1)
        assertThat(result["truncated"].asBoolean()).isFalse()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """"bare tekst"""",
            """{"access":"on","events":"Tannlege","truncated":"kanskje"}""",
            """{"access":"on","timezone":"Europe/Oslo","from":"2026-12-24T00:00:00+01:00","to":"2027-01-30T00:00:00+01:00","events":[{"title":"Tannlege","allDay":"Storgata 1"}]}""",
            """{"access":["on"],"timezone":7}""",
        ],
    )
    fun `kalenderfelt med feil type stopper ikke meldingen og regnes som utilgjengelig`(phoneCalendar: String) {
        toolCalls = listOf(readCalendar)

        chat(phoneCalendar).andExpect(content().json(TEXT_ONLY, JsonCompareMode.STRICT))

        assertThat(toolResult("readPhoneCalendar")["status"].asText()).isEqualTo("unavailable")
    }

    @Test
    fun `avtaleforslag kommer som eget element etter teksten`() {
        toolCalls = listOf(proposeEvent)

        chat(calendarOn(TANNLEGE)).andExpect(
            content().json("""[{"type":"text","text":"$REPLY","image_url":null},$EVENT_PROPOSAL]""", JsonCompareMode.STRICT),
        )
    }

    @Test
    fun `klientens tidssone brukes for dagens dato`() {
        chat("""{"access":"off","timezone":"Pacific/Kiritimati"}""")

        assertThat(modelRequests.first().messages().first().toString()).contains("(Pacific/Kiritimati)")
    }

    @Test
    fun `sekretæren får de samme kalenderreglene i helt og strømmet svar`() {
        chat(phoneCalendar = null)
        stream(phoneCalendar = null)

        assertThat(modelRequests.map { it.messages().first().toString() }).hasSize(2).allSatisfy { systemPrompt ->
            assertThat(systemPrompt).contains("readPhoneCalendar", "«Legg til i kalender»", "Påstå aldri at en avtale er lagret")
            assertThat(systemPrompt).doesNotContain("Google", "PHONE_CALENDAR_RULES")
        }
    }

    @Test
    fun `strømmen sender tokens, så navngitte vedlegg, så DONE`() {
        toolCalls = listOf(proposeEvent, readCalendar)

        val events = sseEvents(stream(CALENDAR_OFF))

        assertThat(events.map { it.name }).containsExactly(null, null, "attachment", "attachment", null)
        assertThat(events[0].data).isEqualTo("Jeg foreslår")
        assertThat(events[1].data).isEqualTo(" tannlege tirsdag.")
        assertThat(json.readTree(events[2].data)).isEqualTo(json.readTree(EVENT_PROPOSAL))
        assertThat(json.readTree(events[3].data)).isEqualTo(json.readTree("""{"type":"calendar_settings"}"""))
        assertThat(events[4].data).isEqualTo("[DONE]")
    }

    @Test
    fun `strømmen uten feltet har bare tokens og DONE`() {
        toolCalls = listOf(proposeEvent, readCalendar)

        val events = sseEvents(stream(phoneCalendar = null))

        assertThat(events).containsExactly(
            SseEvent(null, "Jeg foreslår"),
            SseEvent(null, " tannlege tirsdag."),
            SseEvent(null, "[DONE]"),
        )
    }

    private data class SseEvent(val name: String?, val data: String)

    // En hendelse er linjene fram til en tom linje. Ett mellomrom etter kolon hører til formatet, ikke til verdien.
    private fun sseEvents(body: String): List<SseEvent> =
        body.split("\n\n").filter { it.isNotEmpty() }.map { block ->
            SseEvent(name = block.lines().fieldOrNull("event"), data = block.lines().fieldOrNull("data").orEmpty())
        }

    private fun List<String>.fieldOrNull(field: String): String? =
        firstOrNull { it.startsWith("$field:") }?.removePrefix("$field:")?.removePrefix(" ")

    private fun chat(phoneCalendar: String?) = mockMvc.perform(
        post("/api/secretary/chat?chatId=${UUID.randomUUID()}").with(user("bruker"))
            .contentType(MediaType.APPLICATION_JSON).content(body(phoneCalendar)),
    ).andExpect(status().isOk)

    private fun stream(phoneCalendar: String?): String = mockMvc.perform(
        post("/api/secretary/chat/stream?chatId=${UUID.randomUUID()}").with(user("bruker"))
            .accept(MediaType.TEXT_EVENT_STREAM).contentType(MediaType.APPLICATION_JSON).content(body(phoneCalendar)),
    ).andExpect(request().asyncStarted()).andReturn().response.getContentAsString(Charsets.UTF_8)

    private fun body(phoneCalendar: String?): String =
        if (phoneCalendar == null) {
            """{"message":"Hva skjer torsdag?"}"""
        } else {
            """{"message":"Hva skjer torsdag?","phoneCalendar":$phoneCalendar}"""
        }

    private fun calendarOn(events: String): String =
        """{"access":"on","timezone":"Europe/Oslo","from":"2026-12-24T00:00:00+01:00","to":"2027-01-30T00:00:00+01:00","events":[$events],"truncated":false}"""

    private fun toolCall(name: String, arguments: String): ToolExecutionRequest =
        ToolExecutionRequest.builder().id("call-$name").name(name).arguments(arguments).build()

    private fun nextMessage(request: ChatRequest): AiMessage {
        modelRequests += request
        val isFirstRound = request.messages().last() is UserMessage
        return if (isFirstRound && toolCalls.isNotEmpty()) AiMessage.from(toolCalls) else AiMessage.from(REPLY)
    }

    private fun response(message: AiMessage): ChatResponse = ChatResponse.builder().aiMessage(message).build()

    private fun toolResult(toolName: String): JsonNode =
        modelRequests.flatMap { it.messages() }
            .filterIsInstance<ToolExecutionResultMessage>()
            .first { it.toolName() == toolName }
            .let { json.readTree(it.text()) }
}
