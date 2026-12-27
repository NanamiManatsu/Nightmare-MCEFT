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
PRAGMA user_version = 5;
