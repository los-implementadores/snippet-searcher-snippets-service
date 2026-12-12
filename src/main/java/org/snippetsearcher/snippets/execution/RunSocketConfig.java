package org.snippetsearcher.snippets.execution;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * {@code WS /snippets/{id}/run}: the interactive run of a snippet (US 10). The browser cannot send
 * {@code Authorization} in a WebSocket handshake, so {@code SecurityConfig} lets the handshake in
 * and {@link RunSocketHandler} authenticates the first message.
 *
 * <p>Any origin may connect: the token goes inside the socket, never in a cookie, so a page of
 * another site cannot open a run on behalf of a user (the attack that the origin check prevents).
 */
@Configuration
@EnableWebSocket
public class RunSocketConfig implements WebSocketConfigurer {

  /** The handshake goes through without a token; see {@link RunSocketHandler}. */
  public static final String PATH = "/snippets/*/run";

  private final RunSocketHandler handler;

  public RunSocketConfig(RunSocketHandler handler) {
    this.handler = handler;
  }

  @Override
  public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
    registry.addHandler(handler, PATH).setAllowedOriginPatterns("*");
  }
}
