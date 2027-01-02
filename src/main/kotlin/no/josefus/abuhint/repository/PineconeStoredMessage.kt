package no.josefus.abuhint.repository

import dev.langchain4j.data.document.Metadata
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.store.embedding.EmbeddingMatch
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

    fun parseFormattedText(formatted: String, logger: Logger? = null): ChatMessage? {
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
            messageType.uppercase().contains("SYSTEM") -> SystemMessage(messageContent)
            else -> {
                logger?.warn("Unknown message type: $messageType (content preview: ${messageContent.take(50)}...)")
                null
            }
        }
    }
}
