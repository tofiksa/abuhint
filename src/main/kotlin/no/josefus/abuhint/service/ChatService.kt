package no.josefus.abuhint.service

import no.josefus.abuhint.conversation.Assistant
import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.ConversationTurns
import no.josefus.abuhint.conversation.ReplyListener
import no.josefus.abuhint.conversation.sendTo
import no.josefus.abuhint.privacy.EuAssistants
import no.josefus.abuhint.privacy.PrivacyRouter
import no.josefus.abuhint.privacy.Route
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
    private val privacyRouter: PrivacyRouter,
    private val euAssistants: EuAssistants,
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
                    // Bare feiltypen logges, fordi feilmeldingen fra leverandøren kan gjengi teksten.
                    log.error("LLM call failed after $attempt attempt(s): ${e.javaClass.simpleName}")
                    throw e
                }
                val backoffMs = (1000L * attempt).coerceAtMost(4000L)
                log.warn("LLM call failed (attempt $attempt/$maxAttempts), retrying in ${backoffMs}ms: ${e.javaClass.simpleName}")
                Thread.sleep(backoffMs)
            }
        }
        throw lastException!!
    }

    /** Modellvalget følger hele turen, slik at et nytt forsøk ikke sender teksten til en annen modell. */
    private class Turn(
        val id: ConversationId,
        val userMessage: String,
        val usageContext: TokenUsageContext,
        val route: Route,
    )

    fun processGeminiChat(userMessage: String, usageContext: TokenUsageContext): String =
        turns.run(conversationId(usageContext)) {
            postProcessReply(askAssistant(checkedTurn(userMessage, usageContext)))
        }

    fun processGeminiChatStream(userMessage: String, usageContext: TokenUsageContext, listener: ReplyListener) {
        turns.stream(conversationId(usageContext), listener) { turnListener ->
            val turn = checkedTurn(userMessage, usageContext)
            withTokenUsageContext(usageContext) {
                assistant(turn)
                    .chatStream(turn.id.memoryId, userMessage, UUID.randomUUID().toString(), now(), recap(turn))
                    .sendTo(StreamWithFallback(turn, turnListener))
            }
        }
    }

    /** Svarer uten strømming når strømmen feiler før brukeren har fått noe tekst. */
    private inner class StreamWithFallback(
        private val turn: Turn,
        private val listener: ReplyListener,
    ) : ReplyListener {

        private var hasOutput = false

        override fun onToken(token: String) {
            hasOutput = true
            listener.onToken(token)
        }

        override fun onComplete(reply: String) {
            remember(turn, reply)
            listener.onComplete(reply)
        }

        override fun onError(error: Throwable) {
            log.error("Strømmingen feilet for ${turn.usageContext.chatId}: ${error.javaClass.simpleName}")
            if (!hasOutput) listener.onToken(fallbackReply(error))
            listener.onComplete("")
        }

        private fun fallbackReply(error: Throwable): String =
            try {
                postProcessReply(askAssistant(turn))
            } catch (e: Exception) {
                log.error("Reservesvaret feilet for ${turn.usageContext.chatId}: ${e.javaClass.simpleName}")
                userFacingStreamError(error)
            }
    }

    private fun askAssistant(turn: Turn): String {
        val recap = recap(turn)
        val reply = withTokenUsageContext(turn.usageContext) {
            retryLlmCall {
                assistant(turn).chat(turn.id.memoryId, turn.userMessage, UUID.randomUUID().toString(), now(), recap)
            }
        }
        remember(turn, reply)
        return reply
    }

    private fun conversationId(usageContext: TokenUsageContext) =
        ConversationId(usageContext.userId, Assistant.ABDIKVERRULANT)

    private fun checkedTurn(userMessage: String, usageContext: TokenUsageContext): Turn {
        val id = conversationId(usageContext)
        return Turn(id, userMessage, usageContext, privacyRouter.route(id, userMessage))
    }

    private fun assistant(turn: Turn): TechAdvisorAssistant =
        when (turn.route) {
            Route.ORDINARY -> geminiAssistant
            Route.EU -> euAssistants.techAdvisor
        }

    // Minnesøket sender meldingen til OpenAI for embedding, så det gjelder bare godkjente turer.
    private fun recap(turn: Turn): String =
        when (turn.route) {
            Route.ORDINARY -> memoryContextService.recap(turn.id.memoryId, turn.userMessage, geminiTokenizer)
            Route.EU -> ""
        }

    private fun remember(turn: Turn, reply: String) {
        if (turn.route == Route.ORDINARY) memoryStore.rememberTurn(turn.id.memoryId, turn.userMessage, reply)
    }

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
