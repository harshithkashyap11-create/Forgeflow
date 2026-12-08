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
    private final Fulfilment fulfilment;
    private final Billing billing;
    private final FactorySandbox sandbox;
    private final ShopFloorReports reports;
    private final ExecutiveReport executive;
    private final OrderCostComparison costComparison;
    private final RoutedReplacements replacements;
    private final OrderLifecycle lifecycle;

    FactoryController(FactoryStore store, OrdersService orders, InventoryPlanningService inventory,
                      ProductionService production, ScheduleProposalService scheduling, RepairProposalService repairs, ProductCatalogue products, ProductEnquiries productEnquiries, OrderSelection orderSelection, Procurement procurement, Fulfilment fulfilment, Billing billing, FactorySandbox sandbox, ShopFloorReports reports, ExecutiveReport executive, OrderCostComparison costComparison, RoutedReplacements replacements, OrderLifecycle lifecycle) {
        this.executive = executive;
        this.costComparison = costComparison;
        this.replacements = replacements;
        this.lifecycle = lifecycle;
        this.reports = reports;
        this.sandbox = sandbox;
        this.billing = billing;
        this.fulfilment = fulfilment;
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
        var plans = planning || management ? store.plans() : List.<PlanView>of();
        var quality = orderRows.isEmpty() ? Map.<Long, Fulfilment.QualityState>of() : fulfilment.workspaceQuality();
        return Map.of("zone", store.zone(), "operatingContext", store.profile.operatingContext(), "orders", orderRows.stream()
                .map(order -> visibleOrder(order, commercial, productOrderIds.contains(order.id()), quality.get(order.id()))).toList(),
            "plans", plans,
            "stock", planning || actor.operations("Inventory") || management ? store.stock().stream()
                .map(unit -> visibleStock(unit, actor.operations("Inventory") || management)).toList() : List.of(),
            "jobs", production.jobs(actor.username()), "disruptions", planning ? store.jdbc.queryForList(
                "SELECT kind,resource_id,reason FROM resource_disruptions ORDER BY kind,resource_id") : List.of());
    }

    private Object visibleOrder(Order order, boolean commercial, boolean productEnquiry, Fulfilment.QualityState quality) {
        var view = new java.util.LinkedHashMap<String, Object>();
        view.put("id", order.id());
        view.put("customer", order.customer());
        view.put("material", order.material());
        view.put("lengthMm", order.lengthMm());
        view.put("quantity", order.quantity());
        view.put("status", quality != null && quality.open() && order.status().equals("REJECTED") ? "PRODUCED" : order.status());
        if (quality != null) view.put("qualityState", quality);
        if (commercial) {
            view.put("sellingPrice", order.sellingPrice());
            view.put("quotedCost", order.quotedCost());
            if (productEnquiry) view.put("productEnquiry", true);
            else view.put("dispatchRef", order.dispatchRef());
        }
        return view;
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

    @GetMapping("/executive")
    ExecutiveReport.Report executive(Principal principal,@RequestParam java.time.LocalDate from,@RequestParam java.time.LocalDate to) {
        return executive.period(principal.getName(),from,to);
    }

    @PostMapping("/operating-expenses")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void operatingExpense(Principal principal,@RequestBody ExecutiveReport.Expense input) {
        executive.expense(principal.getName(),input);
    }

    @PostMapping("/operating-expenses/{id}/reverse")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reverseOperatingExpense(Principal principal,@PathVariable long id,@RequestBody Reason input) {
        executive.reverse(principal.getName(),id,input);
    }

    @GetMapping("/sandbox")
    List<FactorySandbox.Summary> scenarios(Principal principal) { return sandbox.list(principal.getName()); }

    @GetMapping("/sandbox/{id}")
    FactorySandbox.Scenario scenario(Principal principal,@PathVariable long id) { return sandbox.view(principal.getName(),id); }

    @GetMapping("/sandbox/{id}/replay")
    FactorySandbox.Replay replayScenario(Principal principal, @PathVariable long id) {
        return sandbox.replay(principal.getName(), id);
    }

    @PostMapping("/sandbox")
    @ResponseStatus(HttpStatus.CREATED)
    FactorySandbox.Scenario simulate(Principal principal,@RequestBody FactorySandbox.Input input) {
        return sandbox.run(principal.getName(),input);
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

    @GetMapping("/orders/{id}/impact")
    OrderLifecycle.Impact orderImpact(Principal principal, @PathVariable long id) {
        return lifecycle.preview(principal.getName(),id);
    }

    @PostMapping("/orders/{id}/lifecycle")
    OrderLifecycle.Impact orderChange(Principal principal, @PathVariable long id, @RequestBody OrderLifecycle.Change change) {
        return lifecycle.apply(principal.getName(),id,change);
    }

    @GetMapping("/orders/{id}/fulfilment")
    Fulfilment.Summary fulfilment(Principal principal, @PathVariable long id) {
        return fulfilment.view(principal.getName(), id);
    }

    @PostMapping("/inspection-criteria")
    @ResponseStatus(HttpStatus.CREATED)
    Fulfilment.Criterion createInspectionCriterion(Principal principal, @RequestBody Fulfilment.CriterionInput input) {
        return fulfilment.addCriterion(principal.getName(), input);
    }

    @PostMapping("/orders/{id}/quality")
    Fulfilment.Summary inspectQuantity(Principal principal, @PathVariable long id, @RequestBody Fulfilment.Review input) {
        return fulfilment.inspect(principal.getName(), id, input);
    }

    @PostMapping("/orders/{id}/rework")
    Fulfilment.Summary recordRework(Principal principal, @PathVariable long id, @RequestBody Fulfilment.Rework input) {
        return fulfilment.rework(principal.getName(), id, input);
    }

    @PostMapping("/orders/{id}/shipments")
    @ResponseStatus(HttpStatus.CREATED)
    Fulfilment.Summary reserveShipment(Principal principal, @PathVariable long id, @RequestBody Fulfilment.Reservation input) {
        return fulfilment.reserve(principal.getName(), id, input);
    }

    @PostMapping("/orders/{id}/shipments/{shipmentId}/{action}")
    Fulfilment.Summary shipmentAction(Principal principal, @PathVariable long id, @PathVariable long shipmentId,
                                      @PathVariable String action, @RequestBody Fulfilment.ShipmentAction input) {
        return fulfilment.transition(principal.getName(), id, shipmentId, action, input);
    }

    @PostMapping("/orders/{id}/inspect")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void inspect(Principal principal, @PathVariable long id, @RequestBody Inspection input) { orders.inspect(principal.getName(), id, input); }

    @PostMapping("/orders/{id}/dispatch")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void dispatch(Principal principal, @PathVariable long id, @RequestBody Dispatch input) { orders.dispatch(principal.getName(), id, input); }

    @GetMapping("/orders/{id}/cost")
    Cost cost(Principal principal, @PathVariable long id) { return orders.cost(principal.getName(), id); }

    @GetMapping("/orders/{id}/cost-comparison")
    OrderCostComparison.Comparison costComparison(Principal principal, @PathVariable long id) {
        return costComparison.read(principal.getName(), id);
    }

    @GetMapping("/orders/{id}/financial-records")
    List<Map<String,Object>> financialHistory(Principal principal, @PathVariable long id) { return orders.financialHistory(principal.getName(), id); }

    @PostMapping("/orders/{id}/financial-records") @ResponseStatus(HttpStatus.CREATED)
    Map<String, Long> financialRecord(Principal principal, @PathVariable long id, @RequestBody FinancialInput input) { return orders.financialRecord(principal.getName(), id, input); }

    @PostMapping("/orders/{id}/financial-records/{record}/reverse") @ResponseStatus(HttpStatus.CREATED)
    Map<String, Long> reverseFinancial(Principal principal, @PathVariable long id, @PathVariable long record, @RequestBody Reason input) { return orders.reverseFinancial(principal.getName(), id, record, input); }

    @GetMapping("/orders/{id}/invoices")
    Billing.Summary invoices(Principal principal,@PathVariable long id) { return billing.view(principal.getName(),id); }

    @PostMapping("/orders/{id}/invoices")
    @ResponseStatus(HttpStatus.CREATED)
    Billing.Summary issueInvoice(Principal principal,@PathVariable long id,@RequestBody Billing.Issue input) {
        return billing.issue(principal.getName(),id,input);
    }

    @PostMapping("/orders/{id}/invoices/{invoice}/payments")
    @ResponseStatus(HttpStatus.CREATED)
    Billing.Summary invoicePayment(Principal principal,@PathVariable long id,@PathVariable long invoice,@RequestBody Billing.Payment input) {
        return billing.pay(principal.getName(),id,invoice,input);
    }

    @PostMapping("/orders/{id}/invoices/{invoice}/allocations")
    Billing.Summary paymentAllocation(Principal principal,@PathVariable long id,@PathVariable long invoice,@RequestBody Billing.Allocation input) {
        return billing.allocate(principal.getName(),id,invoice,input);
    }

    @PostMapping("/orders/{id}/invoices/{invoice}/reverse")
    Billing.Summary reverseInvoice(Principal principal,@PathVariable long id,@PathVariable long invoice,@RequestBody Reason input) {
        return billing.reverse(principal.getName(),id,invoice,input);
    }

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

    @GetMapping("/notifications")
    List<Map<String,Object>> notifications(Principal principal) {
        return store.notifications.inbox(actor(principal).username());
    }

    @PostMapping("/notifications/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void readNotification(Principal principal,@PathVariable long id) {
        if (!store.notifications.read(actor(principal).username(),id))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Notification was not found.");
    }

    @GetMapping("/jobs/{id}/reports")
    ShopFloorReports.Report jobReports(Principal principal,@PathVariable long id) {
        return reports.view(principal.getName(),id);
    }

    @PostMapping("/jobs/{id}/progress")
    ShopFloorReports.Report jobProgress(Principal principal,@PathVariable long id,@RequestBody ShopFloorReports.Progress input) {
        return reports.progress(principal.getName(),id,input);
    }

    @PostMapping("/jobs/{id}/issues")
    ShopFloorReports.Report jobIssue(Principal principal,@PathVariable long id,@RequestBody ShopFloorReports.Issue input) {
        return reports.issue(principal.getName(),id,input);
    }

    @PostMapping("/jobs/{id}/issues/{issue}/resolve")
    ShopFloorReports.Report resolveIssue(Principal principal,@PathVariable long id,@PathVariable long issue,@RequestBody Reason input) {
        return reports.resolve(principal.getName(),id,issue,input);
    }

    @PostMapping("/jobs/{id}/review")
    ShopFloorReports.Report reviewJob(Principal principal,@PathVariable long id,@RequestBody Reason input) {
        return reports.review(principal.getName(),id,input);
    }

    @GetMapping("/jobs/{id}/material")
    RoutedProduction.MaterialWork jobMaterial(Principal principal, @PathVariable long id) {
        return production.materialWork(principal.getName(),id);
    }

    @PostMapping("/jobs/{id}/material/{stockId}")
    RoutedProduction.Measurement measureJobMaterial(Principal principal, @PathVariable long id, @PathVariable long stockId,
                                                     @RequestBody RoutedProduction.Measurement input) {
        return production.measure(principal.getName(),id,stockId,input);
    }

    @GetMapping("/routed-batches/{id}/replacement")
    RoutedReplacements.Review replacementReview(Principal principal, @PathVariable long id) {
        return replacements.preview(principal.getName(),id);
    }

    @PostMapping("/routed-batches/{id}/replacement")
    RoutedReplacements.Plan approveReplacement(Principal principal, @PathVariable long id, @RequestBody RoutedReplacements.Approval input) {
        return replacements.approve(principal.getName(),id,input);
    }

    @GetMapping("/schedules")
    List<Map<String,Object>> scheduleHistory(Principal principal) { return scheduling.saved(principal.getName()); }

    @GetMapping("/schedules/{id}")
    ScheduleProposalService.Draft savedSchedule(Principal principal,@PathVariable String id) { return scheduling.saved(principal.getName(),id); }

    @GetMapping("/repairs")
    List<Map<String,Object>> repairHistory(Principal principal) { return repairs.saved(principal.getName()); }

    @GetMapping("/repairs/{id}")
    RepairProposalService.Draft savedRepair(Principal principal,@PathVariable String id) { return repairs.saved(principal.getName(),id); }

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
