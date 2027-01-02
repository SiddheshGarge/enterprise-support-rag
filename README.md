# enterprise-support-rag

A production-style RAG (retrieval-augmented generation) support assistant built with
**Spring Boot + Spring AI**: ingest support documents, chunk and embed them into a
vector store, then answer questions grounded in retrieved context — with citations
and a hard "I don't know" guardrail when the documents don't cover the question.

It mirrors the architecture of enterprise AI support systems (ingestion → embeddings
→ vector search → grounded generation → citations) in a small, readable codebase.

## Architecture

```mermaid
flowchart LR
    A[POST /api/documents] --> B[IngestionService<br/>TokenTextSplitter chunking]
    B --> C[EmbeddingModel]
    C --> D[(VectorStore<br/>pgvector / in-memory stub)]
    E[POST /api/chat] --> F[RagChatService<br/>similarity search]
    F --> D
    F -->|hits above threshold| G[Grounded prompt]
    G --> H[ChatModel]
    H --> I[Answer + citations]
    F -->|no relevant hits| J["I don't know"]
```

## Run it

### Offline stub mode (no API key, no Docker)

Deterministic hash embeddings, a stub chat model and an in-memory vector store —
ideal for trying the API and running tests:

```bash
mvn spring-boot:run -Dspring-boot.run.profiles=stub
```

```bash
curl -X POST localhost:8080/api/documents -H 'Content-Type: application/json' -d '{
  "title": "Leave Policy", "source": "kb/leave.md",
  "content": "Employees get 24 days of annual leave. Apply in the HR portal at least 5 days ahead."}'

curl -X POST localhost:8080/api/chat -H 'Content-Type: application/json' \
  -d '{"question": "How many days of annual leave do employees get?"}'
# -> {"answer": "...", "citations": [{"title": "Leave Policy", "source": "kb/leave.md"}]}
```

### Real mode (OpenAI + pgvector)

```bash
docker compose up -d          # pgvector on localhost:5432
export OPENAI_API_KEY=sk-...
mvn spring-boot:run
```

## API

| Endpoint | Request | Response |
|---|---|---|
| `POST /api/documents` | `{"title", "source", "content"}` — all required, `content` ≤ 200,000 chars | `202 {"title", "chunksIndexed"}` |
| `POST /api/chat` | `{"question"}` — required, ≤ 2,000 chars | `200 {"answer", "citations": [{"title", "source"}]}` |
| `GET /api/health` | — | `200 {"status": "UP"}` |

Invalid requests (blank fields, oversized question/content) fail Bean Validation
and return `400`. When no retrieved chunk clears the similarity threshold,
`/api/chat` returns `200` with an explicit "I don't know based on the available
documents." answer and an empty `citations` list — the chat model is not called.
Citations are de-duplicated by title/source, so several chunks from one document
produce a single citation.

## Configuration

| Property | Default | Purpose |
|---|---|---|
| `supportrag.retrieval.top-k` | `4` | Max chunks retrieved per question (must be ≥ 1) |
| `supportrag.retrieval.similarity-threshold` | `0.5` (`0.1` in `stub` profile) | Minimum cosine similarity for a chunk to count as relevant (must be 0.0–1.0) |
| `spring.ai.openai.chat.options.model` | `gpt-4o-mini` | Chat model (real mode) |
| `spring.ai.openai.embedding.options.model` | `text-embedding-3-small` | Embedding model (real mode) |
| `spring.ai.vectorstore.pgvector.*` | HNSW, cosine, 1536 dims | pgvector index settings (real mode) |

Actuator `health`, `info` and `metrics` endpoints are exposed under
`/actuator/`. The `stub` profile excludes the OpenAI, pgvector and datasource
auto-configurations and substitutes deterministic hash embeddings (256-dim
bag-of-words), a fixed-response chat model and an in-memory vector store.

## Design decisions

- **Citations are first-class.** Every chunk carries `title`/`source` metadata from
  ingestion to the response, so answers are auditable.
- **Refuse, don't hallucinate.** If no chunk clears the similarity threshold, the
  chat model is never called and the API returns an explicit "I don't know".
- **Profile-based models.** `stub` profile swaps in deterministic offline models;
  the default profile uses OpenAI + pgvector via Spring AI auto-configuration.
  Same service code either way — tests run fully offline in CI.
- **Input guardrails.** Bean validation caps question/document size; retrieval
  `top-k` and threshold are externalised in `application.yml` and validated at
  startup, so a misconfigured value fails fast instead of silently retrieving
  nothing (or everything).
- **Chunking.** Ingestion splits each document with Spring AI's
  `TokenTextSplitter` (400-token chunks, 100-char minimum) and stamps every
  chunk with the document's `title`/`source` metadata before indexing, so a
  retrieved chunk always knows which document it came from. The ingest
  response reports the real number of chunks handed to the vector store.
- **Actuator** health/metrics endpoints exposed for production monitoring.

## Project layout

```
src/main/java/io/github/siddheshgarge/supportrag/
  api/         SupportController — /api/documents, /api/chat, /api/health
  ingestion/   IngestionService — chunk, stamp metadata, index
  rag/         RagChatService — similarity search, grounded prompt, citations
  eval/        EvalHarness, GoldenSetLoader, FaithfulnessScorer, EvalCase
  config/      StubModelConfig — offline stub models (stub profile)
src/main/resources/
  application.yml        real mode: OpenAI + pgvector, retrieval settings
  application-stub.yml   stub profile: offline models, lower threshold
  eval/golden-set.jsonl  sample golden set for the eval harness
```

## Evaluation

`eval/EvalHarness` runs a golden set of `EvalCase`s through the real
`RagChatService` and scores every answer deterministically — no LLM judge, so
results reproduce offline and in CI:

- **Citation recall** — fraction of expected document titles actually cited.
- **Answer-term coverage** — fraction of expected terms present in the answer
  (case-insensitive).
- **Refusal correctness** — the service refuses exactly on the cases the
  documents do not cover, and answers the ones they do.
- **Faithfulness** — fraction of the answer's content terms (stopwords
  removed, case-insensitive, simple plurals normalised) present in the
  retrieved chunks, with the unsupported terms listed per case. It is a
  lexical proxy, not an LLM judge: honest paraphrase scores below 1.0, so it
  is a regression signal to triage, not a hard gate.

A case passes only when citation recall, answer-term coverage and refusal
correctness are perfect **and** the answer contains no number absent from the
retrieved context — a hallucinated figure (30 days when the policy says 24)
has no innocent explanation, unlike a synonym. Partial scores and the missing
citations/terms are reported per case, and the report aggregates pass rate and
mean scores with a one-line `summary()` for CI logs. Answering a refusal case
scores zero — that is the hallucination the guardrail exists to prevent. The
retrieved chunk text travels on the internal `Answer` record for scoring; the
API response still exposes only the answer and its citations.

Cases live in a JSON Lines golden set (`src/main/resources/eval/golden-set.jsonl`,
one case per line, `#` comments allowed) loaded by `eval/GoldenSetLoader`, so
growing the set is a reviewable file change, not a code change. Loading is
strict: unknown fields, wrong types, invalid cases and duplicate questions fail
with the line number, because a silently skipped case would quietly change what
the score means.

## Roadmap

- [x] Ingestion, chunking, embeddings, vector search, cited answers, guardrails
- [x] Evaluation harness — citation recall / answer-term coverage / refusal
  correctness / faithfulness scoring and JSONL golden-set loading
- [ ] Observability: token/cost metrics, retrieval tracing (Micrometer + OpenTelemetry)
- [ ] Hybrid search (BM25 + vector) and re-ranking
- [ ] Streaming responses and conversation memory

## Tests

```bash
mvn test   # fully offline: stub models + in-memory vector store
```

46 tests, no network or API key needed. Coverage by area: ingestion chunking
and per-chunk metadata, the refusal guardrail (chat model never called below
threshold), citation de-duplication, retrieval-setting propagation and startup
validation, API validation (blank/oversized input returns `400`), and the eval
harness (citation recall, answer-term coverage, refusal correctness,
faithfulness, strict golden-set loading).

## License

Apache-2.0
