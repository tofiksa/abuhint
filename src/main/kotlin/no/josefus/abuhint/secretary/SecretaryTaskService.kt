package no.josefus.abuhint.secretary

import no.josefus.abuhint.agent.AgentRegistry
import no.josefus.abuhint.service.TokenUsageContext
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeoutException

data class DelegationOutcome(
    val task: SecretaryTaskEntity,
    val backgrounded: Boolean = false,
)

/**
 * Livssyklusen til en sekretæroppgave. Alle statusoverganger, claims, transaksjoner,
 * consent-gaten og hendelsene skjer her – da kan ingen kaller glemme en regel eller ta dem i feil rekkefølge.
 */
@Service
class SecretaryTaskService(
    private val taskRepository: SecretaryTaskRepository,
    private val executionRepository: TaskExecutionRepository,
    private val workerExecutionService: WorkerExecutionService,
    private val agentRegistry: AgentRegistry,
    private val eventPublisher: ApplicationEventPublisher,
    private val properties: SecretaryDelegationProperties,
    @param:Qualifier("secretaryWorkerExecutor") private val workerExecutor: Executor,
    platformTransactionManager: PlatformTransactionManager,
) {

    private val log = LoggerFactory.getLogger(SecretaryTaskService::class.java)
    private val transactionTemplate = TransactionTemplate(platformTransactionManager)

    @Transactional(readOnly = true)
    fun listTasks(clientChatId: String, userId: String): List<SecretaryTaskEntity> =
        taskRepository.findAllByChatIdAndUserIdOrderBySortOrderAsc(clientChatId, userId)

    /** Det klienten får når den kobler seg til: alt uavsluttet, men bare det som nylig ble avsluttet. */
    @Transactional(readOnly = true)
    fun snapshot(clientChatId: String, userId: String): SecretaryTaskSnapshot {
        val oldestFinished = Instant.now().minus(FINISHED_TASK_DAYS, ChronoUnit.DAYS)
        val tasks = listTasks(clientChatId, userId)
            .filter { !it.status.isFinished() || it.updatedAt >= oldestFinished }
        return SecretaryTaskSnapshot(tasks = tasks.map { it.toView() })
    }

    @Transactional(readOnly = true)
    fun getTask(taskId: UUID, userId: String): SecretaryTaskEntity? =
        taskRepository.findByIdAndUserId(taskId, userId)

    fun summarizeList(clientChatId: String, userId: String): String {
        val tasks = listTasks(clientChatId, userId)
        if (tasks.isEmpty()) return "Ingen oppgaver i listen."
        return tasks.joinToString("\n") { t ->
            "- [${t.status}] ${t.title} (id=${t.id}, agent=${t.assignedAgentId ?: "-"})"
        }
    }

    @Transactional
    fun createTask(
        userId: String,
        clientChatId: String,
        title: String,
        description: String?,
        assignedAgentId: String?,
        requiresConfirmation: Boolean,
        acceptanceCriteria: String?,
    ): SecretaryTaskEntity {
        val nextOrder = taskRepository.findAllByChatIdOrderBySortOrderAsc(clientChatId).maxOfOrNull { it.sortOrder }?.plus(1) ?: 0
        val entity = SecretaryTaskEntity(
            userId = userId,
            chatId = clientChatId,
            title = title.trim(),
            description = description?.trim(),
            status = SecretaryTaskStatus.proposed,
            assignedAgentId = assignedAgentId?.trim()?.takeIf { it.isNotBlank() },
            delegatedBrief = null,
            resultSummary = null,
            errorMessage = null,
            requiresConfirmation = requiresConfirmation,
            acceptanceCriteria = acceptanceCriteria?.trim(),
            sortOrder = nextOrder,
            listVersion = 0,
        )
        if (assignedAgentId != null) {
            agentRegistry.require(assignedAgentId)
        }
        val saved = taskRepository.save(entity)
        publishTaskEvent("task.created", saved)
        return saved
    }

    @Transactional
    fun updateTask(
        taskId: UUID,
        userId: String,
        status: SecretaryTaskStatus?,
        title: String?,
        description: String?,
        assignedAgentId: String?,
        delegatedBrief: String?,
        requiresConfirmation: Boolean?,
        acceptanceCriteria: String?,
    ): SecretaryTaskEntity {
        require(status == null || status in PLANNING_STATUSES) {
            "Status $status settes av delegeringen, ikke direkte. Lov: ${PLANNING_STATUSES.joinToString("|")}"
        }
        val task = taskRepository.findByIdAndUserId(taskId, userId)
            ?: throw IllegalArgumentException("Task not found or access denied")
        status?.let { task.status = it }
        title?.let { task.title = it.trim() }
        description?.let { task.description = it.trim().takeIf { s -> s.isNotBlank() } }
        assignedAgentId?.let {
            val id = it.trim()
            agentRegistry.require(id)
            task.assignedAgentId = id
        }
        delegatedBrief?.let { task.delegatedBrief = it.trim().takeIf { s -> s.isNotBlank() } }
        requiresConfirmation?.let { task.requiresConfirmation = it }
        acceptanceCriteria?.let { task.acceptanceCriteria = it.trim().takeIf { s -> s.isNotBlank() } }
        task.updatedAt = Instant.now()
        val saved = taskRepository.save(task)
        publishTaskEvent("task.updated", saved)
        return saved
    }

    @Transactional
    fun markDone(taskId: UUID, userId: String): SecretaryTaskEntity {
        val task = taskRepository.findByIdAndUserId(taskId, userId)
            ?: throw IllegalArgumentException("Task not found")
        task.status = SecretaryTaskStatus.done
        task.updatedAt = Instant.now()
        val saved = taskRepository.save(task)
        publishTaskEvent("task.done", saved)
        return saved
    }

    /**
     * Starter workeren og venter kort på svar. Er workeren ikke ferdig innen [SecretaryDelegationProperties.syncWaitMs],
     * fortsetter den i bakgrunnen og sekretæren følger opp når den er ferdig.
     */
    fun delegateTask(taskId: UUID, userId: String, baseContext: TokenUsageContext): DelegationOutcome {
        val task = taskRepository.findByIdAndUserId(taskId, userId)
            ?: throw IllegalArgumentException("Task not found")
        val agentId = task.assignedAgentId
        require(!agentId.isNullOrBlank()) { "assign agent before delegate" }
        agentRegistry.require(agentId)
        // Leses før claimen, som alltid setter status til delegated.
        val confirmedByUser = task.status == SecretaryTaskStatus.waiting_for_confirmation

        val now = Instant.now()
        if (taskRepository.markDelegatedIfIdle(task.id, now) == 0) {
            // Et annet kall eier allerede oppgaven (delegated eller running); ikke start en worker til.
            val current = taskRepository.findByIdAndUserId(taskId, userId) ?: task
            return DelegationOutcome(current, backgrounded = true)
        }
        task.status = SecretaryTaskStatus.delegated
        task.updatedAt = now
        // Objektet ble lest før claimen, og ville ellers lagret det gamle svaret på nytt.
        task.followUpText = null
        task.followUpAt = null
        task.followUpPending = false

        val execution = try {
            startExecution(task, userId, agentId, confirmedByUser)
        } catch (e: Exception) {
            releaseStuckDelegation(task.id, e)
            throw e
        } ?: return DelegationOutcome(reloadTask(task.id))

        val future = launch(task, execution, baseContext)
        return try {
            future.get(properties.syncWaitMs, MILLISECONDS)
            taskRepository.clearFollowUpPending(task.id)
            DelegationOutcome(reloadTask(task.id))
        } catch (_: TimeoutException) {
            // Sekretæren har allerede svart med en kort bekreftelse; la den levere resultatet selv.
            // Asynkront, så oppfølgingens LLM-kall aldri kjører på tidsavbrudd-tråden til CompletableFuture.
            future.whenCompleteAsync(
                { _, _ -> eventPublisher.publishEvent(SecretaryTaskBackgroundCompletedEvent(task.id, baseContext)) },
                workerExecutor,
            )
            DelegationOutcome(reloadTask(task.id), backgrounded = true)
        } catch (e: ExecutionException) {
            taskRepository.clearFollowUpPending(task.id)
            // Står oppgaven fortsatt som running, klarte ikke complete() å lagre feilen – da må kalleren få vite det.
            val fresh = reloadTask(task.id)
            if (fresh.status == SecretaryTaskStatus.running) throw e
            DelegationOutcome(fresh)
        }
    }

    /**
     * Markerer arbeid som var i gang da tjenesten stoppet som feilet, siden workeren ikke lever lenger.
     * Oppgaver som var avsluttet, men ikke hadde fått svaret sitt lagret, får det nå.
     * Brukeren får en fast tekst som oppfølgingssvar, så oppstarten ikke venter på språkmodellen.
     */
    @EventListener(ApplicationReadyEvent::class)
    @Transactional
    fun recoverInterruptedWork() {
        // Millisekunder, som i SecretaryFollowUpService, så klienten får samme presisjon på alle oppfølgingssvar.
        val now = Instant.now().truncatedTo(ChronoUnit.MILLIS)

        val unansweredTasks = taskRepository.findAllByFollowUpPendingTrueAndStatusIn(FINISHED_TASK_STATUSES)
        unansweredTasks.forEach { task ->
            task.followUpText = task.fallbackFollowUpText()
            task.followUpAt = now
            task.followUpPending = false
        }
        taskRepository.saveAll(unansweredTasks)

        val staleTasks = taskRepository.findAllByStatusIn(STALE_TASK_STATUSES)
        staleTasks.forEach { task ->
            task.status = SecretaryTaskStatus.failed
            task.errorMessage = RECOVERY_ERROR_MESSAGE
            task.updatedAt = now
            task.followUpText = RECOVERY_ERROR_MESSAGE
            task.followUpAt = now
            task.followUpPending = false
        }
        taskRepository.saveAll(staleTasks)

        val staleExecutions = executionRepository.findAllByStatus(TaskExecutionStatus.running)
        staleExecutions.forEach { finishExecution(it, result = null, error = RECOVERY_ERROR_MESSAGE) }

        if (unansweredTasks.isNotEmpty()) {
            log.info("Restored follow-up for {} secretary task(s) after service restart", unansweredTasks.size)
        }
        if (staleTasks.isNotEmpty() || staleExecutions.isNotEmpty()) {
            log.info(
                "Marked {} secretary task(s) and {} task execution(s) as failed after service restart",
                staleTasks.size,
                staleExecutions.size,
            )
        }
    }

    /** Returnerer null når consent-gaten stopper oppgaven. Kort transaksjon, så workeren aldri kjører inne i en. */
    private fun startExecution(
        task: SecretaryTaskEntity,
        userId: String,
        agentId: String,
        confirmedByUser: Boolean,
    ): TaskExecutionEntity? =
        transactionTemplate.execute {
            if (needsConfirmation(task) && !confirmedByUser) {
                task.status = SecretaryTaskStatus.waiting_for_confirmation
                task.updatedAt = Instant.now()
                publishTaskEvent("task.needs_confirmation", taskRepository.save(task))
                return@execute null
            }

            val brief = task.delegatedBrief?.trim()?.takeIf { it.isNotBlank() }
                ?: task.description?.trim()?.takeIf { it.isNotBlank() }
                ?: task.title
            val execution = executionRepository.save(
                TaskExecutionEntity(
                    taskId = task.id,
                    agentId = agentId,
                    userId = userId,
                    chatId = task.chatId,
                    brief = brief,
                    status = TaskExecutionStatus.running,
                ),
            )
            task.status = SecretaryTaskStatus.running
            // Settes før agenten starter, så den ikke kan bli ferdig og overskrive feltet samtidig.
            task.followUpPending = true
            task.updatedAt = Instant.now()
            publishTaskEvent("task.running", taskRepository.save(task))
            execution
        }

    /** Oppgaver som endrer eksterne systemer, kan kreve at brukeren bekrefter før workeren starter. */
    private fun needsConfirmation(task: SecretaryTaskEntity): Boolean {
        val descriptor = task.assignedAgentId?.let { agentRegistry.get(it) } ?: return false
        return descriptor.mutatesExternally && task.requiresConfirmation
    }

    private fun launch(
        task: SecretaryTaskEntity,
        execution: TaskExecutionEntity,
        baseContext: TokenUsageContext,
    ): CompletableFuture<String> {
        val workerContext = baseContext.copy(
            taskId = task.id.toString(),
            workerAgent = execution.agentId.uppercase(),
            parentAgent = "SECRETARY",
        )
        return CompletableFuture.supplyAsync(
            {
                check(taskRepository.existsById(task.id)) { "Oppgaven ble slettet før agenten startet" }
                workerExecutionService.run(execution.agentId, task.id, execution.brief, workerContext)
            },
            workerExecutor,
        )
            .orTimeout(properties.workerTimeoutMs, MILLISECONDS)
            .whenComplete { result, error -> complete(task.id, execution.id, result, error) }
    }

    /** En agent i kø starter ikke. En som er i gang, avbrytes ikke, men resultatet forkastes. */
    fun deleteTasks(userId: String) {
        val tasks = taskRepository.findAllByUserId(userId)
        taskRepository.deleteAllOf(userId)
        tasks.forEach { workerExecutionService.forget(it.id) }
    }

    private fun complete(taskId: UUID, executionId: UUID, result: String?, throwable: Throwable?) {
        val error = throwable?.rootCause()
        if (error != null) {
            // Bare feiltypen logges, fordi feilmeldingen fra leverandøren kan gjengi teksten.
            log.error("Delegation failed for task {}: {}", taskId, error.javaClass.simpleName)
        }
        val errorMessage = when (error) {
            null -> null
            is TimeoutException -> "Worker brukte for lang tid"
            else -> error.message ?: "Unknown error"
        }
        try {
            val saved = transactionTemplate.execute {
                // Brukeren kan ha tømt samtalen mens agenten jobbet.
                val task = taskRepository.findById(taskId).orElse(null) ?: return@execute null
                // Et sent svar etter tidsavbrudd skal ikke overskrive at oppgaven allerede feilet.
                if (task.status != SecretaryTaskStatus.running) return@execute null
                if (errorMessage != null) {
                    task.status = SecretaryTaskStatus.failed
                    task.errorMessage = errorMessage
                } else {
                    task.status = SecretaryTaskStatus.done
                    task.resultSummary = checkNotNull(result).trim()
                    task.errorMessage = null
                }
                task.updatedAt = Instant.now()
                val execution = executionRepository.findById(executionId)
                    .orElseThrow { IllegalStateException("Execution not found: $executionId") }
                finishExecution(execution, result, errorMessage)
                taskRepository.save(task)
            }
            // Publiseres etter commit, så lyttere aldri ser en status som rulles tilbake.
            if (saved != null) {
                publishTaskEvent(if (errorMessage != null) "task.failed" else "task.done", saved)
            }
        } catch (e: Exception) {
            log.error("Could not complete delegation for task {}", taskId, e)
            throw e
        }
    }

    /** Hindrer at en oppgave blir stående som `delegated` for alltid (og blokkerer ny delegering) når oppstarten feiler. */
    private fun releaseStuckDelegation(taskId: UUID, error: Exception) {
        val current = taskRepository.findById(taskId).orElse(null) ?: return
        if (current.status != SecretaryTaskStatus.delegated) return
        current.status = SecretaryTaskStatus.failed
        current.errorMessage = error.message ?: "Unknown error"
        current.updatedAt = Instant.now()
        publishTaskEvent("task.failed", taskRepository.save(current))
    }

    private fun finishExecution(execution: TaskExecutionEntity, result: String?, error: String?) {
        val completedAt = Instant.now()
        execution.completedAt = completedAt
        execution.durationMs = completedAt.toEpochMilli() - execution.startedAt.toEpochMilli()
        if (error != null) {
            execution.status = TaskExecutionStatus.failed
            execution.errorMessage = error
        } else {
            execution.status = TaskExecutionStatus.done
            execution.resultSummary = result?.take(4000)
        }
        executionRepository.save(execution)
    }

    private fun publishTaskEvent(type: String, entity: SecretaryTaskEntity) {
        eventPublisher.publishEvent(SecretaryTaskEvent.from(type, entity))
    }

    private fun reloadTask(taskId: UUID): SecretaryTaskEntity =
        taskRepository.findById(taskId)
            .orElseThrow { IllegalArgumentException("Task not found: $taskId") }

    private fun Throwable.rootCause(): Throwable {
        var current = this
        while ((current is ExecutionException || current is CompletionException) && current.cause != null) {
            current = current.cause!!
        }
        return current
    }

    companion object {
        const val RECOVERY_ERROR_MESSAGE = "Avbrutt pga. omstart av tjenesten"

        /** Hvor lenge avsluttede oppgaver er med i øyeblikksbildet. */
        private const val FINISHED_TASK_DAYS = 30L

        /** Statuser sekretæren kan sette selv mens den planlegger. Resten styres av livssyklusen. */
        private val PLANNING_STATUSES = setOf(
            SecretaryTaskStatus.proposed,
            SecretaryTaskStatus.blocked,
            SecretaryTaskStatus.ready,
        )

        private val FINISHED_TASK_STATUSES = SecretaryTaskStatus.entries.filter { it.isFinished() }

        private val STALE_TASK_STATUSES = listOf(
            SecretaryTaskStatus.running,
            SecretaryTaskStatus.delegated,
        )
    }
}
