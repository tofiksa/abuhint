package no.josefus.abuhint.secretary

import no.josefus.abuhint.privacy.Route
import no.josefus.abuhint.service.TokenUsageContext
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.time.Instant
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@ExtendWith(MockitoExtension::class)
class SecretaryTaskToolTest {

    @Mock
    lateinit var taskService: SecretaryTaskService

    private val parameters = SecretaryInvocationContext.from(
        TokenUsageContext(userId = "user-a", chatId = "chat-a", assistant = "SECRETARY", clientPlatform = "test"),
    )

    @Test
    fun `listSecretaryTasks only lists the signed-in user's tasks`() {
        // chatId comes from the client, so it alone must never grant access to tasks.
        whenever(taskService.listTasks("chat-a", "user-a")).thenReturn(emptyList())

        SecretaryTaskTool(taskService).listSecretaryTasks(parameters)

        verify(taskService).listTasks("chat-a", "user-a")
    }

    @Test
    fun `listSecretaryTasks tåler oppgaver med oppfølgingssvar`() {
        val task = SecretaryTaskEntity(
            userId = "user-a",
            chatId = "chat-a",
            title = "Været",
            description = null,
            status = SecretaryTaskStatus.done,
            assignedAgentId = null,
            delegatedBrief = null,
            resultSummary = null,
            errorMessage = null,
            acceptanceCriteria = null,
            followUpText = "Det blir sol",
            followUpAt = Instant.parse("2026-01-02T03:04:05.678Z"),
        )
        whenever(taskService.listTasks("chat-a", "user-a")).thenReturn(listOf(task))

        val json = SecretaryTaskTool(taskService).listSecretaryTasks(parameters)

        assertTrue(json.contains("\"followUpAt\":\"2026-01-02T03:04:05.678Z\""))
    }

    @Test
    fun `et oppgavesvar som ikke kan sjekkes, gis ikke til modellen`() {
        val task = SecretaryTaskEntity(
            userId = "user-a",
            chatId = "chat-a",
            title = "Været",
            description = null,
            status = SecretaryTaskStatus.done,
            assignedAgentId = null,
            delegatedBrief = null,
            resultSummary = "Sol og 12 grader",
            errorMessage = null,
            acceptanceCriteria = null,
        )
        whenever(taskService.listTasks("chat-a", "user-a")).thenReturn(listOf(task))

        assertFailsWith<IllegalStateException> { SecretaryTaskTool(taskService).listSecretaryTasks(parameters) }
    }

    @Test
    fun `summarizeSecretaryTaskList only summarizes the signed-in user's tasks`() {
        whenever(taskService.summarizeList("chat-a", "user-a")).thenReturn("Ingen oppgaver i listen.")

        SecretaryTaskTool(taskService).summarizeSecretaryTaskList(parameters)

        verify(taskService).summarizeList("chat-a", "user-a")
    }

    @Test
    fun `både resultat og feil sjekkes når oppgaven har begge`() {
        // En ferdig oppgave kan feile når den delegeres på nytt, og da står det gamle resultatet igjen.
        val task = SecretaryTaskEntity(
            userId = "user-a",
            chatId = "chat-a",
            title = "Været",
            description = null,
            status = SecretaryTaskStatus.failed,
            assignedAgentId = null,
            delegatedBrief = null,
            resultSummary = "Det blir sol",
            errorMessage = "Tidsavbrudd",
            acceptanceCriteria = null,
        )
        whenever(taskService.listTasks("chat-a", "user-a")).thenReturn(listOf(task))
        val checked = mutableListOf<String>()
        val context = SecretaryInvocationContext.from(
            TokenUsageContext("user-a", "chat-a", "SECRETARY", "web"),
            taskResultCheck = TaskResultCheck { checked += it; Route.ORDINARY },
        )

        SecretaryTaskTool(taskService).listSecretaryTasks(context)

        assertTrue("Det blir sol" in checked.single())
        assertTrue("Tidsavbrudd" in checked.single())
    }
}
