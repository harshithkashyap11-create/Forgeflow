# ForgeFlow

ForgeFlow is a single-factory manufacturing operations application for cut-to-length fabrication. A Spring Boot monolith serves a React workspace and uses Oracle for persistent data. The local demo uses a disposable, in-memory H2 database seeded with fictional data.

The [faculty acceptance checklist](docs/COMPLETION_CHECKLIST.md) tracks supported workflows and outstanding requirements.

## Run the fictional demo

Use JDK 21, Node.js 22.12 or newer in the Node 22 line, and npm. The Maven wrapper downloads Maven on its first run. From the project root:

```sh
(cd frontend && npm ci && npm run build)
(cd backend && ./mvnw -B package)
java -jar backend/target/forgeflow-0.1.0-SNAPSHOT.jar --spring.profiles.active=demo
```

Open `http://127.0.0.1:8080/` and choose **Open demo as manager**. The [demo guide](docs/DEMO.md) lists the fictional accounts and covers sales, stock, cutting, shop-floor work, quality, dispatch and operational reporting. Restarting the demo discards all changes.

```sh
curl -fsS http://127.0.0.1:8080/api/v1/health
(cd backend && ./mvnw -B test)
```

The default test run uses H2 and skips Oracle-only tests. The [Oracle verification guide](docs/ORACLE_VERIFICATION.md) gives commands for disposable Oracle schemas and independent-transaction tests. Playwright CLI can replay the browser interruption check in a fresh Chromium session using `frontend/verification/receipt-reload.js`.

## Use Oracle for persistent data

Follow the [database guide](docs/DATABASE.md) for schema creation, upgrades, configuration and first-manager bootstrap. Set the `oracle` profile and database connection variables before startup. Keep the production database, disposable test schemas and fictional demo separate. Do not run the demo seed on operational data.

The packaged app listens on loopback by default. The Oracle profile defaults to a secure browser session cookie. Serve that workspace over HTTPS through a trusted reverse proxy and set the HTTP bind address and port for the deployment environment. Keep Oracle credentials outside the repository.

The [architecture](docs/ARCHITECTURE.md), [permission matrix](docs/PERMISSION_MATRIX.md) [algorithm notes](docs/algorithms/) and [API guide](docs/API_GUIDE.md) describe the current model and its limits.

[Deployment and recovery](docs/OPERATIONS.md) · [ER diagram](docs/ER_DIAGRAM.md) · [Benchmark report](docs/BENCHMARK_REPORT.md) · [Syllabus mapping](SYLLABUS_MAP.md)
