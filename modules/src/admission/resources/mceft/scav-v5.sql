-- v5 trial supports a new actor for the same account in one existing raid.
DROP INDEX one_pmc_per_raid;
ALTER TABLE participants ADD COLUMN scav INTEGER NOT NULL DEFAULT 0 CHECK(scav IN (0,1));
CREATE UNIQUE INDEX one_actor_per_role ON participants(raid,player,scav);
CREATE UNIQUE INDEX one_guest_slot ON participants(raid) WHERE scav=1;

CREATE TABLE scav_runs (
    actor TEXT PRIMARY KEY REFERENCES participants,
    request TEXT NOT NULL UNIQUE,
    joined INTEGER NOT NULL CHECK(joined >= 0)
) STRICT;

CREATE TABLE scav_results (
    actor TEXT PRIMARY KEY REFERENCES scav_runs,
    receipt TEXT NOT NULL UNIQUE,
    grade TEXT NOT NULL CHECK(grade IN ('SURVIVED','RUN_THROUGH','DEAD','MISSING')),
    completed INTEGER NOT NULL CHECK(completed >= 0),
    experience INTEGER NOT NULL CHECK(experience >= 0),
    standing INTEGER NOT NULL,
    ended INTEGER NOT NULL CHECK(ended > 0),
    ready INTEGER NOT NULL CHECK(ready > ended)
) STRICT;

CREATE TABLE scav_items (
    actor TEXT NOT NULL REFERENCES scav_results,
    item TEXT NOT NULL REFERENCES items,
    revision INTEGER NOT NULL CHECK(revision >= 0),
    fate TEXT NOT NULL CHECK(fate IN ('CARRIED_OUT','ON_BODY','LOST')),
    PRIMARY KEY(actor,item)
) STRICT;

-- The source, forced sorting tray and inaccessible archive store actual items, not copies.
CREATE TABLE handoffs (
    actor TEXT PRIMARY KEY REFERENCES scav_results,
    player TEXT NOT NULL REFERENCES profiles,
    source TEXT NOT NULL UNIQUE REFERENCES roots,
    tray TEXT NOT NULL UNIQUE REFERENCES roots,
    archive TEXT NOT NULL UNIQUE REFERENCES roots,
    revision INTEGER NOT NULL CHECK(revision >= 0),
    complete INTEGER NOT NULL CHECK(complete IN (0,1))
) STRICT;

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
PRAGMA user_version = 5;
