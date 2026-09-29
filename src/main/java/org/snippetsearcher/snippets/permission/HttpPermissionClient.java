package org.snippetsearcher.snippets.permission;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.snippetsearcher.snippets.auth.BearerTokenPropagationInterceptor;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * HTTP adapter for the permissions service.
 *
 * <pre>
 * POST   /permissions                                   {resourceId, userId, permission}
 * GET    /permissions/check?resourceId&amp;userId&amp;permission -> {allowed}
 * GET    /permissions/resources?userId&amp;permission        -> [resourceId]
 * DELETE /permissions/resources/{resourceId}
 * </pre>
 */
@Component
public class HttpPermissionClient implements PermissionClient {

  private final RestClient restClient;

  public HttpPermissionClient(
      PermissionProperties properties,
      RestClient.Builder restClientBuilder,
      BearerTokenPropagationInterceptor tokenPropagation) {
    this.restClient =
        restClientBuilder
            .clone()
            .baseUrl(properties.url())
            .requestInterceptor(tokenPropagation)
            .build();
  }

  @Override
  public void grant(UUID snippetId, String userId, Permission permission) {
    call(
        () ->
            restClient
                .post()
                .uri("/permissions")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new Grant(snippetId, userId, permission))
                .retrieve()
                .toBodilessEntity());
  }

  @Override
  public boolean hasPermission(UUID snippetId, String userId, Permission permission) {
    Check check =
        call(
            () ->
                restClient
                    .get()
                    .uri(
                        uri ->
                            uri.path("/permissions/check")
                                .queryParam("resourceId", snippetId)
                                .queryParam("userId", userId)
                                .queryParam("permission", permission)
                                .build())
                    .retrieve()
                    .body(Check.class));
    return check != null && check.allowed();
  }

  @Override
  public Set<UUID> snippetsWith(String userId, Permission permission) {
    List<UUID> ids =
        call(
            () ->
                restClient
                    .get()
                    .uri(
                        uri ->
                            uri.path("/permissions/resources")
                                .queryParam("userId", userId)
                                .queryParam("permission", permission)
                                .build())
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<UUID>>() {}));
    return ids == null ? Set.of() : Set.copyOf(ids);
  }

  @Override
  public void revokeAll(UUID snippetId) {
    call(
        () ->
            restClient
                .delete()
                .uri("/permissions/resources/{resourceId}", snippetId)
                .retrieve()
                .toBodilessEntity());
  }

  private static <T> T call(Supplier<T> request) {
    try {
      return request.get();
    } catch (RestClientException e) {
      throw new DownstreamServiceException("Permissions service failed", e);
    }
  }

  private record Grant(UUID resourceId, String userId, Permission permission) {}

  private record Check(boolean allowed) {}
}
