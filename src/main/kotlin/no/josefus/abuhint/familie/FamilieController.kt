package no.josefus.abuhint.familie

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.ExampleObject
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import no.josefus.abuhint.controller.ChatController
import no.josefus.abuhint.controller.SseReply
import no.josefus.abuhint.controller.authenticatedUserId
import no.josefus.abuhint.controller.chatHistoryResponse
import no.josefus.abuhint.controller.chatReply
import no.josefus.abuhint.controller.usageContext
import no.josefus.abuhint.conversation.Assistant
import no.josefus.abuhint.conversation.ConversationLog
import no.josefus.abuhint.dto.ChatHistoryResponse
import no.josefus.abuhint.dto.OpenAiCompatibleContentItem
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.util.UUID

@Tag(
    name = "Familieplanleggern",
    description = "Chat-endepunkter for Familieplanleggern-agenten. Krever gyldig JWT og at brukeren har koblet til Google via /api/google/oauth.",
)
@RestController
@RequestMapping("/api/familie")
class FamilieController(
    private val chatService: FamilieChatService,
    private val conversationLog: ConversationLog,
    private val credentialStore: UserGoogleCredentialStore,
) {

    @Operation(
        summary = "Send melding til Familieplanleggern",
        description = """
            Sender en melding til Familieplanleggern-agenten og returnerer svaret. Agenten har tilgang til brukerens Google Calendar
            via propose → confirm-verktøy (listCalendars, listUpcomingEvents, proposeCreateEvent/confirmCreateEvent,
            proposeCreateCalendar/confirmCreateCalendar, proposeDeleteEvent/confirmDeleteEvent).

            Kall `GET /api/google/oauth/status` først for å sjekke at brukeren er tilkoblet Google.
        """,
        requestBody = io.swagger.v3.oas.annotations.parameters.RequestBody(
            required = true,
            content = [Content(
                mediaType = MediaType.APPLICATION_JSON_VALUE,
                schema = Schema(implementation = FamilieMessageRequest::class),
                examples = [ExampleObject(
                    name = "Enkel melding",
                    value = """{"message": "Legg til tannlege for Mia på fredag 09:00"}""",
                )],
            )],
        ),
    )
    @PostMapping(value = ["/send"], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun sendMessage(
        @RequestParam(required = false) chatId: String?,
        @RequestHeader(value = ChatController.CLIENT_PLATFORM_HEADER, required = false) clientPlatform: String? = null,
        @RequestBody request: FamilieMessageRequest,
    ): ResponseEntity<List<OpenAiCompatibleContentItem>> {
        val preconditionError = requireGoogleConnected()
        if (preconditionError != null) return preconditionError
        val sessionId = chatId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val context = usageContext(sessionId, "FAMILIE", clientPlatform)
        val reply = chatService.processChat(context, request.message, request.metadata)
        return chatReply(reply)
    }

    @Operation(
        summary = "Stream melding til Familieplanleggern (SSE)",
        description = "Streamer agentens svar token for token via Server-Sent Events.",
    )
    @PostMapping(value = ["/stream"], produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun streamMessage(
        @RequestParam(required = false) chatId: String?,
        @RequestHeader(value = ChatController.CLIENT_PLATFORM_HEADER, required = false) clientPlatform: String? = null,
        @RequestBody request: FamilieMessageRequest,
    ): Any {
        val preconditionError = requireGoogleConnected()
        if (preconditionError != null) return preconditionError
        val sessionId = chatId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val context = usageContext(sessionId, "FAMILIE", clientPlatform)
        val reply = SseReply()
        chatService.processChatStream(context, request.message, request.metadata, reply)
        return reply.emitter
    }

    @Operation(summary = "Hent samtalehistorikk for Familieplanleggern")
    @GetMapping("/{chatId}/history", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getHistory(
        @PathVariable chatId: String,
        @RequestParam(defaultValue = "50") limit: Int,
        @RequestParam(defaultValue = "0") offset: Int,
    ): ResponseEntity<ChatHistoryResponse> {
        val history = conversationLog.history(authenticatedUserId(), Assistant.FAMILIEPLANLEGGERN)
        return chatHistoryResponse(chatId, history, limit, offset)
    }

    /**
     * Guard: the Familieplanleggern chat endpoints are useless without a Google connection,
     * so we return HTTP 412 Precondition Failed up front instead of letting the LLM flounder.
     */
    private fun requireGoogleConnected(): ResponseEntity<List<OpenAiCompatibleContentItem>>? {
        val credentials = credentialStore.load(authenticatedUserId())
        if (credentials != null) return null
        val body = listOf(
            OpenAiCompatibleContentItem(
                type = "text",
                text = "Du må koble til Google-kontoen din før Familieplanleggern kan hjelpe med kalender. Gå til Familieplanleggern → Koble til Google i appen.",
            )
        )
        return ResponseEntity.status(HttpStatus.PRECONDITION_FAILED).body(body)
    }
}
