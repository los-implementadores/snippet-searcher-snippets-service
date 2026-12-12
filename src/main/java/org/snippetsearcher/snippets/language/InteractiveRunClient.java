package org.snippetsearcher.snippets.language;

import java.util.Map;

/**
 * Opens an interactive run of a snippet in its language service (US 10): the snippet runs there
 * while its user types the inputs. The messages go both ways as JSON text, with the contract of the
 * language service's {@code WS /run} ({@code output}, {@code input-requested}, {@code input},
 * {@code finished}); this service only relays them.
 */
public interface InteractiveRunClient {

  /**
   * Connects to the language service and sends {@code start} with the snippet.
   *
   * @param bearerToken the user's token, forwarded in the handshake like in the HTTP calls
   * @throws org.snippetsearcher.snippets.shared.DownstreamServiceException if the language service
   *     cannot be reached
   */
  Channel start(
      String language,
      String content,
      String version,
      Map<String, String> env,
      String bearerToken,
      Listener listener);

  /** The open run. */
  interface Channel {

    /** Sends a message of the protocol, such as {@code {"type": "input", "value": "4"}}. */
    void send(String message);

    /** Closes the connection, which stops the run in the language service. */
    void close();
  }

  /** What arrives from the language service, on its threads. */
  interface Listener {

    void onMessage(String message);

    /**
     * The language service closed the connection: after {@code finished} with {@code 1000}, or
     * because something failed.
     */
    void onClosed(int code, String reason);
  }
}
