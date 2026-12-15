package org.snippetsearcher.snippets.events;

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
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Routes an inbound message to the handler of its type, at most once per message id. The id is
 * recorded in the same transaction as the handler's changes, so a redelivered message (the producer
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
   * Handles the message, or ignores it if no handler knows its type: the inbound streams belong to
   * other services, which publish events this service doesn't react to.
   *
   * @throws UnprocessableMessageException if the payload is invalid
   */
  @Transactional
  public void dispatch(EventMessage message) {
    MessageHandler<?> handler = handlers.get(message.type());
    if (handler == null) {
      LOGGER.debug("Ignoring message {} ({}): no handler", message.id(), message.type());
      return;
    }
    if (alreadyProcessed(message.id())) {
      LOGGER.info("Skipping message {} ({}): already processed", message.id(), message.type());
      return;
    }
    MDC.put(CorrelationIds.MDC_KEY, CorrelationIds.orNew(message.correlationId()));
    try {
      long start = System.nanoTime();
      handle(handler, message);
      jdbc.update(
          "INSERT INTO processed_message (message_id, processed_at) VALUES (?, ?)",
          message.id(),
          OffsetDateTime.now(ZoneOffset.UTC));
      LOGGER
          .atInfo()
          .addKeyValue("outcome", "handled")
          .addKeyValue("durationMs", (System.nanoTime() - start) / 1_000_000)
          .log("Handled message {} ({})", message.id(), message.type());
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
