# AGENTS.md

This guide is for agentic coding tools working in this repository.
It summarizes build/test commands and local code style expectations.

## Project Snapshot
- Stack: Kotlin 2.3.20, Java 25, Spring Boot 4.1.1, Maven wrapper.
- Source layout: `src/main/kotlin/no/josefus/abuhint`.
- Tests: `src/test/kotlin/no/josefus/abuhint` (JUnit 5 + Mockito).
- External services: OpenAI, Gemini, Sliplane Inference (EU models), Pinecone, Resend, GitHub, Tavily/Brave web search.
- CI: GitHub Actions workflow `.github/workflows/maven.yml` runs `./mvnw clean test` and `./mvnw package` on JDK 25 (matches `Dockerfile`).

## Build, Run, and Test Commands
Use the Maven wrapper (`./mvnw`) from repo root.

### Build
- Clean build (skips nothing): `./mvnw clean package`
- Build without tests: `./mvnw clean package -DskipTests`
- Run the app: `./mvnw spring-boot:run`

### Tests
- Run all tests: `./mvnw test`
- Run a single test class: `./mvnw -Dtest=WebSearchToolTest test`
- Run a single test method: `./mvnw -Dtest=WebSearchToolTest#searchWeb_returns_formatted_results_when_enabled test`
- Run a package of tests (wildcard): `./mvnw -Dtest=*WebSearch* test`

### Lint / Format
- No dedicated lint/format task is configured in `pom.xml`.
- Follow existing Kotlin formatting and IntelliJ defaults.

## Code Style Guidelines
These are inferred from the codebase; keep changes consistent.

### Kotlin and Java Basics
- Kotlin is primary; keep Java 21 compatibility in mind.
- Prefer `val` over `var`; use `var` only when needed.
- Use nullable types (`String?`) only when truly optional.
- Prefer Kotlin stdlib helpers (`takeIf`, `isNullOrBlank`, `trim`, `map`) for clarity.
- Favor concise data classes for DTOs and request/response models.

### Formatting and Layout
- Indentation: 4 spaces.
- Braces on the same line for class and function declarations.
- Leave a blank line between logical sections (imports, annotations, functions).
- Keep lines reasonably short; wrap long argument lists across lines.
- Use trailing commas in multiline argument lists and constructors where already used.

### Imports
- Order: package declaration, blank line, imports, blank line, declarations.
- Prefer explicit imports; wildcard imports are used for Spring annotations in some files and are acceptable when consistent with nearby code.
- Do not reorder imports unless you are touching the file and can keep the style consistent.

### Naming Conventions
- Packages: all lowercase (e.g., `no.josefus.abuhint`).
- Classes/objects: `PascalCase` (e.g., `ChatService`).
- Functions/variables: `camelCase`.
- Test names: backtick-quoted descriptive names are common for unit tests.
- Constants: `UPPER_SNAKE_CASE` only when needed; otherwise prefer `val` in companion objects.

### Spring and DI
- Use constructor injection (`class Foo(private val dep: Dep)`), avoid field injection.
- Use Spring stereotypes: `@Service`, `@RestController`, `@Configuration`.
- Use `@Value` with `lateinit var` for configuration when necessary.
- Keep configuration beans in `configuration/` and service logic in `service/`.

### Error Handling and Logging
- Use `org.slf4j.LoggerFactory.getLogger(Class::class.java)` for logging.
- Log warnings/errors for unexpected conditions; avoid `println`.
- For user-facing responses, return a safe fallback message on errors.
- Avoid swallowing exceptions; wrap only when needed and log the error.

### API and DTOs
- Controllers should return `ResponseEntity` and accept DTOs with `@RequestBody`.
- Keep DTOs in `dto/` and ensure JSON annotations are explicit when needed.
- Prefer explicit `@JsonProperty` for non-standard JSON names.

### Tests
- Use JUnit 5 (`@Test`) and Mockito (`@ExtendWith(MockitoExtension::class)`).
- Prefer clear arrange/act/assert sections; use `assertEquals`, `assertTrue`.
- Keep tests deterministic; mock external services (`WebSearchClient`, GitHub API, etc.).

## Environment and Configuration
- Requires **JDK 25** locally (same as Docker `eclipse-temurin:25` and CI); older JDKs cannot run test bytecode.
- Sensitive values are provided via environment variables (see `README.md`).
- Do not commit secrets or `.env` files.
- `application.yml` (in `src/main/resources`) holds default app config; keep new properties in this file.

## Repository Structure
- `src/main/kotlin/no/josefus/abuhint` app code.
  - `secretary/` – the secretary's tasks and tools. `PhoneCalendarTurn` + `PhoneCalendarTool` let the secretary read the phone's calendar sent in `phoneCalendar` on `/api/secretary/chat` and `/chat/stream`, and propose events as `ChatAttachment`s the user saves in the app. The server never writes to the calendar. Never write event titles, places or times to the application log, and never persist or embed the event list the phone sent. What the secretary reads through the tool is stored in `ConversationLog` until the user clears the conversation. With the privacy check off, the reply text also reaches Pinecone; do not promise otherwise.
  - `conversation/` – `ConversationLog` (the database log and the EU lock) and `ConversationTurns` (one turn at a time). A conversation is identified by user + assistant, not `chatId`.
  - `privacy/` – `PrivacyRouter` chooses the ordinary or the EU models for every turn. A failed check must stop the turn: OpenAI and Gemini are never a fallback. Only approved turns may be stored in Pinecone, and EU model clients must not log requests or responses. `PRIVACY_CHECK_ENABLED` stays off in production until the clients can clear conversations and the privacy check passes its evals, see `README.md`. Run `./mvnw -Dtest=PrivacyEval test` again whenever `CHECK_RULES` or the check model changes, and follow `README.md` on where the report goes. `./mvnw test` and CI skip it because its name does not end in `Test`; without a key it fails. Only the owner may lower its thresholds.
  - `familie/` – Familieplanleggern package. The Android app uses the phone's calendar through `/api/familie/device` (`DeviceCalendarAssistant`, see `docs/device-calendar.md`). The Google version remains for older clients: `TokenCipher` + JPA credential store, Google OAuth service/controller, Google Calendar client, `FamilieplanleggernTool` (propose → confirm), `FamilieplanleggernAssistant` + `FamilieChatService` + `FamilieController`. When adding new Familieplanleggern functionality, keep mutating operations behind the propose/confirm gate and never log plaintext Google tokens.
- `src/test/kotlin/no/josefus/abuhint` tests.
- `docs/` contains behavior/design notes for the chatbot system.
- `assets/` contains images.

## Cursor/Copilot Rules
- No `.cursor/rules/`, `.cursorrules`, or `.github/copilot-instructions.md` found in this repo.

## Practical Tips for Agents
- Use the Maven wrapper for consistency across environments.
- When adding new files, follow the existing package and directory layout.
- Keep changes scoped; avoid formatting unrelated code.
- If adding new external calls, wire them through services/configuration classes.

## Agent skills

### Issue tracker

Issues and specs live as GitHub issues in `tofiksa/abuhint` (public repo; unfixed vulnerabilities go in private security advisories instead). See `docs/agents/issue-tracker.md`.

### Triage labels

The five default labels: `needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`. See `docs/agents/triage-labels.md`.

### Domain docs

Single-context: one `GLOSSARY.md` and `docs/adr/` at the repo root. See `docs/agents/domain.md`.
