package org.snippetsearcher.snippets.auth;

import java.io.IOException;
import org.snippetsearcher.snippets.observability.CorrelationId;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * Forwards the caller's JWT to the language service when validating a snippet, so it can authorize
 * the request as the same user, and the request's correlation id, so its logs carry the same one.
 */
@Component
public class BearerTokenPropagationInterceptor implements ClientHttpRequestInterceptor {

  @Override
  public ClientHttpResponse intercept(
      HttpRequest request, byte[] body, ClientHttpRequestExecution execution) throws IOException {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication instanceof JwtAuthenticationToken jwtAuthentication) {
      request.getHeaders().setBearerAuth(jwtAuthentication.getToken().getTokenValue());
    }
    CorrelationId.current().ifPresent(id -> request.getHeaders().set(CorrelationId.HEADER, id));
    return execution.execute(request, body);
  }
}
