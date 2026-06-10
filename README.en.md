# mock-oauth2-server-poc

> 🌐 [한국어](README.md) · **English** (current)

<p align="center">
  <a href="https://github.com/baekchangjoon/mock-oauth2-server-poc/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/baekchangjoon/mock-oauth2-server-poc/actions/workflows/ci.yml/badge.svg"></a>
  <a href="https://github.com/baekchangjoon/mock-oauth2-server-poc/actions/workflows/canary.yml"><img alt="fidelity canary" src="https://github.com/baekchangjoon/mock-oauth2-server-poc/actions/workflows/canary.yml/badge.svg"></a>
  <a href="LICENSE"><img alt="License: MIT" src="https://img.shields.io/badge/License-MIT-yellow.svg"></a>
  <img alt="Java" src="https://img.shields.io/badge/Java-21-007396?logo=openjdk&logoColor=white">
  <img alt="Spring Boot" src="https://img.shields.io/badge/Spring%20Boot-3.5-6DB33F?logo=springboot&logoColor=white">
  <img alt="mock-oauth2-server" src="https://img.shields.io/badge/navikt%2Fmock--oauth2--server-2.1.10-blue">
  <a href="README.md"><img alt="Docs" src="https://img.shields.io/badge/Docs-KO%20%7C%20EN-green"></a>
</p>

A PoC that black-box tests a Spring Boot service using social login (Kakao/Naver) **without any real IdP accounts**, with the app, the mock, and the tests running as **fully separated processes** (out-of-process). The app source is never touched — switching between the real IdP and the mock happens via **environment-variable injection only**. Users that are hard to obtain in reality (elementary schoolers, seniors, foreigners, soldiers, …) are declared as **personas (claim sets)**, and a **provider-fidelity kit** continuously checks that the mock does not drift from the real provider specs.

## One-command demo

```bash
./run-blackbox-tests.sh
```

Boots the Docker Compose environment → waits for health → runs **15 black-box tests + 3 fidelity contract tests (18 total)** → tears everything down. All you need is Docker and JDK 17+ (Java 21 compilation is resolved automatically by the Gradle toolchain).

## Why this PoC

| Problem | Answer in this PoC |
| :--- | :--- |
| Depending on external IdPs breaks test determinism (outages, token expiry, consent scenarios impossible to reproduce) | [navikt/mock-oauth2-server](https://github.com/navikt/mock-oauth2-server) issues signed JWTs on the fly with standard JWKS/Discovery — 0% external network dependency |
| Spring Security Test (`oauth2Login()` etc.) only works inside the same JVM — it cannot verify a deployed app from the outside | App JVM / mock JVM / test JVM stay **separated as 3 processes**; tests use nothing but real HTTP via RestAssured |
| `nonce` lives inside the signed id_token, so static replay can never reproduce it | The mock echoes the per-request nonce into an RS256-re-signed id_token — **nonce & signature validation pass the standard path** |
| Test accounts like under-14s, foreigners, or soldiers cannot be obtained in reality | Persona = a catalog of claim sets. 8 personas reproduced 100% by declaration |
| When the mock drifts from the real provider (Mock Drift), tests pass but production breaks | Golden schemas + format rules are shared by contract tests (always-on) and a real-account canary (weekly) |

## Architecture

```
[test JVM (host)] --HTTP--> [app :8080] --back-channel--> [mock-oauth2-server :8090→8080]
        |                       |                              (issuers /kakao, /naver)
        +--------HTTP---------- | -----back-channel----------> [wiremock :8091→8080]
                                |                              (Naver userinfo, identity verification)
```

- **app**: two security filter chains — `/api/orders`, `/api/profile-policy`, `/api/identity/**` are a Resource Server (B-1, Bearer JWT); everything else is an OAuth2 Login Client (B-2, session)
- **Zero code changes**: `application.yml` defaults to the real production IdP endpoints. Only the env vars in `docker-compose.yml` switch the same jar between real IdP and mock
- Design doc: [docs/superpowers/specs/](docs/superpowers/specs/2026-06-10-mock-oauth2-blackbox-poc-design.md) · Implementation report (incl. plan-vs-implementation deltas): [docs/2026-06-10-implementation-report.md](docs/2026-06-10-implementation-report.md)

## Test suites

| Suite | Count | What it verifies | Requires |
| :--- | :-- | :--- | :--- |
| `ResourceServerBlackBoxTest` (B-1) | 4 | valid token 200 / no token 401 / tampered signature 401 / wrong issuer 401 | compose env |
| `OAuth2LoginBlackBoxTest` (B-2) | 3 | full Kakao OIDC flow (incl. nonce & id_token signature validation) / Naver flow (envelope parsing) / unauthenticated 302 | compose env |
| `PersonaDrivenApiTest` | 8 | `/api/profile-policy` decision per persona | compose env |
| Unit tests (`app`) | 7 | policy logic, seed loading | none |
| fidelity self-validation | 3 | golden ↔ format-rule self-consistency | none |
| fidelity contract tests | 3 | mock/WireMock responses ↔ golden schema & formats | compose env |
| fidelity canary | 2 | **real-account** responses ↔ golden (drift detection) | `KAKAO_TEST_TOKEN` etc. (skipped if absent) |

## Solving the iss/JWKS hostname mismatch

The mock builds the `iss` claim from the request's Host header. The host (test JVM) and the container (app) see the mock at different addresses; this is solved without sudo or `/etc/hosts` edits using two techniques:

1. **B-1 token issuance**: tests send an explicit `Host: mock-oauth2-server:8080` header so `iss` matches the app's issuer-uri (`TestEnv.issueToken`)
2. **B-2 front channel**: redirects are followed manually with the Location host rewritten to `localhost:8090` — simulating a browser plus private DNS (`OAuth2LoginBlackBoxTest.performLoginFlow`)

## Persona testing (3-layer model)

[`personas/catalog.json`](personas/catalog.json) is the single source of truth. Every claim carries a source-layer tag, making fidelity ownership explicit.

| Layer | Attribute source | Implementation | Examples |
| :--- | :--- | :--- | :--- |
| **L1** | Social-login claims | [`mock/config.json`](mock/config.json) tokenCallbacks — branched by token-request `scope=persona:<id>` | gender, age range (`10~14`, …) |
| **L2** | App domain data | [`app/.../users-seed.json`](app/src/main/resources/data/users-seed.json) | military grade, overseas Korean |
| **L3** | Identity verification | [`wiremock/mappings/`](wiremock/mappings/) (PortOne v2 shape) | `isForeigner`, CI/DI |

8 personas: elementary girl · teen boy · adult woman · senior · soldier · foreigner · overseas Korean · **consent-refused** (age/gender fields missing — the most common branch in reality).

```bash
docker compose up -d
./gradlew :blackbox-test:test --tests "poc.blackbox.PersonaDrivenApiTest"
```

## Provider fidelity verification

A mock only reproduces your **assumption** of what the provider returns. Tests pass even when the assumption is wrong, so the same yardstick (`FidelityRules`) validates both the mock and the real provider:

```bash
./gradlew :fidelity:test          # golden self-validation (no environment needed)
./gradlew :fidelity:contractTest  # mock vs golden (compose env required)
./gradlew :fidelity:canaryTest    # real accounts vs golden (KAKAO_TEST_TOKEN/NAVER_TEST_TOKEN env; skipped if absent)
```

- Format traps enforced as rules: Kakao age ranges use tildes (`20~29`) vs Naver hyphens (`20-29`); Kakao gender `male/female` vs Naver `M/F/U`; missing/null fields allowed for non-consent
- Golden files: [`fidelity/golden/`](fidelity/golden/) (based on official docs, all PII fictitious)
- **Known limitations**: [`fidelity/KNOWN-GAPS.md`](fidelity/KNOWN-GAPS.md) — notably, mock-oauth2-server forces `openid` on authorize, so Naver runs as an OIDC-backed flow unlike its real plain-OAuth2 spec (#4)
- Weekly canary: [`.github/workflows/canary.yml`](.github/workflows/canary.yml) — the only way to catch provider-side changes (e.g., Naver's 2022 null regression)

## Manual run / CI

```bash
./gradlew :app:bootJar && docker compose up -d --build   # boot the environment
./gradlew :blackbox-test:test                            # 15 black-box tests
docker compose down                                      # cleanup
```

CI ([`.github/workflows/ci.yml`](.github/workflows/ci.yml)) runs two jobs on every push/PR: `unit-tests` (10 environment-free tests) + `blackbox-e2e` (the full 18 via `run-blackbox-tests.sh`).

## Project layout

```
app/             Sample service — Spring Boot 3.5, two security chains (B-1 JWT API + B-2 social login)
blackbox-test/   Independent test module — zero app dependencies, real HTTP only via RestAssured
fidelity/        golden + FidelityRules + self-validation/contract/canary + KNOWN-GAPS.md
personas/        Persona catalog SSOT (L1/L2/L3 tags + expected policy)
mock/            mock-oauth2-server config (issuers kakao/naver, persona tokenCallbacks)
wiremock/        Naver userinfo real-envelope stub + identity-verification (L3) stubs
docs/            Design spec · implementation plan · implementation report · FUTURE-WORK
```

## Documents

| Document | Contents |
| :--- | :--- |
| [Design (spec)](docs/superpowers/specs/2026-06-10-mock-oauth2-blackbox-poc-design.md) | Architecture, decisions, risk mitigations (Korean) |
| [Implementation plan](docs/superpowers/plans/2026-06-10-mock-oauth2-blackbox-poc.md) | Detailed 16-task plan (Korean) |
| [Implementation report](docs/2026-06-10-implementation-report.md) | Results + **plan-vs-implementation deltas (D1–D8)** (Korean) |
| [KNOWN-GAPS](fidelity/KNOWN-GAPS.md) | 7 documented mock ↔ real-provider gaps (Korean) |
| [FUTURE-WORK](docs/FUTURE-WORK.md) | 6 follow-ups: real-account golden capture, live canary, … (Korean) |

## License

[MIT](LICENSE)
