package com.tableflow.order.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.tableflow.order.application.DiningTableRepository;
import com.tableflow.order.application.MenuItemRepository;
import com.tableflow.order.application.OrderRepository;
import com.tableflow.order.application.RestaurantRepository;
import com.tableflow.order.application.SessionGrant;
import com.tableflow.order.application.TableSessionRepository;
import com.tableflow.order.application.TableTokens;
import com.tableflow.order.domain.DiningTable;
import com.tableflow.order.domain.MenuItem;
import com.tableflow.order.domain.Money;
import com.tableflow.order.domain.Restaurant;
import com.tableflow.order.domain.Station;
import com.tableflow.order.domain.TableSession;
import com.tableflow.testsupport.PostgresTestConfiguration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Creating and reading orders through the real security filters and database. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestConfiguration.class)
class OrderEndpointsIT {

  private static final Currency EUR = Currency.getInstance("EUR");

  @Autowired private MockMvc mvc;
  @Autowired private RestaurantRepository restaurants;
  @Autowired private DiningTableRepository tables;
  @Autowired private TableSessionRepository sessions;
  @Autowired private MenuItemRepository menu;
  @Autowired private OrderRepository orders;
  @Autowired private TableTokens tokens;
  @Autowired private JdbcTemplate jdbc;

  private Restaurant restaurant;
  private Customer customer;
  private MenuItem soup;
  private MenuItem beer;

  private record Customer(String token, TableSession session) {}

  @BeforeEach
  void aCustomerWithAMenu() {
    restaurant = newRestaurant();
    customer = customerOf(restaurant);
    soup = item(restaurant, "Soup", "6.50", Station.KITCHEN);
    beer = item(restaurant, "Beer", "4.35", Station.BAR);
  }

  @Test
  void create_validOrder_computesTheTotalFromTheMenu() throws Exception {
    var result =
        create(customer, key(), body(soup, 2, beer, 3))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("AWAITING_PAYMENT"))
            .andExpect(jsonPath("$.total.amount").value("26.05"))
            .andExpect(jsonPath("$.total.currency").value("EUR"))
            .andExpect(jsonPath("$.lines[0].name").value("Soup"))
            .andExpect(jsonPath("$.lines[0].unitPrice.amount").value("6.50"))
            .andExpect(jsonPath("$.lines[0].subtotal.amount").value("13.00"))
            .andExpect(jsonPath("$.lines[1].quantity").value(3))
            .andReturn();

    UUID id = idOf(result.getResponse().getContentAsString());
    assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION))
        .isEqualTo("/api/v1/orders/" + id);
    assertThat(orders.findByIdAndRestaurantId(id, restaurant.id()))
        .get()
        .satisfies(
            order -> {
              assertThat(order.total()).isEqualTo(Money.of("26.05", EUR));
              assertThat(order.sessionId()).isEqualTo(customer.session().id());
            });
  }

  @Test
  void create_clientSendsPricesAndTotals_theyAreIgnored() throws Exception {
    var body =
        "{\"total\":\"0.01\",\"restaurantId\":\"%s\",\"items\":[{\"menuItemId\":\"%s\",\"quantity\":1,\"unitPrice\":\"0.01\"}]}"
            .formatted(UUID.randomUUID(), soup.id());

    create(customer, key(), body)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.total.amount").value("6.50"));
  }

  @Test
  void create_order_writesTheEventToTheOutbox() throws Exception {
    var response =
        mvc.perform(
                request(customer, key(), body(soup, 2, beer, 1))
                    .header("X-Correlation-Id", "req-42"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    UUID orderId = idOf(response);

    var rows = outboxRows(orderId);

    assertThat(rows).hasSize(1);
    Map<String, Object> row = rows.getFirst();
    assertThat(row)
        .containsEntry("event_type", "order.created")
        .containsEntry("event_version", 1)
        .containsEntry("restaurant_id", restaurant.id())
        .containsEntry("request_id", "req-42")
        .containsEntry("sent_at", null);
    String json = row.get("payload").toString();
    assertThat(JsonPath.<String>read(json, "$.eventId")).isEqualTo(row.get("id").toString());
    assertThat(JsonPath.<String>read(json, "$.eventType")).isEqualTo("order.created");
    assertThat(JsonPath.<Integer>read(json, "$.eventVersion")).isEqualTo(1);
    // The wire contract: exactly these fields, whatever the JSON library settings become.
    assertThat(JsonPath.<Map<String, Object>>read(json, "$"))
        .containsOnlyKeys(
            "eventId",
            "eventType",
            "eventVersion",
            "occurredAt",
            "restaurantId",
            "correlationId",
            "payload");
    assertThat(JsonPath.<Map<String, Object>>read(json, "$.payload"))
        .containsOnlyKeys(
            "orderId",
            "tableId",
            "tableLabel",
            "sessionId",
            "totalMinorUnits",
            "currency",
            "lines");
    assertThat(JsonPath.<Map<String, Object>>read(json, "$.payload.lines[1]"))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "lineNumber",
                2,
                "menuItemId",
                beer.id().toString(),
                "name",
                "Beer",
                "unitPriceMinorUnits",
                435,
                "quantity",
                1,
                "station",
                "BAR"));
    assertThat(JsonPath.<String>read(json, "$.payload.sessionId"))
        .isEqualTo(customer.session().id().toString());
    assertThat(JsonPath.<String>read(json, "$.payload.tableLabel"))
        .isEqualTo(
            tables
                .findByIdAndRestaurantId(customer.session().tableId(), restaurant.id())
                .orElseThrow()
                .label());
    assertThat(JsonPath.<String>read(json, "$.correlationId")).isEqualTo(orderId.toString());
    assertThat(JsonPath.<String>read(json, "$.restaurantId")).isEqualTo(restaurant.id().toString());
    assertThat(Instant.parse(JsonPath.read(json, "$.occurredAt")))
        .isEqualTo(
            orders.findByIdAndRestaurantId(orderId, restaurant.id()).orElseThrow().createdAt());
    assertThat(JsonPath.<String>read(json, "$.payload.orderId")).isEqualTo(orderId.toString());
    assertThat(JsonPath.<String>read(json, "$.payload.tableId"))
        .isEqualTo(customer.session().tableId().toString());
    assertThat(JsonPath.<Integer>read(json, "$.payload.totalMinorUnits")).isEqualTo(1735);
    assertThat(JsonPath.<String>read(json, "$.payload.currency")).isEqualTo("EUR");
    assertThat(JsonPath.<List<String>>read(json, "$.payload.lines[*].station"))
        .containsExactly("KITCHEN", "BAR");
    assertThat(JsonPath.<Integer>read(json, "$.payload.lines[0].unitPriceMinorUnits"))
        .isEqualTo(650);
  }

  @Test
  void create_sameKeyAgain_returnsTheFirstResponseAndCreatesNothing() throws Exception {
    String key = key();
    var first = create(customer, key, body(soup, 1)).andReturn().getResponse();

    // Neither a later price change nor a later status may alter the replayed response.
    var changed = menu.findByIdAndRestaurantId(soup.id(), restaurant.id()).orElseThrow();
    changed.update(
        restaurant,
        new MenuItem.Details("Soup", null, "Mains", Money.of("99", EUR), Station.KITCHEN));
    changed.markSoldOut();
    menu.save(changed);
    jdbc.update("update orders set status = 'PAID' where id = ?", idOf(first.getContentAsString()));

    var replay = create(customer, key, body(soup, 1)).andReturn().getResponse();

    assertThat(replay.getStatus()).isEqualTo(201);
    assertThat(replay.getContentAsString()).isEqualTo(first.getContentAsString());
    assertThat(replay.getHeader(HttpHeaders.LOCATION))
        .isEqualTo(first.getHeader(HttpHeaders.LOCATION));
    assertThat(ordersOf(customer.session())).isEqualTo(1);
    assertThat(outboxRows(idOf(first.getContentAsString()))).hasSize(1);
  }

  @Test
  void create_sameKeyForADifferentOrder_isRefused() throws Exception {
    String key = key();
    create(customer, key, body(soup, 1)).andExpect(status().isCreated());

    create(customer, key, body(soup, 2))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.type").value("urn:tableflow:problem:idempotency-key-reused"));

    assertThat(ordersOf(customer.session())).isEqualTo(1);
  }

  @Test
  void create_sameKeyFromAnotherSitting_isASeparateOrder() throws Exception {
    String key = key();
    var neighbour = customerOf(restaurant);
    var first = create(customer, key, body(soup, 1)).andReturn().getResponse();

    var second = create(neighbour, key, body(soup, 1)).andReturn().getResponse();

    assertThat(second.getStatus()).isEqualTo(201);
    assertThat(idOf(second.getContentAsString())).isNotEqualTo(idOf(first.getContentAsString()));
  }

  @Test
  void create_manyRequestsWithOneKeyAtOnce_createExactlyOneOrder() throws Exception {
    String key = key();
    String body = body(soup, 1, beer, 1);
    var start = new CountDownLatch(1);
    try (var threads = Executors.newFixedThreadPool(8)) {
      List<CompletableFuture<String>> attempts = new ArrayList<>();
      for (int i = 0; i < 8; i++) {
        attempts.add(
            CompletableFuture.supplyAsync(
                () -> {
                  try {
                    start.await();
                    var response = create(customer, key, body).andReturn().getResponse();
                    assertThat(response.getStatus()).isEqualTo(201);
                    return response.getContentAsString();
                  } catch (Exception e) {
                    throw new IllegalStateException(e);
                  }
                },
                threads));
      }
      start.countDown();

      var responses = attempts.stream().map(CompletableFuture::join).distinct().toList();

      assertThat(responses).hasSize(1);
      assertThat(ordersOf(customer.session())).isEqualTo(1);
      assertThat(outboxRows(idOf(responses.getFirst()))).hasSize(1);
    }
  }

  @Test
  void create_oneKeyForDifferentOrdersAtOnce_createsOneAndRefusesTheOthers() throws Exception {
    String key = key();
    var start = new CountDownLatch(1);
    try (var threads = Executors.newFixedThreadPool(6)) {
      List<CompletableFuture<Integer>> attempts = new ArrayList<>();
      for (int quantity = 1; quantity <= 6; quantity++) {
        String body = body(soup, quantity);
        attempts.add(
            CompletableFuture.supplyAsync(
                () -> {
                  try {
                    start.await();
                    return create(customer, key, body).andReturn().getResponse().getStatus();
                  } catch (Exception e) {
                    throw new IllegalStateException(e);
                  }
                },
                threads));
      }
      start.countDown();

      assertThat(attempts.stream().map(CompletableFuture::join))
          .containsOnlyOnce(201)
          .containsOnly(201, 422);
      assertThat(ordersOf(customer.session())).isEqualTo(1);
    }
  }

  @Test
  void orders_staff_areForbidden() throws Exception {
    var staff =
        org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
            .authentication(
                org.springframework.security.authentication.UsernamePasswordAuthenticationToken
                    .authenticated(
                        "staff",
                        null,
                        List.of(
                            new org.springframework.security.core.authority.SimpleGrantedAuthority(
                                "ROLE_ADMIN"))));

    mvc.perform(post("/api/v1/orders").with(staff)).andExpect(status().isForbidden());
    mvc.perform(get("/api/v1/orders/{id}", UUID.randomUUID()).with(staff))
        .andExpect(status().isForbidden());
  }

  @Test
  void create_unorderableItem_isRefusedAndNothingIsWritten() throws Exception {
    var soldOut = item(restaurant, "Gone", "5", Station.KITCHEN);
    soldOut.markSoldOut();
    menu.save(soldOut);
    var archived = item(restaurant, "Old", "5", Station.KITCHEN);
    archived.archive(Instant.now());
    menu.save(archived);
    var foreign = item(newRestaurant(), "Theirs", "5", Station.KITCHEN);
    long eventsBefore = eventsOf(restaurant);

    for (UUID itemId : List.of(soldOut.id(), archived.id(), foreign.id(), UUID.randomUUID())) {
      // A good line beside the bad one must not be saved either.
      var body =
          "{\"items\":[{\"menuItemId\":\"%s\",\"quantity\":1},{\"menuItemId\":\"%s\",\"quantity\":1}]}"
              .formatted(soup.id(), itemId);
      create(customer, key(), body)
          .andExpect(status().isUnprocessableEntity())
          .andExpect(jsonPath("$.type").value("urn:tableflow:problem:business-rule"));
    }

    assertThat(ordersOf(customer.session())).isZero();
    assertThat(eventsOf(restaurant)).isEqualTo(eventsBefore);
    assertThat(keysOf(customer.session())).isZero();
  }

  @Test
  void create_failedRequest_leavesTheKeyUsable() throws Exception {
    String key = key();
    create(customer, key, body(soup, 1, soup, 1)).andExpect(status().isUnprocessableEntity());

    create(customer, key, body(soup, 2)).andExpect(status().isCreated());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{}",
        "{\"items\":[]}",
        "{\"items\":[null]}",
        "{\"items\":[{\"quantity\":1}]}",
        "{\"items\":[{\"menuItemId\":\"9f0c3a52-1111-4222-8333-944444444444\"}]}",
        "{\"items\":[{\"menuItemId\":\"9f0c3a52-1111-4222-8333-944444444444\",\"quantity\":0}]}",
        "{\"items\":[{\"menuItemId\":\"9f0c3a52-1111-4222-8333-944444444444\",\"quantity\":100}]}",
        "{\"items\":[{\"menuItemId\":\"x\",\"quantity\":1}]}",
        "{\"items\":[{\"menuItemId\":\"9f0c3a52-1111-4222-8333-944444444444\",\"quantity\":1.9}]}"
      })
  void create_invalidBody_isABadRequest(String body) throws Exception {
    create(customer, key(), body).andExpect(status().isBadRequest());
  }

  @Test
  void create_moreThanFiftyLines_isABadRequest() throws Exception {
    var line = "{\"menuItemId\":\"%s\",\"quantity\":1}".formatted(soup.id());
    var body = "{\"items\":[" + String.join(",", java.util.Collections.nCopies(51, line)) + "]}";

    create(customer, key(), body).andExpect(status().isBadRequest());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "short-key-15-ch",
        "sixteen but spaced",
        "key;drop-sixteen-chars",
        "a1234567890123456789012345678901234567890123456789012345678901234"
      })
  void create_unusableIdempotencyKey_isABadRequest(String key) throws Exception {
    create(customer, key, body(soup, 1)).andExpect(status().isBadRequest());

    assertThat(ordersOf(customer.session())).isZero();
  }

  @Test
  void create_withoutIdempotencyKey_isABadRequest() throws Exception {
    mvc.perform(
            post("/api/v1/orders")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(soup, 1)))
        .andExpect(status().isBadRequest());
  }

  @Test
  void create_afterTheTableClosed_isUnauthorized() throws Exception {
    var session =
        sessions.findByIdAndRestaurantId(customer.session().id(), restaurant.id()).orElseThrow();
    session.close(Instant.now());
    sessions.save(session);

    create(customer, key(), body(soup, 1)).andExpect(status().isUnauthorized());
  }

  @Test
  void read_orderOfTheSitting_showsItsCurrentStatus() throws Exception {
    UUID id =
        idOf(create(customer, key(), body(soup, 1)).andReturn().getResponse().getContentAsString());
    jdbc.update("update orders set status = 'PAID' where id = ?", id);

    read(customer, id)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("PAID"))
        .andExpect(jsonPath("$.lines[0].name").value("Soup"));
  }

  @Test
  void read_orderOfAnotherSittingOrRestaurant_isNotFound() throws Exception {
    UUID id =
        idOf(create(customer, key(), body(soup, 1)).andReturn().getResponse().getContentAsString());

    read(customerOf(restaurant), id).andExpect(status().isNotFound());
    read(customerOf(newRestaurant()), id).andExpect(status().isNotFound());
    read(customer, UUID.randomUUID()).andExpect(status().isNotFound());
  }

  @Test
  void orders_anonymous_isUnauthorized() throws Exception {
    mvc.perform(post("/api/v1/orders")).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/v1/orders/{id}", UUID.randomUUID())).andExpect(status().isUnauthorized());
  }

  private ResultActions create(Customer as, String key, String body) throws Exception {
    return mvc.perform(request(as, key, body));
  }

  private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request(
      Customer as, String key, String body) {
    return post("/api/v1/orders")
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + as.token())
        .header("Idempotency-Key", key)
        .contentType(MediaType.APPLICATION_JSON)
        .content(body);
  }

  private ResultActions read(Customer as, UUID orderId) throws Exception {
    return mvc.perform(
        get("/api/v1/orders/{id}", orderId)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + as.token()));
  }

  private static String key() {
    return UUID.randomUUID().toString();
  }

  private static UUID idOf(String orderJson) {
    return UUID.fromString(JsonPath.read(orderJson, "$.id"));
  }

  private static String body(MenuItem item, int quantity) {
    return "{\"items\":[%s]}".formatted(line(item, quantity));
  }

  private static String body(MenuItem first, int firstQuantity, MenuItem second, int quantity) {
    return "{\"items\":[%s,%s]}".formatted(line(first, firstQuantity), line(second, quantity));
  }

  private static String line(MenuItem item, int quantity) {
    return "{\"menuItemId\":\"%s\",\"quantity\":%d}".formatted(item.id(), quantity);
  }

  private List<Map<String, Object>> outboxRows(UUID orderId) {
    return jdbc.queryForList("select * from outbox_event where aggregate_id = ?", orderId);
  }

  private long eventsOf(Restaurant of) {
    return jdbc.queryForObject(
        "select count(*) from outbox_event where restaurant_id = ?", Long.class, of.id());
  }

  private long ordersOf(TableSession session) {
    return jdbc.queryForObject(
        "select count(*) from orders where session_id = ?", Long.class, session.id());
  }

  private long keysOf(TableSession session) {
    return jdbc.queryForObject(
        "select count(*) from order_idempotency where session_id = ?", Long.class, session.id());
  }

  private Restaurant newRestaurant() {
    return restaurants.save(
        Restaurant.register(UUID.randomUUID(), "Chez Test", EUR, Instant.now()));
  }

  private Customer customerOf(Restaurant of) {
    var table = tables.save(DiningTable.of(UUID.randomUUID(), of, "T-" + UUID.randomUUID()));
    var session = sessions.save(TableSession.open(UUID.randomUUID(), table, Instant.now()));
    var token =
        tokens.issueSessionToken(
            new SessionGrant(of.id(), table.id(), session.id(), Instant.now().plusSeconds(600)));
    return new Customer(token, session);
  }

  private MenuItem item(Restaurant of, String name, String price, Station station) {
    var details = new MenuItem.Details(name, null, "Mains", Money.of(price, EUR), station);
    return menu.save(MenuItem.of(UUID.randomUUID(), of, details));
  }
}
