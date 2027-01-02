package no.josefus.abuhint.controller

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.ExampleObject
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import no.josefus.abuhint.conversation.Assistant
import no.josefus.abuhint.conversation.ConversationLog
import no.josefus.abuhint.dto.ChatHistoryResponse
import no.josefus.abuhint.dto.TokenUsageBreakdownResponse
import no.josefus.abuhint.dto.TokenUsageSummaryResponse
import no.josefus.abuhint.service.TokenUsageBreakdown
import no.josefus.abuhint.service.TokenUsageSummary
import no.josefus.abuhint.service.TokenUsageStore
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*

@Tag(name = "Chat")
@RestController
@RequestMapping("/api/chat")
class ChatController(
    private val conversationLog: ConversationLog,
    private val tokenUsageStore: TokenUsageStore,
) {
    companion object {
        const val CLIENT_PLATFORM_HEADER = "X-Client-Platform"
    }

    @Operation(
        summary = "Hent samtalehistorikk",
        description = "Henter meldingshistorikk for en gitt samtale-ID med paginering.",
    )
    @GetMapping("/{chatId}/history", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getChatHistory(
        @PathVariable chatId: String,
        @RequestParam(defaultValue = "50") limit: Int,
        @RequestParam(defaultValue = "0") offset: Int,
    ): ResponseEntity<ChatHistoryResponse> {
        // Abu-Hint og Abdikverrulant delte historikk før, og eldre klienter venter begge her.
        val messages = conversationLog.history(authenticatedUserId(), Assistant.ABU_HINT, Assistant.ABDIKVERRULANT)
        return chatHistoryResponse(chatId, messages, limit, offset)
    }

    @Operation(
        summary = "Hent tokenforbruk for en samtale",
        description = "Returnerer akkumulert tokenforbruk (input, cached, output) for en gitt samtale-ID.",
        parameters = [
            Parameter(
                name = "chatId",
                description = "Samtale-ID (UUID) å hente tokenforbruk for",
                example = "3fa85f64-5717-4562-b3fc-2c963f66afa6",
                required = true,
            ),
        ],
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "Tokenforbruk for samtalen",
                content = [Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = Schema(implementation = TokenUsageSummaryResponse::class),
                    examples = [ExampleObject(
                        name = "Eksempel",
                        value = """{"chatId":"3fa85f64-5717-4562-b3fc-2c963f66afa6","inputTokens":2048,"cachedInputTokens":1024,"outputTokens":512,"totalTokens":2560,"requestCount":3,"modelName":"configured-in-application-yml"}""",
                    )],
                )],
            ),
            ApiResponse(responseCode = "404", description = "Ingen tokenforbruk funnet for denne samtale-IDen"),
        ],
    )
    @GetMapping("/usage/{chatId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getTokenUsage(@PathVariable chatId: String): ResponseEntity<TokenUsageSummaryResponse> {
        val usage = tokenUsageStore.getUsageForUserChat(authenticatedUserId(), chatId)
        if (usage.breakdown.isEmpty()) {
            return ResponseEntity.notFound().build()
        }
        return ResponseEntity.ok(usage.toResponse())
    }

    @Operation(
        summary = "Hent tokenforbruk for alle samtaler",
        description = "Returnerer akkumulert tokenforbruk for alle aktive samtale-IDer i minnet.",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "Liste over tokenforbruk for alle samtaler",
                content = [Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = Schema(implementation = TokenUsageSummaryResponse::class),
                )],
            ),
        ],
    )
    @GetMapping("/usage", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getAllTokenUsage(): ResponseEntity<TokenUsageSummaryResponse> {
        val usage = tokenUsageStore.getUsageForUser(authenticatedUserId())
        return ResponseEntity.ok(usage.toResponse())
    }

    private fun TokenUsageSummary.toResponse() = TokenUsageSummaryResponse(
        userId = userId,
        inputTokens = inputTokens,
        cachedInputTokens = cachedInputTokens,
        outputTokens = outputTokens,
        totalTokens = totalTokens,
        requestCount = requestCount,
        breakdown = breakdown.map { it.toResponse() },
    )

    private fun TokenUsageBreakdown.toResponse() = TokenUsageBreakdownResponse(
        chatId = chatId,
        assistant = assistant,
        clientPlatform = clientPlatform,
        modelName = modelName,
        inputTokens = inputTokens,
        cachedInputTokens = cachedInputTokens,
        outputTokens = outputTokens,
        totalTokens = totalTokens,
        requestCount = requestCount,
        updatedAt = updatedAt.toString(),
    )
}
