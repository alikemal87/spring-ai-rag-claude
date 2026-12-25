package com.example.rag.document;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.rag.document.DocumentRepository.DocumentRecord;
import com.example.rag.document.DocumentRepository.Status;
import com.example.rag.service.IngestionService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * Upload, list and delete documents. Uploads are de-duplicated by content hash and ingested in the
 * background; clients poll the document's status until it is READY (or FAILED).
 */
@Service
public class DocumentService {

    public record UploadResult(DocumentRecord document, boolean duplicate) {
    }

    private final DocumentRepository documents;
    private final IngestionService ingestion;

    public DocumentService(DocumentRepository documents, IngestionService ingestion) {
        this.documents = documents;
        this.ingestion = ingestion;
    }

    public UploadResult upload(String filename, byte[] content) {
        String hash = sha256(content);

        Optional<DocumentRecord> existing = documents.findByHash(hash);
        if (existing.isPresent()) {
            if (existing.get().status() != Status.FAILED) {
                return new UploadResult(existing.get(), true);
            }
            delete(existing.get().id());   // a previous attempt failed: clean up and try again
        }

        DocumentRecord created;
        try {
            created = documents.insertProcessing(filename, hash, content.length);
        } catch (DuplicateKeyException e) {
            // The same file was uploaded concurrently and the other request won the race.
            return new UploadResult(documents.findByHash(hash).orElseThrow(), true);
        }
        ingestion.ingestAsync(created.id(), filename, content);
        return new UploadResult(created, false);
    }

    public List<DocumentRecord> list() {
        return documents.findAll();
    }

    public Optional<DocumentRecord> get(UUID id) {
        return documents.findById(id);
    }

    /** Deletes the document and all of its chunks. Returns false if it didn't exist. */
    public boolean delete(UUID id) {
        ingestion.deleteChunks(id);
        return documents.delete(id);
    }

    static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
