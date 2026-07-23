#!/usr/bin/env bash
# 두 가지 시나리오로 loadtest-demo를 호출한다.
#
# 사용법:
#   BASE_URL=http://<LB> ./loadtest/run-cpu-test.sh unauthorized
#     → /load/test 없이 /cpu만 2회 호출.
#       파드 스케일아웃이 감지되지만 시험 진행 신호가 없어
#       Composite Monitor가 Alert로 넘어가 dbworbs10@naver.com로 알림 발송 예상.
#
#   BASE_URL=http://<LB> ./loadtest/run-cpu-test.sh authorized
#     → /load/test → /cpu 2회 → /load/heartbeat → /load/end.
#       시험 진행 신호가 존재하므로 Composite Monitor가 Alert로 넘어가지 않아
#       알림 억제 예상.
#
# 환경변수:
#   BASE_URL   필수. 예: http://k8s-...elb.ap-northeast-2.amazonaws.com
#   TEST_ID    선택. 기본값 "<mode>-<unix_ts>"
#   TEST_TYPE  선택. 기본값 "demo" (application.yaml의 allowed-test-types에 포함되어야 함)

set -euo pipefail

: "${BASE_URL:?BASE_URL 필수: 예) http://k8s-...elb.ap-northeast-2.amazonaws.com}"
BASE_URL="${BASE_URL%/}"

MODE="${1:-authorized}"
TEST_ID="${TEST_ID:-${MODE}-$(date +%s)}"
TEST_TYPE="${TEST_TYPE:-demo}"

QS="testId=${TEST_ID}&testType=${TEST_TYPE}"

echo "BASE_URL=${BASE_URL}"
echo "MODE=${MODE}  TEST_ID=${TEST_ID}  TEST_TYPE=${TEST_TYPE}"
echo

case "${MODE}" in
  unauthorized)
    echo "=== 시나리오: 승인되지 않은 CPU 부하 (이메일 알림 발생 예상) ==="
    echo "--- /cpu 2회 병렬 ---"
    curl -sS "${BASE_URL}/cpu?${QS}" &
    curl -sS "${BASE_URL}/cpu?${QS}" &
    wait
    echo
    echo "완료. 몇 분 뒤 dbworbs10@naver.com 알림 도착 여부를 확인하세요."
    ;;
  authorized)
    echo "=== 시나리오: 승인된 시험 (이메일 알림 억제 예상) ==="
    echo "--- /load/test ---"
    curl -sS "${BASE_URL}/load/test?${QS}"; echo
    echo "--- /cpu 2회 병렬 ---"
    curl -sS "${BASE_URL}/cpu?${QS}" &
    curl -sS "${BASE_URL}/cpu?${QS}" &
    wait
    echo
    echo "--- /load/heartbeat ---"
    curl -sS "${BASE_URL}/load/heartbeat?${QS}"; echo
    echo "--- /load/end ---"
    curl -sS "${BASE_URL}/load/end?${QS}"; echo
    echo
    echo "완료. 이메일 알림이 오지 않아야 정상입니다."
    ;;
  *)
    echo "알 수 없는 모드: '${MODE}'. authorized 또는 unauthorized 를 사용하세요." >&2
    exit 2
    ;;
esac
