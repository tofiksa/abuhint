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
import no.josefus.abuhint.secretary.SecretaryInvocationContext
import no.josefus.abuhint.service.ChatIdContextHolder
import no.josefus.abuhint.service.TokenUsageContextHolder
import no.josefus.abuhint.service.chatMemoryKey
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.time.LocalDateTime
import java.util.UUID

@Tag(name = "Secretary")
@RestController
@RequestMapping("/api/secretary")
class SecretaryController(
    private val secretaryChatService: SecretaryChatService,
) {

    private val log = org.slf4j.LoggerFactory.getLogger(SecretaryController::class.java)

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
        val uuid = UUID.randomUUID().toString()
        val phoneCalendar = message.phoneCalendar?.let(PhoneCalendarTurn::from)
        val ctx = usageContext(chatId, "SECRETARY", clientPlatform)

        ChatIdContextHolder.set(chatId)
        TokenUsageContextHolder.set(ctx)
        val reply = try {
            secretaryChatService.chat(
                chatMemoryKey(ctx.userId, chatId),
                message.message,
                uuid,
                dateTime(phoneCalendar),
                SecretaryInvocationContext.from(ctx, phoneCalendar),
            )
        } finally {
            ChatIdContextHolder.clear()
            TokenUsageContextHolder.clear()
        }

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
        val uuid = UUID.randomUUID().toString()
        val phoneCalendar = message.phoneCalendar?.let(PhoneCalendarTurn::from)
        val ctx = usageContext(chatId, "SECRETARY", clientPlatform)

        val emitter = SseEmitter(120_000L)
        val tokenStream = secretaryChatService.chatStream(
            chatMemoryKey(ctx.userId, chatId),
            message.message,
            uuid,
            dateTime(phoneCalendar),
            SecretaryInvocationContext.from(ctx, phoneCalendar),
        )

        tokenStream
            .onPartialResponse { token ->
                try {
                    emitter.send(SseEmitter.event().data(token))
                } catch (e: Exception) {
                    log.debug("Client disconnected during streaming: ${e.message}")
                }
            }
            .onCompleteResponse { _ ->
                try {
                    // Vedleggene sendes først når hele teksten er ute, så de aldri bryter inn mellom tokens.
                    phoneCalendar?.attachments?.forEach { attachment ->
                        emitter.send(SseEmitter.event().name("attachment").data(attachment, MediaType.APPLICATION_JSON))
                    }
                    emitter.send(SseEmitter.event().data("[DONE]"))
                    emitter.complete()
                } catch (e: Exception) {
                    log.debug("Error completing SSE stream: ${e.message}")
                }
            }
            .onError { error ->
                log.error("Secretary streaming error: ${error.message}", error)
                try {
                    emitter.send(SseEmitter.event().data("{\"error\": \"${error.message}\"}"))
                    emitter.completeWithError(error)
                } catch (e: Exception) {
                    log.debug("Error sending error event: ${e.message}")
                }
            }

        ChatIdContextHolder.set(chatId)
        TokenUsageContextHolder.set(ctx)
        try {
            tokenStream.start()
        } finally {
            // Clear on the request thread, not on a later streaming callback thread.
            ChatIdContextHolder.clear()
            TokenUsageContextHolder.clear()
        }

        emitter.onTimeout {
            log.warn("Secretary SSE stream timed out for chatId=$chatId")
        }
        emitter.onError {
            log.debug("Secretary SSE emitter error for chatId=$chatId: ${it.message}")
        }

        return emitter
    }

    // Klientens klokke når den er kjent, slik at «i morgen» blir riktig dag for brukeren.
    private fun dateTime(phoneCalendar: PhoneCalendarTurn?): String =
        if (phoneCalendar == null) {
            LocalDateTime.now().toString()
        } else {
            "${LocalDateTime.now(phoneCalendar.zone)} (${phoneCalendar.zone.id})"
        }
}
