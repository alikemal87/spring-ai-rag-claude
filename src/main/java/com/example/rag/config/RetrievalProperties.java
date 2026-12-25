package com.example.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "rag.retrieval")
public record RetrievalProperties(
        @DefaultValue("hybrid") Mode mode,
        @DefaultValue("20") int candidates,
        @DefaultValue("60") int rrfK,
        @DefaultValue Rerank rerank) {

    public enum Mode { VECTOR, HYBRID }

    public record Rerank(
            @DefaultValue("false") boolean enabled,
            @DefaultValue("claude-haiku-5-5") String model) {
    }
}
