# Singapore parking availability API

Find nearby HDB car parks with available passenger-car lots. Results are sorted by straight-line distance and include the HDB snapshot timestamp.

## Run and test

From the repository root, use a running Docker engine with Docker Compose. The first build needs network access to pull images and Maven dependencies. Docker provides Java and Maven inside the containers.

```sh
docker compose up --build
```

The API listens on `http://localhost:8080`. Allow the initial HDB refresh to complete. The endpoint returns `503` until a usable snapshot is available. Stop the service with Ctrl-C or `docker compose down`.

Use the test service to run the automated tests in a separate container.

```sh
docker compose --profile test run --build --rm test
```

The tests use local fixtures and a stubbed upstream. **Docker Compose verification passed on 5 December 2026.** All 55 tests passed in the test container. The runtime image built, the app started and accepted live HDB data, and the app restored its snapshot from the named volume after a container restart. The HTTP examples below come from a separate local fixture run. [Verification log](AI.md#docker-compose-verification)

## API

`GET /carparks/nearby`

| Query parameter | Required | Accepted values | Default |
| --- | --- | --- | --- |
| `latitude` | Yes | WGS84 decimal degrees, −90 through 90 | |
| `longitude` | Yes | WGS84 decimal degrees, −180 through 180 | |
| `radiusMeters` | No | Decimal metres, 1 through 5,000 | 1,000 |
| `page` | No | Integer, 1 through 2,147,483,647 | 1 |
| `pageSize` | No | Integer, 1 through 100 | 20 |

The radius includes its boundary. Results contain positive passenger-car availability and are ordered by distance, then car park ID. `totalResults` counts all matches before pagination. An empty search or a page past the end returns `200` with `results: []`. Date-time fields are UTC. `availabilityUpdatedAt` appears when HDB's per-car-park timestamp can be parsed.

### `200 OK`

```sh
curl -i -H 'Accept: application/json' \
  'http://localhost:8080/carparks/nearby?latitude=1.301&longitude=103.854&radiusMeters=1000&page=1&pageSize=20'
```

Example from a local fixture. Live lot counts and timestamps will vary.

```json
{
  "dataAsOf": "2026-12-03T18:42:15Z",
  "stale": false,
  "page": 1,
  "pageSize": 20,
  "totalResults": 1,
  "results": [
    {
      "id": "ACB",
      "address": "BLK 270/271 ALBERT CENTRE BASEMENT CAR PARK",
      "latitude": 1.3010632720874935,
      "longitude": 103.85411804993093,
      "distanceMeters": 14.89014202305236,
      "lotsAvailable": 8,
      "totalLots": 40,
      "availabilityUpdatedAt": "2026-12-02T23:00:00Z"
    }
  ]
}
```

### `400 Bad Request`

A missing required parameter or an invalid value returns `400`. This request uses a latitude outside the accepted range.

```sh
curl -i -H 'Accept: application/json' \
  'http://localhost:8080/carparks/nearby?latitude=91&longitude=103.854'
```

```json
{
  "timestamp": "2026-12-03T18:42:17.350Z",
  "status": 400,
  "error": "Bad Request",
  "path": "/carparks/nearby"
}
```

### `503 Service Unavailable`

A valid request returns `503` before the first usable snapshot or once the last accepted snapshot is five minutes old. Repeat the search shown here while the feed is unavailable and the service has no usable snapshot.

```sh
curl -i -H 'Accept: application/json' \
  'http://localhost:8080/carparks/nearby?latitude=1.301&longitude=103.854&radiusMeters=1000&page=1&pageSize=20'
```

```json
{
  "timestamp": "2026-12-03T18:42:18.771Z",
  "status": 503,
  "error": "Service Unavailable",
  "path": "/carparks/nearby"
}
```

## Architecture and snapshot storage

The Java 21 Spring Boot service loads the bundled HDB directory at startup and converts its SVY21 coordinates to WGS84. A scheduled worker fetches HDB availability at startup and once a minute. Search joins the in-memory snapshot to the directory by car park ID, calculates straight-line distance, and filters, sorts, and paginates. [Design details](DESIGN.md)

A validated snapshot with a strictly newer source timestamp replaces the saved file atomically before it becomes visible to searches. Compose mounts the named `availability-data` volume at `/data`, with the snapshot at `/data/hdb-availability.json`. The volume survives a restart or a plain `docker compose down` in the same Compose project. `docker compose down -v` removes it. [Docker Compose volume removal](https://docs.docker.com/reference/cli/docker/compose/down/)

A restored snapshot or one retained after a refresh failure has `stale: true`. It remains usable within five minutes of its original `dataAsOf`. An equal or older response changes neither its stale flag nor its expiry. Accepting a strictly newer validated snapshot clears `stale`.

## Data attribution

This service uses HDB Carpark Information, downloaded from data.gov.sg on 3 December 2026, and HDB Carpark Availability, fetched at runtime. Both datasets are published by Singapore’s Housing & Development Board and available under the Singapore Open Data Licence version 1.0. The bundled CSV contains 2,276 records. [Static HDB dataset](https://data.gov.sg/datasets/d_23f946fa557947f93a8043bbef41dd09/view) · [Live HDB dataset](https://data.gov.sg/datasets/d_ca933a644e55d34fe21f28b8052fac63/view) · [Singapore Open Data Licence](https://data.gov.sg/open-data-licence) · [Bundled data provenance](src/main/resources/HDB-DATA.md)
