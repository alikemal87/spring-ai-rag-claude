package com.example.rag.service;

import java.util.List;
import java.util.UUID;

import com.example.rag.document.DocumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * Ingestion flow: read file -> split into chunks -> embed -> store in pgvector.
 * Embedding happens inside {@link VectorStore#add(List)} using the configured EmbeddingModel.
 */
@Service
public class IngestionService {

    public static final String SOURCE = "source";
    public static final String DOCUMENT_ID = "document_id";

    private static final Logger log = LoggerFactory.getLogger(IngestionService.class);

    private final VectorStore vectorStore;
    private final DocumentRepository documents;
    private final TokenTextSplitter splitter;

    public IngestionService(VectorStore vectorStore, DocumentRepository documents,
                            @Value("${rag.ingestion.chunk-size:800}") int chunkSize) {
        this.vectorStore = vectorStore;
        this.documents = documents;
        // Chunk size in tokens; tune it with the retrieval eval (src/test/.../RetrievalEvalIT).
        this.splitter = TokenTextSplitter.builder()
                .withChunkSize(chunkSize)
                .withMinChunkSizeChars(200)
                .withKeepSeparator(true)
                .build();
    }

    /** Parses, chunks, embeds and stores a file synchronously. Returns the number of chunks. */
    public int ingest(Resource resource, String sourceName, UUID documentId) {
        List<Document> pages = new TikaDocumentReader(resource).read();
        List<Document> chunks = splitter.apply(pages);
        if (chunks.isEmpty()) {
            throw new IllegalArgumentException("No text could be extracted from the file");
        }
        chunks.forEach(chunk -> {
            chunk.getMetadata().put(SOURCE, sourceName);
            chunk.getMetadata().put(DOCUMENT_ID, documentId.toString());
        });

        vectorStore.add(chunks);
        log.info("Ingested '{}' as {} chunks", sourceName, chunks.size());
        return chunks.size();
    }

    /**
     * Runs ingestion in the background (on a virtual thread, see spring.threads.virtual.enabled)
     * and records the outcome on the document row, so uploads return immediately.
     */
    @Async
    public void ingestAsync(UUID documentId, String filename, byte[] content) {
        try {
            Resource resource = new ByteArrayResource(content) {
                @Override
                public String getFilename() {
                    return filename;   // lets Tika use the extension as a format hint
                }
            };
            int chunks = ingest(resource, filename, documentId);
            if (!documents.markReady(documentId, chunks)) {
                // The document was deleted while we were embedding it: don't leave orphan chunks behind.
                deleteChunks(documentId);
            }
        } catch (RuntimeException e) {
            log.warn("Ingestion of '{}' failed", filename, e);
            documents.markFailed(documentId, e.getMessage());
        }
    }

    public void deleteChunks(UUID documentId) {
        vectorStore.delete(new FilterExpressionBuilder().eq(DOCUMENT_ID, documentId.toString()).build());
    }
}
