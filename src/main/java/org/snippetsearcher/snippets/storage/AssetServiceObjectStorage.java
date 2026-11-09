package org.snippetsearcher.snippets.storage;

import java.util.Optional;
import java.util.function.Supplier;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * {@link ObjectStorage} backed by the course's asset service. Active when {@code storage.type} is
 * {@code asset-service} (the default).
 *
 * <pre>
 * PUT    /v1/asset/{container}/{key}   body: the bytes
 * GET    /v1/asset/{container}/{key}   -> the bytes, or 404
 * DELETE /v1/asset/{container}/{key}   -> 204, or 404 if it didn't exist
 * </pre>
 */
@Component
@ConditionalOnProperty(name = "storage.type", havingValue = "asset-service", matchIfMissing = true)
public class AssetServiceObjectStorage implements ObjectStorage {

  private static final String ASSET = "/v1/asset/{container}/{key}";

  private final RestClient restClient;

  public AssetServiceObjectStorage(
      StorageProperties properties, RestClient.Builder restClientBuilder) {
    this.restClient = restClientBuilder.clone().baseUrl(properties.assetServiceUrl()).build();
  }

  @Override
  public void put(String container, String key, byte[] content) {
    call(
        () ->
            restClient
                .put()
                .uri(ASSET, container, key)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(content)
                .retrieve()
                .toBodilessEntity());
  }

  @Override
  public Optional<byte[]> get(String container, String key) {
    try {
      return Optional.ofNullable(
          call(
              () ->
                  restClient
                      .get()
                      .uri(ASSET, container, key)
                      .accept(MediaType.APPLICATION_OCTET_STREAM)
                      .retrieve()
                      .body(byte[].class)));
    } catch (HttpClientErrorException.NotFound e) {
      return Optional.empty();
    }
  }

  @Override
  public void delete(String container, String key) {
    try {
      call(() -> restClient.delete().uri(ASSET, container, key).retrieve().toBodilessEntity());
    } catch (HttpClientErrorException.NotFound e) {
      // Already gone: deleting is idempotent.
    }
  }

  /** Wraps failures, except a 404, which the callers turn into "missing". */
  private static <T> T call(Supplier<T> request) {
    try {
      return request.get();
    } catch (HttpClientErrorException.NotFound e) {
      throw e;
    } catch (RestClientException e) {
      throw new DownstreamServiceException("Asset service failed", e);
    }
  }
}
