package no.josefus.abuhint.secretary

import no.josefus.abuhint.agent.AgentRegistry
import no.josefus.abuhint.familie.FamilieChatService
import no.josefus.abuhint.repository.DeliveryWorkerAssistant
import no.josefus.abuhint.repository.GithubWorkerAssistant
import no.josefus.abuhint.repository.LangChain4jAssistant
import no.josefus.abuhint.repository.ResearchWorkerAssistant
import no.josefus.abuhint.repository.TechAdvisorAssistant
import no.josefus.abuhint.service.ChatIdContextHolder
import no.josefus.abuhint.service.TokenUsageContext
import no.josefus.abuhint.service.TokenUsageContextHolder
import org.springframework.beans.factory.annotation.Autowired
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
    private val familieChatService: FamilieChatService,
    @Autowired(required = false) private val delegatedAgentRunners: List<DelegatedAgentRunner>?,
) {
    /** Kjører briefen hos riktig worker. [context] er allerede merket med oppgave og worker. */
    fun run(agentId: String, taskId: UUID, brief: String, userId: String, context: TokenUsageContext): String {
        for (runner in delegatedAgentRunners.orEmpty()) {
            runner.tryRun(agentId, taskId.toString(), brief, context)?.let { return it }
        }
        if (agentId == AgentRegistry.IDs.CALENDAR) {
            return runCalendarWorker(SecretaryChatIds.familieWorkerMemoryId(taskId.toString()), brief, userId, context)
        }
        val memoryId = SecretaryChatIds.workerMemoryId(taskId.toString())
        val uuid = UUID.randomUUID().toString()
        val dateTime = LocalDateTime.now().toString()
        return withWorkerThreadLocals(memoryId, context) {
            when (agentId) {
                AgentRegistry.IDs.RESEARCH -> researchWorker.executeBrief(memoryId, brief, uuid, dateTime)
                AgentRegistry.IDs.DELIVERY -> deliveryWorker.executeBrief(memoryId, brief, uuid, dateTime)
                AgentRegistry.IDs.GITHUB -> githubWorker.executeBrief(memoryId, brief, uuid, dateTime)
                AgentRegistry.IDs.COACH -> coachWorker.chat(memoryId, brief, uuid, dateTime)
                AgentRegistry.IDs.TECH -> techWorker.chat(memoryId, brief, uuid, dateTime)
                else -> throw IllegalArgumentException("Unhandled agent: $agentId")
            }
        }
    }

    private fun runCalendarWorker(
        workerMemoryId: String,
        brief: String,
        userId: String,
        context: TokenUsageContext,
    ): String =
        withRestoredThreadLocalsAfter {
            familieChatService.processChat(
                chatId = workerMemoryId,
                userMessage = brief,
                userId = userId,
                metadata = null,
                usageContext = context,
            )
        }

    /**
     * Ensures secretary (or caller) ChatId/token usage survives nested worker calls LangChain clears.
     */
    private fun <T> withWorkerThreadLocals(workerMemoryId: String, workerCtx: TokenUsageContext, block: () -> T): T {
        val prevChat = ChatIdContextHolder.get()
        val prevUsage = TokenUsageContextHolder.get()
        try {
            ChatIdContextHolder.set(workerMemoryId)
            TokenUsageContextHolder.set(workerCtx)
            return block()
        } finally {
            restore(prevChat, prevUsage)
        }
    }

    /**
     * [FamilieChatService.processChat] clears ThreadLocals internally; restore callers’ values afterwards.
     */
    private fun <T> withRestoredThreadLocalsAfter(block: () -> T): T {
        val prevChat = ChatIdContextHolder.get()
        val prevUsage = TokenUsageContextHolder.get()
        return try {
            block()
        } finally {
            restore(prevChat, prevUsage)
        }
    }

    private fun restore(prevChat: String?, prevUsage: TokenUsageContext?) {
        if (prevChat != null) {
            ChatIdContextHolder.set(prevChat)
        } else {
            ChatIdContextHolder.clear()
        }
        if (prevUsage != null) {
            TokenUsageContextHolder.set(prevUsage)
        } else {
            TokenUsageContextHolder.clear()
        }
    }
}
