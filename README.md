# mock-oauth2-server-poc

> 🌐 **한국어** (현재 문서) · [English](README.en.md)

<p align="center">
  <a href="https://github.com/baekchangjoon/mock-oauth2-server-poc/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/baekchangjoon/mock-oauth2-server-poc/actions/workflows/ci.yml/badge.svg"></a>
  <a href="https://github.com/baekchangjoon/mock-oauth2-server-poc/actions/workflows/canary.yml"><img alt="fidelity canary" src="https://github.com/baekchangjoon/mock-oauth2-server-poc/actions/workflows/canary.yml/badge.svg"></a>
  <a href="LICENSE"><img alt="License: MIT" src="https://img.shields.io/badge/License-MIT-yellow.svg"></a>
  <img alt="Java" src="https://img.shields.io/badge/Java-21-007396?logo=openjdk&logoColor=white">
  <img alt="Spring Boot" src="https://img.shields.io/badge/Spring%20Boot-3.5-6DB33F?logo=springboot&logoColor=white">
  <img alt="mock-oauth2-server" src="https://img.shields.io/badge/navikt%2Fmock--oauth2--server-2.1.10-blue">
  <a href="README.en.md"><img alt="Docs" src="https://img.shields.io/badge/Docs-KO%20%7C%20EN-green"></a>
</p>

**실제 카카오·네이버 계정 없이**, 소셜 로그인을 쓰는 Spring Boot 서비스를 **완전히 분리된 프로세스에서**(out-of-process) 블랙박스 API 테스트하는 PoC입니다. 앱 소스는 한 줄도 바꾸지 않고 **환경변수 주입만으로** 실제 IdP ↔ mock을 전환하며, 실제로는 구하기 힘든 사용자(초등학생·노인·외국인·군인 등)를 **페르소나(클레임 세트)** 로 선언해 테스트하고, mock이 실제 provider 스펙과 어긋나지 않는지 **fidelity 검증 도구**로 상시 감시합니다.

## 한 번에 실행

```bash
./run-blackbox-tests.sh
```

Docker Compose 환경 기동 → 헬스 대기 → **블랙박스 테스트 15개 + fidelity 계약 테스트 3개(총 18개)** 실행 → 정리. 필요한 것은 Docker와 JDK 17+(Java 21 컴파일은 Gradle toolchain이 자동 해결)뿐입니다.

## 왜 이 PoC인가

| 문제 | 이 PoC의 답 |
| :--- | :--- |
| 외부 IdP(카카오·네이버)에 의존하면 테스트 결정성이 깨진다 (장애, 토큰 만료, 동의 시나리오 재현 불가) | [navikt/mock-oauth2-server](https://github.com/navikt/mock-oauth2-server)가 표준 JWKS·Discovery로 서명된 JWT를 즉석 발급 — 외부 네트워크 의존 0% |
| Spring Security Test(`oauth2Login()` 등)는 같은 JVM 안에서만 동작 — 배포된 앱을 밖에서 검증할 수 없다 | 앱 JVM / mock JVM / 테스트 JVM **3-프로세스 분리** 유지. 테스트는 RestAssured로 실제 HTTP만 사용 |
| `nonce`는 서명된 id_token 내부 클레임이라 정적 리플레이로 재현 불가 | mock이 요청별로 nonce를 echo한 id_token을 RS256 재서명 — **nonce·서명 검증을 표준 그대로 통과** |
| 14세 미만·외국인·군인 같은 테스트 계정은 현실에서 못 구한다 | 페르소나 = 클레임 세트 카탈로그. 8종을 선언만으로 100% 재현 |
| mock이 실제 provider와 어긋나면(Mock Drift) 테스트는 통과하는데 운영이 깨진다 | golden 스키마 + 포맷 룰을 계약 테스트(상시)와 실계정 카나리(주간)가 공유 |

## 아키텍처

```
[테스트 JVM(호스트)] --HTTP--> [app :8080] --백채널--> [mock-oauth2-server :8090→8080]
        |                          |                          (issuer /kakao, /naver)
        +---------HTTP------------ | -----백채널------------> [wiremock :8091→8080]
                                   |                          (네이버 userinfo, 본인인증)
```

- **app**: 보안 체인 2개 — `/api/orders`·`/api/profile-policy`·`/api/identity/**`는 Resource Server(B-1, Bearer JWT), 나머지는 OAuth2 Login Client(B-2, 세션)
- **코드 변경 0**: `application.yml` 기본값은 실 IdP 운영 엔드포인트. `docker-compose.yml`의 환경변수만으로 mock 전환 — 동일 jar이 환경에 따라 실 IdP ↔ mock을 오감
- 설계 문서: [docs/superpowers/specs/](docs/superpowers/specs/2026-06-10-mock-oauth2-blackbox-poc-design.md) · 구현 리포트(계획 대비 변경점 포함): [docs/2026-06-10-implementation-report.md](docs/2026-06-10-implementation-report.md)

## 테스트 구성

| 묶음 | 개수 | 검증 내용 | 실행 조건 |
| :--- | :-- | :--- | :--- |
| `ResourceServerBlackBoxTest` (B-1) | 4 | 정상 토큰 200 / 무토큰 401 / 서명 변조 401 / 이슈어 불일치 401 | compose 환경 |
| `OAuth2LoginBlackBoxTest` (B-2) | 3 | 카카오 OIDC 풀 플로우(nonce·id_token 서명 검증 포함) / 네이버 플로우(envelope 파싱) / 미인증 302 | compose 환경 |
| `PersonaDrivenApiTest` | 8 | 페르소나별 `/api/profile-policy` 정책 판정 | compose 환경 |
| 단위 테스트 (`app`) | 7 | 정책 로직·시드 로딩 | 없음 |
| fidelity self-validation | 3 | golden ↔ 포맷 룰 자기 일관성 | 없음 |
| fidelity 계약 테스트 | 3 | mock/WireMock 응답 ↔ golden 스키마·포맷 | compose 환경 |
| fidelity 카나리 | 2 | **실계정** 응답 ↔ golden (drift 탐지) | `KAKAO_TEST_TOKEN` 등 env (없으면 skip) |

## iss/JWKS 호스트명 불일치 해법

mock은 요청의 Host 헤더로 `iss` 클레임을 만듭니다. 호스트(테스트 JVM)와 컨테이너(앱)가 mock을 서로 다른 주소로 보는 문제를 sudo·`/etc/hosts` 수정 없이 두 가지 기법으로 해결합니다:

1. **B-1 토큰 발급**: 테스트가 `Host: mock-oauth2-server:8080` 헤더를 명시해 iss를 앱의 issuer-uri와 일치시킴 (`TestEnv.issueToken`)
2. **B-2 front-channel**: 리다이렉트 자동 추적을 끄고 Location의 호스트만 `localhost:8090`으로 치환해 수동 추적 — 브라우저+사설 DNS 역할 시뮬레이션 (`OAuth2LoginBlackBoxTest.performLoginFlow`)

## 페르소나 테스트 (3-레이어 모델)

[`personas/catalog.json`](personas/catalog.json)이 단일 진실 소스(SSOT)입니다. 각 클레임에 출처 레이어 태그를 달아 fidelity 책임 소재를 명확히 합니다.

| 레이어 | 속성 출처 | 구현 | 예 |
| :--- | :--- | :--- | :--- |
| **L1** | 소셜 로그인 클레임 | [`mock/config.json`](mock/config.json) tokenCallbacks — 토큰 요청 `scope=persona:<id>`로 분기 | 성별, 연령대(`10~14` 등) |
| **L2** | 앱 도메인 데이터 | [`app/.../users-seed.json`](app/src/main/resources/data/users-seed.json) | 군인 등급, 재외국민 |
| **L3** | 본인인증 | [`wiremock/mappings/`](wiremock/mappings/) (PortOne v2 형태) | `isForeigner`, CI/DI |

8종: 초등학생(여) · 청소년(남) · 성인 여성 · 노인 · 군인 · 외국인 · 재외국민 · **동의거부**(연령/성별 필드 누락 — 현실에서 가장 흔한 분기).

```bash
docker compose up -d
./gradlew :blackbox-test:test --tests "poc.blackbox.PersonaDrivenApiTest"
```

## Provider Fidelity 검증

mock은 "provider가 이렇게 줄 것"이라는 **가정**의 재현일 뿐입니다. 가정이 틀려도 테스트는 통과하므로, 같은 잣대(`FidelityRules`)로 mock과 실 provider를 모두 검증합니다:

```bash
./gradlew :fidelity:test          # golden self-validation (환경 불필요)
./gradlew :fidelity:contractTest  # mock vs golden (compose 환경 필요)
./gradlew :fidelity:canaryTest    # 실계정 vs golden (KAKAO_TEST_TOKEN/NAVER_TEST_TOKEN env, 없으면 skip)
```

- 포맷 함정을 룰로 강제: 카카오 연령대는 물결(`20~29`)·네이버는 하이픈(`20-29`), 카카오 성별 `male/female`·네이버 `M/F/U`, 미동의 시 누락/null 허용
- golden: [`fidelity/golden/`](fidelity/golden/) (공식 문서 스펙 기준, PII 전부 가상값)
- **알려진 한계**: [`fidelity/KNOWN-GAPS.md`](fidelity/KNOWN-GAPS.md) — 특히 mock-oauth2-server가 authorize에 `openid`를 강제해 네이버가 실 스펙(평문 OAuth2)과 달리 OIDC-backed로 동작 (#4)
- 주간 카나리: [`.github/workflows/canary.yml`](.github/workflows/canary.yml) — provider-side 변경(예: 네이버 2022 null 회귀)을 탐지하는 유일한 수단

## 수동 실행 / CI

```bash
./gradlew :app:bootJar && docker compose up -d --build   # 환경 기동
./gradlew :blackbox-test:test                            # 블랙박스 15개
docker compose down                                      # 정리
```

CI([`.github/workflows/ci.yml`](.github/workflows/ci.yml))는 push/PR마다 두 잡을 실행합니다: `unit-tests`(환경 불필요 10개) + `blackbox-e2e`(`run-blackbox-tests.sh` 전체 18개).

## 프로젝트 구조

```
app/             샘플 서비스 — Spring Boot 3.5, 보안 체인 2개 (B-1 JWT API + B-2 소셜 로그인)
blackbox-test/   독립 테스트 모듈 — 앱 의존성 0, RestAssured 실제 HTTP만 사용
fidelity/        golden + FidelityRules + self-validation/계약/카나리 + KNOWN-GAPS.md
personas/        페르소나 카탈로그 SSOT (L1/L2/L3 태그 + 기대 정책)
mock/            mock-oauth2-server 설정 (이슈어 kakao·naver, 페르소나 tokenCallbacks)
wiremock/        네이버 userinfo 실 envelope 스텁 + 본인인증(L3) 스텁
docs/            설계 문서 · 구현 계획 · 구현 리포트 · FUTURE-WORK
```

## 문서

| 문서 | 내용 |
| :--- | :--- |
| [설계 (spec)](docs/superpowers/specs/2026-06-10-mock-oauth2-blackbox-poc-design.md) | 아키텍처·결정사항·리스크 해법 |
| [구현 계획 (plan)](docs/superpowers/plans/2026-06-10-mock-oauth2-blackbox-poc.md) | 16개 태스크 상세 계획 |
| [구현 리포트](docs/2026-06-10-implementation-report.md) | 결과 요약 + **계획 대비 변경점(D1~D8)** |
| [KNOWN-GAPS](fidelity/KNOWN-GAPS.md) | mock ↔ 실제 provider 편차 7종 |
| [FUTURE-WORK](docs/FUTURE-WORK.md) | 실계정 golden 캡처·카나리 실가동 등 후속 6건 |

## 라이선스

[MIT](LICENSE)
