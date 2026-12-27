package no.josefus.abuhint.controller

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.UserMessage
import no.josefus.abuhint.dto.ChatHistoryMessage
import no.josefus.abuhint.dto.ChatHistoryResponse
import no.josefus.abuhint.dto.OpenAiCompatibleContentItem
import no.josefus.abuhint.service.ChatMessageUtils
import no.josefus.abuhint.service.TokenUsageContext
import org.springframework.http.ResponseEntity
import org.springframework.security.core.context.SecurityContextHolder

fun authenticatedUserId(): String =
    SecurityContextHolder.getContext().authentication?.name
        ?: throw IllegalStateException("No authenticated user in SecurityContext")

fun usageContext(chatId: String, assistant: String, clientPlatform: String?): TokenUsageContext {
    // Uten chatId kan ikke klienten finne igjen samtalen, så feilen meldes før modellen kalles.
    require(chatId.isNotBlank()) { "chatId kan ikke være tom." }
    return TokenUsageContext(
        userId = authenticatedUserId(),
        chatId = chatId,
        assistant = assistant,
        clientPlatform = clientPlatformOrDefault(clientPlatform, default = "unknown"),
    )
}

fun clientPlatformOrDefault(clientPlatform: String?, default: String): String =
    clientPlatform?.trim()?.takeIf { it.isNotBlank() } ?: default

fun chatReply(text: String): ResponseEntity<List<OpenAiCompatibleContentItem>> =
    ResponseEntity.ok(listOf(OpenAiCompatibleContentItem(type = "text", text = text)))

fun chatHistoryResponse(
    chatId: String,
    messages: List<ChatMessage>,
    limit: Int,
    offset: Int,
): ResponseEntity<ChatHistoryResponse> = ResponseEntity.ok(
    ChatHistoryResponse(
        chatId = chatId,
        messages = messages.drop(offset).take(limit).map {
            ChatHistoryMessage(role = it.role(), content = ChatMessageUtils.getMessageText(it))
        },
        total = messages.size,
        offset = offset,
        limit = limit,
    ),
)

private fun ChatMessage.role(): String = when (this) {
    is UserMessage -> "USER"
    is AiMessage -> "AI"
    is SystemMessage -> "SYSTEM"
    else -> "UNKNOWN"
}
