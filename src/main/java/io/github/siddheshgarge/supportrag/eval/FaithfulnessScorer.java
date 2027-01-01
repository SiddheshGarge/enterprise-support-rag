package io.github.siddheshgarge.supportrag.eval;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic faithfulness check: is what the answer says actually in the
 * retrieved chunks it was grounded on?
 *
 * <p>This is a lexical proxy, not an LLM judge. The score is the fraction of
 * the answer's distinct content terms (stopwords removed, case-insensitive,
 * simple plurals normalised) that appear in the retrieved context, and the
 * unsupported terms are listed so a human can triage them. Paraphrase is
 * penalised by construction, so the score is a regression signal rather than
 * a hard gate.
 *
 * <p>Numbers are treated more strictly and reported separately: a figure in
 * the answer that appears nowhere in the context (30 days of leave when the
 * policy says 24) is exactly the hallucination that hurts in a support
 * answer, and unlike a synonym it has no innocent explanation. The harness
 * fails a case on unsupported numbers even when every other score is perfect.
 */
public final class FaithfulnessScorer {

    /** Scored outcome: overall support plus the exact terms to triage. */
    public record Result(double score,
                         List<String> unsupportedTerms,
                         List<String> unsupportedNumbers) {}

    private static final Pattern TOKEN = Pattern.compile("[a-z]+|[0-9]+(?:\\.[0-9]+)?");
    private static final Pattern THOUSANDS_SEPARATOR = Pattern.compile("(?<=\\d),(?=\\d)");

    private static final Set<String> STOPWORDS = Set.of(
            "a", "an", "and", "are", "as", "at", "be", "by", "do", "does", "for",
            "from", "get", "has", "have", "how", "i", "if", "in", "is", "it",
            "its", "no", "not", "of", "on", "or", "so", "that", "the", "then",
            "there", "this", "to", "under", "up", "via", "was", "what", "when",
            "where", "which", "who", "will", "with", "you", "your");

    private FaithfulnessScorer() {}

    /**
     * Scores {@code answer} against the retrieved chunk texts. An answer with
     * no content terms makes no claims and scores 1.0; an answer scored
     * against empty context scores 0.0 with every term unsupported.
     */
    public static Result score(String answer, List<String> retrievedContext) {
        if (answer == null) {
            throw new IllegalArgumentException("answer must not be null");
        }
        if (retrievedContext == null) {
            throw new IllegalArgumentException("retrievedContext must not be null");
        }
        Set<String> contextTerms = new LinkedHashSet<>();
        for (String chunk : retrievedContext) {
            if (chunk == null) {
                throw new IllegalArgumentException("retrievedContext must not contain null chunks");
            }
            contextTerms.addAll(tokens(chunk));
        }

        Set<String> contentTerms = new LinkedHashSet<>();
        Set<String> numbers = new LinkedHashSet<>();
        for (String token : tokens(answer)) {
            if (Character.isDigit(token.charAt(0))) {
                numbers.add(token);
                contentTerms.add(token);
            } else if (!STOPWORDS.contains(token)) {
                contentTerms.add(token);
            }
        }

        List<String> unsupportedTerms = new ArrayList<>();
        for (String term : contentTerms) {
            if (!isSupported(term, contextTerms)) {
                unsupportedTerms.add(term);
            }
        }
        List<String> unsupportedNumbers = numbers.stream()
                .filter(number -> !contextTerms.contains(number))
                .toList();

        double score = contentTerms.isEmpty()
                ? 1.0
                : (double) (contentTerms.size() - unsupportedTerms.size()) / contentTerms.size();
        return new Result(score, List.copyOf(unsupportedTerms), unsupportedNumbers);
    }

    /** Exact match, or a simple plural on either side ("days" vs "day"). */
    private static boolean isSupported(String term, Set<String> contextTerms) {
        return contextTerms.contains(term)
                || contextTerms.contains(singular(term))
                || contextTerms.contains(term + "s")
                || contextTerms.contains(term + "es");
    }

    private static String singular(String term) {
        if (term.endsWith("es") && term.length() > 3) {
            return term.substring(0, term.length() - 2);
        }
        if (term.endsWith("s") && term.length() > 2) {
            return term.substring(0, term.length() - 1);
        }
        return term;
    }

    private static List<String> tokens(String text) {
        String normalised = THOUSANDS_SEPARATOR.matcher(text.toLowerCase(Locale.ROOT))
                .replaceAll("");
        List<String> tokens = new ArrayList<>();
        Matcher matcher = TOKEN.matcher(normalised);
        while (matcher.find()) {
            tokens.add(matcher.group());
        }
        return tokens;
    }
}
