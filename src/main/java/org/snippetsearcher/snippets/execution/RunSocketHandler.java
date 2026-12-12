package org.snippetsearcher.snippets.execution;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.snippetsearcher.snippets.language.InteractiveRunClient;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.snippetsearcher.snippets.shared.ResourceNotFoundException;
import org.snippetsearcher.snippets.snippet.SnippetDetails;
import org.snippetsearcher.snippets.snippet.SnippetService;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * The browser's side of an interactive run (US 10). One socket is one run:
 *
 * <pre>
 * browser -> {"type": "auth", "token": "&lt;jwt&gt;"}     first, within 10 s
 * browser -> {"type": "input", "value": "4"}
 * server  -> {"type": "output", "line": "N?"}
 * server  -> {"type": "input-requested", "prompt": "N?"}
 * server  -> {"type": "finished", "result": "success" | "error", "error": {rule, message, line, column}}
 * </pre>
 *
 * <p>After {@code auth} it checks that the user may read the snippet (owner or shared with, as in
 * {@code GET /snippets/{id}}), loads its code and opens the run in its language service with {@link
 * InteractiveRunClient}, forwarding the token. From then on it relays: the language service's
 * messages go to the browser as they come, and the browser's {@code input}s go to the language
 * service. Closing either side closes the other, so a user who leaves stops the run.
 *
 * <p>Close codes: {@link #UNAUTHORIZED} (no {@code auth}, or a bad token), {@link #NOT_FOUND} (the
 * snippet does not exist or the user cannot read it), 1007 for a message out of protocol, 1011 if
 * the language service cannot be reached or fails, 1000 after {@code finished}.
 */
@Component
public class RunSocketHandler extends TextWebSocketHandler {

  static final CloseStatus UNAUTHORIZED = new CloseStatus(4401, "Unauthorized");
  static final CloseStatus NOT_FOUND = new CloseStatus(4404, "Snippet not found");

  private static final Logger LOG = LoggerFactory.getLogger(RunSocketHandler.class);

  private static final Duration AUTH_TIMEOUT = Duration.ofSeconds(10);
  private static final int SEND_TIME_LIMIT_MS = 10_000;
  private static final int BUFFER_SIZE_LIMIT = 512 * 1024;
  private static final int MAX_MESSAGE_BYTES = 64 * 1024;

  private final JwtDecoder jwtDecoder;
  private final SnippetService snippets;
  private final InteractiveRunClient runs;
  private final ObjectMapper json;
  private final Map<String, RunState> channels = new ConcurrentHashMap<>();

  public RunSocketHandler(
      JwtDecoder jwtDecoder,
      SnippetService snippets,
      InteractiveRunClient runs,
      ObjectMapper json) {
    this.jwtDecoder = jwtDecoder;
    this.snippets = snippets;
    this.runs = runs;
    this.json = json;
  }

  @Override
  public void afterConnectionEstablished(WebSocketSession session) {
    RunState state = new RunState();
    channels.put(session.getId(), state);
    session.setTextMessageSizeLimit(MAX_MESSAGE_BYTES);
    CompletableFuture.delayedExecutor(AUTH_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
        .execute(
            () -> {
              if (session.isOpen() && !state.isAuthenticated()) {
                close(session, UNAUTHORIZED);
              }
            });
  }

  @Override
  protected void handleTextMessage(WebSocketSession session, TextMessage message) {
    Inbound inbound;
    try {
      inbound = json.readValue(message.getPayload(), Inbound.class);
    } catch (JacksonException e) {
      close(session, CloseStatus.BAD_DATA.withReason("Malformed message"));
      return;
    }
    RunState state = channels.get(session.getId());
    if (state == null) {
      return;
    }
    InteractiveRunClient.Channel channel = state.channel();
    if ("auth".equals(inbound.type()) && state.beginAuth()) {
      start(session, inbound.token(), state);
    } else if (channel != null && "input".equals(inbound.type())) {
      String value = inbound.value() == null ? "" : inbound.value();
      channel.send(json.writeValueAsString(Map.of("type", "input", "value", value)));
    } else {
      close(session, CloseStatus.BAD_DATA.withReason("Unexpected message: " + inbound.type()));
    }
  }

  @Override
  public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
    RunState state = channels.remove(session.getId());
    if (state != null) {
      state.close();
    }
  }

  private void start(WebSocketSession session, String token, RunState state) {
    Jwt jwt;
    try {
      jwt = jwtDecoder.decode(token);
    } catch (JwtException | IllegalArgumentException e) {
      LOG.warn("interactive run rejected: invalid token");
      close(session, UNAUTHORIZED);
      return;
    }
    state.authenticated();
    UUID snippetId = snippetId(session.getUri());
    SnippetDetails details;
    try {
      details = snippets.get(jwt.getSubject(), snippetId);
    } catch (ResourceNotFoundException e) {
      close(session, NOT_FOUND);
      return;
    }
    WebSocketSession browser =
        new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, BUFFER_SIZE_LIMIT);
    try {
      state.attach(
          runs.start(
              details.snippet().getLanguage(),
              details.content(),
              details.snippet().getVersion(),
              Map.of(),
              token,
              new Relay(browser)));
      LOG.info("interactive run started, snippetId={}", snippetId);
    } catch (DownstreamServiceException e) {
      LOG.error("interactive run failed to start, snippetId={}", snippetId, e);
      close(session, CloseStatus.SERVER_ERROR.withReason("Language service unavailable"));
    }
  }

  /** {@code /snippets/{id}/run}: the path matched {@link RunSocketConfig#PATH}. */
  private static UUID snippetId(URI uri) {
    String[] segments = uri.getPath().split("/");
    try {
      return UUID.fromString(segments[segments.length - 2]);
    } catch (IllegalArgumentException e) {
      return new UUID(0, 0);
    }
  }

  private static void close(WebSocketSession session, CloseStatus status) {
    try {
      session.close(status);
    } catch (IOException e) {
      LOG.debug("closing a socket failed", e);
    }
  }

  /** Owns a channel even when its browser closes before the connection finishes opening. */
  private static final class RunState {
    private InteractiveRunClient.Channel channel;
    private boolean authenticating;
    private boolean authenticated;
    private boolean closed;

    synchronized boolean beginAuth() {
      if (closed || authenticating) {
        return false;
      }
      authenticating = true;
      return true;
    }

    synchronized void authenticated() {
      authenticated = true;
    }

    synchronized boolean isAuthenticated() {
      return authenticated;
    }

    synchronized InteractiveRunClient.Channel channel() {
      return channel;
    }

    synchronized void attach(InteractiveRunClient.Channel opened) {
      if (closed) {
        opened.close();
      } else {
        channel = opened;
      }
    }

    synchronized void close() {
      if (!closed) {
        closed = true;
        if (channel != null) {
          channel.close();
        }
      }
    }
  }

  /** What the browser sends: {@code auth} uses token; {@code input}, value. */
  record Inbound(String type, String token, String value) {}

  /** Passes what the language service sends on to the browser, as it is. */
  private final class Relay implements InteractiveRunClient.Listener {

    private final WebSocketSession browser;

    Relay(WebSocketSession browser) {
      this.browser = browser;
    }

    @Override
    public void onMessage(String message) {
      if (!browser.isOpen()) {
        return;
      }
      try {
        browser.sendMessage(new TextMessage(message));
      } catch (IOException | IllegalStateException e) {
        LOG.debug("sending to a closed socket failed", e);
      }
    }

    @Override
    public void onClosed(int code, String reason) {
      RunState state = channels.remove(browser.getId());
      if (state != null) {
        state.close();
      }
      if (code != CloseStatus.NORMAL.getCode()) {
        LOG.warn("language service closed the run, code={}, reason={}", code, reason);
      }
      close(
          browser,
          code == CloseStatus.NORMAL.getCode()
              ? CloseStatus.NORMAL
              : CloseStatus.SERVER_ERROR.withReason("The language service closed the run"));
    }
  }
}
