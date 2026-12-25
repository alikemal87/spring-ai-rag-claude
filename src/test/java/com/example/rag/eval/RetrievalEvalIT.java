package com.example.rag.eval;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.example.rag.TestcontainersConfig;
import com.example.rag.config.RetrievalProperties.Mode;
import com.example.rag.service.IngestionService;
import com.example.rag.service.Retriever;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Retrieval eval: ingests the sample documents in {@code src/test/resources/eval/docs} and checks,
 * for every question in {@code eval/golden.json}, whether the chunk that holds the answer is
 * retrieved, and how high it ranks.
 * <p>
 * Metrics, per retrieval mode:
 * <ul>
 *   <li><b>hit@k</b>: share of questions whose answer chunk is in the top k results.</li>
 *   <li><b>MRR</b> (mean reciprocal rank): average of 1/rank of the answer chunk (0 if not in the
 *       top 10). 1.0 means the answer is always the first result.</li>
 * </ul>
 * Runs with {@code mvn verify} (needs Docker). This test makes no Claude calls, so it is free.
 * The reranked variant calls Claude and only runs with {@code -Deval.rerank=true}.
 */
@SpringBootTest(properties = {
        // Smaller chunks than production, so the small sample corpus yields enough chunks for
        // top-k to be a meaningful test.
        "rag.ingestion.chunk-size=200"
})
@Import(TestcontainersConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RetrievalEvalIT {

    private static final int MAX_RANK = 10;

    record Case(String question, String source, String snippet) {
    }

    record Result(String label, double hit1, double hit3, double hit5, double mrr, List<String> misses) {
        @Override
        public String toString() {
            return "%-16s hit@1 %5.1f%%   hit@3 %5.1f%%   hit@5 %5.1f%%   MRR %.3f"
                    .formatted(label, hit1 * 100, hit3 * 100, hit5 * 100, mrr);
        }
    }

    @Autowired IngestionService ingestion;
    @Autowired Retriever retriever;
    @Autowired JsonMapper json;

    List<Case> cases;

    @BeforeAll
    void ingestCorpus() throws IOException {
        Resource[] docs = new PathMatchingResourcePatternResolver().getResources("classpath:eval/docs/*.md");
        assertThat(docs).isNotEmpty();
        int chunks = 0;
        for (Resource doc : docs) {
            chunks += ingestion.ingest(doc, doc.getFilename(), UUID.randomUUID());
        }
        System.out.printf("%nEval corpus: %d documents, %d chunks%n", docs.length, chunks);

        try (InputStream in = getClass().getResourceAsStream("/eval/golden.json")) {
            cases = json.readValue(in, new TypeReference<List<Case>>() { });
        }
    }

    @Test
    void hybridSearchBeatsVectorOnly() {
        Result vector = evaluate("vector only", Mode.VECTOR, false);
        Result hybrid = evaluate("hybrid (RRF)", Mode.HYBRID, false);
        report(vector, hybrid);

        // Regression guards, set a little below the measured numbers. Raise them as retrieval improves.
        assertThat(hybrid.hit5()).isGreaterThanOrEqualTo(vector.hit5());
        assertThat(hybrid.mrr()).isGreaterThanOrEqualTo(vector.mrr());
        assertThat(hybrid.hit1()).isGreaterThanOrEqualTo(0.80);
        assertThat(hybrid.hit5()).isGreaterThanOrEqualTo(0.95);
        assertThat(hybrid.mrr()).isGreaterThanOrEqualTo(0.85);
    }

    @Test
    void rerankedHybrid() {
        assumeTrue(Boolean.getBoolean("eval.rerank"), "Set -Deval.rerank=true to run (calls Claude, costs a little)");
        Result hybrid = evaluate("hybrid (RRF)", Mode.HYBRID, false);
        Result reranked = evaluate("hybrid + rerank", Mode.HYBRID, true);
        report(hybrid, reranked);
    }

    private Result evaluate(String label, Mode mode, boolean rerank) {
        int hit1 = 0, hit3 = 0, hit5 = 0;
        double reciprocalRanks = 0;
        List<String> misses = new ArrayList<>();

        for (Case c : cases) {
            List<Document> results = retriever.retrieve(c.question(), MAX_RANK, List.of(), mode, rerank);
            int rank = rankOfAnswer(results, c);
            if (rank == 1) hit1++;
            if (rank >= 1 && rank <= 3) hit3++;
            if (rank >= 1 && rank <= 5) hit5++;
            if (rank >= 1) reciprocalRanks += 1.0 / rank;
            if (rank < 1 || rank > 5) {
                misses.add("%s -> %s".formatted(c.question(), rank < 1 ? "not in top " + MAX_RANK : "rank " + rank));
            }
        }
        double n = cases.size();
        return new Result(label, hit1 / n, hit3 / n, hit5 / n, reciprocalRanks / n, misses);
    }

    /** 1-based rank of the first result from the right file that contains the answer snippet, or -1. */
    private static int rankOfAnswer(List<Document> results, Case c) {
        String snippet = normalize(c.snippet());
        for (int i = 0; i < results.size(); i++) {
            Document d = results.get(i);
            if (c.source().equals(d.getMetadata().get("source")) && normalize(d.getText()).contains(snippet)) {
                return i + 1;
            }
        }
        return -1;
    }

    private static String normalize(String s) {
        return s.replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private void report(Result... results) {
        System.out.printf("%n=== Retrieval eval: %d questions ===%n", cases.size());
        for (Result r : results) {
            System.out.println(r);
        }
        for (Result r : results) {
            System.out.printf("%nMissed top 5 (%s):%n", r.label());
            r.misses().forEach(m -> System.out.println("  - " + m));
        }
        System.out.println();
    }
}
