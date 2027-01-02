package no.josefus.abuhint.secretary

import no.josefus.abuhint.conversation.Assistant
import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.ConversationTurns
import no.josefus.abuhint.conversation.ReplyListener
import no.josefus.abuhint.conversation.sendTo
import no.josefus.abuhint.privacy.EuAssistants
import no.josefus.abuhint.privacy.PrivacyRouter
import no.josefus.abuhint.privacy.Route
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
    private val privacyRouter: PrivacyRouter,
    private val euAssistants: EuAssistants,
) {

    fun chat(usageContext: TokenUsageContext, message: String, phoneCalendar: PhoneCalendarTurn?): String {
        val id = conversationId(usageContext)
        return turns.run(id) {
            val route = privacyRouter.route(id, message, calendarShared(phoneCalendar))
            val reply = withTokenUsageContext(usageContext) {
                assistant(route, phoneCalendar).chat(
                    id.memoryId,
                    message,
                    UUID.randomUUID().toString(),
                    dateTime(phoneCalendar),
                    recap(route, id, message),
                    SecretaryInvocationContext.from(usageContext, phoneCalendar),
                )
            }
            remember(route, id, message, reply)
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
            val route = privacyRouter.route(id, message, calendarShared(phoneCalendar))
            withTokenUsageContext(usageContext) {
                assistant(route, phoneCalendar).chatStream(
                    id.memoryId,
                    message,
                    UUID.randomUUID().toString(),
                    dateTime(phoneCalendar),
                    recap(route, id, message),
                    SecretaryInvocationContext.from(usageContext, phoneCalendar),
                ).sendTo(object : ReplyListener by turn {
                    override fun onComplete(reply: String) {
                        remember(route, id, message, reply)
                        turn.onComplete(reply)
                    }
                })
            }
        }
    }

    private fun conversationId(usageContext: TokenUsageContext) =
        ConversationId(usageContext.userId, Assistant.ABU_HINT)

    private fun assistant(route: Route, phoneCalendar: PhoneCalendarTurn?): SecretaryAssistant =
        when {
            route == Route.ORDINARY -> secretaryAssistant
            calendarShared(phoneCalendar) -> euAssistants.secretaryWithCalendar
            else -> euAssistants.secretary
        }

    // Gjelder også en tom kalender. Uten gyldig tidsrom er avtalene forkastet, og da er det ingenting å skjerme.
    private fun calendarShared(phoneCalendar: PhoneCalendarTurn?): Boolean =
        phoneCalendar?.access is PhoneCalendarAccess.Shared

    // Minnesøket sender meldingen til OpenAI for embedding, så det gjelder bare godkjente turer.
    private fun recap(route: Route, id: ConversationId, message: String): String =
        when (route) {
            Route.ORDINARY -> memoryContextService.recap(id.memoryId, message, openAiTokenizer)
            Route.EU -> ""
        }

    private fun remember(route: Route, id: ConversationId, message: String, reply: String) {
        if (route == Route.ORDINARY) memoryStore.rememberTurn(id.memoryId, message, reply)
    }

    // Klientens klokke når den er kjent, slik at «i morgen» blir riktig dag for brukeren.
    private fun dateTime(phoneCalendar: PhoneCalendarTurn?): String =
        if (phoneCalendar == null) {
            LocalDateTime.now().toString()
        } else {
            "${LocalDateTime.now(phoneCalendar.zone)} (${phoneCalendar.zone.id})"
        }
}
