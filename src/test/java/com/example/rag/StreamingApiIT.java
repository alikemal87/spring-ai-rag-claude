package com.example.rag;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;

import com.example.rag.service.RagService;
import com.example.rag.service.RagService.Answer;
import com.example.rag.service.RagService.AskCommand;
import com.example.rag.service.RagService.StreamListener;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

/**
 * Checks the SSE wire format of POST /api/ask/stream over real HTTP. RagService is mocked, so no
 * Claude call is made; it emits a scripted answer through the listener.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfig.class)
class StreamingApiIT {

    @LocalServerPort int port;

    @MockitoBean RagService ragService;

    @Test
    void streamsStartThinkingDeltasAndDone() throws Exception {
        UUID conversationId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        doAnswer(invocation -> {
            StreamListener listener = invocation.getArgument(1);
            listener.onStart(conversationId, "standalone query", List.of());
            listener.onThinking();
            listener.onText("Hello ");
            listener.onText("world [1]");
            listener.onComplete(new Answer("Hello world [1]", List.of(), conversationId, "standalone query"));
            return null;
        }).when(ragService).stream(any(), any());

        String body = """
                {"question": "and the second one?", "topK": 3, "conversationId": "%s", "documentIds": ["%s"]}"""
                .formatted(conversationId, documentId);
        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/ask/stream"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("text/event-stream"));
        assertThat(response.body())
                .containsSubsequence(
                        "event:start", "\"retrievalQuery\":\"standalone query\"",
                        "event:thinking",
                        "event:delta", "{\"text\":\"Hello \"}",
                        "event:delta", "{\"text\":\"world [1]\"}",
                        "event:done", conversationId.toString());

        ArgumentCaptor<AskCommand> command = ArgumentCaptor.forClass(AskCommand.class);
        verify(ragService).stream(command.capture(), any());
        assertThat(command.getValue()).isEqualTo(
                new AskCommand("and the second one?", 3, conversationId, List.of(documentId)));
    }

    @Test
    void rejectsBlankQuestions() throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/ask/stream"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"question\": \" \"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(400);
    }
}
