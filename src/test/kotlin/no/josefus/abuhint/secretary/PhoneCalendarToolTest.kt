package no.josefus.abuhint.secretary

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import no.josefus.abuhint.dto.CalendarSettings
import no.josefus.abuhint.dto.EventProposal
import no.josefus.abuhint.dto.PhoneCalendarEventRequest
import no.josefus.abuhint.dto.PhoneCalendarRequest
import no.josefus.abuhint.service.TokenUsageContext
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class PhoneCalendarToolTest {

    private val tool = PhoneCalendarTool()
    private val json = jacksonObjectMapper()
    private val user = TokenUsageContext(userId = "user-a", chatId = "chat-a", assistant = "SECRETARY", clientPlatform = "android")

    private val tannlege = PhoneCalendarEventRequest(
        title = "Tannlege",
        start = "2027-01-05T10:00:00+01:00",
        end = "2027-01-05T11:00:00+01:00",
        allDay = false,
        location = "Storgata 1",
    )
    private val middag = PhoneCalendarEventRequest(
        title = "Middag",
        start = "2027-01-07T18:00:00+01:00",
        end = "2027-01-07T20:00:00+01:00",
    )

    @Test
    fun `tidsrom innenfor det dekkede gir avtalene i tidsrommet`() {
        val turn = sharedCalendar(events = listOf(middag, tannlege))

        val answer = read(turn, from = "2027-01-05T00:00:00", to = "2027-01-06T00:00:00")

        assertThat(answer["status"].asText()).isEqualTo("ok")
        assertThat(answer["coverage"].asText()).isEqualTo("full")
        assertThat(answer["truncated"].asBoolean()).isFalse()
        assertThat(answer["events"]).hasSize(1)
        assertThat(answer["events"][0]).isEqualTo(
            json.readTree(
                """{"title":"Tannlege","start":"2027-01-05T10:00:00+01:00","end":"2027-01-05T11:00:00+01:00","allDay":false,"location":"Storgata 1"}""",
            ),
        )
    }

    @Test
    fun `avtalene kommer i tidsrekkefølge`() {
        val turn = sharedCalendar(events = listOf(middag, tannlege))

        val answer = read(turn, from = "2027-01-01T00:00:00", to = "2027-01-10T00:00:00")

        assertThat(answer["events"].map { it["title"].asText() }).containsExactly("Tannlege", "Middag")
    }

    @Test
    fun `tidsrom delvis utenfor det dekkede sier hvor langt kalenderen rekker`() {
        val turn = sharedCalendar(events = listOf(tannlege))

        val answer = read(turn, from = "2027-01-25T00:00:00", to = "2027-02-05T00:00:00")

        assertThat(answer["coverage"].asText()).isEqualTo("partial")
        assertThat(answer["coveredFrom"].asText()).isEqualTo("2026-12-24T00:00:00+01:00")
        assertThat(answer["coveredTo"].asText()).isEqualTo("2027-01-30T00:00:00+01:00")
    }

    @Test
    fun `tidsrom helt utenfor det dekkede gir ingen avtaler og sier hva kalenderen dekker`() {
        val turn = sharedCalendar(events = listOf(tannlege))

        val answer = read(turn, from = "2027-03-01T00:00:00", to = "2027-03-02T00:00:00")

        assertThat(answer["status"].asText()).isEqualTo("ok")
        assertThat(answer["coverage"].asText()).isEqualTo("none")
        assertThat(answer["coveredFrom"].asText()).isEqualTo("2026-12-24T00:00:00+01:00")
        assertThat(answer["coveredTo"].asText()).isEqualTo("2027-01-30T00:00:00+01:00")
        assertThat(answer["events"]).isEmpty()
    }

    @Test
    fun `avkortet liste meldes videre`() {
        val turn = sharedCalendar(events = listOf(tannlege), truncated = true)

        val answer = read(turn, from = "2027-01-05T00:00:00", to = "2027-01-06T00:00:00")

        assertThat(answer["truncated"].asBoolean()).isTrue()
    }

    @Test
    fun `heldagsavtale gis som datoer og hører til dagen i klientens tidssone`() {
        // Midnatt UTC er kvelden før i New York – avtalen skal likevel bare stå på 5. januar.
        val fridag = PhoneCalendarEventRequest(
            title = "Fridag",
            start = "2027-01-05T00:00:00Z",
            end = "2027-01-06T00:00:00Z",
            allDay = true,
        )
        val turn = sharedCalendar(events = listOf(fridag), timezone = "America/New_York")

        val sameDay = read(turn, from = "2027-01-05T00:00:00", to = "2027-01-06T00:00:00")
        val dayBefore = read(turn, from = "2027-01-04T00:00:00", to = "2027-01-05T00:00:00")

        assertThat(sameDay["events"]).hasSize(1)
        assertThat(sameDay["events"][0]).isEqualTo(
            json.readTree("""{"title":"Fridag","start":"2027-01-05","end":"2027-01-05","allDay":true}"""),
        )
        assertThat(dayBefore["events"]).isEmpty()
    }

    @Test
    fun `tidspunkter gis i klientens tidssone`() {
        val utc = tannlege.copy(start = "2027-01-05T09:00:00Z", end = "2027-01-05T10:00:00Z")
        val turn = sharedCalendar(events = listOf(utc))

        val answer = read(turn, from = "2027-01-05T00:00:00", to = "2027-01-06T00:00:00")

        assertThat(answer["timezone"].asText()).isEqualTo("Europe/Oslo")
        assertThat(answer["events"][0]["start"].asText()).isEqualTo("2027-01-05T10:00:00+01:00")
        assertThat(answer["events"][0]["end"].asText()).isEqualTo("2027-01-05T11:00:00+01:00")
    }

    @Test
    fun `tidsrommet kan også oppgis med offset`() {
        val turn = sharedCalendar(events = listOf(tannlege))

        // Klokka 10–11 i Oslo. Lest uten offset ville tidsrommet sluttet før tannlegen starter.
        val answer = read(turn, from = "2027-01-05T09:00:00Z", to = "2027-01-05T10:00:00Z")

        assertThat(answer["events"]).hasSize(1)
    }

    @Test
    fun `ugyldig tidsrom avvises uten å gjengi verdien`() {
        val turn = sharedCalendar(events = listOf(tannlege))

        assertThatThrownBy { read(turn, from = "torsdag", to = "2027-01-06T00:00:00") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageNotContaining("torsdag")
        assertThatThrownBy { read(turn, from = "2027-01-06T00:00:00", to = "2027-01-05T00:00:00") }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `tilgang av svarer at tilgangen er av og gir én snarvei til innstillingene`() {
        val turn = PhoneCalendarTurn.from(PhoneCalendarRequest(access = "off", timezone = "Europe/Oslo"))

        val answer = read(turn, from = "2027-01-05T00:00:00", to = "2027-01-06T00:00:00")
        read(turn, from = "2027-01-06T00:00:00", to = "2027-01-07T00:00:00")

        assertThat(answer["status"].asText()).isEqualTo("access_off")
        assertThat(answer.has("events")).isFalse()
        assertThat(turn.attachments).containsExactly(CalendarSettings)
    }

    @Test
    fun `utilgjengelig kalender gir verken avtaler eller snarvei`() {
        val turn = PhoneCalendarTurn.from(PhoneCalendarRequest(access = "unavailable", timezone = "Europe/Oslo"))

        val answer = read(turn, from = "2027-01-05T00:00:00", to = "2027-01-06T00:00:00")

        assertThat(answer["status"].asText()).isEqualTo("unavailable")
        assertThat(answer.has("events")).isFalse()
        assertThat(turn.attachments).isEmpty()
    }

    @Test
    fun `utenfor en levende tur er kalenderen ikke tilgjengelig`() {
        // Oppfølgingssvar og agenter har ingen forespørsel fra telefonen å lese fra.
        val answer = read(turn = null, from = "2027-01-05T00:00:00", to = "2027-01-06T00:00:00")

        assertThat(answer["status"].asText()).isEqualTo("unavailable")
    }

    @Test
    fun `forslag blir et vedlegg med tidspunkter i klientens tidssone`() {
        val turn = sharedCalendar(events = emptyList())

        val answer = propose(turn, "Tannlege", "2027-01-05T10:00:00", "2027-01-05T11:00:00", location = "Storgata 1")

        assertThat(answer["status"].asText()).isEqualTo("proposed")
        assertThat(turn.attachments).containsExactly(
            EventProposal(
                title = "Tannlege",
                start = "2027-01-05T10:00:00+01:00",
                end = "2027-01-05T11:00:00+01:00",
                timezone = "Europe/Oslo",
                allDay = false,
                location = "Storgata 1",
            ),
        )
    }

    @Test
    fun `heldagsforslag går fra midnatt UTC til eksklusiv slutt`() {
        val turn = sharedCalendar(events = emptyList())

        propose(turn, "Hyttetur", start = "2027-01-05", end = "2027-01-06", allDay = true)

        assertThat(turn.attachments).containsExactly(
            EventProposal(
                title = "Hyttetur",
                start = "2027-01-05T00:00:00Z",
                end = "2027-01-07T00:00:00Z",
                timezone = "Europe/Oslo",
                allDay = true,
            ),
        )
    }

    @Test
    fun `forslag virker også når tilgangen er av og gir ingen snarvei`() {
        val turn = PhoneCalendarTurn.from(PhoneCalendarRequest(access = "off", timezone = "Europe/Oslo"))

        propose(turn, "Tannlege", "2027-01-05T10:00:00", "2027-01-05T11:00:00")

        assertThat(turn.attachments).hasSize(1)
        assertThat(turn.attachments.single()).isInstanceOf(EventProposal::class.java)
    }

    @Test
    fun `forslag utenfor en levende tur kan ikke vises`() {
        val answer = propose(turn = null, "Tannlege", "2027-01-05T10:00:00", "2027-01-05T11:00:00")

        assertThat(answer["status"].asText()).isEqualTo("unavailable")
    }

    @Test
    fun `forslag uten tittel eller med slutt før start avvises`() {
        val turn = sharedCalendar(events = emptyList())

        assertThatThrownBy { propose(turn, " ", "2027-01-05T10:00:00", "2027-01-05T11:00:00") }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { propose(turn, "Tannlege", "2027-01-05T11:00:00", "2027-01-05T10:00:00") }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(turn.attachments).isEmpty()
    }

    @Test
    fun `ugyldig tidsrom regnes ikke som bruk av kalenderen`() {
        var used = false
        val turn = sharedCalendar(events = emptyList()).apply { onCalendarUsed = { used = true } }

        assertThatThrownBy { read(turn, "i morgen", "2027-01-06T00:00:00") }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(used).isFalse()
    }

    private fun sharedCalendar(
        events: List<PhoneCalendarEventRequest>,
        timezone: String = "Europe/Oslo",
        truncated: Boolean = false,
    ) = PhoneCalendarTurn.from(
        PhoneCalendarRequest(
            access = "on",
            timezone = timezone,
            from = "2026-12-24T00:00:00+01:00",
            to = "2027-01-30T00:00:00+01:00",
            events = events,
            truncated = truncated,
        ),
    )

    private fun read(turn: PhoneCalendarTurn?, from: String, to: String): JsonNode =
        json.readTree(tool.readPhoneCalendar(SecretaryInvocationContext.from(user, turn), from, to))

    private fun propose(
        turn: PhoneCalendarTurn?,
        title: String,
        start: String,
        end: String,
        allDay: Boolean = false,
        location: String? = null,
    ): JsonNode = json.readTree(
        tool.proposePhoneCalendarEvent(SecretaryInvocationContext.from(user, turn), title, start, end, allDay, location),
    )
}
