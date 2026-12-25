package com.example.rag.service;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;

import static org.assertj.core.api.Assertions.assertThat;

class RetrieverTest {

    @Test
    void buildsOrQueryWithoutStopwords() {
        assertThat(Retriever.toTsQuery("How do I fix ERR-4072 on deployments?"))
                .isEqualTo("fix | err-4072 | deployments:*");
    }

    @Test
    void dropsTsquerySyntaxFromUserInput() {
        assertThat(Retriever.toTsQuery("robot' & !(x) | <-> :*")).isEqualTo("robot:*");
        assertThat(Retriever.toTsQuery("?? the !!")).isEmpty();
    }

    @Test
    void reciprocalRankFusionRewardsDocumentsFoundByBothSearches() {
        List<Document> vector = List.of(doc("a"), doc("b"), doc("c"));
        List<Document> keyword = List.of(doc("c"), doc("d"));

        List<Document> fused = Retriever.fuse(List.of(vector, keyword), 60);

        // c is 3rd and 1st -> highest combined score; a is 1st in one list only.
        assertThat(fused).extracting(Document::getId).startsWith("c", "a")
                .containsExactlyInAnyOrder("a", "b", "c", "d");
        assertThat(fused.get(0).getScore()).isEqualTo(1.0 / 63 + 1.0 / 61);
    }

    private static Document doc(String id) {
        return Document.builder().id(id).text("text " + id).build();
    }
}
