package com.tableflow.order.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tableflow.order.application.CustomerAuthenticator;
import com.tableflow.order.application.SessionPolicy;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

/** Who may call what. Anything not listed is refused. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({TableTokenProperties.class, StaffStubProperties.class})
public class SecurityConfiguration {

  private static final String CUSTOMER = "CUSTOMER";
  private static final String ADMIN = "ADMIN";
  private static final String WAITER = "WAITER";
  private static final String KITCHEN = "KITCHEN";

  @Bean
  SessionPolicy sessionPolicy(TableTokenProperties properties) {
    return new SessionPolicy(properties.lifetime());
  }

  @Bean
  SecurityFilterChain securityFilterChain(
      HttpSecurity http,
      CustomerAuthenticator customers,
      StaffStubProperties staffStub,
      TableTokenProperties tokenKeys,
      @Value("${server.address:}") String serverAddress,
      ObjectMapper objectMapper)
      throws Exception {
    StaffStubGuard.check(staffStub, tokenKeys, serverAddress);
    var problems = new ProblemResponses(objectMapper);
    // The filters are not beans: as beans they would also run outside this chain.
    return http
        // Stateless, token-authenticated API: no cookie that another site could use.
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .httpBasic(AbstractHttpConfigurer::disable)
        .formLogin(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .addFilterBefore(
            new TableTokenAuthenticationFilter(customers, problems), AuthorizationFilter.class)
        .addFilterBefore(new StaffStubAuthenticationFilter(staffStub), AuthorizationFilter.class)
        .exceptionHandling(
            errors ->
                errors
                    .authenticationEntryPoint(problems.unauthorized())
                    .accessDeniedHandler(problems.forbidden()))
        .authorizeHttpRequests(
            rules ->
                rules
                    .dispatcherTypeMatchers(DispatcherType.ERROR)
                    .permitAll()
                    .requestMatchers(
                        HttpMethod.GET, "/actuator/health", "/actuator/health/**", "/actuator/info")
                    .permitAll()
                    .requestMatchers(HttpMethod.POST, "/api/v1/table-sessions/tokens")
                    .permitAll()
                    // Before the staff rule for one session, which would match it too.
                    .requestMatchers(HttpMethod.GET, "/api/v1/table-sessions/current")
                    .hasRole(CUSTOMER)
                    .requestMatchers(
                        HttpMethod.POST, "/api/v1/table-sessions", "/api/v1/table-sessions/*/close")
                    .hasAnyRole(ADMIN, WAITER)
                    .requestMatchers(
                        HttpMethod.GET, "/api/v1/table-sessions/*", "/api/v1/tables/*/session")
                    .hasAnyRole(ADMIN, WAITER)
                    .requestMatchers(HttpMethod.GET, "/api/v1/tables/*/code")
                    .hasRole(ADMIN)
                    .requestMatchers(HttpMethod.GET, "/api/v1/menu", "/api/v1/orders/*")
                    .hasRole(CUSTOMER)
                    .requestMatchers(HttpMethod.POST, "/api/v1/orders")
                    .hasRole(CUSTOMER)
                    .requestMatchers(HttpMethod.GET, "/api/v1/menu/items", "/api/v1/menu/items/*")
                    .hasAnyRole(ADMIN, WAITER, KITCHEN)
                    .requestMatchers(HttpMethod.PUT, "/api/v1/menu/items/*/availability")
                    .hasAnyRole(ADMIN, KITCHEN)
                    .requestMatchers(HttpMethod.POST, "/api/v1/menu/items")
                    .hasRole(ADMIN)
                    .requestMatchers(HttpMethod.PUT, "/api/v1/menu/items/*")
                    .hasRole(ADMIN)
                    .requestMatchers(HttpMethod.DELETE, "/api/v1/menu/items/*")
                    .hasRole(ADMIN)
                    .anyRequest()
                    .denyAll())
        .build();
  }
}
