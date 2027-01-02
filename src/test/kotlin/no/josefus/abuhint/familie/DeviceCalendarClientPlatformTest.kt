package no.josefus.abuhint.familie

import no.josefus.abuhint.conversation.InMemoryConversationLog
import no.josefus.abuhint.privacy.ScriptedPrivacy
import no.josefus.abuhint.service.TokenUsageContextHolder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import java.util.Optional

class DeviceCalendarClientPlatformTest {
    private val privacy = ScriptedPrivacy(InMemoryConversationLog(), enabled = false)
    private var registeredPlatform: String? = null
    private val assistant = mock<DeviceCalendarAssistant> {
        on { respond(any(), any()) } doAnswer {
            registeredPlatform = TokenUsageContextHolder.get()?.clientPlatform
            DeviceAgentDecision("Hei!")
        }
    }
    private val sessions = mock<DeviceCalendarSessionRepository> {
        on { findById(any()) } doReturn Optional.empty()
    }
    private val mvc = MockMvcBuilders
        .standaloneSetup(DeviceCalendarChatController(DeviceCalendarChatService(assistant, privacy.euAssistants, privacy.properties, sessions)))
        .build()

    @Test
    fun `tur fra iPhone registreres som ios`() {
        sendTurn("ios")
        assertEquals("ios", registeredPlatform)
    }

    @Test
    fun `tur uten header registreres som android`() {
        sendTurn(platform = null)
        assertEquals("android", registeredPlatform)
    }

    @Test
    fun `mellomrom rundt plattformen fjernes`() {
        sendTurn("  ios ")
        assertEquals("ios", registeredPlatform)
    }

    @Test
    fun `tom header registreres som android`() {
        sendTurn(" ")
        assertEquals("android", registeredPlatform)
    }

    private fun sendTurn(platform: String?) {
        val headers = HttpHeaders().apply { platform?.let { set("X-Client-Platform", it) } }
        mvc.perform(
            post("/api/familie/device/chat/turn")
                .principal { "user" }
                .headers(headers)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"requestId":"one","message":"Hei","timezone":"Europe/Oslo"}"""),
        ).andExpect(status().isOk)
    }
}
