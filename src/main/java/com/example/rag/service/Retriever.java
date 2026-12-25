package com.example.rag.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.rag.config.RetrievalProperties;
import com.example.rag.config.RetrievalProperties.Mode;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Finds the chunks to show Claude.
 * <ul>
 *   <li><b>Vector search</b> (pgvector) finds chunks with similar <i>meaning</i>.</li>
 *   <li><b>Keyword search</b> (Postgres full-text) finds chunks containing the exact <i>words</i>,
 *       which embeddings often miss: error codes, version numbers, product names.</li>
 *   <li><b>Reciprocal Rank Fusion</b> merges both ranked lists without comparing their scores.</li>
 *   <li>An optional {@link Reranker} reorders the merged candidates with an LLM.</li>
 * </ul>
 */
@Service
public class Retriever {

    // Kept small on purpose: the 'simple' text-search config does no stopword removal, so without
    // this, words like "the" or "how" would match nearly every chunk.
    private static final Set<String> STOPWORDS = Set.of(
            "a", "an", "and", "are", "as", "at", "be", "by", "can", "do", "does", "for", "from", "how",
            "i", "if", "in", "is", "it", "of", "on", "or", "our", "should", "that", "the", "their",
            "there", "this", "to", "was", "we", "what", "when", "where", "which", "who", "why",
            "will", "with", "you", "your",
            "bir", "bu", "da", "de", "için", "mi", "mı", "nasıl", "ne", "neden", "nedir", "ve", "veya");

    // Letters/digits, optionally joined by hyphens (keeps "ERR-4072" as one token).
    private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{N}]+(?:-[\\p{L}\\p{N}]+)*");

    private static final String KEYWORD_SQL = """
            SELECT id, content, metadata::text AS metadata, ts_rank_cd(content_tsv, q) AS rank
            FROM vector_store, to_tsquery('simple', ?) AS q
            WHERE content_tsv @@ q %s
            ORDER BY rank DESC
            LIMIT ?""";

    private final VectorStore vectorStore;
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final Reranker reranker;
    private final RetrievalProperties props;

    public Retriever(VectorStore vectorStore, JdbcTemplate jdbc, JsonMapper json, Reranker reranker,
                     RetrievalProperties props) {
        this.vectorStore = vectorStore;
        this.jdbc = jdbc;
        this.json = json;
        this.reranker = reranker;
        this.props = props;
    }

    /**
     * Retrieves using the configured mode and rerank setting.
     *
     * @param documentIds restrict the search to these documents; empty means all documents
     */
    public List<Document> retrieve(String query, int topK, List<UUID> documentIds) {
        return retrieve(query, topK, documentIds, props.mode(), props.rerank().enabled());
    }

    public List<Document> retrieve(String query, int topK, List<UUID> documentIds, Mode mode, boolean rerank) {
        int pool = Math.max(topK, props.candidates());

        List<Document> candidates = switch (mode) {
            case VECTOR -> vectorSearch(query, rerank ? pool : topK, documentIds);
            case HYBRID -> fuse(List.of(vectorSearch(query, pool, documentIds),
                    keywordSearch(query, pool, documentIds)), props.rrfK());
        };

        if (rerank) {
            candidates = reranker.rerank(query, candidates);
        }
        return candidates.subList(0, Math.min(topK, candidates.size()));
    }

    public List<Document> vectorSearch(String query, int limit, List<UUID> documentIds) {
        SearchRequest.Builder request = SearchRequest.builder().query(query).topK(limit);
        if (!documentIds.isEmpty()) {
            // Translated by Spring AI into a jsonpath condition on the metadata column.
            request.filterExpression(new FilterExpressionBuilder()
                    .in(IngestionService.DOCUMENT_ID, documentIds.stream().map(UUID::toString).toArray())
                    .build());
        }
        return vectorStore.similaritySearch(request.build());
    }

    public List<Document> keywordSearch(String query, int limit, List<UUID> documentIds) {
        String tsQuery = toTsQuery(query);
        if (tsQuery.isEmpty()) {
            return List.of();
        }
        List<Object> params = new ArrayList<>();
        params.add(tsQuery);
        String filter = "";
        if (!documentIds.isEmpty()) {
            filter = "AND metadata::jsonb ->> 'document_id' IN (%s)"
                    .formatted(String.join(", ", java.util.Collections.nCopies(documentIds.size(), "?")));
            documentIds.forEach(id -> params.add(id.toString()));
        }
        params.add(limit);

        return jdbc.query(KEYWORD_SQL.formatted(filter), (rs, i) -> Document.builder()
                .id(rs.getString("id"))
                .text(rs.getString("content"))
                .metadata(parseMetadata(rs.getString("metadata")))
                .score(rs.getDouble("rank"))
                .build(), params.toArray());
    }

    /**
     * Turns a natural-language question into an OR query, e.g.
     * "How do I fix ERR-4072 on deployments?" -> {@code fix | err-4072 | deployments:*}.
     * Longer plain words get a prefix match (":*") as a cheap stand-in for stemming.
     * Only letters, digits and hyphens survive tokenization, so user input cannot inject tsquery syntax.
     */
    static String toTsQuery(String query) {
        Set<String> terms = new java.util.LinkedHashSet<>();
        Matcher m = TOKEN.matcher(query.toLowerCase(Locale.ROOT));
        while (m.find()) {
            String token = m.group();
            if (token.length() < 2 || STOPWORDS.contains(token)) {
                continue;
            }
            boolean plainWord = token.chars().allMatch(Character::isLetter);
            terms.add(plainWord && token.length() >= 4 ? token + ":*" : token);
        }
        return String.join(" | ", terms);
    }

    /**
     * Reciprocal Rank Fusion: each document scores {@code sum(1 / (k + rank))} over the lists it
     * appears in. Rank-based, so it doesn't matter that cosine similarity and ts_rank are on
     * completely different scales.
     */
    static List<Document> fuse(List<List<Document>> rankings, int k) {
        Map<String, Document> docs = new LinkedHashMap<>();
        Map<String, Double> scores = new LinkedHashMap<>();
        for (List<Document> ranking : rankings) {
            for (int rank = 0; rank < ranking.size(); rank++) {
                Document doc = ranking.get(rank);
                docs.putIfAbsent(doc.getId(), doc);
                scores.merge(doc.getId(), 1.0 / (k + rank + 1), Double::sum);
            }
        }
        List<Document> fused = new ArrayList<>();
        scores.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .forEach(e -> {
                    Document d = docs.get(e.getKey());
                    fused.add(Document.builder()
                            .id(d.getId()).text(d.getText()).metadata(d.getMetadata()).score(e.getValue())
                            .build());
                });
        return fused;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseMetadata(String raw) {
        return raw == null ? new LinkedHashMap<>() : json.readValue(raw, LinkedHashMap.class);
    }
}
