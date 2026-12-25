package com.example.rag.service;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.anthropic.client.AnthropicClient;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.helpers.BetaMessageAccumulator;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaRawMessageStreamEvent;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.example.rag.config.ClaudeProperties;
import com.example.rag.config.ConversationProperties;
import com.example.rag.conversation.ConversationStore;
import com.example.rag.conversation.ConversationStore.Message;
import com.example.rag.conversation.QueryRewriter;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Service;

/**
 * Query flow:
 * <ol>
 *   <li>Load the conversation history and rewrite a follow-up into a standalone search query.</li>
 *   <li>Retrieve the most relevant chunks (see {@link Retriever}), optionally only from chosen documents.</li>
 *   <li>Ask Claude to answer from those chunks, with the earlier turns as context.</li>
 *   <li>Save the question and answer to the conversation.</li>
 * </ol>
 * Available as a blocking call ({@link #ask}) and as a token stream ({@link #stream}).
 */
@Service
public class RagService {

    private static final String SYSTEM_PROMPT = """
            You answer questions using only the numbered sources provided in the user's latest message.
            Cite the sources you rely on inline, like [1] or [2][3]. Citation numbers always refer to the \
            sources in the latest message; earlier turns are there only so you understand follow-up questions.
            If the sources do not contain the answer, say that you could not find it in the documents \
            instead of answering from general knowledge.
            Keep answers concise and direct.""";

    static final String NOTHING_FOUND = "I couldn't find anything relevant in the documents.";
    static final String REFUSED = "Claude declined to answer this question.";

    public record AskCommand(String question, int topK, UUID conversationId, List<UUID> documentIds) {
    }

    public record Answer(String answer, List<Source> sources, UUID conversationId, String retrievalQuery) {
    }

    public record Source(int index, String source, UUID documentId, Double score, String text) {
        static Source from(int index, Document doc) {
            Object name = doc.getMetadata().getOrDefault(IngestionService.SOURCE, "unknown");
            Object docId = doc.getMetadata().get(IngestionService.DOCUMENT_ID);
            return new Source(index, String.valueOf(name), docId == null ? null : UUID.fromString(docId.toString()),
                    doc.getScore(), doc.getText());
        }
    }

    /** Receives the parts of a streamed answer, in order: start, then thinking/text, then complete or refused. */
    public interface StreamListener {
        void onStart(UUID conversationId, String retrievalQuery, List<Source> sources);

        /** Claude started reasoning before answering (its reasoning text is not shown). */
        void onThinking();

        void onText(String text);

        void onComplete(Answer answer);

        /** Claude declined. Discard any text already received. */
        void onRefused(String message);
    }

    /** Everything needed to call Claude, prepared once for both the blocking and the streaming path. */
    private record Prepared(AskCommand command, UUID conversationId, String retrievalQuery,
                            List<Source> sources, MessageCreateParams params) {
    }

    private final Retriever retriever;
    private final AnthropicClient claude;
    private final ClaudeProperties claudeProps;
    private final ConversationStore conversations;
    private final QueryRewriter rewriter;
    private final ConversationProperties conversationProps;

    public RagService(Retriever retriever, AnthropicClient claude, ClaudeProperties claudeProps,
                      ConversationStore conversations, QueryRewriter rewriter,
                      ConversationProperties conversationProps) {
        this.retriever = retriever;
        this.claude = claude;
        this.claudeProps = claudeProps;
        this.conversations = conversations;
        this.rewriter = rewriter;
        this.conversationProps = conversationProps;
    }

    public Answer ask(AskCommand command) {
        Prepared p = prepare(command);
        if (p.params() == null) {
            return new Answer(NOTHING_FOUND, List.of(), p.conversationId(), p.retrievalQuery());
        }

        BetaMessage response = claude.beta().messages().create(p.params());
        return finish(p, response);
    }

    public void stream(AskCommand command, StreamListener listener) {
        Prepared p = prepare(command);
        listener.onStart(p.conversationId(), p.retrievalQuery(), p.sources());
        if (p.params() == null) {
            listener.onText(NOTHING_FOUND);
            listener.onComplete(new Answer(NOTHING_FOUND, List.of(), p.conversationId(), p.retrievalQuery()));
            return;
        }

        BetaMessageAccumulator accumulator = BetaMessageAccumulator.create();
        // Closing the stream (also when a listener throws because the client went away) cancels the request.
        try (StreamResponse<BetaRawMessageStreamEvent> events = claude.beta().messages().createStreaming(p.params())) {
            events.stream().forEach(event -> {
                accumulator.accumulate(event);
                event.contentBlockStart()
                        .filter(start -> start.contentBlock().isThinking())
                        .ifPresent(start -> listener.onThinking());
                event.contentBlockDelta()
                        .flatMap(delta -> delta.delta().text())
                        .ifPresent(text -> listener.onText(text.text()));
            });
        }

        BetaMessage message = accumulator.message();
        if (isRefusal(message)) {
            listener.onRefused(REFUSED);
        } else {
            listener.onComplete(finish(p, message));
        }
    }

    private Prepared prepare(AskCommand command) {
        boolean continuing = command.conversationId() != null;
        UUID conversationId = continuing ? command.conversationId() : UUID.randomUUID();
        // Saved in user/assistant pairs, so an even limit keeps the history starting with a user turn.
        int historyLimit = conversationProps.maxHistoryMessages() / 2 * 2;
        List<Message> history = continuing && historyLimit > 0
                ? conversations.recent(conversationId, historyLimit)
                : List.of();

        String retrievalQuery = rewriter.standaloneQuery(history, command.question());
        List<Document> hits = retriever.retrieve(retrievalQuery, command.topK(), command.documentIds());
        if (hits.isEmpty()) {
            return new Prepared(command, conversationId, retrievalQuery, List.of(), null);
        }

        List<Source> sources = IntStream.range(0, hits.size())
                .mapToObj(i -> Source.from(i + 1, hits.get(i)))
                .toList();

        String context = sources.stream()
                .map(s -> "[%d] (from %s)\n%s".formatted(s.index(), s.source(), s.text()))
                .collect(Collectors.joining("\n\n"));

        MessageCreateParams.Builder params = MessageCreateParams.builder()
                .model(claudeProps.model())
                .maxTokens(claudeProps.maxTokens())
                .system(SYSTEM_PROMPT)
                .outputConfig(BetaOutputConfig.builder()
                        .effort(BetaOutputConfig.Effort.of(claudeProps.effort()))
                        .build())
                // If Claude's safety classifiers decline the request, the API retries it on a fallback model.
                .fallbacksDefault()
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01);

        // Earlier turns as plain text: question and final answer only (sources aren't repeated).
        for (Message m : history) {
            if (m.role() == ConversationStore.Role.USER) {
                params.addUserMessage(m.content());
            } else {
                params.addAssistantMessage(m.content());
            }
        }
        params.addUserMessage("""
                <sources>
                %s
                </sources>

                Question: %s""".formatted(context, command.question()));

        return new Prepared(command, conversationId, retrievalQuery, sources, params.build());
    }

    private Answer finish(Prepared p, BetaMessage response) {
        // Always check for a refusal before reading the content.
        if (isRefusal(response)) {
            return new Answer(REFUSED, p.sources(), p.conversationId(), p.retrievalQuery());
        }

        String text = response.content().stream()
                .flatMap(block -> block.text().stream())
                .map(textBlock -> textBlock.text())
                .collect(Collectors.joining());

        conversations.saveTurn(p.conversationId(), p.command().question(), text);
        return new Answer(text, p.sources(), p.conversationId(), p.retrievalQuery());
    }

    private static boolean isRefusal(BetaMessage response) {
        return response.stopReason().map(BetaStopReason.REFUSAL::equals).orElse(false);
    }
}
