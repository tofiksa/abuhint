# Chatbot Conversation Pipeline (Inventory)

- **Endpoints**
  - `/api/secretary/chat` → `SecretaryChatService` (Pinecone memory prep) → `SecretaryAssistant` (OpenAI model). Delegates tasks to agents, including the coach (`LangChain4jAssistant`). Reads the phone's calendar from the optional `phoneCalendar` field with `PhoneCalendarTool` (see `README.md`); the event list is never stored or embedded, but the reply text is stored like any other reply.
  - `/api/tech-advisor/chat` → `ChatService.processGeminiChat` (Gemini model via `TechAdvisorAssistant`).
  - `chatId` is required for both: missing or empty gives 400.

- **Personas & Tools**
  - `LangChain4jAssistant`: Norwegian coach persona with backstory; tools `emailService` and `powerPointTool`; chat memory provider enabled.
  - `TechAdvisorAssistant`: developer persona, Gemini model, chat memory provider enabled.

- **Context Retrieval (pre-call)**
  - `ConcretePineconeChatMemoryStore.retrieveFromPineconeWithTokenLimit` searches Pinecone index `paaskeeggjakt`, namespace = the memory key built from user and `chatId`, top 50, minScore 0.3.
  - Formats matches as “Previous relevant conversation context:” text block, then appends `User: <message>`.
  - Token cap: 8,192 (approx char/4 tokenizer); trims oldest included matches when exceeded.

- **Memory Store (LLM chat memory)**
  - `LangChain4jConfiguration.chatMemoryProvider` builds `MessageWindowChatMemory` (max 100 messages) backed by `PineconeChatMemoryStore`.
  - `updateMessages` stores each message as `TYPE: content` embedding; caches in-memory; attempts best-effort reload via reflective search.

- **Other notes**
  - No summarization or distillation of long histories beyond window/token trimming.

