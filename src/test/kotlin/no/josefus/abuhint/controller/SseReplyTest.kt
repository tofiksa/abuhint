package no.josefus.abuhint.controller

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.http.converter.StringHttpMessageConverter
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@ExtendWith(OutputCaptureExtension::class)
class SseReplyTest {

    @RestController
    class FailingController {
        @GetMapping("/stream")
        fun stream() = SseReply()
            .apply { onError(IllegalStateException("""Modellen "sliplane/balanced" svarte ikke""")) }
            .emitter
    }

    @Test
    fun `feil gir en fast melding uten detaljer om hva som gikk galt`() {
        // Spring Boot sender tekst som UTF-8, men det må settes selv når testen ikke starter hele appen.
        val response = MockMvcBuilders.standaloneSetup(FailingController())
            .setMessageConverters(StringHttpMessageConverter(Charsets.UTF_8))
            .build()
            .get("/stream").andReturn().response

        assertEquals(
            """data: {"error": "Meldingen kunne ikke sendes. Prøv igjen om litt."}""",
            response.getContentAsString(Charsets.UTF_8).trim(),
        )
    }

    @Test
    fun `feilmeldingen fra modellen logges ikke`(output: CapturedOutput) {
        MockMvcBuilders.standaloneSetup(FailingController())
            .setControllerAdvice(GlobalExceptionHandler())
            .build()
            .get("/stream").andReturn()

        assertTrue("IllegalStateException" in output.all)
        assertFalse("sliplane/balanced" in output.all)
    }
}
