package poc.app.policy;

/**
 * L1 소셜 클레임(카카오 age_range 형식 "NN~NN", birthyear "YYYY")으로 연령 정책을 판정한다.
 * birthyear가 있으면 우선 사용하고, 없으면 age_range 하한으로 근사한다.
 */
public class PolicyEvaluator {

    public record PolicyDecision(
            String ageGroup,
            boolean requiresGuardianConsent,
            boolean ageVerificationRequired,
            boolean seniorBenefit) {
    }

    public PolicyDecision evaluate(String ageRange, String birthyear, int currentYear) {
        Integer age = resolveAge(ageRange, birthyear, currentYear);
        if (age == null) {
            return new PolicyDecision("UNKNOWN", false, true, false);
        }
        if (age < 14) {
            return new PolicyDecision("CHILD", true, false, false);
        }
        if (age < 20) {
            return new PolicyDecision("TEEN", false, false, false);
        }
        if (age < 60) {
            return new PolicyDecision("ADULT", false, false, false);
        }
        return new PolicyDecision("SENIOR", false, false, true);
    }

    private Integer resolveAge(String ageRange, String birthyear, int currentYear) {
        if (birthyear != null) {
            return currentYear - Integer.parseInt(birthyear);
        }
        if (ageRange != null) {
            return Integer.parseInt(ageRange.split("~")[0]);
        }
        return null;
    }
}
