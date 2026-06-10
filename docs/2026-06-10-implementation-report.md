# 구현 종합 리포트 — mock-oauth2-server 블랙박스 테스트 PoC

| 항목 | 값 |
| :--- | :--- |
| 작성일 | 2026-06-10 |
| 결과 | **전체 완료** — 테스트 28개 통과(스킵 2 별도), 최종 리뷰 "Ready to merge", main 머지·푸시 완료 |
| 설계 문서 | [specs/2026-06-10-mock-oauth2-blackbox-poc-design.md](superpowers/specs/2026-06-10-mock-oauth2-blackbox-poc-design.md) |
| 구현 계획 | [plans/2026-06-10-mock-oauth2-blackbox-poc.md](superpowers/plans/2026-06-10-mock-oauth2-blackbox-poc.md) |
| 관련 문서 | [README.md](../README.md), [fidelity/KNOWN-GAPS.md](../fidelity/KNOWN-GAPS.md), [FUTURE-WORK.md](FUTURE-WORK.md) |

## 1. 목표 달성 요약

소셜 로그인(카카오·네이버) 샘플 서비스를 만들고, 앱 JVM / mock JVM / 테스트 JVM이 완전히 분리된 상태에서 다음 세 가지를 실증했다.

1. **Out-of-process 블랙박스 테스트**: 실제 IdP 없이, 앱 소스 변경 0건(환경변수 주입만)으로 OAuth2 Login(B-2)과 Resource Server(B-1)를 실제 HTTP로만 검증.
2. **페르소나 기반 테스트**: 실제로는 구하기 힘든 사용자 8종(초등학생·청소년·성인·노인·군인·외국인·재외국민·동의거부)을 클레임 선언(L1/L2/L3 3레이어)으로 재현해 정책 API를 데이터 주도로 검증.
3. **Provider Fidelity 검증 도구**: golden 기반 포맷 룰을 계약 테스트(mock 검증)와 카나리(실계정 검증)가 공유하는 2층 구조 + 주간 GitHub Actions 워크플로.

## 2. 산출물

```
app/             Spring Boot 3.5.0 샘플 서비스 (보안 체인 2개: B-1 JWT API + B-2 소셜 로그인)
blackbox-test/   독립 테스트 모듈 — B-1 4개, B-2 3개, 페르소나 8개 (RestAssured, 앱 의존성 0)
fidelity/        golden 3종 + FidelityRules + self-validation/계약/카나리 + KNOWN-GAPS.md
personas/        catalog.json — 페르소나 SSOT (L1/L2/L3 태그 + 기대 정책)
mock/            mock-oauth2-server 설정 (이슈어 kakao·naver, 페르소나 tokenCallbacks)
wiremock/        네이버 userinfo 실 envelope 스텁 + 본인인증(L3) 스텁
docker-compose.yml, app/Dockerfile, run-blackbox-tests.sh, .github/workflows/canary.yml
```

### 테스트 결과 (최종 검증 기준)

| 묶음 | 개수 | 결과 | 실행 조건 |
| :--- | :-- | :-- | :--- |
| app 단위 테스트 (PolicyEvaluator, UserSeedRepository) | 7 | PASS | 환경 불필요 |
| fidelity golden self-validation | 3 | PASS | 환경 불필요 |
| 블랙박스 (B-1 4 + B-2 3 + 페르소나 8) | 15 | PASS | docker compose 환경 |
| fidelity 계약 테스트 (mock vs golden) | 3 | PASS | docker compose 환경 |
| fidelity 카나리 (실계정) | 2 | SKIP (의도) | `KAKAO_TEST_TOKEN` 등 env 필요 |

`./run-blackbox-tests.sh` 원커맨드(기동→대기→테스트 18개→정리)가 exit 0으로 동작함을 클린 상태에서 재현 확인.

## 3. 계획 대비 달라진 점 (Deviations)

구현은 계획서의 16개 태스크를 순서대로 수행했으며, 아래 항목이 계획과 다르게 실행되었다. 모두 태스크별 리뷰에서 타당성 검증 후 승인된 변경이다.

### 3.1 기능적 변경

| # | 변경 | 계획 | 실제 | 사유 |
| :-- | :--- | :--- | :--- | :--- |
| D1 | **네이버 로그인 프로토콜** | 평문 OAuth2 (access_token + userinfo, id_token 없음) | **OIDC-backed 플로우** — compose에 `NAVER_SCOPE=openid,name`, `NAVER_JWK_SET_URI` 환경변수 추가 | mock-oauth2-server(2.1.10)의 authorize 엔드포인트가 `openid` scope를 필수로 요구. 평문 OAuth2 시뮬레이션이 구조적으로 불가. **설계 문서의 "네이버 평문 OAuth2" 서술과 구현이 다른 가장 큰 지점** — KNOWN-GAPS #4로 문서화 |
| D2 | **WireMock 네이버 userinfo에 `sub` 필드 추가** | 실 네이버 응답 형태 그대로 (sub 없음) | `"sub": "naver-user-456"` 포함 | D1의 파생 — OIDC userinfo는 id_token의 sub와 일치해야 Spring이 수용. 실 네이버 응답에는 sub가 없으므로 카나리가 이 차이를 drift로 검출하도록 golden에 의도적으로 유지 (KNOWN-GAPS #5) |
| D3 | **mock/config.json에 `scope=blackbox` 매핑 추가** | 페르소나 8개 + authorization_code 매핑만 | `{"sub": "blackbox-test-client"}` 매핑 1행 추가 | 매핑되지 않은 client_credentials 토큰에는 sub 클레임이 없어 `OrderController`의 `Map.of("owner", jwt.getSubject())`가 NPE → 500. B-1 시나리오 1~4용 토큰에 sub 보장 필요 |

### 3.2 테스트 코드 변경

| # | 변경 | 계획 | 실제 | 사유 |
| :-- | :--- | :--- | :--- | :--- |
| D4 | **시나리오3(서명 변조) 변조 방식** | 토큰 마지막 문자 교체 | **서명 세그먼트 중간 문자 교체** (`fix(test)` 커밋 2fa9b47) | 리뷰에서 Critical로 검출: base64url 마지막 문자는 하위 비트가 패딩이라 'A'↔'B' 교체가 디코딩 결과를 안 바꾸는 경우 존재 → 변조 토큰이 유효한 채 200 응답 → 간헐 실패(~25% 관측). 수정 후 5회 연속 7/7 통과로 안정화 검증 |
| D5 | **TestEnv 전역 RestAssured 설정** | 상수 + issueToken만 | `RestAssured.defaultParser=JSON`(파서 fallback 오류 방지), `urlEncodingEnabled=false`(콜백 URL 이중 인코딩 방지), 상수를 `System.getProperty(..., default)`로 선언(컴파일 타임 상수 인라이닝 시 static 초기화 블록 미실행 문제 회피) | B-2 리다이렉트 수동 추적 구현 중 발견된 RestAssured 동작 특성 3건 |
| D6 | **performLoginFlow 세션 null 처리** | null이면 pre-login 세션으로 fallback | `assertThat(authenticatedSession).isNotNull()` 명시 단언 | 리뷰 지적 — 조용한 실패 방지 |

### 3.3 환경·운영상 차이

| # | 항목 | 내용 |
| :-- | :--- | :--- |
| D7 | JAVA_HOME | 머신 기본 JVM이 11이라 gradle 실행에 `export JAVA_HOME=$(/usr/libexec/java_home -v 17)` 필요. `run-blackbox-tests.sh`에 반영됨. Java 21 컴파일은 foojay toolchain이 자동 처리 |
| D8 | .gitignore | 계획은 신규 작성이었으나 기존 파일(Ruler 항목)이 있어 Gradle 항목만 추가 |

### 3.4 리뷰 권고 중 의도적으로 채택하지 않은 것

| 권고 | 기각 사유 |
| :--- | :--- |
| 루트 build.gradle.kts로 플러그인/의존성 중앙화 | 3개 모듈 PoC에 과도(YAGNI). 모듈별 독립 빌드는 계획에서 확정된 구조 |
| application.yml에 mock 프로파일 분리 | "앱에 테스트용 설정 0건, 표준 env 오버라이드만"이라는 PoC 핵심 원칙과 충돌 |
| resourceserver issuer-uri에 명시적 env 플레이스홀더 | Spring 표준 relaxed binding이 이미 처리 — 중복 |
| PolicyEvaluator 테스트의 경계값(13/14/19/20/59/60) 단독 케이스 추가 | 페르소나 E2E 8종이 age_range 단독 경로를 종단 검증으로 커버 |

## 4. 핵심 기술 검증 포인트 (계획대로 실증된 것)

- **리스크 5.1(iss/JWKS 호스트명 불일치) 해법**: B-1은 토큰 요청에 `Host: mock-oauth2-server:8080` 헤더 명시, B-2는 Location 호스트만 `localhost:8090` 치환 — `/etc/hosts` 수정·sudo 없이 3-프로세스 분리 유지. 스모크에서 `iss: http://mock-oauth2-server:8080/kakao` 실측 확인.
- **카카오 OIDC 풀 플로우**: 인가 → 콜백 → 백채널 토큰 교환 → **id_token 서명·nonce 검증 통과** → 세션 발급. 분석 문서 2.2의 "nonce는 정적 리플레이 불가" 난제가 mock의 표준 JWKS 발급으로 해소됨을 실증.
- **코드 변경 0**: `grep -rniE 'mock|wiremock|localhost:809'` 기준 app 소스·기본 설정에 테스트 인프라 참조 0건 (최종 리뷰에서 확인).

## 5. 진행 프로세스

- 설계(brainstorming) → 스펙 승인 → 구현 계획(16 태스크) → **subagent-driven 실행**: 태스크별 구현 서브에이전트 + 2단계 리뷰(스펙 준수 → 코드 품질) → 전체 최종 리뷰.
- 리뷰가 실제로 잡아낸 결함: D4(변조 테스트 flake, Critical) 1건 — 수정 후 재검증 통과.
- 커밋 19개(문서 2 + 구현 16 + 수정 1), 모두 main에 fast-forward 머지 후 https://github.com/baekchangjoon/mock-oauth2-server-poc 푸시.

## 6. 남은 일

[FUTURE-WORK.md](FUTURE-WORK.md)의 6개 항목(실계정 golden 캡처, 본인인증 실연동, 카나리 실가동, 분포 가중, Pact, 실계정 E2E 라인). 추가로 이번 세션에서 파생된 선택적 후속:

- README 테스트 총합 표기 통일 (블랙박스 15 + 계약 3 = 18)
- `identity-overseas-korean` 스텁(isForeigner=false 분기)의 계약 테스트 커버 추가
- 설계 문서의 "네이버 평문 OAuth2" 서술에 D1 각주 반영 여부 검토
