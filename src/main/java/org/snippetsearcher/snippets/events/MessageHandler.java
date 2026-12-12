package org.snippetsearcher.snippets.events;

import java.util.function.BiConsumer;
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

  void handle(String messageId, T payload);

  /**
   * Whether the dispatcher runs the whole handler in one transaction. A handler that does not
   * manages its own, usually one per step with {@link MessageSteps}.
   */
  default boolean transactional() {
    return true;
  }

  /** A handler whose changes are applied in one transaction, together with the message id. */
  static <T> MessageHandler<T> of(String type, Class<T> payloadType, Consumer<T> action) {
    return handler(type, payloadType, true, (messageId, payload) -> action.accept(payload));
  }

  /**
   * A handler that reprocesses many items and commits each one on its own (see {@link
   * MessageSteps}), so one failing item doesn't undo the others and a retry resumes where it left
   * off. It receives the message id to remember which steps are done.
   */
  static <T> MessageHandler<T> inSteps(
      String type, Class<T> payloadType, BiConsumer<String, T> action) {
    return handler(type, payloadType, false, action);
  }

  private static <T> MessageHandler<T> handler(
      String type, Class<T> payloadType, boolean transactional, BiConsumer<String, T> action) {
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
      public void handle(String messageId, T payload) {
        action.accept(messageId, payload);
      }

      @Override
      public boolean transactional() {
        return transactional;
      }
    };
  }
}
