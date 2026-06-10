package poc.app.policy;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PolicyEvaluatorTest {

    private static final int CURRENT_YEAR = 2026;

    private final PolicyEvaluator evaluator = new PolicyEvaluator();

    @Test
    void birthyear가_있으면_나이를_계산해_14세미만은_법정대리인동의_필요() {
        var decision = evaluator.evaluate("10~14", "2014", CURRENT_YEAR);
        assertThat(decision.ageGroup()).isEqualTo("CHILD");
        assertThat(decision.requiresGuardianConsent()).isTrue();
        assertThat(decision.ageVerificationRequired()).isFalse();
        assertThat(decision.seniorBenefit()).isFalse();
    }

    @Test
    void 청소년은_TEEN으로_분류() {
        var decision = evaluator.evaluate("15~19", "2008", CURRENT_YEAR);
        assertThat(decision.ageGroup()).isEqualTo("TEEN");
        assertThat(decision.requiresGuardianConsent()).isFalse();
    }

    @Test
    void birthyear가_없으면_age_range_하한으로_판정() {
        var decision = evaluator.evaluate("30~39", null, CURRENT_YEAR);
        assertThat(decision.ageGroup()).isEqualTo("ADULT");
    }

    @Test
    void 노인은_SENIOR_분류와_혜택_부여() {
        var decision = evaluator.evaluate("60~69", "1958", CURRENT_YEAR);
        assertThat(decision.ageGroup()).isEqualTo("SENIOR");
        assertThat(decision.seniorBenefit()).isTrue();
    }

    @Test
    void 연령정보가_모두_없으면_UNKNOWN과_연령확인_필요() {
        var decision = evaluator.evaluate(null, null, CURRENT_YEAR);
        assertThat(decision.ageGroup()).isEqualTo("UNKNOWN");
        assertThat(decision.ageVerificationRequired()).isTrue();
        assertThat(decision.requiresGuardianConsent()).isFalse();
    }
}
