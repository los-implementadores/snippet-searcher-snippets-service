package org.snippetsearcher.snippets.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.snippetsearcher.snippets.FakeLanguageRegistry;
import org.snippetsearcher.snippets.language.LanguageClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@Import(FakeLanguageRegistry.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RequestLogFilterTest {

  private static final String DURATION = " \\(\\d+ ms\\)";

  private final Logger logger = (Logger) LoggerFactory.getLogger(RequestLogFilter.class);
  private final ListAppender<ILoggingEvent> logged = new MdcKeepingAppender();

  @Autowired private MockMvc mvc;
  @MockitoBean private LanguageClient printScript;

  @BeforeEach
  void captureTheRequestLog() {
    logged.start();
    logger.addAppender(logged);
  }

  @AfterEach
  void stopCapturing() {
    logger.detachAppender(logged);
  }

  @Test
  void logsOneLineWithTheCorrelationIdAndTheUserButNotTheQueryString() throws Exception {
    mvc.perform(
            get("/snippets?name=secret")
                .with(jwt().jwt(token -> token.subject("auth0|ana")))
                .header(CorrelationId.HEADER, "abc"))
        .andExpect(status().isOk());

    assertThat(logged.list)
        .singleElement()
        .satisfies(
            line -> {
              assertThat(line.getLevel()).isEqualTo(Level.INFO);
              assertThat(line.getFormattedMessage()).matches("GET /snippets -> 200" + DURATION);
              assertThat(line.getMDCPropertyMap())
                  .containsEntry(CorrelationId.MDC_KEY, "abc")
                  .containsEntry(UserMdcFilter.MDC_KEY, "auth0|ana");
            });
    assertThat(MDC.get(UserMdcFilter.MDC_KEY)).isNull();
  }

  @Test
  void carriesTheRequestDataAsFieldsNewRelicCanQuery() throws Exception {
    String id = "00000000-0000-0000-0000-000000000007";
    mvc.perform(get("/snippets/" + id).with(jwt().jwt(token -> token.subject("auth0|ana"))))
        .andExpect(status().isNotFound());

    assertThat(logged.list)
        .singleElement()
        .satisfies(
            line ->
                assertThat(line.getMDCPropertyMap())
                    .containsEntry("method", "GET")
                    .containsEntry("path", "/snippets/" + id)
                    .containsEntry("route", "/snippets/{id}")
                    .containsEntry("status", "404")
                    .containsEntry("snippetId", id)
                    .hasEntrySatisfying(
                        "durationMs", duration -> assertThat(duration).matches("\\d+")));
  }

  @Test
  void logsARejectedRequestAsAWarningWithItsCorrelationId() throws Exception {
    mvc.perform(get("/snippets").header(CorrelationId.HEADER, "abc"))
        .andExpect(status().isUnauthorized());

    assertThat(logged.list)
        .singleElement()
        .satisfies(
            line -> {
              assertThat(line.getLevel()).isEqualTo(Level.WARN);
              assertThat(line.getFormattedMessage()).matches("GET /snippets -> 401" + DURATION);
              assertThat(line.getMDCPropertyMap())
                  .containsEntry(CorrelationId.MDC_KEY, "abc")
                  .doesNotContainKey(UserMdcFilter.MDC_KEY);
            });
  }

  @ParameterizedTest
  @CsvSource({"200, INFO", "302, INFO", "404, WARN", "409, WARN", "500, ERROR", "503, ERROR"})
  void theLevelFollowsTheStatus(int status, String level) throws Exception {
    new RequestLogFilter()
        .doFilter(
            new MockHttpServletRequest("PUT", "/snippets/7"),
            new MockHttpServletResponse(),
            (request, response) -> ((HttpServletResponse) response).setStatus(status));

    assertThat(logged.list)
        .singleElement()
        .satisfies(
            line -> {
              assertThat(line.getLevel()).isEqualTo(Level.toLevel(level));
              assertThat(line.getFormattedMessage())
                  .matches("PUT /snippets/7 -> " + status + DURATION);
            });
  }

  @Test
  void logsAnExceptionThatEscapesAsTheErrorTheClientGets() {
    RequestLogFilter filter = new RequestLogFilter();

    assertThatThrownBy(
            () ->
                filter.doFilter(
                    new MockHttpServletRequest("GET", "/snippets/7"),
                    new MockHttpServletResponse(),
                    (request, response) -> {
                      throw new IllegalStateException("boom");
                    }))
        .isInstanceOf(IllegalStateException.class);

    assertThat(logged.list)
        .singleElement()
        .satisfies(
            line -> {
              assertThat(line.getLevel()).isEqualTo(Level.ERROR);
              assertThat(line.getFormattedMessage()).matches("GET /snippets/7 -> 500" + DURATION);
            });
  }

  @Test
  void leavesHealthChecksOut() throws Exception {
    new RequestLogFilter()
        .doFilter(
            new MockHttpServletRequest("GET", "/actuator/health/liveness"),
            new MockHttpServletResponse(),
            new MockFilterChain());

    assertThat(logged.list).isEmpty();
  }

  /** The New Relic agent forwards the log context, and drops SLF4J key-value pairs. */
  @Test
  void putsTheFieldsInTheLogContextOnlyForItsLine() throws Exception {
    new RequestLogFilter()
        .doFilter(
            new MockHttpServletRequest("DELETE", "/whatever"),
            new MockHttpServletResponse(),
            (request, response) -> ((HttpServletResponse) response).setStatus(204));

    assertThat(logged.list)
        .singleElement()
        .satisfies(
            line -> {
              assertThat(line.getKeyValuePairs()).isNullOrEmpty();
              assertThat(line.getMDCPropertyMap())
                  .containsEntry("method", "DELETE")
                  .containsEntry("path", "/whatever")
                  .containsEntry("status", "204")
                  .containsKey("durationMs");
            });
    assertThat(MDC.get("status")).isNull();
    assertThat(MDC.get("durationMs")).isNull();
  }

  /**
   * Logback reads the MDC of an event lazily, and by the time the test looks the request is over:
   * this one reads it when the line is written.
   */
  private static final class MdcKeepingAppender extends ListAppender<ILoggingEvent> {

    @Override
    protected void append(ILoggingEvent event) {
      event.prepareForDeferredProcessing();
      super.append(event);
    }
  }
}
