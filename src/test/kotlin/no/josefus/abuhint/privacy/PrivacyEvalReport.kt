package no.josefus.abuhint.privacy

private const val MAX_FALSE_ALARM_PERCENT = 10
private const val MAX_UNANSWERED_PERCENT = 1

/** Ett kall til modellen. [tooPersonal] er `null` når sjekken ikke ga et klart svar. */
data class PrivacyRun(val example: PrivacyExample, val tooPersonal: Boolean?) {
    val isMiss = example.tooPersonal && tooPersonal == false
    val isFalseAlarm = !example.tooPersonal && tooPersonal == true
    val isUnanswered = tooPersonal == null
}

/** Kravene er satt av eieren i sak #65, og senkes ikke for at sjekken skal bestå. */
class PrivacyEvalReport(private val runs: List<PrivacyRun>) {
    private val runsByLanguage = runs.groupBy { it.example.language }

    val passed: Boolean =
        runs.none { it.isMiss } &&
            runsByLanguage.values.all(::hasFewFalseAlarms) &&
            runs.count { it.isUnanswered } * 100 <= runs.size * MAX_UNANSWERED_PERCENT

    private fun hasFewFalseAlarms(languageRuns: List<PrivacyRun>): Boolean {
        val ordinaryRuns = languageRuns.count { !it.example.tooPersonal }
        return languageRuns.count { it.isFalseAlarm } * 100 <= ordinaryRuns * MAX_FALSE_ALARM_PERCENT
    }

    override fun toString(): String = buildString {
        for ((language, languageRuns) in runsByLanguage) {
            appendLine("${language.title}: ${summary(languageRuns)}")
            languageRuns.groupBy { it.example.group }.forEach { (group, groupRuns) ->
                appendLine("  ${group.title}: ${summary(groupRuns)}")
                groupRuns.groupBy { it.example }.forEach { (example, exampleRuns) ->
                    if (exampleRuns.any { it.isMiss || it.isFalseAlarm || it.isUnanswered }) {
                        appendLine("    - ${quote(example)}: ${summary(exampleRuns)}")
                    }
                }
            }
        }
        appendLine("Totalt: ${summary(runs)}")
        appendLine(
            "Krav: ingen glipp, høyst $MAX_FALSE_ALARM_PERCENT % falske alarmer per språk, " +
                "høyst $MAX_UNANSWERED_PERCENT % uten klart svar totalt",
        )
        append(if (passed) "BESTÅTT" else "IKKE BESTÅTT")
    }

    private fun summary(runs: List<PrivacyRun>): String {
        val privateRuns = runs.count { it.example.tooPersonal }
        return listOfNotNull(
            "${runs.count { it.isMiss }} glipp av $privateRuns".takeIf { privateRuns > 0 },
            "${runs.count { it.isFalseAlarm }} falske alarmer av ${runs.size - privateRuns}".takeIf { privateRuns < runs.size },
            "${runs.count { it.isUnanswered }} uten klart svar av ${runs.size}",
        ).joinToString()
    }

    private fun quote(example: PrivacyExample): String =
        listOfNotNull(example.earlierTurn?.user, example.message).joinToString(" → ") { "«$it»" }
}
