package org.snippetsearcher.snippets;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.snippetsearcher.snippets.events.EventMessage;
import org.snippetsearcher.snippets.events.MessageDispatcher;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Stands in for Redis in tests: reads what the service published to its outbox and delivers
 * messages as if another service had published them to one of the inbound streams.
 */
@TestComponent
public class EventsProbe {

  private final JdbcTemplate jdbc;
  private final ObjectMapper json;
  private final MessageDispatcher dispatcher;

  public EventsProbe(JdbcTemplate jdbc, ObjectMapper json, MessageDispatcher dispatcher) {
    this.jdbc = jdbc;
    this.json = json;
    this.dispatcher = dispatcher;
  }

  public List<Published> published(String type) {
    return jdbc
        .query(
            "SELECT type, payload FROM outbox_message ORDER BY position",
            (row, index) -> new Published(row.getString("type"), read(row.getString("payload"))))
        .stream()
        .filter(event -> event.type().equals(type))
        .toList();
  }

  public JsonNode last(String type) {
    List<Published> events = published(type);
    if (events.isEmpty()) {
      throw new AssertionError("Nothing of type " + type + " was published");
    }
    return events.get(events.size() - 1).payload();
  }

  public void receive(String type, Object payload) {
    receive(UUID.randomUUID().toString(), type, payload);
  }

  public void receive(String messageId, String type, Object payload) {
    dispatcher.dispatch(new EventMessage(messageId, type, null, write(payload)));
  }

  private JsonNode read(String payload) {
    try {
      return json.readTree(payload);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  private String write(Object payload) {
    try {
      return payload instanceof String text ? text : json.writeValueAsString(payload);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  public record Published(String type, JsonNode payload) {}
}
