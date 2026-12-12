package org.snippetsearcher.snippets.events;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Ids of the inbound messages, and of the steps of a message ({@link MessageSteps}), that were
 * already handled. Each id is recorded in the same transaction as the changes it stands for.
 */
@Component
class ProcessedMessages {

  private final JdbcTemplate jdbc;

  ProcessedMessages(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  boolean contains(String id) {
    Integer count =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM processed_message WHERE message_id = ?", Integer.class, id);
    return count != null && count > 0;
  }

  void record(String id) {
    jdbc.update(
        "INSERT INTO processed_message (message_id, processed_at) VALUES (?, ?)",
        id,
        OffsetDateTime.now(ZoneOffset.UTC));
  }
}
