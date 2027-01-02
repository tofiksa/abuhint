package no.josefus.abuhint.service

object TokenUsageContextHolder {
    private val holder = ThreadLocal<TokenUsageContext>()

    fun set(context: TokenUsageContext) = holder.set(context)
    fun get(): TokenUsageContext? = holder.get()
    fun clear() = holder.remove()
}

/** Setter konteksten bare mens [block] kjører på denne tråden. Senere strømmekall kommer på andre tråder. */
fun <T> withTokenUsageContext(context: TokenUsageContext, block: () -> T): T {
    val previousContext = TokenUsageContextHolder.get()
    TokenUsageContextHolder.set(context)
    try {
        return block()
    } finally {
        if (previousContext != null) TokenUsageContextHolder.set(previousContext) else TokenUsageContextHolder.clear()
    }
}
