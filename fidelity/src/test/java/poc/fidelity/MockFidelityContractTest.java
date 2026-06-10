package poc.fidelity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.restassured.RestAssured;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Base64;

/**
 * mock이 만들어 주는 응답이 golden(실 provider 스펙)과 같은 모양인지 검증.
 * 실행 전제: docker compose 환경 기동 (mock 8090, wiremock 8091).
 */
@Tag("contract")
class MockFidelityContractTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String MOCK_BASE = "http://localhost:8090";
    private static final String WIREMOCK_BASE = "http://localhost:8091";

    @Test
    @DisplayName("카카오: 모든 페르소나의 mock JWT 클레임이 카카오 필드 포맷을 따른다")
    void kakaoPersonaClaimsFollowKakaoFormats() throws Exception {
        JsonNode catalog = MAPPER.readTree(Path.of("..", "personas", "catalog.json").toFile());
        for (JsonNode persona : catalog.get("personas")) {
            String accessToken = RestAssured.given()
                    .formParam("grant_type", "client_credentials")
                    .formParam("client_id", "fidelity")
                    .formParam("client_secret", "fidelity")
                    .formParam("scope", "persona:" + persona.get("id").asText())
                    .post(MOCK_BASE + "/kakao/token")
                    .then().statusCode(200)
                    .extract().path("access_token");
            JsonNode claims = decodeJwtPayload(accessToken);
            FidelityRules.validateKakaoClaimFormats(claims);
        }
    }

    @Test
    @DisplayName("네이버: WireMock userinfo 스텁이 golden과 동일 스키마·포맷이다")
    void naverStubMatchesGoldenSchema() throws Exception {
        JsonNode actual = MAPPER.readTree(
                RestAssured.get(WIREMOCK_BASE + "/v1/nid/me").then().statusCode(200)
                        .extract().asString());
        FidelityRules.validateNaverUserInfo(actual);
        JsonNode golden = MAPPER.readTree(Path.of("golden", "naver-userinfo.json").toFile());
        FidelityRules.requireGoldenKeys(golden, actual, "");
    }

    @Test
    @DisplayName("본인인증: WireMock 스텁이 golden과 동일 스키마·포맷이다")
    void identityStubMatchesGoldenSchema() throws Exception {
        JsonNode actual = MAPPER.readTree(
                RestAssured.get(WIREMOCK_BASE + "/identity-verifications/persona-foreigner")
                        .then().statusCode(200)
                        .extract().asString());
        FidelityRules.validateIdentityVerification(actual);
        JsonNode golden = MAPPER.readTree(Path.of("golden", "identity-verification.json").toFile());
        FidelityRules.requireGoldenKeys(golden, actual, "");
    }

    private JsonNode decodeJwtPayload(String jwt) throws Exception {
        String payload = jwt.split("\\.")[1];
        return MAPPER.readTree(Base64.getUrlDecoder().decode(payload));
    }
}
