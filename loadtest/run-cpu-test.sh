#!/usr/bin/env bash

set -u

DEFAULT_BASE_URL="http://k8s-default-loadtest-7345690e88-11e7e3f70ccbd74b.elb.ap-northeast-2.amazonaws.com"
BASE_URL="${BASE_URL:-$DEFAULT_BASE_URL}"
BASE_URL="${BASE_URL%/}"
TEST_ID="${TEST_ID:-k6-$(date +%s)}"
STARTED=0

finish() {
  status=$?
  trap - EXIT INT TERM

  if [ "$STARTED" -eq 1 ]; then
    echo "부하테스트 종료 신호 전송: $TEST_ID"
    curl --fail --silent --show-error --max-time 10 \
      -X POST "$BASE_URL/load/end?testId=$TEST_ID" \
      || echo "경고: 부하테스트 종료 신호 전송 실패" >&2
  fi

  exit "$status"
}

trap finish EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

echo "부하테스트 시작 신호 전송: $TEST_ID"
curl --fail --silent --show-error --max-time 10 \
  -X POST "$BASE_URL/load/start?testId=$TEST_ID"
STARTED=1

BASE_URL="$BASE_URL" TEST_ID="$TEST_ID" EXTERNAL_LIFECYCLE=true \
  k6 run "$(dirname "$0")/cpu-test.js"
