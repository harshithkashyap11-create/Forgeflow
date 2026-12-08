package com.forgeflow.factory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.forgeflow.factory.FactoryStore.*;

@Service
class ProductEnquiries {
    record Request(String customer, int quantity, long productRevision, LocalDate deliveryDate) {}
    record Hypothetical(long productRevision, int quantity, LocalDate deliveryDate, BigDecimal price, BigDecimal otherDirectCost) {}
    record QuoteRequest(BigDecimal price, BigDecimal otherDirectCost, LocalDate validUntil) {}
    record Requirement(String code, String material, String grade, String profile, int lengthMm, long quantity) {}
    record Detail(long id, String customer, int quantity, long productRevision, String productName, LocalDate deliveryDate,
                  List<Requirement> components, List<ProductCatalogue.Operation> operations, List<QuoteView> quotations, List<String> feasibilityWarnings) {}
    record QuoteView(int version, String status, LocalDate validUntil, BigDecimal price, BigDecimal materialCost, BigDecimal labourCost,
                     BigDecimal machineCost, BigDecimal otherDirectCost, BigDecimal totalCost, long planningVersion) {}
    private record Spec(long revision, LocalDate delivery) {}
    private record Estimate(BigDecimal material, BigDecimal labour, BigDecimal machine) {}
    private record Rates(BigDecimal labour, BigDecimal machine) {}

    private final FactoryStore store;
    private final ProductCatalogue products;

    ProductEnquiries(FactoryStore store, ProductCatalogue products) {
        this.store = store;
        this.products = products;
    }

    @Transactional
    public Detail create(String username, Request input) {
        String customer = text(input.customer(), 100, "a customer name");
        if (input.quantity() < 1 || input.quantity() > 2000 || input.deliveryDate() == null ||
            input.deliveryDate().isBefore(today()) || input.deliveryDate().getYear() > 9999)
            throw new IllegalArgumentException("Enter 1–2000 products and a current or future delivery date.");
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.operations("Sales"));
        store.profile.requireOpenForNewWork();
        var product = products.revision(input.productRevision());
        requireSupportedRoute(product.operations());
        var representative = product.components().getFirst();
        long id = store.nextOrder();
        store.jdbc.update("""
            INSERT INTO factory_orders (id,customer,material,length_mm,quantity,status) VALUES (?,?,?,?,?,'ENQUIRY')
            """, id, customer, representative.material(), representative.lengthMm(), input.quantity());
        store.jdbc.update("INSERT INTO product_order_specs (order_id,revision_id,delivery_date) VALUES (?,?,?)",
            id, product.id(), input.deliveryDate());
        store.audit(username, "PRODUCT_ENQUIRY_CREATED", "Order " + id, product.code() + " revision " + product.revision());
        store.lock.incrementVersion();
        return detail(id);
    }

    Detail view(String username, long orderId) {
        var actor = store.access.actor(username);
        actor.require(actor.operations("Sales") || actor.financeView());
        return detail(orderId);
    }

    @Transactional
    public QuoteView quote(String username, long id, QuoteRequest input) {
        BigDecimal price = money(input.price()), other = money(input.otherDirectCost());
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(actor.operations("Sales"));
        store.requireOpenOrder(id);
        var details = detail(id);
        if (input.validUntil() == null || input.validUntil().isBefore(today()) || input.validUntil().isAfter(details.deliveryDate()))
            throw new IllegalArgumentException("Quote validity must run from today through the requested delivery date.");
        QuoteView prior = details.quotations().stream().findFirst().orElse(null);
        if (prior != null) state(List.of("DRAFT","APPROVED","REJECTED").contains(prior.status()),
            "Accepted, cancelled or confirmed quotations cannot be amended.");
        var product = products.revision(details.productRevision());
        requireSupportedRoute(product.operations());
        var revision = store.profile.currentRevision();
        var estimate = estimate(product, details.quantity(), revision);
        BigDecimal material = estimate.material(), labour = estimate.labour(), machine = estimate.machine();
        money(material.add(labour).add(machine).add(other));
        int version = prior == null ? 1 : prior.version() + 1;
        if (prior != null && !prior.status().equals("REJECTED"))
            store.jdbc.update("UPDATE product_quotations SET status='SUPERSEDED' WHERE order_id=? AND quote_version=?", id, prior.version());
        store.jdbc.update("""
            INSERT INTO product_quotations (order_id,quote_version,status,valid_until,price,material_cost,labour_cost,machine_cost,
                other_cost,rate_revision,planning_version,created_epoch,actor)
            VALUES (?,?,'DRAFT',?,?,?,?,?,?,?,?,?,?)
            """, id, version, input.validUntil(), price, material, labour, machine, other, revision, store.lock.version(),
                store.nowInstant().getEpochSecond(), username);
        store.jdbc.update("UPDATE factory_orders SET status='QUOTED',selling_price=?,quoted_cost=? WHERE id=?",
            price, material.add(labour).add(machine).add(other), id);
        store.audit(username, "PRODUCT_QUOTE_CREATED", "Order " + id, "Quote version " + version);
        store.lock.incrementVersion();
        return quotations(id).getFirst();
    }

    @Transactional
    public QuoteView transition(String username, long id, int version, String action) {
        store.lock.lockFactory();
        var actor = store.access.actor(username);
        actor.require(action.equals("approve") ? actor.salesApproval() : actor.operations("Sales"));
        store.requireOpenOrder(id);
        var quote = one(quotations(id), "Product quotation");
        state(quote.version() == version, "This quotation was superseded. Reload the current version.");
        if (List.of("approve", "accept").contains(action)) requireSupportedRoute(detail(id).operations());
        String next = switch (action) {
            case "approve" -> {
                state(quote.status().equals("DRAFT"), "Only the current draft can be approved.");
                var limit = store.profile.operatingContext().salesApprovalLimit();
                state(actor.manager() || actor.executive() || (limit.signum() > 0 && quote.price().compareTo(limit) <= 0),
                    "This quotation requires factory management approval.");
                yield "APPROVED";
            }
            case "accept" -> {
                state(quote.status().equals("APPROVED"), "Approve this quotation before recording customer acceptance.");
                yield "ACCEPTED";
            }
            case "reject" -> {
                state(List.of("DRAFT","APPROVED").contains(quote.status()), "Only an open quotation can be rejected.");
                yield "REJECTED";
            }
            case "cancel" -> {
                state(List.of("DRAFT","APPROVED","ACCEPTED").contains(quote.status()), "Only an active quotation can be cancelled.");
                yield "CANCELLED";
            }
            default -> throw new IllegalArgumentException("Choose a valid product quotation action.");
        };
        if (action.equals("approve") || action.equals("accept")) {
            state(!quote.validUntil().isBefore(today()), "The quotation expired. Issue an updated quotation.");
        }
        store.jdbc.update("UPDATE product_quotations SET status=? WHERE order_id=? AND quote_version=?", next, id, version);
        store.audit(username, "PRODUCT_QUOTE_" + next, "Order " + id, "Quote version " + version);
        store.lock.incrementVersion();
        return quotations(id).getFirst();
    }

    boolean isProductOrder(long id) {
        return store.jdbc.queryForObject("SELECT COUNT(*) FROM product_order_specs WHERE order_id=?", Integer.class, id) == 1;
    }

    Detail detail(long id) {
        var order = store.order(id);
        var spec = one(store.jdbc.query("SELECT revision_id,delivery_date FROM product_order_specs WHERE order_id=?",
            (r, n) -> new Spec(r.getLong(1), r.getDate(2).toLocalDate()), id), "Product enquiry");
        var product = products.revision(spec.revision());
        var requirements = product.components().stream().map(part -> new Requirement(part.code(), part.material(),
            part.grade(), part.profile(), part.lengthMm(), part.quantity() * (long) order.quantity())).toList();
        return new Detail(id, order.customer(), order.quantity(), spec.revision(), product.name(), spec.delivery(),
            requirements, product.operations(), quotations(id), warnings(requirements, product.operations()));
    }

    private void requireSupportedRoute(List<ProductCatalogue.Operation> operations) {
        String problem = RoutedOperationDependencies.problem(operations);
        state(problem == null, problem + " Use a corrected product revision.");
    }

    private List<String> warnings(List<Requirement> requirements, List<ProductCatalogue.Operation> steps) {
        Map<String, Long> required = new TreeMap<>();
        for (var part : requirements) required.merge(part.material(), part.quantity() * part.lengthMm(), Long::sum);
        var warnings = new ArrayList<String>();
        String routeProblem = RoutedOperationDependencies.problem(steps);
        if (routeProblem != null) warnings.add(routeProblem + " Use a corrected product revision.");
        for (var entry : required.entrySet()) {
            long available = store.available(entry.getKey()).stream().mapToLong(unit -> unit.length()).sum();
            if (available < entry.getValue())
                warnings.add(entry.getKey() + " has less unreserved length than the BOM needs before cutting loss.");
        }
        for (var step : steps) {
            int machines = store.jdbc.queryForObject("SELECT COUNT(*) FROM machines m JOIN factory_machine_capabilities c ON c.machine_id=m.id WHERE m.active=1 AND c.skill_code=?", Integer.class, step.skill());
            if (machines == 0) warnings.add("No active machine can run " + step.code() + " (" + step.skill() + ").");
        }
        warnings.add("Confirm dimensions, material grade and profile, labour capacity, routing and dates before committing production.");
        return List.copyOf(warnings);
    }

    List<QuoteView> quotations(long orderId) {
        return store.jdbc.query("""
            SELECT quote_version,status,valid_until,price,material_cost,labour_cost,machine_cost,other_cost,planning_version
            FROM product_quotations WHERE order_id=? ORDER BY quote_version DESC
            """, (r, n) -> new QuoteView(r.getInt(1), r.getString(2), r.getDate(3).toLocalDate(), r.getBigDecimal(4),
                r.getBigDecimal(5), r.getBigDecimal(6), r.getBigDecimal(7), r.getBigDecimal(8),
                r.getBigDecimal(5).add(r.getBigDecimal(6)).add(r.getBigDecimal(7)).add(r.getBigDecimal(8)), r.getLong(9)), orderId);
    }

    Detail hypothetical(Hypothetical input) {
        if (input.quantity()<1 || input.quantity()>2000 || input.deliveryDate()==null ||
            input.deliveryDate().isBefore(today()) || input.deliveryDate().getYear()>9998)
            throw new IllegalArgumentException("Use a valid hypothetical quantity and delivery date.");
        var product = products.revision(input.productRevision());
        var estimate = estimate(product,input.quantity(),store.profile.currentRevision());
        var price = money(input.price());
        var other = money(input.otherDirectCost());
        var total = money(estimate.material().add(estimate.labour()).add(estimate.machine()).add(other));
        var quote = new QuoteView(1,"ACCEPTED",input.deliveryDate(),price,estimate.material(),estimate.labour(),estimate.machine(),
            other,total,store.lock.version());
        var requirements = product.components().stream().map(part -> new Requirement(part.code(),part.material(),part.grade(),part.profile(),
            part.lengthMm(),part.quantity()*(long)input.quantity())).toList();
        return new Detail(-1,"Hypothetical customer",input.quantity(),product.id(),product.name(),input.deliveryDate(),
            requirements,product.operations(),List.of(quote),List.of());
    }

    private Estimate estimate(ProductCatalogue.Revision product,int quantity,Long revision) {
        BigDecimal material = product.components().stream().map(part -> part.materialCostPerMeter().multiply(
            BigDecimal.valueOf((long) part.lengthMm() * part.quantity() * quantity, 3)))
            .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        var rates = revision == null ? new Rates(BigDecimal.valueOf(600), BigDecimal.ZERO) :
            store.jdbc.queryForObject("SELECT labour_rate,machine_rate FROM factory_profile_revisions WHERE revision=?",
                (r, n) -> new Rates(r.getBigDecimal(1), r.getBigDecimal(2)), revision);
        long minutes = product.operations().stream().mapToLong(step -> step.minutesPerUnit() * (long) quantity).sum();
        BigDecimal labour = rateCost(rates.labour(), minutes), machine = rateCost(rates.machine(), minutes);
        return new Estimate(material,labour,machine);
    }

    private LocalDate today() {
        return LocalDate.ofInstant(store.nowInstant(), java.time.ZoneId.of(store.zone()));
    }

    private BigDecimal rateCost(BigDecimal rate, long minutes) {
        return rate.multiply(BigDecimal.valueOf(minutes)).divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP);
    }
}
