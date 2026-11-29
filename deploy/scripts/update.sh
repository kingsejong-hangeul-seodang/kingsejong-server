#!/usr/bin/env bash
# 최신 코드로 다시 배포한다: 서버·엔진 레포를 받고, 이미지를 다시 만들고, 바뀐 것만 다시 띄운다.
# 헬스체크가 실패하면 직전 이미지로 되돌리고 실패(1)로 끝난다.
#   scripts/update.sh            → 서버 main, 엔진 main
#   SERVER_BRANCH=dev scripts/update.sh
# GitHub Actions(.github/workflows/deploy.yml)도 이 스크립트를 SSH로 부른다.
# 엔진의 획 추출 코드가 바뀌었으면 정답 획 사전도 다시 올린다 (README 3장).
set -euo pipefail
cd "$(dirname "$0")/.."

# 동시에 두 번 돌지 않게 (Actions와 수동 실행이 겹칠 때). 최대 15분 기다린다
exec 9>.update.lock
flock -w 900 9 || { echo "다른 배포가 진행 중이에요" >&2; exit 1; }

set -a
# shellcheck disable=SC1091
. ./.env
set +a

SERVER_BRANCH="${SERVER_BRANCH:-main}"
ENGINE_BRANCH="${ENGINE_BRANCH:-main}"
ENGINE_DIR="${ENGINE_SRC:-../../Python-correction-engine}"
WAIT_SECONDS="${WAIT_SECONDS:-240}"

git -C .. fetch --quiet origin
git -C .. checkout --quiet "$SERVER_BRANCH"
git -C .. pull --quiet --ff-only origin "$SERVER_BRANCH"
git -C "$ENGINE_DIR" fetch --quiet origin
git -C "$ENGINE_DIR" checkout --quiet "$ENGINE_BRANCH"
git -C "$ENGINE_DIR" pull --quiet --ff-only origin "$ENGINE_BRANCH"

echo "서버 $(git -C .. log --oneline -1)"
echo "엔진 $(git -C "$ENGINE_DIR" log --oneline -1)"

# 지금 이미지를 :prev 로 남겨 둔다 (되돌리기용)
for image in kingsejong-server kingsejong-engine; do
  if docker image inspect "$image:latest" > /dev/null 2>&1; then
    docker tag "$image:latest" "$image:prev"
  fi
done

docker compose build
if docker compose up -d --wait --wait-timeout "$WAIT_SECONDS"; then
  docker image prune -f > /dev/null
  docker compose ps
  echo "배포 성공"
  exit 0
fi

echo "헬스체크 실패 → 직전 이미지로 되돌려요" >&2
docker compose logs --tail 80 server engine >&2 || true
rolled=0
for image in kingsejong-server kingsejong-engine; do
  if docker image inspect "$image:prev" > /dev/null 2>&1; then
    docker tag "$image:prev" "$image:latest"
    rolled=1
  fi
done
if [ "$rolled" = 1 ]; then
  docker compose up -d --no-build --wait --wait-timeout "$WAIT_SECONDS" || echo "되돌린 뒤에도 실패했어요. 로그를 확인해 주세요" >&2
fi
exit 1
