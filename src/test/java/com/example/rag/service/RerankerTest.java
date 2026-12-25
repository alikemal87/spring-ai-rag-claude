package com.example.rag.service;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RerankerTest {

    private final List<Document> candidates = List.of(doc("a"), doc("b"), doc("c"), doc("d"));

    @Test
    void ranksMentionedPassagesFirstAndKeepsTheRest() {
        assertThat(Reranker.reorder(candidates, "3, 1"))
                .extracting(Document::getId).containsExactly("c", "a", "b", "d");
    }

    @Test
    void ignoresOutOfRangeAndDuplicateNumbers() {
        assertThat(Reranker.reorder(candidates, "Passages: 2, 9, 2, 0, 4"))
                .extracting(Document::getId).containsExactly("b", "d", "a", "c");
    }

    @Test
    void rejectsRepliesWithoutNumbers() {
        assertThatThrownBy(() -> Reranker.reorder(candidates, "none are relevant"))
                .isInstanceOf(IllegalStateException.class);
    }

    private static Document doc(String id) {
        return Document.builder().id(id).text("text " + id).build();
    }
}
