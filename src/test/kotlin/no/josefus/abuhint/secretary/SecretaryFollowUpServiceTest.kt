package no.josefus.abuhint.secretary

import no.josefus.abuhint.service.ChatIdContextHolder
import no.josefus.abuhint.service.TokenUsageContext
import no.josefus.abuhint.service.TokenUsageContextHolder
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.context.ApplicationEventPublisher
import java.util.Optional
import java.util.UUID
import kotlin.test.assertNull

class SecretaryFollowUpServiceTest {

    private val secretaryChatService = mock<SecretaryChatService>()
    private val repository = mock<SecretaryTaskRepository>()
    private val publisher = mock<ApplicationEventPublisher>()
    private val service = SecretaryFollowUpService(secretaryChatService, repository, publisher)
    private val context = TokenUsageContext("u1", "chat-a", "SECRETARY", "web")

    @Test
    fun `konteksten er ryddet etter oppfølgingssvaret`() {
        // Trådene gjenbrukes, så rester her ville havnet på en annen brukers samtale.
        val task = task(SecretaryTaskStatus.done)
        whenever(repository.findById(task.id)).thenReturn(Optional.of(task))
        whenever(secretaryChatService.chatWithTaskResult(any(), any(), any(), any(), any()))
            .thenReturn("Neste uke blir det sol.")

        service.on(SecretaryTaskBackgroundCompletedEvent(task.id, context))

        assertNull(ChatIdContextHolder.get())
        assertNull(TokenUsageContextHolder.get())
    }

    @Test
    fun `task that is not finished is skipped`() {
        val task = task(SecretaryTaskStatus.running)
        whenever(repository.findById(task.id)).thenReturn(Optional.of(task))

        service.on(SecretaryTaskBackgroundCompletedEvent(task.id, context))

        verify(secretaryChatService, times(0)).chatWithTaskResult(any(), any(), any(), any(), any())
        verify(publisher, times(0)).publishEvent(any<Any>())
    }

    private fun task(status: SecretaryTaskStatus) = SecretaryTaskEntity(
        id = UUID.randomUUID(),
        userId = "u1",
        chatId = "chat-a",
        title = "Været neste uke",
        description = null,
        status = status,
        assignedAgentId = "research",
        delegatedBrief = null,
        resultSummary = null,
        errorMessage = null,
        acceptanceCriteria = null,
    )
}
