package org.snippetsearcher.snippets.language;

import java.io.IOException;
import java.net.URI;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.snippetsearcher.snippets.shared.DownstreamServiceException;
import org.springframework.http.HttpHeaders;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.WebSocketClient;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.ObjectMapper;

/**
 * {@link InteractiveRunClient} over the language service's WebSocket: {@code ws://<its url>/run}
 * ({@code wss} if its url is {@code https}).
 */
public class WebSocketInteractiveRunClient implements InteractiveRunClient {

  private static final long CONNECT_TIMEOUT_SECONDS = 5;

  private static final int SEND_TIME_LIMIT_MS = 10_000;

  /** A {@code start} message carries the whole snippet. */
  private static final int MAX_MESSAGE_BYTES = 512 * 1024;

  private final LanguageProperties languages;
  private final WebSocketClient client;
  private final ObjectMapper json;

  public WebSocketInteractiveRunClient(
      LanguageProperties languages, WebSocketClient client, ObjectMapper json) {
    this.languages = languages;
    this.client = client;
    this.json = json;
  }

  @Override
  public Channel start(
      String language,
      String content,
      String version,
      Map<String, String> env,
      String bearerToken,
      Listener listener) {
    URI uri = runUri(language);
    WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken);
    WebSocketSession session;
    try {
      session =
          client
              .execute(new Relay(listener), headers, uri)
              .get(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    } catch (ExecutionException | TimeoutException e) {
      throw new DownstreamServiceException("Language service '" + language + "' failed", e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new DownstreamServiceException("Interrupted connecting to '" + language + "'", e);
    }
    session.setTextMessageSizeLimit(MAX_MESSAGE_BYTES);
    Channel channel =
        new SessionChannel(
            new ConcurrentWebSocketSessionDecorator(
                session, SEND_TIME_LIMIT_MS, MAX_MESSAGE_BYTES));
    channel.send(json.writeValueAsString(new Start("start", content, version, env)));
    return channel;
  }

  private URI runUri(String language) {
    LanguageProperties.Provider provider =
        languages.providers().entrySet().stream()
            .filter(entry -> entry.getKey().equalsIgnoreCase(language.trim()))
            .map(Map.Entry::getValue)
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Unknown language: " + language));
    String base = provider.url().replaceFirst("^http", "ws").replaceAll("/+$", "");
    return URI.create(base + "/run");
  }

  private record Start(String type, String content, String version, Map<String, String> env) {}

  private record SessionChannel(WebSocketSession session) implements Channel {

    @Override
    public void send(String message) {
      try {
        session.sendMessage(new TextMessage(message));
      } catch (IOException | IllegalStateException e) {
        throw new DownstreamServiceException("Sending to the language service failed", e);
      }
    }

    @Override
    public void close() {
      try {
        session.close(CloseStatus.NORMAL);
      } catch (IOException e) {
        // the connection is gone either way
      }
    }
  }

  private static final class Relay extends TextWebSocketHandler {

    private final Listener listener;

    Relay(Listener listener) {
      this.listener = listener;
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
      listener.onMessage(message.getPayload());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
      listener.onClosed(status.getCode(), status.getReason());
    }
  }
}
