-- Claim check: each format request writes to its own key (<id>.formatted.<revision>), so the
-- snippet remembers which one is current. Formatted versions stored before had no revision.
ALTER TABLE snippet ADD COLUMN formatted_key VARCHAR(255);

UPDATE snippet
SET formatted_key = CAST(id AS VARCHAR(36)) || '.formatted'
WHERE formatted_revision IS NOT NULL;
