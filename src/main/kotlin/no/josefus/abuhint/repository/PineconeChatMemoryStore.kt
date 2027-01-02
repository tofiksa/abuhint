package no.josefus.abuhint.repository

import dev.langchain4j.data.document.Metadata
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.data.segment.TextSegment
import com.github.benmanes.caffeine.cache.Caffeine
import io.grpc.Status
import io.grpc.StatusRuntimeException
import no.josefus.abuhint.configuration.LangChain4jConfiguration
import no.josefus.abuhint.service.EmbeddingCache
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@Component
abstract class PineconeChatMemoryStore(
    val langChain4jConfiguration: LangChain4jConfiguration,
    private val embeddingCache: EmbeddingCache
) {
    private val logger = LoggerFactory.getLogger(PineconeChatMemoryStore::class.java)

    // Bounded cache for session messages
    private val memoryCache = Caffeine.newBuilder()
        .maximumSize(1000)
        .expireAfterAccess(2, TimeUnit.HOURS)
        .build<String, List<ChatMessage>>()

    // Message counter for unique IDs
    private val messageCounters = ConcurrentHashMap<String, AtomicLong>()

    private val summaryStoredUpTo = Caffeine.newBuilder()
        .maximumSize(1000)
        .expireAfterAccess(2, TimeUnit.HOURS)
        .build<String, Int>()

    /**
     * Normalizes message type from LangChain4j format to our storage format.
     * Examples: "USER_MESSAGE" -> "USER", "AI_MESSAGE" -> "AI", "SYSTEM_MESSAGE" -> "SYSTEM"
     */
    private fun normalizeMessageType(type: String): String {
        return when {
            type.uppercase().contains("USER") -> "USER"
            type.uppercase().contains("AI") || type.uppercase().contains("ASSISTANT") -> "AI"
            type.uppercase().contains("SYSTEM") -> "SYSTEM"
            else -> type.uppercase()
        }
    }
    
    /** Gjør en ferdig tur søkbar. En feil her skal ikke ta fra brukeren svaret. */
    fun rememberTurn(memoryId: String, userMessage: String, reply: String) {
        try {
            val embeddingModel = langChain4jConfiguration.embeddingModel()
            val embeddingStore = langChain4jConfiguration.embeddingStore(embeddingModel, memoryId)
            val turn = listOf(UserMessage(userMessage), AiMessage(reply))
            val window = (memoryCache.getIfPresent(memoryId).orEmpty() + turn).takeLast(100)
            memoryCache.put(memoryId, window)

            storeMessagesToPinecone(memoryId, turn, embeddingStore, embeddingModel)
            maybeStoreSummary(memoryId, window, embeddingStore, embeddingModel, window.size)
        } catch (e: Exception) {
            logger.error("Failed to update chat memory in Pinecone: ${e.message}", e)
        }
    }

    /** Sletter alt som er husket. Feil går videre, så brukeren ikke får vite at noe er slettet når det ikke er det. */
    open fun forget(memoryId: String) {
        val embeddingStore = langChain4jConfiguration.embeddingStore(langChain4jConfiguration.embeddingModel(), memoryId)
        try {
            embeddingStore.removeAll()
        } catch (e: StatusRuntimeException) {
            // Navnerommet finnes ikke før den første turen er husket, og da er det ingenting å slette.
            if (e.status.code != Status.Code.NOT_FOUND) throw e
        }
        memoryCache.invalidate(memoryId)
        messageCounters.remove(memoryId)
        summaryStoredUpTo.invalidate(memoryId)
    }

    /**
     * Stores individual messages to Pinecone for efficient semantic search.
     * Each message is stored separately with a unique ID.
     */
    protected fun storeMessagesToPinecone(
        memoryId: String,
        messages: List<ChatMessage>,
        embeddingStore: dev.langchain4j.store.embedding.EmbeddingStore<TextSegment>,
        embeddingModel: dev.langchain4j.model.embedding.EmbeddingModel,
    ) {
        val counter = messageCounters.computeIfAbsent(memoryId) { AtomicLong(0) }
        
        messages.forEachIndexed { index, message ->
            try {
                // Create unique ID for this message
                val order = counter.getAndIncrement()
                val timestamp = System.currentTimeMillis()
                val messageId = "${memoryId}_msg_${order}_${timestamp}"
                
                val messageText = getMessageText(message).trim()
                if (messageText.isBlank()) {
                    logger.debug("Skipping empty message for Pinecone storage (namespace: $memoryId)")
                    return@forEachIndexed
                }

                // Format message text with type prefix for parsing later
                // Normalize message type: "USER_MESSAGE" -> "USER", "AI_MESSAGE" -> "AI", etc.
                val messageType = normalizeMessageType(message.type().toString())
                val formattedMessageText = "$messageType: $messageText"
                val metadata = Metadata.from(
                    mapOf(
                        "ts" to timestamp,
                        "order" to order
                    )
                )
                val textSegment = TextSegment.from(formattedMessageText, metadata)
                
                // Generate embedding using cache for repeated text
                val embedding = embeddingCache.getOrCompute(formattedMessageText, embeddingModel)
                
                // Store in Pinecone - ID is auto-generated, messageId can be stored in metadata if needed
                embeddingStore.add(embedding, textSegment)
                
                logger.debug("Stored message $messageId to Pinecone: $messageType (namespace: $memoryId)")
            } catch (e: Exception) {
                logger.error("Failed to store individual message to Pinecone: ${e.message}", e)
            }
        }
    }

    private fun maybeStoreSummary(
        memoryId: String,
        messages: List<ChatMessage>,
        embeddingStore: dev.langchain4j.store.embedding.EmbeddingStore<TextSegment>,
        embeddingModel: dev.langchain4j.model.embedding.EmbeddingModel,
        currentCount: Int
    ) {
        val summaryThreshold = 50
        val keepRecent = 10
        val summaryStep = 25
        val lastSummaryAt = summaryStoredUpTo.getIfPresent(memoryId) ?: 0

        if (currentCount < summaryThreshold) return
        if (currentCount - lastSummaryAt < summaryStep) return

        val summary = buildSummary(messages, keepRecent)
        if (summary.isBlank()) return

        val summaryText =
            "${PineconeStoredMessage.SUMMARY_PREFIX} (through turn ${currentCount - keepRecent}): $summary"
        val metadata = Metadata.from(
            mapOf(
                "ts" to System.currentTimeMillis(),
                "order" to currentCount.toLong(),
                "summary" to "true"
            )
        )
        val textSegment = TextSegment.from(summaryText, metadata)
        try {
            val embedding = embeddingCache.getOrCompute(summaryText, embeddingModel)
            embeddingStore.add(embedding, textSegment)
            summaryStoredUpTo.put(memoryId, currentCount)
            logger.info("Stored summary for ID: $memoryId (through turn ${currentCount - keepRecent})")
        } catch (e: Exception) {
            logger.error("Failed to store summary for ID: $memoryId: ${e.message}", e)
        }
    }

    private fun buildSummary(messages: List<ChatMessage>, keepRecent: Int): String {
        if (messages.size <= keepRecent) return ""
        val older = messages.dropLast(keepRecent)
        val limited = older.takeLast(40)
        val parts = limited.mapNotNull { message ->
            val content = getMessageText(message).trim()
            if (content.isBlank()) return@mapNotNull null
            val prefix = normalizeMessageType(message.type().toString())
            "$prefix: ${content.take(200)}"
        }
        return parts.joinToString(" | ").take(1200)
    }

    private fun getMessageText(message: ChatMessage): String = no.josefus.abuhint.service.ChatMessageUtils.getMessageText(message)
}
