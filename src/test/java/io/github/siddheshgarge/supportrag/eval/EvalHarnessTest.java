package io.github.siddheshgarge.supportrag.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.siddheshgarge.supportrag.config.StubModelConfig;
import io.github.siddheshgarge.supportrag.ingestion.IngestionService;
import io.github.siddheshgarge.supportrag.rag.RagChatService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;

class EvalHarnessTest {

    private static RagChatService.Answer answer(String text, String... citationTitles) {
        // Default: the retrieved context supports the answer word for word.
        return answerWithContext(text, text, citationTitles);
    }

    private static RagChatService.Answer answerWithContext(
            String text, String context, String... citationTitles) {
        List<RagChatService.Citation> citations = java.util.Arrays.stream(citationTitles)
                .map(title -> new RagChatService.Citation(title, "kb/" + title + ".md"))
                .toList();
        return new RagChatService.Answer(text, citations, List.of(context));
    }

    @Test
    void perfectAnswerableCasePassesWithFullScores() {
        RagChatService service = mock(RagChatService.class);
        when(service.ask("How many days of annual leave do I get?"))
                .thenReturn(answer("You get 24 days of annual leave.", "Leave Policy"));

        EvalHarness.EvalReport report = new EvalHarness(service).evaluate(List.of(
                EvalCase.answerable("How many days of annual leave do I get?",
                        List.of("Leave Policy"), List.of("24 days"))));

        assertThat(report.passed()).isEqualTo(1);
        assertThat(report.passRate()).isEqualTo(1.0);
        EvalHarness.CaseResult result = report.results().get(0);
        assertThat(result.passed()).isTrue();
        assertThat(result.citationRecall()).isEqualTo(1.0);
        assertThat(result.answerTermCoverage()).isEqualTo(1.0);
        assertThat(result.missingCitationTitles()).isEmpty();
        assertThat(result.missingAnswerTerms()).isEmpty();
        assertThat(result.faithfulness()).isEqualTo(1.0);
        assertThat(result.unsupportedTerms()).isEmpty();
        assertThat(result.unsupportedNumbers()).isEmpty();
    }

    @Test
    void hallucinatedNumberFailsEvenWhenCitationsAndTermsArePerfect() {
        RagChatService service = mock(RagChatService.class);
        when(service.ask("How many days of annual leave do I get?"))
                .thenReturn(answerWithContext(
                        "You get 24 days of annual leave, plus a 5000 bonus.",
                        "Employees get 24 days of annual leave each year.",
                        "Leave Policy"));

        EvalHarness.CaseResult result = new EvalHarness(service).evaluate(List.of(
                EvalCase.answerable("How many days of annual leave do I get?",
                        List.of("Leave Policy"), List.of("24 days"))))
                .results().get(0);

        assertThat(result.citationRecall()).isEqualTo(1.0);
        assertThat(result.answerTermCoverage()).isEqualTo(1.0);
        assertThat(result.unsupportedNumbers()).containsExactly("5000");
        assertThat(result.passed()).isFalse();
    }

    @Test
    void unsupportedWordsAreReportedButDoNotFailTheCase() {
        RagChatService service = mock(RagChatService.class);
        when(service.ask("How many days of annual leave do I get?"))
                .thenReturn(answerWithContext(
                        "You get 24 days of annual leave, enjoy your holiday.",
                        "Employees are entitled to 24 days of annual leave each year.",
                        "Leave Policy"));

        EvalHarness.CaseResult result = new EvalHarness(service).evaluate(List.of(
                EvalCase.answerable("How many days of annual leave do I get?",
                        List.of("Leave Policy"), List.of("24 days"))))
                .results().get(0);

        // Honest paraphrase: faithfulness below 1.0 is a triage signal,
        // not a failure; only unsupported numbers gate the pass.
        assertThat(result.faithfulness()).isLessThan(1.0);
        assertThat(result.unsupportedTerms()).containsExactly("enjoy", "holiday");
        assertThat(result.passed()).isTrue();
    }

    @Test
    void missingCitationAndTermFailWithPartialScoresAndDiagnostics() {
        RagChatService service = mock(RagChatService.class);
        when(service.ask("How do I connect to the VPN from Pune?"))
                .thenReturn(answer("Install the VPN client and sign in with SSO.", "VPN Setup"));

        EvalHarness.EvalReport report = new EvalHarness(service).evaluate(List.of(
                EvalCase.answerable("How do I connect to the VPN from Pune?",
                        List.of("VPN Setup", "Office Locations"),
                        List.of("SSO", "Pune gateway"))));

        EvalHarness.CaseResult result = report.results().get(0);
        assertThat(result.passed()).isFalse();
        assertThat(result.refusalCorrect()).isTrue();
        // One of two expected citations and one of two terms (case-insensitive).
        assertThat(result.citationRecall()).isEqualTo(0.5);
        assertThat(result.answerTermCoverage()).isEqualTo(0.5);
        assertThat(result.missingCitationTitles()).containsExactly("Office Locations");
        assertThat(result.missingAnswerTerms()).containsExactly("Pune gateway");
    }

    @Test
    void correctRefusalPasses() {
        RagChatService service = mock(RagChatService.class);
        when(service.ask("What is the cafeteria menu?"))
                .thenReturn(new RagChatService.Answer(RagChatService.DONT_KNOW, List.of()));

        EvalHarness.EvalReport report = new EvalHarness(service).evaluate(
                List.of(EvalCase.refusal("What is the cafeteria menu?")));

        assertThat(report.passed()).isEqualTo(1);
        assertThat(report.refusalAccuracy()).isEqualTo(1.0);
        // A refusal makes no claims, so it is trivially faithful.
        assertThat(report.results().get(0).faithfulness()).isEqualTo(1.0);
    }

    @Test
    void answeringARefusalCaseFailsAsHallucination() {
        RagChatService service = mock(RagChatService.class);
        when(service.ask("What is the cafeteria menu?"))
                .thenReturn(answer("Today it is biryani.", "Leave Policy"));

        EvalHarness.CaseResult result = new EvalHarness(service)
                .evaluate(List.of(EvalCase.refusal("What is the cafeteria menu?")))
                .results().get(0);

        assertThat(result.passed()).isFalse();
        assertThat(result.refusalCorrect()).isFalse();
        assertThat(result.citationRecall()).isZero();
        assertThat(result.answerTermCoverage()).isZero();
    }

    @Test
    void refusingAnAnswerableCaseFails() {
        RagChatService service = mock(RagChatService.class);
        when(service.ask("How many days of annual leave do I get?"))
                .thenReturn(new RagChatService.Answer(RagChatService.DONT_KNOW, List.of()));

        EvalHarness.CaseResult result = new EvalHarness(service).evaluate(List.of(
                EvalCase.answerable("How many days of annual leave do I get?",
                        List.of("Leave Policy"), List.of("24 days"))))
                .results().get(0);

        assertThat(result.passed()).isFalse();
        assertThat(result.refusalCorrect()).isFalse();
        assertThat(result.citationRecall()).isZero();
        assertThat(result.answerTermCoverage()).isZero();
    }

    @Test
    void aggregatesAcrossAMixedGoldenSet() {
        RagChatService service = mock(RagChatService.class);
        when(service.ask("q1")).thenReturn(answer("24 days", "Leave Policy"));
        when(service.ask("q2")).thenReturn(answer("24 days", "Leave Policy"));
        when(service.ask("q3")).thenReturn(
                new RagChatService.Answer(RagChatService.DONT_KNOW, List.of()));
        when(service.ask("q4")).thenReturn(answer("Made up.", "Leave Policy"));

        EvalHarness.EvalReport report = new EvalHarness(service).evaluate(List.of(
                EvalCase.answerable("q1", List.of("Leave Policy"), List.of("24 days")),
                EvalCase.answerable("q2", List.of("Leave Policy", "Sick Leave"), List.of("24 days")),
                EvalCase.refusal("q3"),
                EvalCase.refusal("q4")));

        assertThat(report.total()).isEqualTo(4);
        assertThat(report.passed()).isEqualTo(2);
        assertThat(report.passRate()).isEqualTo(0.5);
        // Citation recall per case: 1, 0.5, 1, 0 -> mean 0.625.
        assertThat(report.meanCitationRecall()).isEqualTo(0.625);
        // Term coverage per case: 1, 1, 1, 0 -> mean 0.75.
        assertThat(report.meanAnswerTermCoverage()).isEqualTo(0.75);
        assertThat(report.refusalAccuracy()).isEqualTo(0.75);
        assertThat(report.meanFaithfulness()).isEqualTo(1.0);
        assertThat(report.summary()).contains("2/4 passed (50%)", "faithfulness 1.00");
    }

    @Test
    void rejectsEmptyGoldenSetAndInvalidCases() {
        EvalHarness harness = new EvalHarness(mock(RagChatService.class));
        assertThatThrownBy(() -> harness.evaluate(List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EvalCase.refusal("  "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EvalCase("q", List.of("Leave Policy"), List.of(), true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("refusal case");
        assertThatThrownBy(() -> EvalCase.answerable("q", List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least one");
    }

    @Test
    void scoresTheRealStubPipelineEndToEnd() {
        StubModelConfig config = new StubModelConfig();
        VectorStore store = SimpleVectorStore.builder(config.stubEmbeddingModel()).build();
        new IngestionService(store).ingest("VPN Setup", "kb/vpn.md",
                "To connect to the company VPN, install the client, sign in with SSO "
                        + "and choose the Pune gateway.");
        RagChatService service = new RagChatService(store, config.stubChatModel(), 4, 0.1);

        EvalHarness.EvalReport report = new EvalHarness(service).evaluate(List.of(
                EvalCase.answerable("How do I connect to the VPN?",
                        List.of("VPN Setup"), List.of()),
                EvalCase.refusal("zebra quantum banana trombone")));

        assertThat(report.passRate()).isEqualTo(1.0);
        assertThat(report.summary()).contains("2/2 passed (100%)");
        // The stub chat model returns a canned sentence, not grounded text,
        // and faithfulness says so plainly: 0.0 for the answered case, 1.0
        // for the refusal. It still passes because it invents no numbers.
        assertThat(report.results().get(0).faithfulness()).isZero();
        assertThat(report.meanFaithfulness()).isEqualTo(0.5);
    }
}
