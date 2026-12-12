package org.snippetsearcher.snippets.events;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Routes an inbound message to the handler of its type, at most once per message id. The id is
 * recorded in the same transaction as the handler's changes, so a redelivered message (the producer
 * or this service crashed before acknowledging it) is skipped.
 *
 * <p>Handlers that are not {@link MessageHandler#transactional() transactional} commit their own
 * steps ({@link MessageSteps}); the message id is recorded once all of them succeeded.
 */
@Component
public class MessageDispatcher {

  private static final Logger LOGGER = LoggerFactory.getLogger(MessageDispatcher.class);

  private final Map<String, MessageHandler<?>> handlers;
  private final ProcessedMessages processed;
  private final TransactionTemplate transactions;
  private final ObjectMapper json;
  private final Validator validator;

  MessageDispatcher(
      List<MessageHandler<?>> handlers,
      ProcessedMessages processed,
      TransactionTemplate transactions,
      ObjectMapper json,
      Validator validator) {
    this.handlers =
        handlers.stream()
            .collect(Collectors.toUnmodifiableMap(MessageHandler::type, Function.identity()));
    this.processed = processed;
    this.transactions = transactions;
    this.json = json;
    this.validator = validator;
  }

  /**
   * Handles the message, or ignores it if no handler knows its type: the inbound streams belong to
   * other services, which publish events this service doesn't react to.
   *
   * @throws UnprocessableMessageException if the payload is invalid
   */
  public void dispatch(EventMessage message) {
    MessageHandler<?> handler = handlers.get(message.type());
    if (handler == null) {
      LOGGER.debug("Ignoring message {} ({}): no handler", message.id(), message.type());
      return;
    }
    MDC.put(CorrelationIds.MDC_KEY, CorrelationIds.orNew(message.correlationId()));
    try {
      if (handler.transactional()) {
        transactions.executeWithoutResult(status -> dispatch(handler, message));
      } else {
        dispatch(handler, message);
      }
    } finally {
      MDC.remove(CorrelationIds.MDC_KEY);
    }
  }

  private void dispatch(MessageHandler<?> handler, EventMessage message) {
    if (processed.contains(message.id())) {
      LOGGER.info("Skipping message {} ({}): already processed", message.id(), message.type());
      return;
    }
    handle(handler, message);
    if (handler.transactional()) {
      processed.record(message.id());
    } else {
      transactions.executeWithoutResult(status -> processed.record(message.id()));
    }
  }

  private <T> void handle(MessageHandler<T> handler, EventMessage message) {
    handler.handle(message.id(), read(message, handler.payloadType()));
  }

  private <T> T read(EventMessage message, Class<T> payloadType) {
    if (message.payload() == null) {
      throw new UnprocessableMessageException("Message " + message.id() + " has no payload");
    }
    T payload;
    try {
      payload = json.readValue(message.payload(), payloadType);
    } catch (JacksonException e) {
      throw new UnprocessableMessageException(
          "Payload of message " + message.id() + " is not a valid " + message.type(), e);
    }
    Set<ConstraintViolation<T>> violations = validator.validate(payload);
    if (!violations.isEmpty()) {
      throw new UnprocessableMessageException(
          "Payload of message "
              + message.id()
              + " is invalid: "
              + violations.stream()
                  .map(v -> v.getPropertyPath() + " " + v.getMessage())
                  .sorted()
                  .collect(Collectors.joining(", ")));
    }
    return payload;
  }
}
