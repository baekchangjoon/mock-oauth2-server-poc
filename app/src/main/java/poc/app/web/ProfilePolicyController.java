package poc.app.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import poc.app.identity.IdentityClient;
import poc.app.policy.PolicyEvaluator;
import poc.app.policy.UserSeedRepository;

import java.time.Year;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class ProfilePolicyController {

    private final PolicyEvaluator policyEvaluator = new PolicyEvaluator();
    private final UserSeedRepository userSeedRepository;
    private final IdentityClient identityClient;

    public ProfilePolicyController(UserSeedRepository userSeedRepository, IdentityClient identityClient) {
        this.userSeedRepository = userSeedRepository;
        this.identityClient = identityClient;
    }

    /** 페르소나 소비 API: L1(JWT claims) + L2(도메인 시드) + L3(본인인증)를 합성한 정책 판정. */
    @GetMapping("/api/profile-policy")
    public Map<String, Object> profilePolicy(@AuthenticationPrincipal Jwt jwt) {
        String sub = jwt.getSubject();
        var decision = policyEvaluator.evaluate(
                jwt.getClaimAsString("age_range"),
                jwt.getClaimAsString("birthyear"),
                Year.now().getValue());
        var seed = userSeedRepository.find(sub);
        var identity = identityClient.lookup(sub);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sub", sub);
        result.put("ageGroup", decision.ageGroup());
        result.put("requiresGuardianConsent", decision.requiresGuardianConsent());
        result.put("ageVerificationRequired", decision.ageVerificationRequired());
        result.put("seniorBenefit", decision.seniorBenefit());
        result.put("militaryDiscount",
                seed.map(s -> "MILITARY".equals(s.userGrade())).orElse(false));
        result.put("overseasKorean",
                seed.map(s -> "OVERSEAS_KOREAN".equals(s.residency())).orElse(false));
        result.put("foreignerFlow", identity.foreigner());
        result.put("identityVerified", identity.verified());
        return result;
    }
}
