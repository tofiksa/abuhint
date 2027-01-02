package no.josefus.abuhint.secretary

import no.josefus.abuhint.agent.AgentRegistry
import no.josefus.abuhint.service.TokenUsageContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argThat
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.context.ApplicationEventPublisher
import org.springframework.test.context.TestPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tester livssyklusen gjennom interfacet til [SecretaryTaskService] mot en ekte H2-database.
 * Bare workeren og sekretæren er mocket, siden de kaller eksterne LLM-er.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = [
    "spring.datasource.url=jdbc:h2:mem:secretary_task_service_test;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;INIT=CREATE DOMAIN IF NOT EXISTS TIMESTAMPTZ AS TIMESTAMP WITH TIME ZONE",
    "spring.datasource.username=sa", "spring.datasource.password=", "spring.datasource.driver-class-name=org.h2.Driver",
])
// Ingen testtransaksjon: workeren kjører på egne tråder og må se det som er committet.
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@ExtendWith(OutputCaptureExtension::class)
class SecretaryTaskServiceTest {

    @Autowired lateinit var taskRepository: SecretaryTaskRepository
    @Autowired lateinit var executionRepository: TaskExecutionRepository
    @Autowired lateinit var transactionManager: PlatformTransactionManager

    private val worker = mock<WorkerExecutionService>()
    private val events = CopyOnWriteArrayList<Any>()
    private val secretaryChatService = mock<SecretaryChatService> {
        on { answerTaskResult(any(), any()) } doReturn "Svar fra sekretæren"
    }
    private val eventPublisher: ApplicationEventPublisher = ApplicationEventPublisher { event ->
        events.add(event)
        if (event is SecretaryTaskBackgroundCompletedEvent && !stoppedBeforeFollowUp) followUpService.on(event)
    }
    private var stoppedBeforeFollowUp = false
    // Lazy fordi oppfølgingstjenesten og eventPublisher trenger hverandre.
    private val followUpService: SecretaryFollowUpService by lazy {
        SecretaryFollowUpService(secretaryChatService, taskRepository, eventPublisher)
    }
    private val executors = mutableListOf<ExecutorService>()

    @AfterEach
    fun cleanup() {
        executors.forEach { it.shutdownNow() }
        executionRepository.deleteAll()
        taskRepository.deleteAll()
    }

    @Test
    fun `createTask persists with proposed status`() {
        val saved = service().createTask(
            userId = "u1",
            clientChatId = "chat-a",
            title = "Hello",
            description = "d",
            assignedAgentId = AgentRegistry.IDs.RESEARCH,
            requiresConfirmation = false,
            acceptanceCriteria = null,
        )

        val stored = taskRepository.findById(saved.id).orElseThrow()
        assertEquals(SecretaryTaskStatus.proposed, stored.status)
        assertEquals(AgentRegistry.IDs.RESEARCH, stored.assignedAgentId)
        assertEquals("chat-a", stored.chatId)
        assertEquals(listOf("task.created"), taskEventTypes())
    }

    @Test
    fun `sekretæren har ingen kalenderagent å delegere til`() {
        assertThrows<IllegalArgumentException> {
            service().createTask(
                userId = "u1",
                clientChatId = "chat-a",
                title = "Legg inn tannlege",
                description = null,
                assignedAgentId = "calendar",
                requiresConfirmation = false,
                acceptanceCriteria = null,
            )
        }
        // Oppgaver som ble tildelt kalenderagenten før den ble fjernet, skal heller ikke kunne startes.
        val oldTask = saveTask(assignedAgentId = "calendar")
        assertThrows<IllegalArgumentException> { service().delegateTask(oldTask.id, "u1", baseContext()) }

        verifyNoInteractions(worker)
    }

    @Test
    fun `fast worker returns done with result without backgrounding`() {
        val task = saveTask()
        whenever(worker.run(any(), any(), any(), any())).thenReturn("result text")

        val outcome = service().delegateTask(task.id, "u1", baseContext())

        verify(worker).run(
            AgentRegistry.IDs.RESEARCH,
            task.id,
            "Finn tre kilder",
            baseContext().copy(taskId = task.id.toString(), workerAgent = "RESEARCH", parentAgent = "SECRETARY"),
        )
        assertFalse(outcome.backgrounded)
        assertEquals(SecretaryTaskStatus.done, outcome.task.status)
        assertEquals("result text", outcome.task.resultSummary)
        val execution = executionRepository.findAllByTaskIdOrderByStartedAtDesc(task.id).single()
        assertEquals(TaskExecutionStatus.done, execution.status)
        assertEquals(listOf("task.running", "task.done"), taskEventTypes())
        assertTrue(events.none { it is SecretaryTaskBackgroundCompletedEvent })
    }

    @Test
    fun `slow worker returns running then publishes done when completed`() {
        val task = saveTask()
        val workerStarted = CountDownLatch(1)
        val releaseWorker = CountDownLatch(1)
        whenever(worker.run(any(), any(), any(), any())).thenAnswer {
            workerStarted.countDown()
            assertTrue(releaseWorker.await(1, TimeUnit.SECONDS))
            "slow result"
        }
        val service = service(SecretaryDelegationProperties(syncWaitMs = 10, workerTimeoutMs = 1_000), asyncExecutor())

        val outcome = service.delegateTask(task.id, "u1", baseContext())

        assertTrue(workerStarted.await(1, TimeUnit.SECONDS))
        assertTrue(outcome.backgrounded)
        assertEquals(SecretaryTaskStatus.running, outcome.task.status)

        releaseWorker.countDown()
        awaitEvent { it is SecretaryTaskBackgroundCompletedEvent && it.taskId == task.id }
        val stored = taskRepository.findById(task.id).orElseThrow()
        assertEquals(SecretaryTaskStatus.done, stored.status)
        assertEquals("slow result", stored.resultSummary)
        assertEquals(listOf("task.running", "task.done"), taskEventTypes())
    }

    @Test
    fun `ferdig oppgave får oppfølgingssvar i øyeblikksbildet`() {
        val task = saveTask()

        val message = delegateInBackground(task) { "Sol og 12 grader" }

        verify(secretaryChatService).answerTaskResult(argThat { userId == "u1" }, argThat { invoke()!!.contains("Sol og 12 grader") })
        assertEquals("Svar fra sekretæren", message.text)
        assertEquals(listOf(task.id.toString(), "c1", "u1"), listOf(message.taskId, message.chatId, message.userId))
        val view = snapshotTask()
        assertEquals("Svar fra sekretæren", view.followUpText)
        assertEquals(message.at, view.followUpAt)
        assertEquals(message.at.truncatedTo(ChronoUnit.MILLIS), message.at)
        assertEquals("done", view.status)
    }

    @Test
    fun `feilet oppgave får oppfølgingssvar i øyeblikksbildet`() {
        val task = saveTask()

        delegateInBackground(task) { error("Fant ingen kilder") }

        verify(secretaryChatService).answerTaskResult(argThat { userId == "u1" }, argThat { invoke()!!.contains("Fant ingen kilder") })
        assertEquals("Svar fra sekretæren", snapshotTask().followUpText)
    }

    @Test
    fun `oppfølgingssvaret er lagret før det sendes`() {
        val task = saveTask()
        val storedWhenSent = CopyOnWriteArrayList<String?>()
        val publisher = ApplicationEventPublisher { storedWhenSent.add(snapshotTask().followUpText) }
        task.status = SecretaryTaskStatus.done
        taskRepository.save(task)

        SecretaryFollowUpService(secretaryChatService, taskRepository, publisher)
            .on(SecretaryTaskBackgroundCompletedEvent(task.id, baseContext()))

        assertEquals(listOf<String?>("Svar fra sekretæren"), storedWhenSent)
    }

    @Test
    fun `ferdig oppgave får resultatet som oppfølgingssvar når språkmodellen svikter`() {
        whenever(secretaryChatService.answerTaskResult(any(), any())).thenThrow(IllegalStateException("LLM nede"))

        delegateInBackground(saveTask()) { "Sol og 12 grader" }

        assertEquals("Sol og 12 grader", snapshotTask().followUpText)
    }

    @Test
    fun `feilet oppgave får fast oppfølgingssvar når språkmodellen svikter`() {
        whenever(secretaryChatService.answerTaskResult(any(), any())).thenThrow(IllegalStateException("LLM nede"))

        delegateInBackground(saveTask()) { error("Fant ingen kilder") }

        assertEquals("Jeg fikk dessverre ikke svar på «Research». Vil du at jeg prøver igjen?", snapshotTask().followUpText)
    }

    @Test
    fun `ferdig oppgave får resultatet som oppfølgingssvar når språkmodellen svarer tomt`() {
        whenever(secretaryChatService.answerTaskResult(any(), any())).thenReturn(" ")

        val message = delegateInBackground(saveTask()) { "Sol og 12 grader" }

        assertEquals("Sol og 12 grader", message.text)
        assertEquals("Sol og 12 grader", snapshotTask().followUpText)
    }

    @Test
    fun `svar om et gammelt forsøk lagres ikke når et nytt er ferdig`() {
        val task = saveTask()
        val results = ArrayDeque(listOf({ error("Fant ingen kilder") }, { "Tre kilder" }))
        whenever(secretaryChatService.answerTaskResult(any(), any())).thenAnswer {
            // Brukeren ber om et nytt forsøk mens sekretæren formulerer svaret om det forrige.
            service().delegateTask(task.id, "u1", baseContext())
            "Det feilet"
        }

        val message = delegateInBackground(task) { results.removeFirst()() }

        assertEquals("Det feilet", message.text)
        val view = snapshotTask()
        assertEquals("done", view.status)
        assertNull(view.followUpText)
    }

    @Test
    fun `nytt forsøk erstatter det forrige oppfølgingssvaret`() {
        val task = saveTask()
        whenever(secretaryChatService.answerTaskResult(any(), any())).thenReturn("Det feilet", "Nå gikk det")
        delegateInBackground(task) { error("Fant ingen kilder") }

        val second = delegateInBackground(task) { "Tre kilder" }

        val view = snapshotTask()
        assertEquals("Nå gikk det", view.followUpText)
        assertEquals(second.at, view.followUpAt)
    }

    @Test
    fun `tømming sletter brukerens oppgaver og lar andres stå`() {
        val finished = saveTask()
        whenever(worker.run(any(), any(), any(), any())).thenReturn("Tre kilder")
        service().delegateTask(finished.id, "u1", baseContext())
        val otherUsersTask = service().createTask("u2", "c2", "Vær", null, AgentRegistry.IDs.RESEARCH, false, null)

        service().deleteTasks("u1")

        assertEquals(listOf(otherUsersTask.id), taskRepository.findAll().map { it.id })
        assertTrue(executionRepository.findAll().isEmpty())
        verify(worker).forget(finished.id)
    }

    @Test
    fun `oppgave som tømmes mens agenten jobber, gir ikke oppfølgingssvar`() {
        val task = saveTask()
        whenever(worker.run(any(), any(), any(), any())).thenAnswer {
            service().deleteTasks("u1")
            "Tre kilder"
        }

        assertThrows<IllegalArgumentException> { service().delegateTask(task.id, "u1", baseContext()) }

        assertEquals(listOf("task.running"), taskEventTypes())
        verifyNoInteractions(secretaryChatService)
    }

    @Test
    fun `agenten starter ikke når oppgaven tømmes mens den står i kø`() {
        val task = saveTask()
        val busyExecutor = Executor { queuedWork ->
            service().deleteTasks("u1")
            queuedWork.run()
        }

        assertThrows<IllegalArgumentException> {
            service(executor = busyExecutor).delegateTask(task.id, "u1", baseContext())
        }

        verify(worker, never()).run(any(), any(), any(), any())
    }

    @Test
    fun `oppgave som tømmes mens sekretæren svarer, gir ikke oppfølgingssvar`() {
        val task = saveTask(status = SecretaryTaskStatus.done)
        whenever(secretaryChatService.answerTaskResult(any(), any())).thenAnswer {
            service().deleteTasks("u1")
            "Svar fra sekretæren"
        }

        followUpService.on(SecretaryTaskBackgroundCompletedEvent(task.id, baseContext()))

        assertTrue(events.isEmpty())
    }

    @Test
    fun `oppgave som tømmes mens svaret venter på tur, når ikke sekretæren`() {
        val task = saveTask(status = SecretaryTaskStatus.done)
        whenever(secretaryChatService.answerTaskResult(any(), any())).thenAnswer { call ->
            service().deleteTasks("u1")
            call.getArgument<() -> String?>(1)()
        }

        followUpService.on(SecretaryTaskBackgroundCompletedEvent(task.id, baseContext()))

        assertTrue(events.isEmpty())
    }

    @Test
    fun `oppgave som blir ferdig før chat-svaret, har ikke oppfølgingssvar`() {
        // Også når et tidligere forsøk fikk et: det gamle svaret gjelder ikke lenger.
        val task = saveTask()
        delegateInBackground(task) { error("Fant ingen kilder") }
        whenever(worker.run(any(), any(), any(), any())).thenReturn("Tre kilder")

        service().delegateTask(task.id, "u1", baseContext())

        val view = snapshotTask()
        assertEquals("done", view.status)
        assertNull(view.followUpText)
        assertNull(view.followUpAt)
    }

    @Test
    fun `andre brukere ser ikke oppfølgingssvaret`() {
        delegateInBackground(saveTask()) { "Sol og 12 grader" }

        assertTrue(service().snapshot("c1", "u2").tasks.isEmpty())
    }

    @Test
    fun `worker timeout fails task and late result does not overwrite failure`() {
        val task = saveTask()
        val releaseWorker = CountDownLatch(1)
        whenever(worker.run(any(), any(), any(), any())).thenAnswer {
            releaseWorker.await(1, TimeUnit.SECONDS)
            "late result"
        }
        val service = service(SecretaryDelegationProperties(syncWaitMs = 5, workerTimeoutMs = 30), asyncExecutor())

        val outcome = service.delegateTask(task.id, "u1", baseContext())

        assertTrue(outcome.backgrounded)
        awaitEvent { it is SecretaryTaskEvent && it.type == "task.failed" }
        releaseWorker.countDown()
        awaitEvent { it is SecretaryTaskBackgroundCompletedEvent }
        Thread.sleep(50)
        val stored = taskRepository.findById(task.id).orElseThrow()
        assertEquals(SecretaryTaskStatus.failed, stored.status)
        assertEquals("Worker brukte for lang tid", stored.errorMessage)
        assertNull(stored.resultSummary)
        assertEquals(listOf("task.running", "task.failed"), taskEventTypes())
    }

    @Test
    fun `feilmeldingen fra agenten logges ikke`(output: CapturedOutput) {
        whenever(worker.run(any(), any(), any(), any())).thenThrow(IllegalStateException("gjengitt melding"))

        service().delegateTask(saveTask().id, "u1", baseContext())

        assertTrue(output.all.contains("IllegalStateException"))
        assertFalse(output.all.contains("gjengitt melding"))
    }

    @Test
    fun `delegation publishes failed event with error message on worker exception`() {
        val task = saveTask()
        whenever(worker.run(any(), any(), any(), any())).thenThrow(IllegalStateException("worker exploded"))

        val outcome = service().delegateTask(task.id, "u1", baseContext())

        assertEquals(SecretaryTaskStatus.failed, outcome.task.status)
        val failed = events.filterIsInstance<SecretaryTaskEvent>().last()
        assertEquals("task.failed", failed.type)
        assertEquals("worker exploded", failed.errorMessage)
        assertEquals(TaskExecutionStatus.failed, executionRepository.findAllByTaskIdOrderByStartedAtDesc(task.id).single().status)
    }

    @Test
    fun `delegateTask does not launch another worker when task is already claimed`() {
        val task = saveTask(status = SecretaryTaskStatus.running)

        val outcome = service().delegateTask(task.id, "u1", baseContext())

        assertTrue(outcome.backgrounded)
        assertEquals(SecretaryTaskStatus.running, outcome.task.status)
        verify(worker, times(0)).run(any(), any(), any(), any())
        assertTrue(events.isEmpty())
    }

    @Test
    fun `concurrent delegateTask calls start only one worker`() {
        val task = saveTask()
        val releaseWorker = CountDownLatch(1)
        whenever(worker.run(any(), any(), any(), any())).thenAnswer {
            releaseWorker.await(1, TimeUnit.SECONDS)
            "result"
        }
        val service = service(SecretaryDelegationProperties(syncWaitMs = 5, workerTimeoutMs = 1_000), asyncExecutor())
        val callers = asyncExecutor(2)
        val start = CountDownLatch(1)

        val results = List(2) {
            callers.submit<DelegationOutcome> {
                start.await()
                service.delegateTask(task.id, "u1", baseContext())
            }
        }
        start.countDown()
        results.forEach { it.get(2, TimeUnit.SECONDS) }
        releaseWorker.countDown()
        awaitEvent { it is SecretaryTaskEvent && it.type == "task.done" }

        verify(worker, times(1)).run(any(), any(), any(), any())
        assertEquals(1, executionRepository.findAllByTaskIdOrderByStartedAtDesc(task.id).size)
    }

    @Test
    fun `delegateTask releases claim as failed when delegation throws early`() {
        val task = saveTask()

        assertThrows<IllegalStateException> {
            service(transactionManager = FailingTransactionManager).delegateTask(task.id, "u1", baseContext())
        }

        val stored = taskRepository.findById(task.id).orElseThrow()
        assertEquals(SecretaryTaskStatus.failed, stored.status)
        assertEquals("boom", stored.errorMessage)
        verify(worker, times(0)).run(any(), any(), anyOrNull(), any())
    }

    @Test
    fun `task requiring confirmation waits for the user on first delegation`() {
        val task = saveTask(assignedAgentId = AgentRegistry.IDs.DELIVERY, requiresConfirmation = true)

        val outcome = service().delegateTask(task.id, "u1", baseContext())

        assertEquals(SecretaryTaskStatus.waiting_for_confirmation, outcome.task.status)
        assertEquals(SecretaryTaskStatus.waiting_for_confirmation, taskRepository.findById(task.id).orElseThrow().status)
        assertEquals(listOf("task.needs_confirmation"), taskEventTypes())
        verify(worker, times(0)).run(any(), any(), any(), any())
    }

    @Test
    fun `confirmed task runs when delegated again`() {
        // Roadmapen: et nytt delegateSecretaryTask-kall etter brukerens ja er bekreftelsen.
        val task = saveTask(
            status = SecretaryTaskStatus.waiting_for_confirmation,
            assignedAgentId = AgentRegistry.IDs.DELIVERY,
            requiresConfirmation = true,
        )
        whenever(worker.run(any(), any(), any(), any())).thenReturn("levert")

        val outcome = service().delegateTask(task.id, "u1", baseContext())

        assertEquals(SecretaryTaskStatus.done, outcome.task.status)
        assertEquals(listOf("task.running", "task.done"), taskEventTypes())
    }

    @Test
    fun `updateTask refuses statuses that only the lifecycle may set`() {
        // Ellers kunne modellen hoppe over claimen eller late som brukeren har bekreftet.
        val task = saveTask()
        val lifecycleStatuses = listOf(
            SecretaryTaskStatus.delegated,
            SecretaryTaskStatus.waiting_for_confirmation,
            SecretaryTaskStatus.running,
            SecretaryTaskStatus.done,
            SecretaryTaskStatus.failed,
        )

        lifecycleStatuses.forEach { status ->
            assertThrows<IllegalArgumentException> {
                service().updateTask(task.id, "u1", status, null, null, null, null, null, null)
            }
        }

        assertEquals(SecretaryTaskStatus.ready, taskRepository.findById(task.id).orElseThrow().status)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `updateTask lets the secretary plan with proposed, blocked and ready`() {
        val task = saveTask()

        listOf(SecretaryTaskStatus.blocked, SecretaryTaskStatus.proposed, SecretaryTaskStatus.ready).forEach { status ->
            assertEquals(status, service().updateTask(task.id, "u1", status, null, null, null, null, null, null).status)
        }
    }

    @Test
    fun `application ready recovery marks running task and execution failed`() {
        val task = saveTask(status = SecretaryTaskStatus.running)
        val execution = executionRepository.save(
            TaskExecutionEntity(
                taskId = task.id,
                agentId = AgentRegistry.IDs.RESEARCH,
                userId = "u1",
                chatId = "c1",
                brief = "Research",
                startedAt = Instant.now().minusSeconds(1),
            ),
        )

        service().recoverInterruptedWork()

        val recoveredTask = taskRepository.findById(task.id).orElseThrow()
        assertEquals(SecretaryTaskStatus.failed, recoveredTask.status)
        assertEquals(SecretaryTaskService.RECOVERY_ERROR_MESSAGE, recoveredTask.errorMessage)
        val recoveredExecution = executionRepository.findById(execution.id).orElseThrow()
        assertEquals(TaskExecutionStatus.failed, recoveredExecution.status)
        assertEquals(SecretaryTaskService.RECOVERY_ERROR_MESSAGE, recoveredExecution.errorMessage)
        assertTrue(checkNotNull(recoveredExecution.durationMs) >= 0)
    }

    @Test
    fun `oppgaver avbrutt av omstart får beskjed i øyeblikksbildet`() {
        saveTask(status = SecretaryTaskStatus.running)
        saveTask(status = SecretaryTaskStatus.delegated)

        service().recoverInterruptedWork()

        val tasks = service().snapshot("c1", "u1").tasks
        assertEquals(2, tasks.size)
        tasks.forEach { task ->
            assertEquals("Avbrutt pga. omstart av tjenesten", task.followUpText)
            val at = checkNotNull(task.followUpAt)
            assertEquals(at.truncatedTo(ChronoUnit.MILLIS), at)
        }
        verifyNoInteractions(secretaryChatService)
    }

    @Test
    fun `oppgaver som ikke var i gang, er uendret etter omstart`() {
        saveTask(status = SecretaryTaskStatus.ready)
        delegateInBackground(saveTask()) { "Sol og 12 grader" }
        val before = service().snapshot("c1", "u1")

        service().recoverInterruptedWork()

        assertEquals(before, service().snapshot("c1", "u1"))
    }

    @Test
    fun `ferdig oppgave får resultatet etter omstart når tjenesten stoppet før svaret var lagret`() {
        finishWithoutFollowUp { "Sol og 12 grader" }

        service().recoverInterruptedWork()

        val view = snapshotTask()
        assertEquals("done", view.status)
        assertEquals("Sol og 12 grader", view.followUpText)
        val at = checkNotNull(view.followUpAt)
        assertEquals(at.truncatedTo(ChronoUnit.MILLIS), at)
        verifyNoInteractions(secretaryChatService)
        // Neste omstart skal ikke gi det samme svaret et nytt tidspunkt.
        service().recoverInterruptedWork()
        assertEquals(view, snapshotTask())
    }

    @Test
    fun `feilet oppgave får fast tekst etter omstart når tjenesten stoppet før svaret var lagret`() {
        finishWithoutFollowUp { error("Fant ingen kilder") }

        service().recoverInterruptedWork()

        assertEquals("Jeg fikk dessverre ikke svar på «Research». Vil du at jeg prøver igjen?", snapshotTask().followUpText)
        verifyNoInteractions(secretaryChatService)
    }

    @Test
    fun `oppgave som ble ferdig før chat-svaret, får ikke oppfølgingssvar etter omstart`() {
        whenever(worker.run(any(), any(), any(), any())).thenReturn("Tre kilder")
        service().delegateTask(saveTask().id, "u1", baseContext())

        service().recoverInterruptedWork()

        assertNull(snapshotTask().followUpText)
    }

    @Test
    fun `svaret sendes selv om lagringen feiler, og lagres ved neste omstart`() {
        val task = finishWithoutFollowUp { "Sol og 12 grader" }
        val failingRepository = object : SecretaryTaskRepository by taskRepository {
            override fun saveFollowUp(id: UUID, text: String, at: Instant, finishedAt: Instant) = error("Databasen er nede")
        }

        SecretaryFollowUpService(secretaryChatService, failingRepository, eventPublisher)
            .on(SecretaryTaskBackgroundCompletedEvent(task.id, baseContext()))

        assertEquals("Svar fra sekretæren", events.filterIsInstance<SecretaryAssistantMessageEvent>().single().text)
        service().recoverInterruptedWork()
        assertEquals("Sol og 12 grader", snapshotTask().followUpText)
    }

    @Test
    fun `øyeblikksbildet har avsluttede oppgaver fra de siste 30 dagene`() {
        val recent = listOf(SecretaryTaskStatus.done, SecretaryTaskStatus.failed)
            .map { saveTask(status = it, updatedAt = daysAgo(29)) }
        val old = listOf(SecretaryTaskStatus.done, SecretaryTaskStatus.failed)
            .map { saveTask(status = it, updatedAt = daysAgo(31)) }

        assertEquals(recent.map { it.id.toString() }.toSet(), snapshotIds())
        // Sekretæren selv ser fortsatt alt.
        assertEquals((recent + old).map { it.id }.toSet(), service().listTasks("c1", "u1").map { it.id }.toSet())
    }

    @Test
    fun `øyeblikksbildet har uavsluttede oppgaver uansett alder`() {
        val unfinished = (SecretaryTaskStatus.entries - SecretaryTaskStatus.done - SecretaryTaskStatus.failed)
            .map { saveTask(status = it, updatedAt = daysAgo(365)) }

        assertEquals(unfinished.map { it.id.toString() }.toSet(), snapshotIds())
    }

    private fun delegateInBackground(task: SecretaryTaskEntity, work: () -> String): SecretaryAssistantMessageEvent {
        runInBackground(task, work)
        awaitEvent { it is SecretaryAssistantMessageEvent }
        return events.filterIsInstance<SecretaryAssistantMessageEvent>().single()
    }

    /** Som når tjenesten stopper etter at oppgaven er ferdig, men før svaret er lagret. */
    private fun finishWithoutFollowUp(work: () -> String): SecretaryTaskEntity {
        stoppedBeforeFollowUp = true
        val task = saveTask()
        runInBackground(task, work)
        awaitEvent { it is SecretaryTaskBackgroundCompletedEvent }
        return task
    }

    /** Holder agenten igjen til delegeringen har gått i bakgrunnen. */
    private fun runInBackground(task: SecretaryTaskEntity, work: () -> String) {
        events.clear()
        val releaseWorker = CountDownLatch(1)
        doAnswer {
            releaseWorker.await(1, TimeUnit.SECONDS)
            work()
        }.whenever(worker).run(any(), any(), any(), any())
        val service = service(SecretaryDelegationProperties(syncWaitMs = 5, workerTimeoutMs = 5_000), asyncExecutor())

        assertTrue(service.delegateTask(task.id, "u1", baseContext()).backgrounded)
        releaseWorker.countDown()
    }

    private fun snapshotTask(): SecretaryTaskView = service().snapshot("c1", "u1").tasks.single()

    private fun snapshotIds(): Set<String> = service().snapshot("c1", "u1").tasks.map { it.id }.toSet()

    private fun daysAgo(days: Long): Instant = Instant.now().minus(days, ChronoUnit.DAYS)

    private fun saveTask(
        status: SecretaryTaskStatus = SecretaryTaskStatus.ready,
        assignedAgentId: String = AgentRegistry.IDs.RESEARCH,
        requiresConfirmation: Boolean = false,
        updatedAt: Instant = Instant.now(),
    ): SecretaryTaskEntity = taskRepository.save(
        SecretaryTaskEntity(
            id = UUID.randomUUID(),
            userId = "u1",
            chatId = "c1",
            title = "Research",
            description = null,
            status = status,
            assignedAgentId = assignedAgentId,
            delegatedBrief = "Finn tre kilder",
            resultSummary = null,
            errorMessage = null,
            requiresConfirmation = requiresConfirmation,
            acceptanceCriteria = null,
            updatedAt = updatedAt,
        ),
    )

    private fun taskEventTypes(): List<String> = events.filterIsInstance<SecretaryTaskEvent>().map { it.type }

    private fun awaitEvent(matches: (Any) -> Boolean) {
        val deadline = System.currentTimeMillis() + 2_000
        while (events.none(matches)) {
            check(System.currentTimeMillis() < deadline) { "Event not published; got $events" }
            Thread.sleep(5)
        }
    }

    private fun baseContext() = TokenUsageContext(
        userId = "u1",
        chatId = "c1",
        assistant = "SECRETARY",
        clientPlatform = "test",
    )

    private fun service(
        properties: SecretaryDelegationProperties = SecretaryDelegationProperties(),
        executor: Executor = Executor { it.run() },
        transactionManager: PlatformTransactionManager = this.transactionManager,
    ) = SecretaryTaskService(
        taskRepository,
        executionRepository,
        worker,
        AgentRegistry(),
        eventPublisher,
        properties,
        executor,
        transactionManager,
    )

    private fun asyncExecutor(threads: Int = 1): ExecutorService =
        Executors.newFixedThreadPool(threads).also(executors::add)

    /** Simulerer at databasen feiler når delegeringen skal starte. */
    private object FailingTransactionManager : PlatformTransactionManager {
        override fun getTransaction(definition: TransactionDefinition?): TransactionStatus =
            throw IllegalStateException("boom")

        override fun commit(status: TransactionStatus) {}

        override fun rollback(status: TransactionStatus) {}
    }
}
