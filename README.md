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

## Design decisions

- **Citations are first-class.** Every chunk carries `title`/`source` metadata from
  ingestion to the response, so answers are auditable.
- **Refuse, don't hallucinate.** If no chunk clears the similarity threshold, the
  chat model is never called and the API returns an explicit "I don't know".
- **Profile-based models.** `stub` profile swaps in deterministic offline models;
  the default profile uses OpenAI + pgvector via Spring AI auto-configuration.
  Same service code either way — tests run fully offline in CI.
- **Input guardrails.** Bean validation caps question/document size; retrieval
  `top-k` and threshold are externalised in `application.yml`.
- **Actuator** health/metrics endpoints exposed for production monitoring.

## Roadmap

- [x] Ingestion, chunking, embeddings, vector search, cited answers, guardrails
- [ ] Evaluation harness (faithfulness / answer-relevance scoring on a golden set)
- [ ] Observability: token/cost metrics, retrieval tracing (Micrometer + OpenTelemetry)
- [ ] Hybrid search (BM25 + vector) and re-ranking
- [ ] Streaming responses and conversation memory

## Tests

```bash
mvn test   # fully offline: stub models + in-memory vector store
```

## License

Apache-2.0
