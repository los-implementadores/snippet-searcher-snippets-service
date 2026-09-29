CREATE TABLE snippet (
    id          UUID PRIMARY KEY,
    name        VARCHAR(255)             NOT NULL,
    description VARCHAR(1000),
    language    VARCHAR(50)              NOT NULL,
    version     VARCHAR(20)              NOT NULL,
    owner_id    VARCHAR(255)             NOT NULL,
    compliance  VARCHAR(20)              NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at  TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_snippet_owner ON snippet (owner_id);

CREATE TABLE snippet_lint_violation (
    snippet_id    UUID          NOT NULL REFERENCES snippet (id) ON DELETE CASCADE,
    idx           INTEGER       NOT NULL,
    rule_name     VARCHAR(255)  NOT NULL,
    message       VARCHAR(1000),
    line_number   INTEGER       NOT NULL,
    column_number INTEGER       NOT NULL,
    PRIMARY KEY (snippet_id, idx)
);

CREATE TABLE snippet_test_case (
    id         UUID PRIMARY KEY,
    snippet_id UUID         NOT NULL REFERENCES snippet (id) ON DELETE CASCADE,
    name       VARCHAR(255) NOT NULL
);

CREATE INDEX idx_test_case_snippet ON snippet_test_case (snippet_id);

CREATE TABLE snippet_test_case_input (
    test_case_id UUID          NOT NULL REFERENCES snippet_test_case (id) ON DELETE CASCADE,
    idx          INTEGER       NOT NULL,
    item         VARCHAR(4000) NOT NULL,
    PRIMARY KEY (test_case_id, idx)
);

CREATE TABLE snippet_test_case_output (
    test_case_id UUID          NOT NULL REFERENCES snippet_test_case (id) ON DELETE CASCADE,
    idx          INTEGER       NOT NULL,
    item         VARCHAR(4000) NOT NULL,
    PRIMARY KEY (test_case_id, idx)
);
