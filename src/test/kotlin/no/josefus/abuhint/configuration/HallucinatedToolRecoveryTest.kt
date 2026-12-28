package no.josefus.abuhint.configuration

import dev.langchain4j.agent.tool.ToolExecutionRequest
import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class HallucinatedToolRecoveryTest {

    private val recovery = HallucinatedToolRecovery()

    @Test
    fun `recover returns tool result instead of throwing for unknown tool`() {
        val request = ToolExecutionRequest.builder()
            .id("1")
            .name("createSecretaryTask")
            .arguments("{}")
            .build()

        val result = recovery.recover(request)

        assertEquals("1", result.id())
        assertEquals("createSecretaryTask", result.toolName())
        assertContains(result.text(), "webSearchTool")
        assertContains(result.text(), "ERROR:")
    }
}