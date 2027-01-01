package io.github.siddheshgarge.supportrag.eval;

import io.github.siddheshgarge.supportrag.rag.RagChatService;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Deterministic evaluation harness: runs a golden set of {@link EvalCase}s
 * through the real {@link RagChatService} and scores each answer on
 *
 * <ul>
 *   <li><b>citation recall</b> — fraction of expected document titles cited;</li>
 *   <li><b>answer-term coverage</b> — fraction of expected terms present in
 *       the answer (case-insensitive);</li>
 *   <li><b>refusal correctness</b> — refused exactly when the case expects it;</li>
 *   <li><b>faithfulness</b> — fraction of the answer's content terms present
 *       in the retrieved chunks, with the unsupported terms listed
 *       ({@link FaithfulnessScorer}).</li>
 * </ul>
 *
 * <p>A case passes only when citation recall, answer-term coverage and
 * refusal correctness are perfect <em>and</em> the answer contains no number
 * absent from the retrieved context. Faithfulness itself is reported rather
 * than gated: it is a lexical proxy, so honest paraphrase scores below 1.0,
 * but a hallucinated figure has no innocent explanation. The partial scores
 * are still reported so a near miss is distinguishable from a total failure.
 * No LLM judge is involved, so results are reproducible offline (stub
 * profile) and in CI.
 */
public class EvalHarness {

    /** Scored outcome of one case, including what was missing. */
    public record CaseResult(String question,
                             boolean passed,
                             boolean refusalCorrect,
                             double citationRecall,
                             double answerTermCoverage,
                             double faithfulness,
                             String answer,
                             List<RagChatService.Citation> citations,
                             List<String> missingCitationTitles,
                             List<String> missingAnswerTerms,
                             List<String> unsupportedTerms,
                             List<String> unsupportedNumbers) {}

    /** Aggregate scores over a golden set. */
    public record EvalReport(List<CaseResult> results,
                             int total,
                             int passed,
                             double passRate,
                             double meanCitationRecall,
                             double meanAnswerTermCoverage,
                             double meanFaithfulness,
                             double refusalAccuracy) {

        /** One-line summary suitable for a CI log or a README badge. */
        public String summary() {
            return String.format(Locale.ROOT,
                    "eval: %d/%d passed (%.0f%%), citation recall %.2f, "
                            + "answer-term coverage %.2f, faithfulness %.2f, "
                            + "refusal accuracy %.2f",
                    passed, total, passRate * 100,
                    meanCitationRecall, meanAnswerTermCoverage,
                    meanFaithfulness, refusalAccuracy);
        }
    }

    private final RagChatService chatService;

    public EvalHarness(RagChatService chatService) {
        this.chatService = Objects.requireNonNull(chatService, "chatService");
    }

    public EvalReport evaluate(List<EvalCase> cases) {
        if (cases == null || cases.isEmpty()) {
            throw new IllegalArgumentException("cases must not be null or empty");
        }
        List<CaseResult> results = cases.stream().map(this::evaluateCase).toList();
        int passed = (int) results.stream().filter(CaseResult::passed).count();
        return new EvalReport(
                results,
                results.size(),
                passed,
                (double) passed / results.size(),
                mean(results.stream().mapToDouble(CaseResult::citationRecall).toArray()),
                mean(results.stream().mapToDouble(CaseResult::answerTermCoverage).toArray()),
                mean(results.stream().mapToDouble(CaseResult::faithfulness).toArray()),
                (double) results.stream().filter(CaseResult::refusalCorrect).count() / results.size());
    }

    private CaseResult evaluateCase(EvalCase evalCase) {
        RagChatService.Answer answer = chatService.ask(evalCase.question());
        boolean refused = RagChatService.DONT_KNOW.equals(answer.answer());
        boolean refusalCorrect = refused == evalCase.expectRefusal();

        List<String> missingCitations;
        List<String> missingTerms;
        double citationRecall;
        double answerTermCoverage;
        if (evalCase.expectRefusal()) {
            // Refusing with no citations is the only correct outcome; an
            // answered refusal case is a hallucination, scored zero.
            missingCitations = List.of();
            missingTerms = List.of();
            citationRecall = refused && answer.citations().isEmpty() ? 1.0 : 0.0;
            answerTermCoverage = refused ? 1.0 : 0.0;
        } else {
            Set<String> citedTitles = answer.citations().stream()
                    .map(citation -> citation.title().toLowerCase(Locale.ROOT))
                    .collect(Collectors.toSet());
            missingCitations = evalCase.expectedCitationTitles().stream()
                    .filter(title -> !citedTitles.contains(title.toLowerCase(Locale.ROOT)))
                    .toList();
            String answerText = answer.answer().toLowerCase(Locale.ROOT);
            missingTerms = evalCase.expectedAnswerTerms().stream()
                    .filter(term -> !answerText.contains(term.toLowerCase(Locale.ROOT)))
                    .toList();
            citationRecall = fractionPresent(
                    evalCase.expectedCitationTitles().size(), missingCitations.size());
            answerTermCoverage = fractionPresent(
                    evalCase.expectedAnswerTerms().size(), missingTerms.size());
        }

        // A refusal makes no claims, so it is trivially faithful; any real
        // answer is scored against the chunks it was grounded on.
        FaithfulnessScorer.Result faithfulness = refused
                ? new FaithfulnessScorer.Result(1.0, List.of(), List.of())
                : FaithfulnessScorer.score(answer.answer(), answer.retrievedContext());

        boolean passed = refusalCorrect && citationRecall == 1.0 && answerTermCoverage == 1.0
                && faithfulness.unsupportedNumbers().isEmpty();
        return new CaseResult(evalCase.question(), passed, refusalCorrect,
                citationRecall, answerTermCoverage, faithfulness.score(), answer.answer(),
                answer.citations(), missingCitations, missingTerms,
                faithfulness.unsupportedTerms(), faithfulness.unsupportedNumbers());
    }

    /** Present/total, with an empty expectation counting as vacuously met. */
    private static double fractionPresent(int expected, int missing) {
        return expected == 0 ? 1.0 : (double) (expected - missing) / expected;
    }

    private static double mean(double[] values) {
        double sum = 0;
        for (double value : values) {
            sum += value;
        }
        return sum / values.length;
    }
}
