package no.josefus.abuhint.repository

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.UserMessage
import no.josefus.abuhint.service.ChatMessageUtils
import dev.langchain4j.data.document.Metadata
import dev.langchain4j.store.embedding.EmbeddingMatch
import dev.langchain4j.data.segment.TextSegment
import org.slf4j.Logger

/**
 * Serialization format for chat rows stored in Pinecone (`TYPE: content`).
 */
object PineconeStoredMessage {

    fun normalizeForDedupe(text: String): String =
        text.lowercase().replace(Regex("\\s+"), " ").trim()

    fun recencyKey(metadata: Metadata): Pair<Long, Long> {
        val ts = metadata.getLong("ts") ?: Long.MIN_VALUE
        val order = metadata.getLong("order") ?: Long.MIN_VALUE
        return ts to order
    }

    fun compareByRecency(
        a: EmbeddingMatch<TextSegment>,
        b: EmbeddingMatch<TextSegment>,
    ): Int {
        val (ats, aorder) = recencyKey(a.embedded().metadata())
        val (bts, border) = recencyKey(b.embedded().metadata())
        return compareValues(ats, bts).let { if (it != 0) it else compareValues(aorder, border) }
    }

    fun shouldLoadFormattedText(formatted: String): Boolean {
        if (!formatted.startsWith("SYSTEM: ")) return true
        return formatted.startsWith("SYSTEM: Summary")
    }

    /**
     * @param summaryAsUserMessage Summaries are mapped to [UserMessage] so they are not dropped
     *   when LangChain4j replaces the single [SystemMessage] slot in chat memory.
     */
    fun parseFormattedText(
        formatted: String,
        logger: Logger? = null,
        summaryAsUserMessage: Boolean = false,
    ): ChatMessage? {
        val text = formatted.trim()
        if (text.isBlank()) return null
        if (!shouldLoadFormattedText(text)) return null

        val colonIndex = text.indexOf(": ")
        if (colonIndex == -1) {
            logger?.warn("Invalid message format (missing ': '): ${text.take(50)}")
            return null
        }

        val messageType = text.substring(0, colonIndex).trim()
        val messageContent = text.substring(colonIndex + 2).trim()
        if (messageContent.isBlank()) {
            logger?.warn("Empty message content for type: $messageType")
            return null
        }
        // Rows corrupted by legacy toString()-based persistence.
        if (messageContent.startsWith("AiMessage {")) return null

        return when {
            messageType.uppercase().contains("USER") -> UserMessage(messageContent)
            messageType.uppercase().contains("AI") || messageType.uppercase().contains("ASSISTANT") ->
                AiMessage(messageContent)
            messageType.uppercase().contains("SYSTEM") -> {
                if (summaryAsUserMessage && text.startsWith("SYSTEM: Summary")) {
                    UserMessage("Summary of earlier conversation: $messageContent")
                } else {
                    SystemMessage(messageContent)
                }
            }
            else -> {
                logger?.warn("Unknown message type: $messageType (content preview: ${messageContent.take(50)}...)")
                null
            }
        }
    }

    /** New rows after a sliding MessageWindowChatMemory trim (count stays at max). */
    fun tailNewMessages(previous: List<ChatMessage>, current: List<ChatMessage>): List<ChatMessage> {
        if (current.isEmpty()) return emptyList()
        if (previous.isEmpty()) return current
        if (current.size > previous.size) {
            return current.subList(previous.size, current.size)
        }
        if (current.size == previous.size) {
            val prevShifted = previous.drop(1)
            val curWithoutNewest = current.dropLast(1)
            if (prevShifted.size == curWithoutNewest.size &&
                prevShifted.indices.all { i ->
                    fingerprint(prevShifted[i]) == fingerprint(curWithoutNewest[i])
                }
            ) {
                return current.takeLast(1)
            }
        }
        var prefix = 0
        val limit = minOf(previous.size, current.size)
        while (prefix < limit && fingerprint(previous[prefix]) == fingerprint(current[prefix])) {
            prefix++
        }
        return current.subList(prefix, current.size)
    }

    private fun fingerprint(message: ChatMessage): String =
        "${message.type()}:${normalizeForDedupe(ChatMessageUtils.getMessageText(message))}"
}