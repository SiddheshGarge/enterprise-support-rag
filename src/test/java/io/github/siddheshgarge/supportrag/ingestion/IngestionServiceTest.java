package io.github.siddheshgarge.supportrag.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import io.github.siddheshgarge.supportrag.config.StubModelConfig;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.document.Document;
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

    @Test
    void shortDocumentIsIndexedAsASingleChunkWithTitleAndSource() {
        VectorStore store = mock(VectorStore.class);
        IngestionService service = new IngestionService(store);

        int chunks = service.ingest("Leave Policy", "kb/leave.md",
                "Employees get 24 days of annual leave.");

        assertThat(chunks).isEqualTo(1);
        List<Document> indexed = capturedChunks(store, 1).get(0);
        assertThat(indexed).hasSize(1);
        assertThat(indexed.get(0).getText()).contains("24 days of annual leave");
        assertThat(indexed.get(0).getMetadata())
                .containsEntry("title", "Leave Policy")
                .containsEntry("source", "kb/leave.md");
    }

    @Test
    void everyChunkOfALongDocumentCarriesTheTitleAndSourceMetadata() {
        VectorStore store = mock(VectorStore.class);
        IngestionService service = new IngestionService(store);
        String content = ("VPN setup: install the client, sign in with SSO, choose the Pune gateway. ").repeat(60);

        int chunks = service.ingest("VPN Setup", "kb/vpn.md", content);

        assertThat(chunks).isGreaterThan(1);
        List<Document> indexed = capturedChunks(store, 1).get(0);
        assertThat(indexed).hasSize(chunks);
        assertThat(indexed).allSatisfy(chunk -> {
            assertThat(chunk.getText()).isNotBlank();
            assertThat(chunk.getMetadata())
                    .containsEntry("title", "VPN Setup")
                    .containsEntry("source", "kb/vpn.md");
        });
    }

    @Test
    void returnedChunkCountMatchesTheChunksSentToTheVectorStore() {
        VectorStore store = mock(VectorStore.class);
        IngestionService service = new IngestionService(store);
        String content = ("Expense claims need manager approval within 30 days of travel. ").repeat(50);

        int chunks = service.ingest("Expense Policy", "kb/expenses.md", content);

        // The API reports this number as chunksIndexed, so it must be the real
        // count handed to the store, not an estimate.
        assertThat(capturedChunks(store, 1).get(0)).hasSize(chunks);
    }

    @Test
    void ingestingTwoDocumentsKeepsTheirMetadataSeparate() {
        VectorStore store = mock(VectorStore.class);
        IngestionService service = new IngestionService(store);

        service.ingest("Leave Policy", "kb/leave.md", "Employees get 24 days of annual leave.");
        service.ingest("VPN Setup", "kb/vpn.md", "Install the VPN client and sign in with SSO.");

        List<List<Document>> batches = capturedChunks(store, 2);
        assertThat(batches.get(0)).allSatisfy(chunk -> assertThat(chunk.getMetadata())
                .containsEntry("title", "Leave Policy")
                .containsEntry("source", "kb/leave.md"));
        assertThat(batches.get(1)).allSatisfy(chunk -> assertThat(chunk.getMetadata())
                .containsEntry("title", "VPN Setup")
                .containsEntry("source", "kb/vpn.md"));
    }

    @SuppressWarnings("unchecked")
    private List<List<Document>> capturedChunks(VectorStore store, int expectedCalls) {
        ArgumentCaptor<List<Document>> captor = ArgumentCaptor.forClass(List.class);
        verify(store, times(expectedCalls)).add(captor.capture());
        return captor.getAllValues();
    }
}
