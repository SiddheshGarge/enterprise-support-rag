package io.github.siddheshgarge.supportrag.api;

import io.github.siddheshgarge.supportrag.ingestion.IngestionService;
import io.github.siddheshgarge.supportrag.rag.RagChatService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class SupportController {

    public record IngestRequest(@NotBlank String title, @NotBlank String source,
                                @NotBlank @Size(max = 200_000) String content) {}
    public record ChatRequest(@NotBlank @Size(max = 2_000) String question) {}
    public record ChatResponse(String answer, List<RagChatService.Citation> citations) {}

    private final IngestionService ingestion;
    private final RagChatService chat;

    public SupportController(IngestionService ingestion, RagChatService chat) {
        this.ingestion = ingestion; this.chat = chat;
    }

    @PostMapping("/documents")
    public ResponseEntity<Map<String, Object>> ingest(@Valid @RequestBody IngestRequest request) {
        int chunks = ingestion.ingest(request.title(), request.source(), request.content());
        return ResponseEntity.accepted().body(Map.of("title", request.title(), "chunksIndexed", chunks));
    }

    @PostMapping("/chat")
    public ChatResponse chat(@Valid @RequestBody ChatRequest request) {
        RagChatService.Answer answer = chat.ask(request.question());
        return new ChatResponse(answer.answer(), answer.citations());
    }

    @GetMapping("/health")
    public Map<String, String> health() { return Map.of("status", "UP"); }
}
