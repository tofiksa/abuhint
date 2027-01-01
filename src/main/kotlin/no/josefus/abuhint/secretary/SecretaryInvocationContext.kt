package no.josefus.abuhint.secretary

import dev.langchain4j.invocation.InvocationParameters
import no.josefus.abuhint.service.TokenUsageContext

/** Server-supplied context that follows an assistant invocation across streaming/tool threads. */
object SecretaryInvocationContext {
    private const val KEY = "secretaryTokenUsageContext"
    private const val PHONE_CALENDAR_KEY = "secretaryPhoneCalendar"

    fun from(context: TokenUsageContext, phoneCalendar: PhoneCalendarTurn? = null): InvocationParameters =
        InvocationParameters.from(KEY, context).apply {
            phoneCalendar?.let { put(PHONE_CALENDAR_KEY, it) }
        }

    fun require(parameters: InvocationParameters): TokenUsageContext =
        parameters.get<TokenUsageContext>(KEY)?.takeIf { it.userId.isNotBlank() }
            ?: throw IllegalStateException("Mangler autentisert sekretærkontekst")

    /** Null outside a live turn from a client that sent its calendar, e.g. follow-ups and agents. */
    fun phoneCalendar(parameters: InvocationParameters): PhoneCalendarTurn? = parameters.get(PHONE_CALENDAR_KEY)
}
