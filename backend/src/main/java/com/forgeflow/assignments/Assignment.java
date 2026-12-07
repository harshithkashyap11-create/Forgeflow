package com.forgeflow.assignments;

import java.time.LocalDateTime;

public record Assignment(
    long id,
    String workOrder,
    long employeeId,
    long machineId,
    LocalDateTime scheduledStart,
    LocalDateTime scheduledEnd) {}
