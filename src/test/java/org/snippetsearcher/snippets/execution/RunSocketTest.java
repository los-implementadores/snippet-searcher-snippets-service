package org.snippetsearcher.snippets.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.snippets.FakeLanguageRegistry;
import org.snippetsearcher.snippets.language.InteractiveRunClient;
import org.snippetsearcher.snippets.language.LanguageClient;
import org.snippetsearcher.snippets.language.LanguageProperties;
import org.snippetsearcher.snippets.language.WebSocketInteractiveRunClient;
import org.snippetsearcher.snippets.snippet.SnippetMetadata;
import org.snippetsearcher.snippets.snippet.SnippetService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.ObjectMapper;

/**
 * {@code WS /snippets/{id}/run} over real sockets (US 10). The language service is a fake socket in
 * the same server ({@code /fake-language/run}), reached with the real {@link
 * WebSocketInteractiveRunClient}.
 */
// Its own database: with a real server it cannot roll back like the @Transactional tests
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties =
        "spring.datasource.url="
            + "jdbc:h2:mem:run-socket;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@Import({FakeLanguageRegistry.class, RunSocketTest.FakeLanguageService.class})
@ActiveProfiles("test")
class RunSocketTest {

  private static final String OWNER = "auth0|owner";
  private static final String OTHER = "auth0|other";
  private static final String OWNER_TOKEN = "token-of-owner";
  private static final String OTHER_TOKEN = "token-of-other";
  private static final String CODE = "const n: number = readInput(\"N?\");\nprintln(n * 2);\n";

  @LocalServerPort private int port;

  @Autowired private SnippetService snippets;
  @Autowired private ObjectMapper json;
  @Autowired private FakeLanguage language;

  @MockitoBean private JwtDecoder jwtDecoder;
  @MockitoBean private LanguageClient printScript;
  @MockitoBean private InteractiveRunClient runs;

  private UUID snippetId;

  @BeforeEach
  void setUp() {
    when(printScript.validate(anyString(), anyString())).thenReturn(List.of());
    when(jwtDecoder.decode(anyString()))
        .thenAnswer(
            call -> {
              String token = call.getArgument(0);
              return switch (token) {
                case OWNER_TOKEN -> jwt(token, OWNER);
                case OTHER_TOKEN -> jwt(token, OTHER);
                default -> throw new BadJwtException("bad token");
              };
            });
    LanguageProperties toTheFake =
        new LanguageProperties(
            Map.of(
                "printscript",
                new LanguageProperties.Provider(
                    "http://localhost:" + port + "/fake-language", "ps")));
    WebSocketInteractiveRunClient real =
        new WebSocketInteractiveRunClient(toTheFake, new StandardWebSocketClient(), json);
    when(runs.start(anyString(), anyString(), anyString(), anyMap(), anyString(), any()))
        .thenAnswer(
            call ->
                real.start(
                    call.getArgument(0),
                    call.getArgument(1),
                    call.getArgument(2),
                    call.getArgument(3),
                    call.getArgument(4),
                    call.getArgument(5)));
    snippetId =
        snippets
            .create(OWNER, new SnippetMetadata("double", null, "printscript", "1.1"), CODE)
            .snippet()
            .getId();
  }

  @Test
  void relaysTheRunBetweenTheBrowserAndTheLanguageService() throws Exception {
    Client browser = connect(snippetId);

    browser.send(auth(OWNER_TOKEN));

    assertThat(browser.next()).isEqualTo("{\"type\":\"output\",\"line\":\"N?\"}");
    assertThat(browser.next()).isEqualTo("{\"type\":\"input-requested\",\"prompt\":\"N?\"}");
    browser.send("{\"type\": \"input\", \"value\": \"4\"}");
    assertThat(browser.next()).isEqualTo("{\"type\":\"output\",\"line\":\"got 4\"}");
    assertThat(browser.next()).isEqualTo("{\"type\":\"finished\",\"result\":\"success\"}");
    assertThat(browser.closed()).isEqualTo(CloseStatus.NORMAL);

    assertThat(language.authorization).isEqualTo("Bearer " + OWNER_TOKEN);
    assertThat(json.readTree(language.start).get("content").asString()).isEqualTo(CODE);
    assertThat(json.readTree(language.start).get("version").asString()).isEqualTo("1.1");
  }

  @Test
  void closingTheBrowserStopsTheRunInTheLanguageService() throws Exception {
    Client browser = connect(snippetId);
    browser.send(auth(OWNER_TOKEN));
    browser.next();
    browser.next();

    browser.session.close();

    assertThat(language.closed.get(5, TimeUnit.SECONDS)).isNotNull();
  }

  @Test
  void aUserWhoCannotReadTheSnippetGetsNotFound() throws Exception {
    Client browser = connect(snippetId);

    browser.send(auth(OTHER_TOKEN));

    assertThat(browser.closed().getCode()).isEqualTo(RunSocketHandler.NOT_FOUND.getCode());
  }

  @Test
  void aBadTokenIsUnauthorized() throws Exception {
    Client browser = connect(snippetId);

    browser.send(auth("forged"));

    assertThat(browser.closed().getCode()).isEqualTo(RunSocketHandler.UNAUTHORIZED.getCode());
  }

  @Test
  void anInputBeforeAuthIsOutOfProtocol() throws Exception {
    Client browser = connect(snippetId);

    browser.send("{\"type\": \"input\", \"value\": \"4\"}");

    assertThat(browser.closed().getCode()).isEqualTo(CloseStatus.BAD_DATA.getCode());
  }

  @Test
  void aConfiguredOriginMayOpenTheSocket() throws Exception {
    Client browser = connect(snippetId, "http://ui.test");

    browser.send(auth(OWNER_TOKEN));

    assertThat(browser.next()).isEqualTo("{\"type\":\"output\",\"line\":\"N?\"}");
  }

  @Test
  void anotherOriginIsRejectedAtTheHandshake() {
    assertThatThrownBy(() -> connect(snippetId, "http://evil.test"))
        .isInstanceOf(ExecutionException.class)
        .hasStackTraceContaining("403");
  }

  private Client connect(UUID id) throws Exception {
    return connect(id, null);
  }

  private Client connect(UUID id, String origin) throws Exception {
    WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
    if (origin != null) {
      headers.setOrigin(origin);
    }
    Client client = new Client();
    client.session =
        new StandardWebSocketClient()
            .execute(
                client, headers, URI.create("ws://localhost:" + port + "/snippets/" + id + "/run"))
            .get(5, TimeUnit.SECONDS);
    return client;
  }

  private static String auth(String token) {
    return "{\"type\": \"auth\", \"token\": \"" + token + "\"}";
  }

  private static Jwt jwt(String token, String subject) {
    return Jwt.withTokenValue(token)
        .header("alg", "none")
        .subject(subject)
        .issuedAt(Instant.now())
        .expiresAt(Instant.now().plusSeconds(60))
        .build();
  }

  /** Keeps what the server sends, and how it closed the socket. */
  private static final class Client extends TextWebSocketHandler {

    private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
    private final CompletableFuture<CloseStatus> closed = new CompletableFuture<>();
    private WebSocketSession session;

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
      messages.add(message.getPayload());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
      closed.complete(status);
    }

    void send(String message) throws Exception {
      session.sendMessage(new TextMessage(message));
    }

    String next() throws InterruptedException {
      String message = messages.poll(5, TimeUnit.SECONDS);
      assertThat(message).as("a message within 5 s").isNotNull();
      return message;
    }

    CloseStatus closed() throws Exception {
      return closed.get(5, TimeUnit.SECONDS);
    }
  }

  /**
   * A language service that asks for one input and prints {@code got <input>}, keeping what it
   * received.
   */
  static final class FakeLanguage extends TextWebSocketHandler {

    volatile String authorization;
    volatile String start;
    volatile CompletableFuture<CloseStatus> closed = new CompletableFuture<>();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
      authorization = session.getHandshakeHeaders().getFirst(HttpHeaders.AUTHORIZATION);
      closed = new CompletableFuture<>();
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message)
        throws Exception {
      String payload = message.getPayload();
      if (payload.contains("\"start\"")) {
        start = payload;
        session.sendMessage(new TextMessage("{\"type\":\"output\",\"line\":\"N?\"}"));
        session.sendMessage(new TextMessage("{\"type\":\"input-requested\",\"prompt\":\"N?\"}"));
      } else {
        String value = payload.replaceAll(".*\"value\":\"([^\"]*)\".*", "$1");
        session.sendMessage(
            new TextMessage("{\"type\":\"output\",\"line\":\"got " + value + "\"}"));
        session.sendMessage(new TextMessage("{\"type\":\"finished\",\"result\":\"success\"}"));
        session.close(CloseStatus.NORMAL);
      }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
      closed.complete(status);
    }
  }

  @TestConfiguration
  static class FakeLanguageService implements WebSocketConfigurer {

    private final FakeLanguage language = new FakeLanguage();

    @Bean
    FakeLanguage fakeLanguage() {
      return language;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
      WebSocketHandler handler = language;
      registry.addHandler(handler, "/fake-language/run");
    }
  }
}
