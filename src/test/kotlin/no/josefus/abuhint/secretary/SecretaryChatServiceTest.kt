package no.josefus.abuhint.secretary

import no.josefus.abuhint.repository.SecretaryAssistant
import no.josefus.abuhint.service.MemoryContextResult
import no.josefus.abuhint.service.MemoryContextService
import no.josefus.abuhint.service.SimpleTokenizer
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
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
    fun `oppgaveresultat bruker egen sti uten minnekontekst`() {
        val note = "[Oppgaveresultat]\nOppgave: Vær"
        whenever(assistant.chat(any(), any(), any(), any(), any())).thenReturn("ok")

        service.chatWithTaskResult("mem", note, "u", "t", mock())

        verify(assistant).chat(any(), eq(note), any(), any(), any())
        verifyNoInteractions(memory)
    }

    @Test
    fun `vanlig melding berikes og sendes til assistent`() {
        val enriched = "Context recap\nUser: hei"
        whenever(memory.buildFinalUserMessage(any(), any(), any(), any()))
            .thenReturn(MemoryContextResult("mem", enriched))
        whenever(assistant.chat(any(), any(), any(), any(), any())).thenReturn("ok")

        val reply = service.chat("mem", "hei", "u", "t", mock())

        assertEquals("ok", reply)
        verify(assistant).chat(any(), eq(enriched), any(), any(), any())
    }
}