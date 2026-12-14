// Sync load test (k6), for a LOCAL server only: it signs in with the dev sign-in, which a deployed
// server must never enable (ADR 9). Not run in CI.
//   MON_RATE_LIMIT_PER_MINUTE=100000 MON_MAX_IN_FLIGHT=8 server/scripts/dev.sh --db
//     (--db starts Postgres, runs the migrations and sets MON_DEV_SIGN_IN=true)
//   k6 run server/loadtest/sync.js
// Every virtual user is one account with one device: each iteration pushes a new reading and a
// saved word, and pulls. The rate limit is per IP and all users share one, so raise it for the
// run. Expect: p95 under 500 ms for answered requests and no status other than 200, 429 or 503.
// Watch `/metrics` while it runs: in-flight requests, rejections and Postgres connections.
import http from "k6/http";
import { check, fail } from "k6";

const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";
const JSON_HEADERS = { "content-type": "application/json" };

export const options = {
  scenarios: {
    ramp: {
      executor: "ramping-vus",
      stages: [
        { duration: "20s", target: 20 },
        { duration: "1m", target: 20 },
        { duration: "10s", target: 0 },
      ],
    },
  },
  thresholds: {
    "http_req_duration{expected_response:true}": ["p(95)<500"],
    checks: ["rate>0.99"],
  },
};

// Module state is per virtual user in k6.
let token = null;
let cursor = 0;

function signIn() {
  const response = http.post(
    `${BASE_URL}/v1/auth/dev`,
    JSON.stringify({ name: `load-${__VU}` }),
    { headers: JSON_HEADERS },
  );
  if (response.status === 404) fail("dev sign-in is off: start the server with MON_DEV_SIGN_IN=true");
  if (response.status !== 200) return false;
  token = response.json("accessToken");
  return true;
}

export default function () {
  if (token === null && !signIn()) return;
  const now = Date.now();
  const readingId = `r-${__VU}-${__ITER}`;
  const body = {
    deviceId: `device-${__VU}`,
    cursor,
    readings: [
      {
        id: readingId,
        baseVersion: null,
        updatedAt: now,
        data: {
          title: `Reading ${__ITER}`,
          text: "吾輩は猫である。名前はまだ無い。".repeat(50),
          translation: "",
          sourceLanguage: "ja",
          translationLanguage: "en",
          createdAt: now,
        },
      },
    ],
    savedWords: [
      {
        id: `w-${__VU}-${__ITER}`,
        baseVersion: null,
        updatedAt: now,
        data: {
          readingId,
          dictionaryForm: "猫",
          surface: "猫",
          kana: "ねこ",
          gloss: "cat",
          sentenceText: "吾輩は猫である。",
          wordStart: 3,
          wordEnd: 4,
          textOffset: 0,
          savedAt: now,
        },
      },
    ],
    reviewLogs: [],
  };
  const response = http.post(`${BASE_URL}/v1/sync`, JSON.stringify(body), {
    headers: { ...JSON_HEADERS, authorization: `Bearer ${token}` },
  });
  check(response, {
    "ok or told to retry": (r) => [200, 429, 503].includes(r.status),
  });
  if (response.status === 200) cursor = response.json("cursor");
  if (response.status === 401) token = null; // Expired: sign in again next time.
}
