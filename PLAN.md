# Wego parking availability API

Build a single Java 21 service for finding available passenger-car parking in Singapore. Use Spring Boot, Maven, and Docker Compose. Bundle the official HDB static CSV and persist the last validated availability snapshot across restarts. Budget **7 hours 15 minutes**, including 45 minutes of contingency.

## Search and data

- Load the bundled CSV at startup, record its source, download date, and licence, and join it to live availability by car park ID. Convert SVY21 coordinates to WGS84 with Proj4J. Use an in-memory scan and Haversine distance. [HDB static dataset](https://data.gov.sg/datasets/d_23f946fa557947f93a8043bbef41dd09/view) · [OneMap coordinate reference](https://www.onemap.gov.sg/apidocs/coordinate) · [Singapore Open Data Licence](https://data.gov.sg/open-data-licence)
- `GET /carparks/nearby` accepts required WGS84 `latitude` and `longitude`. Proposed defaults are a 1,000-metre radius, a maximum radius of 5,000 metres, and one-based pagination with 20 results per page and a maximum of 100. Return `400` for invalid inputs.
- Include car parks with positive passenger-car (`C`) availability inside the radius. Sort by distance, then car park ID, before paginating. Return each car park’s ID, address, coordinates, distance, car-lot counts, and `availabilityUpdatedAt` when parseable. Include `dataAsOf`, `stale`, and pagination metadata in the response. A usable snapshot with no matches yields an empty `200`.

## Refresh, persistence, and stale behavior

- Poll at startup and once per minute with one worker. Use a five-second timeout as the default. On timeout, HTTP error including `429`, or an empty, malformed, or invalid-timestamp payload, retain the previous snapshot and try again on the next poll. [HDB availability documentation](https://data.gov.sg/datasets/d_ca933a644e55d34fe21f28b8052fac63/view)
- Publish only a validated snapshot with a strictly newer offset-bearing source timestamp. Write it to a temporary file on the Compose named volume, atomically replace the stored file, then publish the in-memory snapshot. A failed write retains the previous snapshot.
- **Set `stale=true` after a failed refresh or when restoring a snapshot from disk. Keep it true until a validated replacement with a strictly newer source timestamp is accepted.** An equal or older timestamp leaves `stale`, `dataAsOf`, and expiry unchanged. A successful replacement clears `stale`.
- Use the feed timestamp for `dataAsOf` and the five-minute serving window. Return `503 Service Unavailable` before a usable snapshot exists or once it expires. Row-level timestamps never affect eligibility or `stale`. Interpret offset-free `update_datetime` as Singapore time and document that assumption.
- Accept a newer, well-formed snapshot with fewer IDs or zero available lots. Log the distinct count and IDs added or removed. Replace the full snapshot so omitted IDs lose their previous counts. This coverage policy is an engineering judgment under incomplete HDB documentation. Search includes only IDs that join to the directory. As a proposed default, log conflicting duplicate `C` entries and use the lowest reported availability.
- Defer routing distance, spatial indexing, snapshot history, multi-instance coordination, and adaptive retries.

## Phases and acceptance checks

| Phase | Budget | Acceptance checks |
|---|---:|---|
| Service, Compose, and static import | 1h 15m | Build in Docker, load the attributed CSV, and verify conversion and axis order against an official OneMap reference pair. |
| Refresh and persistence | 1h 45m | With fixtures and a controlled clock, verify startup `503`, refresh failure and invalid payloads, fallback and expiry, recovery, and restart from disk. Verify that equal and older timestamps leave a stale snapshot stale and preserve its original expiry. Verify that a strictly newer accepted snapshot clears `stale`, including when it has fewer IDs. |
| Search and API tests | 1h 15m | Verify proximity ordering, radius, pagination, validation, and car-lot filtering. Verify omitted IDs disappear, zero available lots yields an empty `200`, and an eligible car park with an older row timestamp remains visible. |
| Reviewer run-through and docs | 2h 15m | Verify the Compose commands from a clean checkout, complete the submission docs, and check the Git history. |
| Contingency | 45m | Resolve issues in startup, projection, refresh handling, or required tests before optional work. |

## Reviewer commands and submission

- Start with `docker compose up --build`. Serve the API on `localhost:8080`.
- Run tests with `docker compose --profile test run --rm test`. Use local fixtures and a stub upstream so tests run independently of HDB availability. An optional live smoke check is separate.
- In `README.md`, document both commands, storage across restarts, and example `200`, `400`, and `503` responses. In `DESIGN.md`, document the policy assumptions, trade-offs, hardest decision, how to investigate a result reported 10 km away, one improvement, and the deferred work.
- Record logical Git commits and submit within the one-week assignment window through a private GitHub repository. Invite the coordinator-confirmed reviewers and rehearse the startup for the 20–30 minute onsite extension.
