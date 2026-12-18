import http from "k6/http";
import { check } from "k6";
import exec from "k6/execution";

export const options = {
  vus: 10,
  iterations: 200,
  thresholds: { checks: ["rate==1"], http_req_failed: ["rate==0"] },
};

export function setup() {
  return { run: Date.now() };
}

export default function ({ run }) {
  const url = (__ENV.BASE_URL || "http://localhost:8080") + "/api/jobs";
  const key = "bench-" + run + "-" + exec.scenario.iterationInTest;
  const params = {
    headers: { "Content-Type": "application/json", "Idempotency-Key": key },
  };
  const body = JSON.stringify({
    kind: "WORD_COUNT",
    input: "queue forge",
    priority: 3,
    maxAttempts: 3,
  });
  const first = http.post(url, body, params);
  const retry = http.post(url, body, params);
  check(retry, {
    "accepted both requests": (r) => first.status === 200 && r.status === 200,
    "returned the same job ID": (r) =>
      !!r.json("id") && r.json("id") === first.json("id"),
  });
}
