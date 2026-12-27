-- Players retain both private roots. Only direct slot occupants change roots on admission.
CREATE TABLE roots (
    id TEXT PRIMARY KEY,
    version INTEGER NOT NULL CHECK (version >= 0)
) STRICT;

CREATE TABLE profiles (
    player TEXT PRIMARY KEY,
    profile TEXT NOT NULL UNIQUE,
    stash TEXT NOT NULL UNIQUE REFERENCES roots,
    equipment TEXT NOT NULL UNIQUE REFERENCES roots,
    layout TEXT NOT NULL,
    source TEXT NOT NULL,
    CHECK (stash <> equipment)
) STRICT;

-- NULL raid and ground record a cancelled attempt. Success is the original team receipt.
CREATE TABLE admissions (
    request TEXT PRIMARY KEY,
    plan TEXT NOT NULL,
    raid TEXT UNIQUE,
    ground TEXT UNIQUE REFERENCES roots,
    CHECK ((raid IS NULL) = (ground IS NULL))
) STRICT;

-- A1 only represents active PMC participations. A player can be active only once.
CREATE TABLE participants (
    id TEXT PRIMARY KEY,
    raid TEXT NOT NULL REFERENCES admissions(raid),
    player TEXT NOT NULL REFERENCES profiles,
    carried TEXT NOT NULL UNIQUE REFERENCES roots
) STRICT;

CREATE UNIQUE INDEX one_participation ON participants(player);

CREATE TABLE templates (
    name TEXT NOT NULL,
    revision INTEGER NOT NULL,
    definition TEXT NOT NULL,
    PRIMARY KEY (name, revision)
) STRICT;

-- Each instance stores its only location. Nested items refer directly to their container.
CREATE TABLE items (
    id TEXT PRIMARY KEY,
    template TEXT NOT NULL,
    revision INTEGER NOT NULL,
    quantity INTEGER NOT NULL,
    charge INTEGER,
    remaining INTEGER NOT NULL,
    durability INTEGER NOT NULL,
    version INTEGER NOT NULL CHECK (version >= 0),
    found INTEGER NOT NULL CHECK (found IN (0,1)),
    root TEXT REFERENCES roots,
    parent TEXT REFERENCES items DEFERRABLE INITIALLY DEFERRED,
    place TEXT NOT NULL,
    x INTEGER,
    y INTEGER,
    rotation TEXT,
    FOREIGN KEY (template, revision) REFERENCES templates,
    CHECK ((root IS NULL) <> (parent IS NULL)),
    CHECK (parent <> id),
    CHECK ((x IS NULL AND y IS NULL AND rotation IS NULL AND root IS NOT NULL)
        OR (x IS NOT NULL AND y IS NOT NULL AND rotation IS NOT NULL))
) STRICT;

CREATE INDEX items_by_root ON items(root);
CREATE INDEX items_by_parent ON items(parent);
CREATE UNIQUE INDEX slot_occupant ON items(root, place) WHERE x IS NULL;
PRAGMA user_version = 1;
