-- Optimistic locking (issue #11): every update checks and bumps it, so a transaction that loaded an
-- older copy of the snippet fails instead of overwriting the changes committed in the meantime.
-- Named lock_version because "version" is already the language version.
ALTER TABLE snippet ADD COLUMN lock_version BIGINT NOT NULL DEFAULT 0;
