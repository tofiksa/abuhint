package no.josefus.abuhint.service

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.UserMessage
import no.josefus.abuhint.repository.ConcretePineconeChatMemoryStore
import org.springframework.stereotype.Service

@Service
class MemoryContextService(
    private val concretePineconeChatMemoryStore: ConcretePineconeChatMemoryStore,
) {

    private val log = org.slf4j.LoggerFactory.getLogger(MemoryContextService::class.java)

    /** Tidligere relevante meldinger fra Pinecone, klare til å settes inn i instruksen. Tom uten treff. */
    fun recap(
        memoryId: String,
        userMessage: String,
        tokenizer: Tokenizer,
        maxContextTokens: Int = 5000,
    ): String {
        val matches = concretePineconeChatMemoryStore
            .retrieveFromPineconeWithTokenLimit(memoryId, userMessage, maxContextTokens, tokenizer)
        val relevantMessages = concretePineconeChatMemoryStore.parseResultsToMessages(matches)
        log.info("MemoryContext: retrieval matches={}", relevantMessages.size)

        val recap = formatMessagesToContext(summarizeIfLong(relevantMessages, 20, 800))
        val totalTokens = tokenizer.estimateTokenCount(recap) + tokenizer.estimateTokenCount(userMessage)
        if (totalTokens <= maxContextTokens) return recap
        return formatMessagesToContext(trimToTokenLimit(relevantMessages, userMessage, maxContextTokens, tokenizer))
    }

    private fun getMessageText(message: ChatMessage): String = ChatMessageUtils.getMessageText(message)

    private fun formatMessagesToContext(messages: List<ChatMessage>): String {
        if (messages.isEmpty()) return ""
        val contextBuilder = StringBuilder()
        contextBuilder.append("Context recap (earlier relevant turns):\n")
        messages.forEach { message ->
            val text = getMessageText(message)
            when (message) {
                is UserMessage -> contextBuilder.append("User: $text\n")
                is AiMessage -> contextBuilder.append("Assistant: $text\n")
                is SystemMessage -> contextBuilder.append("System: $text\n")
            }
        }
        contextBuilder.append("End of recap.\n")
        return contextBuilder.toString()
    }

    private fun summarizeIfLong(
        messages: List<ChatMessage>,
        keepRecent: Int,
        summaryCharLimit: Int,
    ): List<ChatMessage> {
        if (messages.size <= keepRecent) return messages
        val recent = messages.takeLast(keepRecent)
        val older = messages.dropLast(keepRecent)
        val summaryText = older.joinToString(" ") { getMessageText(it) }.take(summaryCharLimit)
        val summary = SystemMessage("Summary of earlier conversation: $summaryText")
        return listOf(summary) + recent
    }

    private fun trimToTokenLimit(
        messages: List<ChatMessage>,
        userMessage: String,
        maxTokens: Int,
        tokenizer: Tokenizer,
    ): List<ChatMessage> {
        val trimmedMessages = mutableListOf<ChatMessage>()
        var currentTokenCount = tokenizer.estimateTokenCount(userMessage)
        for (message in messages) {
            val messageTokens = tokenizer.estimateTokenCount(getMessageText(message))
            if (currentTokenCount + messageTokens <= maxTokens) {
                trimmedMessages.add(message)
                currentTokenCount += messageTokens
            } else break
        }
        return trimmedMessages
    }
}
