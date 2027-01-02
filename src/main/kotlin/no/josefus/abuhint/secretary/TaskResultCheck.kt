package no.josefus.abuhint.secretary

import dev.langchain4j.service.tool.ToolErrorContext
import dev.langchain4j.service.tool.ToolErrorHandlerResult
import dev.langchain4j.service.tool.ToolExecutionErrorHandler
import no.josefus.abuhint.privacy.PrivacyCheckFailedException
import no.josefus.abuhint.privacy.Route

/** Sjekker oppgavesvarene i én tur før den vanlige modellen får se dem. */
class TaskResultCheck(private val route: (String) -> Route) {
    private val notes = mutableListOf<String>()

    val usedTaskResult: Boolean get() = notes.isNotEmpty()

    fun approve(note: String) {
        notes += note
        // EU-modellen får alle svarene i turen, for verktøykallet som ble stoppet, mangler i samtalen.
        if (route(note) == Route.EU) throw TooPersonalTaskResult(notes.joinToString("\n\n"))
    }
}

/** Meldingen inneholder ikke oppgavesvaret, siden unntak kan havne i loggen. */
class TooPersonalTaskResult(val note: String) : RuntimeException("Oppgavesvaret er for personlig for den vanlige modellen")

/** Andre verktøyfeil får modellen vite om. Disse to må stoppe turen, ellers ville modellen svart likevel. */
object StopTurnOnPrivacyError : ToolExecutionErrorHandler {
    private val tellModel = ToolExecutionErrorHandler.sendExceptionMessageToLlm()

    override fun handle(error: Throwable, context: ToolErrorContext): ToolErrorHandlerResult {
        if (error is TooPersonalTaskResult || error is PrivacyCheckFailedException) throw error
        return tellModel.handle(error, context)
    }
}
