-- Only new, isolated joint trials. A move is also its receipt. Versions here are preconditions.
CREATE TABLE loot_moves (
    request TEXT PRIMARY KEY,
    raid TEXT NOT NULL REFERENCES admissions(raid),
    actor TEXT NOT NULL REFERENCES participants,
    item TEXT NOT NULL REFERENCES items,
    direction TEXT NOT NULL CHECK (direction IN ('DROP','TAKE')),
    item_before INTEGER NOT NULL CHECK(item_before >= 0),
    carried_before INTEGER NOT NULL CHECK(carried_before >= 1),
    ground_before INTEGER NOT NULL CHECK(ground_before >= 0),
    x REAL NOT NULL,
    y REAL NOT NULL,
    z REAL NOT NULL,
    UNIQUE(raid, ground_before),
    UNIQUE(actor, carried_before),
    UNIQUE(item, item_before)
) STRICT;

-- A completed opening survives interruption. Partial timers never survive a connection.
CREATE TABLE loot_opened (
    actor TEXT NOT NULL REFERENCES participants,
    container TEXT NOT NULL REFERENCES items,
    PRIMARY KEY(actor, container)
) STRICT;

-- The observer knows a particular revision at a particular parent, not a grid address.
CREATE TABLE loot_known (
    actor TEXT NOT NULL REFERENCES participants,
    parent TEXT NOT NULL REFERENCES items,
    item TEXT NOT NULL REFERENCES items,
    revision INTEGER NOT NULL CHECK(revision >= 0),
    PRIMARY KEY(actor, item)
) STRICT;

PRAGMA user_version = 3;
