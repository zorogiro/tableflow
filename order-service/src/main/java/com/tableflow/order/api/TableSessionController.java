package com.tableflow.order.api;

import com.tableflow.order.application.TableSessionService;
import com.tableflow.order.application.security.CustomerPrincipal;
import com.tableflow.order.application.security.StaffPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Table sessions: opened and closed by staff, joined by customers. */
@RestController
@RequestMapping("/api/v1/table-sessions")
class TableSessionController {

  private final TableSessionService sessions;

  TableSessionController(TableSessionService sessions) {
    this.sessions = sessions;
  }

  @PostMapping
  @Operation(summary = "Staff: open a table for a new sitting")
  @ApiResponse(responseCode = "201", description = "The table is open")
  @ApiResponse(responseCode = "400", description = "Invalid request")
  @ApiResponse(responseCode = "401", description = "Not signed in")
  @ApiResponse(responseCode = "403", description = "Not allowed for your role")
  @ApiResponse(responseCode = "404", description = "No such table in your restaurant")
  @ApiResponse(responseCode = "409", description = "The table is already open")
  ResponseEntity<SessionResponse> open(
      @AuthenticationPrincipal StaffPrincipal staff,
      @Valid @RequestBody OpenSessionRequest request) {
    var session = SessionResponse.of(sessions.open(staff, request.tableId()));
    return ResponseEntity.created(URI.create("/api/v1/table-sessions/" + session.id()))
        .body(session);
  }

  @PostMapping("/{sessionId}/close")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  @Operation(summary = "Staff: close a sitting, ending its customers' access")
  @ApiResponse(responseCode = "204", description = "Closed")
  @ApiResponse(responseCode = "401", description = "Not signed in")
  @ApiResponse(responseCode = "403", description = "Not allowed for your role")
  @ApiResponse(responseCode = "404", description = "No such session in your restaurant")
  @ApiResponse(responseCode = "409", description = "Already closed")
  void close(@AuthenticationPrincipal StaffPrincipal staff, @PathVariable UUID sessionId) {
    sessions.close(staff, sessionId);
  }

  @GetMapping("/{sessionId}")
  @Operation(summary = "Staff: one sitting")
  @ApiResponse(responseCode = "200", description = "The sitting")
  @ApiResponse(responseCode = "401", description = "Not signed in")
  @ApiResponse(responseCode = "403", description = "Not staff")
  @ApiResponse(responseCode = "404", description = "No such session in your restaurant")
  SessionResponse session(
      @AuthenticationPrincipal StaffPrincipal staff, @PathVariable UUID sessionId) {
    return SessionResponse.of(sessions.session(staff, sessionId));
  }

  @PostMapping("/tokens")
  @Operation(summary = "Exchange the table's printed code for a session token")
  @ApiResponse(responseCode = "200", description = "A token valid while the table stays open")
  @ApiResponse(responseCode = "400", description = "Invalid request")
  @ApiResponse(responseCode = "401", description = "The code is not valid")
  @ApiResponse(responseCode = "409", description = "The table is not open")
  ResponseEntity<TokenResponse> join(@Valid @RequestBody JoinSessionRequest request) {
    var token = TokenResponse.of(sessions.join(request.tableCode()));
    // A credential must not be stored by any cache on the way.
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(token);
  }

  @GetMapping("/current")
  @Operation(summary = "Customer: the sitting the token gives access to")
  @ApiResponse(responseCode = "200", description = "Restaurant and table")
  @ApiResponse(responseCode = "403", description = "Not a customer")
  @ApiResponse(responseCode = "401", description = "Missing, invalid, expired or closed")
  SittingResponse current(@AuthenticationPrincipal CustomerPrincipal customer) {
    return SittingResponse.of(sessions.sitting(customer));
  }
}
