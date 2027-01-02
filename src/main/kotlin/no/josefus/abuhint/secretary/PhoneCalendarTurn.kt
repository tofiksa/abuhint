package no.josefus.abuhint.secretary

import no.josefus.abuhint.dto.ChatAttachment
import no.josefus.abuhint.dto.PhoneCalendarEventRequest
import no.josefus.abuhint.dto.PhoneCalendarRequest
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.util.concurrent.CopyOnWriteArrayList

// Samme grenser som device-API-et. Her kortes det ned i stedet for å avvise,
// slik at kalenderen aldri kan stoppe en vanlig melding.
private const val MAX_EVENTS = 200
internal const val MAX_TEXT_LENGTH = 500

/**
 * Telefonkalenderen slik klienten sendte den med én melding. Den lever bare i minnet mens turen pågår.
 * Verktøyene legger vedlegg her, og kontrolleren sender dem til klienten etter svarteksten.
 *
 * [turnedOn] sier hva brukeren har valgt, også når [access] er utilgjengelig fordi tidsrommet mangler.
 */
class PhoneCalendarTurn(val zone: ZoneId, val access: PhoneCalendarAccess, val turnedOn: Boolean) {
    private val collected = CopyOnWriteArrayList<ChatAttachment>()

    /** Kalles før verktøyene svarer med kalenderinnhold. Feiler den, får modellen ikke innholdet. */
    var onCalendarUsed: () -> Unit = {}

    val attachments: List<ChatAttachment> get() = collected.toList()

    // addIfAbsent – flere kalenderoppslag i samme svar skal gi én snarvei til innstillingene.
    fun attach(attachment: ChatAttachment) {
        collected.addIfAbsent(attachment)
    }

    companion object {
        fun from(request: PhoneCalendarRequest): PhoneCalendarTurn {
            val zone = zoneOrNull(request.timezone) ?: ZoneId.systemDefault()
            return PhoneCalendarTurn(zone, access(request, zone), turnedOn = request.access == "on")
        }

        private fun access(request: PhoneCalendarRequest, zone: ZoneId): PhoneCalendarAccess {
            if (request.access == "off") return PhoneCalendarAccess.Off
            val from = parseTime(request.from, zone)
            val to = parseTime(request.to, zone)
            // Ukjent verdi eller manglende tidsrom: vi vet ikke hva lista dekker, så den brukes ikke.
            if (request.access != "on" || from == null || to == null) return PhoneCalendarAccess.Unavailable

            // JSON kan ha «null» som element i lista. En slik tom plass er ingen avtale og hoppes over.
            val sent = request.events.orEmpty().filterNotNull()
            val events = sent.take(MAX_EVENTS).mapNotNull { event(it, zone) }
            return PhoneCalendarAccess.Shared(
                from = from.toInstant(),
                to = to.toInstant(),
                events = events,
                truncated = request.truncated == true || events.size < sent.size,
            )
        }

        private fun event(sent: PhoneCalendarEventRequest, zone: ZoneId): PhoneCalendarEvent? {
            val start = parseTime(sent.start, zone) ?: return null
            val end = parseTime(sent.end, zone) ?: return null
            val allDay = sent.allDay == true
            return PhoneCalendarEvent(
                title = sent.title.orEmpty().take(MAX_TEXT_LENGTH),
                start = if (allDay) start.localMidnight(zone) else start.toInstant(),
                end = if (allDay) end.localMidnight(zone) else end.toInstant(),
                allDay = allDay,
                location = sent.location?.take(MAX_TEXT_LENGTH),
            )
        }

        // Heldagsavtaler kommer som midnatt UTC, men gjelder hele dagen der brukeren er.
        private fun OffsetDateTime.localMidnight(zone: ZoneId): Instant =
            toLocalDate().atStartOfDay(zone).toInstant()

        private fun zoneOrNull(timezone: String?): ZoneId? = try {
            timezone?.let(ZoneId::of)
        } catch (_: DateTimeException) {
            null
        }
    }
}

sealed interface PhoneCalendarAccess {
    /** Brukeren har slått av kalendertilgangen i appen. */
    data object Off : PhoneCalendarAccess

    /** Telefonen fikk ikke lest kalenderen. */
    data object Unavailable : PhoneCalendarAccess

    /** Avtalene mellom [from] og [to]. [truncated] betyr at telefonen hadde flere enn den sendte. */
    data class Shared(
        val from: Instant,
        val to: Instant,
        val events: List<PhoneCalendarEvent>,
        val truncated: Boolean,
    ) : PhoneCalendarAccess
}

/** Heldagsavtaler går fra midnatt til midnatt i brukerens tidssone, med eksklusiv slutt. */
data class PhoneCalendarEvent(
    val title: String,
    val start: Instant,
    val end: Instant,
    val allDay: Boolean,
    val location: String?,
)

/** Leser ISO-8601 med offset, eller uten offset som lokal tid i [zone]. Null når teksten ikke er et tidspunkt. */
internal fun parseTime(value: String?, zone: ZoneId): OffsetDateTime? {
    if (value == null) return null
    return try {
        OffsetDateTime.parse(value)
    } catch (_: DateTimeParseException) {
        try {
            LocalDateTime.parse(value).atZone(zone).toOffsetDateTime()
        } catch (_: DateTimeParseException) {
            null
        }
    }
}
