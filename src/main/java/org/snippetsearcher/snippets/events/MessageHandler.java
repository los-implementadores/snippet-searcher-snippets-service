package org.snippetsearcher.snippets.events;

import java.util.function.Consumer;

/**
 * Handles one message type of the inbound stream. Register handlers as beans; {@link
 * MessageDispatcher} routes each message to the handler of its type.
 *
 * @param <T> payload type, deserialized from the message JSON and validated with Bean Validation
 */
public interface MessageHandler<T> {

  String type();

  Class<T> payloadType();

  void handle(T payload);

  static <T> MessageHandler<T> of(String type, Class<T> payloadType, Consumer<T> action) {
    return new MessageHandler<>() {
      @Override
      public String type() {
        return type;
      }

      @Override
      public Class<T> payloadType() {
        return payloadType;
      }

      @Override
      public void handle(T payload) {
        action.accept(payload);
      }
    };
  }
}
