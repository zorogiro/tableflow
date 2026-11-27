package com.tableflow.order.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.tableflow.order.application.TraceId;
import com.tableflow.order.domain.BusinessRuleException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Errors no table session endpoint can be made to raise on demand. */
@ExtendWith(OutputCaptureExtension.class)
class ApiExceptionHandlerTest {

  private final MockMvc mvc =
      MockMvcBuilders.standaloneSetup(new FailingController())
          .setControllerAdvice(new ApiExceptionHandler())
          .build();

  @Test
  void businessRule_isUnprocessableWithItsMessage() throws Exception {
    mvc.perform(get("/rule").requestAttr(TraceId.REQUEST_ATTRIBUTE, "trace-9"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.type").value("urn:tableflow:problem:business-rule"))
        .andExpect(jsonPath("$.detail").value("No free lunch"))
        .andExpect(jsonPath("$.traceId").value("trace-9"));
  }

  @Test
  void lockNotAcquired_isAConflictToRetry() throws Exception {
    mvc.perform(get("/locked"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value("urn:tableflow:problem:concurrent-change"));
  }

  @Test
  void unexpectedError_isAnInternalErrorThatRevealsNothing(CapturedOutput output) throws Exception {
    var body =
        mvc.perform(get("/broken"))
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.type").value("urn:tableflow:problem:internal-error"))
            .andExpect(jsonPath("$.detail").doesNotExist())
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertThat(body).doesNotContain("db-host");
    assertThat(output).contains("Unexpected error", "db-host");
  }

  @Test
  void accessDenied_isLeftForSpringSecurity() {
    assertThatThrownBy(() -> mvc.perform(get("/denied")))
        .hasRootCauseInstanceOf(AccessDeniedException.class);
  }

  @RestController
  static class FailingController {

    @GetMapping("/denied")
    void denied() {
      throw new AccessDeniedException("not yours");
    }

    @GetMapping("/rule")
    void rule() {
      throw new BusinessRuleException("No free lunch");
    }

    @GetMapping("/locked")
    void locked() {
      throw new CannotAcquireLockException("lock timeout");
    }

    @GetMapping("/broken")
    void broken() {
      throw new IllegalStateException("db-host unreachable");
    }
  }
}
