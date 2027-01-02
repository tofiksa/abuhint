package no.josefus.abuhint.secretary

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import dev.langchain4j.agent.tool.P
import dev.langchain4j.agent.tool.Tool
import dev.langchain4j.invocation.InvocationParameters
import no.josefus.abuhint.dto.CalendarSettings
import no.josefus.abuhint.dto.EventProposal
import org.springframework.stereotype.Component
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * Sekretærens tilgang til kalenderen på brukerens telefon. Avtalene kommer med chat-forespørselen
 * og leses herfra – serveren lagrer dem ikke og kan ikke endre kalenderen.
 * Titler, steder og tidspunkter logges aldri, heller ikke i feilmeldinger.
 */
@Component("phoneCalendarTool")
class PhoneCalendarTool {

    private val json = jacksonObjectMapper().setDefaultPropertyInclusion(JsonInclude.Include.NON_NULL)

    @Tool(
        "Les brukerens avtaler fra telefonkalenderen i et tidsrom. Svaret har status ok, access_off eller unavailable. " +
            "Ved ok: coverage sier om tidsrommet du spurte om er dekket (full|partial|none), coveredFrom/coveredTo er " +
            "tidsrommet kalenderen dekker, og truncated sier om lista mangler avtaler. Tidspunkter er i brukerens tidssone. " +
            "Heldagsavtaler har datoer uten klokkeslett, og end er siste dag.",
    )
    fun readPhoneCalendar(
        parameters: InvocationParameters,
        @P("Start på tidsrommet i brukerens tidssone, f.eks. 2027-01-05T00:00:00") from: String,
        @P("Slutt på tidsrommet (eksklusiv), f.eks. 2027-01-06T00:00:00") to: String,
    ): String {
        val turn = SecretaryInvocationContext.phoneCalendar(parameters) ?: return unavailable()
        return when (val access = turn.access) {
            PhoneCalendarAccess.Off -> {
                // Verktøyet – ikke modellen – avgjør at klienten skal vise snarveien til innstillingene.
                turn.attach(CalendarSettings)
                answer(
                    "status" to "access_off",
                    "message" to "Brukeren har slått av kalendertilgangen i appen. Si det, og at den kan slås på i innstillingene.",
                )
            }
            PhoneCalendarAccess.Unavailable -> unavailable()
            is PhoneCalendarAccess.Shared -> {
                // Kalles etter oppslaget, fordi et ugyldig tidsrom ikke gir modellen noe innhold.
                agenda(access, turn.zone, requireTime(from, turn.zone), requireTime(to, turn.zone))
                    .also { turn.onCalendarUsed() }
            }
        }
    }

    @Tool(
        "Foreslå én enkelt avtale. Appen viser forslaget med knappen «Legg til i kalender», og brukeren lagrer det selv. " +
            "Ingenting lagres av dette verktøyet. Ingen gjentakende avtaler.",
    )
    fun proposePhoneCalendarEvent(
        parameters: InvocationParameters,
        @P("Tittel på avtalen") title: String,
        @P("Start i brukerens tidssone, f.eks. 2027-01-05T10:00:00. Heldagsavtale: bare dato, f.eks. 2027-01-05") start: String,
        @P("Slutt i samme format. Heldagsavtale: siste dag") end: String,
        @P("True for heldagsavtale") allDay: Boolean,
        @P(value = "Sted", required = false) location: String?,
    ): String {
        val turn = SecretaryInvocationContext.phoneCalendar(parameters) ?: return answer(
            "status" to "unavailable",
            "message" to "Forslaget kan ikke vises som knapp her. Beskriv avtalen med ord, og si at brukeren må legge den inn selv.",
        )
        require(title.isNotBlank()) { "Avtalen må ha en tittel." }
        val (proposedStart, proposedEnd) =
            if (allDay) allDayTimes(start, end) else timedTimes(start, end, turn.zone)
        turn.onCalendarUsed()
        turn.attach(
            EventProposal(
                title = title.trim().take(MAX_TEXT_LENGTH),
                start = proposedStart,
                end = proposedEnd,
                timezone = turn.zone.id,
                allDay = allDay,
                location = location?.trim()?.takeIf { it.isNotBlank() }?.take(MAX_TEXT_LENGTH),
            ),
        )
        return answer(
            "status" to "proposed",
            "message" to "Forslaget vises i appen. Ingenting er lagret – brukeren lagrer selv med «Legg til i kalender».",
        )
    }

    private fun agenda(shared: PhoneCalendarAccess.Shared, zone: ZoneId, from: Instant, to: Instant): String {
        require(to > from) { "Tidsrommet må slutte etter at det starter." }
        val coverage = when {
            from >= shared.to || to <= shared.from -> "none"
            from >= shared.from && to <= shared.to -> "full"
            else -> "partial"
        }
        return answer(
            "status" to "ok",
            "timezone" to zone.id,
            "coverage" to coverage,
            // Alltid hele tidsrommet telefonen sendte, så modellen kan si hva den faktisk ser.
            "coveredFrom" to formatTime(shared.from, zone),
            "coveredTo" to formatTime(shared.to, zone),
            "truncated" to shared.truncated,
            "events" to shared.events
                .filter { it.start < to && it.end > from }
                .sortedBy { it.start }
                .map { view(it, zone) },
        )
    }

    private fun view(event: PhoneCalendarEvent, zone: ZoneId): Map<String, Any?> = mapOf(
        "title" to event.title,
        "start" to if (event.allDay) localDate(event.start, zone).toString() else formatTime(event.start, zone),
        // Heldagsavtaler har eksklusiv slutt; modellen får siste dag, slik brukeren ville sagt det.
        "end" to if (event.allDay) localDate(event.end, zone).minusDays(1).toString() else formatTime(event.end, zone),
        "allDay" to event.allDay,
        "location" to event.location,
    )

    private fun timedTimes(start: String, end: String, zone: ZoneId): Pair<String, String> {
        val startTime = requireTime(start, zone)
        val endTime = requireTime(end, zone)
        require(endTime > startTime) { "Avtalen må slutte etter at den starter." }
        return formatTime(startTime, zone) to formatTime(endTime, zone)
    }

    // Samme format som telefonen selv sender heldagsavtaler i: midnatt UTC med eksklusiv slutt.
    private fun allDayTimes(firstDay: String, lastDay: String): Pair<String, String> {
        val first = requireDate(firstDay)
        val last = requireDate(lastDay)
        require(last >= first) { "Avtalen kan ikke slutte før den starter." }
        return formatTime(utcMidnight(first), ZoneOffset.UTC) to formatTime(utcMidnight(last.plusDays(1)), ZoneOffset.UTC)
    }

    private fun unavailable(): String = answer(
        "status" to "unavailable",
        "message" to "Kalenderen er ikke tilgjengelig nå. Si at du ikke ser kalenderen, og ikke gjett på avtaler.",
    )

    private fun answer(vararg fields: Pair<String, Any?>): String = json.writeValueAsString(mapOf(*fields))

    // Feilmeldingene går til modellen og gjengir aldri verdien, så tidspunkter ikke havner i logger.
    private fun requireTime(value: String, zone: ZoneId): Instant =
        requireNotNull(parseTime(value, zone)) { "Ugyldig tidspunkt. Bruk ISO-8601, f.eks. 2027-01-05T10:00:00." }.toInstant()

    // Modellen sender av og til klokkeslett også på heldagsavtaler – bare datoen teller.
    private fun requireDate(value: String): LocalDate = try {
        LocalDate.parse(value.take(10))
    } catch (_: DateTimeParseException) {
        throw IllegalArgumentException("Ugyldig dato. Bruk ISO-8601, f.eks. 2027-01-05.")
    }

    private fun utcMidnight(date: LocalDate): Instant = date.atStartOfDay(ZoneOffset.UTC).toInstant()

    private fun localDate(time: Instant, zone: ZoneId): LocalDate = time.atZone(zone).toLocalDate()

    private fun formatTime(time: Instant, zone: ZoneId): String =
        DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(time.atZone(zone))
}
