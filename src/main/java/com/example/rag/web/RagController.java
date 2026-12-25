package com.example.rag.web;

import java.util.Map;
import java.util.Objects;

import com.example.rag.service.IngestionService;
import com.example.rag.service.RagService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api")
public class RagController {

    private final IngestionService ingestionService;
    private final RagService ragService;

    public RagController(IngestionService ingestionService, RagService ragService) {
        this.ingestionService = ingestionService;
        this.ragService = ragService;
    }

    /** Upload a document (PDF, DOCX, TXT, HTML, MD, ...) to be indexed. */
    @PostMapping(path = "/documents", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, Object>> upload(@RequestParam("file") MultipartFile file) {
        if (file.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "File is empty"));
        }
        String name = Objects.requireNonNullElse(file.getOriginalFilename(), "upload");
        int chunks = ingestionService.ingest(file.getResource(), name);
        return ResponseEntity.ok(Map.of("file", name, "chunks", chunks));
    }

    /** Ask a question about the indexed documents. */
    @PostMapping("/ask")
    public RagService.Answer ask(@Valid @RequestBody AskRequest request) {
        int topK = request.topK() == null ? 5 : request.topK();
        return ragService.ask(request.question(), topK);
    }

    public record AskRequest(@NotBlank String question, @Min(1) @Max(20) Integer topK) {
    }
}
