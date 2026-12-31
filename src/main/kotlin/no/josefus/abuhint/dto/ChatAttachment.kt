package no.josefus.abuhint.dto

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonPropertyOrder
import io.swagger.v3.oas.annotations.media.Schema

/**
 * Vedlegg til et svar: noe klienten viser som knapp ved siden av svarteksten.
 * Feltene ligger flatt sammen med «type», og felt uten verdi utelates – slik kontrakten med appen sier.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder("type")
sealed interface ChatAttachment {
    val type: String
}

@Schema(description = "Forslag til én avtale som brukeren selv kan legge inn i kalenderen")
data class EventProposal(
    val title: String,
    @field:Schema(description = "ISO-8601 med offset. Heldagsavtaler: midnatt UTC.", example = "2027-01-05T10:00:00+01:00")
    val start: String,
    @field:Schema(description = "ISO-8601 med offset. Heldagsavtaler: eksklusiv midnatt UTC.", example = "2027-01-05T11:00:00+01:00")
    val end: String,
    @field:Schema(description = "Brukerens tidssone som IANA-navn", example = "Europe/Oslo")
    val timezone: String,
    val allDay: Boolean,
    val location: String? = null,
) : ChatAttachment {
    override val type = "event_proposal"
}

/** Ber klienten vise en snarvei til kalenderinnstillingene. Har ingen felter. */
data object CalendarSettings : ChatAttachment {
    override val type = "calendar_settings"
}
