package poc.fidelity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.restassured.RestAssured;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.file.Path;

/**
 * 주기적 실계정 카나리: 실 provider 응답을 mock과 같은 룰 + golden 스키마로 검증해
 * provider-side drift(예: 네이버 2022 null 회귀)를 탐지한다.
 * 토큰 env가 없으면 자동 skip — CI 시크릿 등록 후에만 실동작한다.
 */
@Tag("canary")
class CanaryFidelityTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    @DisplayName("카카오 실계정: /v2/user/me 스키마·포맷이 golden과 일치")
    @EnabledIfEnvironmentVariable(named = "KAKAO_TEST_TOKEN", matches = ".+")
    void kakaoRealUserMeMatchesGolden() throws Exception {
        JsonNode actual = MAPPER.readTree(RestAssured.given()
                .header("Authorization", "Bearer " + System.getenv("KAKAO_TEST_TOKEN"))
                .get("https://kapi.kakao.com/v2/user/me")
                .then().statusCode(200)
                .extract().asString());
        FidelityRules.validateKakaoClaimFormats(actual.get("kakao_account"));
        JsonNode golden = MAPPER.readTree(Path.of("golden", "kakao-userinfo.json").toFile());
        FidelityRules.requireGoldenKeys(golden, actual, "");
    }

    @Test
    @DisplayName("네이버 실계정: /v1/nid/me 스키마·포맷이 golden과 일치")
    @EnabledIfEnvironmentVariable(named = "NAVER_TEST_TOKEN", matches = ".+")
    void naverRealUserInfoMatchesGolden() throws Exception {
        JsonNode actual = MAPPER.readTree(RestAssured.given()
                .header("Authorization", "Bearer " + System.getenv("NAVER_TEST_TOKEN"))
                .get("https://openapi.naver.com/v1/nid/me")
                .then().statusCode(200)
                .extract().asString());
        FidelityRules.validateNaverUserInfo(actual);
        JsonNode golden = MAPPER.readTree(Path.of("golden", "naver-userinfo.json").toFile());
        FidelityRules.requireGoldenKeys(golden, actual, "");
    }
}
