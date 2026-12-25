package com.example.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings for the Claude call that writes the final answer.
 *
 * @param model     Claude model id
 * @param maxTokens upper bound on the answer length
 * @param effort    low | medium | high | xhigh | max (Opus 5.5 defaults to medium)
 */
@ConfigurationProperties(prefix = "rag.claude")
public record ClaudeProperties(
        @DefaultValue("claude-opus-5-5") String model,
        @DefaultValue("16000") long maxTokens,
        @DefaultValue("medium") String effort) {
}
