# fc-qoe-ingest testing

| Layer | Tool | What | Gate |
|---|---|---|---|
| Unit + integration | JUnit, Ktor test host | 14 tests. **Ingest:** validates every event against fc-contracts' schema (invalid ones are dropped and counted); 400 on a bad batch; survives restart. **Analytics:** watched intervals (seeks split, rewatches merge, jumps without a seek aren't credited), drop-off curve, TTFF percentiles, exit-before-start rate, rebuffer ratio. **Store:** bounded memory window, metrics cover all history, restart rebuild | PR |
| Contract | Newman, `postman/` | 5 requests, 9 assertions against `fc-contracts/openapi/qoe-ingest.yaml` | PR |
| Load | k6, `load/ingest.js` | Smoke on PR (correctness thresholds); 10-min run nightly | PR, nightly |

Grafana: import `grafana/qoe-dashboard.json` (Prometheus datasource scraping `/metrics`). Not yet run against a live Grafana: Docker isn't available on the dev machine.
