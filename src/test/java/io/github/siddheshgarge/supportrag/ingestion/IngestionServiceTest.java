package io.github.siddheshgarge.supportrag.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.siddheshgarge.supportrag.config.StubModelConfig;
import org.junit.jupiter.api.Test;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;

class IngestionServiceTest {

    @Test
    void chunksAndIndexesDocumentWithMetadata() {
        VectorStore store = SimpleVectorStore.builder(new StubModelConfig().stubEmbeddingModel()).build();
        IngestionService service = new IngestionService(store);
        String content = ("Password reset: open Settings, choose Security, then Reset password. ").repeat(40);
        int chunks = service.ingest("Password Reset Guide", "kb/password-reset.md", content);
        assertThat(chunks).isGreaterThan(1);
        var hits = store.similaritySearch("how do I reset my password");
        assertThat(hits).isNotEmpty();
        assertThat(hits.get(0).getMetadata()).containsEntry("title", "Password Reset Guide");
    }
}
