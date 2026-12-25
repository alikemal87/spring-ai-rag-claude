package com.example.rag;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.rag.conversation.ConversationStore;
import com.example.rag.conversation.ConversationStore.Message;
import com.example.rag.conversation.ConversationStore.Role;
import com.example.rag.document.DocumentRepository.DocumentRecord;
import com.example.rag.document.DocumentRepository.Status;
import com.example.rag.document.DocumentService;
import com.example.rag.document.DocumentService.UploadResult;
import com.example.rag.service.IngestionService;
import com.example.rag.service.Retriever;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

/** Upload -> background ingestion -> dedup -> filtered search -> delete, against real containers. */
@SpringBootTest(properties = "rag.retrieval.rerank.enabled=false")   // no Claude calls in this test
@Import(TestcontainersConfig.class)
class DocumentLifecycleIT {

    @Autowired DocumentService documents;
    @Autowired Retriever retriever;
    @Autowired ConversationStore conversations;
    @Autowired JdbcClient jdbc;

    @Test
    void uploadDeduplicateFilterAndDelete() throws IOException {
        byte[] handbook = read("eval/docs/employee-handbook.md");
        byte[] security = read("eval/docs/security-policy.md");

        UploadResult first = documents.upload("handbook.md", handbook);
        assertThat(first.duplicate()).isFalse();
        assertThat(first.document().status()).isEqualTo(Status.PROCESSING);
        UUID handbookId = first.document().id();

        UUID securityId = documents.upload("security.md", security).document().id();

        DocumentRecord ready = awaitReady(handbookId);
        assertThat(ready.chunks()).isPositive();
        awaitReady(securityId);

        // Same bytes under another name: recognized as the same document, not ingested again.
        UploadResult again = documents.upload("copy-of-handbook.md", handbook);
        assertThat(again.duplicate()).isTrue();
        assertThat(again.document().id()).isEqualTo(handbookId);
        assertThat(chunkCount(handbookId)).isEqualTo(ready.chunks().longValue());

        // A password question normally hits the security policy; filtered to the handbook it can't.
        List<Document> filtered = retriever.retrieve("How long must a password be?", 5, List.of(handbookId));
        assertThat(filtered).isNotEmpty()
                .allSatisfy(d -> assertThat(d.getMetadata()).containsEntry(IngestionService.DOCUMENT_ID, handbookId.toString()));
        List<Document> unfiltered = retriever.retrieve("How long must a password be?", 5, List.of());
        assertThat(unfiltered.getFirst().getMetadata()).containsEntry(IngestionService.DOCUMENT_ID, securityId.toString());

        // Delete removes the row and every chunk.
        assertThat(documents.delete(handbookId)).isTrue();
        assertThat(documents.get(handbookId)).isEmpty();
        assertThat(chunkCount(handbookId)).isZero();
        assertThat(retriever.retrieve("parental leave", 5, List.of(handbookId))).isEmpty();
        assertThat(documents.delete(handbookId)).isFalse();
    }

    @Test
    void conversationHistoryKeepsTheLatestTurnsInOrder() {
        UUID conversation = UUID.randomUUID();
        conversations.saveTurn(conversation, "q1", "a1");
        conversations.saveTurn(conversation, "q2", "a2");
        conversations.saveTurn(conversation, "q3", "a3");

        assertThat(conversations.recent(conversation, 4)).containsExactly(
                new Message(Role.USER, "q2"), new Message(Role.ASSISTANT, "a2"),
                new Message(Role.USER, "q3"), new Message(Role.ASSISTANT, "a3"));
        assertThat(conversations.recent(UUID.randomUUID(), 4)).isEmpty();
    }

    private DocumentRecord awaitReady(UUID id) {
        Instant deadline = Instant.now().plus(Duration.ofMinutes(3));
        while (Instant.now().isBefore(deadline)) {
            DocumentRecord doc = documents.get(id).orElseThrow();
            assertThat(doc.status()).as("ingestion error: %s", doc.error()).isNotEqualTo(Status.FAILED);
            if (doc.status() == Status.READY) {
                return doc;
            }
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("Document " + id + " was not ingested in time");
    }

    private long chunkCount(UUID documentId) {
        return jdbc.sql("SELECT count(*) FROM vector_store WHERE metadata::jsonb ->> 'document_id' = ?")
                .param(documentId.toString()).query(Long.class).single();
    }

    private static byte[] read(String path) throws IOException {
        return new ClassPathResource(path).getContentAsByteArray();
    }
}
