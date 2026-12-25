package com.example.rag.web;

import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.example.rag.document.DocumentRepository.DocumentRecord;
import com.example.rag.document.DocumentService;
import com.example.rag.document.DocumentService.UploadResult;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/documents")
public class DocumentController {

    private final DocumentService documents;

    public DocumentController(DocumentService documents) {
        this.documents = documents;
    }

    /**
     * Upload a document (PDF, DOCX, TXT, HTML, MD, ...). Returns 202 Accepted with status PROCESSING;
     * poll {@code GET /api/documents/{id}} until it is READY. Uploading identical content again
     * returns the existing document with 200 OK and {@code "duplicate": true}.
     */
    @PostMapping(consumes = "multipart/form-data")
    public ResponseEntity<UploadResponse> upload(@RequestParam("file") MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File is empty");
        }
        String name = Objects.requireNonNullElse(file.getOriginalFilename(), "upload");
        // Read the bytes now: the multipart temp file is deleted when this request ends,
        // while ingestion continues in the background.
        UploadResult result = documents.upload(name, file.getBytes());
        return ResponseEntity
                .status(result.duplicate() ? HttpStatus.OK : HttpStatus.ACCEPTED)
                .body(new UploadResponse(result.document(), result.duplicate()));
    }

    @GetMapping
    public List<DocumentRecord> list() {
        return documents.list();
    }

    @GetMapping("/{id}")
    public DocumentRecord get(@PathVariable UUID id) {
        return documents.get(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    /** Deletes the document and all of its chunks. */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return documents.delete(id) ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }

    public record UploadResponse(DocumentRecord document, boolean duplicate) {
    }
}
