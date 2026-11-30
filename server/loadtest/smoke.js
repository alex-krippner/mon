// Load smoke test (k6) against a deployed server. Not run in CI: it costs machine time.
//   k6 run -e BASE_URL=https://api.<domain> server/loadtest/smoke.js
// Expect: p95 under 500 ms, no errors other than 429/503, and (in `fly status` or the Fly
// dashboard) a third machine started while the load is above the soft limit.
import http from "k6/http";
import { check } from "k6";

const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";

export const options = {
  scenarios: {
    ramp: {
      executor: "ramping-vus",
      stages: [
        { duration: "30s", target: 12 }, // 3 x the soft limit of 4
        { duration: "2m", target: 12 },
        { duration: "15s", target: 0 },
      ],
    },
  },
  thresholds: {
    "http_req_duration{expected_response:true}": ["p(95)<500"],
    checks: ["rate>0.99"],
  },
};

const TEXTS = [
  { language: "ja", text: "吾輩は猫である。名前はまだ無い。どこで生れたかとんと見当がつかぬ。" },
  { language: "de", text: "Die Kinder spielten gestern im Garten, bis es dunkel wurde." },
];

export default function () {
  const body = TEXTS[Math.floor(Math.random() * TEXTS.length)];
  const response = http.post(`${BASE_URL}/v1/tokenize`, JSON.stringify(body), {
    headers: { "content-type": "application/json" },
  });
  check(response, {
    "ok or told to retry": (r) => [200, 429, 503].includes(r.status),
  });
}
