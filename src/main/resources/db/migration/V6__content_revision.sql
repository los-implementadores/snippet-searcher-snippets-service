-- Each content revision of the original goes to its own key (<id>.<revision>), so an update that
-- fails to commit never overwrites the content the database still points to (issue #14). Content
-- stored before has revision 0, which is the bare id.
ALTER TABLE snippet ADD COLUMN content_revision BIGINT NOT NULL DEFAULT 0;
