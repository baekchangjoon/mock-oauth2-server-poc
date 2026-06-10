# 알려진 Fidelity Gap (mock ↔ 실제 provider 편차)

mock 테스트가 통과해도 아래 항목은 실제와 다르게 동작할 수 있다. 카나리와 함께 읽을 것.

| # | 항목 | mock 동작 | 실제 동작 | 영향 |
| :-- | :--- | :--- | :--- | :--- |
| 1 | 카카오 연령/성별 클레임 위치 | PoC는 JWT(access_token/id_token) 클레임으로 주입 | 실제 `gender`/`age_range`는 id_token이 아닌 `/v2/user/me`의 `kakao_account` 소속. OIDC id_token에는 닉네임·이메일 수준만 포함 | B-1 정책 API는 "토큰에 속성이 있는 사내 표준"을 가정한 시뮬레이션. 실 카카오 연동 시 userinfo 조회 단계가 추가로 필요 |
| 2 | 카카오 미동의 표현 | 필드 누락만 재현 | 실제는 누락 + `*_needs_agreement: true` 플래그 동반 | needs_agreement 분기 로직은 이 PoC에서 검증 불가 |
| 3 | 네이버 미동의 표현 | 스텁은 항상 모든 필드 제공 | 실제는 미동의 필드가 `null` (2022-09 null 회귀 사례) | null 파싱 분기는 카나리로만 탐지 가능 |
| 4 | 네이버 로그인 프로토콜 | mock-oauth2-server의 authorize가 `openid` scope를 필수로 요구해 **OIDC-backed 플로우**(id_token 발급·검증 포함)로 동작 | 실제 네이버는 id_token 없는 **평문 OAuth2** (access_token + userinfo) | 앱의 네이버 registration이 테스트 환경에서만 OIDC로 전환됨(`NAVER_SCOPE=openid,name` env). 프로토콜 레벨 동작이 실제와 다름 — userinfo envelope 파싱 검증은 유효 |
| 5 | 네이버 userinfo의 `sub` 필드 | WireMock 스텁·golden에 `sub` 포함 (OIDC userinfo는 id_token과 sub 일치 필수) | 실제 네이버 `/v1/nid/me` 응답에는 `sub` 없음 | 카나리 실행 시 `requireGoldenKeys`가 sub 누락 drift를 검출하도록 의도적으로 유지 — gap #4의 파생 |
| 6 | 본인인증 provider 편차 | PortOne v2 단일 형태 고정 | KCP는 isForeigner 항상 제공, KG이니시스 미제공, 다날은 별도 신청 | 계약 provider 확정 후 golden·스텁 갱신 필요 |
| 7 | 네이버 토큰 | mock이 서명 JWT 발급 | 실제 네이버 access_token은 불투명(opaque) 문자열 | 클라이언트는 토큰 내용을 안 보므로 영향 없음 (앱 입장 동작 동일) |

갱신 절차: 카나리 실패 → 실 응답 캡처(PII 마스킹) → golden 교체 → 스텁/mock 수정 → 계약 테스트 재실행.
