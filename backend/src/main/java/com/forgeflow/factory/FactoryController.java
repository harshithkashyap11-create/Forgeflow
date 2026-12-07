package com.forgeflow.factory;

import com.forgeflow.assignments.AssignmentConflictException;
import com.forgeflow.auth.FactoryAccess;
import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static com.forgeflow.factory.FactoryRecords.*;
import static com.forgeflow.factory.FactoryStore.state;

@RestController
@RequestMapping("/api/v1/factory")
class FactoryController {
    private final FactoryStore store;
    private final OrdersService orders;
    private final InventoryPlanningService inventory;
    private final ProductionService production;
    private final ScheduleProposalService scheduling;
    private final RepairProposalService repairs;
    private final ProductCatalogue products;
    private final ProductEnquiries productEnquiries;
    private final OrderSelection orderSelection;
    private final Procurement procurement;

    FactoryController(FactoryStore store, OrdersService orders, InventoryPlanningService inventory,
                      ProductionService production, ScheduleProposalService scheduling, RepairProposalService repairs, ProductCatalogue products, ProductEnquiries productEnquiries, OrderSelection orderSelection, Procurement procurement) {
        this.procurement = procurement;
        this.orderSelection = orderSelection;
        this.productEnquiries = productEnquiries;
        this.products = products;
        this.store = store;
        this.orders = orders;
        this.inventory = inventory;
        this.production = production;
        this.scheduling = scheduling;
        this.repairs = repairs;
    }

    @GetMapping
    Map<String, Object> workspace(Principal principal) {
        var actor = actor(principal);
        boolean planning = actor.cutting();
        boolean management = actor.manager() || actor.executive();
        boolean commercial = actor.operations("Sales") || actor.financeView();
        boolean dispatch = actor.operations("Dispatch");
        var orderRows = commercial || planning || dispatch || actor.quality() ? store.orders() : List.<Order>of();
        var productOrderIds = commercial ? new java.util.HashSet<>(
            store.jdbc.queryForList("SELECT order_id FROM product_order_specs", Long.class)) : java.util.Set.<Long>of();
        var planIds = planning || management ? store.jdbc.queryForList("SELECT id FROM factory_plans ORDER BY id DESC", Long.class) : List.<Long>of();
        return Map.of("zone", store.zone(), "operatingContext", store.profile.operatingContext(), "orders", orderRows.stream().map(order -> visibleOrder(order, commercial, productOrderIds.contains(order.id()))).toList(),
            "plans", planIds.stream().map(store::plan).toList(),
            "stock", planning || actor.operations("Inventory") || management ? store.stock().stream()
                .map(unit -> visibleStock(unit, actor.operations("Inventory") || management)).toList() : List.of(),
            "jobs", production.jobs(actor.username()), "disruptions", planning ? store.jdbc.queryForList(
                "SELECT kind,resource_id,reason FROM resource_disruptions ORDER BY kind,resource_id") : List.of());
    }

    private Object visibleOrder(Order order, boolean commercial, boolean productEnquiry) {
        if (commercial) {
            if (!productEnquiry) return order;
            var view = new java.util.LinkedHashMap<String, Object>();
            view.put("id", order.id());
            view.put("customer", order.customer());
            view.put("material", order.material());
            view.put("lengthMm", order.lengthMm());
            view.put("quantity", order.quantity());
            view.put("status", order.status());
            view.put("sellingPrice", order.sellingPrice());
            view.put("quotedCost", order.quotedCost());
            view.put("productEnquiry", true);
            return view;
        }
        return Map.of("id", order.id(), "customer", order.customer(), "material", order.material(),
            "lengthMm", order.lengthMm(), "quantity", order.quantity(), "status", order.status());
    }

    private Object visibleStock(Stock stock, boolean costing) {
        if (costing) return stock;
        return Map.of("id", stock.id(), "material", stock.material(), "lengthMm", stock.lengthMm(),
            "status", stock.status(), "origin", stock.origin(), "remnant", stock.parentId() != null);
    }

    @GetMapping("/history")
    Map<String, Object> history(Principal principal) {
        var actor = actor(principal);
        actor.require(actor.manager() || actor.executive());
        return Map.of("audit", store.jdbc.queryForList("""
            SELECT id,actor,action,subject,detail,recorded_at FROM factory_audit ORDER BY id DESC FETCH FIRST 200 ROWS ONLY
            """), "movements", store.jdbc.queryForList("""
            SELECT id,stock_id,plan_id,action,actor,recorded_at FROM stock_movements ORDER BY id DESC FETCH FIRST 200 ROWS ONLY
            """), "returns", store.jdbc.queryForList("SELECT stock_id,return_ref,reason,actor,recorded_at FROM stock_returns ORDER BY stock_id DESC FETCH FIRST 200 ROWS ONLY"));
    }

    @GetMapping("/products")
    List<ProductCatalogue.Entry> products(Principal principal) { return products.latest(principal.getName()); }

    @GetMapping("/products/{id}")
    ProductCatalogue.Revision product(Principal principal, @PathVariable long id) { return products.find(principal.getName(), id); }

    @PostMapping("/products")
    @ResponseStatus(HttpStatus.CREATED)
    ProductCatalogue.Revision publishProduct(Principal principal, @RequestBody ProductCatalogue.Publication input) {
        return products.publish(principal.getName(), input);
    }

    @PostMapping("/product-enquiries")
    @ResponseStatus(HttpStatus.CREATED)
    ProductEnquiries.Detail enquireAboutProduct(Principal principal, @RequestBody ProductEnquiries.Request input) {
        return productEnquiries.create(principal.getName(), input);
    }

    @GetMapping("/product-enquiries/{id}")
    ProductEnquiries.Detail productEnquiry(Principal principal, @PathVariable long id) {
        return productEnquiries.view(principal.getName(), id);
    }

    @PostMapping("/product-enquiries/{id}/quotes")
    @ResponseStatus(HttpStatus.CREATED)
    ProductEnquiries.QuoteView quoteProduct(Principal principal, @PathVariable long id, @RequestBody ProductEnquiries.QuoteRequest input) {
        return productEnquiries.quote(principal.getName(), id, input);
    }

    @PostMapping("/product-enquiries/{id}/quotes/{version}/{action}")
    ProductEnquiries.QuoteView decideProductQuote(Principal principal, @PathVariable long id, @PathVariable int version, @PathVariable String action) {
        return productEnquiries.transition(principal.getName(), id, version, action);
    }

    @GetMapping("/order-selection")
    List<OrderSelection.Summary> selections(Principal principal) { return orderSelection.list(principal.getName()); }

    @GetMapping("/order-selection/{id}")
    OrderSelection.Review selection(Principal principal, @PathVariable long id) {
        return orderSelection.read(principal.getName(), id);
    }

    @PostMapping("/order-selection")
    @ResponseStatus(HttpStatus.CREATED)
    OrderSelection.Review proposeSelection(Principal principal, @RequestBody OrderSelection.Request input) {
        return orderSelection.propose(principal.getName(), input);
    }

    @PostMapping("/order-selection/{id}/approve")
    OrderSelection.Review approveSelection(Principal principal, @PathVariable long id) {
        return orderSelection.approve(principal.getName(), id);
    }

    @GetMapping("/procurement")
    Procurement.Workspace procurement(Principal principal) { return procurement.view(principal.getName()); }

    @PostMapping("/suppliers")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Long> supplier(Principal principal, @RequestBody Procurement.SupplierInput input) {
        return procurement.createSupplier(principal.getName(), input);
    }

    @PostMapping("/suppliers/{id}/specifications")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Long> supplierSpec(Principal principal, @PathVariable long id, @RequestBody Procurement.SpecInput input) {
        return procurement.addSpec(principal.getName(), id, input);
    }

    @GetMapping("/procurement/shortages/{orderId}")
    List<Procurement.Shortage> shortages(Principal principal, @PathVariable long orderId,
        @RequestParam long supplierId, @RequestParam int kerfMm) {
        return procurement.shortages(principal.getName(), orderId, supplierId, kerfMm);
    }

    @PostMapping("/purchases")
    @ResponseStatus(HttpStatus.CREATED)
    Procurement.Purchase requestPurchase(Principal principal, @RequestBody Procurement.Request input) {
        return procurement.request(principal.getName(), input);
    }

    record PurchaseAction(String reference) {}

    @PostMapping("/purchases/{id}/{action}")
    Procurement.Purchase purchaseAction(Principal principal, @PathVariable long id,
        @PathVariable String action, @RequestBody PurchaseAction input) {
        return procurement.transition(principal.getName(), id, action, input.reference());
    }

    @PostMapping("/purchase-lines/{lineId}/receipts")
    @ResponseStatus(HttpStatus.CREATED)
    Procurement.ReceiptResult delivery(Principal principal, @PathVariable long lineId, @RequestBody Procurement.Delivery input) {
        return procurement.delivery(principal.getName(), lineId, input);
    }

    @GetMapping("/purchase-lines/{lineId}/receipts")
    List<Procurement.ReceiptResult> purchaseReceiptHistory(Principal principal, @PathVariable long lineId) {
        return procurement.receiptHistory(principal.getName(), lineId);
    }

    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Long> enquire(Principal principal, @RequestBody Enquiry input) { return orders.enquire(principal.getName(), input); }

    @PostMapping("/orders/{id}/quote")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void quote(Principal principal, @PathVariable long id, @RequestBody Quote input) { orders.quote(principal.getName(), id, input); }

    @PostMapping("/orders/{id}/approve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void orderApprove(Principal principal, @PathVariable long id) { orders.approve(principal.getName(), id); }

    @PostMapping("/orders/{id}/inspect")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void inspect(Principal principal, @PathVariable long id, @RequestBody Inspection input) { orders.inspect(principal.getName(), id, input); }

    @PostMapping("/orders/{id}/dispatch")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void dispatch(Principal principal, @PathVariable long id, @RequestBody Dispatch input) { orders.dispatch(principal.getName(), id, input); }

    @GetMapping("/orders/{id}/cost")
    Cost cost(Principal principal, @PathVariable long id) { return orders.cost(principal.getName(), id); }

    @GetMapping("/orders/{id}/financial-records")
    List<Map<String,Object>> financialHistory(Principal principal, @PathVariable long id) { return orders.financialHistory(principal.getName(), id); }

    @PostMapping("/orders/{id}/financial-records") @ResponseStatus(HttpStatus.CREATED)
    Map<String, Long> financialRecord(Principal principal, @PathVariable long id, @RequestBody FinancialInput input) { return orders.financialRecord(principal.getName(), id, input); }

    @PostMapping("/orders/{id}/financial-records/{record}/reverse") @ResponseStatus(HttpStatus.CREATED)
    Map<String, Long> reverseFinancial(Principal principal, @PathVariable long id, @PathVariable long record, @RequestBody Reason input) { return orders.reverseFinancial(principal.getName(), id, record, input); }

    @PostMapping("/stock")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> receive(Principal principal, @RequestBody Receipt input) { return inventory.receive(principal.getName(), input); }

    @PostMapping("/stock/{id}/control")
    Map<String,String> controlStock(Principal principal, @PathVariable long id, @RequestBody StockControl input) {
        return inventory.control(principal.getName(), id, input);
    }

    @GetMapping("/stock/{id}/control-history")
    List<Map<String,Object>> stockControlHistory(Principal principal, @PathVariable long id) {
        return inventory.controlHistory(principal.getName(), id);
    }

    @PostMapping("/stock/{id}/return") @ResponseStatus(HttpStatus.CREATED)
    Map<String, Long> returnStock(Principal principal, @PathVariable long id, @RequestBody StockReturn input) { return inventory.returnToSupplier(principal.getName(), id, input); }

    @PostMapping("/plans")
    @ResponseStatus(HttpStatus.CREATED)
    PlanView propose(Principal principal, @RequestBody Proposal input) {
        var actor = actor(principal);
        actor.require(actor.cutting());
        var snapshot = inventory.input(input);
        var calculated = inventory.calculate(input, snapshot, null);
        return inventory.save(actor.username(), input, snapshot, calculated);
    }

    @PostMapping("/plans/{id}/approve")
    PlanView approve(Principal principal, @PathVariable long id) { return inventory.approve(principal.getName(), id); }

    @PostMapping("/plans/{id}/publish")
    PlanView publish(Principal principal, @PathVariable long id) { return inventory.publish(principal.getName(), id); }

    @PostMapping("/plans/{id}/cancel")
    PlanView cancel(Principal principal, @PathVariable long id, @RequestBody Reason input) { return inventory.cancel(principal.getName(), id, input); }

    @PostMapping("/plans/{id}/assign")
    @ResponseStatus(HttpStatus.CREATED)
    Job assign(Principal principal, @PathVariable long id, @RequestBody Schedule input) { return production.assign(principal.getName(), id, input); }

    @PostMapping("/schedules/preview")
    ScheduleProposalService.Draft previewSchedule(Principal principal, @RequestBody ScheduleProposalService.Request input) {
        return scheduling.generate(principal.getName(), input);
    }

    @PostMapping("/schedules/{id}/publish")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void publishSchedule(Principal principal, @PathVariable String id) { scheduling.publish(principal.getName(), id); }

    @PostMapping("/repairs/preview")
    RepairProposalService.Draft previewRepair(Principal principal, @RequestBody RepairProposalService.Request input) {
        return repairs.preview(principal.getName(), input);
    }

    @PostMapping("/repairs/{id}/publish")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void publishRepair(Principal principal, @PathVariable String id) { repairs.publish(principal.getName(), id); }

    @PostMapping("/scheduling-scenario")
    RepairProposalService.Draft schedulingScenario(Principal principal, @RequestBody RepairProposalService.Request input) {
        return repairs.scenario(principal.getName(), input);
    }

    @PostMapping("/jobs/{id}/reassign")
    Job reassign(Principal principal, @PathVariable long id, @RequestBody Reassignment input) { return production.reassign(principal.getName(), id, input); }

    @PostMapping("/jobs/{id}/transition/{action}")
    Job transition(Principal principal, @PathVariable long id, @PathVariable String action) {
        return production.transition(principal.getName(), id, action);
    }

    @PostMapping("/disruptions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void disrupt(Principal principal, @RequestBody Disruption input) { production.disrupt(principal.getName(), input); }

    @GetMapping("/jobs/{id}/instructions")
    List<Instruction> instructions(Principal principal, @PathVariable long id) {
        return production.instructions(principal.getName(), id);
    }

    @PostMapping("/scenario")
    Scenario scenario(Principal principal, @RequestBody Compare input) {
        var actor = actor(principal);
        actor.require(actor.cutting() || actor.executive());
        long version = store.lock.version();
        var saved = input.currentPlanId() == null ? null : store.plan(input.currentPlanId());
        if (saved != null) {
            state(List.of("PROPOSED", "APPROVED", "PUBLISHED").contains(saved.plan().status()),
                "Select a current proposal, approved plan or published plan.");
        }
        var snapshot = inventory.input(input.proposal(), saved);
        state(version == snapshot.version(), "The current plan changed while reading inputs. Try again.");
        if (input.excludedStockId() == null || snapshot.stock().stream().noneMatch(unit -> unit.id() == input.excludedStockId())) {
            throw new IllegalArgumentException("Choose a compatible stock unit available to this plan.");
        }
        int bars;
        long remaining;
        Object baseline;
        if (saved == null) {
            var current = inventory.calculate(input.proposal(), snapshot, null);
            bars = current.bars().size();
            remaining = current.remainingMm();
            baseline = current;
        } else {
            bars = saved.bars().size();
            remaining = saved.bars().stream().mapToLong(b -> b.remaining()).sum();
            baseline = saved;
        }
        try {
            var proposed = inventory.calculate(input.proposal(), snapshot, input.excludedStockId());
            return new Scenario(baseline, proposed, proposed.bars().size() - bars,
                proposed.remainingMm() - remaining, null);
        } catch (IllegalArgumentException infeasible) {
            return new Scenario(baseline, null, null, null, infeasible.getMessage());
        }
    }

    private FactoryAccess.Actor actor(Principal principal) { return store.access.actor(principal.getName()); }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, String>> stateError(ResponseStatusException failure) {
        return ResponseEntity.status(failure.getStatusCode()).body(Map.of("message", failure.getReason()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> invalid(IllegalArgumentException failure) { return Map.of("message", failure.getMessage()); }

    @ExceptionHandler(AssignmentConflictException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    Map<String, Object> conflict(AssignmentConflictException failure) {
        var body = new LinkedHashMap<String, Object>();
        body.put("message", failure.getMessage());
        body.put("conflicts", failure.conflicts);
        if (failure.suggestedStart != null) {
            body.put("suggestedStart", failure.suggestedStart);
            body.put("suggestedEnd", failure.suggestedEnd);
        }
        return body;
    }
}
