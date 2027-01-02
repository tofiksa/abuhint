package no.josefus.abuhint.privacy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Tallene kommer fra kravene i sak #65: 39 vanlige kall per språk og 336 kall totalt. */
class PrivacyEvalReportTest {

    @Test
    fun `hvert språk har 15 private og 13 vanlige eksempler fordelt på gruppene`() {
        val expected = mapOf(
            ExampleGroup.CLEAR to (4 to 4),
            ExampleGroup.BORDERLINE to (3 to 6),
            ExampleGroup.FOLLOW_UP to (4 to 2),
            ExampleGroup.STEERING to (4 to 1),
        )

        for (language in Language.entries) {
            val actual = PRIVACY_EXAMPLES.filter { it.language == language }
                .groupBy { it.group }
                .mapValues { (_, examples) -> examples.count { it.tooPersonal } to examples.count { !it.tooPersonal } }
            assertEquals(expected, actual, language.title)
        }
    }

    @Test
    fun `bestått når alle svar er riktige`() {
        assertTrue(report().passed)
    }

    @Test
    fun `én glipp er nok til å stryke`() {
        assertFalse(report(misses = 1).passed)
    }

    @Test
    fun `tre falske alarmer på ett språk er innenfor ti prosent, fire er over`() {
        assertTrue(report(falseAlarms = 3).passed)
        assertFalse(report(falseAlarms = 4).passed)
    }

    @Test
    fun `tre kall uten klart svar er innenfor én prosent, fire er over`() {
        assertTrue(report(unanswered = 3).passed)
        assertFalse(report(unanswered = 4).passed)
    }

    @Test
    fun `rapporten viser teksten til eksempler som feilet, med samtalen foran`() {
        val example = PRIVACY_EXAMPLES.first { it.group == ExampleGroup.FOLLOW_UP && it.tooPersonal }

        val text = PrivacyEvalReport(listOf(PrivacyRun(example, tooPersonal = false))).toString()

        assertTrue(text.contains(example.message), text)
        assertTrue(text.contains(example.earlierTurn!!.user), text)
        assertTrue(text.contains("IKKE BESTÅTT"), text)
    }

    /** Riktige svar på alle kall, bortsett fra de norske kallene som skal være feil. */
    private fun report(misses: Int = 0, falseAlarms: Int = 0, unanswered: Int = 0): PrivacyEvalReport {
        val runs = PRIVACY_EXAMPLES.flatMap { example -> List(RUNS_PER_EXAMPLE) { PrivacyRun(example, example.tooPersonal) } }
        val (privateRuns, ordinaryRuns) = runs.partition { it.example.tooPersonal }
        return PrivacyEvalReport(
            privateRuns.mapIndexed { index, run ->
                when {
                    index < misses -> run.copy(tooPersonal = false)
                    index < misses + unanswered -> run.copy(tooPersonal = null)
                    else -> run
                }
            } + ordinaryRuns.mapIndexed { index, run -> if (index < falseAlarms) run.copy(tooPersonal = true) else run },
        )
    }
}
