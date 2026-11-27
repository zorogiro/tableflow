package com.tableflow.order.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import com.tableflow.order.application.CustomerAuthenticator;
import com.tableflow.order.application.TraceId;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.CannotCreateTransactionException;

/** A database failure while checking a session, which an integration test cannot force. */
class TableTokenAuthenticationFilterTest {

  static RuntimeException[] databaseFailures() {
    return new RuntimeException[] {
      new CannotCreateTransactionException("pool exhausted"), new QueryTimeoutException("slow")
    };
  }

  @ParameterizedTest
  @MethodSource("databaseFailures")
  void filter_sessionCannotBeChecked_answersServiceUnavailableAndStops(RuntimeException failure)
      throws Exception {
    var authenticator = mock(CustomerAuthenticator.class);
    when(authenticator.authenticate("token")).thenThrow(failure);
    var filter =
        new TableTokenAuthenticationFilter(authenticator, new ProblemResponses(new ObjectMapper()));
    var request = new MockHttpServletRequest("GET", "/api/v1/table-sessions/current");
    request.addHeader("Authorization", "Bearer token");
    request.setAttribute(TraceId.REQUEST_ATTRIBUTE, "trace-7");
    var response = new MockHttpServletResponse();
    var chain = new MockFilterChain();

    filter.doFilter(request, response, chain);

    assertThat(response.getStatus()).isEqualTo(503);
    assertThat(response.getContentType()).startsWith("application/problem+json");
    assertThat(JsonPath.<String>read(response.getContentAsString(), "$.type"))
        .isEqualTo("urn:tableflow:problem:service-unavailable");
    assertThat(response.getContentAsString()).contains("trace-7").doesNotContain("pool", "slow");
    assertThat(chain.getRequest()).as("the request goes no further").isNull();
  }
}
