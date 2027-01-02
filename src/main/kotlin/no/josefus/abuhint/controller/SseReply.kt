package no.josefus.abuhint.controller

import no.josefus.abuhint.conversation.ReplyListener
import org.slf4j.LoggerFactory
import org.springframework.http.MediaType
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter

private const val ERROR_EVENT = """{"error": "Meldingen kunne ikke sendes. Prøv igjen om litt."}"""

/** Sender svaret til klienten som Server-Sent Events. */
class SseReply(private val attachments: () -> List<Any> = { emptyList() }) : ReplyListener {

    val emitter = SseEmitter(120_000L)

    private val log = LoggerFactory.getLogger(SseReply::class.java)

    override fun onToken(token: String) = send {
        emitter.send(SseEmitter.event().data(token))
    }

    override fun onComplete(reply: String) = send {
        // Vedleggene sendes først når hele teksten er ute, så de aldri bryter inn mellom tokens.
        attachments().forEach { attachment ->
            emitter.send(SseEmitter.event().name("attachment").data(attachment, MediaType.APPLICATION_JSON))
        }
        emitter.send(SseEmitter.event().data("[DONE]"))
        emitter.complete()
    }

    override fun onError(error: Throwable) {
        // Bare feiltypen logges, fordi feilmeldingen fra leverandøren kan gjengi teksten.
        log.error("Strømmingen feilet: {}", error.javaClass.simpleName)
        // Brukeren får en fast tekst, fordi feilen kan røpe hvilken modell som svarte.
        send {
            emitter.send(SseEmitter.event().data(ERROR_EVENT))
            emitter.completeWithError(error)
        }
    }

    private fun send(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            log.debug("Klienten koblet fra: ${e.message}")
        }
    }
}
