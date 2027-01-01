package io.github.siddheshgarge.supportrag.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class FaithfulnessScorerTest {

    @Test
    void fullySupportedAnswerScoresOne() {
        FaithfulnessScorer.Result result = FaithfulnessScorer.score(
                "You get 24 days of annual leave.",
                List.of("Employees get 24 days of annual leave each year."));

        assertThat(result.score()).isEqualTo(1.0);
        assertThat(result.unsupportedTerms()).isEmpty();
        assertThat(result.unsupportedNumbers()).isEmpty();
    }

    @Test
    void partialSupportScoresFractionAndListsUnsupportedTerms() {
        FaithfulnessScorer.Result result = FaithfulnessScorer.score(
                "Install the VPN client and choose the Pune gateway.",
                List.of("Install the VPN client and sign in with SSO."));

        // Content terms: install, vpn, client, choose, pune, gateway.
        assertThat(result.score()).isEqualTo(0.5);
        assertThat(result.unsupportedTerms()).containsExactly("choose", "pune", "gateway");
    }

    @Test
    void hallucinatedNumberIsReportedSeparately() {
        FaithfulnessScorer.Result result = FaithfulnessScorer.score(
                "You get 30 days of annual leave.",
                List.of("Employees get 24 days of annual leave each year."));

        assertThat(result.unsupportedNumbers()).containsExactly("30");
        assertThat(result.score()).isEqualTo(0.75);
    }

    @Test
    void thousandsSeparatorsAndDecimalsMatchContextFigures() {
        FaithfulnessScorer.Result result = FaithfulnessScorer.score(
                "The limit is 1,000 rupees at a rate of 8.5 percent.",
                List.of("limit 1000 rupees rate 8.5 percent"));

        assertThat(result.score()).isEqualTo(1.0);
        assertThat(result.unsupportedNumbers()).isEmpty();
    }

    @Test
    void caseAndSimplePluralsAreNormalised() {
        FaithfulnessScorer.Result result = FaithfulnessScorer.score(
                "DAYS of Leave",
                List.of("one day of leave"));

        assertThat(result.score()).isEqualTo(1.0);
        assertThat(result.unsupportedTerms()).isEmpty();
    }

    @Test
    void emptyContextSupportsNothing() {
        FaithfulnessScorer.Result result = FaithfulnessScorer.score(
                "You get 24 days of leave.", List.of());

        assertThat(result.score()).isZero();
        assertThat(result.unsupportedTerms())
                .containsExactly("24", "days", "leave");
        assertThat(result.unsupportedNumbers()).containsExactly("24");
    }

    @Test
    void answerWithNoContentTermsMakesNoClaimsAndScoresOne() {
        FaithfulnessScorer.Result result = FaithfulnessScorer.score(
                "It is what it is.", List.of("anything"));

        assertThat(result.score()).isEqualTo(1.0);
        assertThat(result.unsupportedTerms()).isEmpty();
    }

    @Test
    void repeatedTermsCountOnce() {
        FaithfulnessScorer.Result result = FaithfulnessScorer.score(
                "leave leave leave policy", List.of("leave"));

        assertThat(result.score()).isEqualTo(0.5);
        assertThat(result.unsupportedTerms()).containsExactly("policy");
    }

    @Test
    void rejectsNullInput() {
        assertThatThrownBy(() -> FaithfulnessScorer.score(null, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FaithfulnessScorer.score("answer", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FaithfulnessScorer.score(
                "answer", Arrays.asList("chunk", null)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
