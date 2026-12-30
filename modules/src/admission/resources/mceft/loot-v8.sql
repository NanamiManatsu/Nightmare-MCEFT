-- Private grid moves consume a carry revision, never a ground revision.
CREATE TABLE carry_moves (
    actor TEXT NOT NULL REFERENCES participants,
    carried_before INTEGER NOT NULL CHECK(carried_before >= 1),
    item TEXT NOT NULL REFERENCES items,
    item_before INTEGER NOT NULL CHECK(item_before >= 0),
    source TEXT NOT NULL REFERENCES items,
    destination TEXT NOT NULL REFERENCES items,
    place TEXT NOT NULL CHECK(length(place) > 0),
    x INTEGER NOT NULL CHECK(x >= 0),
    y INTEGER NOT NULL CHECK(y >= 0),
    rotation TEXT NOT NULL CHECK(rotation IN ('NORMAL','QUARTER_TURN')),
    PRIMARY KEY(actor, carried_before),
    UNIQUE(item, item_before),
    CHECK(item <> source AND item <> destination)
) STRICT;

PRAGMA user_version = 8;
