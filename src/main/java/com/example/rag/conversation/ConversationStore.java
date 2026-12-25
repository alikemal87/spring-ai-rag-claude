package com.example.rag.conversation;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Stores question/answer turns per conversation in Postgres. */
@Repository
public class ConversationStore {

    public enum Role { USER, ASSISTANT }

    public record Message(Role role, String content) {
    }

    private final JdbcClient jdbc;

    public ConversationStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The most recent {@code limit} messages, oldest first. */
    public List<Message> recent(UUID conversationId, int limit) {
        List<Message> newestFirst = jdbc.sql("""
                        SELECT role, content FROM chat_messages
                        WHERE conversation_id = ?
                        ORDER BY id DESC
                        LIMIT ?""")
                .params(conversationId, limit)
                .query((rs, i) -> new Message(Role.valueOf(rs.getString("role").toUpperCase()), rs.getString("content")))
                .list();
        return newestFirst.reversed();
    }

    /** Saves a question and its answer together, so history always alternates user/assistant. */
    @Transactional
    public void saveTurn(UUID conversationId, String question, String answer) {
        insert(conversationId, Role.USER, question);
        insert(conversationId, Role.ASSISTANT, answer);
    }

    private void insert(UUID conversationId, Role role, String content) {
        jdbc.sql("INSERT INTO chat_messages (conversation_id, role, content) VALUES (?, ?, ?)")
                .params(conversationId, role.name().toLowerCase(), content)
                .update();
    }
}
