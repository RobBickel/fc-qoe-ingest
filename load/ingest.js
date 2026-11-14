// k6 for fc-qoe-ingest (CLAUDE.md §6). One iteration = one client flush of a 20-event batch.
import http from "k6/http";
import { check } from "k6";
import exec from "k6/execution";
const BASE = __ENV.QOE_URL || "http://localhost:8092";
export const options = {
  scenarios: { smoke: { executor: "constant-vus", vus: 10, duration: __ENV.DURATION || "1m" } },
  thresholds: { http_req_failed: ["rate<0.01"], checks: ["rate>0.99"] }, // latency thresholds come from measured baselines
  summaryTrendStats: ["avg", "med", "p(95)", "p(99)", "max"],
};
export default function () {
  const sid = `k6sess-${exec.vu.idInTest}-${exec.scenario.iterationInTest}`; // schema: sessionId minLength 8
  const t = Date.now();
  const ev = (type, extra = {}) => ({ type, sessionId: sid, titleId: "sintel", platform: "webos", tsMs: t, ...extra });
  const batch = [ev("session_start"), ev("first_frame", { startupMs: 900 })];
  for (let i = 1; i <= 18; i++) batch.push(ev("heartbeat", { positionSec: i * 30, engagement: "active", lastInputMs: 1000 }));
  const r = http.post(`${BASE}/v1/events`, JSON.stringify(batch), { headers: { "Content-Type": "application/json" } });
  check(r, { "202": (x) => x.status === 202, "all accepted": (x) => x.json("accepted") === 20 });
}
