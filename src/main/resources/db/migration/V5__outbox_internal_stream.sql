-- Messages this service sends to itself (issue #13): reprocessing many snippets publishes one
-- request per snippet to the internal stream, so each one is retried and dead-lettered on its own.
-- FALSE goes to the outbound stream, as before.
ALTER TABLE outbox_message ADD COLUMN internal BOOLEAN NOT NULL DEFAULT FALSE;
