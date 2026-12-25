package com.example.rag.service;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

/**
 * Ingestion flow: read file -> split into chunks -> embed -> store in pgvector.
 * Embedding happens inside {@link VectorStore#add(List)} using the configured EmbeddingModel.
 */
@Service
public class IngestionService {

    private static final Logger log = LoggerFactory.getLogger(IngestionService.class);

    private final VectorStore vectorStore;
    private final TokenTextSplitter splitter;

    public IngestionService(VectorStore vectorStore) {
        this.vectorStore = vectorStore;
        // ~800-token chunks; tune these once you see how retrieval behaves on your documents.
        this.splitter = TokenTextSplitter.builder()
                .withChunkSize(800)
                .withMinChunkSizeChars(200)
                .withKeepSeparator(true)
                .build();
    }

    public int ingest(Resource resource, String sourceName) {
        List<Document> pages = new TikaDocumentReader(resource).read();
        List<Document> chunks = splitter.apply(pages);
        chunks.forEach(chunk -> chunk.getMetadata().put("source", sourceName));

        vectorStore.add(chunks);
        log.info("Ingested '{}' as {} chunks", sourceName, chunks.size());
        return chunks.size();
    }
}
