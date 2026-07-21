import http from 'k6/http';
import { check } from 'k6';

const BASE_URL = __ENV.BASE_URL ||
  'http://k8s-default-loadtest-7345690e88-11e7e3f70ccbd74b.elb.ap-northeast-2.amazonaws.com';

export const options = {
  stages: [
    { duration: '1m', target: 1 },
    { duration: '3m', target: 2 },
    { duration: '1m', target: 0 }
  ]
};

export function setup() {
  const testId = __ENV.TEST_ID || `k6-${Date.now()}`;

  if (__ENV.EXTERNAL_LIFECYCLE !== 'true') {
    const response = http.post(
      `${BASE_URL}/load/start?testId=${encodeURIComponent(testId)}`
    );

    const started = check(response, {
      'load test start marker accepted': (res) => res.status === 200
    });
    if (!started) {
      throw new Error(`Failed to register load test start: HTTP ${response.status}`);
    }
  }

  return { testId };
}

export default function (data) {
  const response = http.get(
    `${BASE_URL}/cpu?testId=${encodeURIComponent(data.testId)}`
  );

  check(response, {
    'CPU request succeeded': (res) => res.status === 200
  });
}

export function teardown(data) {
  if (__ENV.EXTERNAL_LIFECYCLE === 'true') {
    return;
  }

  const response = http.post(
    `${BASE_URL}/load/end?testId=${encodeURIComponent(data.testId)}`
  );

  check(response, {
    'load test end marker accepted': (res) => res.status === 200
  });
}
