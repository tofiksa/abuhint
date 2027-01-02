# AbuHint: Your AI-Powered Assistant

<img src="assets/Abu-hint-coach.png" alt="AbuHint Logo" width="400" />

Welcome to **AbuHint**, a Kotlin-based Spring Boot application that combines the power of AI with seamless email communication. This project is designed to assist you with team coaching, sparring, and idea generation while integrating tools like LangChain4j and Resend for enhanced functionality.

---

## 🚀 Features

### 🤖 AI Assistants (personas)
- **Sekretæren** – planlegger oppgaver og delegerer dem til agenter (OpenAI). Leser kalenderen på brukerens telefon når appen sender den med meldingen, og foreslår nye avtaler som brukeren selv lagrer.
- **Abu-hint** – teamleder-coach (OpenAI) som nås gjennom sekretæren, tools: e-post, PowerPoint, nettsøk, GitHub.
- **Abdikverrulant** – techlead-coach (Gemini 2.5 Flash), tools: nettsøk.
- **Familieplanleggern** – husholdnings-coach (OpenAI) for kalenderen. Android-appen bruker telefonens kalender gjennom `/api/familie/device` (se `docs/device-calendar.md`). Eldre klienter bruker Google-versjonen, som kobler mot brukerens Google-konto via OAuth2 for å lese/opprette kalenderhendelser og lage kategori-kalendere. Alle endringer der går gjennom en propose → confirm-gate slik at brukeren må bekrefte i chat før agenten faktisk skriver til Google.

### 📧 Email Service
- **Resend API Integration**:
    - Send beautifully crafted HTML emails.
    - Configurable sender, recipient, and subject via environment variables.

### 🛠️ Developer Goodies
- H2 in-memory database for quick testing.
- Hibernate auto-update for schema management.
- Debug-friendly logging for LangChain4j and Resend.

---

## 🏗️ Tech Stack

- **Languages**: Kotlin 2.3.20, Java 25
- **Framework**: Spring Boot 4.1.1
- **AI Framework**: LangChain4j 1.20.x
- **Email Service**: Resend API 4.4.0
- **Database**: H2 (in-memory)
- **Document Processing**: Apache POI 5.5.1

---

## 🛠️ Setup Instructions

### 1. Clone the Repository
```bash
git clone https://github.com/tofiksa/abuhint.git
cd abuhint
```

### 2. Configure Environment Variables
Create a `.env` file or set the following environment variables:
```bash
GITHUB_REPO_URL=<your-github-repo-url>
GITHUB_JOSEFUS_TOKEN=<your-github-token>
EASTER_API_KEY=<your-openai-api-key>
PINECONE_API_KEY=<your-pinecone-api-key>
RESEND_API_KEY=<your-resend-api-key>
RESEND_FROM_EMAIL=<sender-email>
RESEND_TO_EMAIL=<recipient-email>
RESEND_SUBJECT=<email-subject>
WEB_SEARCH_ENABLED=false            # set true to enable the web search tool
WEB_SEARCH_PROVIDER=tavily          # tavily (default) or brave
WEB_SEARCH_API_KEY=<your-search-api-key>
WEB_SEARCH_BASE_URL=https://api.tavily.com
WEB_SEARCH_TIMEOUT_MS=5000
WEB_SEARCH_MAX_RESULTS=6
WEB_SEARCH_LOCALE=nb-NO
WEB_SEARCH_SEARCH_DEPTH=basic

# Optional fallback
BRAVE_API_KEY=<your-brave-api-key>
WEB_SEARCH_CACHE_TTL_S=300
WEB_SEARCH_SAFE_MODE=moderate

# Familieplanleggern (Google Calendar OAuth + credential store)
GOOGLE_CLIENT_ID=<google-oauth-client-id>
GOOGLE_CLIENT_SECRET=<google-oauth-client-secret>
GOOGLE_REDIRECT_URI=http://localhost:8080/api/google/oauth/callback
GOOGLE_TOKEN_ENC_KEY=<base64-32-byte-aes-key>        # openssl rand -base64 32
FAMILIE_DEFAULT_TIMEZONE=Europe/Oslo
FAMILIE_DEEP_LINK_SUCCESS_URI=familieplanleggern://oauth/done   # default; override for your Android app scheme

# Personvernsjekk og EU-modeller (Sliplane) – se «Personvernsjekk» før du slår den på
PRIVACY_CHECK_ENABLED=false                         # false i produksjon til klientene kan tømme samtaler
AI_SLIPLANE_API_KEY=<sliplane-key>                  # sjekken og følsomme samtaler
AI_SLIPLANE_ABUHINT_CALENDAR=<sliplane-key>         # alle kalendersamtaler
AI_SLIPLANE_ABUHINT_DEV=<sliplane-key>              # lokalt: brukes når de to andre mangler

# Persistence (H2 in-mem default; override for Postgres in prod)
DATASOURCE_URL=jdbc:h2:mem:abuhint;DB_CLOSE_DELAY=-1;MODE=PostgreSQL
DATASOURCE_USERNAME=sa
DATASOURCE_PASSWORD=
DATASOURCE_DRIVER=org.h2.Driver                    # org.postgresql.Driver for prod
JPA_DDL_AUTO=update
```

### Personvernsjekk og EU-modeller

Med `PRIVACY_CHECK_ENABLED=true` sjekkes hver melding før Abu-Hint eller Abdikverrulant svarer:

| Samtale | Modell |
|---------|--------|
| Godkjent av sjekken | Som før (OpenAI, Gemini og agentene) |
| For personlig | `sliplane/balanced` i EU, også for resten av samtalen |
| Kalender (Familieplanleggern og `phoneCalendar` med `access: on`) | `sliplane/cheap` i EU, uten sjekk |

- «For personlig» betyr personopplysninger om en bestemt person i private forhold. Vanlige coachspørsmål går gjennom.
- Feiler sjekken, eller bruker den mer enn 10 sekunder, stopper meldingen med en feil. Den sendes aldri videre til OpenAI eller Gemini.
- Samtalen med sekretæren låses til EU når kalenderen er lest eller en avtale er foreslått. Kalendertilgang alene låser ikke.
- En låst samtale er låst til brukeren tømmer den. Utlogging endrer ingenting.
- Bare godkjente meldinger og svarene på dem lagres i Pinecone.

Uten bryteren brukes de samme modellene som før, og ingenting sendes til Sliplane. Slås den av igjen, gjelder heller ikke låsen: historikken i en låst samtale går da til de vanlige modellene.

**Hver Sliplane-nøkkel må ha en guardrail med region EU.** Regionen følger nøkkelen og kan ikke settes eller kontrolleres av serveren. Uten guardrail brukes regionen Global, der modellene kan kjøre utenfor EU.

Slå bryteren på i produksjon først når nøklene er klare (#57), og Android, iOS og web kan tømme samtaler på serveren. Ellers kan en bruker bli sittende med en låst samtale.

**Personvernsjekken må bestå evalene før bryteren slås på i produksjon**, og på nytt hver gang instruksen eller modellen endres. De kjøres lokalt mot den ekte modellen, med en Sliplane-nøkkel i `AI_SLIPLANE_ABUHINT_DEV`:

```bash
./mvnw -Dtest=PrivacyEval test
```

112 oppdiktede eksempler på norsk, engelsk, fransk og arabisk kjøres tre ganger hver. Kravene er:

- ingen glipp i noen av kjøringene
- falsk alarm på høyst 10 % av de vanlige eksemplene på hvert språk
- høyst 1 % av alle kallene uten klart svar

Før resultatet gjelder, må en språkkyndig ha lest de franske og arabiske eksemplene. Bare eieren kan senke kravene. Lim rapporten fra terminalen inn i PR-en; den lagres ikke i repoet. Viser den glipp mens bryteren er på i produksjon, skal den i stedet meldes som et privat sikkerhetsvarsel, fordi repoet er offentlig. Vanlig `./mvnw test` og CI kjører ikke evalene. Null glipp betyr ikke at sjekken er feilfri: med 60 private eksempler kan den reelle andelen likevel være opptil rundt 5 %.

**Tøm Pinecone-minnet før bryteren slås på**, også når den har vært av en periode. Minne som er lagret mens sjekken var av, er ikke sjekket og kan bli sendt til de vanlige modellene.

Ved utrulling må også de gamle navnerommene i Pinecone slettes én gang. Minnet ligger nå under `ASSISTANT:bruker`, for eksempel `ABU_HINT:alice`. Navnerom med bare brukernavnet, `<lengde>:<bruker>:<chatId>` eller `worker-<taskId>` blir verken lest eller slettet av serveren, heller ikke når brukeren tømmer samtalen.

### Samtaler per assistent

Alle kall krever JWT. `{assistant}` er `ABU_HINT`, `ABDIKVERRULANT` eller `FAMILIEPLANLEGGERN`.

| Metode | Path | Beskrivelse |
|--------|------|-------------|
| `GET` | `/api/conversations/{assistant}/messages?limit=50&offset=0` | Synlige meldinger for én assistent. |
| `DELETE` | `/api/conversations/{assistant}` | Sletter meldinger, EU-lås og minne, og oppgavene for `ABU_HINT`. Svarer `204`. Kan gjentas hvis det feiler. Google-koblingen beholdes. |
| `DELETE` | `/api/familie/device/{chatId}` | Sletter én samtale på telefonkalenderen. Svarer `204`. |

Meldingene ligger i databasen til de slettes. Bruk derfor en varig database i produksjon.

### Telefonkalender i vanlig chat (sekretæren)

`POST /api/secretary/chat` og `/api/secretary/chat/stream` tar et valgfritt felt `phoneCalendar` ved siden av `message`. Uten feltet er svaret som før.

```json
{
  "message": "Hva skjer torsdag?",
  "phoneCalendar": {
    "access": "on",
    "timezone": "Europe/Oslo",
    "from": "2026-12-24T00:00:00+01:00",
    "to": "2027-01-30T00:00:00+01:00",
    "events": [
      {"title": "Tannlege", "start": "2027-01-05T10:00:00+01:00", "end": "2027-01-05T11:00:00+01:00", "allDay": false, "location": "Storgata 1"}
    ],
    "truncated": false
  }
}
```

- `access` er `on`, `off` eller `unavailable`. Med `off` og `unavailable` sendes bare `access` og `timezone`. Ukjent verdi regnes som `unavailable`.
- Tidspunkter er ISO-8601 med offset. Heldagsavtaler har grenser på midnatt UTC og eksklusiv sluttdato, som i device-API-et.
- Feltet stopper aldri en melding: flere enn 200 avtaler kortes ned og regnes som avkortet, tittel og sted kuttes på 500 tegn, og et felt som ikke lar seg lese regnes som `unavailable`.
- Sekretæren leser avtalene med verktøyet `readPhoneCalendar` og foreslår nye med `proposePhoneCalendarEvent`. Serveren skriver aldri til kalenderen – brukeren lagrer forslaget selv i appen.
- Avtalelista skrives aldri til applikasjonsloggen, og lista slik den kom fra telefonen lagres ikke. Oppfølgingssvar og agenter har ikke tilgang til kalenderen.
- Avtalene sekretæren leser med verktøyet, lagres i samtaleloggen i databasen sammen med spørsmålet og svaret. De slettes når brukeren tømmer samtalen, og er med som historikk i senere meldinger.
- Når personvernsjekken er på, svarer en EU-modell, samtalen låses til EU når kalenderen er brukt, og ingenting fra kalendersvaret lagres i langtidsminnet. Når den er av, lagres svarteksten der som i andre samtaler.

Svaret kan ha vedlegg, men bare når forespørselen hadde `phoneCalendar`:

| Vedlegg | Når |
|---------|-----|
| `{"type": "event_proposal", "title", "start", "end", "timezone", "allDay", "location"}` | Sekretæren foreslår en avtale. `location` mangler når forslaget ikke har sted. |
| `{"type": "calendar_settings"}` | Brukeren spør om kalenderen mens `access` er `off`. Høyst ett per svar. |

I helt svar ligger vedleggene som egne elementer etter tekstelementet. I strømmen kommer hvert vedlegg som en navngitt hendelse etter tokens og rett før `[DONE]`:

```
data: Jeg foreslår tannlege tirsdag.

event:attachment
data: {"type":"event_proposal","title":"Tannlege","start":"2027-01-05T10:00:00+01:00","end":"2027-01-05T11:00:00+01:00","timezone":"Europe/Oslo","allDay":false,"location":"Storgata 1"}

data: [DONE]
```

### Google OAuth setup (Familieplanleggern)

1. Gå til [Google Cloud Console](https://console.cloud.google.com/) → opprett / velg et prosjekt.
2. Aktiver **Google Calendar API** under `APIs & Services → Library`.
3. Under `APIs & Services → Credentials`, opprett en **OAuth 2.0 Client ID** av type **Web application**.
4. Legg til autorisert redirect URI: `http://localhost:8080/api/google/oauth/callback` (og/eller prod-URL).
5. Kopier **Client ID** og **Client secret** inn i miljøvariablene over.
6. Scopes som brukes: `https://www.googleapis.com/auth/calendar`, `https://www.googleapis.com/auth/calendar.events`, `openid`, `email` (de to siste brukes kun for å hente brukerens e-post fra `id_token`).
7. Generer en AES-256-nøkkel for tokenkryptering: `openssl rand -base64 32` → `GOOGLE_TOKEN_ENC_KEY`. Uten denne bruker appen en volatil in-memory-nøkkel og varsler i logg; tokens overlever da ikke restart.

### Familieplanleggern API

| Metode | Path | Beskrivelse |
|--------|------|-------------|
| `POST` | `/api/google/oauth/start` | Returnerer `{ authUrl, state }`. Åpne `authUrl` i Custom Tab / nettleser. Krever JWT. |
| `GET`  | `/api/google/oauth/callback` | Google redirecter hit. Bytter kode mot tokens, krypterer og lagrer, og 302-redirecter deretter til deep-link med `?status=ok|access_denied|invalid_state|missing_code|insufficient_scope|token_exchange_failed`. Krever *ikke* JWT (browser-hop). |
| `GET`  | `/api/google/oauth/status` | `{ connected, email, timezone }` for innlogget bruker. Krever JWT. |
| `DELETE` | `/api/google/oauth` | Sletter lagrede OAuth-tokens for innlogget bruker. Krever JWT. |
| `POST` | `/api/familie/send` | Send melding til Familieplanleggern (JSON `{ message }`). Returnerer `412 Precondition Failed` hvis brukeren ikke har koblet Google. |
| `POST` | `/api/familie/stream` | SSE-streamet svar (token-for-token). Samme 412-gate som `/send`. |
| `GET`  | `/api/familie/{chatId}/history` | Pagineret chat-historikk. |

### Android deep-link

Etter vellykket OAuth-callback redirecter serveren browseren til `FAMILIE_DEEP_LINK_SUCCESS_URI` (default `familieplanleggern://oauth/done`). Registrer et intent-filter i Android-appen for å fange den og lukke Custom Tab:

```xml
<activity android:name=".OAuthCallbackActivity" android:exported="true">
    <intent-filter android:autoVerify="false">
        <action android:name="android.intent.action.VIEW" />
        <category android:name="android.intent.category.DEFAULT" />
        <category android:name="android.intent.category.BROWSABLE" />
        <data android:scheme="familieplanleggern" android:host="oauth" android:path="/done" />
    </intent-filter>
</activity>
```

Les `status`-query-parameteren (`ok`, `access_denied`, `invalid_state`, `missing_code`, `insufficient_scope`, `token_exchange_failed`) og vis riktig UI. Bruk et eget schema for appen din (f.eks. `no.josefus.familieplanleggern://...`) og sett det via `FAMILIE_DEEP_LINK_SUCCESS_URI`.

### Propose → confirm

Alle mutasjoner (opprette hendelse, opprette kalender, slette hendelse) utføres i to steg:

1. LLM kaller `proposeCreateEvent(...)` (eller tilsvarende). Verktøyet stashe'r handlingen og returnerer en `confirmationToken` + oppsummering.
2. LLM viser oppsummeringen til brukeren og spør "Skal jeg gjøre dette?".
3. Først når brukeren bekrefter eksplisitt, kaller LLM `confirmCreateEvent(confirmationToken)` som faktisk hitter Google.

Tokens er bundet til `(userId, kind)` og er én-gangs med 15 min TTL — en annen bruker kan ikke konsumere tokenet, og det kan heller ikke gjenbrukes for en annen operasjon.

### 3. Run the Application

#### Option A — Maven (local development)
```bash
./mvnw spring-boot:run
```

#### Option B — Docker (standalone)
Build the image and run it, passing your `.env` file:
```bash
docker build -t abuhint .
docker run -p 8080:8080 --env-file .env abuhint
```

Or set individual variables inline:
```bash
docker run -p 8080:8080 \
  -e EASTER_API_KEY=... \
  -e PINECONE_API_KEY=... \
  -e GITHUB_REPO_URL=... \
  -e GITHUB_JOSEFUS_TOKEN=... \
  -e RESEND_API_KEY=... \
  -e RESEND_FROM_EMAIL=... \
  -e GEMINIAI_API_KEY=... \
  -e GCP_PROJECT_ID=... \
  -e GCP_LOCATION=... \
  abuhint
```

To also persist logs on the host:
```bash
docker run -p 8080:8080 --env-file .env -v "$(pwd)/logs:/app/logs" abuhint
```

#### Option C — Docker Compose
Populate your `.env` file with the variables listed above, then:
```bash
docker compose up --build
```

To run in the background:
```bash
docker compose up --build -d
docker compose logs -f   # stream logs
docker compose down      # stop and remove containers
```

### 4. Access the Application
- **H2 Console**: [http://localhost:8080/h2-console](http://localhost:8080/h2-console)
- **LangChain4j Assistant**: Interact with the AI assistant via API endpoints.

---

## 🧩 Key Components

### `LangChain4jAssistant`
- An AI service interface that handles user interactions.
- Responds to user messages and streams tokenized responses.

### `EmailService`
- A Spring component for sending emails using the Resend API.
- Logs success or failure of email delivery.

### `application.yml`
- Centralized configuration for server, database, AI, and email properties.
- See `docs/web-search.md` for web search env and failure modes.
- `familie.*` block holds Google OAuth client + default timezone + AES-GCM token-encryption key. `spring.datasource` / `spring.jpa` default to H2 in-mem; override via `DATASOURCE_*` env vars for Postgres prod.

### `conversation/` and `privacy/` packages
- `ConversationLog` – every conversation per user and assistant in the database, including the EU lock. `ConversationTurns` runs one turn at a time per conversation.
- `PrivacyRouter` – decides whether a turn goes to the ordinary models or the EU models. `PrivacyClassifier` is the check itself.
- `ConversationClearing` – deletes the log, lock, memory and tasks for one assistant.

### Phone calendar in the secretary chat
- `PhoneCalendarTurn` – the phone's calendar for one chat request, read leniently from `phoneCalendar`, plus the attachments collected for the reply. Not persisted itself; events the secretary reads end up in the conversation log.
- `PhoneCalendarTool` – LangChain4j `@Tool`s `readPhoneCalendar` and `proposePhoneCalendarEvent`. Answers `unavailable` outside a live request.
- `ChatAttachment` – `event_proposal` and `calendar_settings`, sent after the reply text by `SecretaryController`.

### `familie/` package
- `DeviceCalendarAssistant` + the `/api/familie/device` endpoints – the Family Planner chat on the phone's calendar, see `docs/device-calendar.md`. The rest of the package is the Google version for older clients.
- `FamilieplanleggernProperties` / `FamilieplanleggernConfiguration` – binds the `familie.*` yml block and wires the `TokenCipher` bean (AES-256-GCM) used to encrypt Google tokens at rest.
- `TokenCipher` + `JpaUserGoogleCredentialStore` – per-user credential persistence. Refresh-tokens never touch the DB in plaintext.
- `GoogleOAuthController` + `GoogleOAuthServiceImpl` – start/callback/status/disconnect endpoints, one-shot state cache, deep-link redirect.
- `GoogleCalendarClient` / `GoogleCalendarClientImpl` – auto-refreshing Calendar v3 facade. Re-persists rotated access tokens on refresh.
- `FamilieplanleggernTool` + `InMemoryProposalStore` – LangChain4j `@Tool` surface with the propose → confirm gate.
- `FamilieplanleggernAssistant` + `FamilieChatService` + `FamilieController` – the agent's @AiService wiring, orchestration, and JWT-gated REST endpoints.

---

## 🐛 Debugging & Logs
- **LangChain4j Logs**: Set to `DEBUG` for detailed request/response logs.
- **Resend Logs**: Captures email API interactions.

---

## 🛡️ Security
- Sensitive keys and tokens are managed via environment variables.
- Avoid hardcoding credentials in the codebase.

---

## 🤝 Contributing
We welcome contributions! Feel free to fork the repo, create a branch, and submit a pull request.

---

## 📜 License
This project is licensed under the MIT License. See the `LICENSE` file for details.

---

## 🎉 Have Fun!
AbuHint is here to make your life easier, whether you're brainstorming ideas, coaching a team, or sending emails. Enjoy the ride! 🚀
