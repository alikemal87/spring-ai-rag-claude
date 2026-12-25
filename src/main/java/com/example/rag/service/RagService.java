package com.example.rag.service;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.anthropic.client.AnthropicClient;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.example.rag.config.ClaudeProperties;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

/**
 * Query flow: embed the question -> find the closest chunks -> ask Claude to answer from them.
 */
@Service
public class RagService {

    private static final String SYSTEM_PROMPT = """
            You answer questions using only the numbered sources provided in the user's message.
            Cite the sources you rely on inline, like [1] or [2][3].
            If the sources do not contain the answer, say that you could not find it in the documents \
            instead of answering from general knowledge.
            Keep answers concise and direct.""";

    private final VectorStore vectorStore;
    private final AnthropicClient claude;
    private final ClaudeProperties props;

    public RagService(VectorStore vectorStore, AnthropicClient claude, ClaudeProperties props) {
        this.vectorStore = vectorStore;
        this.claude = claude;
        this.props = props;
    }

    public Answer ask(String question, int topK) {
        List<Document> hits = vectorStore.similaritySearch(
                SearchRequest.builder().query(question).topK(topK).build());

        if (hits.isEmpty()) {
            return new Answer("No documents have been ingested yet, or nothing relevant was found.", List.of());
        }

        List<Source> sources = IntStream.range(0, hits.size())
                .mapToObj(i -> Source.from(i + 1, hits.get(i)))
                .toList();

        String context = sources.stream()
                .map(s -> "[%d] (from %s)\n%s".formatted(s.index(), s.source(), s.text()))
                .collect(Collectors.joining("\n\n"));

        String userMessage = """
                <sources>
                %s
                </sources>

                Question: %s""".formatted(context, question);

        MessageCreateParams params = MessageCreateParams.builder()
                .model(props.model())
                .maxTokens(props.maxTokens())
                .system(SYSTEM_PROMPT)
                .addUserMessage(userMessage)
                .outputConfig(BetaOutputConfig.builder()
                        .effort(BetaOutputConfig.Effort.of(props.effort()))
                        .build())
                // If Claude's safety classifiers decline the request, the API retries it on a fallback model.
                .fallbacksDefault()
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                .build();

        BetaMessage response = claude.beta().messages().create(params);

        if (response.stopReason().map(BetaStopReason.REFUSAL::equals).orElse(false)) {
            return new Answer("Claude declined to answer this question.", sources);
        }

        String text = response.content().stream()
                .flatMap(block -> block.text().stream())
                .map(textBlock -> textBlock.text())
                .collect(Collectors.joining());

        return new Answer(text, sources);
    }

    public record Answer(String answer, List<Source> sources) {
    }

    public record Source(int index, String source, Double score, String text) {
        static Source from(int index, Document doc) {
            Object name = doc.getMetadata().getOrDefault("source", "unknown");
            return new Source(index, String.valueOf(name), doc.getScore(), doc.getText());
        }
    }
}
