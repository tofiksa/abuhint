package no.josefus.abuhint.conversation

import org.springframework.stereotype.Component
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val MAX_WAIT_MINUTES = 3L

/** Slipper én tur til om gangen per samtale, slik at samtidige turer ikke blandes i samtaleloggen. */
@Component
class ConversationTurns {
    // En Semaphore kan, i motsetning til en vanlig lås, frigis av tråden som avslutter strømmen.
    private val conversations = ConcurrentHashMap<ConversationId, Semaphore>()

    fun <T> run(id: ConversationId, turn: () -> T): T {
        val conversation = enter(id)
        try {
            return turn()
        } finally {
            conversation.release()
        }
    }

    /** Turen varer til mottakeren har fått fullført svar eller feil. Feil i [start] går også til mottakeren. */
    fun stream(id: ConversationId, listener: ReplyListener, start: (ReplyListener) -> Unit) {
        val conversation = enter(id)
        val finished = AtomicBoolean()
        val turnListener = object : ReplyListener by listener {
            override fun onComplete(reply: String) = finish { listener.onComplete(reply) }

            override fun onError(error: Throwable) = finish { listener.onError(error) }

            private fun finish(notifyListener: () -> Unit) {
                if (!finished.compareAndSet(false, true)) return
                conversation.release()
                notifyListener()
            }
        }
        try {
            start(turnListener)
        } catch (error: Exception) {
            turnListener.onError(error)
        }
    }

    private fun enter(id: ConversationId): Semaphore {
        val conversation = conversations.computeIfAbsent(id) { Semaphore(1, true) }
        check(conversation.tryAcquire(MAX_WAIT_MINUTES, TimeUnit.MINUTES)) { "Forrige melding er fortsatt under arbeid" }
        return conversation
    }
}
