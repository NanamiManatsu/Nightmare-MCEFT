-- Only the isolated field trial accepts version 2. A1 never opens it as a plain admission store.
CREATE TABLE field_template (
    singleton INTEGER PRIMARY KEY CHECK (singleton = 1),
    definition TEXT NOT NULL
) STRICT;

-- The high-water mark is independent of history. Missing rows must not cause an old batch to reopen.
CREATE TABLE field_sites (
    site TEXT PRIMARY KEY,
    batch INTEGER NOT NULL CHECK (batch >= 0)
) STRICT;

-- Keep each batch, including aborted allocations and terminal receipts, across world recycling.
CREATE TABLE field_runs (
    site TEXT NOT NULL REFERENCES field_sites,
    batch INTEGER NOT NULL CHECK (batch > 0),
    raid TEXT NOT NULL UNIQUE,
    request TEXT NOT NULL UNIQUE,
    sequence INTEGER NOT NULL CHECK (sequence >= 0),
    retired INTEGER NOT NULL CHECK (retired IN (0, 1)),
    snapshot TEXT NOT NULL,
    PRIMARY KEY (site, batch)
) STRICT;

CREATE UNIQUE INDEX one_current_batch ON field_runs(site) WHERE retired = 0;
PRAGMA user_version = 2;
