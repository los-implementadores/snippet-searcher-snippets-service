package org.snippetsearcher.snippets.events;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Routes an inbound message to the handler of its type, at most once per message id. The id is
 * recorded in the same transaction as the handler's changes, so a redelivered message (the mediator
 * or this service crashed before acknowledging it) is skipped.
 */
@Component
public class MessageDispatcher {

  private static final Logger LOGGER = LoggerFactory.getLogger(MessageDispatcher.class);

  private final Map<String, MessageHandler<?>> handlers;
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;
  private final Validator validator;

  public MessageDispatcher(
      List<MessageHandler<?>> handlers, JdbcTemplate jdbc, ObjectMapper json, Validator validator) {
    this.handlers =
        handlers.stream()
            .collect(Collectors.toUnmodifiableMap(MessageHandler::type, Function.identity()));
    this.jdbc = jdbc;
    this.json = json;
    this.validator = validator;
  }

  /**
   * @throws UnprocessableMessageException if no handler knows the type or the payload is invalid
   */
  @Transactional
  public void dispatch(EventMessage message) {
    MessageHandler<?> handler = handlers.get(message.type());
    if (handler == null) {
      throw new UnprocessableMessageException(
          "No handler for message type '" + message.type() + "'");
    }
    if (alreadyProcessed(message.id())) {
      LOGGER.info("Skipping message {} ({}): already processed", message.id(), message.type());
      return;
    }
    MDC.put(CorrelationIds.MDC_KEY, CorrelationIds.orNew(message.correlationId()));
    try {
      handle(handler, message);
      jdbc.update(
          "INSERT INTO processed_message (message_id, processed_at) VALUES (?, ?)",
          message.id(),
          OffsetDateTime.now(ZoneOffset.UTC));
    } finally {
      MDC.remove(CorrelationIds.MDC_KEY);
    }
  }

  private boolean alreadyProcessed(String messageId) {
    Integer count =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM processed_message WHERE message_id = ?",
            Integer.class,
            messageId);
    return count != null && count > 0;
  }

  private <T> void handle(MessageHandler<T> handler, EventMessage message) {
    handler.handle(read(message, handler.payloadType()));
  }

  private <T> T read(EventMessage message, Class<T> payloadType) {
    if (message.payload() == null) {
      throw new UnprocessableMessageException("Message " + message.id() + " has no payload");
    }
    T payload;
    try {
      payload = json.readValue(message.payload(), payloadType);
    } catch (JsonProcessingException e) {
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
