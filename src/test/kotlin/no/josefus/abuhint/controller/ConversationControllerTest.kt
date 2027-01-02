package no.josefus.abuhint.controller

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.UserMessage
import no.josefus.abuhint.conversation.Assistant
import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.ConversationLog
import no.josefus.abuhint.service.ConversationClearing
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders

class ConversationControllerTest {
    private val log = mock<ConversationLog>()
    private val clearing = mock<ConversationClearing>()
    private val mvc = MockMvcBuilders.standaloneSetup(ConversationController(log, clearing))
        .setControllerAdvice(GlobalExceptionHandler())
        .build()

    @BeforeEach
    fun authenticate() {
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken("alice", null, emptyList())
    }

    @AfterEach
    fun cleanup() = SecurityContextHolder.clearContext()

    @Test
    fun `historikken gjelder den innloggede brukeren og valgt assistent`() {
        whenever(log.history("alice", Assistant.FAMILIEPLANLEGGERN))
            .thenReturn(listOf(UserMessage.from("Hva skjer i dag?"), AiMessage.from("Du har fri.")))

        mvc.get("/api/conversations/FAMILIEPLANLEGGERN/messages?limit=1&offset=1").andExpect {
            status { isOk() }
            jsonPath("$.total") { value(2) }
            jsonPath("$.messages.length()") { value(1) }
            jsonPath("$.messages[0].role") { value("AI") }
            jsonPath("$.messages[0].content") { value("Du har fri.") }
        }
    }

    @Test
    fun `tømming gjelder den innloggede brukeren og valgt assistent`() {
        mvc.delete("/api/conversations/ABDIKVERRULANT").andExpect { status { isNoContent() } }

        verify(clearing).clear(ConversationId("alice", Assistant.ABDIKVERRULANT))
    }

    @Test
    fun `ukjent assistent gir 400 og tømmer ingenting`() {
        mvc.delete("/api/conversations/UKJENT").andExpect { status { isBadRequest() } }

        verifyNoInteractions(clearing)
    }
}
