package no.josefus.abuhint.service

import no.josefus.abuhint.repository.TechAdvisorAssistant
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

@Service
class ChatService(
    private val geminiAssistant: TechAdvisorAssistant,
    private val memoryContextService: MemoryContextService,
    @Qualifier("geminiTokenizer")
    private val geminiTokenizer: Tokenizer,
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

    fun processGeminiChat(chatId: String, userMessage: String, usageContext: TokenUsageContext): String {
        val dateTime = java.time.LocalDateTime.now().toString()
        val memoryKey = chatMemoryKey(usageContext.userId, chatId)
        val uuid = UUID.randomUUID().toString()
        val ctx = memoryContextService.buildFinalUserMessage(memoryKey, userMessage, geminiTokenizer)

        ChatIdContextHolder.set(chatId)
        TokenUsageContextHolder.set(usageContext)
        val response = try {
            retryLlmCall { geminiAssistant.chat(memoryKey, ctx.finalUserMessage, uuid, dateTime) }
        } finally {
            ChatIdContextHolder.clear()
            TokenUsageContextHolder.clear()
        }
        return postProcessReply(response)
    }

    fun getChatHistory(userId: String, chatId: String) =
        memoryContextService.getChatHistory(chatMemoryKey(userId, chatId))

    fun processGeminiChatStream(chatId: String, userMessage: String, usageContext: TokenUsageContext): SseEmitter {
        val memoryKey = chatMemoryKey(usageContext.userId, chatId)
        val ctx = memoryContextService.buildFinalUserMessage(memoryKey, userMessage, geminiTokenizer)
        val uuid = UUID.randomUUID().toString()
        val dateTime = java.time.LocalDateTime.now().toString()
        val emitter = SseEmitter(120_000L)
        val cleanedUp = AtomicBoolean(false)

        fun cleanup() {
            if (!cleanedUp.compareAndSet(false, true)) return
            ChatIdContextHolder.clear()
            TokenUsageContextHolder.clear()
        }

        ChatIdContextHolder.set(chatId)
        TokenUsageContextHolder.set(usageContext)
        val tokenStream = try {
            geminiAssistant.chatStream(memoryKey, ctx.finalUserMessage, uuid, dateTime)
        } catch (e: Exception) {
            cleanup()
            throw e
        }
        val fullResponse = StringBuilder()
        val streamFinished = AtomicBoolean(false)

        fun finishStream(body: () -> Unit) {
            if (!streamFinished.compareAndSet(false, true)) return
            try {
                body()
            } catch (e: Exception) {
                log.debug("Error finishing SSE stream for chatId=$chatId: ${e.message}")
            } finally {
                cleanup()
            }
        }

        fun runSyncFallback(): String {
            ChatIdContextHolder.set(chatId)
            TokenUsageContextHolder.set(usageContext)
            return try {
                retryLlmCall {
                    geminiAssistant.chat(memoryKey, ctx.finalUserMessage, uuid, dateTime)
                }
            } finally {
                ChatIdContextHolder.clear()
                TokenUsageContextHolder.clear()
            }
        }

        tokenStream
            .onPartialResponse { token ->
                try {
                    fullResponse.append(token)
                    emitter.send(SseEmitter.event().data(token))
                } catch (e: Exception) {
                    log.debug("Client disconnected during streaming: ${e.message}")
                }
            }
            .onCompleteResponse { _ ->
                finishStream {
                    emitter.send(SseEmitter.event().data("[DONE]"))
                    emitter.complete()
                }
            }
            .onError { error ->
                log.error("Streaming error for chatId=$chatId: ${error.javaClass.simpleName}: ${error.message}", error)
                finishStream {
                    when {
                        fullResponse.isNotEmpty() -> {
                            log.warn("Streaming ended with error after partial output for chatId=$chatId; closing stream")
                        }
                        else -> {
                            try {
                                val fallback = postProcessReply(runSyncFallback())
                                emitter.send(SseEmitter.event().data(fallback))
                            } catch (fallbackError: Exception) {
                                log.error(
                                    "Sync fallback failed for chatId=$chatId after stream error: ${fallbackError.message}",
                                    fallbackError,
                                )
                                emitter.send(SseEmitter.event().data(userFacingStreamError(error)))
                            }
                        }
                    }
                    emitter.send(SseEmitter.event().data("[DONE]"))
                    emitter.complete()
                }
            }
        try {
            tokenStream.start()
        } catch (e: Exception) {
            cleanup()
            throw e
        }

        emitter.onCompletion { cleanup() }
        emitter.onTimeout {
            log.warn("SSE stream timed out for chatId=$chatId")
            cleanup()
        }
        emitter.onError {
            log.debug("SSE emitter error for chatId=$chatId: ${it.message}")
            cleanup()
        }

        return emitter
    }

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
