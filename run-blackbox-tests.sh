#!/usr/bin/env bash
# 원커맨드 데모: 환경 기동 → 헬스 대기 → 블랙박스 + 계약 테스트 → 정리
set -euo pipefail
cd "$(dirname "$0")"

export JAVA_HOME=$(/usr/libexec/java_home -v 17)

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
