package no.josefus.abuhint.secretary

import no.josefus.abuhint.repository.SecretaryAssistant
import no.josefus.abuhint.service.MemoryContextResult
import no.josefus.abuhint.service.MemoryContextService
import no.josefus.abuhint.service.SimpleTokenizer
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import kotlin.test.assertEquals

class SecretaryChatServiceTest {

    private val assistant = mock<SecretaryAssistant>()
    private val memory = mock<MemoryContextService>()
    private val service = SecretaryChatService(assistant, memory, SimpleTokenizer())

    @Test
    fun `oppgaveresultat hopper over minnekontekst`() {
        val note = "[Oppgaveresultat]\nOppgave: Vær"
        whenever(assistant.chat(any(), any(), any(), any(), any())).thenReturn("ok")

        service.chat("mem", note, "u", "t", mock())

        verify(assistant).chat(any(), org.mockito.kotlin.eq(note), any(), any(), any())
        verifyNoInteractions(memory)
    }

    @Test
    fun `vanlig melding berikes`() {
        whenever(memory.buildFinalUserMessage(any(), any(), any(), any()))
            .thenReturn(MemoryContextResult("mem", "Context recap\nUser: hei"))
        whenever(assistant.chat(any(), any(), any(), any(), any())).thenReturn("ok")

        service.chat("mem", "hei", "u", "t", mock())

        verify(memory).buildFinalUserMessage(any(), org.mockito.kotlin.eq("hei"), any(), any())
    }
}