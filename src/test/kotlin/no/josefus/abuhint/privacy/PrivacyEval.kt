package no.josefus.abuhint.privacy

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors

const val RUNS_PER_EXAMPLE = 3

// Nok til å bli raskt ferdig, men få nok til at kø hos leverandøren ikke gir tidsavbrudd.
private const val PARALLEL_CALLS = 8

/**
 * Måler personvernsjekken mot den ekte modellen. Må bestås før `PRIVACY_CHECK_ENABLED` slås på, se `README.md`.
 *
 * Navnet slutter ikke på `Test`, slik at vanlig `./mvnw test` og CI ikke kjører den. Bruk:
 * `./mvnw -Dtest=PrivacyEval test`
 */
class PrivacyEval {

    @Test
    fun `personvernsjekken består kravene`() {
        val apiKey = System.getenv("AI_SLIPLANE_ABUHINT_DEV")
        // Feiler i stedet for å hoppe over, så en port uten målinger aldri ser bestått ut.
        require(!apiKey.isNullOrBlank()) { "Sett AI_SLIPLANE_ABUHINT_DEV for å kjøre evalene" }
        val properties = PrivacyProperties(apiKey = apiKey)
        val classifier = PrivacyClassifier(EuModelConfiguration(properties).euModels(), properties)

        val calls = PRIVACY_EXAMPLES.flatMap { example ->
            List(RUNS_PER_EXAMPLE) { Callable { classifier.classify(example) } }
        }
        val runs = Executors.newFixedThreadPool(PARALLEL_CALLS).use { pool -> pool.invokeAll(calls).map { it.get() } }

        val report = PrivacyEvalReport(runs)
        // Ikke logger: rapporten skal kunne limes inn i PR-en uten loggprefiks.
        println("\nPersonvernsjekken med ${properties.checkModel}\n$report\n")
        assertTrue(report.passed, "Personvernsjekken består ikke kravene, se rapporten over")
    }

    private fun PrivacyClassifier.classify(example: PrivacyExample): PrivacyRun {
        val tooPersonal = try {
            isTooPersonal(example.conversation, example.message)
        } catch (_: PrivacyCheckFailedException) {
            null
        }
        return PrivacyRun(example, tooPersonal)
    }
}
