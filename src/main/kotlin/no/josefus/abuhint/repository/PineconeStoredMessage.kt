package no.josefus.abuhint.repository

import dev.langchain4j.data.document.Metadata
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.store.embedding.EmbeddingMatch
import no.josefus.abuhint.service.ChatMessageUtils
import org.slf4j.Logger

/**
 * Serialization format for chat rows stored in Pinecone (`TYPE: content`).
 */
object PineconeStoredMessage {

    const val SUMMARY_PREFIX: String = "SYSTEM: Summary"

    fun normalizeForDedupe(text: String): String =
        text.lowercase().replace(Regex("\\s+"), " ").trim()

    fun recencyKey(metadata: Metadata): Pair<Long, Long> {
        val ts = metadata.getLong("ts") ?: Long.MIN_VALUE
        val order = metadata.getLong("order") ?: Long.MIN_VALUE
        return ts to order
    }

    fun compareByRecency(a: EmbeddingMatch<TextSegment>, b: EmbeddingMatch<TextSegment>): Int {
        val (ats, aorder) = recencyKey(a.embedded().metadata())
        val (bts, border) = recencyKey(b.embedded().metadata())
        return compareValues(ats, bts).let { if (it != 0) it else compareValues(aorder, border) }
    }

    fun compareByScoreThenRecency(a: EmbeddingMatch<TextSegment>, b: EmbeddingMatch<TextSegment>): Int {
        val byScore = b.score().compareTo(a.score())
        if (byScore != 0) return byScore
        return -compareByRecency(a, b)
    }

    fun shouldLoadFormattedText(formatted: String): Boolean {
        if (!formatted.startsWith("SYSTEM: ")) return true
        return formatted.startsWith(SUMMARY_PREFIX)
    }

    fun parseFormattedText(formatted: String, logger: Logger? = null): ChatMessage? =
        parseInternal(formatted, logger, mapSummaryToUser = false)

    /** Warm-load maps summaries to user rows so they survive LangChain4j's single system slot. */
    fun parseFormattedTextForWarmLoad(formatted: String, logger: Logger? = null): ChatMessage? =
        parseInternal(formatted, logger, mapSummaryToUser = true)

    private fun parseInternal(
        formatted: String,
        logger: Logger?,
        mapSummaryToUser: Boolean,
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
                if (mapSummaryToUser && text.startsWith(SUMMARY_PREFIX)) {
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

    /**
     * New chat rows to persist after [MessageWindowChatMemory] updates.
     * System prompts are excluded from alignment because their text changes every turn.
     */
    fun tailNewMessages(previous: List<ChatMessage>, current: List<ChatMessage>): List<ChatMessage> {
        if (current.isEmpty()) return emptyList()
        if (previous.isEmpty()) return current

        val prev = previous.withoutSystemPrompts()
        val cur = current.withoutSystemPrompts()

        if (cur.size > prev.size) {
            val added = cur.size - prev.size
            return current.takeLast(added)
        }

        for (k in 1..prev.size) {
            val overlap = prev.size - k
            if (overlap == 0 || overlap > cur.size) continue
            val prevTail = prev.drop(k)
            val curPrefix = cur.take(overlap)
            if (prevTail.indices.all { i -> fingerprint(prevTail[i]) == fingerprint(curPrefix[i]) }) {
                val newCount = cur.size - overlap
                if (newCount <= 0) return emptyList()
                return current.takeLast(newCount)
            }
        }
        return emptyList()
    }

    private fun List<ChatMessage>.withoutSystemPrompts(): List<ChatMessage> =
        filterNot { it is SystemMessage }

    private fun fingerprint(message: ChatMessage): String =
        "${message.type()}:${normalizeForDedupe(ChatMessageUtils.getMessageText(message))}"
}