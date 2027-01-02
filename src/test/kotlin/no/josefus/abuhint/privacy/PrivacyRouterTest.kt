package no.josefus.abuhint.privacy

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.model.chat.ChatModel
import dev.langchain4j.model.chat.request.ChatRequest
import dev.langchain4j.model.chat.response.ChatResponse
import no.josefus.abuhint.conversation.Assistant
import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.InMemoryConversationLog
import no.josefus.abuhint.conversation.ScriptedModel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration

class PrivacyRouterTest {
    private val model = ScriptedModel()
    private val conversationLog = InMemoryConversationLog()
    private val abuHint = ConversationId("alice", Assistant.ABU_HINT)
    private val abdikverrulant = ConversationId("alice", Assistant.ABDIKVERRULANT)

    private fun router(enabled: Boolean = true, classifier: ChatModel = model): PrivacyRouter {
        val properties = PrivacyProperties(enabled = enabled, checkTimeout = Duration.ofMillis(200))
        return PrivacyRouter(properties, PrivacyClassifier(euModels(classifier), properties), conversationLog)
    }

    @Test
    fun `godkjent melding bruker vanlig modell uten å låse samtalen`() {
        model.replies += AiMessage("OK")

        assertEquals(Route.ORDINARY, router().route(abuHint, "Hva er god tilbakemelding?"))
        assertFalse(conversationLog.isLockedToEu(abuHint))
    }

    @Test
    fun `for personlig melding går til EU og låser bare sin egen samtale`() {
        model.replies += AiMessage("PRIVAT")

        assertEquals(Route.EU, router().route(abdikverrulant, "Kari i teamet er sykmeldt, hva gjør jeg?"))
        assertTrue(conversationLog.isLockedToEu(abdikverrulant))
        assertFalse(conversationLog.isLockedToEu(abuHint))
    }

    @Test
    fun `låst samtale går til EU uten ny sjekk`() {
        conversationLog.lockToEu(abuHint)

        assertEquals(Route.EU, router().route(abuHint, "Takk!"))
        assertTrue(model.requests.isEmpty())
    }

    @Test
    fun `avslått sjekk bruker vanlig modell også når samtalen er låst`() {
        conversationLog.lockToEu(abuHint)

        assertEquals(Route.ORDINARY, router(enabled = false).route(abuHint, "Hei"))
        assertTrue(model.requests.isEmpty())
    }

    @Test
    fun `sjekken leser både samtaleloggen og den nye meldingen`() {
        conversationLog.append(abuHint, UserMessage("Jeg leder et team"))
        conversationLog.append(abuHint, AiMessage("Så fint"))
        model.replies += AiMessage("OK")

        router().route(abuHint, "Hva nå?")

        val request = model.requests.single().last().let { (it as UserMessage).singleText() }
        assertTrue(listOf("Jeg leder et team", "Så fint", "Hva nå?").all { it in request })
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "Kanskje", "OK, men PRIVAT", "Dette er ikke OK"])
    fun `uklart svar stopper turen`(reply: String) {
        model.replies += AiMessage(reply)

        assertThrows<PrivacyCheckFailedException> { router().route(abuHint, "Hei") }
        assertFalse(conversationLog.isLockedToEu(abuHint))
    }

    @Test
    fun `blokkering i guardrail stopper turen uten å gjengi svaret fra leverandøren`() {
        model.failure = RuntimeException("Request blocked by guardrail policy: secrets.")

        val error = assertThrows<PrivacyCheckFailedException> { router().route(abuHint, "Hei") }

        assertFalse("guardrail" in error.message.orEmpty())
    }

    @Test
    fun `treg sjekk stopper turen`() {
        val slow = object : ChatModel {
            override fun doChat(request: ChatRequest): ChatResponse {
                Thread.sleep(5_000)
                return ChatResponse.builder().aiMessage(AiMessage("OK")).build()
            }
        }

        assertThrows<PrivacyCheckFailedException> { router(classifier = slow).route(abuHint, "Hei") }
    }

    @Test
    fun `samtalen låses ikke når sjekken er av`() {
        router(enabled = false).lockToEu(abuHint)

        assertFalse(conversationLog.isLockedToEu(abuHint))
    }
}
