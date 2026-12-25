package com.example.rag;

import com.github.dockerjava.api.model.Bind;
import com.github.dockerjava.api.model.Volume;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.ollama.OllamaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Real pgvector and Ollama in Docker for integration tests. {@code @ServiceConnection} points the
 * datasource and Spring AI's Ollama client at the containers, so no properties are needed.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfig {

    @Bean
    @ServiceConnection
    PostgreSQLContainer pgvector() {
        return new PostgreSQLContainer(
                DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));
    }

    @Bean
    @ServiceConnection
    OllamaContainer ollama() {
        // The named volume keeps downloaded models between test runs, so the embedding model
        // (~270 MB) is only pulled the first time.
        return new OllamaContainer(DockerImageName.parse("ollama/ollama:latest"))
                .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig()
                        .withBinds(new Bind("rag-demo-test-ollama", new Volume("/root/.ollama"))));
    }
}
