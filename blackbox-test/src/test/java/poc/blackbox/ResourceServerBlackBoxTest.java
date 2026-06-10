package poc.blackbox;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static poc.blackbox.TestEnv.APP_BASE;
import static poc.blackbox.TestEnv.issueToken;

/** 패턴 B-1: 앱(별도 JVM)을 Resource Server로 보고 실제 HTTP로만 검증한다. */
class ResourceServerBlackBoxTest {

    @Test
    @DisplayName("시나리오1: mock 발급 토큰으로 보호 API 호출 → 200")
    void validTokenReturns200() {
        String token = issueToken("kakao", "blackbox");

        given()
                .header("Authorization", "Bearer " + token)
                .when()
                .get(APP_BASE + "/api/orders")
                .then()
                .statusCode(200)
                .body("[0].orderId", equalTo("order-1"));
    }

    @Test
    @DisplayName("시나리오2: 토큰 없음 → 401")
    void missingTokenReturns401() {
        given()
                .when()
                .get(APP_BASE + "/api/orders")
                .then()
                .statusCode(401);
    }

    @Test
    @DisplayName("시나리오3: 서명 변조 토큰 → 401")
    void tamperedTokenReturns401() {
        String token = issueToken("kakao", "blackbox");
        String[] parts = token.split("\\.");
        char[] signature = parts[2].toCharArray();
        int middle = signature.length / 2;
        signature[middle] = signature[middle] == 'A' ? 'B' : 'A';
        String tampered = parts[0] + "." + parts[1] + "." + new String(signature);

        given()
                .header("Authorization", "Bearer " + tampered)
                .when()
                .get(APP_BASE + "/api/orders")
                .then()
                .statusCode(401);
    }

    @Test
    @DisplayName("시나리오4: 다른 이슈어(naver) 토큰 → iss 불일치 401")
    void wrongIssuerTokenReturns401() {
        String naverToken = issueToken("naver", "blackbox");

        given()
                .header("Authorization", "Bearer " + naverToken)
                .when()
                .get(APP_BASE + "/api/orders")
                .then()
                .statusCode(401);
    }
}
