package poc.blackbox;

import io.restassured.RestAssured;
import io.restassured.parsing.Parser;

/**
 * 3-프로세스 토폴로지 좌표.
 * - 앱/모크 모두 호스트에서 localhost 포트로 접근한다.
 * - 토큰 발급 시 Host 헤더를 컨테이너 내부 호스트명으로 명시해 iss 클레임을
 *   앱의 issuer-uri(http://mock-oauth2-server:8080/...)와 일치시킨다.
 */
public final class TestEnv {

    static {
        // application/json 응답을 RestAssured가 XML GPath 대신 JSON Path로 파싱하도록 설정
        RestAssured.defaultParser = Parser.JSON;
        // OAuth2 리다이렉트 URL의 %20(%2B 등)을 이중 인코딩하지 않도록 설정
        RestAssured.urlEncodingEnabled = false;
    }

    // 런타임 결정 상수: 컴파일 타임 인라이닝을 방지해 static 블록이 반드시 실행되도록 한다.
    public static final String APP_BASE = System.getProperty("app.base", "http://localhost:8080");
    public static final String MOCK_BASE = System.getProperty("mock.base", "http://localhost:8090");
    public static final String WIREMOCK_BASE = System.getProperty("wiremock.base", "http://localhost:8091");
    public static final String MOCK_INTERNAL_HOST = System.getProperty("mock.internal.host", "mock-oauth2-server:8080");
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
