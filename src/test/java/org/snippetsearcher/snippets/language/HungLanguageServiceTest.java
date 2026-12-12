package org.snippetsearcher.snippets.language;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Issue #12: a language service that accepts the connection and never answers must not hang the
 * request, nor take the database down with it. Uses the real {@link HttpLanguageClient} against a
 * local server that never responds, and a pool of two connections so exhausting it is cheap.
 */
@SpringBootTest(
    properties = {
      "spring.http.clients.read-timeout=1s",
      "spring.datasource.hikari.maximum-pool-size=2",
      "spring.datasource.hikari.connection-timeout=1000"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
class HungLanguageServiceTest {

  private static final String OWNER = "auth0|owner";
  private static final String CREATE_BODY =
      """
      {"name":"hello","description":"a snippet","language":"printscript",\
      "version":"1.1","content":"println(1);"}""";

  private static final CountDownLatch RELEASE = new CountDownLatch(1);
  private static final Semaphore ARRIVED = new Semaphore(0);
  private static final HttpServer HUNG_SERVER = startHungServer();

  @Autowired private MockMvc mvc;

  @DynamicPropertySource
  static void languageServiceUrl(DynamicPropertyRegistry registry) {
    registry.add(
        "languages.providers.printscript.url",
        () -> "http://localhost:" + HUNG_SERVER.getAddress().getPort());
  }

  @AfterAll
  static void stopServer() {
    RELEASE.countDown();
    HUNG_SERVER.stop(0);
  }

  @Test
  void creatingFailsFastWithBadGatewayWhenTheLanguageServiceHangs() throws Exception {
    long start = System.nanoTime();

    createSnippet().andExpect(status().isBadGateway());

    Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
    assertThat(elapsed).isBetween(Duration.ofMillis(900), Duration.ofSeconds(5));
  }

  @Test
  void readsKeepWorkingWhileCreationsWaitOnTheLanguageService() throws Exception {
    int waiting = 5;
    ExecutorService pool = Executors.newFixedThreadPool(waiting);
    try {
      ARRIVED.drainPermits();
      List<Future<Integer>> creations = new ArrayList<>();
      for (int i = 0; i < waiting; i++) {
        creations.add(pool.submit(() -> createSnippet().andReturn().getResponse().getStatus()));
      }
      // Each creation reaches the language service: none of them is stuck waiting for a
      // connection, because none holds one while it validates.
      assertThat(ARRIVED.tryAcquire(waiting, 5, TimeUnit.SECONDS)).isTrue();

      mvc.perform(get("/snippets").with(as(OWNER))).andExpect(status().isOk());

      for (Future<Integer> creation : creations) {
        assertThat(creation.get(10, TimeUnit.SECONDS)).isEqualTo(502);
      }
    } finally {
      pool.shutdownNow();
    }
  }

  private org.springframework.test.web.servlet.ResultActions createSnippet() throws Exception {
    return mvc.perform(
        post("/snippets")
            .with(as(OWNER))
            .contentType(MediaType.APPLICATION_JSON)
            .content(CREATE_BODY));
  }

  private static RequestPostProcessor as(String userId) {
    return jwt().jwt(token -> token.subject(userId));
  }

  private static HttpServer startHungServer() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
      server.setExecutor(Executors.newCachedThreadPool());
      server.createContext(
          "/",
          exchange -> {
            ARRIVED.release();
            try {
              RELEASE.await();
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
            exchange.close();
          });
      server.start();
      return server;
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }
}
