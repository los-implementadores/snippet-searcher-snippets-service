package org.snippetsearcher.snippets.auth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.FakeLanguageRegistry;
import org.snippetsearcher.snippets.language.LanguageClient;
import org.snippetsearcher.snippets.observability.CorrelationId;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The preflight a browser sends before calling the API from another origin (cors.allowed-origins).
 */
@SpringBootTest
@Import(FakeLanguageRegistry.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CorsTest {

  @Autowired private MockMvc mvc;
  @MockitoBean private LanguageClient printScript;

  @Test
  void allowsConfiguredOrigins() throws Exception {
    mvc.perform(preflightFrom("http://ui.test"))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://ui.test"));
  }

  @Test
  void rejectsOtherOrigins() throws Exception {
    mvc.perform(preflightFrom("http://evil.test"))
        .andExpect(status().isForbidden())
        .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
  }

  private static MockHttpServletRequestBuilder preflightFrom(String origin) {
    return options("/snippets")
        .header(HttpHeaders.ORIGIN, origin)
        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
        .header(
            HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS,
            HttpHeaders.AUTHORIZATION + "," + CorrelationId.HEADER);
  }
}
