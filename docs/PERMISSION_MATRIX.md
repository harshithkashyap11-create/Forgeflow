# Permissions

The server derives employee identity and department from the enabled database account. An account with the Manager role needs explicit factory authority for factory setup or global commercial operations. A supervisor or department manager can plan only inside Cutting. A factory manager can operate that same manufacturing workspace. Executives have factory-wide reporting and quote approval.

| Action | Worker | Supervisor or department manager | Factory manager | Executive |
| --- | --- | --- | --- | --- |
| See and execute assigned production | Own | Own | Own | Own if assigned |
| View and schedule Cutting jobs, publish plans and manage disruptions | — | Cutting | Yes | Read plans |
| Reassign an unstarted Cutting job | — | Cutting | Yes | — |
| Record an explicit priority override that still passes scheduling checks | — | — | Yes | — |
| Inspect completed production | — | Cutting | Yes | — |
| Add or edit employees/machines, add catalog entries, provision or disable ordinary accounts | — | — | Yes | — |
| Create enquiries and record quotes | Sales | Sales | Yes | Read only |
| Approve a quote | — | — | Yes | Yes |
| Record or reverse payments and order expenses | — | — | Yes | Read only |
| Return an available original stock unit to supplier | Inventory | Inventory | Yes | Read only |
| Receive material | Inventory | Inventory | Yes | Read only |
| Generate, approve or cancel a cutting plan | — | Cutting | Yes | Read only |
| Dispatch an accepted order | Dispatch | Dispatch | Yes | Read only |
| See cost summaries and factory audit history | — | — | Yes | Yes |
| Compare a read-only stock scenario | — | Cutting | Yes | Yes |

Cutting can see order production details and compatible shared stock without commercial prices. Dispatch can see customer and quality status for shipping. Cross-department machine conflicts expose only resource unavailability and the next free time when available. The first manager is bootstrapped by an Oracle schema operator. Ordinary account administration cannot grant factory authority or disable that manager.

Schedule previews and publication, and repair previews and approval, require Cutting supervisor/department-manager authority or factory-manager authority. The server rechecks authority at publication. The read-only scheduling scenario is also available to executives. Neither a repair nor a priority override bypasses skill, shift, disruption or overlap validation. Existing manual overrides remain factory-manager only.
## Browser sessions

The browser signs in through Spring Security and keeps the server-issued session cookie. The cookie is HttpOnly and SameSite Strict. The Oracle profile marks it Secure by default. Login, logout and other writes require a CSRF token. Sessions expire after 30 minutes of inactivity by default and after eight hours even with activity. Logging out invalidates the server-side session. Disabling an account advances its session generation, so re-enabling the account requires a new sign-in.

For cookie-based clients, read the CSRF token at `GET /api/v1/session/csrf`, submit `username` and `password` as form data to `POST /api/v1/session/login`, then read the new token at `GET /api/v1/session`. Use `X-CSRF-TOKEN` for writes and `POST /api/v1/session/logout` to terminate the session. Existing HTTP Basic API clients continue to authenticate each request with account credentials. Account disabling applies to both paths.

## Departmental responsibilities

Factory administrators can grant multiple compatible responsibilities to an ordinary account. Finance clerks can record and review payments and expenses. Finance managers can also reverse them. Quality inspectors can record shop-floor inspections without access to prices or payment records. A Sales manager can approve quotes up to the currently configured limit. Factory management and executives retain their existing approval authority. Moving an employee outside the department removes effective access granted by that department. Changing responsibilities revokes existing browser sessions and records the old and new grants in the audit trail.

| Responsibility or role | Product workflow access |
| --- | --- |
| Factory manager | Publish product revisions and selected routed work, configure criteria and rates and manage factory records |
| Sales or Sales approver | Record product enquiries and quotes. Grant and quote limit determine approval authority |
| Procurement | Maintain suppliers and purchasing. Procurement manager or factory manager approves requests |
| Inventory | Record inspected receipts and control physical stock |
| Quality or authorised Cutting supervisor | Record inspection and rework dispositions. Commercial ledgers remain restricted |
| Dispatch | Reserve accepted stock, release or cancel a reservation and record delivery |
| Finance | Issue invoices and record or allocate payments. Reversal requires management authority |
| Executive | Review period results and saved scenarios |

## Faculty API checks

| Boundary | Allowed witness | Denied witness |
| --- | --- | --- |
| Factory setup | Factory manager creates an inspection criterion | Cutting supervisor cannot create the criterion |
| Sales and planning | Sales writes product enquiries and quotes. Factory manager approves and publishes the feasible order review | Sales cannot publish the reviewed plan or assign Cutting work |
| Procurement and Inventory | Procurement clerk creates a supplier. Inventory receives stock and can read purchase details | Inventory cannot create a supplier. Procurement clerk cannot receive stock. Sales cannot read the procurement workspace |
| Production | Assigned worker reads instructions and executes routed work. Cutting supervisor can read Cutting instructions | Sales cannot read instructions or start another employee's job. A Cutting supervisor cannot record a Sales employee disruption |
| Quality and Dispatch | Quality inspector records dispositions. Dispatch reserves accepted units | Dispatch cannot inspect. Quality cannot reserve shipments or read the finance ledger. A shipment identifier is scoped to the order in the URL |
| Finance and Executive | Finance clerk records and reads an expense. Executive reads the period report | A clerk cannot reverse a transaction. Executive cannot post one. A worker cannot read order cost |
| Accounts and sessions | Factory manager grants responsibilities to an ordinary account in the matching department | Sales cannot self-grant. The protected manager is ineligible for responsibility changes. Disabling an account rejects cached browser sessions and new Basic authentication |

`FacultyPermissionMatrixTest` checks denied API operations against the planning version, audit and notification rows, account grants and session generation, targeted business tables and relevant record states. `ProductCatalogueTest`, `BrowserSessionTest`, `SpecialistPermissionTest` and the faculty browser replay cover earlier and complementary cases.
