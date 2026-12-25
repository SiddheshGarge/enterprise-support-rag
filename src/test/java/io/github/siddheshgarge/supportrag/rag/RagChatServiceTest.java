package io.github.siddheshgarge.supportrag.rag;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.siddheshgarge.supportrag.config.StubModelConfig;
import io.github.siddheshgarge.supportrag.ingestion.IngestionService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;

class RagChatServiceTest {

    private RagChatService serviceWithDocs() {
        StubModelConfig config = new StubModelConfig();
        VectorStore store = SimpleVectorStore.builder(config.stubEmbeddingModel()).build();
        new IngestionService(store).ingest("VPN Setup", "kb/vpn.md",
                "To connect to the company VPN, install the client, sign in with SSO and choose the Pune gateway.");
        return new RagChatService(store, config.stubChatModel(), 4, 0.1);
    }

    @Test
    void answersWithCitationsFromRetrievedDocs() {
        RagChatService.Answer answer = serviceWithDocs().ask("How do I connect to the VPN?");
        assertThat(answer.answer()).contains("Stub answer");
        assertThat(answer.citations()).extracting(RagChatService.Citation::title).contains("VPN Setup");
    }

    @Test
    void refusesWhenNoRelevantContext() {
        RagChatService.Answer answer = serviceWithDocs().ask("zebra quantum banana trombone");
        assertThat(answer.answer()).contains("I don't know");
        assertThat(answer.citations()).isEmpty();
    }
}
