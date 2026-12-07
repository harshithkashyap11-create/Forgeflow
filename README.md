# ForgeFlow

One factory. One connected workspace.

ForgeFlow is a manufacturing operations prototype for a single metal fabrication shop. This release implements the specification’s first two workflows. The full order-to-profit roadmap is in [ROADMAP.md](ROADMAP.md).

- **Assignments.** Managers and supervisors can check availability and confirm work orders. The database serialises competing commitments for employees and machines. A conflict can include the next available slot on the same shift.
- **Factory setup.** Managers can create and edit employees and machines. Changes that would invalidate an active assignment are rejected under the planning lock. Departments, skills and shifts are currently fields rather than independent managed records.
- **Cutting planner.** Combine demand from compatible orders and generate a bar-by-bar plan. The plan accounts for saw kerf per cut and reports finished-piece utilisation and unused length.

## Run the local demo

Install a full JDK 21 or newer and Node.js 22.12 or newer. Set `JAVA_HOME` to a JDK that supports `javac --release 21` if your system Java is a runtime-only installation. The Maven wrapper downloads Maven on its first run.

From the project root:

```sh
npm --prefix frontend ci
npm --prefix frontend run build
cd backend
./mvnw spring-boot:run
```

Open [http://127.0.0.1:8080](http://127.0.0.1:8080). The default profile seeds an in-memory H2 database in Oracle compatibility mode. Restarting the server restores the fictional factory data. For frontend development, keep the backend running and start `npm --prefix frontend run dev` from the root. Vite proxies API requests to port 8080.

Use **Open demo as manager** or sign in with `manager` or `supervisor` and the shared demo password `forgeflow-demo`. The demo `worker` account signs in with the same password and has no planning permissions.

1. In Assignments, check the default request for Ravi from 11:00 to 13:00. It overlaps the seeded 10:00 to 12:00 booking. Apply the suggested 12:00 to 14:00 slot and confirm.
2. In Cutting planner, generate the default plan. The inputs are six pieces, 6,000 mm stocks and 3 mm of kerf per cut. The plan uses three bars with 94 mm remaining on each.

## Run with Oracle Database

Apply [prototype_schema.sql](database/prototype_schema.sql), [workforce_migration.sql](database/workforce_migration.sql), [account_migration.sql](database/account_migration.sql), and then [prototype_seed.sql](database/prototype_seed.sql) in an empty application schema. The seed script adds fictional demo records. Schema setup requires tablespace quota and privileges to connect and create tables and sequences for identity columns. Ask the database administrator for an application account with those permissions for installation.

Set these environment variables before starting the same backend command:

| Variable | Setting |
| --- | --- |
| `SPRING_PROFILES_ACTIVE` | `oracle` |
| `FORGEFLOW_DB_URL` | JDBC thin URL such as `jdbc:oracle:thin:@//127.0.0.1:1521/FREEPDB1` |
| `FORGEFLOW_DB_USER` | Application schema username |
| `FORGEFLOW_DB_PASSWORD` | Application schema password |

The Oracle profile uses externally configured database credentials and preserves confirmed assignments. The account migration creates an empty account table; account provisioning and a safe bootstrap workflow are not yet implemented, so Oracle sign-in is not yet ready for use. The prototype binds to loopback by default. The public demo credentials are for the local H2 profile. See [architecture and limits](docs/ARCHITECTURE.md) for authentication and deployment boundaries.

## Check the code

```sh
(cd backend && ./mvnw test)
npm --prefix frontend run build
```

Backend tests cover interval boundaries, machine and employee conflicts, simultaneous confirmations, transaction rollback, access control, and cutting-plan validation. The cutting engine is plain Java and uses a greedy heuristic.

The Oracle-backed prototype was checked with Oracle AI Database 26ai Free. Two simultaneous overlapping confirmations returned one HTTP 201 and one HTTP 409. The database recorded one assignment and one audit event for the competing requests.

- [Proposed permission matrix](docs/PERMISSION_MATRIX.md) (not yet fully implemented)
- [Prototype requirements](docs/REQUIREMENTS.md)
- [Architecture and database design](docs/ARCHITECTURE.md)
- [Assignment conflict policy](docs/ASSIGNMENT_CONFLICT_POLICY.md)
- [Cutting algorithm](docs/algorithms/CUTTING.md)
- [Syllabus mapping](SYLLABUS_MAP.md)
