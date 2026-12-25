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
- **Semantic search** over your documents with pgvector (HNSW index, cosine distance)
- **Local embeddings** with Ollama (`nomic-embed-text`), so your documents aren't sent to an embeddings provider
- **Grounded answers** from Claude Opus 5.5, with inline `[1]`, `[2]` citations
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
        QE --> S[Similarity search<br/>top-K chunks]
        E -.-> S
        S --> P[Prompt =<br/>sources + question]
        P --> L[Claude Opus 5.5]
        L --> R[Answer with<br/>citations]
    end
```

1. **Ingestion:** each uploaded file is converted to text, split into chunks, turned into vectors (embeddings), and stored in pgvector together with the source filename.
2. **Query:** the question is embedded with the same model. The closest chunks are retrieved and sent to Claude as numbered sources, and Claude writes an answer that uses only those sources.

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
└── src/main/
    ├── java/com/example/rag/
    │   ├── RagApplication.java
    │   ├── config/
    │   │   ├── AnthropicConfig.java    # AnthropicClient bean
    │   │   └── ClaudeProperties.java   # rag.claude.* settings
    │   ├── service/
    │   │   ├── IngestionService.java   # read → split → embed → store
    │   │   └── RagService.java         # retrieve → prompt → Claude
    │   └── web/
    │       └── RagController.java      # REST endpoints
    └── resources/
        ├── application.yml
        └── static/index.html           # minimal web UI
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

### Upload a document

```bash
curl -F "file=@/path/to/handbook.pdf" http://localhost:8080/api/documents
```

```json
{ "file": "handbook.pdf", "chunks": 42 }
```

### Ask a question

```bash
curl -H "Content-Type: application/json" -d '{"question":"What is the refund policy?","topK":5}' http://localhost:8080/api/ask
```

```json
{
  "answer": "Refunds are available within 30 days of purchase [1], provided the item is unused [2].",
  "sources": [
    { "index": 1, "source": "handbook.pdf", "score": 0.83, "text": "..." },
    { "index": 2, "source": "handbook.pdf", "score": 0.79, "text": "..." }
  ]
}
```

| Field | Type | Required | Description |
|---|---|---|---|
| `question` | string | yes | The question to answer |
| `topK` | integer (1–20) | no, default `5` | How many chunks to retrieve as context |

---

## Configuration

All settings are in [`src/main/resources/application.yml`](src/main/resources/application.yml).

| Property | Default | Description |
|---|---|---|
| `rag.claude.model` | `claude-opus-5-5` | Claude model. Use `claude-haiku-5-5` for cheaper, faster answers. |
| `rag.claude.effort` | `medium` | Reasoning effort: `low`, `medium`, `high`, `xhigh` or `max` |
| `rag.claude.max-tokens` | `16000` | Upper bound on answer length |
| `spring.ai.ollama.embedding.options.model` | `nomic-embed-text` | Embedding model. If you change it, update `dimensions` too. |
| `spring.ai.vectorstore.pgvector.dimensions` | `768` | Must match the embedding model's output size |
| `spring.datasource.url` | `jdbc:postgresql://localhost:5433/rag` | Postgres connection |

---

## Design notes

- **Chunk size (~800 tokens):** large enough to keep a paragraph's meaning together, small enough that several chunks fit comfortably in one prompt. Tune it in `IngestionService` for your documents.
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

- [ ] Stream answers token by token to the UI
- [ ] Use Claude's native citations (documents as `document` blocks) for exact quoted spans
- [ ] Hybrid search (keyword + vector) and a reranking step
- [ ] Deduplicate documents on re-upload and allow deleting them
- [ ] Conversation memory for follow-up questions
- [ ] An evaluation set of questions with known answers, to measure retrieval and answer quality
- [ ] Integration tests with Testcontainers

---

## Contributing

This is a reference project, but issues and pull requests with improvements are welcome.
