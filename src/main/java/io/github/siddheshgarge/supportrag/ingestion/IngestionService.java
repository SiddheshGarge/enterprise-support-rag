package io.github.siddheshgarge.supportrag.ingestion;

import java.util.List;
import java.util.Map;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

/** Ingests text/markdown documents: chunk, embed (via the vector store) and index with source metadata. */
@Service
public class IngestionService {

    private final VectorStore vectorStore;
    private final TokenTextSplitter splitter;

    public IngestionService(VectorStore vectorStore) {
        this.vectorStore = vectorStore;
        this.splitter = TokenTextSplitter.builder().withChunkSize(400).withMinChunkSizeChars(100).build();
    }

    /** @return number of chunks indexed */
    public int ingest(String title, String source, String content) {
        Document document = new Document(content, Map.of("title", title, "source", source));
        List<Document> chunks = splitter.apply(List.of(document));
        vectorStore.add(chunks);
        return chunks.size();
    }
}
