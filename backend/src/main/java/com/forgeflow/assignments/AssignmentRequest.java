package com.forgeflow.assignments;

import java.time.LocalDateTime;

public record AssignmentRequest(
    String workOrder,
    Long employeeId,
    Long machineId,
    LocalDateTime scheduledStart,
    LocalDateTime scheduledEnd) {}
