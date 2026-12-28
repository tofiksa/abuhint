package no.josefus.abuhint.configuration

import dev.langchain4j.agent.tool.ToolExecutionRequest
import dev.langchain4j.data.message.ToolExecutionResultMessage
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * LangChain4j default is to throw when the model calls a tool that is not registered on the AiService.
 * Return a tool result instead so the model can recover (e.g. use webSearchTool rather than createSecretaryTask).
 */
@Component
class HallucinatedToolRecovery {

    private val log = LoggerFactory.getLogger(HallucinatedToolRecovery::class.java)

    fun recover(request: ToolExecutionRequest): ToolExecutionResultMessage {
        val name = request.name()
        log.warn("LLM requested unknown tool: {}", name)
        val hint = when {
            name.contains("secretary", ignoreCase = true) ->
                "Dette verktøyet finnes ikke for denne assistenten. Bruk webSearchTool (searchWeb) for fersk informasjon, " +
                    "eller svar uten å opprette sekretæroppgaver."
            else ->
                "Dette verktøyet finnes ikke her. Bruk kun verktøy som er tilgjengelige for denne assistenten, " +
                    "eller svar direkte til brukeren."
        }
        return ToolExecutionResultMessage.from(request, "ERROR: $hint")
    }
}