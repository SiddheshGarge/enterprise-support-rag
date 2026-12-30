package io.github.siddheshgarge.supportrag.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GoldenSetLoaderTest {

    private final GoldenSetLoader loader = new GoldenSetLoader();

    private List<EvalCase> load(String content) {
        return loader.load(new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)),
                "test.jsonl");
    }

    @Test
    void parsesAnswerableAndRefusalCasesSkippingCommentsAndBlankLines() {
        List<EvalCase> cases = load("""
                # leave questions

                {"question": "How many days of annual leave do employees get?", \
                "expectedCitationTitles": ["Leave Policy"], "expectedAnswerTerms": ["24 days"]}
                {"question": "What is the cafeteria menu today?", "expectRefusal": true}
                """);

        assertThat(cases).hasSize(2);
        assertThat(cases.get(0).expectedCitationTitles()).containsExactly("Leave Policy");
        assertThat(cases.get(0).expectedAnswerTerms()).containsExactly("24 days");
        assertThat(cases.get(0).expectRefusal()).isFalse();
        assertThat(cases.get(1).expectRefusal()).isTrue();
        assertThat(cases.get(1).expectedCitationTitles()).isEmpty();
    }

    @Test
    void omittedExpectationListsDefaultToEmpty() {
        List<EvalCase> cases = load(
                "{\"question\": \"q\", \"expectedAnswerTerms\": [\"24 days\"]}");

        assertThat(cases.get(0).expectedCitationTitles()).isEmpty();
        assertThat(cases.get(0).expectedAnswerTerms()).containsExactly("24 days");
    }

    @Test
    void loadsFromAPath(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("golden.jsonl");
        Files.writeString(file, "{\"question\": \"q\", \"expectRefusal\": true}\n");

        assertThat(loader.load(file)).hasSize(1);
    }

    @Test
    void bundledSampleGoldenSetLoads() {
        InputStream in = getClass().getResourceAsStream("/eval/golden-set.jsonl");
        assertThat(in).isNotNull();

        List<EvalCase> cases = loader.load(in, "eval/golden-set.jsonl");

        assertThat(cases).hasSize(5);
        assertThat(cases.stream().filter(EvalCase::expectRefusal)).hasSize(2);
    }

    @Test
    void invalidJsonFailsWithTheLineNumber() {
        assertThatThrownBy(() -> load("""
                {"question": "q", "expectRefusal": true}
                not json
                """))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("test.jsonl:2")
                .hasMessageContaining("invalid JSON");
    }

    @Test
    void unknownFieldAndWrongTypesFailWithTheLineNumber() {
        assertThatThrownBy(() -> load(
                "{\"question\": \"q\", \"expectedCitations\": [\"Leave Policy\"]}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("test.jsonl:1")
                .hasMessageContaining("unknown field 'expectedCitations'");
        assertThatThrownBy(() -> load(
                "{\"question\": \"q\", \"expectedAnswerTerms\": \"24 days\"}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'expectedAnswerTerms' must be an array of strings");
        assertThatThrownBy(() -> load("{\"question\": 42, \"expectRefusal\": true}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'question' is required and must be a string");
        assertThatThrownBy(() -> load("{\"question\": \"q\", \"expectRefusal\": \"yes\"}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'expectRefusal' must be a boolean");
    }

    @Test
    void caseRejectedByEvalCaseValidationFailsWithTheLineNumber() {
        // A refusal case must not declare expectations.
        assertThatThrownBy(() -> load(
                "{\"question\": \"q\", \"expectRefusal\": true, "
                        + "\"expectedAnswerTerms\": [\"24 days\"]}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("test.jsonl:1")
                .hasMessageContaining("refusal case");
    }

    @Test
    void duplicateQuestionsAndEmptyFilesAreRejected() {
        assertThatThrownBy(() -> load("""
                {"question": "Same question?", "expectRefusal": true}
                {"question": "same question?", "expectRefusal": true}
                """))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("test.jsonl:2")
                .hasMessageContaining("duplicate question");
        assertThatThrownBy(() -> load("# only a comment\n\n"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("contains no cases");
    }
}
