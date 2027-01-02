package no.josefus.abuhint.secretary

import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import dev.langchain4j.agent.tool.P
import dev.langchain4j.agent.tool.Tool
import dev.langchain4j.invocation.InvocationParameters
import org.springframework.stereotype.Component
import java.util.UUID

@Component("secretaryTaskTool")
class SecretaryTaskTool(
    private val taskService: SecretaryTaskService,
) {

    private val json = jacksonObjectMapper()
        .registerModule(JavaTimeModule())
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)

    private fun userId(parameters: InvocationParameters): String =
        SecretaryInvocationContext.require(parameters).userId

    private fun chatId(parameters: InvocationParameters): String =
        SecretaryInvocationContext.require(parameters).chatId

    @Tool("List alle oppgaver for denne samtalen som JSON.")
    fun listSecretaryTasks(parameters: InvocationParameters): String {
        val tasks = taskService.listTasks(chatId(parameters), userId(parameters))
        approveResults(parameters, tasks)
        return json.writeValueAsString(tasks.map { it.toView() })
    }

    @Tool("Oppsummer todo-listen som lesbar tekst for brukeren.")
    fun summarizeSecretaryTaskList(parameters: InvocationParameters): String =
        taskService.summarizeList(chatId(parameters), userId(parameters))

    @Tool("Opprett en ny oppgave. status settes til proposed. assignedAgentId er valgfritt (research|delivery|github|coach|tech).")
    fun createSecretaryTask(
        parameters: InvocationParameters,
        @P("Kort tittel") title: String,
        @P("Beskrivelse") description: String?,
        @P("Hvilken worker som skal utføre når du delegérer") assignedAgentId: String?,
        @P("True hvis endringer krever eksplisitt brukerbekreftelse") requiresConfirmation: Boolean,
        @P("Akseptkriterier / forventet resultat") acceptanceCriteria: String?,
    ): String {
        val created = taskService.createTask(
            userId = userId(parameters),
            clientChatId = chatId(parameters),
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
        return approvedJson(parameters, updated)
    }

    @Tool("Sett status ready. Bruk kun som mellomsteg før delegateSecretaryTask i samme tur — ikke la oppgaven bli liggende på ready når brukeren venter på svar.")
    fun markSecretaryTaskReady(
        parameters: InvocationParameters,
        @P("Task UUID") taskId: String,
    ): String =
        updateSecretaryTask(parameters, taskId, SecretaryTaskStatus.ready.name, null, null, null, null, null, null)

    @Tool("Sett status blocked og beskriv årsak i beskrivelse ved behov.")
    fun markSecretaryTaskBlocked(
        parameters: InvocationParameters,
        @P("Task UUID") taskId: String,
        @P("Kort hvorfor blokkert") reason: String,
    ): String =
        updateSecretaryTask(parameters, taskId, SecretaryTaskStatus.blocked.name, null, reason, null, null, null, null)

    @Tool("Marker oppgave som ferdig manuelt (uten worker).")
    fun markSecretaryTaskDone(
        parameters: InvocationParameters,
        @P("Task UUID") taskId: String,
    ): String {
        val id = UUID.fromString(taskId)
        val t = taskService.markDone(id, userId(parameters))
        return approvedJson(parameters, t)
    }

    @Tool("Delegér oppgaven til valgt worker. Venter kort; returnerer enten status=done med resultSummary, eller status=running med backgrounded=true hvis workeren fortsatt jobber.")
    fun delegateSecretaryTask(
        parameters: InvocationParameters,
        @P("Task UUID") taskId: String,
    ): String {
        val id = UUID.fromString(taskId)
        val ctx = SecretaryInvocationContext.require(parameters)
        val delegated = taskService.delegateTask(id, ctx.userId, ctx)
        approveResults(parameters, listOf(delegated.task))
        val response: ObjectNode = json.valueToTree(delegated.task.toView())
        response.put("backgrounded", delegated.backgrounded)
        return json.writeValueAsString(response)
    }

    @Tool("Hent én oppgave som JSON.")
    fun getSecretaryTask(
        parameters: InvocationParameters,
        @P("Task UUID") taskId: String,
    ): String {
        val id = UUID.fromString(taskId)
        val t = taskService.getTask(id, userId(parameters)) ?: return """{"error":"not found"}"""
        return approvedJson(parameters, t)
    }

    private fun approvedJson(parameters: InvocationParameters, task: SecretaryTaskEntity): String {
        approveResults(parameters, listOf(task))
        return json.writeValueAsString(task.toView())
    }

    // Alle svarene sjekkes i ett kall, så en lang oppgaveliste ikke gir ett kall per oppgave.
    private fun approveResults(parameters: InvocationParameters, tasks: List<SecretaryTaskEntity>) {
        val notes = tasks.filter { it.hasResult() }.map { it.resultNote() }
        if (notes.isNotEmpty()) SecretaryInvocationContext.taskResultCheck(parameters).approve(notes.joinToString("\n\n"))
    }

    private fun parseStatus(raw: String): SecretaryTaskStatus =
        SecretaryTaskStatus.entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
            ?: throw IllegalArgumentException("Ugyldig status: $raw")
}
