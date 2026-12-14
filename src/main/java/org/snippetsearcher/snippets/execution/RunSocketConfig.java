package org.snippetsearcher.snippets.execution;

import org.snippetsearcher.snippets.auth.CorsProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * {@code WS /snippets/{id}/run}: the interactive run of a snippet (US 10). The browser cannot send
 * {@code Authorization} in a WebSocket handshake, so {@code SecurityConfig} lets the handshake in
 * and {@link RunSocketHandler} authenticates the first message.
 *
 * <p>Only the origins in {@code cors.allowed-origins} (and the server's own) may open the socket.
 * The token goes inside the socket, never in a cookie, so this is defense in depth: a page of
 * another site is rejected at the handshake (403).
 */
@Configuration
@EnableWebSocket
public class RunSocketConfig implements WebSocketConfigurer {

  /** The handshake goes through without a token; see {@link RunSocketHandler}. */
  public static final String PATH = "/snippets/*/run";

  private final RunSocketHandler handler;
  private final CorsProperties cors;

  public RunSocketConfig(RunSocketHandler handler, CorsProperties cors) {
    this.handler = handler;
    this.cors = cors;
  }

  @Override
  public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
    registry
        .addHandler(handler, PATH)
        .setAllowedOrigins(cors.allowedOrigins().toArray(String[]::new));
  }
}
