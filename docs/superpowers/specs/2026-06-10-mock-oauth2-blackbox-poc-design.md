# 설계 (v2): mock-oauth2-server 기반 Out-of-Process 블랙박스 테스트 PoC

| 항목 | 값 |
| :--- | :--- |
| 상태 | 승인됨 (2026-06-10) |
| 참고 문서 | OAuth2 블랙박스 테스트 모킹 분석 v1.0, 페르소나 생성 & Provider Fidelity 검증 가이드 |
| 추후 진행 항목 | [docs/FUTURE-WORK.md](../../FUTURE-WORK.md) |

## 1. 목표

소셜 로그인(카카오·네이버)을 사용하는 Spring Boot 샘플 서비스를 만들고, **앱 JVM / mock JVM / 테스트 JVM이 완전히 분리된 상태**에서, 실제 IdP 없이 **설정 주입만으로(앱 코드 변경 0)** 다음을 증명한다.

1. 인증 플로우(OAuth2 Login)와 보호 API(Resource Server)의 out-of-process 블랙박스 테스트
2. 실제로는 구하기 힘든 사용자 프로파일(초등학생·노인·외국인·군인 등)을 **페르소나(클레임 세트)** 로 선언하여 테스트에 활용
3. mock이 재현하는 응답이 실제 카카오/네이버/본인인증 스펙과 일치하는지 검증하는 **Provider Fidelity 도구**

## 2. 확정된 결정사항

| 결정 | 선택 |
| :--- | :--- |
| 구현 범위 | 패턴 B-1(Resource Server) + B-2(OAuth2 Login Client) 모두 |
| 기술 스택 | Java 21 + Spring Boot 3.x + Gradle |
| 실행 토폴로지 | Docker Compose (mock·app·wiremock 컨테이너) + 호스트 테스트 JVM |
| 대상 IdP | 카카오(OIDC) + 네이버(평문 OAuth2, userinfo 기반) |
| 페르소나 | 8종 카탈로그 + 3레이어(L1 소셜/L2 앱 DB/L3 본인인증) 모델 |
| Fidelity | Mock-vs-Golden 계약 테스트(상시) + 실계정 카나리(env 게이트) |

## 3. 전체 아키텍처

```
┌─ 호스트 (macOS) ─────────────────────────────────────────────┐
│  [테스트 JVM] ./gradlew :blackbox-test:test  (RestAssured)    │
│  [검증 JVM]  ./gradlew :fidelity:contractTest / :canaryTest   │
│      │ HTTP localhost:8080 / 8090 / 8091                      │
│  ┌───▼────────────── Docker Compose ────────────────────────┐ │
│  │ [app :8080]          [mock-oauth2-server]   [wiremock]    │ │
│  │  Spring Boot          호스트 8090→8080       호스트 8091   │ │
│  │  - OAuth2 Login       issuer: /kakao,/naver  - naver       │ │
│  │    Client (세션)       interactiveLogin=false   userinfo 스텁│ │
│  │  - Resource Server    페르소나 tokenCallbacks - 본인인증 스텁│ │
│  └───────────────────────────────────────────────────────────┘ │
└───────────────────────────────────────────────────────────────┘
```

- **app**: 샘플 서비스 1개. 보안 필터 체인 2개로 두 패턴을 동시 수용.
  - `/api/orders/**`, `/api/profile-policy` → **Resource Server** (Bearer JWT, B-1)
  - 그 외(`/`, `/api/me`) → **OAuth2 Login Client** (세션 기반, B-2)
- **mock-oauth2-server**: 멀티 이슈어 `/kakao`(OIDC), `/naver`(토큰 발급). `interactiveLogin=false`로 헤드리스 자동화. 페르소나별 claims는 `tokenCallbacks`의 requestMappings로 주입.
- **wiremock**: ① 네이버 userinfo 스텁(실 스펙 envelope `{resultcode, message, response:{...}}` 재현), ② 본인인증(L3) 스텁(PortOne v2 `verifiedCustomer` 형태).
- **blackbox-test**: 앱 소스에 의존성 없는 독립 Gradle 모듈. RestAssured + JUnit5만 사용, 실제 HTTP로만 검증.
- **fidelity**: golden 파일 기반 포맷 룰로 mock과 실 provider를 같은 잣대로 검증하는 독립 모듈.

### 3.1 왜 네이버 userinfo는 WireMock인가

mock-oauth2-server의 userinfo는 평탄한 claims만 반환하므로 네이버 실제 응답(중첩 `response` 객체, `gender=M/F/U`, `age="20-29"` 하이픈)을 재현할 수 없다. 네이버 `user-info-uri`만 WireMock으로 향하게 하여 **실 스펙 그대로의 envelope을 재현**하고, `user-name-attribute: response`라는 실제 네이버 설정을 그대로 사용한다 (fidelity ↑). 분석 문서 4.3의 "WireMock 보완재" 역할 시연이기도 하다.

## 4. 리스크 5.1 (iss/JWKS 호스트명 불일치) 해법

mock은 **요청의 Host 헤더로 `iss` 클레임을 만들기** 때문에, 구간별로 두 가지 기법을 쓴다.

| 구간 | 문제 | 해법 |
| :--- | :--- | :--- |
| **B-1**: 테스트 JVM이 mock에서 토큰 발급 (`localhost:8090`) | iss가 `localhost:8090`이 되어 앱의 issuer-uri(`mock-oauth2-server:8080`)와 불일치 → 401 | 테스트가 토큰 요청 시 **`Host: mock-oauth2-server:8080` 헤더를 명시** |
| **B-2**: 앱이 브라우저(테스트)를 mock authorize로 302 | 호스트에서 `mock-oauth2-server` 호스트명 DNS 해석 불가 | 테스트가 리다이렉트 자동 추적을 끄고 **Location의 호스트만 `localhost:8090`으로 치환** 후 수동 추적 (브라우저+사설DNS 역할 시뮬레이션) |

백채널(토큰 교환, JWKS, userinfo, discovery)은 전부 컨테이너 간 통신이라 `http://mock-oauth2-server:8080/...`으로 일관 → iss 검증, id_token 서명 검증, nonce 검증 모두 표준 그대로 통과한다. `/etc/hosts` 수정이나 sudo 불필요.

## 5. "코드 변경 0" 증명 방식

- `app/src/main/resources/application.yml`에는 **실제 카카오·네이버 운영 엔드포인트**를 기본값으로 둔다.
- `docker-compose.yml`에서 **환경변수만으로** mock/WireMock 엔드포인트로 덮어쓴다. 예:
  ```yaml
  SPRING_SECURITY_OAUTH2_CLIENT_PROVIDER_KAKAO_ISSUER_URI: http://mock-oauth2-server:8080/kakao
  SPRING_SECURITY_OAUTH2_CLIENT_PROVIDER_NAVER_USER_INFO_URI: http://wiremock:8080/v1/nid/me
  SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI: http://mock-oauth2-server:8080/kakao
  ```
- 동일 빌드 산출물(jar)이 환경변수에 따라 실 IdP ↔ mock을 오가는 것을 README에 명시한다.

## 6. 페르소나 모델 — 3레이어 구현

| 레이어 | 속성 출처 | 구현 위치 | 내용 |
| :--- | :--- | :--- | :--- |
| **L1** | 소셜 로그인 claim | `mock/config.json`의 `tokenCallbacks` | 토큰 요청의 `scope=persona:<id>`로 requestMapping 분기 → 페르소나별 claims(gender, age_range, birthyear) 주입. **동의거부 페르소나는 해당 필드 누락** |
| **L2** | 앱 도메인 데이터 | 앱 인메모리 시드 (`data/users-seed.json`) | `sub → user_grade(MILITARY), residency(OVERSEAS_KOREAN)` 매핑 |
| **L3** | 본인인증 | WireMock 스텁 | `sub → isForeigner, 국적, CI/DI`. 앱의 `/api/identity/status`가 백채널로 조회 |

### 6.1 페르소나 카탈로그 (SSOT)

`personas/catalog.json` — 버전관리되는 데이터 파일. 8종, 각 claim에 L1/L2/L3 출처 태그 부착.

| 페르소나 | L1 (소셜 claim) | L2 (앱 DB) | L3 (본인인증) |
| :--- | :--- | :--- | :--- |
| 초등학생(여) | `gender=female`, `age_range="10~14"`, `birthyear="2014"` | — | — |
| 청소년(남) | `gender=male`, `age_range="15~19"`, `birthyear="2008"` | — | — |
| 성인 여성 | `gender=female`, `age_range="30~39"` | — | — |
| 노인 | `age_range="60~69"`, `birthyear="1958"` | — | — |
| 군인 | `gender=male`, `age_range="20~29"` | `user_grade=MILITARY` | — |
| 외국인 | (소셜 일부) | — | `isForeigner=true`, 국적코드 |
| 재외국민 | (소셜 일부) | `residency=OVERSEAS_KOREAN` | CI/DI |
| 동의거부 | `age_range`·`gender` **누락** | — | — |

mock config·앱 시드·테스트가 모두 이 카탈로그에서 파생된다(테스트는 직접 로드, mock config은 카탈로그 기준으로 작성하고 계약 테스트로 일치를 검증).

### 6.2 페르소나를 소비하는 샘플 비즈니스 API

`GET /api/profile-policy` (Bearer, B-1): JWT claims(L1) + 앱 시드(L2) + 본인인증 조회(L3)를 합성해 정책 판정을 반환한다.

- `requiresGuardianConsent`: 만 14세 미만 (birthyear 기준, 카카오 `age_range="10~14"` 구간 대응)
- `ageGroup` 분류, `seniorBenefit` (60+), `militaryDiscount` (L2), `foreignerFlow` (L3)
- 연령 필드 누락(동의거부) 시 `ageVerificationRequired: true` — 현실에서 가장 흔한 분기

## 7. 테스트 시나리오

### 7.1 기본 블랙박스 시나리오 (blackbox-test)

| # | 패턴 | 시나리오 | 기대 |
| :-- | :-- | :--- | :-- |
| 1 | B-1 | mock에서 client_credentials 토큰 발급 → `GET /api/orders` | 200 |
| 2 | B-1 | 토큰 없음 | 401 |
| 3 | B-1 | 변조된 토큰 (서명 불일치) | 401 |
| 4 | B-1 | 다른 이슈어(`/naver`) 토큰으로 호출 (iss 불일치) | 401 |
| 5 | B-2 | 카카오 OIDC 풀 플로우: `/oauth2/authorization/kakao` → authorize → 콜백 → 세션 → `GET /api/me` | 200 + 고정 클레임 검증 |
| 6 | B-2 | 네이버 평문 OAuth2 플로우 (WireMock userinfo, `response` envelope) | 200 |
| 7 | B-2 | 미인증 상태로 `/api/me` | 302 (로그인 유도) |

시나리오 5에서 **nonce가 id_token에 정상 echo되어 서명 검증까지 통과**하는 것이 분석 문서 2.2의 난제 해소를 보여주는 핵심 포인트다.

### 7.2 페르소나 시나리오 (blackbox-test)

`PersonaDrivenApiTest`: JUnit5 `@ParameterizedTest` × 카탈로그 8종. 페르소나별 토큰 발급(scope 분기) → `/api/profile-policy` 호출 → 기대 판정 검증. 실제로는 못 구하는 사용자(14세 미만, 외국인, 군인)를 통제율 100%로 재현하는 것이 데모 포인트.

## 8. Provider Fidelity 검증 도구 (fidelity 모듈)

페르소나 가이드 Part 2의 4단계 방법론을 구현한 독립 Gradle 모듈.

| 단계 | 구현 | 실행 |
| :--- | :--- | :--- |
| ① Golden Sample | `fidelity/golden/{kakao,naver,identity}.json` — 공식 문서 스펙 기준 초기 작성(PII는 가상값), 실계정 캡처로 교체 가능한 구조 | 형상관리 |
| ② Mock-vs-Golden 계약 테스트 | golden에서 파생한 **포맷 룰**(필드명·타입·enum·정규식: 카카오 `\d+~\d+`, 네이버 `[MFU]`·`\d+-\d+`, envelope 구조)로 mock/WireMock 응답 검증 | `./gradlew :fidelity:contractTest` — CI 상시, 환경 기동 후 |
| ③ 실계정 Canary | 동일 룰로 실제 카카오/네이버/본인인증 API 응답 검증 + golden과 스키마 diff. `KAKAO_TEST_TOKEN` 등 env 없으면 자동 skip | `./gradlew :fidelity:canaryTest` + GitHub Actions 주 1회 워크플로 |
| ④ 편차 문서화 | `fidelity/KNOWN-GAPS.md`: 알려진 mock 한계 명시 (예: 카카오 age_range는 실제로는 id_token이 아닌 `/v2/user/me` 소속인데 PoC는 토큰 claim으로 단순화, 본인인증 provider별 isForeigner 제공 편차 등) | 문서 |

핵심 원칙: **포맷 룰을 한 곳(golden 기반 검증기 클래스)에 두고 ②와 ③이 공유** → "mock이 통과한 룰을 실 provider도 통과하는가"가 동일 잣대로 측정되어 drift가 지표화된다.

## 9. 프로젝트 구조

```
mock-oauth2-server-poc/
├── settings.gradle.kts, gradle wrapper
├── app/                       # 샘플 서비스 (Java 21, Spring Boot 3.x)
│   ├── Dockerfile
│   ├── src/main/java/...      # SecurityConfig(체인 2개), MeController,
│   │                          # OrderController, ProfilePolicyController,
│   │                          # IdentityController, L2 시드 로더
│   └── src/main/resources/application.yml   # 실 IdP 기본값
├── blackbox-test/             # 기본 7개 시나리오 + PersonaDrivenApiTest(8종)
├── fidelity/                  # 계약 테스트 + 카나리 + golden/ + KNOWN-GAPS.md
├── personas/catalog.json      # 페르소나 SSOT (L1/L2/L3 태그)
├── mock/config.json           # 이슈어 kakao·naver, 페르소나별 tokenCallbacks
├── wiremock/                  # naver userinfo + 본인인증 스텁 매핑
├── docker-compose.yml         # mock + app + wiremock, healthcheck
├── .github/workflows/canary.yml
├── run-blackbox-tests.sh      # up → 헬스 대기 → 테스트 → down
├── docs/FUTURE-WORK.md        # 추후 진행 예정 아이템
└── README.md                  # 아키텍처, 실행법, iss 해법, 한계
```

## 10. 검토했던 대안 (배제 사유)

- **Spring Security Test (대안 A)**: in-process 전용 — 프로세스 경계를 넘지 못해 아키텍처상 적용 불가 (분석 문서 4.1).
- **앱을 B-1/B-2 두 개로 분리**: 보안 설정은 단순해지나 빌드·Dockerfile·컨테이너 중복. 한 앱에 필터 체인 2개가 실제 서비스(세션 웹 + 토큰 API 공존) 형태에 더 가깝다.
- **테스트도 컨테이너에서 실행**: 호스트명 완전 통일이 가능하지만 `./gradlew test` DX가 나빠짐. Host 헤더/리다이렉트 치환 기법이 더 가볍고 교육적. (README에 대안으로 언급)
- **`/etc/hosts`에 `mock-oauth2-server` 추가**: sudo가 필요한 환경 오염이라 배제.

## 11. 스코프 제외 항목

추후 진행 예정 아이템으로 [docs/FUTURE-WORK.md](../../FUTURE-WORK.md)에 별도 관리한다.
