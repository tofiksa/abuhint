package no.josefus.abuhint.controller

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.ExampleObject
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.UserMessage
import no.josefus.abuhint.dto.ChatHistoryMessage
import no.josefus.abuhint.dto.ChatHistoryResponse
import no.josefus.abuhint.dto.TokenUsageBreakdownResponse
import no.josefus.abuhint.dto.TokenUsageSummaryResponse
import no.josefus.abuhint.service.ChatService
import no.josefus.abuhint.service.TokenUsageBreakdown
import no.josefus.abuhint.service.TokenUsageSummary
import no.josefus.abuhint.service.TokenUsageStore
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.*

@Tag(name = "Chat")
@RestController
@RequestMapping("/api/chat")
class ChatController(
    private val chatService: ChatService,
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
        val allMessages = chatService.getChatHistory(currentUserId(), chatId)
        val paged = allMessages.drop(offset).take(limit)
        val historyMessages = paged.map { message ->
            val role = when (message) {
                is UserMessage -> "USER"
                is AiMessage -> "AI"
                is SystemMessage -> "SYSTEM"
                else -> "UNKNOWN"
            }
            ChatHistoryMessage(role = role, content = no.josefus.abuhint.service.ChatMessageUtils.getMessageText(message))
        }
        return ResponseEntity.ok(ChatHistoryResponse(
            chatId = chatId,
            messages = historyMessages,
            total = allMessages.size,
            offset = offset,
            limit = limit,
        ))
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
        val usage = tokenUsageStore.getUsageForUserChat(currentUserId(), chatId)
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
        val usage = tokenUsageStore.getUsageForUser(currentUserId())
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

    private fun currentUserId(): String =
        SecurityContextHolder.getContext().authentication?.name
            ?: throw IllegalStateException("No authenticated user in SecurityContext")
}
