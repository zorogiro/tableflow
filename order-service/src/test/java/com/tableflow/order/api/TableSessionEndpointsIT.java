package com.tableflow.order.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.tableflow.order.application.DiningTableRepository;
import com.tableflow.order.application.RestaurantRepository;
import com.tableflow.order.application.SessionGrant;
import com.tableflow.order.application.TableCode;
import com.tableflow.order.application.TableSessionRepository;
import com.tableflow.order.application.TableTokens;
import com.tableflow.order.application.security.StaffPrincipal;
import com.tableflow.order.domain.DiningTable;
import com.tableflow.order.domain.Restaurant;
import com.tableflow.order.domain.TableSession;
import com.tableflow.testsupport.PostgresTestConfiguration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Table sessions and table tokens, through the real security filters and database. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestConfiguration.class)
class TableSessionEndpointsIT {

  private static final UUID STAFF_RESTAURANT = UUID.randomUUID();
  private static final String STAFF_KEY = "staff-" + UUID.randomUUID();

  @Autowired private MockMvc mvc;
  @Autowired private RestaurantRepository restaurants;
  @Autowired private DiningTableRepository tables;
  @Autowired private TableSessionRepository sessions;
  @Autowired private TableTokens tokens;

  private Restaurant restaurant;
  private DiningTable table;

  @DynamicPropertySource
  static void staffStandIn(DynamicPropertyRegistry registry) {
    registry.add("tableflow.staff-stub.key", () -> STAFF_KEY);
    registry.add("tableflow.staff-stub.restaurant-id", STAFF_RESTAURANT::toString);
  }

  @BeforeEach
  void aTableInTheStaffRestaurant() {
    restaurant =
        restaurants
            .findById(STAFF_RESTAURANT)
            .orElseGet(() -> restaurants.save(newRestaurant(STAFF_RESTAURANT)));
    table = newTable(restaurant);
  }

  // Opening and closing

  @Test
  void open_staffAndClosedTable_createsASession() throws Exception {
    var result =
        open(table.id())
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.tableId").value(table.id().toString()))
            .andExpect(jsonPath("$.openedAt").exists())
            .andReturn();

    String id = JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION))
        .isEqualTo("/api/v1/table-sessions/" + id);
    assertThat(openSessionOf(table)).get().extracting(TableSession::id).hasToString(id);
  }

  @Test
  void open_alreadyOpenTable_isAConflict() throws Exception {
    open(table.id()).andExpect(status().isCreated());

    open(table.id())
        .andExpect(status().isConflict())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.type").value("urn:tableflow:problem:illegal-state"))
        .andExpect(jsonPath("$.traceId").value("trace-1"));
  }

  @Test
  void open_manyRequestsAtOnce_opensExactlyOneSession() throws Exception {
    var start = new CountDownLatch(1);
    try (var threads = Executors.newFixedThreadPool(8)) {
      List<CompletableFuture<Integer>> attempts = new ArrayList<>();
      for (int i = 0; i < 8; i++) {
        attempts.add(
            CompletableFuture.supplyAsync(
                () -> {
                  try {
                    start.await();
                    return open(table.id()).andReturn().getResponse().getStatus();
                  } catch (Exception e) {
                    throw new IllegalStateException(e);
                  }
                },
                threads));
      }
      start.countDown();

      assertThat(attempts.stream().map(CompletableFuture::join))
          .containsOnlyOnce(201)
          .containsOnly(201, 409);
    }
  }

  @Test
  void open_tableOfAnotherRestaurant_isNotFound() throws Exception {
    var foreign = newTable(restaurants.save(newRestaurant(UUID.randomUUID())));

    open(foreign.id())
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.type").value("urn:tableflow:problem:not-found"));

    assertThat(openSessionOf(foreign)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"{}", "{\"tableId\":null}", "{\"tableId\":\"x\"}", "not json"})
  void open_invalidBody_isABadRequest(String body) throws Exception {
    mvc.perform(
            staff(post("/api/v1/table-sessions"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.type").value("urn:tableflow:problem:bad-request"))
        .andExpect(jsonPath("$.traceId").value("trace-1"));
  }

  @Test
  void close_openSession_endsItAndAllowsANewOne() throws Exception {
    var session = openedSession(table);

    close(session.id()).andExpect(status().isNoContent());

    assertThat(openSessionOf(table)).isEmpty();
    open(table.id()).andExpect(status().isCreated());
  }

  @Test
  void close_closedSession_isAConflict() throws Exception {
    var session = openedSession(table);
    close(session.id()).andExpect(status().isNoContent());

    close(session.id()).andExpect(status().isConflict());
  }

  @Test
  void close_sessionOfAnotherRestaurant_isNotFoundAndStaysOpen() throws Exception {
    var foreign = newTable(restaurants.save(newRestaurant(UUID.randomUUID())));
    var session = openedSession(foreign);

    close(session.id()).andExpect(status().isNotFound());

    assertThat(openSessionOf(foreign)).isPresent();
  }

  // Looking a sitting up

  @Test
  void session_ownSitting_isReadableOpenAndClosed() throws Exception {
    var session = openedSession(table);

    mvc.perform(staff(get("/api/v1/table-sessions/{id}", session.id())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.tableId").value(table.id().toString()))
        .andExpect(jsonPath("$.closedAt").isEmpty());

    close(session.id()).andExpect(status().isNoContent());
    mvc.perform(staff(get("/api/v1/table-sessions/{id}", session.id())))
        .andExpect(jsonPath("$.closedAt").isNotEmpty());
  }

  @Test
  void session_ofAnotherRestaurant_isNotFound() throws Exception {
    var foreign = openedSession(newTable(restaurants.save(newRestaurant(UUID.randomUUID()))));

    mvc.perform(staff(get("/api/v1/table-sessions/{id}", foreign.id())))
        .andExpect(status().isNotFound());
  }

  @Test
  void openSessionOfTable_openTable_returnsItsIdSoThatItCanBeClosed() throws Exception {
    var session = openedSession(table);

    mvc.perform(staff(get("/api/v1/tables/{id}/session", table.id())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(session.id().toString()));
  }

  @Test
  void openSessionOfTable_closedUnknownOrForeignTable_isNotFound() throws Exception {
    var foreign = newTable(restaurants.save(newRestaurant(UUID.randomUUID())));
    openedSession(foreign);

    for (UUID tableId : List.of(table.id(), UUID.randomUUID(), foreign.id())) {
      mvc.perform(staff(get("/api/v1/tables/{id}/session", tableId)))
          .andExpect(status().isNotFound());
    }
  }

  // Roles

  @Test
  void waiter_mayRunSittingsButNotPrintCodes() throws Exception {
    var waiter = staffWith("WAITER");

    mvc.perform(
            post("/api/v1/table-sessions")
                .with(waiter)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"tableId\":\"" + table.id() + "\"}"))
        .andExpect(status().isCreated());
    var session = openSessionOf(table).orElseThrow();
    mvc.perform(get("/api/v1/tables/{id}/session", table.id()).with(waiter))
        .andExpect(status().isOk());
    mvc.perform(get("/api/v1/table-sessions/{id}", session.id()).with(waiter))
        .andExpect(status().isOk());
    mvc.perform(get("/api/v1/tables/{id}/code", table.id()).with(waiter))
        .andExpect(status().isForbidden());
    mvc.perform(post("/api/v1/table-sessions/{id}/close", session.id()).with(waiter))
        .andExpect(status().isNoContent());
  }

  @ParameterizedTest
  @CsvSource({
    "POST, /api/v1/table-sessions",
    "POST, /api/v1/table-sessions/9f0c3a52-1111-4222-8333-944444444444/close",
    "GET, /api/v1/table-sessions/9f0c3a52-1111-4222-8333-944444444444",
    "GET, /api/v1/tables/9f0c3a52-1111-4222-8333-944444444444/session",
    "GET, /api/v1/tables/9f0c3a52-1111-4222-8333-944444444444/code"
  })
  void kitchenStaff_mayNotManageSittings(String method, String path) throws Exception {
    mvc.perform(
            MockMvcRequestBuilders.request(HttpMethod.valueOf(method), path)
                .with(staffWith("KITCHEN")))
        .andExpect(status().isForbidden());
  }

  // Hostile input

  /** The header decodes to the JSON value null, which made the token library throw. */
  @Test
  void tokenWithANullHeader_isRefusedWithoutAServerError() throws Exception {
    var hostile = "bnVsbA.e30.AAAA";

    current(hostile).andExpect(status().isUnauthorized());
    join(hostile).andExpect(status().isUnauthorized());
    mvc.perform(get("/actuator/health").header(HttpHeaders.AUTHORIZATION, "Bearer " + hostile))
        .andExpect(status().isOk());
  }

  @Test
  void join_oversizedBody_isRefused() throws Exception {
    var longValue = "{\"tableCode\":\"" + "x".repeat(100_000) + "\"}";
    var longDocument = "{\"tableCode\":\"x\",\"other\":[" + "1,".repeat(50_000) + "1]}";

    for (String body : List.of(longValue, longDocument)) {
      mvc.perform(
              post("/api/v1/table-sessions/tokens")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(body))
          .andExpect(status().isBadRequest());
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"two words", "<script>", ""})
  void error_unusableCorrelationId_isReplacedByAGeneratedOne(String incoming) throws Exception {
    var body =
        mvc.perform(get("/api/v1/table-sessions/current").header("X-Correlation-Id", incoming))
            .andExpect(status().isUnauthorized())
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertThat(UUID.fromString(JsonPath.read(body, "$.traceId"))).isNotNull();
  }

  // Who may call what

  @ParameterizedTest
  @CsvSource({
    "POST, /api/v1/table-sessions",
    "POST, /api/v1/table-sessions/9f0c3a52-1111-4222-8333-944444444444/close",
    "GET, /api/v1/tables/9f0c3a52-1111-4222-8333-944444444444/code",
    "GET, /api/v1/table-sessions/current",
    "GET, /api/v1/table-sessions/9f0c3a52-1111-4222-8333-944444444444",
    "GET, /api/v1/tables/9f0c3a52-1111-4222-8333-944444444444/session",
    "GET, /api/v1/unknown",
    "GET, /actuator/env",
    "GET, /api/v1/table-sessions/tokens"
  })
  void anyProtectedPath_anonymous_isUnauthorized(String method, String path) throws Exception {
    mvc.perform(MockMvcRequestBuilders.request(HttpMethod.valueOf(method), path))
        .andExpect(status().isUnauthorized())
        .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.type").value("urn:tableflow:problem:unauthorized"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "wrong", "staff-00000000-0000-0000-0000-000000000000"})
  void staffEndpoint_wrongStaffKey_isUnauthorized(String key) throws Exception {
    mvc.perform(get("/api/v1/tables/{id}/code", table.id()).header("X-Staff-Key", key))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void staffEndpoint_customerToken_isForbidden() throws Exception {
    var token = tokenFor(openedSession(table));

    mvc.perform(
            post("/api/v1/table-sessions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"tableId\":\"" + table.id() + "\"}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.type").value("urn:tableflow:problem:forbidden"));
  }

  @Test
  void customerEndpoint_staffKey_isForbidden() throws Exception {
    mvc.perform(staff(get("/api/v1/table-sessions/current"))).andExpect(status().isForbidden());
  }

  @Test
  void unlistedPath_staff_isForbidden() throws Exception {
    mvc.perform(staff(get("/api/v1/unknown"))).andExpect(status().isForbidden());
  }

  // Table codes and joining

  @Test
  void code_ownTable_returnsACodeThatJoinsIt() throws Exception {
    openedSession(table);
    var result =
        mvc.perform(staff(get("/api/v1/tables/{id}/code", table.id())))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tableId").value(table.id().toString()))
            .andReturn();
    String code = JsonPath.read(result.getResponse().getContentAsString(), "$.tableCode");

    join(code).andExpect(status().isOk());
  }

  @Test
  void code_tableOfAnotherRestaurant_isNotFound() throws Exception {
    var foreign = newTable(restaurants.save(newRestaurant(UUID.randomUUID())));

    mvc.perform(staff(get("/api/v1/tables/{id}/code", foreign.id())))
        .andExpect(status().isNotFound());
  }

  @Test
  void join_openTable_issuesAnUncacheableTokenForTheSession() throws Exception {
    var session = openedSession(table);
    Instant before = Instant.now();

    var result =
        join(codeOf(table))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.tokenType").value("Bearer"))
            .andReturn();

    String body = result.getResponse().getContentAsString();
    var grant = tokens.readSessionToken(JsonPath.read(body, "$.token")).orElseThrow();
    assertThat(grant.sessionId()).isEqualTo(session.id());
    assertThat(grant.restaurantId()).isEqualTo(restaurant.id());
    assertThat(Instant.parse(JsonPath.read(body, "$.expiresAt")))
        // Whole seconds, exactly as the token states it.
        .isEqualTo(grant.expiresAt())
        .isBetween(
            before.plusSeconds(4 * 3600).truncatedTo(ChronoUnit.SECONDS),
            Instant.now().plusSeconds(4 * 3600));
  }

  @Test
  void join_tableNotOpen_isAConflict() throws Exception {
    join(codeOf(table))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value("urn:tableflow:problem:no-open-session"));
  }

  @Test
  void join_unusableCode_isUnauthorized() throws Exception {
    var session = openedSession(table);
    var forNoTable = tokens.issueTableCode(new TableCode(restaurant.id(), UUID.randomUUID()));
    var wrongRestaurant = tokens.issueTableCode(new TableCode(UUID.randomUUID(), table.id()));

    for (String code :
        List.of("nonsense", codeOf(table) + "x", tokenFor(session), forNoTable, wrongRestaurant)) {
      join(code)
          .andExpect(status().isUnauthorized())
          .andExpect(jsonPath("$.type").value("urn:tableflow:problem:invalid-table-code"));
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"{}", "{\"tableCode\":\"  \"}"})
  void join_invalidBody_isABadRequest(String body) throws Exception {
    mvc.perform(
            post("/api/v1/table-sessions/tokens")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest());
  }

  // The customer filter

  @Test
  void current_validToken_describesTheSitting() throws Exception {
    var session = openedSession(table);

    current(tokenFor(session))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sessionId").value(session.id().toString()))
        .andExpect(jsonPath("$.restaurantName").value(restaurant.name()))
        .andExpect(jsonPath("$.tableLabel").value(table.label()))
        .andExpect(jsonPath("$.currency").value("EUR"));
  }

  @Test
  void current_lowerCaseScheme_isAccepted() throws Exception {
    var token = tokenFor(openedSession(table));

    mvc.perform(
            get("/api/v1/table-sessions/current")
                .header(HttpHeaders.AUTHORIZATION, "bearer " + token))
        .andExpect(status().isOk());
  }

  @Test
  void current_expiredToken_isUnauthorized() throws Exception {
    var session = openedSession(table);
    var expired =
        tokens.issueSessionToken(
            new SessionGrant(
                restaurant.id(), table.id(), session.id(), Instant.now().minusSeconds(1)));

    current(expired).andExpect(status().isUnauthorized());
  }

  @Test
  void current_tamperedToken_isUnauthorized() throws Exception {
    var token = tokenFor(openedSession(table));
    int middle = token.indexOf('.') + 10;
    char replacement = token.charAt(middle) == 'A' ? 'B' : 'A';
    var tampered = token.substring(0, middle) + replacement + token.substring(middle + 1);

    current(tampered).andExpect(status().isUnauthorized());
  }

  @Test
  void current_closedSession_isUnauthorized() throws Exception {
    var session = openedSession(table);
    var token = tokenFor(session);
    current(token).andExpect(status().isOk());

    close(session.id()).andExpect(status().isNoContent());

    current(token).andExpect(status().isUnauthorized());
  }

  @Test
  void current_tokenOfAnEarlierSitting_isUnauthorized() throws Exception {
    var earlier = openedSession(table);
    var oldToken = tokenFor(earlier);
    close(earlier.id()).andExpect(status().isNoContent());
    open(table.id()).andExpect(status().isCreated());

    current(oldToken).andExpect(status().isUnauthorized());
  }

  @Test
  void current_tokenPairingOneRestaurantWithAnothersSession_isUnauthorized() throws Exception {
    var foreign = newTable(restaurants.save(newRestaurant(UUID.randomUUID())));
    var foreignSession = openedSession(foreign);
    // Correctly signed, so only the tenant check can refuse it.
    var crossTenant =
        tokens.issueSessionToken(
            new SessionGrant(
                restaurant.id(), foreign.id(), foreignSession.id(), Instant.now().plusSeconds(60)));

    current(crossTenant).andExpect(status().isUnauthorized());
  }

  @Test
  void current_tokenNamingAnotherTable_isUnauthorized() throws Exception {
    var session = openedSession(table);
    var wrongTable =
        tokens.issueSessionToken(
            new SessionGrant(
                restaurant.id(),
                newTable(restaurant).id(),
                session.id(),
                Instant.now().plusSeconds(60)));

    current(wrongTable).andExpect(status().isUnauthorized());
  }

  @ParameterizedTest
  @ValueSource(strings = {"Bearer ", "Bearer nonsense", "Basic dXNlcjpwYXNz", "nonsense"})
  void current_unusableAuthorizationHeader_isUnauthorized(String value) throws Exception {
    mvc.perform(get("/api/v1/table-sessions/current").header(HttpHeaders.AUTHORIZATION, value))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void health_anonymous_isAllowed() throws Exception {
    mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
  }

  private ResultActions open(UUID tableId) throws Exception {
    return mvc.perform(
        staff(post("/api/v1/table-sessions"))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"tableId\":\"" + tableId + "\"}"));
  }

  private ResultActions close(UUID sessionId) throws Exception {
    return mvc.perform(staff(post("/api/v1/table-sessions/{id}/close", sessionId)));
  }

  private ResultActions join(String code) throws Exception {
    return mvc.perform(
        post("/api/v1/table-sessions/tokens")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"tableCode\":\"" + code + "\"}"));
  }

  private ResultActions current(String token) throws Exception {
    return mvc.perform(
        get("/api/v1/table-sessions/current").header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
  }

  private RequestPostProcessor staffWith(String role) {
    return authentication(
        UsernamePasswordAuthenticationToken.authenticated(
            new StaffPrincipal(STAFF_RESTAURANT),
            null,
            List.of(new SimpleGrantedAuthority("ROLE_" + role))));
  }

  private static MockHttpServletRequestBuilder staff(MockHttpServletRequestBuilder request) {
    return request.header("X-Staff-Key", STAFF_KEY).header("X-Correlation-Id", "trace-1");
  }

  private TableSession openedSession(DiningTable at) {
    return sessions.save(TableSession.open(UUID.randomUUID(), at, Instant.now()));
  }

  private java.util.Optional<TableSession> openSessionOf(DiningTable at) {
    return sessions.findByRestaurantIdAndTableIdAndClosedAtIsNull(at.restaurantId(), at.id());
  }

  private String codeOf(DiningTable of) {
    return tokens.issueTableCode(new TableCode(of.restaurantId(), of.id()));
  }

  private String tokenFor(TableSession session) {
    return tokens.issueSessionToken(
        new SessionGrant(
            session.restaurantId(),
            session.tableId(),
            session.id(),
            Instant.now().plusSeconds(60)));
  }

  private static Restaurant newRestaurant(UUID id) {
    return Restaurant.register(id, "Chez Test", Currency.getInstance("EUR"), Instant.now());
  }

  private DiningTable newTable(Restaurant of) {
    return tables.save(DiningTable.of(UUID.randomUUID(), of, "T-" + UUID.randomUUID()));
  }
}
