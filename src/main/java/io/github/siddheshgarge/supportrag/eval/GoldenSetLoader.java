package io.github.siddheshgarge.supportrag.eval;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Loads a golden set from a JSON Lines file: one {@link EvalCase} per line, so
 * the set is reviewable in a pull request and diffable as it grows, instead of
 * being buried in test code.
 *
 * <pre>{@code
 * {"question": "How many days of annual leave do employees get?",
 *  "expectedCitationTitles": ["Leave Policy"], "expectedAnswerTerms": ["24 days"]}
 * {"question": "What is the cafeteria menu today?", "expectRefusal": true}
 * }</pre>
 *
 * <p>Blank lines and lines starting with {@code #} are ignored, so sections can
 * be commented. {@code expectedCitationTitles} and {@code expectedAnswerTerms}
 * default to empty and {@code expectRefusal} to {@code false}. Parsing is
 * strict on purpose: an unknown field, a wrong type, a case that
 * {@link EvalCase} rejects, or a duplicate question fails the load with the
 * line number, because a silently skipped or duplicated case would quietly
 * change what the eval score means.
 */
public final class GoldenSetLoader {

    private static final Set<String> KNOWN_FIELDS = Set.of(
            "question", "expectedCitationTitles", "expectedAnswerTerms", "expectRefusal");

    private final ObjectMapper mapper = new ObjectMapper();

    /** Loads the golden set at {@code path} (UTF-8 JSON Lines). */
    public List<EvalCase> load(Path path) throws IOException {
        try (InputStream in = Files.newInputStream(path)) {
            return load(in, path.toString());
        }
    }

    /** Loads a golden set from a stream, e.g. a classpath resource. */
    public List<EvalCase> load(InputStream in, String sourceName) {
        List<EvalCase> cases = new ArrayList<>();
        Set<String> seenQuestions = new HashSet<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                EvalCase evalCase = parseCase(trimmed, sourceName, lineNumber);
                if (!seenQuestions.add(evalCase.question().trim().toLowerCase(Locale.ROOT))) {
                    throw error(sourceName, lineNumber,
                            "duplicate question: " + evalCase.question());
                }
                cases.add(evalCase);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("could not read golden set " + sourceName, e);
        }
        if (cases.isEmpty()) {
            throw new IllegalArgumentException(
                    "golden set " + sourceName + " contains no cases");
        }
        return List.copyOf(cases);
    }

    private EvalCase parseCase(String line, String sourceName, int lineNumber) {
        JsonNode node;
        try {
            node = mapper.readTree(line);
        } catch (JsonProcessingException e) {
            throw error(sourceName, lineNumber, "invalid JSON: " + e.getOriginalMessage());
        }
        if (node == null || !node.isObject()) {
            throw error(sourceName, lineNumber, "each line must be a JSON object");
        }
        node.fieldNames().forEachRemaining(field -> {
            if (!KNOWN_FIELDS.contains(field)) {
                throw error(sourceName, lineNumber, "unknown field '" + field + "'");
            }
        });
        String question = textField(node, "question", sourceName, lineNumber);
        List<String> citationTitles =
                stringListField(node, "expectedCitationTitles", sourceName, lineNumber);
        List<String> answerTerms =
                stringListField(node, "expectedAnswerTerms", sourceName, lineNumber);
        boolean expectRefusal = booleanField(node, "expectRefusal", sourceName, lineNumber);
        try {
            return new EvalCase(question, citationTitles, answerTerms, expectRefusal);
        } catch (IllegalArgumentException e) {
            // EvalCase validation, rethrown with its location in the file.
            throw error(sourceName, lineNumber, e.getMessage());
        }
    }

    private String textField(JsonNode node, String field, String source, int line) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual()) {
            throw error(source, line, "'" + field + "' is required and must be a string");
        }
        return value.asText();
    }

    private List<String> stringListField(JsonNode node, String field, String source, int line) {
        JsonNode value = node.get(field);
        if (value == null) {
            return List.of();
        }
        if (!value.isArray()) {
            throw error(source, line, "'" + field + "' must be an array of strings");
        }
        List<String> values = new ArrayList<>();
        for (JsonNode element : value) {
            if (!element.isTextual()) {
                throw error(source, line, "'" + field + "' must be an array of strings");
            }
            values.add(element.asText());
        }
        return values;
    }

    private boolean booleanField(JsonNode node, String field, String source, int line) {
        JsonNode value = node.get(field);
        if (value == null) {
            return false;
        }
        if (!value.isBoolean()) {
            throw error(source, line, "'" + field + "' must be a boolean");
        }
        return value.asBoolean();
    }

    private static IllegalArgumentException error(String source, int line, String message) {
        return new IllegalArgumentException(source + ":" + line + ": " + message);
    }
}
