package com.example.rag.web;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.rag.service.RagService;
import com.example.rag.service.RagService.Answer;
import com.example.rag.service.RagService.AskCommand;
import com.example.rag.service.RagService.Source;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/ask")
public class AskController {

    private static final Logger log = LoggerFactory.getLogger(AskController.class);
    private static final Duration STREAM_TIMEOUT = Duration.ofMinutes(5);

    private final RagService ragService;
    private final AsyncTaskExecutor executor;

    public AskController(RagService ragService,
                         @Qualifier("applicationTaskExecutor") AsyncTaskExecutor executor) {
        this.ragService = ragService;
        this.executor = executor;
    }

    /** Ask a question and get the whole answer in one response. */
    @PostMapping
    public Answer ask(@Valid @RequestBody AskRequest request) {
        return ragService.ask(request.toCommand());
    }

    /**
     * Ask a question and receive the answer as Server-Sent Events while Claude writes it:
     * <pre>
     * event: start     data: {"conversationId": "...", "retrievalQuery": "...", "sources": [...]}
     * event: thinking  data: {}                       (Claude is reasoning before it answers)
     * event: delta     data: {"text": "..."}          (repeated)
     * event: done      data: {"conversationId": "..."}
     * event: refused   data: {"message": "..."}       (discard the text received so far)
     * event: error     data: {"message": "..."}
     * </pre>
     */
    @PostMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@Valid @RequestBody AskRequest request) {
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT.toMillis());
        executor.execute(() -> {
            try {
                ragService.stream(request.toCommand(), new SseListener(emitter));
                emitter.complete();
            } catch (UncheckedIOException e) {
                log.debug("Client disconnected during streaming");
            } catch (RuntimeException e) {
                log.warn("Streaming answer failed", e);
                try {
                    send(emitter, "error", Map.of("message", String.valueOf(e.getMessage())));
                    emitter.complete();
                } catch (UncheckedIOException ignored) {
                    // client already gone
                }
            }
        });
        return emitter;
    }

    private record SseListener(SseEmitter emitter) implements RagService.StreamListener {
        @Override
        public void onStart(UUID conversationId, String retrievalQuery, List<Source> sources) {
            send(emitter, "start", Map.of("conversationId", conversationId,
                    "retrievalQuery", retrievalQuery, "sources", sources));
        }

        @Override
        public void onThinking() {
            send(emitter, "thinking", Map.of());
        }

        @Override
        public void onText(String text) {
            send(emitter, "delta", Map.of("text", text));
        }

        @Override
        public void onComplete(Answer answer) {
            send(emitter, "done", Map.of("conversationId", answer.conversationId()));
        }

        @Override
        public void onRefused(String message) {
            send(emitter, "refused", Map.of("message", message));
        }
    }

    /** IOException means the client went away; rethrown unchecked so the Claude stream is closed. */
    private static void send(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public record AskRequest(
            @NotBlank String question,
            @Min(1) @Max(20) Integer topK,
            UUID conversationId,       // omit to start a new conversation; send back the returned id to continue it
            List<UUID> documentIds) {  // omit or empty to search all documents

        AskCommand toCommand() {
            return new AskCommand(question, topK == null ? 5 : topK, conversationId,
                    documentIds == null ? List.of() : documentIds);
        }
    }
}
