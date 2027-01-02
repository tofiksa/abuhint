package no.josefus.abuhint.service

import no.josefus.abuhint.conversation.Assistant
import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.ConversationTurns
import no.josefus.abuhint.conversation.ReplyListener
import no.josefus.abuhint.conversation.sendTo
import no.josefus.abuhint.repository.ConcretePineconeChatMemoryStore
import no.josefus.abuhint.repository.TechAdvisorAssistant
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import java.time.LocalDateTime
import java.util.UUID

@Service
class ChatService(
    private val geminiAssistant: TechAdvisorAssistant,
    private val memoryContextService: MemoryContextService,
    @Qualifier("geminiTokenizer")
    private val geminiTokenizer: Tokenizer,
    private val turns: ConversationTurns,
    private val memoryStore: ConcretePineconeChatMemoryStore,
) {

    private val log = org.slf4j.LoggerFactory.getLogger(ChatService::class.java)

    private fun <T> retryLlmCall(maxAttempts: Int = 3, block: () -> T): T {
        var lastException: Exception? = null
        for (attempt in 1..maxAttempts) {
            try {
                return block()
            } catch (e: Exception) {
                lastException = e
                val isRetryable = e.message?.let { msg ->
                    msg.contains("429") || msg.contains("503") || msg.contains("rate limit", ignoreCase = true) ||
                        msg.contains("temporarily unavailable", ignoreCase = true)
                } ?: false
                if (!isRetryable || attempt == maxAttempts) {
                    log.error("LLM call failed after $attempt attempt(s): ${e.message}")
                    throw e
                }
                val backoffMs = (1000L * attempt).coerceAtMost(4000L)
                log.warn("LLM call failed (attempt $attempt/$maxAttempts), retrying in ${backoffMs}ms: ${e.message}")
                Thread.sleep(backoffMs)
            }
        }
        throw lastException!!
    }

    fun processGeminiChat(userMessage: String, usageContext: TokenUsageContext): String {
        val id = conversationId(usageContext)
        return turns.run(id) { postProcessReply(askAssistant(id, userMessage, usageContext)) }
    }

    fun processGeminiChatStream(userMessage: String, usageContext: TokenUsageContext, listener: ReplyListener) {
        val id = conversationId(usageContext)
        turns.stream(id, listener) { turn ->
            withTokenUsageContext(usageContext) {
                geminiAssistant
                    .chatStream(id.memoryId, userMessage, UUID.randomUUID().toString(), now(), recap(id, userMessage))
                    .sendTo(StreamWithFallback(id, userMessage, usageContext, turn))
            }
        }
    }

    /** Svarer uten strømming når strømmen feiler før brukeren har fått noe tekst. */
    private inner class StreamWithFallback(
        private val id: ConversationId,
        private val userMessage: String,
        private val usageContext: TokenUsageContext,
        private val turn: ReplyListener,
    ) : ReplyListener {

        private var hasOutput = false

        override fun onToken(token: String) {
            hasOutput = true
            turn.onToken(token)
        }

        override fun onComplete(reply: String) {
            memoryStore.rememberTurn(id.memoryId, userMessage, reply)
            turn.onComplete(reply)
        }

        override fun onError(error: Throwable) {
            log.error("Strømmingen feilet for ${usageContext.chatId}: ${error.message}", error)
            if (!hasOutput) turn.onToken(fallbackReply(error))
            turn.onComplete("")
        }

        private fun fallbackReply(error: Throwable): String =
            try {
                postProcessReply(askAssistant(id, userMessage, usageContext))
            } catch (e: Exception) {
                log.error("Reservesvaret feilet for ${usageContext.chatId}: ${e.message}", e)
                userFacingStreamError(error)
            }
    }

    private fun askAssistant(id: ConversationId, userMessage: String, usageContext: TokenUsageContext): String {
        val recap = recap(id, userMessage)
        val reply = withTokenUsageContext(usageContext) {
            retryLlmCall {
                geminiAssistant.chat(id.memoryId, userMessage, UUID.randomUUID().toString(), now(), recap)
            }
        }
        memoryStore.rememberTurn(id.memoryId, userMessage, reply)
        return reply
    }

    private fun conversationId(usageContext: TokenUsageContext) =
        ConversationId(usageContext.userId, Assistant.ABDIKVERRULANT)

    private fun recap(id: ConversationId, userMessage: String): String =
        memoryContextService.recap(id.memoryId, userMessage, geminiTokenizer)

    private fun now(): String = LocalDateTime.now().toString()

    private fun userFacingStreamError(error: Throwable): String {
        val msg = error.message.orEmpty()
        return when {
            msg.contains("no such tool exists", ignoreCase = true) ||
                msg.contains("hallucination", ignoreCase = true) ->
                "Beklager — jeg forsøkte å bruke et verktøy som ikke finnes her. Prøv å sende meldingen på nytt; " +
                    "for ferske nyheter og resultater bruker jeg nettsøk."
            else ->
                "Beklager, noe gikk galt under behandlingen. Prøv igjen om litt."
        }
    }

    private fun postProcessReply(reply: String): String {
        if (reply.isNullOrBlank()) {
            log.error("Received null or blank reply from assistant")
            return "I encountered an error processing your request. Please try again."
        }
        val normalized = reply.trim().replace(Regex("\n{3,}"), "\n\n")
        val limit = 3900
        if (normalized.length <= limit) return normalized
        return truncateAtBoundary(normalized, limit)
    }

    private fun truncateAtBoundary(text: String, limit: Int): String {
        val lastCodeFence = text.lastIndexOf("```", limit)
        val codeBlocksBefore = text.substring(0, lastCodeFence.coerceAtLeast(0)).count("```")
        if (lastCodeFence > 0 && codeBlocksBefore % 2 != 0) {
            val openFence = text.lastIndexOf("```", lastCodeFence - 1)
            if (openFence > 0) {
                return text.substring(0, openFence).trimEnd() + "\n\n..."
            }
        }
        val searchRegion = text.substring(0, limit)
        val sentenceEnd = searchRegion.lastIndexOfAny(charArrayOf('.', '!', '?', '\n'))
        return if (sentenceEnd > limit / 2) {
            text.substring(0, sentenceEnd + 1).trimEnd() + "\n\n..."
        } else {
            text.take(limit).trimEnd() + " ..."
        }
    }

    private fun String.count(sub: String): Int {
        var count = 0
        var idx = 0
        while (true) {
            idx = this.indexOf(sub, idx)
            if (idx < 0) break
            count++
            idx += sub.length
        }
        return count
    }
}
