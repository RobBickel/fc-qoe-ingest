# fc-qoe-ingest

Collects QoE and engagement events from every client (`fc-contracts/schemas/qoe-event.schema.json`) and serves the content-ROI and QoE aggregates: watched intervals, drop-off curves, TTFF, exit-before-start and rebuffer ratio by platform. **Not used for recommendations.** Follows `docs/architecture.md` §2 in the hub.

```sh
QOE_ENV=dev ./gradlew run                         # http://localhost:8092
curl localhost:8092/v1/reports/qoe
curl "localhost:8092/v1/creator/titles/sintel/analytics?runtimeSec=888"   # creator analytics v1 (§7); QOE_MIN_SESSIONS privacy threshold, default 10
curl "localhost:8092/v1/reports/titles/sintel/dropoff?bucketSec=10"
curl localhost:8092/metrics                       # Prometheus; dashboard in grafana/
k6 run load/ingest.js
```
Env: `QOE_EVENTS_FILE` (default `qoe.events.jsonl`), `QOE_MAX_EVENTS_IN_MEMORY` (default 1,000,000), `QOE_CORS_ORIGINS`, `PORT`.
