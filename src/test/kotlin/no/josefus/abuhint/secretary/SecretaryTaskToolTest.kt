package no.josefus.abuhint.secretary

import no.josefus.abuhint.service.TokenUsageContext
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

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

        SecretaryTaskTool(taskService).listSecretaryTasks("secretary-chat-a", parameters)

        verify(taskService).listTasks("chat-a", "user-a")
    }

    @Test
    fun `summarizeSecretaryTaskList only summarizes the signed-in user's tasks`() {
        whenever(taskService.summarizeList("chat-a", "user-a")).thenReturn("Ingen oppgaver i listen.")

        SecretaryTaskTool(taskService).summarizeSecretaryTaskList("secretary-chat-a", parameters)

        verify(taskService).summarizeList("chat-a", "user-a")
    }
}
