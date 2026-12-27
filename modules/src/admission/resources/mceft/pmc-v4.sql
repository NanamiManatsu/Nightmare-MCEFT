-- Only composed during creation of an empty v4 trial. Prior saves still require their original adapter.
DROP INDEX one_participation;
ALTER TABLE participants ADD COLUMN active INTEGER NOT NULL DEFAULT 1 CHECK(active IN (0, 1));
CREATE UNIQUE INDEX one_active ON participants(player) WHERE active=1;
CREATE UNIQUE INDEX one_pmc_per_raid ON participants(raid, player);

-- Admission and final disposition are statements about one raid. Never look up a past fate by current owner.
CREATE TABLE pmc_entry (
    actor TEXT NOT NULL REFERENCES participants,
    item TEXT NOT NULL REFERENCES items,
    revision INTEGER NOT NULL CHECK(revision >= 0),
    direct INTEGER NOT NULL CHECK(direct IN (0,1)),
    PRIMARY KEY(actor,item)
) STRICT;

CREATE TABLE experience (
    event TEXT PRIMARY KEY,
    actor TEXT NOT NULL REFERENCES participants,
    points INTEGER NOT NULL CHECK(points > 0)
) STRICT;

-- This depot trial has a single marker. The server can place one sample in a free secure-case cell.
CREATE TABLE field_pickups (
    raid TEXT PRIMARY KEY REFERENCES admissions(raid),
    actor TEXT NOT NULL UNIQUE REFERENCES participants,
    item TEXT NOT NULL UNIQUE REFERENCES items,
    carried_before INTEGER NOT NULL CHECK(carried_before >= 1)
) STRICT;

CREATE TABLE pmc_results (
    actor TEXT PRIMARY KEY REFERENCES participants,
    receipt TEXT NOT NULL UNIQUE,
    grade TEXT NOT NULL CHECK(grade IN ('SURVIVED','RUN_THROUGH','DEAD','MISSING')),
    completed INTEGER NOT NULL CHECK(completed >= 0),
    experience INTEGER NOT NULL CHECK(experience >= 0),
    equipment INTEGER NOT NULL CHECK(equipment >= 2)
) STRICT;

CREATE TABLE pmc_items (
    actor TEXT NOT NULL REFERENCES pmc_results,
    item TEXT NOT NULL REFERENCES items,
    revision INTEGER NOT NULL CHECK(revision >= 0),
    fate TEXT NOT NULL CHECK(fate IN ('CARRIED_OUT','PROTECTED','ON_BODY','LOST')),
    PRIMARY KEY(actor,item)
) STRICT;

PRAGMA user_version = 4;
