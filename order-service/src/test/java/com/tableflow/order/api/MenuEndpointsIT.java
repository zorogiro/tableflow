package com.tableflow.order.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.tableflow.order.application.DiningTableRepository;
import com.tableflow.order.application.MenuItemRepository;
import com.tableflow.order.application.RestaurantRepository;
import com.tableflow.order.application.SessionGrant;
import com.tableflow.order.application.TableSessionRepository;
import com.tableflow.order.application.TableTokens;
import com.tableflow.order.application.security.StaffPrincipal;
import com.tableflow.order.domain.DiningTable;
import com.tableflow.order.domain.MenuItem;
import com.tableflow.order.domain.Money;
import com.tableflow.order.domain.Restaurant;
import com.tableflow.order.domain.Station;
import com.tableflow.order.domain.TableSession;
import com.tableflow.testsupport.PostgresTestConfiguration;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** The menu API through the real security filters and database. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestConfiguration.class)
class MenuEndpointsIT {

  private static final Currency EUR = Currency.getInstance("EUR");

  @Autowired private MockMvc mvc;
  @Autowired private RestaurantRepository restaurants;
  @Autowired private DiningTableRepository tables;
  @Autowired private TableSessionRepository sessions;
  @Autowired private MenuItemRepository menu;
  @Autowired private TableTokens tokens;

  private Restaurant restaurant;
  private String customerToken;

  @BeforeEach
  void aRestaurantWithAnOpenTable() {
    restaurant = newRestaurant();
    customerToken = customerOf(restaurant);
  }

  // The customer's menu

  @Test
  void menu_items_areGroupedByCategoryInMenuOrder() throws Exception {
    var soup = item("Starters", "Soup", "6.5");
    item("Drinks", "Water", "0");
    item("Starters", "Bread", "3.10");
    item("Drinks", "Beer", "4.35");

    customerMenu("")
        .andExpect(status().isOk())
        .andExpect(
            jsonPath("$.categories[*].name", org.hamcrest.Matchers.contains("Drinks", "Starters")))
        .andExpect(
            jsonPath(
                "$.categories[0].items[*].name", org.hamcrest.Matchers.contains("Beer", "Water")))
        .andExpect(
            jsonPath(
                "$.categories[1].items[*].name", org.hamcrest.Matchers.contains("Bread", "Soup")))
        .andExpect(jsonPath("$.categories[1].items[1].id").value(soup.id().toString()))
        // Money is text, with its two decimals and the restaurant's currency.
        .andExpect(jsonPath("$.categories[1].items[1].price.amount").value("6.50"))
        .andExpect(jsonPath("$.categories[1].items[1].price.currency").value("EUR"))
        .andExpect(jsonPath("$.categories[1].items[1].available").value(true))
        .andExpect(jsonPath("$.categories[1].items[1].station").doesNotExist())
        .andExpect(jsonPath("$.page").value(0))
        .andExpect(jsonPath("$.size").value(50))
        .andExpect(jsonPath("$.totalItems").value(4))
        .andExpect(jsonPath("$.totalPages").value(1));
  }

  @Test
  void menu_pages_cutOverItemsWithoutGapOrOverlap() throws Exception {
    for (String name : List.of("A", "B", "C")) {
      item("Drinks", name, "1");
    }
    item("Starters", "D", "1");

    customerMenu("?page=0&size=2")
        .andExpect(
            jsonPath("$.categories[*].items[*].name", org.hamcrest.Matchers.contains("A", "B")))
        .andExpect(jsonPath("$.totalPages").value(2));
    customerMenu("?page=1&size=2")
        .andExpect(
            jsonPath("$.categories[*].name", org.hamcrest.Matchers.contains("Drinks", "Starters")))
        .andExpect(
            jsonPath("$.categories[*].items[*].name", org.hamcrest.Matchers.contains("C", "D")));
    customerMenu("?page=2&size=2").andExpect(jsonPath("$.categories").isEmpty());
  }

  @Test
  void menu_showsOnlyTheCustomersRestaurant_marksSoldOutAndHidesArchived() throws Exception {
    var soldOut = item("Mains", "Stew", "12");
    var archived = item("Mains", "Old dish", "9");
    soldOut.markSoldOut();
    menu.save(soldOut);
    archived.archive(Instant.now());
    menu.save(archived);
    var other = newRestaurant();
    menu.save(menuItem(other, "Mains", "Their dish", "10"));

    customerMenu("")
        .andExpect(jsonPath("$.totalItems").value(1))
        .andExpect(jsonPath("$.categories[0].items[0].name").value("Stew"))
        .andExpect(jsonPath("$.categories[0].items[0].available").value(false));
  }

  @ParameterizedTest
  @ValueSource(strings = {"?size=0", "?size=101", "?page=-1", "?page=10001", "?size=ten"})
  void menu_invalidPaging_isABadRequest(String query) throws Exception {
    customerMenu(query)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.type").value("urn:tableflow:problem:bad-request"));
  }

  @Test
  void menu_largestPageSize_isAccepted() throws Exception {
    customerMenu("?size=100").andExpect(status().isOk());
  }

  // Managing items

  @Test
  void add_validItem_createsItWithALocation() throws Exception {
    var result =
        add(body("Tart", "Desserts", "5.25", "PASTRY"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.name").value("Tart"))
            .andExpect(jsonPath("$.price.amount").value("5.25"))
            .andExpect(jsonPath("$.station").value("PASTRY"))
            .andExpect(jsonPath("$.available").value(true))
            .andExpect(jsonPath("$.version").value(0))
            .andReturn();

    String id = JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION))
        .isEqualTo("/api/v1/menu/items/" + id);
    assertThat(menu.findByIdAndRestaurantId(UUID.fromString(id), restaurant.id()))
        .get()
        .extracting(MenuItem::price)
        .isEqualTo(Money.of("5.25", EUR));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{}",
        "{\"name\":\" \",\"category\":\"C\",\"price\":1,\"station\":\"BAR\"}",
        "{\"name\":\"N\",\"category\":\"C\",\"price\":-1,\"station\":\"BAR\"}",
        "{\"name\":\"N\",\"category\":\"C\",\"price\":1.005,\"station\":\"BAR\"}",
        "{\"name\":\"N\",\"category\":\"C\",\"price\":1E+999999999,\"station\":\"BAR\"}",
        "{\"name\":\"N\",\"category\":\"C\",\"price\":10000000000,\"station\":\"BAR\"}",
        "{\"name\":\"N\",\"category\":\"C\",\"price\":1,\"station\":\"ROOF\"}",
        "{\"name\":\"N\",\"category\":\"C\",\"price\":1,\"station\":1}",
        "{\"name\":\"a\\u0000b\",\"category\":\"C\",\"price\":1,\"station\":\"BAR\"}",
        "{\"name\":\"N\",\"category\":\"a\\nb\",\"price\":1,\"station\":\"BAR\"}",
        "{\"name\":\"N\",\"category\":\"C\",\"description\":\"a\\u0000\",\"price\":1,\"station\":\"BAR\"}",
        "{\"name\":\"N\",\"category\":\"C\",\"station\":\"BAR\"}"
      })
  void add_invalidItem_isABadRequest(String body) throws Exception {
    add(body).andExpect(status().isBadRequest());
  }

  @Test
  void add_descriptionOnSeveralLines_isAccepted() throws Exception {
    add("{\"name\":\"N\",\"category\":\"C\",\"description\":\"one\\ntwo\\ttab\",\"price\":1,\"station\":\"BAR\"}")
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.description").value("one\ntwo\ttab"));
  }

  /** A Unicode space passes the request checks; the domain still sees an empty name. */
  @Test
  void add_nameOfUnicodeSpacesOnly_breaksAMenuRule() throws Exception {
    add(body("\u2003", "C", "1", "BAR"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.type").value("urn:tableflow:problem:business-rule"));
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "-1 | C | N | KITCHEN",
        "1.005 | C | N | KITCHEN",
        "1 | ' ' | N | KITCHEN",
        "1 | C | ' ' | KITCHEN",
        "1 | C | N | ROOF"
      })
  void update_invalidItem_isABadRequestAndChangesNothing(
      String price, String category, String name, String station) throws Exception {
    var item = item("Mains", "Stew", "12");
    var invalid =
        "{\"version\":0,\"name\":\"%s\",\"category\":\"%s\",\"price\":%s,\"station\":\"%s\"}"
            .formatted(name, category, price, station);

    mvc.perform(json(put("/api/v1/menu/items/{id}", item.id()), invalid).with(admin()))
        .andExpect(status().isBadRequest());

    assertThat(menu.findByIdAndRestaurantId(item.id(), restaurant.id()))
        .get()
        .extracting(MenuItem::name)
        .isEqualTo("Stew");
  }

  @Test
  void add_staffOfARestaurantThatDoesNotExist_isNotFound() throws Exception {
    mvc.perform(
            json(post("/api/v1/menu/items"), body("Tart", "Desserts", "5", "PASTRY"))
                .with(staff(UUID.randomUUID(), "ADMIN")))
        .andExpect(status().isNotFound());
  }

  @Test
  void list_staff_seesEveryItemOnTheMenuWithVersions() throws Exception {
    item("B", "Second", "2");
    item("A", "First", "1");

    mvc.perform(get("/api/v1/menu/items?size=10").with(admin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[*].name", org.hamcrest.Matchers.contains("First", "Second")))
        .andExpect(jsonPath("$.items[0].version").value(0))
        .andExpect(jsonPath("$.totalItems").value(2))
        .andExpect(jsonPath("$.size").value(10));
  }

  @Test
  void update_currentVersion_replacesTheItemAndMovesTheVersionOn() throws Exception {
    var item = item("Mains", "Stew", "12");

    update(item.id(), 0, "Lamb stew", "14.50")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Lamb stew"))
        .andExpect(jsonPath("$.price.amount").value("14.50"))
        .andExpect(jsonPath("$.version").value(1));

    mvc.perform(get("/api/v1/menu/items/{id}", item.id()).with(admin()))
        .andExpect(jsonPath("$.name").value("Lamb stew"))
        .andExpect(jsonPath("$.version").value(1));
  }

  @Test
  void update_staleVersion_isAConflictAndChangesNothing() throws Exception {
    var item = item("Mains", "Stew", "12");
    update(item.id(), 0, "First change", "13").andExpect(status().isOk());

    update(item.id(), 0, "Second change", "99")
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value("urn:tableflow:problem:stale-version"));

    assertThat(menu.findByIdAndRestaurantId(item.id(), restaurant.id()))
        .get()
        .extracting(MenuItem::name)
        .isEqualTo("First change");
  }

  @Test
  void update_missingVersion_isABadRequest() throws Exception {
    var item = item("Mains", "Stew", "12");

    mvc.perform(
            json(put("/api/v1/menu/items/{id}", item.id()), body("N", "C", "1", "BAR"))
                .with(admin()))
        .andExpect(status().isBadRequest());
  }

  @Test
  void availability_soldOutThenBack_isShownToCustomers() throws Exception {
    var item = item("Mains", "Stew", "12");

    availability(item.id(), "false").andExpect(jsonPath("$.available").value(false));
    customerMenu("").andExpect(jsonPath("$.categories[0].items[0].available").value(false));

    availability(item.id(), "true").andExpect(jsonPath("$.available").value(true));
    customerMenu("").andExpect(jsonPath("$.categories[0].items[0].available").value(true));
  }

  @Test
  void availability_missingValue_isABadRequest() throws Exception {
    var item = item("Mains", "Stew", "12");

    mvc.perform(json(put("/api/v1/menu/items/{id}/availability", item.id()), "{}").with(admin()))
        .andExpect(status().isBadRequest());
  }

  @Test
  void remove_item_takesItOffTheMenuButKeepsTheRow() throws Exception {
    var item = item("Mains", "Stew", "12");

    mvc.perform(delete("/api/v1/menu/items/{id}", item.id()).with(admin()))
        .andExpect(status().isNoContent());

    customerMenu("").andExpect(jsonPath("$.totalItems").value(0));
    mvc.perform(get("/api/v1/menu/items/{id}", item.id()).with(admin()))
        .andExpect(status().isNotFound());
    update(item.id(), 1, "Back", "1").andExpect(status().isNotFound());
    availability(item.id(), "true").andExpect(status().isNotFound());
    mvc.perform(delete("/api/v1/menu/items/{id}", item.id()).with(admin()))
        .andExpect(status().isNotFound());
    assertThat(menu.findByIdAndRestaurantId(item.id(), restaurant.id()))
        .get()
        .satisfies(
            kept -> {
              assertThat(kept.archivedAt()).isPresent();
              assertThat(kept.isAvailable()).isFalse();
            });
  }

  @Test
  void anotherRestaurantsItem_cannotBeReadChangedOrRemoved() throws Exception {
    var other = newRestaurant();
    var theirs = menu.save(menuItem(other, "Mains", "Their dish", "10"));

    mvc.perform(get("/api/v1/menu/items/{id}", theirs.id()).with(admin()))
        .andExpect(status().isNotFound());
    update(theirs.id(), 0, "Taken over", "1").andExpect(status().isNotFound());
    availability(theirs.id(), "false").andExpect(status().isNotFound());
    mvc.perform(delete("/api/v1/menu/items/{id}", theirs.id()).with(admin()))
        .andExpect(status().isNotFound());

    assertThat(menu.findByIdAndRestaurantId(theirs.id(), other.id()))
        .get()
        .satisfies(
            kept -> {
              assertThat(kept.name()).isEqualTo("Their dish");
              assertThat(kept.isAvailable()).isTrue();
              assertThat(kept.archivedAt()).isEmpty();
            });
  }

  // Roles

  @ParameterizedTest
  @CsvSource({
    "WAITER, GET, /api/v1/menu/items, 200",
    "KITCHEN, GET, /api/v1/menu/items, 200",
    "WAITER, POST, /api/v1/menu/items, 403",
    "KITCHEN, POST, /api/v1/menu/items, 403",
    "WAITER, PUT, /api/v1/menu/items/{id}, 403",
    "KITCHEN, PUT, /api/v1/menu/items/{id}, 403",
    "WAITER, DELETE, /api/v1/menu/items/{id}, 403",
    "KITCHEN, DELETE, /api/v1/menu/items/{id}, 403",
    "WAITER, PUT, /api/v1/menu/items/{id}/availability, 403",
    "KITCHEN, PUT, /api/v1/menu/items/{id}/availability, 200",
    "ADMIN, GET, /api/v1/menu, 403"
  })
  void staffRole_isLimitedToItsActions(String role, String method, String path, int expected)
      throws Exception {
    var item = item("Mains", "Stew", "12");

    mvc.perform(
            json(
                    MockMvcRequestBuilders.request(
                        HttpMethod.valueOf(method), path.replace("{id}", item.id().toString())),
                    "{\"available\":false}")
                .with(staff(restaurant.id(), role)))
        .andExpect(status().is(expected));
  }

  @ParameterizedTest
  @CsvSource({
    "GET, /api/v1/menu/items",
    "POST, /api/v1/menu/items",
    "GET, /api/v1/menu/items/9f0c3a52-1111-4222-8333-944444444444",
    "PUT, /api/v1/menu/items/9f0c3a52-1111-4222-8333-944444444444",
    "PUT, /api/v1/menu/items/9f0c3a52-1111-4222-8333-944444444444/availability",
    "DELETE, /api/v1/menu/items/9f0c3a52-1111-4222-8333-944444444444"
  })
  void customer_mayNotManageTheMenu(String method, String path) throws Exception {
    mvc.perform(
            MockMvcRequestBuilders.request(HttpMethod.valueOf(method), path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
        .andExpect(status().isForbidden());
  }

  @ParameterizedTest
  @CsvSource({
    "GET, /api/v1/menu",
    "GET, /api/v1/menu/items",
    "POST, /api/v1/menu/items",
    "GET, /api/v1/menu/items/9f0c3a52-1111-4222-8333-944444444444",
    "PUT, /api/v1/menu/items/9f0c3a52-1111-4222-8333-944444444444",
    "PUT, /api/v1/menu/items/9f0c3a52-1111-4222-8333-944444444444/availability",
    "DELETE, /api/v1/menu/items/9f0c3a52-1111-4222-8333-944444444444"
  })
  void menuEndpoint_anonymous_isUnauthorized(String method, String path) throws Exception {
    mvc.perform(MockMvcRequestBuilders.request(HttpMethod.valueOf(method), path))
        .andExpect(status().isUnauthorized())
        .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
  }

  private ResultActions customerMenu(String query) throws Exception {
    return mvc.perform(
        get("/api/v1/menu" + query).header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken));
  }

  private ResultActions add(String body) throws Exception {
    return mvc.perform(json(post("/api/v1/menu/items"), body).with(admin()));
  }

  private ResultActions update(UUID id, long version, String name, String price) throws Exception {
    var body =
        "{\"version\":%d,\"name\":\"%s\",\"category\":\"Mains\",\"price\":\"%s\",\"station\":\"KITCHEN\"}"
            .formatted(version, name, price);
    return mvc.perform(json(put("/api/v1/menu/items/{id}", id), body).with(admin()));
  }

  private ResultActions availability(UUID id, String available) throws Exception {
    return mvc.perform(
        json(put("/api/v1/menu/items/{id}/availability", id), "{\"available\":" + available + "}")
            .with(admin()));
  }

  private static String body(String name, String category, String price, String station) {
    return "{\"name\":\"%s\",\"category\":\"%s\",\"price\":%s,\"station\":\"%s\"}"
        .formatted(name, category, price, station);
  }

  private static MockHttpServletRequestBuilder json(
      MockHttpServletRequestBuilder request, String body) {
    return request.contentType(MediaType.APPLICATION_JSON).content(body);
  }

  private RequestPostProcessor admin() {
    return staff(restaurant.id(), "ADMIN");
  }

  private static RequestPostProcessor staff(UUID restaurantId, String role) {
    return authentication(
        UsernamePasswordAuthenticationToken.authenticated(
            new StaffPrincipal(restaurantId),
            null,
            List.of(new SimpleGrantedAuthority("ROLE_" + role))));
  }

  private Restaurant newRestaurant() {
    return restaurants.save(
        Restaurant.register(UUID.randomUUID(), "Chez Test", EUR, Instant.now()));
  }

  private String customerOf(Restaurant of) {
    var table = tables.save(DiningTable.of(UUID.randomUUID(), of, "T-" + UUID.randomUUID()));
    var session = sessions.save(TableSession.open(UUID.randomUUID(), table, Instant.now()));
    return tokens.issueSessionToken(
        new SessionGrant(of.id(), table.id(), session.id(), Instant.now().plusSeconds(600)));
  }

  private MenuItem item(String category, String name, String price) {
    return menu.save(menuItem(restaurant, category, name, price));
  }

  private static MenuItem menuItem(Restaurant of, String category, String name, String price) {
    var details = new MenuItem.Details(name, null, category, Money.of(price, EUR), Station.KITCHEN);
    return MenuItem.of(UUID.randomUUID(), of, details);
  }
}
