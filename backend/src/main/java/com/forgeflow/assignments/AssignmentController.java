package com.forgeflow.assignments;

import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/assignments")
public class AssignmentController {
  private final AssignmentService service;

  public AssignmentController(AssignmentService service) {
    this.service = service;
  }

  @GetMapping
  public List<Assignment> list() {
    return service.list();
  }

  @GetMapping("/options")
  public Map<String, Object> options() {
    return service.options();
  }

  @PostMapping
  public ResponseEntity<Assignment> create(
      @RequestBody AssignmentRequest request, Principal principal) {
    return ResponseEntity.status(201).body(service.create(request, principal.getName()));
  }

  @PostMapping("/check-conflicts")
  public Map<String, Boolean> check(@RequestBody AssignmentRequest request) {
    service.check(request);
    return Map.of("available", true);
  }

  @ExceptionHandler(AssignmentConflictException.class)
  public ResponseEntity<Map<String, Object>> conflict(AssignmentConflictException error) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put(
        "code",
        error.suggestedStart != null
                || error.conflicts.stream()
                    .anyMatch(c -> c.containsKey("id") || c.containsKey("resource"))
            ? "ASSIGNMENT_OVERLAP"
            : "ASSIGNMENT_CONSTRAINT");
    body.put("message", error.getMessage());
    body.put("conflicts", error.conflicts);
    if (error.suggestedStart != null) {
      body.put("suggestedStart", error.suggestedStart);
      body.put("suggestedEnd", error.suggestedEnd);
    }
    return ResponseEntity.status(409).body(body);
  }

  @ExceptionHandler(IllegalArgumentException.class)
  public ResponseEntity<Map<String, String>> invalid(IllegalArgumentException error) {
    return ResponseEntity.badRequest()
        .body(Map.of("code", "INVALID_ASSIGNMENT", "message", error.getMessage()));
  }
}
