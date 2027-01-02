package no.josefus.abuhint.conversation

import dev.langchain4j.service.TokenStream

/** Mottaker av et strømmet svar. Kalles med null eller flere biter tekst og så nøyaktig én avslutning. */
interface ReplyListener {
    fun onToken(token: String)
    fun onComplete(reply: String)
    fun onError(error: Throwable)
}

fun TokenStream.sendTo(listener: ReplyListener) {
    onPartialResponse(listener::onToken)
        .onCompleteResponse { listener.onComplete(it.aiMessage()?.text().orEmpty()) }
        .onError(listener::onError)
        .start()
}
