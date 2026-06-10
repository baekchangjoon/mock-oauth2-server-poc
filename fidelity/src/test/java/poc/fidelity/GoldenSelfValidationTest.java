package poc.fidelity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

/** golden 파일 자체가 포맷 룰을 통과하는지 — 룰·golden 둘 중 하나가 틀리면 여기서 잡힌다. */
class GoldenSelfValidationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonNode golden(String name) throws Exception {
        return MAPPER.readTree(Path.of("golden", name).toFile());
    }

    @Test
    void kakaoGoldenPassesRules() throws Exception {
        FidelityRules.validateKakaoClaimFormats(golden("kakao-userinfo.json").get("kakao_account"));
    }

    @Test
    void naverGoldenPassesRules() throws Exception {
        FidelityRules.validateNaverUserInfo(golden("naver-userinfo.json"));
    }

    @Test
    void identityGoldenPassesRules() throws Exception {
        FidelityRules.validateIdentityVerification(golden("identity-verification.json"));
    }
}
