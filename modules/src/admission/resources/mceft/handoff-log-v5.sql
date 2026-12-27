CREATE UNIQUE INDEX one_pending_handoff ON handoffs(player) WHERE complete=0;
CREATE TABLE handoff_log (
    request TEXT PRIMARY KEY,
    actor TEXT NOT NULL REFERENCES handoffs,
    revision INTEGER NOT NULL CHECK(revision > 0),
    command TEXT NOT NULL,
    result TEXT NOT NULL,
    UNIQUE(actor,revision)
) STRICT;

CREATE TABLE scav_payment (
    actor TEXT PRIMARY KEY REFERENCES handoffs,
    amount INTEGER NOT NULL CHECK(amount > 0),
    sent INTEGER NOT NULL CHECK(sent > 0),
    expires INTEGER NOT NULL CHECK(expires > sent),
    claimed INTEGER CHECK(claimed IS NULL OR (claimed >= sent AND claimed < expires))
) STRICT;
