package poc.blackbox;

import io.restassured.RestAssured;

/**
 * 3-프로세스 토폴로지 좌표.
 * - 앱/모크 모두 호스트에서 localhost 포트로 접근한다.
 * - 토큰 발급 시 Host 헤더를 컨테이너 내부 호스트명으로 명시해 iss 클레임을
 *   앱의 issuer-uri(http://mock-oauth2-server:8080/...)와 일치시킨다.
 */
public final class TestEnv {

    public static final String APP_BASE = "http://localhost:8080";
    public static final String MOCK_BASE = "http://localhost:8090";
    public static final String WIREMOCK_BASE = "http://localhost:8091";
    public static final String MOCK_INTERNAL_HOST = "mock-oauth2-server:8080";
    public static final String MOCK_INTERNAL_BASE = "http://" + MOCK_INTERNAL_HOST;

    private TestEnv() {
    }

    public static String issueToken(String issuerId, String scope) {
        return RestAssured.given()
                .header("Host", MOCK_INTERNAL_HOST)
                .formParam("grant_type", "client_credentials")
                .formParam("client_id", "blackbox-test")
                .formParam("client_secret", "blackbox-secret")
                .formParam("scope", scope)
                .when()
                .post(MOCK_BASE + "/" + issuerId + "/token")
                .then()
                .statusCode(200)
                .extract()
                .path("access_token");
    }
}
