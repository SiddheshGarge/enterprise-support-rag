package io.github.siddheshgarge.supportrag.eval;

import java.util.List;

/**
 * One golden-set case for evaluating the RAG pipeline.
 *
 * <p>An answerable case names the document titles that must be cited and the
 * terms the answer must contain (matched case-insensitively), so a regression
 * in retrieval or grounding shows up as a score drop rather than a vibe.
 * A refusal case asserts the opposite: the documents do not cover the
 * question, so the service must say "I don't know" with no citations.
 *
 * @param question               the question put to the service
 * @param expectedCitationTitles titles that must appear in the citations
 * @param expectedAnswerTerms    terms that must appear in the answer text
 * @param expectRefusal          true when the correct behaviour is to refuse
 */
public record EvalCase(String question,
                       List<String> expectedCitationTitles,
                       List<String> expectedAnswerTerms,
                       boolean expectRefusal) {

    public EvalCase {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("question must not be blank");
        }
        expectedCitationTitles = validated(expectedCitationTitles, "expectedCitationTitles");
        expectedAnswerTerms = validated(expectedAnswerTerms, "expectedAnswerTerms");
        if (expectRefusal && (!expectedCitationTitles.isEmpty() || !expectedAnswerTerms.isEmpty())) {
            throw new IllegalArgumentException(
                    "a refusal case must not declare expected citations or answer terms");
        }
        if (!expectRefusal && expectedCitationTitles.isEmpty() && expectedAnswerTerms.isEmpty()) {
            throw new IllegalArgumentException(
                    "an answerable case must declare at least one expected citation or answer term");
        }
    }

    /** A question the indexed documents should answer, with its expected evidence. */
    public static EvalCase answerable(String question,
                                      List<String> expectedCitationTitles,
                                      List<String> expectedAnswerTerms) {
        return new EvalCase(question, expectedCitationTitles, expectedAnswerTerms, false);
    }

    /** A question the indexed documents do not cover; refusing is the pass. */
    public static EvalCase refusal(String question) {
        return new EvalCase(question, List.of(), List.of(), true);
    }

    private static List<String> validated(List<String> values, String name) {
        if (values == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        for (String value : values) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(name + " must not contain blank entries");
            }
        }
        return List.copyOf(values);
    }
}
