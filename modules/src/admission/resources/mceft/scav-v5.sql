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
