package no.josefus.abuhint.secretary

import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import dev.langchain4j.agent.tool.P
import dev.langchain4j.agent.tool.Tool
import dev.langchain4j.agent.tool.ToolMemoryId
import dev.langchain4j.invocation.InvocationParameters
import org.springframework.stereotype.Component
import java.util.UUID

@Component("secretaryTaskTool")
class SecretaryTaskTool(
    private val taskService: SecretaryTaskService,
) {

    private val json = jacksonObjectMapper().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)

    private fun userId(parameters: InvocationParameters): String =
        SecretaryInvocationContext.require(parameters).userId

    private fun clientChatId(memoryId: String): String = SecretaryChatIds.clientChatIdFromMemory(memoryId)

    @Tool("List alle oppgaver for denne samtalen som JSON.")
    fun listSecretaryTasks(@ToolMemoryId memoryId: String, parameters: InvocationParameters): String {
        val tasks = taskService.listTasks(clientChatId(memoryId), userId(parameters))
        return json.writeValueAsString(tasks.map { it.toView() })
    }

    @Tool("Oppsummer todo-listen som lesbar tekst for brukeren.")
    fun summarizeSecretaryTaskList(@ToolMemoryId memoryId: String, parameters: InvocationParameters): String =
        taskService.summarizeList(clientChatId(memoryId), userId(parameters))

    @Tool("Opprett en ny oppgave. status settes til proposed. assignedAgentId er valgfritt (research|delivery|github|coach|tech|calendar).")
    fun createSecretaryTask(
        @ToolMemoryId memoryId: String,
        parameters: InvocationParameters,
        @P("Kort tittel") title: String,
        @P("Beskrivelse") description: String?,
        @P("Hvilken worker som skal utføre når du delegérer") assignedAgentId: String?,
        @P("True hvis endringer krever eksplisitt brukerbekreftelse") requiresConfirmation: Boolean,
        @P("Akseptkriterier / forventet resultat") acceptanceCriteria: String?,
    ): String {
        val created = taskService.createTask(
            userId = userId(parameters),
            clientChatId = clientChatId(memoryId),
            title = title,
            description = description,
            assignedAgentId = assignedAgentId,
            requiresConfirmation = requiresConfirmation,
            acceptanceCriteria = acceptanceCriteria,
        )
        return json.writeValueAsString(created.toView())
    }

    @Tool("Oppdater en oppgave. taskId er UUID. status kan være proposed|blocked|ready; resten settes av delegateSecretaryTask og markSecretaryTaskDone.")
    fun updateSecretaryTask(
        @ToolMemoryId memoryId: String,
        parameters: InvocationParameters,
        @P("Task UUID") taskId: String,
        @P("Valgfri ny status") status: String?,
        @P("Valgfri ny tittel") title: String?,
        @P("Valgfri ny beskrivelse") description: String?,
        @P("assignedAgentId") assignedAgentId: String?,
        @P("delegert brief til worker (smal kontekst)") delegatedBrief: String?,
        @P("requiresConfirmation") requiresConfirmation: Boolean?,
        @P("acceptanceCriteria") acceptanceCriteria: String?,
    ): String {
        val id = UUID.fromString(taskId)
        val st = status?.let { parseStatus(it) }
        val updated = taskService.updateTask(
            taskId = id,
            userId = userId(parameters),
            status = st,
            title = title,
            description = description,
            assignedAgentId = assignedAgentId,
            delegatedBrief = delegatedBrief,
            requiresConfirmation = requiresConfirmation,
            acceptanceCriteria = acceptanceCriteria,
        )
        return json.writeValueAsString(updated.toView())
    }

    @Tool("Sett status ready. Bruk kun som mellomsteg før delegateSecretaryTask i samme tur — ikke la oppgaven bli liggende på ready når brukeren venter på svar.")
    fun markSecretaryTaskReady(
        @ToolMemoryId memoryId: String,
        parameters: InvocationParameters,
        @P("Task UUID") taskId: String,
    ): String =
        updateSecretaryTask(memoryId, parameters, taskId, SecretaryTaskStatus.ready.name, null, null, null, null, null, null)

    @Tool("Sett status blocked og beskriv årsak i beskrivelse ved behov.")
    fun markSecretaryTaskBlocked(
        @ToolMemoryId memoryId: String,
        parameters: InvocationParameters,
        @P("Task UUID") taskId: String,
        @P("Kort hvorfor blokkert") reason: String,
    ): String =
        updateSecretaryTask(memoryId, parameters, taskId, SecretaryTaskStatus.blocked.name, null, reason, null, null, null, null)

    @Tool("Marker oppgave som ferdig manuelt (uten worker).")
    fun markSecretaryTaskDone(
        @ToolMemoryId memoryId: String,
        parameters: InvocationParameters,
        @P("Task UUID") taskId: String,
    ): String {
        val id = UUID.fromString(taskId)
        val t = taskService.markDone(id, userId(parameters))
        return json.writeValueAsString(t.toView())
    }

    @Tool("Delegér oppgaven til valgt worker. Venter kort; returnerer enten status=done med resultSummary, eller status=running med backgrounded=true hvis workeren fortsatt jobber.")
    fun delegateSecretaryTask(
        @ToolMemoryId memoryId: String,
        parameters: InvocationParameters,
        @P("Task UUID") taskId: String,
    ): String {
        val id = UUID.fromString(taskId)
        val ctx = SecretaryInvocationContext.require(parameters)
        val delegated = taskService.delegateTask(id, ctx.userId, ctx)
        val response: ObjectNode = json.valueToTree(delegated.task.toView())
        response.put("backgrounded", delegated.backgrounded)
        return json.writeValueAsString(response)
    }

    @Tool("Hent én oppgave som JSON.")
    fun getSecretaryTask(
        @ToolMemoryId memoryId: String,
        parameters: InvocationParameters,
        @P("Task UUID") taskId: String,
    ): String {
        val id = UUID.fromString(taskId)
        val t = taskService.getTask(id, userId(parameters)) ?: return """{"error":"not found"}"""
        return json.writeValueAsString(t.toView())
    }

    private fun parseStatus(raw: String): SecretaryTaskStatus =
        SecretaryTaskStatus.entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
            ?: throw IllegalArgumentException("Ugyldig status: $raw")
}
