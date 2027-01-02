package no.josefus.abuhint.secretary

import no.josefus.abuhint.agent.AgentRegistry
import no.josefus.abuhint.repository.DeliveryWorkerAssistant
import no.josefus.abuhint.repository.GithubWorkerAssistant
import no.josefus.abuhint.repository.LangChain4jAssistant
import no.josefus.abuhint.repository.ResearchWorkerAssistant
import no.josefus.abuhint.repository.TechAdvisorAssistant
import no.josefus.abuhint.service.TokenUsageContext
import no.josefus.abuhint.service.withTokenUsageContext
import org.springframework.stereotype.Service
import java.time.LocalDateTime
import java.util.UUID

@Service
class WorkerExecutionService(
    private val researchWorker: ResearchWorkerAssistant,
    private val deliveryWorker: DeliveryWorkerAssistant,
    private val githubWorker: GithubWorkerAssistant,
    private val coachWorker: LangChain4jAssistant,
    private val techWorker: TechAdvisorAssistant,
) {
    /** Kjører briefen hos riktig worker. [context] er allerede merket med oppgave og worker. */
    fun run(agentId: String, taskId: UUID, brief: String, context: TokenUsageContext): String {
        val memoryId = SecretaryChatIds.workerMemoryId(taskId.toString())
        val uuid = UUID.randomUUID().toString()
        val dateTime = LocalDateTime.now().toString()
        return withTokenUsageContext(context) {
            when (agentId) {
                AgentRegistry.IDs.RESEARCH -> researchWorker.executeBrief(memoryId, brief, uuid, dateTime)
                AgentRegistry.IDs.DELIVERY -> deliveryWorker.executeBrief(memoryId, brief, uuid, dateTime)
                AgentRegistry.IDs.GITHUB -> githubWorker.executeBrief(memoryId, brief, uuid, dateTime)
                AgentRegistry.IDs.COACH -> coachWorker.chat(memoryId, brief, uuid, dateTime)
                AgentRegistry.IDs.TECH -> techWorker.chat(memoryId, brief, uuid, dateTime, recap = "")
                else -> throw IllegalArgumentException("Unhandled agent: $agentId")
            }
        }
    }

    /** Sletter det agentene husker fra oppgaven. */
    fun forget(taskId: UUID) {
        val memoryId = SecretaryChatIds.workerMemoryId(taskId.toString())
        listOf(researchWorker, deliveryWorker, githubWorker, coachWorker, techWorker)
            .forEach { it.evictChatMemory(memoryId) }
    }
}
