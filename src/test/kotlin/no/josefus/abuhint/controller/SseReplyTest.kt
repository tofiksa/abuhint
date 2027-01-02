package no.josefus.abuhint.controller

import org.junit.jupiter.api.Test
import org.springframework.http.converter.StringHttpMessageConverter
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import kotlin.test.assertEquals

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
}
