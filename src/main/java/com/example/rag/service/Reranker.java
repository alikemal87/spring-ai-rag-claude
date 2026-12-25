package com.example.rag.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.anthropic.client.AnthropicClient;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.example.rag.config.RetrievalProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Service;

/**
 * LLM reranker: a fast, cheap Claude model reads the question and every candidate chunk together
 * and orders them by usefulness. This catches relevance that neither embeddings nor keywords see.
 * <p>
 * If the call fails or the reply can't be parsed, the original order is kept, so reranking can
 * only ever improve on the input order, never break retrieval.
 */
@Service
public class Reranker {

    private static final Logger log = LoggerFactory.getLogger(Reranker.class);
    private static final Pattern NUMBER = Pattern.compile("\\d+");
    private static final int MAX_CHARS_PER_PASSAGE = 1500;

    private static final String SYSTEM_PROMPT = """
            You rank passages by how useful they are for answering a question.
            Reply with only the passage numbers, most useful first, separated by commas. \
            Leave out passages that are irrelevant.""";

    private final AnthropicClient claude;
    private final RetrievalProperties props;

    public Reranker(AnthropicClient claude, RetrievalProperties props) {
        this.claude = claude;
        this.props = props;
    }

    public List<Document> rerank(String question, List<Document> candidates) {
        if (candidates.size() < 2) {
            return candidates;
        }
        try {
            return reorder(candidates, askForOrder(question, candidates));
        } catch (RuntimeException e) {
            log.warn("Reranking failed, keeping the original order: {}", e.getMessage());
            return candidates;
        }
    }

    private String askForOrder(String question, List<Document> candidates) {
        String passages = IntStream.range(0, candidates.size())
                .mapToObj(i -> "<passage number=\"%d\">\n%s\n</passage>".formatted(i + 1, truncate(candidates.get(i).getText())))
                .collect(Collectors.joining("\n"));

        MessageCreateParams params = MessageCreateParams.builder()
                .model(props.rerank().model())
                .maxTokens(4000)
                .system(SYSTEM_PROMPT)
                .addUserMessage("%s\n\nQuestion: %s".formatted(passages, question))
                .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.of("low")).build())
                .build();

        BetaMessage response = claude.beta().messages().create(params);
        if (response.stopReason().map(BetaStopReason.REFUSAL::equals).orElse(false)) {
            throw new IllegalStateException("reranker model declined the request");
        }
        return response.content().stream()
                .flatMap(block -> block.text().stream())
                .map(textBlock -> textBlock.text())
                .collect(Collectors.joining());
    }

    /** Ranked numbers first, then any candidates the model skipped, in their original order. */
    static List<Document> reorder(List<Document> candidates, String reply) {
        Set<Integer> order = new LinkedHashSet<>();
        Matcher m = NUMBER.matcher(reply);
        while (m.find()) {
            int n = Integer.parseInt(m.group());
            if (n >= 1 && n <= candidates.size()) {
                order.add(n - 1);
            }
        }
        if (order.isEmpty()) {
            throw new IllegalStateException("no passage numbers in reranker reply");
        }
        List<Document> result = new ArrayList<>(candidates.size());
        order.forEach(i -> result.add(candidates.get(i)));
        for (int i = 0; i < candidates.size(); i++) {
            if (!order.contains(i)) {
                result.add(candidates.get(i));
            }
        }
        return result;
    }

    private static String truncate(String text) {
        return text.length() <= MAX_CHARS_PER_PASSAGE ? text : text.substring(0, MAX_CHARS_PER_PASSAGE) + "…";
    }
}
