package org.snippetsearcher.snippets.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class UserMdcFilterTest {

  @AfterEach
  void clearSecurityContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void putsTheTokenSubjectInTheLogContextWhileTheRequestRuns() throws Exception {
    Jwt token = Jwt.withTokenValue("secret").header("alg", "none").subject("auth0|ana").build();
    SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token));
    AtomicReference<String> seen = new AtomicReference<>();

    new UserMdcFilter()
        .doFilter(
            new MockHttpServletRequest(),
            new MockHttpServletResponse(),
            (request, response) -> seen.set(MDC.get(UserMdcFilter.MDC_KEY)));

    assertThat(seen.get()).isEqualTo("auth0|ana");
    assertThat(MDC.get(UserMdcFilter.MDC_KEY)).isNull();
  }
}
