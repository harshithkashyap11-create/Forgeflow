# ForgeFlow

ForgeFlow connects enquiries, quotations, material, cutting, production and dispatch for one fictional fabrication factory. The factory journey uses traceable stock, a shared planning lock and employee accounts. The original assignment and cutting workspaces remain available for focused demonstrations.

## Run on this machine

Use a full JDK 21 or newer and Node.js 22.12 or newer. Set `JAVA_HOME` to the installed JDK if the system Java is runtime-only.

```sh
npm --prefix frontend ci
npm --prefix frontend run build
(cd backend && ./mvnw spring-boot:run)
```

Open [ForgeFlow](http://127.0.0.1:8080). The default demo uses H2 in Oracle compatibility mode and resets when the server restarts. Sign in as `manager`, `supervisor`, `worker`, `sales`, `inventory`, `dispatch` or `executive`. Each fictional account uses `forgeflow-demo`. Start with **Factory journey**. Follow the [faculty walkthrough](docs/DEMO.md) for a complete run with multiple roles.

The persistent deployment uses Oracle. See [database setup and upgrades](docs/DATABASE.md) for the version scripts, credentials and first manager setup. A persistent non-demo factory needs real employees and privately provisioned accounts.

## Verify

```sh
(cd backend && ./mvnw test)
npm --prefix frontend run build
```

- [Roadmap and limits](ROADMAP.md)
- [Architecture and lock ordering](docs/ARCHITECTURE.md)
- [Permissions](docs/PERMISSION_MATRIX.md)
- [Conflict policy](docs/ASSIGNMENT_CONFLICT_POLICY.md)
- [Algorithms and reproducible comparison](docs/algorithms/CUTTING.md)
- [Syllabus mapping](SYLLABUS_MAP.md)

The cutting planner compares bounded exact search with two heuristics. Production offers temporary, versioned schedule and disruption-repair previews with explicit publication. Scenario comparisons are informational. See [scheduling notes](docs/algorithms/SCHEDULING.md) and [cutting notes](docs/algorithms/CUTTING.md) for assumptions and limits.
