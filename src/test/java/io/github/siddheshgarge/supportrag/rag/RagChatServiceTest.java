package io.github.siddheshgarge.supportrag.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.siddheshgarge.supportrag.config.StubModelConfig;
import io.github.siddheshgarge.supportrag.ingestion.IngestionService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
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

    @Test
    void neverCallsChatModelWhenNoChunkClearsThreshold() {
        VectorStore store = mock(VectorStore.class);
        ChatModel chatModel = mock(ChatModel.class);
        when(store.similaritySearch(any(SearchRequest.class))).thenReturn(List.of());
        RagChatService service = new RagChatService(store, chatModel, 4, 0.5);

        RagChatService.Answer answer = service.ask("What is the leave policy?");

        assertThat(answer.answer()).isEqualTo(RagChatService.DONT_KNOW);
        assertThat(answer.citations()).isEmpty();
        verify(chatModel, never()).call(anyString());
    }

    @Test
    void propagatesRetrievalSettingsToSearchRequest() {
        VectorStore store = mock(VectorStore.class);
        when(store.similaritySearch(any(SearchRequest.class))).thenReturn(List.of());
        RagChatService service = new RagChatService(store, mock(ChatModel.class), 7, 0.75);

        service.ask("How do I reset my password?");

        ArgumentCaptor<SearchRequest> request = ArgumentCaptor.forClass(SearchRequest.class);
        verify(store).similaritySearch(request.capture());
        assertThat(request.getValue().getQuery()).isEqualTo("How do I reset my password?");
        assertThat(request.getValue().getTopK()).isEqualTo(7);
        assertThat(request.getValue().getSimilarityThreshold()).isEqualTo(0.75);
    }

    @Test
    void deduplicatesCitationsAndGroundsPromptInRetrievedChunks() {
        VectorStore store = mock(VectorStore.class);
        ChatModel chatModel = mock(ChatModel.class);
        Document chunkOne = new Document("Employees get 24 days of annual leave.",
                Map.of("title", "Leave Policy", "source", "kb/leave.md"));
        Document chunkTwo = new Document("Apply for leave at least 5 days ahead.",
                Map.of("title", "Leave Policy", "source", "kb/leave.md"));
        Document chunkThree = new Document("Sick leave needs a medical certificate after 3 days.",
                Map.of("title", "Sick Leave", "source", "kb/sick-leave.md"));
        when(store.similaritySearch(any(SearchRequest.class)))
                .thenReturn(List.of(chunkOne, chunkTwo, chunkThree));
        when(chatModel.call(anyString())).thenReturn("You get 24 days of annual leave.");
        RagChatService service = new RagChatService(store, chatModel, 4, 0.5);

        RagChatService.Answer answer = service.ask("How many days of annual leave do I get?");

        assertThat(answer.answer()).isEqualTo("You get 24 days of annual leave.");
        assertThat(answer.citations()).containsExactly(
                new RagChatService.Citation("Leave Policy", "kb/leave.md"),
                new RagChatService.Citation("Sick Leave", "kb/sick-leave.md"));
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(chatModel).call(prompt.capture());
        assertThat(prompt.getValue())
                .contains("using ONLY the context below")
                .contains("[Source: Leave Policy]")
                .contains("Employees get 24 days of annual leave.")
                .contains("Question: How many days of annual leave do I get?");
    }

    @Test
    void defaultsCitationMetadataWhenChunkHasNone() {
        VectorStore store = mock(VectorStore.class);
        ChatModel chatModel = mock(ChatModel.class);
        when(store.similaritySearch(any(SearchRequest.class)))
                .thenReturn(List.of(new Document("Untitled chunk text.")));
        when(chatModel.call(anyString())).thenReturn("Answer.");
        RagChatService service = new RagChatService(store, chatModel, 4, 0.5);

        RagChatService.Answer answer = service.ask("Anything?");

        assertThat(answer.citations())
                .containsExactly(new RagChatService.Citation("untitled", ""));
    }

    @Test
    void rejectsTopKBelowOneAtStartup() {
        assertThatThrownBy(() -> new RagChatService(
                mock(VectorStore.class), mock(ChatModel.class), 0, 0.5))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("supportrag.retrieval.top-k must be at least 1, was 0");
    }

    @Test
    void rejectsSimilarityThresholdOutsideZeroToOneAtStartup() {
        assertThatThrownBy(() -> new RagChatService(
                mock(VectorStore.class), mock(ChatModel.class), 4, 1.5))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(
                        "supportrag.retrieval.similarity-threshold must be between 0.0 and 1.0, was 1.5");
        assertThatThrownBy(() -> new RagChatService(
                mock(VectorStore.class), mock(ChatModel.class), 4, Double.NaN))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("supportrag.retrieval.similarity-threshold");
    }

    @Test
    void acceptsBoundaryRetrievalSettings() {
        // top-k of 1 and thresholds at both ends of the cosine range are valid.
        new RagChatService(mock(VectorStore.class), mock(ChatModel.class), 1, 0.0);
        new RagChatService(mock(VectorStore.class), mock(ChatModel.class), 1, 1.0);
    }
}
