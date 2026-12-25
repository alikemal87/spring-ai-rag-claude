package com.example.rag.document;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class DocumentRepository {

    public enum Status { PROCESSING, READY, FAILED }

    public record DocumentRecord(UUID id, String filename, String contentHash, Long sizeBytes, Status status,
                                 Integer chunks, String error, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    private static final String COLUMNS =
            "id, filename, content_hash, size_bytes, status, chunks, error, created_at, updated_at";

    private final JdbcClient jdbc;

    public DocumentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public DocumentRecord insertProcessing(String filename, String contentHash, long sizeBytes) {
        return jdbc.sql("""
                        INSERT INTO documents (filename, content_hash, size_bytes, status)
                        VALUES (?, ?, ?, 'PROCESSING')
                        RETURNING %s""".formatted(COLUMNS))
                .params(filename, contentHash, sizeBytes)
                .query(DocumentRecord.class)
                .single();
    }

    public Optional<DocumentRecord> findById(UUID id) {
        return jdbc.sql("SELECT %s FROM documents WHERE id = ?".formatted(COLUMNS))
                .param(id).query(DocumentRecord.class).optional();
    }

    public Optional<DocumentRecord> findByHash(String contentHash) {
        return jdbc.sql("SELECT %s FROM documents WHERE content_hash = ?".formatted(COLUMNS))
                .param(contentHash).query(DocumentRecord.class).optional();
    }

    public List<DocumentRecord> findAll() {
        return jdbc.sql("SELECT %s FROM documents ORDER BY created_at DESC".formatted(COLUMNS))
                .query(DocumentRecord.class).list();
    }

    /** @return false if the document was deleted while it was being processed */
    public boolean markReady(UUID id, int chunks) {
        return jdbc.sql("UPDATE documents SET status = 'READY', chunks = ?, error = NULL, updated_at = now() WHERE id = ?")
                .params(chunks, id).update() == 1;
    }

    public void markFailed(UUID id, String error) {
        jdbc.sql("UPDATE documents SET status = 'FAILED', error = ?, updated_at = now() WHERE id = ?")
                .params(error, id).update();
    }

    public boolean delete(UUID id) {
        return jdbc.sql("DELETE FROM documents WHERE id = ?").param(id).update() == 1;
    }
}
