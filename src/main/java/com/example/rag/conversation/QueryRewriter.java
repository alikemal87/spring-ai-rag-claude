package com.example.rag.conversation;

import java.util.List;
import java.util.stream.Collectors;

import com.anthropic.client.AnthropicClient;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.example.rag.config.ConversationProperties;
import com.example.rag.conversation.ConversationStore.Message;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Turns a follow-up like "and what about the Heavy model?" into a standalone search query
 * ("Kestrel Heavy battery life") using the conversation so far. Without this, retrieval would
 * search for the follow-up's literal words and miss the topic entirely.
 * <p>
 * Uses a fast model, and falls back to the original question if anything goes wrong.
 */
@Service
public class QueryRewriter {

    private static final Logger log = LoggerFactory.getLogger(QueryRewriter.class);
    private static final int MAX_CHARS_PER_MESSAGE = 1000;

    private static final String SYSTEM_PROMPT = """
            You rewrite the user's latest message into a standalone search query for a document search engine.
            Use the conversation to resolve references such as "it", "that", "the second one" or "what about X".
            Keep names, codes and numbers exactly as written. If the message is already standalone, return it unchanged.
            Reply with only the rewritten query, nothing else.""";

    private final AnthropicClient claude;
    private final ConversationProperties props;

    public QueryRewriter(AnthropicClient claude, ConversationProperties props) {
        this.claude = claude;
        this.props = props;
    }

    public String standaloneQuery(List<Message> history, String question) {
        if (history.isEmpty()) {
            return question;
        }
        try {
            String transcript = history.stream()
                    .map(m -> "%s: %s".formatted(m.role() == ConversationStore.Role.USER ? "User" : "Assistant",
                            truncate(m.content())))
                    .collect(Collectors.joining("\n"));

            MessageCreateParams params = MessageCreateParams.builder()
                    .model(props.rewriteModel())
                    .maxTokens(4000)
                    .system(SYSTEM_PROMPT)
                    .addUserMessage("<conversation>\n%s\n</conversation>\n\nLatest message: %s".formatted(transcript, question))
                    .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.of("low")).build())
                    .build();

            BetaMessage response = claude.beta().messages().create(params);
            if (response.stopReason().map(BetaStopReason.REFUSAL::equals).orElse(false)) {
                return question;
            }
            String rewritten = response.content().stream()
                    .flatMap(block -> block.text().stream())
                    .map(textBlock -> textBlock.text())
                    .collect(Collectors.joining())
                    .strip();
            return rewritten.isEmpty() ? question : rewritten;
        } catch (RuntimeException e) {
            log.warn("Query rewriting failed, searching with the original question: {}", e.getMessage());
            return question;
        }
    }

    private static String truncate(String text) {
        return text.length() <= MAX_CHARS_PER_MESSAGE ? text : text.substring(0, MAX_CHARS_PER_MESSAGE) + "…";
    }
}
