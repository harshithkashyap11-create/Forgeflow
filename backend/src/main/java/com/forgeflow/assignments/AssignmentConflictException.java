package com.forgeflow.assignments;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public class AssignmentConflictException extends RuntimeException {
  public final List<Map<String, Object>> conflicts;
  public final LocalDateTime suggestedStart, suggestedEnd;

  public AssignmentConflictException(
      String message, List<Map<String, Object>> conflicts, LocalDateTime start, LocalDateTime end) {
    super(message);
    this.conflicts = conflicts;
    this.suggestedStart = start;
    this.suggestedEnd = end;
  }
}
