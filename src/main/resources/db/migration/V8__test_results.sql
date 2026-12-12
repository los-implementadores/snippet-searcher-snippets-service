-- US 16: every change of a snippet or of its tests runs all its tests in the language service.
-- Each request gets a revision and only the results for the latest one are accepted.
ALTER TABLE snippet ADD COLUMN test_revision BIGINT NOT NULL DEFAULT 0;

-- Last result of each test. It is shown only if it answers the snippet's current test revision;
-- otherwise the test is pending.
ALTER TABLE snippet_test_case ADD COLUMN result VARCHAR(10);
ALTER TABLE snippet_test_case ADD COLUMN result_revision BIGINT;
ALTER TABLE snippet_test_case ADD COLUMN result_error VARCHAR(1000);

CREATE TABLE snippet_test_case_actual_output (
    test_case_id UUID          NOT NULL REFERENCES snippet_test_case (id) ON DELETE CASCADE,
    idx          INTEGER       NOT NULL,
    item         VARCHAR(4000) NOT NULL,
    PRIMARY KEY (test_case_id, idx)
);
