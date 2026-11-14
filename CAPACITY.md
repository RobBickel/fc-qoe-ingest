# fc-qoe-ingest capacity

## Measured 2026-11-11: indicative (same laptop as k6, M1 Max, JDK 17, other work running)
One iteration = one client flush of 20 events.

| Run | Throughput | p95 | p99 | Max | Errors | Memory |
|---|---|---|---|---|---|---|
| Smoke, 10 VUs, 1 min, **unbounded window** | 13.9k batches/s (16.7 M events/min) | 1.02 ms | 1.47 ms | 127 ms | 0 HTTP (93 batches had short test session IDs, correctly rejected by the schema) | **6.5 GB RSS and climbing** |
| Smoke, 10 VUs, 30 s, **1 M-event window** | 14.4k batches/s (~287k events/s) | 0.96 ms | 1.46 ms | 50 ms | 0 | 2.9 GB RSS (bounded) |

- `/metrics` after 8.6 M events: 7 ms. Counters are incremental, so the cost doesn't grow with history.
- `/v1/reports/qoe` over a 1 M-event window: 213 ms (a full scan; fine for a dashboard, not for per-request use).
- Disk: the JSON Lines file grows ~2.7 GB/min at this rate.

## Scale-out triggers
| Trigger | Change |
|---|---|
| Reports must cover more than the in-memory window | Aggregate per session as events arrive (watched intervals, stall time), store the aggregates in a columnar store; keep raw events only for the 90-day retention (architecture §4) |
| More than one ingest replica, or file growth beyond one disk | Kafka topic partitioned by `sessionId`, so one consumer sees a whole session in order. Ingest becomes validate-and-produce only |
| Production | Client auth token on ingest; per-client rate limits; drop-by-sampling for heartbeats under overload (never for session_start/first_frame/session_end) |

## Production-volume sanity check
1 M concurrent streams × 1 heartbeat / 30 s ≈ 33k events/s, plus start and end events. That's about a tenth of what one instance validated in the smoke. Retaining it is the problem, not ingesting it.
