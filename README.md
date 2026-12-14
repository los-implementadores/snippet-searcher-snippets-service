# Snippet Searcher - Snippets service

Snippets service for Snippet Searcher. It owns snippet metadata, source code (stored in a bucket)
and test cases. Everything that isn't the user waiting for an answer goes through Redis Streams:
it publishes what happens to its snippets to `snippets.out`, and reads the streams where the
services it reacts to publish what happens to them, with its own consumer group (see
[snippet-searcher-infra](https://github.com/los-implementadores/snippet-searcher-infra)).

| Talks to | How | What for | Port in this repo |
|----------|-----|----------|-------------------|
| Auth0 | JWT validation | Authenticates users | Spring resource server |
| Language service (one per language) | HTTP, synchronous | Validate a snippet before saving it; run a test (US 9) | `language.LanguageClient` |
| Bucket (the course's asset service) | HTTP, synchronous | Store the source code | `storage.ObjectStorage` |
| Redis Streams: publishes to `snippets.out`, reads `printscript.out` and `permissions.out` | Redis Streams | Lint, format, sharing, rule changes | `events.EventPublisher`, `events.MessageHandler` |

```
            Web UI --(Bearer JWT from Auth0)--> snippets
                                                   |-- Postgres (metadata, lint results, shares, tests, outbox)
                                                   |-- Blob Storage: asset service (source code)
                                                   |-- Language Service: POST /validate, POST /tests/run/stream (the calls the user waits for)
                                                   |-- publishes to  snippets.out     --> read by printscript, permissions
                                                   `-- consumes from printscript.out, permissions.out (group "snippets")
```

## Stack

Java 21, Spring Boot 4.1, Gradle (Kotlin DSL), Postgres + Flyway, Redis Streams, JUnit 5 +
Testcontainers. Same quality gates as PrintScript: Spotless (google-java-format), Checkstyle, PMD, and a JaCoCo
coverage minimum.

```bash
./gradlew build            # compile + spotless + checkstyle + pmd + tests + coverage minimum
./gradlew spotlessApply    # format
./gradlew installGitHooks  # pre-commit / pre-push hooks
```

Coverage: `./gradlew test` writes the JaCoCo report to `build/reports/jacoco/test/html`. `check`
(and so `build`, and the pre-push hook) fails below 85% of lines or 75% of branches, and says how
much it got. `SnippetsApplication`, the `*Properties` records and `SchedulingConfig` are left out:
they have no logic. The minimum goes up, never down.

`RedisStreamsTest` and `StreamRetentionTest` run against a real Redis with Testcontainers and are skipped when Docker isn't
available. `src/test/resources/docker-java.properties` pins the Docker API version, because Docker
Engine 29 rejects the old one Testcontainers 1.21 asks for by default.

Run locally, with Postgres, Redis and the asset service in Docker:

```bash
docker compose up -d snippets-db redis asset-service azurite
AUTH_ISSUER_URI=https://<tenant>.auth0.com/ AUTH_AUDIENCE=<api-audience> ./gradlew bootRun
```

| Variable | Default |
|----------|---------|
| `AUTH_ISSUER_URI` | required |
| `AUTH_AUDIENCE` | required |
| `DB_URL` / `DB_USER` / `DB_PASSWORD` | `jdbc:postgresql://localhost:5432/snippets`, `snippets`, `snippets` |
| `REDIS_HOST` / `REDIS_PORT` | `localhost`, `6379` |
| `EVENTS_OUTBOUND_STREAM` | `snippets.out` |
| `EVENTS_INBOUND_STREAMS` | `printscript.out,permissions.out` (one per language service, plus permissions) |
| `EVENTS_DEAD_LETTER_STREAM` | `snippets.dead` |
| `EVENTS_RETENTION` | `7d` (dead-letter retention; outbound retention when enabled) |
| `EVENTS_TRIM_OUTBOUND` | `false` (enable only after consumers have another bootstrap source) |
| `EVENTS_PROCESSED_ID_RETENTION` | unset (keep deduplication ids until upstream replay is bounded) |
| `STORAGE_TYPE` | `asset-service` (`in-memory` only for tests) |
| `ASSET_SERVICE_URL` | `http://localhost:8081` |
| `STORAGE_CONTAINER` | `snippets` |
| `PRINTSCRIPT_SERVICE_URL` | `http://localhost:8082` |
| `TEST_RUN_TIMEOUT` | `30s`: how long a test run stream stays open, and the most a user's run lock lives |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173` (comma separated). Origins the browser may call the API and open the run WebSocket from. In the stack: `https://${DOMAIN}` |
| `NEW_RELIC_AGENT_ENABLED` | `false` (Docker image only) |
| `NEW_RELIC_LICENSE_KEY` | required when the agent is enabled |

The Docker image runs with the New Relic Java agent (`-javaagent`, version in `build.gradle.kts`,
config in `newrelic/newrelic.yml`, app name `snippets`). It stays off until
`NEW_RELIC_AGENT_ENABLED=true` and `NEW_RELIC_LICENSE_KEY` are set; any other agent setting can be
overridden with `NEW_RELIC_<SETTING>`. `./gradlew copyNewRelic` leaves the agent and its config in
`build/newrelic`.

## CI/CD

Same pipeline as the service template (`.github/workflows/ci-cd.yml`):

| Branch | Environment | Image |
|---|---|---|
| `feature/*` | — | PR to `dev` or `main`: build and tests only |
| `dev` | dev | `ghcr.io/los-implementadores/snippet-searcher-snippets-service:dev` and `:dev-<sha>` |
| `main` | prod | `ghcr.io/los-implementadores/snippet-searcher-snippets-service:prod` and `:prod-<sha>`: the dev image, not rebuilt |

The tags with a sha never change: they are there to roll back to a previous version.

**Build once, deploy many.** Only `dev` compiles. A push to `main` builds nothing: it finds the dev
commit with exactly the same code and tags that image as `:prod`, with the same digest. So prod runs
the image that already passed the tests and ran in dev, and `main` only gets code that went through
`dev`: a fix pushed straight to `main` fails the promotion.

- **Build & Test** runs `./gradlew build`: format, Checkstyle, PMD, tests and the coverage minimum.
  It uploads the test and coverage reports (`coverage-report`) even when the build fails. A separate step runs
  `copyNewRelic`, with up to four attempts and waits of 15, 30 and 60 seconds for temporary download
  failures. It reuses the Gradle dependency cache; retries don't rerun the build or tests. On a push
  to `dev` it also uploads the jar (`build/libs/app.jar`) and the New Relic agent
  (`build/newrelic`) as the `app` artifact.
- **Publish image** (pushes to `dev`) builds the image with that artifact, without running Gradle: the
  CI replaces the Dockerfile's `app` stage with a build context of the same name
  (`build-contexts: app=app-build`), so the image carries the jar of the same commit and run that
  passed the tests.
- **Promote to prod** (pushes to `main`) looks for the dev commit with the same tree, waits for
  its `:dev-<sha>` if that run is still publishing, and copies it as `:prod` and `:prod-<sha>` with
  `docker buildx imagetools create`. It checks that both tags have the source's manifest.

Locally, `docker compose up --build` still compiles from the code. To build the image from a jar you
already built, like the CI does:

```bash
./gradlew bootJar copyNewRelic && docker build --build-context app=build -t snippets .
```

Publishing an image doesn't deploy it: nothing pulls it onto the VMs yet (that goes in
[snippet-searcher-infra](https://github.com/los-implementadores/snippet-searcher-infra)).

## Authentication and authorization

- Every endpoint except `/actuator/health` requires `Authorization: Bearer <jwt>`. The WebSocket of
  `/snippets/{id}/run` gets the token in its first message instead (see [Interactive run](#interactive-run-us-10)).
- The user id is the token `sub` claim.
- **Owner**: stored on the snippet (`owner_id`). Full access.
- **Collaborator**: a user the snippet was shared with. Sharing happens in the permissions service,
  which announces it; this service keeps a local copy (`snippet_share`), so reading a snippet never
  calls another service. Collaborators can read the snippet and its tests; they cannot modify,
  delete or share them.
- A snippet the caller cannot read answers `404` (existence is not leaked). A visible snippet the
  caller cannot modify answers `403`.

## API

| Method | Path | User story | Notes |
|--------|------|------------|-------|
| POST | `/snippets` (JSON) | #3 | `{name, description, language, version, content}` |
| POST | `/snippets` (multipart) | #1 | fields `name, description, language, version` + part `file` |
| PUT | `/snippets/{id}` (JSON) | #4 | partial: only fields sent change |
| PUT | `/snippets/{id}` (multipart) | #2 | partial: `file` and any metadata field |
| GET | `/snippets` | #5 | `relation=OWNED\|SHARED\|ALL`, `name` (contains), `language`, `compliance`, `page`, `size`, `sort=name,asc` (sortable: name, language, version, compliance, createdAt, updatedAt) |
| GET | `/snippets/{id}` | #6 | includes content and failing lint rules |
| DELETE | `/snippets/{id}` | - | owner only; deletes tests and content |
| GET | `/snippets/{id}/download?formatted=` | #13 | original or formatted file; `409` while the formatted version isn't ready |
| GET | `/snippets/{id}/tests` | #8, #16 | owner and collaborators; each test has the `status` of its last automatic run (`pending`, `success`, `fail`), its `actualOutputs` and, if it failed, its `error` |
| POST | `/snippets/{id}/tests` | #8 | `{name, inputs[], expectedOutputs[]}`; owner only |
| PUT | `/snippets/{id}/tests/{testId}` | #8 | owner only |
| DELETE | `/snippets/{id}/tests/{testId}` | #8 | owner only |
| GET | `/languages` | - | supported languages: `[{name, extension}]` |
| POST | `/snippets/{id}/tests/{testId}/run` | #9 | owner and collaborators; `text/event-stream`, see [Running a test](#running-a-test-us-9) |

| WS | `/snippets/{id}/run` | #10 | interactive run, see [below](#interactive-run-us-10); owner and collaborators |

Sharing (US #7) is not here: the UI asks the permissions service, which announces it with an event.

Errors use RFC 7807 (`application/problem+json`). An invalid snippet answers `422` with every
broken rule:

```json
{
  "status": 422,
  "detail": "The snippet breaks 1 language rule(s)",
  "violations": [{ "rule": "missing-semicolon", "message": "Expected ';'", "line": 1, "column": 17 }]
}
```

Creating or updating content, language or version: the language service validates it (blocking,
the user sees the broken rules). The snippet is saved with `compliance: PENDING` and `snippet-saved`
is published; lint and format results arrive later as messages. Renaming or changing the
description doesn't validate or analyze again.

## Running a test (US 9)

`POST /snippets/{id}/tests/{testId}/run`, with `Accept: text/event-stream`, runs the test and
sends what the snippet prints as it prints it, as Server-Sent Events:

```
event:output
data:{"line":"N?"}

event:output
data:{"line":"5"}

event:finished
data:{"result":"success","outputs":["N?","5"]}
```

- One `output` per printed line (prompts of `readInput` included), then one `finished` with
  `{result: "success" | "fail", outputs, error?}`, the same body as printscript's `/tests/run`.
- If the language service fails mid-run, `event:error` with `{detail}` comes instead of `finished`.
- Checked before the stream opens, as problem details: `404` if the caller can't read the snippet
  (owner or shared with them) or the test doesn't exist; `409` if they are already running a test.
- **One run at a time per user**, across replicas: a Redis key `test-run:<user>` (`SET NX` with
  `TEST_RUN_TIMEOUT` as TTL, so a replica that dies doesn't lock the user out). It is freed when
  the run ends, however it ends.
- The caller's token goes to the language service, as with `/validate`.
- A browser's `EventSource` only does `GET` and can't send `Authorization`: the UI reads the stream
  with `fetch` (POST + `Authorization` header) and `response.body`. The reverse proxy must not
  buffer this route (`proxy_buffering off`) and needs a read timeout above `TEST_RUN_TIMEOUT`.
- If the user leaves, the run is abandoned and the connection to the language service closed, so
  the language service stops it at the next `println`.

### Interactive run (US #10)

`WS /snippets/{id}/run` runs the snippet while the user types its inputs. A browser cannot send
`Authorization` in a WebSocket handshake, so the handshake goes through without a token and the
first message carries it (never a query param, which would end up in the proxy's logs):

```
browser -> {"type": "auth", "token": "<jwt>"}          first, within 10 s
server  -> {"type": "output", "line": "N?"}
server  -> {"type": "input-requested", "prompt": "N?"}
browser -> {"type": "input", "value": "4"}
server  -> {"type": "output", "line": "8"}
server  -> {"type": "finished", "result": "success"}   or "error" with {rule, message, line, column}
```

After `auth` it checks the user can read the snippet (like `GET /snippets/{id}`), loads its code and
opens `WS /run` in the language service, forwarding the token. Then it only relays: the language
service's messages go to the browser untouched, and the browser's `input`s go to the language
service. Closing either side closes the other, so a user who closes the tab stops the run.

The prompt of `readInput` arrives as an `output` too (as on a console); `input-requested` is the cue
to enable the input box. Limits are the language service's (`EXECUTION_TIMEOUT`,
`EXECUTION_MAX_OUTPUTS`, and `EXECUTION_INPUT_TIMEOUT` for each input), reported as an `error` in
`finished`.

| Close code | When |
|------------|------|
| `1000` | after `finished` |
| `4401` | no `auth` within 10 s, or an invalid token |
| `4404` | the snippet does not exist or the user cannot read it |
| `1007` | a message out of protocol (bad JSON, `input` before `auth`...) |
| `1011` | the language service cannot be reached or closed the run abnormally |

Any origin may connect: the token travels inside the socket, never in a cookie, so another site
cannot open a run for a user.

## Language service contract (synchronous)

```
POST /validate  {content, version}  -> {violations: [{rule, message, line, column}]}   (empty = valid)
                                    -> 400 problem+json                                (unknown version, ...)
POST /tests/run/stream  {content, version, inputs, expectedOutputs}
                        -> text/event-stream: output {line} ..., finished {result, outputs, error?}

WS   /run       start {content, version, env}, input {value}  <-  output, input-requested, finished
```

`WS /run` is the interactive run (US #10): this service connects to `ws://<url>/run` (`wss` for an
`https` url) with the user's bearer token in the handshake.

To add a language, deploy a service with this contract and register it:

```yaml
languages:
  providers:
    printscript:
      url: ${PRINTSCRIPT_SERVICE_URL}
      extension: ps
```

This service knows which languages there are, not their versions. The version is the language
service's: it accepts or rejects it on `POST /validate`, so releasing a new version (PrintScript
1.2) doesn't touch this service. When the language service answers `400`, the user gets a `400`
with its `detail` (for example, an unknown version); any other failure is a `502`. An unknown
language is still rejected here, with a `400`, before calling anyone.

## Events contract (asynchronous)

Every stream entry has four fields: `id` (unique per message; a message sent again keeps its id),
`type`, `correlationId` and `payload` (JSON), and an optional fifth, `traceHeaders` (see
[Distributed trace](#distributed-trace)). Each service publishes to its own `<service>.out`
stream, naming what happened to it in its own vocabulary. Every service that reacts to those
events reads that stream with its own consumer group: each group gets every message, and inside a
group each message goes to one replica. This service doesn't know who reads what it publishes.

### Published to `snippets.out`

| Type | When | Payload |
|------|------|---------|
| `snippet-saved` | A snippet is created, or its content, language or version changes | `{snippetId, ownerId, language, version, content, contentKey, formattedKey, lintRevision, formatRevision}` |
| `snippet-deleted` | A snippet is deleted | `{snippetId, ownerId}` |
| `snippet-needs-lint` | The owner's lint rules or the parser changed | `{snippetId, ownerId, language, version, content, contentKey, revision}` |
| `snippet-needs-format` | The owner's format rules changed | `{snippetId, ownerId, language, version, content, contentKey, formattedKey, revision}` |
| `snippet-needs-tests` | The content, language or version changed, a test was added, changed or removed, or the parser changed, and the snippet has tests (US #16) | `{snippetId, ownerId, language, version, contentKey, revision, tests: [{testId, inputs, expectedOutputs}]}` |

The code goes by reference (claim check): `contentKey` and `formattedKey` are `{container, key}`
in the bucket. `contentKey` is where the original is (`{container: "snippets", key: "<id>"}`);
`formattedKey` is where the language service must write the formatted version of that format
revision (`<id>.formatted.<revision>`). This service owns the bucket and its keys: language
services use the keys they receive and never build one.

**Transition.** `content` is still sent, so a language service that doesn't read the keys yet keeps
working. It will be removed once the language services read by key.

Events are written to an outbox table in the same transaction as the change and relayed to Redis
afterwards: saving never depends on Redis, and an event is published at least once. Consumers must
deduplicate by `id`. With several replicas, each relay locks its batch (`FOR UPDATE SKIP LOCKED`),
so replicas publish different events; events from different batches can arrive out of order. A
language service reads every event but only acts on the ones whose
`language` is its own.

### Consumed from `printscript.out` and `permissions.out`

| Type | Published by | Effect | Payload |
|------|--------------|--------|---------|
| `lint-finished` | A language service | Stores compliance and violations | `{snippetId, revision, violations: [{rule, message, line, column}]}` |
| `format-finished` | A language service | Points the snippet to the formatted version and deletes the previous one | `{snippetId, revision, formattedKey}` (during the transition also `{snippetId, revision, content}`) |
| `lint-rules-changed` | A language service | Publishes `snippet-needs-lint` for each of the owner's snippets in that language | `{ownerId, language}` |
| `format-rules-changed` | A language service | Publishes `snippet-needs-format` for each of the owner's snippets in that language | `{ownerId, language}` |
| `parser-released` | A language service | Publishes `snippet-needs-lint` and `snippet-needs-format` for every snippet of the language: the version covers the whole library, formatter included | `{language, version}` |
| `tests-finished` | A language service | Stores the result of each test | `{snippetId, revision, results: [{testId, result: "success" \| "fail", outputs, error}]}` |
| `access-granted` | permissions | The user can read the snippet and its tests | `{snippetId, userId}` |

Any other type on those streams is acknowledged and ignored: they belong to other services, which
publish events this one doesn't react to.

Results must echo the `revision` they answer (`lintRevision` or `formatRevision` from
`snippet-saved`, or `revision` from a `snippet-needs-*`). A result for an older revision is
discarded, so a late answer for old content or old rules never overwrites a newer one.

### Automatic test runs (US #16)

Every change that can change a test's outcome starts a new test revision (`snippet.test_revision`)
and publishes `snippet-needs-tests` with every test of the snippet: a new content, language or
version, a test added, changed or removed, and `parser-released`. The `PUT` or `POST` answers
without waiting, and the tests show as `pending` in `GET /snippets/{id}/tests` until the
`tests-finished` of that revision arrives. A snippet without tests publishes nothing. Renaming or
changing the description doesn't run them.

Each test keeps its last result with the revision it answers, and only shows it while that revision
is the current one. A `tests-finished` for an older revision or a deleted snippet is discarded, and
so is the result of a test that no longer exists. The tests travel in the message (they are small);
the code goes by `contentKey`, without `content`.

`format-finished` must carry the `formattedKey` it received for that revision; any other key goes
to `snippets.dead`. If the revision is the current one, the snippet points to that key and the
previous formatted version is deleted. If it is older, or the snippet was deleted, the result is
discarded and that blob is deleted. A `format-finished` with `content` instead of `formattedKey`
(language services that don't write to the bucket yet) is stored under the key of its revision.

Example of a full flow:

```
snippets.out     snippet-saved {snippetId: s1, language: printscript, lintRevision: 1, formatRevision: 1,
                                contentKey: {container: snippets, key: s1},
                                formattedKey: {container: snippets, key: s1.formatted.1}, content: ...}
  printscript (group "printscript") reads s1, lints it, formats it and writes s1.formatted.1
printscript.out  lint-finished {snippetId: s1, revision: 1, violations: []}
  snippets (group "snippets")                                                        => COMPLIANT
printscript.out  format-finished {snippetId: s1, revision: 1, formattedKey: {container: snippets, key: s1.formatted.1}}
  snippets (group "snippets")                         => download?formatted=true serves s1.formatted.1
```

### Distributed trace

So that saving a snippet shows up in New Relic as one trace (the request here, the lint in the
language service, and the `lint-finished` consumed back here), each entry can carry `traceHeaders`:
a JSON object, as text, with the distributed tracing headers (`traceparent`, `tracestate`,
`newrelic`) of the transaction that published it. printscript-service does the same.

```
traceHeaders  {"traceparent":"00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01","tracestate":"...","newrelic":"..."}
```

- **Publishing.** The headers are taken in `OutboxEventPublisher.publish`, inside the transaction
  of the request or handler that causes the event, and stored in the outbox (`trace_headers`).
  `OutboxRelay` runs later on another thread, outside that transaction, and only copies them.
- **Consuming.** Each message is processed in a New Relic transaction of its own, named
  `Message/<type>`, that accepts the entry's headers before dispatching. The agent does not
  instrument `@Scheduled`, so the poll itself has no transaction.
- **Optional both ways.** Without an agent (tests, local runs, `NEW_RELIC_AGENT_ENABLED=false`)
  no headers are written. An entry without `traceHeaders`, or with something that isn't a JSON
  object, is processed as before, in a new trace.

`events.TracePropagation` is the port; `observability.NewRelicTracePropagation` implements it with
`newrelic-api`.

### Failures

- Each message is acknowledged only after it was handled. One that fails stays pending and is
  retried after `events.retry-after` (30 s); after `events.max-deliveries` (5) attempts it is copied
  to `snippets.dead` with `error` and `sourceStream` fields and acknowledged, so it never blocks
  the rest.
- A message with an invalid payload goes to `snippets.dead` right away.
- Each message id is processed once (`processed_message` table).
- When rules change, a snippet whose content is missing from the bucket is skipped and the rest
  are processed (US #12, #15). If the bucket is down, the whole message is retried later.

### Retention

Every hour `events.EventRetention` trims dead-letter entries older than `EVENTS_RETENTION`
(7 days), using `XTRIM MINID`.

Outbound history is retained by default: permissions reconstructs snippet ownership from
`snippets.out`. Enable `EVENTS_TRIM_OUTBOUND=true` only after a snapshot or resync mechanism exists
for every consumer. An established consumer can also lose events if its outage exceeds retention.

Deduplication ids are retained by default because this service cannot infer how long other
producers allow replay. Set `EVENTS_PROCESSED_ID_RETENTION` only after agreeing on a maximum replay
window with every inbound producer, including dead-letter replay. Internal requests are retained
until a separate policy can safely account for pending work.

## Bucket

The service only knows `storage.ObjectStorage` (`put`, `get`, `delete`). `AssetServiceObjectStorage`
implements it with the course's asset service (`/v1/asset/{container}/{key}`). The original is
stored under the snippet id, without a version. Each format request has its own key,
`<id>.formatted.<formatRevision>`, and the snippet stores which one is current (`formatted_key`), so
a late result for an older revision never overwrites a newer one. Deleting a snippet deletes the
original and the current formatted version; a formatted version still being produced is deleted
when its result arrives.
`InMemoryObjectStorage` (`STORAGE_TYPE=in-memory`) is only for tests.

## Not done yet

- The length of the streams and the lag of the consumers are not measured yet (#16).
- Events still carry `content` and re-emitting `snippet-needs-*` still downloads each snippet's code,
  until the language services read by key (claim check transition).
