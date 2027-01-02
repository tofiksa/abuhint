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
            val check = taskResultCheck(id)
            if (route == Route.EU) lockWhenCalendarIsUsed(id, phoneCalendar)
            val reply = withTokenUsageContext(usageContext) {
                try {
                    assistant(route, phoneCalendar).chat(
                        id.memoryId,
                        message,
                        UUID.randomUUID().toString(),
                        dateTime(phoneCalendar),
                        recap(route, id, message),
                        SecretaryInvocationContext.from(usageContext, phoneCalendar, check),
                    )
                } catch (e: TooPersonalTaskResult) {
                    answerInEu(id, usageContext, e.note)
                }
            }
            if (!check.usedTaskResult) remember(route, id, message, reply)
            reply
        }
    }

    /** Svaret på en oppgave skal ikke til Pinecone, og et minnesøk ville skjult at meldingen er et oppgaveresultat. */
    fun answerTaskResult(usageContext: TokenUsageContext, findTaskResultNote: () -> String?): String? {
        val id = conversationId(usageContext)
        return turns.run(id) {
            // Oppgaven kan ha blitt slettet mens vi ventet på tur. Da skal ingenting skrives i den tømte samtalen.
            val taskResultNote = findTaskResultNote() ?: return@run null
            val route = privacyRouter.route(id, taskResultNote)
            withTokenUsageContext(usageContext) {
                try {
                    assistant(route, phoneCalendar = null).chat(
                        id.memoryId,
                        taskResultNote,
                        UUID.randomUUID().toString(),
                        dateTime(phoneCalendar = null),
                        recap = "",
                        SecretaryInvocationContext.from(usageContext, taskResultCheck = taskResultCheck(id)),
                    )
                } catch (e: TooPersonalTaskResult) {
                    // Sekretæren kan slå opp en annen oppgave mens den svarer på denne.
                    answerInEu(id, usageContext, e.note)
                }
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
            val check = taskResultCheck(id)
            if (route == Route.EU) lockWhenCalendarIsUsed(id, phoneCalendar)
            withTokenUsageContext(usageContext) {
                assistant(route, phoneCalendar).chatStream(
                    id.memoryId,
                    message,
                    UUID.randomUUID().toString(),
                    dateTime(phoneCalendar),
                    recap(route, id, message),
                    SecretaryInvocationContext.from(usageContext, phoneCalendar, check),
                ).sendTo(object : ReplyListener by turn {
                    override fun onComplete(reply: String) {
                        if (!check.usedTaskResult) remember(route, id, message, reply)
                        turn.onComplete(reply)
                    }

                    override fun onError(error: Throwable) {
                        if (error is TooPersonalTaskResult) {
                            streamFromEu(id, usageContext, error.note, turn)
                        } else {
                            turn.onError(error)
                        }
                    }
                })
            }
        }
    }

    private fun answerInEu(id: ConversationId, usageContext: TokenUsageContext, taskResultNote: String): String =
        euAssistants.secretary.chat(
            id.memoryId,
            taskResultNote,
            UUID.randomUUID().toString(),
            dateTime(phoneCalendar = null),
            recap = "",
            SecretaryInvocationContext.from(usageContext),
        )

    private fun streamFromEu(
        id: ConversationId,
        usageContext: TokenUsageContext,
        taskResultNote: String,
        turn: ReplyListener,
    ) {
        try {
            euAssistants.secretary.chatStream(
                id.memoryId,
                taskResultNote,
                UUID.randomUUID().toString(),
                dateTime(phoneCalendar = null),
                recap = "",
                SecretaryInvocationContext.from(usageContext),
            ).sendTo(turn)
        } catch (e: Exception) {
            // Vi er i modellens egen feilhåndtering, så ingen andre avslutter turen hvis starten feiler.
            turn.onError(e)
        }
    }

    private fun taskResultCheck(id: ConversationId) = TaskResultCheck { privacyRouter.route(id, it) }

    // Avtalene blir liggende i historikken. Uten lås kunne en senere tur sendt dem til de vanlige modellene.
    private fun lockWhenCalendarIsUsed(id: ConversationId, phoneCalendar: PhoneCalendarTurn?) {
        phoneCalendar?.onCalendarUsed = { privacyRouter.lockToEu(id) }
    }

    private fun conversationId(usageContext: TokenUsageContext) =
        ConversationId(usageContext.userId, Assistant.ABU_HINT)

    private fun assistant(route: Route, phoneCalendar: PhoneCalendarTurn?): SecretaryAssistant =
        when {
            route == Route.ORDINARY -> secretaryAssistant
            calendarShared(phoneCalendar) -> euAssistants.secretaryWithCalendar
            else -> euAssistants.secretary
        }

    // Gjelder også når kalenderen er tom eller tidsrommet mangler. Tilgangen alene avgjør at turen går til EU.
    private fun calendarShared(phoneCalendar: PhoneCalendarTurn?): Boolean =
        phoneCalendar?.turnedOn == true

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
