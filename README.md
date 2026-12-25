# RAG Demo: Spring Boot + Spring AI + Claude

A small, readable **Retrieval-Augmented Generation (RAG)** application in Java. You upload your documents, then ask questions about them in plain language. The answers are written by Claude and grounded in your own files, with numbered citations back to the passages they came from.

Use it as a reference for how the pieces of a RAG pipeline fit together in a modern Spring Boot app: document parsing, chunking, embeddings, vector search and LLM generation.

![Java](https://img.shields.io/badge/Java-21-orange)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2-brightgreen)
![Spring AI](https://img.shields.io/badge/Spring%20AI-2.1-brightgreen)
![Claude](https://img.shields.io/badge/LLM-Claude%20Opus%205.5-blueviolet)
![pgvector](https://img.shields.io/badge/Vector%20DB-pgvector-blue)

---

## Features

- **Upload almost any document**, including PDF, DOCX, TXT, Markdown and HTML (parsed with Apache Tika)
- **Hybrid search**: pgvector semantic search (HNSW, cosine) plus Postgres full-text keyword search, merged with Reciprocal Rank Fusion, so exact terms like error codes and version numbers are found too
- **Optional LLM reranking** with Claude Haiku 5.5
- **Retrieval eval** with a golden question set that measures hit@k and MRR, so changes are judged by numbers
- **Integration tests** against real pgvector and Ollama containers (Testcontainers)
- **Local embeddings** with Ollama (`nomic-embed-text`), so your documents aren't sent to an embeddings provider
- **Grounded answers** from Claude Opus 5.5, with inline `[1]`, `[2]` citations
- **Streaming answers** over Server-Sent Events, so text appears as Claude writes it
- **Conversation memory**: follow-up questions ("what about the Heavy model?") are rewritten into standalone search queries, and earlier turns are given to Claude as context
- **Document management**: background ingestion with status tracking, duplicate detection by content hash, listing and deleting
- **Search within chosen documents** by filtering on document metadata
- **Honest "I don't know"**: the model is told to say so when the answer isn't in your documents
- **Refusal fallback**: if Claude's safety classifiers decline a request, the API retries it on a fallback model
- **REST API plus a tiny web UI** for trying it out in the browser
- **One-command infrastructure** with Docker Compose

---

## How it works

A RAG system has two flows. **Ingestion** prepares your documents once. **Querying** runs on every question.

```mermaid
flowchart LR
    subgraph Ingestion
        A[Upload file] --> B[Tika<br/>extract text]
        B --> C[TokenTextSplitter<br/>~800-token chunks]
        C --> D[Ollama<br/>nomic-embed-text]
        D --> E[(PostgreSQL<br/>+ pgvector)]
    end

    subgraph Query
        Q[Question] --> QE[Ollama<br/>embed question]
        Q --> KW[Postgres<br/>full-text search]
        QE --> S[Vector search]
        E -.-> S
        E -.-> KW
        S --> F[Reciprocal<br/>Rank Fusion]
        KW --> F
        F --> RR[Rerank<br/>optional, Haiku]
        RR --> P[Prompt =<br/>top-K sources + question]
        P --> L[Claude Opus 5.5]
        L --> R[Answer with<br/>citations]
    end
```

1. **Ingestion:** each uploaded file is converted to text, split into chunks, turned into vectors (embeddings), and stored in pgvector together with the source filename. Postgres also indexes each chunk's words for keyword search.
2. **Query:** the question goes through two searches: vector search finds chunks with similar *meaning*, keyword search finds chunks with the same *words*. The two ranked lists are merged, optionally reranked by a fast Claude model, and the top chunks are sent to Claude as numbered sources. Claude writes an answer that uses only those sources.

---

## Tech stack

| Layer | Technology | Why |
|---|---|---|
| Language / runtime | Java 21 | Current LTS release |
| Framework | Spring Boot 4.2 | Familiar, production-grade foundation |
| AI framework | Spring AI 2.1 | `VectorStore`, `EmbeddingModel` and document readers with Spring auto-configuration |
| Document parsing | Apache Tika (`spring-ai-tika-document-reader`) | One reader for many file formats |
| Chunking | Spring AI `TokenTextSplitter` | Token-aware splitting, so chunks fit the embedding model |
| Embeddings | Ollama + `nomic-embed-text` (768-dim) | Free, local and private |
| Vector store | PostgreSQL 17 + pgvector | Plain Postgres you already know, with no extra database |
| LLM | Claude Opus 5.5 via the [official Anthropic Java SDK](https://github.com/anthropics/anthropic-sdk-java) | Strong reasoning, reliable citations, configurable effort |
| Infrastructure | Docker Compose | Postgres and Ollama with one command |

**Why call Claude with the Anthropic SDK directly instead of Spring AI's chat abstraction?** The official SDK supports newer API features as soon as they ship, such as effort control and server-side refusal fallbacks. Spring AI is used where it adds the most value: embeddings, the vector store and document readers.

---

## Project structure

```
spring-ai-rag-claude/
├── docker-compose.yml                  # PostgreSQL + pgvector, Ollama
├── pom.xml
└── src/
    ├── main/
    │   ├── java/com/example/rag/
    │   │   ├── RagApplication.java
    │   │   ├── config/
    │   │   │   ├── AnthropicConfig.java         # AnthropicClient bean
    │   │   │   ├── ClaudeProperties.java        # rag.claude.* settings
    │   │   │   ├── RetrievalProperties.java     # rag.retrieval.* settings
    │   │   │   └── ConversationProperties.java  # rag.conversation.* settings
    │   │   ├── document/
    │   │   │   ├── DocumentRepository.java      # documents table
    │   │   │   └── DocumentService.java         # upload (dedup), list, delete
    │   │   ├── conversation/
    │   │   │   ├── ConversationStore.java       # chat history in Postgres
    │   │   │   └── QueryRewriter.java           # follow-up → standalone query
    │   │   ├── service/
    │   │   │   ├── IngestionService.java        # read → split → embed → store (async)
    │   │   │   ├── Retriever.java               # vector + keyword search, RRF, filters
    │   │   │   ├── Reranker.java                # optional LLM reranking
    │   │   │   └── RagService.java              # rewrite → retrieve → Claude (blocking or streaming)
    │   │   └── web/
    │   │       ├── DocumentController.java      # /api/documents
    │   │       └── AskController.java           # /api/ask, /api/ask/stream (SSE)
    │   └── resources/
    │       ├── application.yml
    │       ├── db/migration/                    # Flyway: vector table, full-text, documents, chat
    │       └── static/index.html                # web UI: documents panel + streaming chat
    └── test/
        ├── java/com/example/rag/
        │   ├── TestcontainersConfig.java        # pgvector + Ollama containers
        │   ├── DocumentLifecycleIT.java         # upload, dedup, filter, delete, history
        │   ├── StreamingApiIT.java              # SSE wire format over HTTP
        │   ├── eval/RetrievalEvalIT.java        # retrieval eval (hit@k, MRR)
        │   └── service/                         # unit tests
        └── resources/eval/
            ├── docs/                         # sample corpus (fictional company)
            └── golden.json                   # questions with known answer passages
```

---

## Getting started

### Prerequisites

- **JDK 21** (for example `brew install --cask temurin@21`)
- **Maven 3.9+**, or the Maven bundled with IntelliJ IDEA
- **Docker** (Docker Desktop or similar)
- **A Claude Console account** with API credits at [platform.claude.com](https://platform.claude.com). This is separate from a claude.ai subscription.

### 1. Clone the repository

```bash
git clone https://github.com/alikemal87/spring-ai-rag-claude.git
```

```bash
cd spring-ai-rag-claude
```

### 2. Start PostgreSQL and Ollama

```bash
docker compose up -d
```

Postgres is exposed on host port **5433**, so it doesn't clash with a local Postgres on 5432. Ollama runs on **11434**.

### 3. Set up Claude credentials

**Option A: sign in with the `ant` CLI (recommended, no key to manage)**

```bash
brew install anthropics/tap/ant
```

```bash
ant auth login
```

The SDK picks up this sign-in automatically.

**Option B: use an API key.** Create a key at [platform.claude.com/keys/api-keys](https://platform.claude.com/keys/api-keys), then:

```bash
export ANTHROPIC_API_KEY=your-key-here
```

> If you run the app from IntelliJ, add `ANTHROPIC_API_KEY` under **Run → Edit Configurations → Environment variables**. An IDE launched from the Dock doesn't read `~/.zshrc`.

### 4. Run the application

```bash
mvn spring-boot:run
```

Or run `RagApplication` from your IDE. On the first start, Ollama downloads the `nomic-embed-text` model (about 270 MB) automatically, so give it a minute.

### 5. Try it

Open **http://localhost:8080**, upload a document and ask a question about it.

---

## API

### Documents

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/documents` | Upload a file (multipart field `file`). Returns `202 Accepted` with status `PROCESSING`; ingestion runs in the background. Identical content returns the existing document with `200` and `"duplicate": true`. |
| `GET` | `/api/documents` | List documents with status (`PROCESSING`, `READY`, `FAILED`), chunk count and any error |
| `GET` | `/api/documents/{id}` | One document; poll it until `READY` |
| `DELETE` | `/api/documents/{id}` | Delete a document and all of its chunks |

```bash
curl -F "file=@/path/to/handbook.pdf" http://localhost:8080/api/documents
```

```json
{
  "document": { "id": "6f1c…", "filename": "handbook.pdf", "status": "PROCESSING", "chunks": null, "...": "..." },
  "duplicate": false
}
```

### Ask a question

```bash
curl -H "Content-Type: application/json" -d '{"question":"What is the refund policy?"}' http://localhost:8080/api/ask
```

```json
{
  "answer": "Refunds are available within 30 days of purchase [1], provided the item is unused [2].",
  "sources": [
    { "index": 1, "source": "handbook.pdf", "documentId": "6f1c…", "score": 0.032, "text": "..." },
    { "index": 2, "source": "handbook.pdf", "documentId": "6f1c…", "score": 0.031, "text": "..." }
  ],
  "conversationId": "a8e2…",
  "retrievalQuery": "What is the refund policy?"
}
```

| Field | Type | Required | Description |
|---|---|---|---|
| `question` | string | yes | The question to answer |
| `topK` | integer (1–20) | no, default `5` | How many chunks to retrieve as context |
| `conversationId` | UUID | no | Send the `conversationId` from a previous answer to ask a follow-up question. Omit to start a new conversation. |
| `documentIds` | UUID array | no | Search only these documents. Omit or leave empty to search all. |

`retrievalQuery` shows what was actually searched for. For a follow-up like *"and for the Heavy model?"* it is the rewritten standalone question.

### Stream the answer

`POST /api/ask/stream` takes the same body and returns Server-Sent Events:

```bash
curl -N -H "Content-Type: application/json" -d '{"question":"What is the refund policy?"}' http://localhost:8080/api/ask/stream
```

| Event | Data | Meaning |
|---|---|---|
| `start` | `{conversationId, retrievalQuery, sources}` | Retrieval is done; sources are known before the answer starts |
| `thinking` | `{}` | Claude is reasoning before it writes (Opus 5.5 always does) |
| `delta` | `{text}` | The next piece of the answer (repeated) |
| `done` | `{conversationId}` | Answer complete and saved to the conversation |
| `refused` | `{message}` | Claude declined; discard the text received so far |
| `error` | `{message}` | Something went wrong |

The web UI uses this endpoint. Browsers' `EventSource` only supports GET, so the UI reads the stream from `fetch()` instead.

---

## Configuration

All settings are in [`src/main/resources/application.yml`](src/main/resources/application.yml).

| Property | Default | Description |
|---|---|---|
| `rag.claude.model` | `claude-opus-5-5` | Claude model. Use `claude-haiku-5-5` for cheaper, faster answers. |
| `rag.claude.effort` | `medium` | Reasoning effort: `low`, `medium`, `high`, `xhigh` or `max` |
| `rag.claude.max-tokens` | `16000` | Upper bound on answer length |
| `rag.retrieval.mode` | `hybrid` | `hybrid` (vector + keyword, fused with RRF) or `vector` (vector only) |
| `rag.retrieval.candidates` | `20` | Results taken from each search before fusing and reranking |
| `rag.retrieval.rrf-k` | `60` | Reciprocal Rank Fusion constant |
| `rag.retrieval.rerank.enabled` | `false` | Rerank candidates with a fast Claude model (one extra API call per question) |
| `rag.retrieval.rerank.model` | `claude-haiku-5-5` | Model used for reranking |
| `rag.ingestion.chunk-size` | `800` | Chunk size in tokens |
| `rag.conversation.max-history-messages` | `10` | Earlier messages (5 question/answer pairs) given to Claude for follow-ups |
| `rag.conversation.rewrite-model` | `claude-haiku-5-5` | Model that rewrites follow-up questions into standalone search queries |
| `spring.ai.ollama.embedding.options.model` | `nomic-embed-text` | Embedding model. If you change it, update `dimensions` too. |
| `spring.ai.vectorstore.pgvector.dimensions` | `768` | Must match the embedding model's output size |
| `spring.datasource.url` | `jdbc:postgresql://localhost:5433/rag` | Postgres connection |

---

## Testing and evaluation

```bash
mvn test
```

Runs the fast unit tests (query building, rank fusion, reranker parsing). No Docker needed.

```bash
mvn verify
```

Also runs the **retrieval eval** against real pgvector and Ollama containers started by Testcontainers (Docker required; the first run downloads the images and embedding model). It ingests a small sample corpus about a fictional company ([`src/test/resources/eval/docs`](src/test/resources/eval/docs)) and asks 36 questions from [`golden.json`](src/test/resources/eval/golden.json). Each question names the passage that answers it. The eval makes no Claude calls, so it is free to run.

Current results (18 chunks, top-10 retrieved per question):

| Mode | hit@1 | hit@3 | hit@5 | MRR |
|---|---|---|---|---|
| Vector only | 69.4% | 91.7% | 100% | 0.812 |
| **Hybrid (vector + keyword, RRF)** | **86.1%** | **97.2%** | **100%** | **0.918** |

*hit@k* is the share of questions whose answer passage is in the top k results. *MRR* (mean reciprocal rank) is 1.0 when the answer is always ranked first. The biggest gains are on exact-term questions such as error codes and version numbers. The test fails if hybrid search drops below vector-only search or below fixed thresholds, so it doubles as a regression guard when you change chunking, the embedding model or the retrieval code.

To compare with reranking as well (calls Claude Haiku 5.5, about 36 small requests):

```bash
mvn verify -Deval.rerank=true
```

To evaluate on your own data, replace the documents and questions with your own. Even 20–30 real questions tell you far more than trying queries by hand.

---

## Design notes

- **Chunk size (~800 tokens):** large enough to keep a paragraph's meaning together, small enough that several chunks fit comfortably in one prompt. Tune it with `rag.ingestion.chunk-size`, and check the effect with the eval.
- **Why hybrid search:** embeddings capture meaning but are weak at exact tokens. A question like *"What does ERR-4072 mean?"* can retrieve the chunk about a *different* error code because the two look alike to the embedding model. Postgres full-text search matches the literal token. Both run against the same table, with no extra infrastructure.
- **Reciprocal Rank Fusion:** cosine similarity and `ts_rank` are on different scales, so the two result lists are merged by rank instead of score: each chunk scores `Σ 1 / (60 + rank)`. Chunks found by both searches rise to the top.
- **Keyword query building:** the question is tokenized in Java, stopwords are dropped and the remaining words are OR-ed (`fix | err-4072 | deployments:*`). Only letters, digits and hyphens survive, so user input can't inject `tsquery` syntax. The `simple` text-search configuration is used so it works the same for English, Turkish and codes.
- **Reranking:** a fast model reads the question with all candidates at once and orders them. If the call fails, the original order is kept. It's off by default because it adds latency and cost; turn it on if the eval shows it helps on your documents.
- **Follow-up questions:** retrieval can't search for "what about the second one?", so a fast model first rewrites it into a standalone query using the conversation. Claude then gets the earlier questions and answers as plain-text turns. Only the current turn carries sources, so citation numbers always refer to the latest sources. The rewrite is skipped on the first question of a conversation, and any failure falls back to the original question.
- **Background ingestion:** parsing and embedding a large PDF can take a while, so uploads return `202 Accepted` right away and the work runs on a virtual thread (`spring.threads.virtual.enabled`). The file bytes are copied before the request ends, because the multipart temp file is deleted afterwards. If a document is deleted mid-ingestion, its chunks are removed as soon as embedding finishes.
- **Duplicate detection:** the SHA-256 of the file bytes is stored with a unique constraint, so the same file uploaded twice, even at the same moment or under a different name, is only indexed once. A failed upload can be retried by uploading it again.
- **Streaming and refusals:** with server-side fallbacks, a refusal partway through is retried on the same stream and the text keeps coming. If the final result is still a refusal, a `refused` event tells the client to discard the partial answer, and nothing is saved to the conversation.
- **Schema with Flyway:** the vector table and the generated `tsvector` column are created by migrations in `db/migration` instead of Spring AI's `initialize-schema`. Existing databases are baselined automatically.
- **Prompt design:** the sources are placed in a `<sources>` block and numbered. The system prompt tells Claude to answer only from them, cite them inline, and admit when the answer isn't there. This is what keeps answers grounded.
- **Effort:** Claude Opus 5.5 always reasons before answering. `effort` controls how much. `medium` is a good balance for Q&A; raise it for harder analytical questions.
- **Refusal handling:** requests use the server-side fallback beta (`fallbacks: "default"`), and the code checks `stop_reason == refusal` before reading the answer.

---

## Troubleshooting

| Problem | Cause and fix |
|---|---|
| `401 x-api-key header is required` | No Claude credentials found. Run `ant auth login`, or set `ANTHROPIC_API_KEY` (in the IDE run configuration if you start the app from an IDE). |
| `credit balance is too low` | Your credentials work, but the Console organization needs credits. Add them under **Billing** at platform.claude.com. |
| `Bind for 0.0.0.0:5433 failed: port is already allocated` | Something else is using the port. Change the host port in `docker-compose.yml` and `spring.datasource.url`. |
| Slow first start | Ollama is downloading the embedding model. This only happens once. |
| Duplicate results after re-uploading | Uploading the same file twice stores its chunks twice. Reset with `docker compose down -v`. |

---

## Roadmap ideas

- [x] Hybrid search (keyword + vector) and a reranking step
- [x] An evaluation set of questions with known answers, to measure retrieval quality
- [x] Integration tests with Testcontainers
- [x] Stream answers token by token to the UI
- [x] Deduplicate documents on re-upload and allow deleting them
- [x] Conversation memory for follow-up questions
- [x] Search within selected documents
- [ ] Use Claude's native citations (documents as `document` blocks) for exact quoted spans
- [ ] Authentication and per-user documents and conversations
- [ ] Answer-quality eval (faithfulness of answers to their sources)
- [ ] Contextual retrieval: prepend LLM-written context to each chunk before embedding

---

## Contributing

This is a reference project, but issues and pull requests with improvements are welcome.
