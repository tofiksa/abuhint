package no.josefus.abuhint.controller

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.ExampleObject
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import no.josefus.abuhint.dto.ChatRequest
import no.josefus.abuhint.dto.OpenAiCompatibleContentItem
import no.josefus.abuhint.secretary.PhoneCalendarTurn
import no.josefus.abuhint.secretary.SecretaryChatService
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter

@Tag(name = "Secretary")
@RestController
@RequestMapping("/api/secretary")
class SecretaryController(
    private val secretaryChatService: SecretaryChatService,
) {

    @Operation(
        summary = "Send melding til sekretær-assistenten",
        description = """
            Sender en melding til sekretæren, som planlegger oppgaver og delegerer dem til agenter.
            Bruk samme chatId for å fortsette en eksisterende samtale.
            Sender klienten `phoneCalendar`, kan svaret ha vedlegg etter tekstelementet:
            `event_proposal` (forslag til avtale) og `calendar_settings` (snarvei til kalenderinnstillingene).
        """,
        parameters = [
            Parameter(
                name = "chatId",
                description = "Samtale-ID (UUID) som klienten lager og gjenbruker i samtalen.",
                example = "3fa85f64-5717-4562-b3fc-2c963f66afa6",
                required = true,
            ),
        ],
        responses = [
            ApiResponse(
                responseCode = "200",
                content = [Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    array = ArraySchema(schema = Schema(implementation = OpenAiCompatibleContentItem::class)),
                )],
            ),
        ],
    )
    @PostMapping("/chat", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun chat(
        @RequestParam chatId: String,
        @RequestHeader(value = ChatController.CLIENT_PLATFORM_HEADER, required = false) clientPlatform: String? = null,
        @RequestBody message: ChatRequest,
    ): ResponseEntity<List<Any>> {
        val phoneCalendar = message.phoneCalendar?.let(PhoneCalendarTurn::from)
        val reply = secretaryChatService.chat(
            usageContext(chatId, "SECRETARY", clientPlatform),
            message.message,
            phoneCalendar,
        )
        val text = OpenAiCompatibleContentItem(type = "text", text = reply)
        return ResponseEntity.ok(listOf(text) + phoneCalendar?.attachments.orEmpty())
    }

    @Operation(
        summary = "Stream melding til sekretær-assistenten (SSE)",
        description = """
            Streamer svaret fra sekretær-agenten token for token via Server-Sent Events.
            Sender klienten `phoneCalendar`, kommer vedlegg som navngitte hendelser (`event: attachment`)
            med JSON på én datalinje, etter siste token og rett før `[DONE]`.
        """,
    )
    @PostMapping("/chat/stream", produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun chatStream(
        @RequestParam chatId: String,
        @RequestHeader(value = ChatController.CLIENT_PLATFORM_HEADER, required = false) clientPlatform: String? = null,
        @RequestBody message: ChatRequest,
    ): SseEmitter {
        val phoneCalendar = message.phoneCalendar?.let(PhoneCalendarTurn::from)
        val reply = SseReply { phoneCalendar?.attachments.orEmpty() }
        secretaryChatService.chatStream(
            usageContext(chatId, "SECRETARY", clientPlatform),
            message.message,
            phoneCalendar,
            reply,
        )
        return reply.emitter
    }
}
