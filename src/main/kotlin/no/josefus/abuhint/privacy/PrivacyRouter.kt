package no.josefus.abuhint.privacy

import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.ConversationLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/** ORDINARY er OpenAI eller Gemini med alle verktøy og Pinecone. EU har ikke Pinecone, og høyst kalenderverktøy. */
enum class Route { ORDINARY, EU }

/** Velger modell for en tur før teksten sendes til noen andre enn sjekken. */
@Component
class PrivacyRouter(
    private val properties: PrivacyProperties,
    private val classifier: PrivacyClassifier,
    private val conversationLog: ConversationLog,
) {
    private val log = LoggerFactory.getLogger(PrivacyRouter::class.java)

    /** Med [calendarShared] går turen alltid til EU uten sjekk. [lockToEu] låser når kalenderen er brukt. */
    fun route(id: ConversationId, message: String, calendarShared: Boolean = false): Route {
        val route = when {
            !properties.enabled -> Route.ORDINARY
            calendarShared || conversationLog.isLockedToEu(id) -> Route.EU
            classifier.isTooPersonal(conversationLog.recentMessages(id), message) -> {
                conversationLog.lockToEu(id)
                Route.EU
            }
            else -> Route.ORDINARY
        }
        log.info("Modellvalg for {}: {}", id.assistant, route)
        return route
    }

    fun lockToEu(id: ConversationId) {
        if (properties.enabled) conversationLog.lockToEu(id)
    }
}
