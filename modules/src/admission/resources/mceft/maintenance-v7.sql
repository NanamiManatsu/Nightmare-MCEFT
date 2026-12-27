-- All times below are simulation milliseconds. A planned notice survives host restarts.
CREATE TABLE maintenance_config (
    singleton INTEGER PRIMARY KEY CHECK(singleton=1),
    duration INTEGER NOT NULL CHECK(duration>0)
) STRICT;
CREATE TABLE maintenance_windows (
    notice TEXT PRIMARY KEY,
    lifted INTEGER NOT NULL CHECK(lifted IN (0,1))
) STRICT;
CREATE UNIQUE INDEX one_maintenance ON maintenance_windows(lifted) WHERE lifted=0;
CREATE TABLE maintenance_targets (
    raid TEXT PRIMARY KEY REFERENCES admissions(raid),
    notice TEXT NOT NULL REFERENCES maintenance_windows,
    announced INTEGER NOT NULL CHECK(announced>=0),
    deadline INTEGER NOT NULL CHECK(deadline>announced)
) STRICT;
PRAGMA user_version = 7;
