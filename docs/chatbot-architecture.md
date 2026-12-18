# Chatbot architecture

## Conversations and history

The protected `/chat` workspace uses `conversations` and `messages` from Flyway V1. Conversation operations use the authenticated user UUID in the ownership predicate, including for administrators. Archive keeps the conversation readable and disables new sends. Delete uses the existing cascades for messages and any associated chat insights. Future reports must handle missing source conversations before publishing, and define whether to delete or recompute reports already affected by a source deletion.

Conversation lists use offset pages ordered by `updated_at DESC, id DESC`. Activity between list requests can move a conversation between pages. Message history uses an exclusive cursor on `(created_at, id)` and returns each fetched page in chronological order. It remains stable when newer messages are inserted. The first untouched default-title conversation receives a local date-based title. Custom titles and titles explicitly updated after creation are preserved, and message text is never used for an automatic title.

## Sending and retries

The client supplies a UUID `Idempotency-Key`. The backend derives two separate message IDs with SHA-256 from the conversation, key, and sender. The existing primary key and the saved content support replay after restart. A committed key with the same content returns the existing pair. A committed key with different content returns 409. A failed request does not reserve a durable key because it writes no pair.

Each instance has a bounded concurrent-send limit and one in-memory claim per conversation. Before dispatch, the backend verifies current consent, ownership, status, and the prepared conversation revision. The provider call runs with no database transaction or row lock. To finalize, the service locks the account row, verifies the same consent revisions, rechecks the conversation and its revision, then inserts both messages and updates the conversation in one transaction. Deleted accounts or conversations cannot be recreated by a late reply. Withdrawal followed by re-grant changes the consent revision, so it cannot authorize saving a reply prepared under the previous grant.

The last database check and network dispatch are separate operations. Consent can change in that interval or after dispatch. The app cannot recall an external request already sent. The final locked check prevents persisting the resulting reply after the consent change.

The in-memory claim resets on restart and is local to one process. With multiple instances, two requests may reach Groq before one commits. The durable IDs deduplicate the same key at commit, and the revision check rejects a competing turn prepared against old history. Timeout or restart can cause another external attempt when the client retries. There is no automatic provider retry or exactly-once external execution guarantee.

## Groq and context

Spring RestClient sends non-streaming Chat Completions requests to the server-configured Groq base URL. The default model is `openai/gpt-oss-120b`. The app sends `max_completion_tokens`, temperature, and `include_reasoning: false` for GPT-OSS models. Only a completed final assistant content field is read. Reasoning and provider errors are kept out of the browser. HTTPS is required for external calls, redirects are rejected, and the configured connection and read timeouts and a 64 KiB response cap bound the REST exchange. HTTP loopback is available outside the production profile for a local mock. [Groq Chat API](https://console.groq.com/docs/api-reference) · [Groq reasoning options](https://console.groq.com/docs/reasoning#gpt-oss-models)

Each request uses the server prompt at `prompts/wellness-prompt-v1.txt`, up to 20 recent historical messages in complete pairs and up to 16,000 historical characters by default, then the current message. Context is scoped to the same conversation. Messages are ordered oldest to newest. The app reserves bytes for the prompt and current message, plus configured completion tokens and framing headroom, before adding history. This is a conservative estimate for byte-based tokenizers. Set `CHAT_MODEL_CONTEXT_TOKENS` to match any alternate model. An input that cannot fit the configured budget is rejected. The app avoids resending past turns identified as explicit self-harm risk.

Provider input excludes account metadata and data from other features. Pattern-based redaction masks recognizable email addresses, tokens and labelled secrets in conversation text. It cannot identify all personal information or secrets in free text. The participant's saved message remains the text they entered.

## Failures and limits

Default limits are five admitted message attempts in a UTC minute, thirty in a UTC day, and four in-flight sends per instance. Provider failures count toward the limit. Completed replays return without a new counted attempt. A capped map is used for per-user counters. Counters reset on restart. Distributed deployments need coordination across instances, and these limits cannot guarantee free-tier operation.

Invalid or incomplete replies return 502. A missing key, a provider authentication failure or unavailability returns a generic 503. Timeouts return 504, and local limits or provider throttling return 429 with `Retry-After`. A failed send leaves the browser draft available for explicit retry. Unsafe output is replaced with a locally controlled reply. [Safety design](ai-safety.md)
