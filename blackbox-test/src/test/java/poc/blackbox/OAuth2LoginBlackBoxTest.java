package poc.blackbox;

import io.restassured.response.Response;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static poc.blackbox.TestEnv.APP_BASE;
import static poc.blackbox.TestEnv.MOCK_BASE;
import static poc.blackbox.TestEnv.MOCK_INTERNAL_BASE;

/** 패턴 B-2: 소셜 로그인 풀 플로우(인가 → 콜백 → 세션)를 실제 HTTP로 재현한다. */
class OAuth2LoginBlackBoxTest {

    @Test
    @DisplayName("시나리오5: 카카오 OIDC 로그인 풀 플로우 → 세션으로 /api/me 200")
    void kakaoOidcLoginFlow() {
        String session = performLoginFlow("kakao");

        given()
                .cookie("JSESSIONID", session)
                .when()
                .get(APP_BASE + "/api/me")
                .then()
                .statusCode(200)
                .body("attributes.sub", equalTo("kakao-user-123"))
                .body("attributes.nickname", equalTo("테스트유저"));
    }

    @Test
    @DisplayName("시나리오6: 네이버 평문 OAuth2 로그인 (WireMock userinfo, response envelope)")
    void naverPlainOAuth2LoginFlow() {
        String session = performLoginFlow("naver");

        given()
                .cookie("JSESSIONID", session)
                .when()
                .get(APP_BASE + "/api/me")
                .then()
                .statusCode(200)
                .body("attributes.response.id", equalTo("naverUser456ABCdef"))
                .body("attributes.response.gender", equalTo("F"))
                .body("attributes.response.age", equalTo("30-39"));
    }

    @Test
    @DisplayName("시나리오7: 미인증으로 /api/me → 302 로그인 유도")
    void unauthenticatedIsRedirectedToLogin() {
        given()
                .redirects().follow(false)
                .when()
                .get(APP_BASE + "/api/me")
                .then()
                .statusCode(302);
    }

    /**
     * 로그인 플로우 수행 후 인증된 세션 쿠키를 반환한다.
     * 1) 앱: /oauth2/authorization/{reg} → 302 (mock authorize, 세션 생성)
     * 2) mock: authorize → 302 (앱 콜백, code+state) — 호스트만 localhost로 치환해 접근
     * 3) 앱: 콜백 → 백채널 토큰 교환/검증 → 302 / + 인증 세션
     */
    private String performLoginFlow(String registrationId) {
        Response start = given()
                .redirects().follow(false)
                .when()
                .get(APP_BASE + "/oauth2/authorization/" + registrationId);
        assertThat(start.statusCode()).isEqualTo(302);
        String preLoginSession = start.cookie("JSESSIONID");
        String authorizeLocation = start.header("Location");
        assertThat(authorizeLocation).startsWith(MOCK_INTERNAL_BASE);

        String reachableAuthorizeUrl = authorizeLocation.replace(MOCK_INTERNAL_BASE, MOCK_BASE);
        Response authorize = given()
                .redirects().follow(false)
                .when()
                .get(reachableAuthorizeUrl);
        assertThat(authorize.statusCode()).isEqualTo(302);
        String callbackLocation = authorize.header("Location");
        assertThat(callbackLocation).startsWith(APP_BASE + "/login/oauth2/code/" + registrationId);

        Response callback = given()
                .redirects().follow(false)
                .cookie("JSESSIONID", preLoginSession)
                .when()
                .get(callbackLocation);
        assertThat(callback.statusCode()).isEqualTo(302);

        // 세션 고정 공격 방어로 로그인 성공 시 세션 ID가 교체된다
        String authenticatedSession = callback.cookie("JSESSIONID");
        assertThat(authenticatedSession).as("로그인 성공 시 인증 세션 쿠키가 재발급되어야 함").isNotNull();
        return authenticatedSession;
    }
}
