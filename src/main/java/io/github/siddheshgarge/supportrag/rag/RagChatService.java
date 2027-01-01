package io.github.siddheshgarge.supportrag.rag;

import java.util.List;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Retrieval-augmented chat: similarity search, grounded prompt, answer with citations.
 * Guardrail: when no chunk clears the similarity threshold the model is never called
 * and the caller gets an explicit "I don't know" instead of a hallucinated answer.
 */
@Service
public class RagChatService {

    public record Citation(String title, String source) {}

    /**
     * @param retrievedContext text of the chunks the answer was grounded on,
     *                         for faithfulness evaluation; internal only, the
     *                         API layer does not expose it to callers
     */
    public record Answer(String answer, List<Citation> citations, List<String> retrievedContext) {
        public Answer {
            retrievedContext = retrievedContext == null ? List.of() : List.copyOf(retrievedContext);
        }

        public Answer(String answer, List<Citation> citations) {
            this(answer, citations, List.of());
        }
    }

    /** The refusal answer returned when no chunk clears the threshold. */
    public static final String DONT_KNOW = "I don't know based on the available documents.";

    private final VectorStore vectorStore;
    private final ChatModel chatModel;
    private final int topK;
    private final double similarityThreshold;

    public RagChatService(VectorStore vectorStore, ChatModel chatModel,
                          @Value("${supportrag.retrieval.top-k:4}") int topK,
                          @Value("${supportrag.retrieval.similarity-threshold:0.5}") double similarityThreshold) {
        // Fail fast on misconfiguration: an out-of-range value would otherwise
        // surface later as an obscure search error, or silently retrieve
        // nothing/everything and look like a model-quality problem.
        if (topK < 1) {
            throw new IllegalArgumentException(
                    "supportrag.retrieval.top-k must be at least 1, was " + topK);
        }
        if (Double.isNaN(similarityThreshold) || similarityThreshold < 0.0 || similarityThreshold > 1.0) {
            throw new IllegalArgumentException(
                    "supportrag.retrieval.similarity-threshold must be between 0.0 and 1.0, was "
                            + similarityThreshold);
        }
        this.vectorStore = vectorStore;
        this.chatModel = chatModel;
        this.topK = topK;
        this.similarityThreshold = similarityThreshold;
    }

    public Answer ask(String question) {
        List<Document> hits = vectorStore.similaritySearch(SearchRequest.builder()
                .query(question).topK(topK).similarityThreshold(similarityThreshold).build());
        if (hits.isEmpty()) {
            return new Answer(DONT_KNOW, List.of());
        }
        StringBuilder context = new StringBuilder();
        for (Document hit : hits) {
            context.append("[Source: ").append(hit.getMetadata().getOrDefault("title", "untitled")).append("]\n")
                   .append(hit.getText()).append("\n\n");
        }
        String prompt = """
                You are an enterprise support assistant. Answer the question using ONLY the context below.
                If the context does not contain the answer, say you don't know. Be concise.

                Context:
                %s
                Question: %s
                """.formatted(context, question);
        String answer = chatModel.call(prompt);
        List<Citation> citations = hits.stream()
                .map(h -> new Citation(String.valueOf(h.getMetadata().getOrDefault("title", "untitled")),
                                       String.valueOf(h.getMetadata().getOrDefault("source", ""))))
                .distinct().toList();
        List<String> retrievedContext = hits.stream().map(Document::getText).toList();
        return new Answer(answer, citations, retrievedContext);
    }
}
