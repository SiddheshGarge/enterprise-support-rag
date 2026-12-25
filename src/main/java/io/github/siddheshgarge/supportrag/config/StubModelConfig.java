package io.github.siddheshgarge.supportrag.config;

import java.util.List;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Offline stub profile ("stub"): deterministic hash embeddings, an echo-style chat model
 * and an in-memory vector store, so the app and tests run with no API key, Docker or network.
 * The embedding is a bag-of-words hash, so similarity behaves sensibly for demos and tests.
 */
@Configuration
@Profile("stub")
public class StubModelConfig {

    static final int DIMENSIONS = 256;

    @Bean
    public EmbeddingModel stubEmbeddingModel() {
        return new EmbeddingModel() {
            @Override public EmbeddingResponse call(EmbeddingRequest request) {
                List<Embedding> out = new java.util.ArrayList<>();
                for (int i = 0; i < request.getInstructions().size(); i++) {
                    out.add(new Embedding(embedText(request.getInstructions().get(i)), i));
                }
                return new EmbeddingResponse(out);
            }
            @Override public float[] embed(Document document) { return embedText(document.getText()); }
        };
    }

    @Bean
    public ChatModel stubChatModel() {
        return (Prompt prompt) -> new ChatResponse(List.of(new Generation(
                new AssistantMessage("Stub answer grounded in the retrieved context."))));
    }

    @Bean
    public VectorStore stubVectorStore(EmbeddingModel embeddingModel) {
        return SimpleVectorStore.builder(embeddingModel).build();
    }

    static float[] embedText(String text) {
        float[] vector = new float[DIMENSIONS];
        if (text != null) {
            for (String token : text.toLowerCase().split("[^a-z0-9]+")) {
                if (!token.isBlank()) vector[Math.floorMod(token.hashCode(), DIMENSIONS)] += 1.0f;
            }
        }
        double norm = 0; for (float v : vector) norm += v * v;
        norm = Math.sqrt(norm);
        if (norm > 0) for (int i = 0; i < vector.length; i++) vector[i] /= (float) norm;
        return vector;
    }
}
