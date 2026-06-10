# mock-oauth2-server 블랙박스 테스트 PoC 구현 계획

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 소셜 로그인(카카오·네이버) 샘플 서비스를 만들고, 분리된 프로세스(mock-oauth2-server + WireMock + 앱 + 테스트 JVM)에서 페르소나 기반 out-of-process 블랙박스 테스트와 Provider Fidelity 검증 도구를 구현한다.

**Architecture:** Docker Compose로 app(Spring Boot, 보안 체인 2개) + mock-oauth2-server(이슈어 /kakao·/naver) + WireMock(네이버 userinfo·본인인증 스텁)을 띄우고, 호스트의 독립 Gradle 모듈(blackbox-test, fidelity)이 실제 HTTP로만 검증한다. iss 불일치는 Host 헤더 명시(B-1)와 리다이렉트 호스트 치환(B-2)으로 해결한다.

**Tech Stack:** Java 21, Spring Boot 3.5.0, Gradle 8.14(멀티모듈), RestAssured 5.5.0, JUnit 5, mock-oauth2-server 2.1.10(Docker), WireMock 3.9.1(Docker)

**Spec:** `docs/superpowers/specs/2026-06-10-mock-oauth2-blackbox-poc-design.md`

---

## 사전 지식 (실행자 필독)

- **iss 클레임 규칙**: mock-oauth2-server는 토큰 요청의 **Host 헤더**로 `iss`를 만든다. 앱(컨테이너)은 `http://mock-oauth2-server:8080/kakao`로 접근하므로, 호스트 테스트 JVM이 `localhost:8090`으로 토큰을 받을 때 `Host: mock-oauth2-server:8080` 헤더를 명시해야 iss가 일치한다. (RestAssured의 Apache HttpClient는 Host 헤더가 이미 있으면 덮어쓰지 않는다.)
- **mock tokenCallbacks**: 토큰 요청 파라미터를 `requestMappings`로 매칭해 클레임을 주입한다. client_credentials는 테스트가 `scope=persona:<id>`를 직접 보내므로 scope로 매칭하고, authorization_code 교환 요청에는 Spring이 scope를 안 보내므로 `grant_type=authorization_code`로 매칭한다.
- **앱 기동 순서**: 카카오 issuer-uri 디스커버리는 앱 시작 시 eager 조회된다. compose에서 `restart: on-failure`로 mock보다 먼저 떠도 재시도되게 한다.
- **테스트 실행 전제**: blackbox-test와 fidelity:contractTest는 `docker compose up`으로 환경이 떠 있어야 통과한다. 각 태스크의 Run 단계에 명시된 순서를 따를 것.

---

### Task 1: Gradle 멀티모듈 스켈레톤

**Files:**
- Create: `.gitignore`, `settings.gradle.kts`, gradle wrapper 일체

- [ ] **Step 1: .gitignore 작성**

```gitignore
.gradle/
build/
.idea/
*.iml
.DS_Store
```

- [ ] **Step 2: settings.gradle.kts 작성**

```kotlin
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.8.0"
}

rootProject.name = "mock-oauth2-server-poc"

include("app", "blackbox-test", "fidelity")
```

- [ ] **Step 3: 모듈 디렉터리 생성**

```bash
mkdir -p app blackbox-test fidelity
```

- [ ] **Step 4: Gradle wrapper 생성**

```bash
# gradle이 없으면: brew install gradle
gradle wrapper --gradle-version 8.14
```

Run: `./gradlew projects`
Expected: `app`, `blackbox-test`, `fidelity` 3개 모듈 출력. (빈 모듈이라 build 파일 없어도 나열됨)

- [ ] **Step 5: Commit**

```bash
git add .gitignore settings.gradle.kts gradle gradlew gradlew.bat
git commit -m "chore: Gradle 멀티모듈 스켈레톤 (app, blackbox-test, fidelity)"
```

---

### Task 2: app 모듈 — 빌드 설정, 메인 클래스, application.yml

**Files:**
- Create: `app/build.gradle.kts`
- Create: `app/src/main/java/poc/app/SampleServiceApplication.java`
- Create: `app/src/main/resources/application.yml`

- [ ] **Step 1: app/build.gradle.kts 작성**

```kotlin
plugins {
    java
    id("org.springframework.boot") version "3.5.0"
    id("io.spring.dependency-management") version "1.1.7"
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-client")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
}

tasks.test {
    useJUnitPlatform()
}

tasks.bootJar {
    archiveFileName = "app.jar"
}
```

- [ ] **Step 2: 메인 클래스 작성**

`app/src/main/java/poc/app/SampleServiceApplication.java`:

```java
package poc.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class SampleServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(SampleServiceApplication.class, args);
    }
}
```

- [ ] **Step 3: application.yml 작성 (실제 IdP 엔드포인트가 기본값 — "코드 변경 0" 증명의 핵심)**

`app/src/main/resources/application.yml`:

```yaml
server:
  port: 8080

spring:
  security:
    oauth2:
      client:
        registration:
          kakao:
            client-id: ${KAKAO_CLIENT_ID:replace-with-real-kakao-client-id}
            client-secret: ${KAKAO_CLIENT_SECRET:replace-with-real-kakao-client-secret}
            authorization-grant-type: authorization_code
            redirect-uri: "{baseUrl}/login/oauth2/code/kakao"
            scope: openid
            client-name: Kakao
            client-authentication-method: client_secret_post
          naver:
            client-id: ${NAVER_CLIENT_ID:replace-with-real-naver-client-id}
            client-secret: ${NAVER_CLIENT_SECRET:replace-with-real-naver-client-secret}
            authorization-grant-type: authorization_code
            redirect-uri: "{baseUrl}/login/oauth2/code/naver"
            scope: name
            client-name: Naver
        provider:
          kakao:
            issuer-uri: https://kauth.kakao.com
          naver:
            authorization-uri: https://nid.naver.com/oauth2.0/authorize
            token-uri: https://nid.naver.com/oauth2.0/token
            user-info-uri: https://openapi.naver.com/v1/nid/me
            user-name-attribute: response
      resourceserver:
        jwt:
          issuer-uri: https://kauth.kakao.com

identity:
  verification:
    base-url: ${IDENTITY_VERIFICATION_BASE_URL:https://api.portone.io}
```

- [ ] **Step 4: 컴파일 확인**

Run: `./gradlew :app:compileJava`
Expected: BUILD SUCCESSFUL

- [ ] **Step 5: Commit**

```bash
git add app
git commit -m "feat(app): Spring Boot 모듈 골격과 실 IdP 기본 설정"
```

---

### Task 3: PolicyEvaluator — 페르소나 정책 판정 로직 (TDD)

**Files:**
- Create: `app/src/main/java/poc/app/policy/PolicyEvaluator.java`
- Test: `app/src/test/java/poc/app/policy/PolicyEvaluatorTest.java`

- [ ] **Step 1: 실패하는 테스트 작성**

`app/src/test/java/poc/app/policy/PolicyEvaluatorTest.java`:

```java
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
```

- [ ] **Step 2: 테스트 실패 확인**

Run: `./gradlew :app:test --tests "poc.app.policy.PolicyEvaluatorTest"`
Expected: FAIL — `PolicyEvaluator` 클래스가 없어 컴파일 에러

- [ ] **Step 3: 최소 구현**

`app/src/main/java/poc/app/policy/PolicyEvaluator.java`:

```java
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
```

- [ ] **Step 4: 테스트 통과 확인**

Run: `./gradlew :app:test --tests "poc.app.policy.PolicyEvaluatorTest"`
Expected: PASS (5 tests)

- [ ] **Step 5: Commit**

```bash
git add app/src
git commit -m "feat(app): 페르소나 연령 정책 판정 PolicyEvaluator (TDD)"
```

---

### Task 4: UserSeedRepository (L2) — 앱 도메인 시드 (TDD)

**Files:**
- Create: `app/src/main/java/poc/app/policy/UserSeedRepository.java`
- Create: `app/src/main/resources/data/users-seed.json`
- Test: `app/src/test/java/poc/app/policy/UserSeedRepositoryTest.java`

- [ ] **Step 1: 시드 데이터 작성**

`app/src/main/resources/data/users-seed.json`:

```json
{
  "persona-military-man": { "userGrade": "MILITARY", "residency": null },
  "persona-overseas-korean": { "userGrade": null, "residency": "OVERSEAS_KOREAN" }
}
```

- [ ] **Step 2: 실패하는 테스트 작성**

`app/src/test/java/poc/app/policy/UserSeedRepositoryTest.java`:

```java
package poc.app.policy;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class UserSeedRepositoryTest {

    @Test
    void 시드에_있는_sub는_도메인_속성을_반환() throws Exception {
        var repository = new UserSeedRepository(new ObjectMapper());
        assertThat(repository.find("persona-military-man"))
                .hasValueSatisfying(u -> assertThat(u.userGrade()).isEqualTo("MILITARY"));
        assertThat(repository.find("persona-overseas-korean"))
                .hasValueSatisfying(u -> assertThat(u.residency()).isEqualTo("OVERSEAS_KOREAN"));
    }

    @Test
    void 시드에_없는_sub는_empty() throws Exception {
        var repository = new UserSeedRepository(new ObjectMapper());
        assertThat(repository.find("unknown-sub")).isEmpty();
    }
}
```

- [ ] **Step 3: 테스트 실패 확인**

Run: `./gradlew :app:test --tests "poc.app.policy.UserSeedRepositoryTest"`
Expected: FAIL — 컴파일 에러 (클래스 없음)

- [ ] **Step 4: 구현**

`app/src/main/java/poc/app/policy/UserSeedRepository.java`:

```java
package poc.app.policy;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Optional;

/** L2 레이어: sub → 앱 도메인 속성(회원등급, 거주구분) 인메모리 시드. */
@Component
public class UserSeedRepository {

    public record SeedUser(String userGrade, String residency) {
    }

    private final Map<String, SeedUser> users;

    public UserSeedRepository(ObjectMapper objectMapper) {
        try (InputStream in = new ClassPathResource("data/users-seed.json").getInputStream()) {
            this.users = objectMapper.readValue(in, new TypeReference<Map<String, SeedUser>>() {
            });
        } catch (IOException e) {
            throw new UncheckedIOException("users-seed.json 로드 실패", e);
        }
    }

    public Optional<SeedUser> find(String sub) {
        return Optional.ofNullable(users.get(sub));
    }
}
```

- [ ] **Step 5: 테스트 통과 확인**

Run: `./gradlew :app:test --tests "poc.app.policy.UserSeedRepositoryTest"`
Expected: PASS (2 tests)

- [ ] **Step 6: Commit**

```bash
git add app/src
git commit -m "feat(app): L2 도메인 시드 UserSeedRepository (군인/재외국민)"
```

---

### Task 5: IdentityClient (L3) — 본인인증 조회 클라이언트

**Files:**
- Create: `app/src/main/java/poc/app/identity/IdentityClient.java`

단위 테스트 없음: 외부 HTTP 호출이 전부인 thin client로, Task 13(페르소나 블랙박스 테스트)에서 WireMock 스텁을 통해 404·foreigner 경로가 모두 검증된다.

- [ ] **Step 1: 구현**

`app/src/main/java/poc/app/identity/IdentityClient.java`:

```java
package poc.app.identity;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.Map;

/** L3 레이어: 본인인증 provider(PortOne v2 형태)에서 sub의 내/외국인 여부를 조회한다. */
@Component
public class IdentityClient {

    public record IdentityStatus(boolean verified, boolean foreigner) {
    }

    private final RestClient restClient;

    public IdentityClient(@Value("${identity.verification.base-url}") String baseUrl) {
        this.restClient = RestClient.builder().baseUrl(baseUrl).build();
    }

    public IdentityStatus lookup(String sub) {
        try {
            Map<String, Object> body = restClient.get()
                    .uri("/identity-verifications/{sub}", sub)
                    .retrieve()
                    .body(new ParameterizedTypeReference<Map<String, Object>>() {
                    });
            @SuppressWarnings("unchecked")
            Map<String, Object> customer =
                    (Map<String, Object>) body.getOrDefault("verifiedCustomer", Map.of());
            return new IdentityStatus(
                    "VERIFIED".equals(body.get("status")),
                    Boolean.TRUE.equals(customer.get("isForeigner")));
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404) {
                return new IdentityStatus(false, false);
            }
            throw e;
        }
    }
}
```

- [ ] **Step 2: 컴파일 확인**

Run: `./gradlew :app:compileJava`
Expected: BUILD SUCCESSFUL

- [ ] **Step 3: Commit**

```bash
git add app/src
git commit -m "feat(app): L3 본인인증 조회 IdentityClient"
```

---

### Task 6: SecurityConfig + 컨트롤러 5종

**Files:**
- Create: `app/src/main/java/poc/app/config/SecurityConfig.java`
- Create: `app/src/main/java/poc/app/web/HomeController.java`
- Create: `app/src/main/java/poc/app/web/MeController.java`
- Create: `app/src/main/java/poc/app/web/OrderController.java`
- Create: `app/src/main/java/poc/app/web/ProfilePolicyController.java`
- Create: `app/src/main/java/poc/app/web/IdentityController.java`

`@SpringBootTest` 컨텍스트 테스트는 두지 않는다: oauth2 client의 issuer-uri 디스커버리가 기동 시 외부 네트워크를 조회해 단위 테스트가 비결정적이 된다. 부팅 검증은 Task 10의 compose 스모크가 담당한다.

- [ ] **Step 1: SecurityConfig 작성 (보안 필터 체인 2개)**

`app/src/main/java/poc/app/config/SecurityConfig.java`:

```java
package poc.app.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    /** 패턴 B-1: Bearer JWT 기반 Resource Server 체인. */
    @Bean
    @Order(1)
    SecurityFilterChain apiChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher("/api/orders/**", "/api/profile-policy/**", "/api/identity/**")
                .authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.disable())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()));
        return http.build();
    }

    /** 패턴 B-2: 소셜 로그인(세션) 기반 OAuth2 Login Client 체인. */
    @Bean
    @Order(2)
    SecurityFilterChain webChain(HttpSecurity http) throws Exception {
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/", "/error", "/login/**", "/oauth2/**").permitAll()
                        .anyRequest().authenticated())
                .oauth2Login(Customizer.withDefaults());
        return http.build();
    }
}
```

- [ ] **Step 2: HomeController / MeController 작성**

`app/src/main/java/poc/app/web/HomeController.java`:

```java
package poc.app.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class HomeController {

    @GetMapping("/")
    public Map<String, String> home() {
        return Map.of("service", "social-login-sample", "status", "UP");
    }
}
```

`app/src/main/java/poc/app/web/MeController.java`:

```java
package poc.app.web;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class MeController {

    /** B-2: 소셜 로그인 세션의 사용자 정보. 카카오는 OIDC claims, 네이버는 userinfo 응답 전체. */
    @GetMapping("/api/me")
    public Map<String, Object> me(@AuthenticationPrincipal OAuth2User user, Authentication authentication) {
        return Map.of(
                "registration", authentication.getName(),
                "attributes", user.getAttributes());
    }
}
```

- [ ] **Step 3: OrderController 작성**

`app/src/main/java/poc/app/web/OrderController.java`:

```java
package poc.app.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
public class OrderController {

    /** B-1: Bearer JWT로 보호되는 비즈니스 API. */
    @GetMapping("/api/orders")
    public List<Map<String, Object>> orders(@AuthenticationPrincipal Jwt jwt) {
        return List.of(
                Map.of("orderId", "order-1", "owner", jwt.getSubject()),
                Map.of("orderId", "order-2", "owner", jwt.getSubject()));
    }
}
```

- [ ] **Step 4: ProfilePolicyController 작성 (L1+L2+L3 합성)**

`app/src/main/java/poc/app/web/ProfilePolicyController.java`:

```java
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
```

- [ ] **Step 5: IdentityController 작성**

`app/src/main/java/poc/app/web/IdentityController.java`:

```java
package poc.app.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import poc.app.identity.IdentityClient;

import java.util.Map;

@RestController
public class IdentityController {

    private final IdentityClient identityClient;

    public IdentityController(IdentityClient identityClient) {
        this.identityClient = identityClient;
    }

    @GetMapping("/api/identity/status")
    public Map<String, Object> status(@AuthenticationPrincipal Jwt jwt) {
        var identity = identityClient.lookup(jwt.getSubject());
        return Map.of(
                "sub", jwt.getSubject(),
                "verified", identity.verified(),
                "foreigner", identity.foreigner());
    }
}
```

- [ ] **Step 6: 전체 컴파일 + 기존 단위 테스트 회귀 확인**

Run: `./gradlew :app:build -x bootJar` (또는 `./gradlew :app:test`)
Expected: BUILD SUCCESSFUL, PolicyEvaluatorTest·UserSeedRepositoryTest PASS

- [ ] **Step 7: Commit**

```bash
git add app/src
git commit -m "feat(app): 보안 체인 2개(B-1/B-2)와 컨트롤러 5종"
```

---

### Task 7: 페르소나 카탈로그 (SSOT)

**Files:**
- Create: `personas/catalog.json`

- [ ] **Step 1: catalog.json 작성**

각 클레임에 출처 레이어(l1/l2/l3) 태그를 달고, 기대 정책 판정을 데이터로 보관한다. 테스트는 이 파일을 직접 로드한다.

`personas/catalog.json`:

```json
{
  "description": "페르소나 SSOT. l1=소셜 클레임(mock/config.json과 일치해야 함), l2=앱 시드(users-seed.json), l3=본인인증(WireMock 스텁)",
  "personas": [
    {
      "id": "elementary-girl",
      "name": "초등학생(여)",
      "layers": {
        "l1": { "sub": "persona-elementary-girl", "gender": "female", "age_range": "10~14", "birthyear": "2014" },
        "l2": null,
        "l3": null
      },
      "expectedPolicy": {
        "ageGroup": "CHILD", "requiresGuardianConsent": true, "ageVerificationRequired": false,
        "seniorBenefit": false, "militaryDiscount": false, "overseasKorean": false, "foreignerFlow": false
      }
    },
    {
      "id": "teen-boy",
      "name": "청소년(남)",
      "layers": {
        "l1": { "sub": "persona-teen-boy", "gender": "male", "age_range": "15~19", "birthyear": "2008" },
        "l2": null,
        "l3": null
      },
      "expectedPolicy": {
        "ageGroup": "TEEN", "requiresGuardianConsent": false, "ageVerificationRequired": false,
        "seniorBenefit": false, "militaryDiscount": false, "overseasKorean": false, "foreignerFlow": false
      }
    },
    {
      "id": "adult-woman",
      "name": "성인 여성",
      "layers": {
        "l1": { "sub": "persona-adult-woman", "gender": "female", "age_range": "30~39" },
        "l2": null,
        "l3": null
      },
      "expectedPolicy": {
        "ageGroup": "ADULT", "requiresGuardianConsent": false, "ageVerificationRequired": false,
        "seniorBenefit": false, "militaryDiscount": false, "overseasKorean": false, "foreignerFlow": false
      }
    },
    {
      "id": "senior-man",
      "name": "노인(남)",
      "layers": {
        "l1": { "sub": "persona-senior-man", "gender": "male", "age_range": "60~69", "birthyear": "1958" },
        "l2": null,
        "l3": null
      },
      "expectedPolicy": {
        "ageGroup": "SENIOR", "requiresGuardianConsent": false, "ageVerificationRequired": false,
        "seniorBenefit": true, "militaryDiscount": false, "overseasKorean": false, "foreignerFlow": false
      }
    },
    {
      "id": "military-man",
      "name": "군인",
      "layers": {
        "l1": { "sub": "persona-military-man", "gender": "male", "age_range": "20~29" },
        "l2": { "userGrade": "MILITARY" },
        "l3": null
      },
      "expectedPolicy": {
        "ageGroup": "ADULT", "requiresGuardianConsent": false, "ageVerificationRequired": false,
        "seniorBenefit": false, "militaryDiscount": true, "overseasKorean": false, "foreignerFlow": false
      }
    },
    {
      "id": "foreigner",
      "name": "외국인",
      "layers": {
        "l1": { "sub": "persona-foreigner", "age_range": "20~29" },
        "l2": null,
        "l3": { "isForeigner": true, "nationality": "USA" }
      },
      "expectedPolicy": {
        "ageGroup": "ADULT", "requiresGuardianConsent": false, "ageVerificationRequired": false,
        "seniorBenefit": false, "militaryDiscount": false, "overseasKorean": false, "foreignerFlow": true
      }
    },
    {
      "id": "overseas-korean",
      "name": "재외국민",
      "layers": {
        "l1": { "sub": "persona-overseas-korean", "age_range": "40~49" },
        "l2": { "residency": "OVERSEAS_KOREAN" },
        "l3": { "isForeigner": false, "ci": "FAKE_CI_OVERSEAS_001", "di": "FAKE_DI_OVERSEAS_001" }
      },
      "expectedPolicy": {
        "ageGroup": "ADULT", "requiresGuardianConsent": false, "ageVerificationRequired": false,
        "seniorBenefit": false, "militaryDiscount": false, "overseasKorean": true, "foreignerFlow": false
      }
    },
    {
      "id": "no-consent",
      "name": "동의거부(연령/성별 미제공)",
      "layers": {
        "l1": { "sub": "persona-no-consent" },
        "l2": null,
        "l3": null
      },
      "expectedPolicy": {
        "ageGroup": "UNKNOWN", "requiresGuardianConsent": false, "ageVerificationRequired": true,
        "seniorBenefit": false, "militaryDiscount": false, "overseasKorean": false, "foreignerFlow": false
      }
    }
  ]
}
```

- [ ] **Step 2: JSON 문법 검증**

Run: `python3 -m json.tool personas/catalog.json > /dev/null && echo OK`
Expected: OK

- [ ] **Step 3: Commit**

```bash
git add personas
git commit -m "feat: 페르소나 카탈로그 SSOT (8종, L1/L2/L3 태그)"
```

---

### Task 8: mock-oauth2-server 설정

**Files:**
- Create: `mock/config.json`

- [ ] **Step 1: config.json 작성**

scope `persona:<id>` 매칭으로 L1 클레임을 주입한다 (카탈로그 l1과 반드시 일치 — Task 14의 계약 테스트가 검증). `grant_type=authorization_code` 매핑은 B-2 로그인 플로우용 고정 사용자다.

`mock/config.json`:

```json
{
  "interactiveLogin": false,
  "tokenCallbacks": [
    {
      "issuerId": "kakao",
      "tokenExpiry": 3600,
      "requestMappings": [
        { "requestParam": "scope", "match": "persona:elementary-girl",
          "claims": { "sub": "persona-elementary-girl", "gender": "female", "age_range": "10~14", "birthyear": "2014" } },
        { "requestParam": "scope", "match": "persona:teen-boy",
          "claims": { "sub": "persona-teen-boy", "gender": "male", "age_range": "15~19", "birthyear": "2008" } },
        { "requestParam": "scope", "match": "persona:adult-woman",
          "claims": { "sub": "persona-adult-woman", "gender": "female", "age_range": "30~39" } },
        { "requestParam": "scope", "match": "persona:senior-man",
          "claims": { "sub": "persona-senior-man", "gender": "male", "age_range": "60~69", "birthyear": "1958" } },
        { "requestParam": "scope", "match": "persona:military-man",
          "claims": { "sub": "persona-military-man", "gender": "male", "age_range": "20~29" } },
        { "requestParam": "scope", "match": "persona:foreigner",
          "claims": { "sub": "persona-foreigner", "age_range": "20~29" } },
        { "requestParam": "scope", "match": "persona:overseas-korean",
          "claims": { "sub": "persona-overseas-korean", "age_range": "40~49" } },
        { "requestParam": "scope", "match": "persona:no-consent",
          "claims": { "sub": "persona-no-consent" } },
        { "requestParam": "grant_type", "match": "authorization_code",
          "claims": { "sub": "kakao-user-123", "nickname": "테스트유저", "gender": "female", "age_range": "30~39", "birthyear": "1990" } }
      ]
    },
    {
      "issuerId": "naver",
      "tokenExpiry": 3600,
      "requestMappings": [
        { "requestParam": "grant_type", "match": "authorization_code",
          "claims": { "sub": "naver-user-456" } }
      ]
    }
  ]
}
```

- [ ] **Step 2: JSON 문법 검증**

Run: `python3 -m json.tool mock/config.json > /dev/null && echo OK`
Expected: OK

- [ ] **Step 3: Commit**

```bash
git add mock
git commit -m "feat: mock-oauth2-server 설정 (페르소나 tokenCallbacks, 비인터랙티브)"
```

---

### Task 9: WireMock 스텁 — 네이버 userinfo + 본인인증

**Files:**
- Create: `wiremock/mappings/naver-userinfo.json`
- Create: `wiremock/mappings/identity-foreigner.json`
- Create: `wiremock/mappings/identity-overseas-korean.json`
- Create: `wiremock/mappings/identity-default-404.json`
- Create: `wiremock/__files/naver-userinfo.json`

- [ ] **Step 1: 네이버 userinfo 응답 본문 작성 (실 스펙 envelope — golden과 동일해야 하며 Task 14 계약 테스트가 검증)**

`wiremock/__files/naver-userinfo.json`:

```json
{
  "resultcode": "00",
  "message": "success",
  "response": {
    "id": "naverUser456ABCdef",
    "gender": "F",
    "age": "30-39",
    "birthday": "03-15",
    "birthyear": "1990",
    "name": "테스트유저",
    "email": "masked@example.com",
    "mobile": "010-0000-0000",
    "profile_image": "https://example.com/profile.jpg"
  }
}
```

- [ ] **Step 2: 네이버 userinfo 매핑 작성**

`wiremock/mappings/naver-userinfo.json`:

```json
{
  "request": { "method": "GET", "urlPath": "/v1/nid/me" },
  "response": {
    "status": 200,
    "headers": { "Content-Type": "application/json;charset=UTF-8" },
    "bodyFileName": "naver-userinfo.json"
  }
}
```

- [ ] **Step 3: 본인인증 스텁 3개 작성 (PortOne v2 형태)**

`wiremock/mappings/identity-foreigner.json`:

```json
{
  "request": { "method": "GET", "urlPath": "/identity-verifications/persona-foreigner" },
  "response": {
    "status": 200,
    "headers": { "Content-Type": "application/json" },
    "jsonBody": {
      "status": "VERIFIED",
      "verifiedCustomer": {
        "name": "테스트외국인",
        "gender": "MALE",
        "birthDate": "1992-05-01",
        "isForeigner": true,
        "nationality": "USA",
        "ci": "FAKE_CI_FOREIGNER_001",
        "di": "FAKE_DI_FOREIGNER_001"
      }
    }
  }
}
```

`wiremock/mappings/identity-overseas-korean.json`:

```json
{
  "request": { "method": "GET", "urlPath": "/identity-verifications/persona-overseas-korean" },
  "response": {
    "status": 200,
    "headers": { "Content-Type": "application/json" },
    "jsonBody": {
      "status": "VERIFIED",
      "verifiedCustomer": {
        "name": "테스트재외국민",
        "gender": "FEMALE",
        "birthDate": "1980-11-20",
        "isForeigner": false,
        "nationality": "KOR",
        "ci": "FAKE_CI_OVERSEAS_001",
        "di": "FAKE_DI_OVERSEAS_001"
      }
    }
  }
}
```

`wiremock/mappings/identity-default-404.json` (priority 숫자가 클수록 후순위 — 개별 스텁이 우선):

```json
{
  "priority": 10,
  "request": { "method": "GET", "urlPathPattern": "/identity-verifications/.*" },
  "response": {
    "status": 404,
    "headers": { "Content-Type": "application/json" },
    "jsonBody": { "status": "NOT_FOUND" }
  }
}
```

- [ ] **Step 4: JSON 문법 검증**

Run: `for f in wiremock/mappings/*.json wiremock/__files/*.json; do python3 -m json.tool "$f" > /dev/null || echo "FAIL: $f"; done; echo DONE`
Expected: DONE (FAIL 출력 없음)

- [ ] **Step 5: Commit**

```bash
git add wiremock
git commit -m "feat: WireMock 스텁 (네이버 userinfo 실 envelope, 본인인증 L3)"
```

---

### Task 10: Dockerfile + docker-compose.yml + 스모크 테스트

**Files:**
- Create: `app/Dockerfile`
- Create: `docker-compose.yml`

- [ ] **Step 1: app/Dockerfile 작성**

```dockerfile
FROM eclipse-temurin:21-jre
COPY build/libs/app.jar /app.jar
ENTRYPOINT ["java", "-jar", "/app.jar"]
```

- [ ] **Step 2: docker-compose.yml 작성**

설정 주입(환경변수)만으로 실 IdP → mock 전환. 앱 코드/yml 기본값은 그대로다.

```yaml
services:
  mock-oauth2-server:
    image: ghcr.io/navikt/mock-oauth2-server:2.1.10
    ports:
      - "8090:8080"
    environment:
      SERVER_PORT: "8080"
      JSON_CONFIG_PATH: /config/config.json
    volumes:
      - ./mock/config.json:/config/config.json:ro

  wiremock:
    image: wiremock/wiremock:3.9.1
    ports:
      - "8091:8080"
    volumes:
      - ./wiremock:/home/wiremock:ro

  app:
    build: ./app
    ports:
      - "8080:8080"
    restart: on-failure
    depends_on:
      - mock-oauth2-server
      - wiremock
    environment:
      # --- B-2 카카오(OIDC): issuer만 mock으로 전환 ---
      SPRING_SECURITY_OAUTH2_CLIENT_PROVIDER_KAKAO_ISSUER_URI: http://mock-oauth2-server:8080/kakao
      SPRING_SECURITY_OAUTH2_CLIENT_REGISTRATION_KAKAO_CLIENT_ID: blackbox-client
      SPRING_SECURITY_OAUTH2_CLIENT_REGISTRATION_KAKAO_CLIENT_SECRET: blackbox-secret
      # --- B-2 네이버(평문 OAuth2): 인가/토큰은 mock, userinfo는 WireMock(실 스펙 envelope) ---
      SPRING_SECURITY_OAUTH2_CLIENT_PROVIDER_NAVER_AUTHORIZATION_URI: http://mock-oauth2-server:8080/naver/authorize
      SPRING_SECURITY_OAUTH2_CLIENT_PROVIDER_NAVER_TOKEN_URI: http://mock-oauth2-server:8080/naver/token
      SPRING_SECURITY_OAUTH2_CLIENT_PROVIDER_NAVER_USER_INFO_URI: http://wiremock:8080/v1/nid/me
      SPRING_SECURITY_OAUTH2_CLIENT_REGISTRATION_NAVER_CLIENT_ID: blackbox-client
      SPRING_SECURITY_OAUTH2_CLIENT_REGISTRATION_NAVER_CLIENT_SECRET: blackbox-secret
      # --- B-1 Resource Server: 검증 이슈어를 mock으로 전환 ---
      SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI: http://mock-oauth2-server:8080/kakao
      # --- L3 본인인증: WireMock 스텁으로 전환 ---
      IDENTITY_VERIFICATION_BASE_URL: http://wiremock:8080
```

- [ ] **Step 3: 이미지 태그 존재 확인 (없으면 최신 안정 태그로 조정)**

Run: `docker pull ghcr.io/navikt/mock-oauth2-server:2.1.10 && docker pull wiremock/wiremock:3.9.1`
Expected: 두 이미지 모두 pull 성공. 태그가 없다고 나오면 `docker run --rm ghcr.io/navikt/mock-oauth2-server --help` 대신 https://github.com/navikt/mock-oauth2-server/pkgs/container/mock-oauth2-server 에서 존재하는 2.x 태그를 골라 compose를 수정하고, 이 계획서의 태그 표기도 함께 갱신한다.

- [ ] **Step 4: 앱 jar 빌드 + 환경 기동**

```bash
./gradlew :app:bootJar
docker compose up -d --build
```

- [ ] **Step 5: 스모크 테스트**

```bash
# 1) mock 디스커버리 (호스트 관점)
curl -fsS http://localhost:8090/kakao/.well-known/openid-configuration | python3 -m json.tool | head -5

# 2) Host 헤더 트릭으로 토큰 발급 → iss 확인
TOKEN=$(curl -fsS -H "Host: mock-oauth2-server:8080" \
  -d "grant_type=client_credentials&client_id=smoke&client_secret=smoke&scope=persona:adult-woman" \
  http://localhost:8090/kakao/token | python3 -c "import sys,json;print(json.load(sys.stdin)['access_token'])")
echo "$TOKEN" | cut -d. -f2 | python3 -c "import sys,base64,json;p=sys.stdin.read().strip();p+='='*(-len(p)%4);print(json.dumps(json.loads(base64.urlsafe_b64decode(p)),indent=2,ensure_ascii=False))"

# 3) 앱 기동 확인 (재시작 직후면 수 초 대기)
curl -fsS http://localhost:8080/

# 4) WireMock 확인
curl -fsS http://localhost:8091/v1/nid/me | python3 -m json.tool | head -5
```

Expected:
- (1) `issuer: http://localhost:8090/kakao` 등 디스커버리 JSON
- (2) 페이로드에 `"iss": "http://mock-oauth2-server:8080/kakao"`, `"sub": "persona-adult-woman"`, `"age_range": "30~39"`
- (3) `{"service":"social-login-sample","status":"UP"}`
- (4) `resultcode: 00` envelope

문제 발생 시: `docker compose logs app` / `docker compose logs mock-oauth2-server` 확인. 앱이 issuer 조회 실패로 재시작 루프면 mock 기동을 기다렸다 자동 회복된다.

- [ ] **Step 6: 환경 내리기 전 커밋**

```bash
git add app/Dockerfile docker-compose.yml
git commit -m "feat: Docker Compose 토폴로지 (mock + wiremock + app, env 주입만으로 전환)"
```

(환경은 다음 태스크에서 계속 사용하므로 내리지 않는다)

---

### Task 11: blackbox-test 모듈 + B-1 Resource Server 테스트

**Files:**
- Create: `blackbox-test/build.gradle.kts`
- Create: `blackbox-test/src/test/java/poc/blackbox/TestEnv.java`
- Test: `blackbox-test/src/test/java/poc/blackbox/ResourceServerBlackBoxTest.java`

- [ ] **Step 1: blackbox-test/build.gradle.kts 작성**

```kotlin
plugins {
    java
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("io.rest-assured:rest-assured:5.5.0")
    testImplementation("com.fasterxml.jackson.core:jackson-databind:2.18.2")
    testImplementation("org.assertj:assertj-core:3.26.3")
}

tasks.test {
    useJUnitPlatform()
    // 블랙박스 테스트는 외부 환경(docker compose) 상태에 의존하므로 항상 재실행
    outputs.upToDateWhen { false }
}
```

- [ ] **Step 2: TestEnv 헬퍼 작성**

`blackbox-test/src/test/java/poc/blackbox/TestEnv.java`:

```java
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
```

- [ ] **Step 3: B-1 테스트 작성 (시나리오 1~4)**

`blackbox-test/src/test/java/poc/blackbox/ResourceServerBlackBoxTest.java`:

```java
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
        char lastChar = token.charAt(token.length() - 1);
        String tampered = token.substring(0, token.length() - 1) + (lastChar == 'A' ? 'B' : 'A');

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
```

- [ ] **Step 4: 실행 — 환경이 떠 있는 상태에서 통과 확인**

Run: `docker compose up -d` (Task 10에서 이미 떠 있으면 생략) 후 `./gradlew :blackbox-test:test --tests "poc.blackbox.ResourceServerBlackBoxTest"`
Expected: 4 tests PASS

실패 시 진단 순서: (1) `curl http://localhost:8080/` 로 앱 기동 확인 (2) 시나리오1만 실패하고 401이면 iss 불일치 — 스모크 2번(Task 10 Step 5)으로 토큰 iss를 다시 확인 (3) `docker compose logs app`에서 JWT 검증 로그 확인.

- [ ] **Step 5: Commit**

```bash
git add blackbox-test
git commit -m "test: B-1 Resource Server 블랙박스 테스트 (Host 헤더 iss 정합)"
```

---

### Task 12: B-2 OAuth2 Login 블랙박스 테스트

**Files:**
- Test: `blackbox-test/src/test/java/poc/blackbox/OAuth2LoginBlackBoxTest.java`

- [ ] **Step 1: 테스트 작성 (시나리오 5~7)**

리다이렉트 자동 추적을 끄고, mock으로 가는 front-channel URL의 호스트만 `localhost:8090`으로 치환해 수동 추적한다(브라우저+사설 DNS 역할).

`blackbox-test/src/test/java/poc/blackbox/OAuth2LoginBlackBoxTest.java`:

```java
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
        return authenticatedSession != null ? authenticatedSession : preLoginSession;
    }
}
```

- [ ] **Step 2: 실행 — 통과 확인**

Run: `./gradlew :blackbox-test:test --tests "poc.blackbox.OAuth2LoginBlackBoxTest"`
Expected: 3 tests PASS

실패 시 진단: (1) 시나리오5에서 콜백 단계 400이면 `docker compose logs app`에서 `invalid_id_token`/`invalid_nonce` 확인 — mock JWKS 백채널 연결 문제 (2) `authorizeLocation`이 `MOCK_INTERNAL_BASE`로 시작하지 않으면 compose의 KAKAO_ISSUER_URI env 미적용.

- [ ] **Step 3: Commit**

```bash
git add blackbox-test
git commit -m "test: B-2 소셜 로그인 풀 플로우 블랙박스 테스트 (카카오 OIDC + 네이버 평문)"
```

---

### Task 13: 페르소나 데이터 기반 블랙박스 테스트

**Files:**
- Test: `blackbox-test/src/test/java/poc/blackbox/PersonaDrivenApiTest.java`

- [ ] **Step 1: 테스트 작성**

카탈로그(`personas/catalog.json`)를 직접 로드해 8종 페르소나 각각 토큰 발급 → `/api/profile-policy` 판정을 검증한다. Gradle 테스트의 작업 디렉터리는 모듈 디렉터리이므로 카탈로그 경로는 `../personas/catalog.json`이다.

`blackbox-test/src/test/java/poc/blackbox/PersonaDrivenApiTest.java`:

```java
package poc.blackbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.restassured.response.Response;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static poc.blackbox.TestEnv.APP_BASE;
import static poc.blackbox.TestEnv.issueToken;

/**
 * 페르소나 SSOT(personas/catalog.json) 기반 데이터 주도 테스트.
 * 실제로는 구하기 힘든 사용자(14세 미만, 외국인, 군인 등)를 클레임 선언만으로 재현한다.
 */
class PersonaDrivenApiTest {

    static final Path CATALOG = Path.of("..", "personas", "catalog.json");

    record PersonaCase(String id, String name, JsonNode expectedPolicy) {
        @Override
        public String toString() {
            return id + " (" + name + ")";
        }
    }

    static Stream<PersonaCase> personaCatalog() throws Exception {
        JsonNode root = new ObjectMapper().readTree(CATALOG.toFile());
        List<PersonaCase> cases = new ArrayList<>();
        root.get("personas").forEach(p -> cases.add(new PersonaCase(
                p.get("id").asText(),
                p.get("name").asText(),
                p.get("expectedPolicy"))));
        return cases.stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("personaCatalog")
    void personaPolicyMatchesCatalog(PersonaCase persona) {
        String token = issueToken("kakao", "persona:" + persona.id());

        Response response = given()
                .header("Authorization", "Bearer " + token)
                .when()
                .get(APP_BASE + "/api/profile-policy");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode expected = persona.expectedPolicy();
        expected.fieldNames().forEachRemaining(field -> {
            String actual = response.jsonPath().getString(field);
            assertThat(actual)
                    .as("페르소나 %s의 %s", persona.id(), field)
                    .isEqualTo(expected.get(field).asText());
        });
    }
}
```

- [ ] **Step 2: 실행 — 통과 확인**

Run: `./gradlew :blackbox-test:test --tests "poc.blackbox.PersonaDrivenApiTest"`
Expected: 8 tests PASS (페르소나별 1개)

실패 시 진단: (1) `militaryDiscount`/`overseasKorean` 불일치 → mock claims의 sub와 `users-seed.json` 키 불일치 (2) `foreignerFlow` 불일치 → WireMock 본인인증 스텁 urlPath와 sub 불일치 (3) `ageGroup` 불일치 → catalog l1과 mock/config.json 클레임 불일치.

- [ ] **Step 3: 전체 블랙박스 테스트 일괄 실행**

Run: `./gradlew :blackbox-test:test`
Expected: 15 tests PASS (4+3+8)

- [ ] **Step 4: Commit**

```bash
git add blackbox-test
git commit -m "test: 페르소나 8종 데이터 기반 블랙박스 테스트"
```

---

### Task 14: fidelity 모듈 — golden, 포맷 룰, 계약 테스트

**Files:**
- Create: `fidelity/build.gradle.kts`
- Create: `fidelity/golden/kakao-userinfo.json`
- Create: `fidelity/golden/naver-userinfo.json`
- Create: `fidelity/golden/identity-verification.json`
- Create: `fidelity/src/test/java/poc/fidelity/FidelityRules.java`
- Test: `fidelity/src/test/java/poc/fidelity/GoldenSelfValidationTest.java` (환경 불필요)
- Test: `fidelity/src/test/java/poc/fidelity/MockFidelityContractTest.java` (compose 환경 필요)

- [ ] **Step 1: fidelity/build.gradle.kts 작성**

```kotlin
plugins {
    java
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("io.rest-assured:rest-assured:5.5.0")
    testImplementation("com.fasterxml.jackson.core:jackson-databind:2.18.2")
    testImplementation("org.assertj:assertj-core:3.26.3")
}

// 기본 test 태스크: 환경이 필요 없는 단위 검증만 (golden self-validation)
tasks.test {
    useJUnitPlatform {
        excludeTags("contract", "canary")
    }
}

// compose 환경이 떠 있을 때 실행하는 mock-vs-golden 계약 테스트
tasks.register<Test>("contractTest") {
    useJUnitPlatform {
        includeTags("contract")
    }
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    outputs.upToDateWhen { false }
}

// 실 provider 자격증명(env)이 있을 때만 의미 있는 카나리
tasks.register<Test>("canaryTest") {
    useJUnitPlatform {
        includeTags("canary")
    }
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    outputs.upToDateWhen { false }
}
```

- [ ] **Step 2: golden 파일 3종 작성 (공식 문서 스펙 기준, PII는 가상값)**

`fidelity/golden/kakao-userinfo.json` (카카오 `/v2/user/me` 응답 형태):

```json
{
  "id": 123456789,
  "connected_at": "2026-01-01T00:00:00Z",
  "kakao_account": {
    "profile_nickname_needs_agreement": false,
    "profile": {
      "nickname": "테스트유저"
    },
    "has_gender": true,
    "gender_needs_agreement": false,
    "gender": "female",
    "has_age_range": true,
    "age_range_needs_agreement": false,
    "age_range": "30~39",
    "has_birthyear": true,
    "birthyear_needs_agreement": false,
    "birthyear": "1990",
    "has_birthday": true,
    "birthday_needs_agreement": false,
    "birthday": "0315",
    "email_needs_agreement": false,
    "is_email_valid": true,
    "is_email_verified": true,
    "email": "masked@example.com"
  }
}
```

`fidelity/golden/naver-userinfo.json` — **`wiremock/__files/naver-userinfo.json`과 동일 내용으로 복사** (계약 테스트가 스텁↔golden 일치를 검증한다):

```bash
cp wiremock/__files/naver-userinfo.json fidelity/golden/naver-userinfo.json
```

`fidelity/golden/identity-verification.json` (PortOne v2 단건 조회 형태):

```json
{
  "status": "VERIFIED",
  "verifiedCustomer": {
    "name": "테스트외국인",
    "gender": "MALE",
    "birthDate": "1992-05-01",
    "isForeigner": true,
    "nationality": "USA",
    "ci": "FAKE_CI_FOREIGNER_001",
    "di": "FAKE_DI_FOREIGNER_001"
  }
}
```

- [ ] **Step 3: FidelityRules 작성 (계약·카나리가 공유하는 단일 잣대)**

`fidelity/src/test/java/poc/fidelity/FidelityRules.java`:

```java
package poc.fidelity;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Iterator;

/**
 * Provider별 응답 포맷 룰. Mock-vs-Golden 계약 테스트와 실계정 카나리가
 * 같은 룰을 공유해 "mock이 통과한 잣대를 실 provider도 통과하는가"를 측정한다.
 *
 * 포맷 함정(페르소나 가이드 2.3):
 * - 카카오 연령대는 물결(20~29), 네이버는 하이픈(20-29)
 * - 카카오 성별은 male/female, 네이버는 M/F/U
 * - 미동의 시 카카오는 필드 누락, 네이버는 null
 */
public final class FidelityRules {

    private FidelityRules() {
    }

    /** 카카오 L1 클레임 포맷 (mock 발급 JWT의 클레임 / 실 kakao_account 공통). */
    public static void validateKakaoClaimFormats(JsonNode node) {
        requireFormatIfPresent(node, "gender", "male|female", "카카오 gender는 male/female");
        requireFormatIfPresent(node, "age_range", "\\d{1,2}~\\d{1,3}", "카카오 age_range는 물결(~) 형식");
        requireFormatIfPresent(node, "birthyear", "\\d{4}", "카카오 birthyear는 YYYY");
        requireFormatIfPresent(node, "birthday", "\\d{4}", "카카오 birthday는 MMDD");
    }

    /** 네이버 /v1/nid/me 응답: envelope 구조 + response 필드 포맷. */
    public static void validateNaverUserInfo(JsonNode root) {
        require(root.hasNonNull("resultcode"), "네이버 응답에 resultcode 필요");
        require(root.hasNonNull("message"), "네이버 응답에 message 필요");
        require(root.hasNonNull("response"), "네이버 응답은 response 객체로 감싸야 함");
        JsonNode response = root.get("response");
        require(response.hasNonNull("id"), "네이버 response.id 필요");
        requireFormatIfPresent(response, "gender", "[MFU]", "네이버 gender는 M/F/U");
        requireFormatIfPresent(response, "age", "\\d{1,2}-\\d{1,3}", "네이버 age는 하이픈(-) 형식");
        requireFormatIfPresent(response, "birthday", "\\d{2}-\\d{2}", "네이버 birthday는 MM-DD");
        requireFormatIfPresent(response, "birthyear", "\\d{4}", "네이버 birthyear는 YYYY");
    }

    /** 본인인증(PortOne v2 verifiedCustomer 형태). */
    public static void validateIdentityVerification(JsonNode root) {
        require(root.hasNonNull("status"), "본인인증 응답에 status 필요");
        JsonNode customer = root.get("verifiedCustomer");
        require(customer != null && customer.isObject(), "verifiedCustomer 객체 필요");
        require(customer.hasNonNull("isForeigner") && customer.get("isForeigner").isBoolean(),
                "isForeigner는 boolean 필수");
        requireFormatIfPresent(customer, "birthDate", "\\d{4}-\\d{2}-\\d{2}", "birthDate는 yyyy-MM-dd");
        require(customer.hasNonNull("ci") && !customer.get("ci").asText().isBlank(), "ci 필수");
        require(customer.hasNonNull("di") && !customer.get("di").asText().isBlank(), "di 필수");
    }

    /** golden의 모든 키(중첩 포함)가 actual에도 존재하는지 — 누락은 drift 신호. */
    public static void requireGoldenKeys(JsonNode golden, JsonNode actual, String path) {
        for (Iterator<String> it = golden.fieldNames(); it.hasNext(); ) {
            String field = it.next();
            String fieldPath = path.isEmpty() ? field : path + "." + field;
            require(actual.has(field), "golden 필드 누락 (drift?): " + fieldPath);
            if (golden.get(field).isObject() && actual.get(field).isObject()) {
                requireGoldenKeys(golden.get(field), actual.get(field), fieldPath);
            }
        }
    }

    private static void requireFormatIfPresent(JsonNode node, String field, String regex, String message) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return; // 미동의/미검수 시 누락(카카오)·null(네이버)은 정상
        }
        require(value.asText().matches(regex), message + " (실제=" + value.asText() + ")");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
```

- [ ] **Step 4: golden self-validation 테스트 작성 (환경 불필요 — 룰과 golden의 자기 일관성)**

`fidelity/src/test/java/poc/fidelity/GoldenSelfValidationTest.java`:

```java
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
```

- [ ] **Step 5: 단위 테스트 실행 (환경 불필요)**

Run: `./gradlew :fidelity:test`
Expected: 3 tests PASS

- [ ] **Step 6: Mock-vs-Golden 계약 테스트 작성**

`fidelity/src/test/java/poc/fidelity/MockFidelityContractTest.java`:

```java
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
```

- [ ] **Step 7: 계약 테스트 실행 (compose 환경 필요)**

Run: `docker compose up -d` 후 `./gradlew :fidelity:contractTest`
Expected: 3 tests PASS

- [ ] **Step 8: Commit**

```bash
git add fidelity
git commit -m "feat(fidelity): golden 3종 + 포맷 룰 + mock-vs-golden 계약 테스트"
```

---

### Task 15: 실계정 카나리 + GitHub Actions 워크플로

**Files:**
- Test: `fidelity/src/test/java/poc/fidelity/CanaryFidelityTest.java`
- Create: `.github/workflows/canary.yml`

- [ ] **Step 1: 카나리 테스트 작성 (env 없으면 skip)**

`fidelity/src/test/java/poc/fidelity/CanaryFidelityTest.java`:

```java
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
```

- [ ] **Step 2: 워크플로 작성**

`.github/workflows/canary.yml`:

```yaml
name: provider-fidelity-canary

on:
  schedule:
    - cron: "0 0 * * 1" # 매주 월요일 00:00 UTC
  workflow_dispatch:

jobs:
  canary:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: "21"
      - name: Run real-provider fidelity canary
        run: ./gradlew :fidelity:canaryTest
        env:
          KAKAO_TEST_TOKEN: ${{ secrets.KAKAO_TEST_TOKEN }}
          NAVER_TEST_TOKEN: ${{ secrets.NAVER_TEST_TOKEN }}
```

- [ ] **Step 3: 카나리 실행 — env 없이 전부 skip되는지 확인**

Run: `./gradlew :fidelity:canaryTest`
Expected: BUILD SUCCESSFUL, 2 tests skipped (disabled — env 미설정)

- [ ] **Step 4: Commit**

```bash
git add fidelity .github
git commit -m "feat(fidelity): 실계정 카나리 테스트 + 주간 GitHub Actions 워크플로"
```

---

### Task 16: 원커맨드 스크립트 + KNOWN-GAPS + README

**Files:**
- Create: `run-blackbox-tests.sh`
- Create: `fidelity/KNOWN-GAPS.md`
- Create: `README.md`

- [ ] **Step 1: run-blackbox-tests.sh 작성**

```bash
#!/usr/bin/env bash
# 원커맨드 데모: 환경 기동 → 헬스 대기 → 블랙박스 + 계약 테스트 → 정리
set -euo pipefail
cd "$(dirname "$0")"

./gradlew :app:bootJar
docker compose up -d --build

echo "환경 기동 대기 중..."
READY=0
for _ in $(seq 1 60); do
  if curl -fsS http://localhost:8090/kakao/.well-known/openid-configuration > /dev/null 2>&1 \
     && curl -fsS http://localhost:8091/__admin/health > /dev/null 2>&1 \
     && curl -fsS http://localhost:8080/ > /dev/null 2>&1; then
    READY=1
    break
  fi
  sleep 2
done

if [ "$READY" != "1" ]; then
  echo "환경 기동 실패 — 컨테이너 로그:"
  docker compose logs
  docker compose down
  exit 1
fi

echo "블랙박스 테스트 + fidelity 계약 테스트 실행..."
STATUS=0
./gradlew :blackbox-test:test :fidelity:contractTest || STATUS=$?

docker compose down
exit $STATUS
```

- [ ] **Step 2: 실행 권한 부여**

```bash
chmod +x run-blackbox-tests.sh
```

- [ ] **Step 3: fidelity/KNOWN-GAPS.md 작성**

```markdown
# 알려진 Fidelity Gap (mock ↔ 실제 provider 편차)

mock 테스트가 통과해도 아래 항목은 실제와 다르게 동작할 수 있다. 카나리와 함께 읽을 것.

| # | 항목 | mock 동작 | 실제 동작 | 영향 |
| :-- | :--- | :--- | :--- | :--- |
| 1 | 카카오 연령/성별 클레임 위치 | PoC는 JWT(access_token/id_token) 클레임으로 주입 | 실제 `gender`/`age_range`는 id_token이 아닌 `/v2/user/me`의 `kakao_account` 소속. OIDC id_token에는 닉네임·이메일 수준만 포함 | B-1 정책 API는 "토큰에 속성이 있는 사내 표준"을 가정한 시뮬레이션. 실 카카오 연동 시 userinfo 조회 단계가 추가로 필요 |
| 2 | 카카오 미동의 표현 | 필드 누락만 재현 | 실제는 누락 + `*_needs_agreement: true` 플래그 동반 | needs_agreement 분기 로직은 이 PoC에서 검증 불가 |
| 3 | 네이버 미동의 표현 | 스텁은 항상 모든 필드 제공 | 실제는 미동의 필드가 `null` (2022-09 null 회귀 사례) | null 파싱 분기는 카나리로만 탐지 가능 |
| 4 | 본인인증 provider 편차 | PortOne v2 단일 형태 고정 | KCP는 isForeigner 항상 제공, KG이니시스 미제공, 다날은 별도 신청 | 계약 provider 확정 후 golden·스텁 갱신 필요 |
| 5 | 네이버 토큰 | mock이 서명 JWT 발급 | 실제 네이버 access_token은 불투명(opaque) 문자열 | 클라이언트는 토큰 내용을 안 보므로 영향 없음 (앱 입장 동작 동일) |

갱신 절차: 카나리 실패 → 실 응답 캡처(PII 마스킹) → golden 교체 → 스텁/mock 수정 → 계약 테스트 재실행.
```

- [ ] **Step 4: README.md 작성**

````markdown
# mock-oauth2-server 블랙박스 테스트 PoC

소셜 로그인(카카오·네이버) 샘플 서비스를 **실제 IdP 없이**, 앱·mock·테스트가 **프로세스 분리된 상태**(out-of-process)로 블랙박스 테스트하는 PoC.

## 한 번에 실행

```bash
./run-blackbox-tests.sh
```

환경 기동 → 블랙박스 테스트 15개 + fidelity 계약 테스트 3개 실행 → 정리.

## 아키텍처

```
[테스트 JVM(호스트)] --HTTP--> [app :8080] --백채널--> [mock-oauth2-server :8090→8080]
        |                          |                          (issuer /kakao, /naver)
        +---------HTTP------------ | -----백채널------------> [wiremock :8091→8080]
                                   |                          (네이버 userinfo, 본인인증)
```

- **app**: 보안 체인 2개 — `/api/orders`·`/api/profile-policy`는 Resource Server(B-1, Bearer JWT), 나머지는 OAuth2 Login Client(B-2, 세션)
- **코드 변경 0**: `application.yml` 기본값은 실 IdP 엔드포인트. `docker-compose.yml`의 환경변수만으로 mock 전환
- 설계 문서: `docs/superpowers/specs/2026-06-10-mock-oauth2-blackbox-poc-design.md`

## iss/JWKS 호스트명 불일치 해법 (리스크 5.1)

mock은 요청 Host 헤더로 `iss`를 만든다. 호스트(테스트 JVM)와 컨테이너(앱)가 mock을 다른 주소로 보는 문제를 두 가지 기법으로 해결:

1. **B-1 토큰 발급**: 테스트가 `Host: mock-oauth2-server:8080` 헤더를 명시해 iss를 앱 기준과 일치시킴 (`TestEnv.issueToken`)
2. **B-2 front-channel**: 리다이렉트 자동 추적을 끄고 Location의 호스트만 `localhost:8090`으로 치환해 수동 추적 (`OAuth2LoginBlackBoxTest.performLoginFlow`)

대안(미채택): 테스트까지 컨테이너로 통일, /etc/hosts 수정.

## 페르소나 테스트

`personas/catalog.json`이 SSOT. 실제로 구하기 힘든 사용자(초등학생·노인·외국인·군인·동의거부 등 8종)를 클레임 선언으로 재현한다.

| 레이어 | 출처 | 구현 |
| :--- | :--- | :--- |
| L1 | 소셜 클레임 | `mock/config.json` tokenCallbacks (scope=`persona:<id>`) |
| L2 | 앱 도메인 | `app/src/main/resources/data/users-seed.json` |
| L3 | 본인인증 | `wiremock/mappings/identity-*.json` |

```bash
docker compose up -d
./gradlew :blackbox-test:test --tests "poc.blackbox.PersonaDrivenApiTest"
```

## Provider Fidelity 검증

mock이 실제 provider와 같은 모양으로 응답하는지 검증하는 2층 구조:

```bash
./gradlew :fidelity:test          # golden self-validation (환경 불필요)
./gradlew :fidelity:contractTest  # mock vs golden (compose 환경 필요)
./gradlew :fidelity:canaryTest    # 실계정 vs golden (KAKAO_TEST_TOKEN 등 env 필요, 없으면 skip)
```

- golden: `fidelity/golden/*.json` (공식 문서 스펙 기준, PII 가상값)
- 알려진 한계: `fidelity/KNOWN-GAPS.md`
- 주간 카나리: `.github/workflows/canary.yml`

## 수동 실행

```bash
./gradlew :app:bootJar && docker compose up -d --build   # 환경 기동
./gradlew :blackbox-test:test                            # 블랙박스 15개
docker compose down                                      # 정리
```

## 추후 진행 예정

`docs/FUTURE-WORK.md` 참고 (실계정 golden 캡처, 본인인증 실연동, 카나리 실가동 등).
````

- [ ] **Step 5: 전체 엔드투엔드 실행**

Run: `./run-blackbox-tests.sh`
Expected: exit 0 — 블랙박스 15개 + 계약 3개 모두 PASS, compose 정리 완료

- [ ] **Step 6: Commit**

```bash
git add run-blackbox-tests.sh fidelity/KNOWN-GAPS.md README.md
git commit -m "docs: 원커맨드 데모 스크립트, KNOWN-GAPS, README"
```

---

## 완료 기준 (스펙 대비 체크)

- [ ] B-1 시나리오 1~4 통과 (`ResourceServerBlackBoxTest`)
- [ ] B-2 시나리오 5~7 통과 — 카카오 OIDC nonce/서명 검증 포함 (`OAuth2LoginBlackBoxTest`)
- [ ] 페르소나 8종 데이터 기반 테스트 통과 (`PersonaDrivenApiTest`)
- [ ] fidelity: golden self-validation + 계약 테스트 통과, 카나리 골격 + 워크플로 존재
- [ ] 앱 코드/기본 설정에 mock 관련 내용 0건 (env 주입만으로 전환)
- [ ] `./run-blackbox-tests.sh` 원커맨드 데모 동작
