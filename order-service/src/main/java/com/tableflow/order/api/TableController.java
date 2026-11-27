package com.tableflow.order.api;

import com.tableflow.order.application.TableSessionService;
import com.tableflow.order.application.security.StaffPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Tables, for staff. */
@RestController
@RequestMapping("/api/v1/tables")
class TableController {

  private final TableSessionService sessions;

  TableController(TableSessionService sessions) {
    this.sessions = sessions;
  }

  @GetMapping("/{tableId}/code")
  @Operation(summary = "Admin: the signed code to print as the table's QR code")
  @ApiResponse(responseCode = "200", description = "The table code")
  @ApiResponse(responseCode = "401", description = "Not signed in")
  @ApiResponse(responseCode = "403", description = "Not an administrator")
  @ApiResponse(responseCode = "404", description = "No such table in your restaurant")
  TableCodeResponse code(
      @AuthenticationPrincipal StaffPrincipal staff, @PathVariable UUID tableId) {
    return new TableCodeResponse(tableId, sessions.tableCode(staff, tableId));
  }

  @GetMapping("/{tableId}/session")
  @Operation(summary = "Staff: the sitting going on at a table")
  @ApiResponse(responseCode = "200", description = "The open sitting")
  @ApiResponse(responseCode = "401", description = "Not signed in")
  @ApiResponse(responseCode = "403", description = "Not staff")
  @ApiResponse(responseCode = "404", description = "No such table, or it is not open")
  SessionResponse openSession(
      @AuthenticationPrincipal StaffPrincipal staff, @PathVariable UUID tableId) {
    return SessionResponse.of(sessions.openSession(staff, tableId));
  }
}
