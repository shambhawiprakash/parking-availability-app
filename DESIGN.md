# Design

## Architecture and search

A single Java 21 Spring Boot process serves the API and runs the HDB poller. At startup, `CarParkCatalog` loads the bundled HDB CSV into an immutable map by car park ID. Proj4J converts the CSV's SVY21 (EPSG:3414) easting and northing to WGS84 (EPSG:4326) once during import. Bundling the directory makes startup reproducible during an upstream outage. Updating the directory requires rebuilding the image. [HDB Carpark Information](https://data.gov.sg/datasets/d_23f946fa557947f93a8043bbef41dd09/view) · [OneMap coordinate conversion reference](https://www.onemap.gov.sg/apidocs/coordinate)

Each request reads one immutable availability snapshot and joins passenger-car (`C`) entries to the directory by ID. The search calculates straight-line distance in metres using Haversine, keeps positive availability within the inclusive radius, and sorts by unrounded distance and then car park ID before paginating. Scanning the availability records and looking up IDs in the roughly 2,300-entry directory avoids a spatial database at this scale. Straight-line distance can differ from a driving route. Page numbers make requests easy to repeat, though an upstream refresh can change results between pages.

## Freshness and persistence

- The poller starts with the service and runs once a minute with a five-second deadline for the full HTTP response. Requests read memory independently of polling. A timeout, HTTP error, empty or malformed response, or failed write leaves the last accepted snapshot in place. The poller tries again on the next scheduled run. [HDB Carpark Availability documentation](https://data.gov.sg/datasets/d_ca933a644e55d34fe21f28b8052fac63/view)
- Validation requires an offset-bearing source timestamp, nonempty snapshot, car park and lot arrays, nonblank IDs and lot types, and nonnegative integer counts. The service uses the newest item from the validated payload. It requires a strictly newer source timestamp to replace the current snapshot. The service writes a temporary file on the same filesystem, moves it atomically to the snapshot path, and then publishes the snapshot in memory. A named Compose volume preserves the file across restarts. This design assumes one writer and a filesystem that supports atomic moves.
- `dataAsOf` is the source timestamp. At five minutes from that timestamp, the snapshot expires and the endpoint returns `503`. Before the first usable snapshot, it also returns `503`. A failed refresh or restoration sets `stale=true` for the retained snapshot. An equal or older timestamp changes neither the flag nor the expiry. A validated, persisted replacement with a strictly newer source timestamp clears the flag. This depends on the service clock and the upstream clock being reasonably aligned.
- `availabilityUpdatedAt` is optional row metadata. An offset-free `update_datetime` is interpreted as Singapore time. HDB's public documentation leaves its freshness semantics unverified, so the service uses only the feed timestamp for expiry and stale status. A row remains eligible regardless of its own timestamp.

## Coverage and the hardest decision

The hardest decision was how to handle a newer, well-formed snapshot with missing IDs. Three sampled responses held the same 2,010 distinct IDs over a short interval. That observation gave little basis for setting an 80% threshold, and the public documentation provides no guaranteed roster. A threshold could catch a partial outage, but it could also reject a legitimate coverage change and eventually turn every search into a `503`.

The service therefore accepts any strictly newer payload that passes validation, including one with fewer IDs or zero available car lots. It logs distinct ID counts and changes in membership, and replaces the snapshot as a whole. An omitted ID loses its old count. This can temporarily reduce search coverage if an upstream payload is partial, and it avoids presenting a location with availability carried over from a different snapshot. Feed IDs without a directory match are excluded from search. When duplicate passenger-car entries disagree, the service logs the conflict and keeps the entry with the lower available count. [HDB Carpark Availability documentation](https://data.gov.sg/datasets/d_ca933a644e55d34fe21f28b8052fac63/view)

## Investigating a result reported 10 km away

1. Capture the exact request, response, car park ID, `distanceMeters`, `dataAsOf`, and deployed revision. Check which coordinate was sent as latitude and which as longitude. Compare the client's displayed distance and units with the raw API response. A 10 km driving route can be consistent with a straight-line result within 5 km.
2. Replay the request against the same revision and directory. For the affected ID, check the CSV address, X easting and Y northing, and the converted WGS84 point. Compare that point with OneMap or an independent transform to rule out a swapped axis, the wrong coordinate system, or a bad join. [OneMap coordinate conversion reference](https://www.onemap.gov.sg/apidocs/coordinate)
3. Independently calculate straight-line distance from the request coordinates to the returned point. If the raw API distance exceeds the requested radius or the 5,000 m maximum, inspect the deployed radius validation and filter. If the API distance is correct, trace where the client selected a different origin, used a route, or converted units. Fix the step that diverged, then add a regression test for the actual coordinates and radius.

## Improvement and deferred work

With more time, I would record feed age, refresh outcome, and the count of matched directory IDs over a longer window. That would make a well-formed partial response easier to diagnose and provide evidence for any future coverage policy. Routing distance, spatial indexing, snapshot history, adaptive retries, and multi-instance coordination are deferred. The current design targets a single service and a small directory.

The Docker Compose test suite passed all 55 tests. The runtime image built and started, the app accepted live HDB data, and the named volume preserved the snapshot across a container restart. The first checked search after the restart returned `200` with `stale: true` using the restored snapshot. [Verification log](AI.md#docker-compose-verification)
