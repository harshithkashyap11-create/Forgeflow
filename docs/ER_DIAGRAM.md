# Relational design

The commercial and material relationships connect product revisions to immutable order specifications, purchase deliveries and physical stock.

```mermaid
erDiagram
    accTitle: Commercial and purchasing records
    accDescr: Product revisions define component and operation requirements. Orders retain a revision and have quotation history. Purchase lines use supplier specifications and produce stock.
    PRODUCTS ||--|{ PRODUCT_REVISIONS : versions
    PRODUCT_REVISIONS ||--|{ PRODUCT_COMPONENTS : specifies
    PRODUCT_REVISIONS ||--|{ PRODUCT_OPERATIONS : routes
    PRODUCT_OPERATIONS ||--o{ PRODUCT_ROUTE_EDGES : requires
    PRODUCT_OPERATIONS ||--o{ PRODUCT_ROUTE_EDGES : precedes
    PRODUCT_REVISIONS ||--o{ PRODUCT_ORDER_SPECS : captures
    FACTORY_ORDERS ||--o| PRODUCT_ORDER_SPECS : specifies
    PRODUCT_ORDER_SPECS ||--o{ PRODUCT_QUOTATIONS : quotes
    PRODUCT_ORDER_SPECS o|..o{ PURCHASE_ORDERS : motivates
    SUPPLIERS ||--o{ SUPPLIER_SPECS : supplies
    SUPPLIERS ||--o{ PURCHASE_ORDERS : receives
    PURCHASE_ORDERS ||--|{ PURCHASE_LINES : comprises
    SUPPLIER_SPECS ||--o{ PURCHASE_LINES : qualifies
    PURCHASE_LINES ||--o{ PURCHASE_RECEIPTS : receives
    STOCK_UNITS o|..o{ PURCHASE_RECEIPTS : identifies_first
    STOCK_UNITS o|..o{ STOCK_UNITS : yields
    STOCK_UNITS ||--o{ STOCK_MOVEMENTS : traces
```

The production and revenue relationships trace measured cuts, accepted quantities and settlement.

```mermaid
erDiagram
    accTitle: Production through payment
    accDescr: A selection review publishes a routed batch. Physical bars and measured cuts support assignments. Orders have inspections, shipments and invoices, and payments can be allocated across invoices.
    ORDER_SELECTION_REVIEWS ||--o| ROUTED_BATCHES : approves
    ROUTED_BATCHES ||--|{ ROUTED_BATCH_ORDERS : groups
    PRODUCT_ORDER_SPECS ||--o| ROUTED_BATCH_ORDERS : plans
    ROUTED_BATCHES ||--|{ ROUTED_BATCH_BARS : reserves
    STOCK_UNITS ||--o{ ROUTED_BATCH_BARS : reserves
    ROUTED_BATCH_BARS ||--|{ ROUTED_BATCH_CUTS : assigns
    ROUTED_BATCH_ORDERS ||--|{ ROUTED_BATCH_CUTS : requires
    ROUTED_BATCH_BARS ||--o| ROUTED_BAR_MEASUREMENTS : measures
    ROUTED_BAR_MEASUREMENTS ||--|{ ROUTED_MEASURED_CUTS : records
    ROUTED_BATCH_CUTS ||--o| ROUTED_MEASURED_CUTS : verifies
    ROUTED_BATCH_ORDERS ||--|{ ROUTED_JOBS : schedules
    WORK_ORDERS ||--o| ROUTED_JOBS : identifies
    WORK_ORDERS ||--o{ ASSIGNMENTS : allocates
    EMPLOYEES ||--o{ ASSIGNMENTS : performs
    MACHINES ||--o{ ASSIGNMENTS : runs
    MACHINES ||--o{ MACHINE_ADDITIONAL_SKILLS : supports
    FACTORY_SKILLS ||--o{ MACHINE_ADDITIONAL_SKILLS : classifies
    ASSIGNMENTS ||--o| PRODUCTION_RUNS : times
    FACTORY_ORDERS ||--o{ QUALITY_INSPECTIONS : inspects
    FACTORY_ORDERS ||--o{ SHIPMENTS : fulfils
    FACTORY_ORDERS ||--o{ INVOICES : bills
    INVOICES ||--|| INVOICE_LINES : prices
    INVOICES ||--o{ INVOICE_PAYMENT_ALLOCATIONS : receives
    ORDER_FINANCIAL_RECORDS ||--o{ INVOICE_PAYMENT_ALLOCATIONS : allocates
```

The migrations are authoritative for keys, checks and optional legacy records. Procurement receives many physical units for one line. The optional first-stock reference identifies the first accepted unit. Purchase receipt operations that reject all units have no stock reference. Each current invoice has one order line because the sales model has one product per customer order.

## Functional dependencies and normalisation

| Dependency | Design result |
| --- | --- |
| `(product_code, revision) → label, publication time, actor` | Product metadata is stored once per revision. A component is identified by `(revision_id, component_code)`, avoiding fields such as `component_1` and `component_2`. |
| `(revision_id, operation_code, predecessor_code) → dependency edge` | Predecessors have a separate relation. A route can reference a step several times without repeating duration or skill. The application rejects cycles before publishing. |
| `supplier_spec_id → supplier, material, grade, profile, length, catalog price` | A purchase line references the specification and captures the transaction price. The supplier address and material description stay outside receipt rows. |
| `(batch_id, stock_id, order_id, component_code) → cut length, pieces` | Shared physical stock can serve several orders. Each order's cut quantity and allocation remains traceable. |
| `(invoice_id, payment_id) → allocated amount` | One payment can be allocated across invoices. Payments keep their independent accounting dates and audit references. |

Stored rate revisions, order quantity prices, and recorded purchase costs are transaction snapshots. Proposal result JSON is an archival response with a relational key and version. Live units, assignments, invoices and allocations retain relational records and constraints.
