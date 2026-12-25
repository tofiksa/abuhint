package no.josefus.abuhint

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.MediaType
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import java.net.URI

@SpringBootTest
@TestPropertySource(
    properties = [
        "spring.jwt.secret=YWh1aGludC1jb250ZXh0LWxvYWQtdGVzdC1qd3Qtc2VjcmV0LWF0LWxlYXN0LTMyLWJ5dGVzISE=",
        "github.repository-url=https://github.com/example/repo",
        "github.repo-token=test-github-token",
        "langchain4j.open-ai.chat-model.api-key=test-openai-key",
        "langchain4j.open-ai.streaming-chat-model.api-key=test-openai-key",
        "langchain4j.gemini.api-key=test-gemini-key",
        "langchain4j.gemini.project-id=test-gcp-project",
        "langchain4j.gemini.location=us-central1",
        "pinecone.api-key=test-pinecone-key",
        "resend.api-key=test-resend-key",
        "resend.from=test@example.com",
        "web-search.enabled=false",
    ],
)
class AbuhintApplicationTests(@Autowired context: WebApplicationContext) {

    private val mockMvc = MockMvcBuilders.webAppContextSetup(context)
        .apply<DefaultMockMvcBuilder>(springSecurity())
        .build()

    @Test
    fun contextLoads() {
    }

    @ParameterizedTest
    @ValueSource(strings = ["/api/chat/send", "/api/chat/stream", "/v1/chat/completions", "/v1/chat/completions/stream", "/api/coach/chat", "/api/coach/chat/stream"])
    fun `slettet endepunkt svarer 404 for innlogget bruker`(endepunkt: String) {
        mockMvc.perform(post(endepunkt).with(user("bruker")).contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isNotFound)
    }

    @ParameterizedTest
    @ValueSource(strings = ["/api/secretary/chat", "/api/secretary/chat/stream", "/api/tech-advisor/chat", "/api/tech-advisor/chat/stream"])
    fun `chat svarer 400 når chatId mangler eller er tom`(endepunkt: String) {
        for (adresse in listOf(endepunkt, "$endepunkt?chatId=", "$endepunkt?chatId=%20")) {
            mockMvc.perform(
                post(URI(adresse)).with(user("bruker")).contentType(MediaType.APPLICATION_JSON).content("""{"message":"Hei"}"""),
            ).andExpect(status().isBadRequest)
        }
    }

    // Strømmeklienter godtar bare text/event-stream, men skal få samme feil.
    @ParameterizedTest
    @ValueSource(strings = ["/api/secretary/chat/stream", "/api/tech-advisor/chat/stream"])
    fun `strømming svarer 400 også når klienten bare godtar hendelser`(endepunkt: String) {
        for (adresse in listOf(endepunkt, "$endepunkt?chatId=", "$endepunkt?chatId=%20")) {
            mockMvc.perform(
                post(URI(adresse)).with(user("bruker")).accept(MediaType.TEXT_EVENT_STREAM)
                    .contentType(MediaType.APPLICATION_JSON).content("""{"message":"Hei"}"""),
            ).andExpect(status().isBadRequest)
        }
    }
}
