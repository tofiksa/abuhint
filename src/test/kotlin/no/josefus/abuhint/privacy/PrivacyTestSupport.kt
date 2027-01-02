package no.josefus.abuhint.privacy

import dev.langchain4j.model.chat.ChatModel
import no.josefus.abuhint.configuration.HallucinatedToolRecovery
import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.ConversationLog
import no.josefus.abuhint.conversation.ConversationMemory
import no.josefus.abuhint.conversation.ScriptedModel
import no.josefus.abuhint.familie.FamilieplanleggernTool
import no.josefus.abuhint.secretary.PhoneCalendarTool
import org.mockito.kotlin.mock
import java.time.Duration

fun euModels(
    classifier: ChatModel,
    chat: ScriptedModel = ScriptedModel(),
    calendar: ScriptedModel = ScriptedModel(),
) = EuModels(classifier, chat, chat.streaming, calendar, calendar.streaming)

/** Ekte personvernsjekk og ekte EU-assistenter, der bare modellene svarer etter manus. */
class ScriptedPrivacy(
    conversationLog: ConversationLog,
    enabled: Boolean,
    googleCalendarTool: FamilieplanleggernTool = FamilieplanleggernTool(mock(), mock(), mock(), mock()),
) {
    val classifier = ScriptedModel()
    val euModel = ScriptedModel()
    val calendarModel = ScriptedModel()

    val properties = PrivacyProperties(enabled = enabled, checkTimeout = Duration.ofSeconds(2))
    private val models = euModels(classifier, euModel, calendarModel)

    val router = PrivacyRouter(properties, PrivacyClassifier(models, properties), conversationLog)
    val euAssistants = EuAssistants(
        models,
        { ConversationMemory(ConversationId.fromMemoryId(it as String)!!, conversationLog) },
        HallucinatedToolRecovery(),
        PhoneCalendarTool(),
        googleCalendarTool,
    )
}
