package com.forgeflow.factory;

import com.forgeflow.algorithms.StockCutting;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.Instant;
import java.util.List;

final class FactoryRecords {
    private FactoryRecords() {}

    record Enquiry(String customer, String material, int lengthMm, int quantity) {}
    record Quote(BigDecimal sellingPrice, BigDecimal estimatedCost) {}
    record StockControl(String action, String reason) {}
    record StockReturn(String reference, String reason) {}
    record Receipt(String material, String origin, int lengthMm, int units, BigDecimal unitCost, String receiptReference,
                   String grade, String profile, String location) {
        Receipt(String material, String origin, int lengthMm, int units, BigDecimal unitCost, String receiptReference) {
            this(material, origin, lengthMm, units, unitCost, receiptReference, null, null, null);
        }
    }
    record Proposal(List<Long> orderIds, int kerfMm, StockCutting.Strategy strategy) {}
    record Compare(Proposal proposal, Long excludedStockId, Long currentPlanId) {}
    record PlanningInput(long version, List<Order> orders, List<StockCutting.Unit> stock) {}
    record Order(long id, String customer, String material, int lengthMm, int quantity, String status,
                 BigDecimal sellingPrice, BigDecimal quotedCost, String dispatchRef) {}
    record Stock(long id, String material, String origin, Long parentId, int lengthMm, BigDecimal cost, String status, String grade, String profile, String location) {}
    record PlanHeader(long id, String status, String strategy, long savedVersion, int kerfMm, String workOrder) {}
    record PlanView(PlanHeader plan, List<Long> orders, List<StockCutting.Bar> bars, int remnantMinimumMm) {}

    record Scenario(Object current, StockCutting.Plan proposed, Integer barsDifference,
                    Long remnantDifferenceMm, String infeasibleReason) {}
    record Instruction(long stockId, long orderId, int quantity, int lengthMm, String material, int kerfMm) {}
    record Schedule(long employeeId, long machineId, LocalDateTime start, LocalDateTime end) {}
    record Reassignment(Schedule schedule, String reason, boolean priorityOverride) {}
    record Disruption(String kind, long resourceId, String reason, boolean resolved) {}
    record Inspection(int acceptedQuantity, String notes) {}
    record Reason(String reason) {}
    record Dispatch(String reference) {}
    record FinancialInput(String kind, BigDecimal amount, LocalDate date, String reference) {}
    record JobTiming(Instant scheduledStartAt, Instant scheduledEndAt, Instant actualStartedAt, Instant lastPausedAt,
                     Instant lastResumedAt, Instant actualFinishedAt, boolean overrun) {}
    record Job(long id, String workOrder, long employeeId, long machineId, LocalDateTime scheduledStart,
               LocalDateTime scheduledEnd, String status, String operation, String skill, JobTiming timing) {
        Job(long id, String workOrder, long employeeId, long machineId, LocalDateTime scheduledStart,
            LocalDateTime scheduledEnd, String status, String operation, String skill) {
            this(id, workOrder, employeeId, machineId, scheduledStart, scheduledEnd, status, operation, skill, null);
        }
        Job(long id, String workOrder, long employeeId, long machineId, LocalDateTime scheduledStart, LocalDateTime scheduledEnd, String status) {
            this(id, workOrder, employeeId, machineId, scheduledStart, scheduledEnd, status, null, null);
        }
    }
    record Cost(String currency, BigDecimal quotedRevenue, BigDecimal estimatedOrderCost,
                BigDecimal actualMaterialCost, BigDecimal actualConversionCost, BigDecimal actualDirectCost,
                BigDecimal actualLabourCost, BigDecimal actualMachineCost,
                BigDecimal modeledContribution, Long allocatedActiveSeconds, long finishedLengthMm,
                Long plannedInputShareMm, Long actualMaterialUsedMm, Long actualKerfMm,
                BigDecimal paymentsReceived, BigDecimal recordedExpenses) {}
}
