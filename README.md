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

- **app**: 보안 체인 2개 — `/api/orders`·`/api/profile-policy`·`/api/identity/**`는 Resource Server(B-1, Bearer JWT), 나머지는 OAuth2 Login Client(B-2, 세션)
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
- 알려진 한계: `fidelity/KNOWN-GAPS.md` — 특히 네이버는 mock 제약(openid 필수)으로 OIDC-backed 플로우로 동작 (#4)
- 주간 카나리: `.github/workflows/canary.yml`

## 수동 실행

```bash
./gradlew :app:bootJar && docker compose up -d --build   # 환경 기동
./gradlew :blackbox-test:test                            # 블랙박스 15개
docker compose down                                      # 정리
```

## 추후 진행 예정

`docs/FUTURE-WORK.md` 참고 (실계정 golden 캡처, 본인인증 실연동, 카나리 실가동 등).
