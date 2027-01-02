package no.josefus.abuhint.privacy

import dev.langchain4j.model.chat.ChatModel
import no.josefus.abuhint.configuration.HallucinatedToolRecovery
import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.ConversationLog
import no.josefus.abuhint.conversation.ConversationMemory
import no.josefus.abuhint.conversation.ScriptedModel
import java.time.Duration

fun euModels(classifier: ChatModel, chat: ScriptedModel = ScriptedModel()) =
    EuModels(classifier, chat, chat.streaming)

/** Ekte personvernsjekk og ekte EU-assistenter, der bare modellene svarer etter manus. */
class ScriptedPrivacy(conversationLog: ConversationLog, enabled: Boolean) {
    val classifier = ScriptedModel()
    val euModel = ScriptedModel()

    private val properties = PrivacyProperties(enabled = enabled, checkTimeout = Duration.ofSeconds(2))
    private val models = euModels(classifier, euModel)

    val router = PrivacyRouter(properties, PrivacyClassifier(models, properties), conversationLog)
    val euAssistants = EuAssistants(
        models,
        { ConversationMemory(ConversationId.fromMemoryId(it as String)!!, conversationLog) },
        HallucinatedToolRecovery(),
    )
}
