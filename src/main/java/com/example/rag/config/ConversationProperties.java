package com.example.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "rag.conversation")
public record ConversationProperties(
        @DefaultValue("10") int maxHistoryMessages,
        @DefaultValue("claude-haiku-5-5") String rewriteModel) {
}
