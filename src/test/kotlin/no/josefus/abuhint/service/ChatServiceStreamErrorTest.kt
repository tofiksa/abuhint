package no.josefus.abuhint.service

import no.josefus.abuhint.repository.TechAdvisorAssistant
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import java.lang.reflect.Method

@ExtendWith(MockitoExtension::class)
class ChatServiceStreamErrorTest {

    @Mock private lateinit var techAdvisor: TechAdvisorAssistant
    @Mock private lateinit var memory: MemoryContextService
    @Mock private lateinit var tokenizer: Tokenizer

    @Test
    fun `user facing stream error hides langchain4j hallucination json`() {
        val service = ChatService(techAdvisor, memory, tokenizer)
        val method: Method = ChatService::class.java.getDeclaredMethod(
            "userFacingStreamError",
            Throwable::class.java,
        )
        method.isAccessible = true

        val text = method.invoke(
            service,
            RuntimeException(
                "The LLM is trying to execute the 'createSecretaryTask' tool, but no such tool exists. " +
                    "Most likely, it is a hallucination.",
            ),
        ) as String

        assert(!text.contains("hallucinatedToolNameStrategy"))
        assert(text.contains("nettsøk"))
    }
}