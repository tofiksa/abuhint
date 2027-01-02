package no.josefus.abuhint.secretary

import no.josefus.abuhint.privacy.PrivacyCheckFailedException
import no.josefus.abuhint.service.TokenUsageContext
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.context.ApplicationEventPublisher
import java.util.Optional
import java.util.UUID
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@ExtendWith(OutputCaptureExtension::class)
class SecretaryFollowUpServiceTest {

    private val secretaryChatService = mock<SecretaryChatService>()
    private val repository = mock<SecretaryTaskRepository>()
    private val publisher = mock<ApplicationEventPublisher>()
    private val service = SecretaryFollowUpService(secretaryChatService, repository, publisher)
    private val context = TokenUsageContext("u1", "chat-a", "SECRETARY", "web")

    @Test
    fun `task that is not finished is skipped`() {
        val task = task(SecretaryTaskStatus.running)
        whenever(repository.findById(task.id)).thenReturn(Optional.of(task))

        service.on(SecretaryTaskBackgroundCompletedEvent(task.id, context))

        verify(secretaryChatService, times(0)).answerTaskResult(any(), any())
        verify(publisher, times(0)).publishEvent(any<Any>())
    }

    @Test
    fun `når oppgavesvaret ikke kan sjekkes, får brukeren en tekst uten innhold fra oppgaven`() {
        val task = task(SecretaryTaskStatus.done).apply { resultSummary = "Kari har diabetes" }
        whenever(repository.findById(task.id)).thenReturn(Optional.of(task))
        whenever(repository.existsById(task.id)).thenReturn(true)
        whenever(secretaryChatService.answerTaskResult(any(), any())).thenThrow(PrivacyCheckFailedException())

        service.on(SecretaryTaskBackgroundCompletedEvent(task.id, context))

        verify(publisher).publishEvent(argThat<Any> { (this as SecretaryAssistantMessageEvent).text == "«Været neste uke» er ferdig." })
    }

    @Test
    fun `feilmeldingen fra modellen logges ikke`(output: CapturedOutput) {
        val task = task(SecretaryTaskStatus.done)
        whenever(repository.findById(task.id)).thenReturn(Optional.of(task))
        whenever(secretaryChatService.answerTaskResult(any(), any()))
            .thenThrow(RuntimeException("Avviste teksten: Kari har diabetes"))

        service.on(SecretaryTaskBackgroundCompletedEvent(task.id, context))

        assertTrue("RuntimeException" in output.all)
        assertFalse("Kari har diabetes" in output.all)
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
