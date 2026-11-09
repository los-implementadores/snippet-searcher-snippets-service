package org.snippetsearcher.snippets.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class AssetServiceObjectStorageTest {

  private static final String ASSET = "http://assets.test/v1/asset/snippets/abc";
  private static final byte[] CODE = "println(1);".getBytes(StandardCharsets.UTF_8);

  private MockRestServiceServer server;
  private AssetServiceObjectStorage storage;

  @BeforeEach
  void setUp() {
    RestClient.Builder builder = RestClient.builder();
    server = MockRestServiceServer.bindTo(builder).build();
    storage =
        new AssetServiceObjectStorage(
            new StorageProperties("asset-service", "snippets", "http://assets.test"), builder);
  }

  @Test
  void putsTheBytes() {
    server
        .expect(requestTo(ASSET))
        .andExpect(method(HttpMethod.PUT))
        .andExpect(content().bytes(CODE))
        .andRespond(withStatus(HttpStatus.CREATED));

    storage.put("snippets", "abc", CODE);

    server.verify();
  }

  @Test
  void getsTheBytes() {
    server
        .expect(requestTo(ASSET))
        .andExpect(method(HttpMethod.GET))
        .andRespond(withSuccess(CODE, MediaType.APPLICATION_OCTET_STREAM));

    assertThat(storage.get("snippets", "abc")).hasValue(CODE);
  }

  @Test
  void missingAssetIsEmpty() {
    server.expect(requestTo(ASSET)).andRespond(withResourceNotFound());

    assertThat(storage.get("snippets", "abc")).isEmpty();
  }

  @Test
  void deletingAMissingAssetIsANoOp() {
    server
        .expect(requestTo(ASSET))
        .andExpect(method(HttpMethod.DELETE))
        .andRespond(withResourceNotFound());

    assertThatCode(() -> storage.delete("snippets", "abc")).doesNotThrowAnyException();
  }

  @Test
  void otherFailuresAreDownstreamErrors() {
    server.expect(requestTo(ASSET)).andRespond(withServerError());

    assertThatThrownBy(() -> storage.get("snippets", "abc"))
        .isInstanceOf(DownstreamServiceException.class);
  }
}
