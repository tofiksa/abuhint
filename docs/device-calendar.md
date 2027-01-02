# Device calendar chat

Android's current Family Planner uses `/api/familie/device`, not Google OAuth.
The legacy `/api/familie/send`, `/stream`, history and OAuth endpoints remain
available for older clients. Deploy this backend before the updated Android app.

The secretary's ordinary chat reads the phone's calendar another way: the app sends it
in `phoneCalendar` on `/api/secretary/chat`, see `README.md`. This document is only about
the Family Planner chat.

## Endpoints (JWT required)

- `GET /api/familie/device/{chatId}` returns `DeviceTurnResponse`.
- `POST /api/familie/device/{chatId}/turn` accepts `DeviceTurnRequest` with a unique
  `requestId`, IANA `timezone`, and exactly one of `message` or `result`.
- `DELETE /api/familie/device/{chatId}` deletes the session and returns `204`. It waits for a
  running turn in the same session, and succeeds even if the session is already gone.
- Turns may send `X-Client-Platform` (iOS sends `ios`) for usage statistics.
  Without it the turn is registered as `android`, since Android does not send it here.
- A response contains visible `messages`, optional `appendedMessages` (this turn only), and at
  most one `pendingOperation`. Prefer appending `appendedMessages` locally instead of re-adding
  the full `messages` list to avoid duplicate bubbles when retrying requests.
- Operations: `read_events` or `create_event`, with ISO offset timestamps `start`,
  `end`, `timezone`, `allDay`, and optional `title`/`location`. Creation requires title.
- Results reference the server-issued operation ID; statuses are `success`,
  `cancelled`, `permission_denied`, `error`. Successful creation requires `eventId`.
  Reads carry at most 200 events plus a `truncated` flag.
- Calendar reads span at most 31 days. All-day events use UTC midnight boundaries
  and an exclusive end date. Only single events can be created.

`DeviceCalendarAssistant` is a separate structured-output AI service with **no Google
tools**. It proposes an operation; Android reads selected calendars or shows a
confirmation card before executing it. Permission grants alone do not confirm writes.
Device responses are treated as data, not user instructions.

With `PRIVACY_CHECK_ENABLED=true` every turn is answered by `sliplane/cheap` in the EU, without
a privacy check first. OpenAI is not a fallback if it fails. See `README.md`.

## Persistence and concurrency

Flyway V5 adds `device_calendar_session`. User ID + chat ID are hashed together as
the row key. Model context, visible messages and recent idempotent responses survive
server restarts. Production must use the existing persistent database configuration.
Striped locks serialize same-session turns within a process; optimistic JPA versions
reject conflicting updates across replicas. `DELETE` only waits for turns in the same process,
so it assumes a single replica: with more, a first turn on another replica can save the session
after `204`. Retry with the same request ID, or send the same
device `result` again with a new request ID after a lost HTTP response — the server replays the
stored answer without calling the model or appending duplicate assistant text. Overlapping events
from multiple selected calendars are deduplicated server-side before the model sees them.

Retains the latest 100 visible messages, 40 context entries and 20 request hashes +
responses per session. Shared calendar fields are part of persisted model context;
they are not indexed in Pinecone. There is no automatic row
expiry; rows are deleted only through the `DELETE` endpoint. A new conversation starts a new row.

The phone keeps an encrypted, account-scoped request outbox. Its event insert includes
an operation marker for deduplication after process death. The phone is the only writer;
the backend does not claim Google has synchronized the inserted event.

Tests: `./mvnw '-Dtest=DeviceCalendar*Test' test` exercises state transitions, account
isolation, replay, real LangChain4j structured-output parsing and Flyway/JPA persistence.
Android details and manual scenarios: `../abuhint-android/DEVICE_CALENDAR_MIGRATION.md`.
