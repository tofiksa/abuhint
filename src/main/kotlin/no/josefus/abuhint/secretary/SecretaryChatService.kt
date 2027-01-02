package no.josefus.abuhint.secretary

import no.josefus.abuhint.conversation.Assistant
import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.ConversationTurns
import no.josefus.abuhint.conversation.ReplyListener
import no.josefus.abuhint.conversation.sendTo
import no.josefus.abuhint.repository.ConcretePineconeChatMemoryStore
import no.josefus.abuhint.repository.SecretaryAssistant
import no.josefus.abuhint.service.MemoryContextService
import no.josefus.abuhint.service.TokenUsageContext
import no.josefus.abuhint.service.Tokenizer
import no.josefus.abuhint.service.withTokenUsageContext
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import java.time.LocalDateTime
import java.util.UUID

@Service
class SecretaryChatService(
    private val secretaryAssistant: SecretaryAssistant,
    private val memoryContextService: MemoryContextService,
    @Qualifier("openAiTokenizer")
    private val openAiTokenizer: Tokenizer,
    private val turns: ConversationTurns,
    private val memoryStore: ConcretePineconeChatMemoryStore,
) {

    fun chat(usageContext: TokenUsageContext, message: String, phoneCalendar: PhoneCalendarTurn?): String {
        val id = conversationId(usageContext)
        return turns.run(id) {
            val reply = withTokenUsageContext(usageContext) {
                secretaryAssistant.chat(
                    id.memoryId,
                    message,
                    UUID.randomUUID().toString(),
                    dateTime(phoneCalendar),
                    recap(id, message),
                    SecretaryInvocationContext.from(usageContext, phoneCalendar),
                )
            }
            memoryStore.rememberTurn(id.memoryId, message, reply)
            reply
        }
    }

    /** Svaret på en oppgave skal ikke til Pinecone, og et minnesøk ville skjult at meldingen er et oppgaveresultat. */
    fun answerTaskResult(usageContext: TokenUsageContext, taskResultNote: String): String {
        val id = conversationId(usageContext)
        return turns.run(id) {
            withTokenUsageContext(usageContext) {
                secretaryAssistant.chat(
                    id.memoryId,
                    taskResultNote,
                    UUID.randomUUID().toString(),
                    dateTime(phoneCalendar = null),
                    recap = "",
                    SecretaryInvocationContext.from(usageContext),
                )
            }
        }
    }

    fun chatStream(
        usageContext: TokenUsageContext,
        message: String,
        phoneCalendar: PhoneCalendarTurn?,
        listener: ReplyListener,
    ) {
        val id = conversationId(usageContext)
        turns.stream(id, listener) { turn ->
            withTokenUsageContext(usageContext) {
                secretaryAssistant.chatStream(
                    id.memoryId,
                    message,
                    UUID.randomUUID().toString(),
                    dateTime(phoneCalendar),
                    recap(id, message),
                    SecretaryInvocationContext.from(usageContext, phoneCalendar),
                ).sendTo(object : ReplyListener by turn {
                    override fun onComplete(reply: String) {
                        memoryStore.rememberTurn(id.memoryId, message, reply)
                        turn.onComplete(reply)
                    }
                })
            }
        }
    }

    private fun conversationId(usageContext: TokenUsageContext) =
        ConversationId(usageContext.userId, Assistant.ABU_HINT)

    private fun recap(id: ConversationId, message: String): String =
        memoryContextService.recap(id.memoryId, message, openAiTokenizer)

    // Klientens klokke når den er kjent, slik at «i morgen» blir riktig dag for brukeren.
    private fun dateTime(phoneCalendar: PhoneCalendarTurn?): String =
        if (phoneCalendar == null) {
            LocalDateTime.now().toString()
        } else {
            "${LocalDateTime.now(phoneCalendar.zone)} (${phoneCalendar.zone.id})"
        }
}
