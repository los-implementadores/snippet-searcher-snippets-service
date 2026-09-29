# Snippet Searcher - Snippets service

Snippets service for Snippet Searcher. It owns snippet metadata, source code (stored in a bucket)
and test cases. It relies on other services, each in its own repository:

| Dependency  | Repository                   | What it does                                       | Port in this repo                  |
|-------------|------------------------------|----------------------------------------------------|------------------------------------|
| OAuth (Auth0) | external                   | Authenticates users; issues the JWT                | Spring resource server             |
| Permissions | separate repo                | Who collaborates on which snippet (sharing)        | `permission.PermissionClient`      |
| Language    | one repo per language (PrintScript today) | Validate, lint and format code        | `language.LanguageClient`          |
| Bucket      | implementation provided by the course | Stores the snippet source             | `storage.ObjectStorage`            |

```
            Web UI --(Bearer JWT from Auth0)--> snippets
                                                   |-- Postgres (metadata, lint results, tests)
                                                   |-- ObjectStorage (source code, key = snippet id)
                                                   |-- permissions service (HTTP, same JWT)
                                                   `-- language service per language (HTTP, same JWT)
```

## Stack

Java 17, Spring Boot 3.5, Gradle (Kotlin DSL), Postgres + Flyway, JUnit 5.
Same quality gates as PrintScript: Spotless (google-java-format), Checkstyle, PMD.

```bash
./gradlew build            # compile + spotless + checkstyle + pmd + tests
./gradlew spotlessApply    # format
./gradlew installGitHooks  # pre-commit / pre-push hooks
```

Run locally:

```bash
docker compose up -d snippets-db
AUTH_ISSUER_URI=https://<tenant>.auth0.com/ AUTH_AUDIENCE=<api-audience> ./gradlew bootRun
```

| Variable                   | Default                                   |
|----------------------------|-------------------------------------------|
| `AUTH_ISSUER_URI`          | required                                  |
| `AUTH_AUDIENCE`            | required                                  |
| `DB_URL` / `DB_USER` / `DB_PASSWORD` | `jdbc:postgresql://localhost:5432/snippets`, `snippets`, `snippets` |
| `PERMISSIONS_SERVICE_URL`  | `http://localhost:8081`                   |
| `PRINTSCRIPT_SERVICE_URL`  | `http://localhost:8082`                   |
| `STORAGE_TYPE`             | `in-memory`                               |
| `STORAGE_CONTAINER`        | `snippets`                                |

## Authentication and authorization

- Every endpoint except `/actuator/health` requires `Authorization: Bearer <jwt>`.
- The user id is the token `sub` claim.
- The token is forwarded as-is to permissions and language services.
- **Owner**: stored on the snippet (`owner_id`). Full access.
- **Collaborator**: any user the permissions service grants `READ` to. Can read the snippet and
  its tests; cannot modify, delete or share them.
- A snippet the caller cannot read answers `404` (existence is not leaked). A visible snippet the
  caller cannot modify answers `403`.

## API

| Method | Path                                   | User story | Notes |
|--------|----------------------------------------|-----------|-------|
| POST   | `/snippets` (JSON)                     | #3 | `{name, description, language, version, content}` |
| POST   | `/snippets` (multipart)                | #1 | fields `name, description, language, version` + part `file` |
| PUT    | `/snippets/{id}` (JSON)                | #4 | partial: only fields sent change |
| PUT    | `/snippets/{id}` (multipart)           | #2 | partial: `file` and any metadata field |
| GET    | `/snippets`                            | #5 | `relation=OWNED\|SHARED\|ALL`, `name` (contains), `language`, `compliance`, `page`, `size`, `sort=name,asc` (sortable: name, language, version, compliance, createdAt, updatedAt) |
| GET    | `/snippets/{id}`                       | #6 | includes content and failing lint rules |
| DELETE | `/snippets/{id}`                       | - | owner only; deletes tests, content and grants |
| POST   | `/snippets/{id}/shares`                | #7 | `{userId}`; owner only |
| GET    | `/snippets/{id}/download?formatted=`   | #13 | original or formatted file |
| GET    | `/snippets/{id}/tests`                 | #8 | owner and collaborators |
| POST   | `/snippets/{id}/tests`                 | #8 | `{name, inputs[], expectedOutputs[]}`; owner only |
| PUT    | `/snippets/{id}/tests/{testId}`        | #8 | owner only |
| DELETE | `/snippets/{id}/tests/{testId}`        | #8 | owner only |
| GET    | `/languages`                           | - | supported languages and versions |

Errors use RFC 7807 (`application/problem+json`). An invalid snippet answers `422` with every
broken rule:

```json
{
  "status": 422,
  "detail": "The snippet breaks 1 language rule(s)",
  "violations": [{ "rule": "missing-semicolon", "message": "Expected ';'", "line": 1, "column": 17 }]
}
```

Creating or updating a snippet: the language service validates it (blocking). Then it is linted
and the result stored as `compliance` (`COMPLIANT`, `NOT_COMPLIANT`, `PENDING`). Lint never blocks
a save: if the language service is down while linting, compliance stays `PENDING`.

## Contracts other services must implement

### Permissions service

```
POST   /permissions                                     body {resourceId: uuid, userId, permission: "READ"}
GET    /permissions/check?resourceId=&userId=&permission=  -> {allowed: boolean}
GET    /permissions/resources?userId=&permission=          -> [uuid]
DELETE /permissions/resources/{resourceId}                  (remove every grant on the snippet)
```

`POST` must be idempotent (sharing twice is fine). The user search for the share dialog (US #7,
filter while typing) belongs to the permissions service or to Auth0, not here.

### Language service (one per language)

```
POST /validate  {content, version}          -> {violations: [{rule, message, line, column}]}   (empty = valid)
POST /lint      {content, version, ownerId} -> {violations: [{rule, message, line, column}]}
POST /format    {content, version, ownerId} -> {content}
```

`ownerId` lets the language service apply the owner's lint / format rules (US #11 and #14).
To add a language, deploy a service with this contract and register it:

```yaml
languages:
  providers:
    printscript:
      url: ${PRINTSCRIPT_SERVICE_URL}
      extension: ps
      versions: ["1.0", "1.1"]
```

## Bucket adapter

The service only knows `storage.ObjectStorage`:

```java
public interface ObjectStorage {
  void put(String container, String key, byte[] content);   // overwrite if it exists
  Optional<byte[]> get(String container, String key);
  void delete(String container, String key);                // no-op if missing
}
```

Until the real bucket exists, `InMemoryObjectStorage` is active (`storage.type=in-memory`). To plug
in the course bucket, write an adapter that wraps it, activated by its own `storage.type`:

```java
@Component
@ConditionalOnProperty(name = "storage.type", havingValue = "bucket")
public class BucketObjectStorage implements ObjectStorage {
  private final TheirBucketClient bucket;
  // translate put/get/delete to their API; wrap their errors in DownstreamServiceException
}
```

and run with `STORAGE_TYPE=bucket`.

## Not done yet

- US #9, #10, #12, #15 are covered later in the course (test runs, interactive execution, async
  formatting / linting over all snippets).
- US #16 (run tests on every update) needs a test runner in the language service.
- Re-validating every snippet when a new parser version is released.
