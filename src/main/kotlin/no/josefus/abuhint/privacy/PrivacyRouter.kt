package no.josefus.abuhint.privacy

import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.ConversationLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/** ORDINARY er OpenAI eller Gemini med alle verktøy og Pinecone. EU har ingen av delene. */
enum class Route { ORDINARY, EU }

/** Velger modell for en tur før teksten sendes til noen andre enn sjekken. */
@Component
class PrivacyRouter(
    private val properties: PrivacyProperties,
    private val classifier: PrivacyClassifier,
    private val conversationLog: ConversationLog,
) {
    private val log = LoggerFactory.getLogger(PrivacyRouter::class.java)

    fun route(id: ConversationId, message: String): Route {
        val route = when {
            !properties.enabled -> Route.ORDINARY
            conversationLog.isLockedToEu(id) -> Route.EU
            classifier.isTooPersonal(conversationLog.recentMessages(id), message) -> {
                conversationLog.lockToEu(id)
                Route.EU
            }
            else -> Route.ORDINARY
        }
        log.info("Modellvalg for {}: {}", id.assistant, route)
        return route
    }
}
