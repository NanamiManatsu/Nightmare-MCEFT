-- Fresh depot trial only. One immutable map setting per admission and one vault for all retired pieces.
CREATE TABLE insurance_rule (
    map TEXT PRIMARY KEY,
    enabled INTEGER NOT NULL CHECK(enabled IN (0,1))
) STRICT;

CREATE TABLE insured_raids (
    raid TEXT PRIMARY KEY REFERENCES admissions(raid),
    enabled INTEGER NOT NULL CHECK(enabled IN (0,1)),
    vault TEXT NOT NULL UNIQUE REFERENCES roots,
    sealed INTEGER CHECK(sealed IS NULL OR sealed>0)
) STRICT;

-- The host supplies synthetic balances and item values, never the client.
CREATE TABLE insurance_accounts (
    player TEXT PRIMARY KEY REFERENCES profiles,
    funding INTEGER NOT NULL CHECK(funding >= 0),
    tier INTEGER NOT NULL CHECK(tier BETWEEN 1 AND 4)
) STRICT;
CREATE TABLE insurance_orders (
    request TEXT PRIMARY KEY,
    player TEXT NOT NULL REFERENCES insurance_accounts,
    trader TEXT NOT NULL CHECK(trader IN ('PRAPOR','THERAPIST','JAEGER')),
    quote TEXT NOT NULL,
    paid INTEGER NOT NULL CHECK(paid > 0)
) STRICT;
CREATE TABLE policies (
    request TEXT NOT NULL REFERENCES insurance_orders,
    player TEXT NOT NULL REFERENCES profiles,
    item TEXT NOT NULL REFERENCES items,
    ended TEXT REFERENCES pmc_results,
    PRIMARY KEY(request,item)
) STRICT;
CREATE UNIQUE INDEX one_policy ON policies(player,item) WHERE ended IS NULL;

CREATE TABLE insured_entry (
    actor TEXT NOT NULL,
    item TEXT NOT NULL,
    request TEXT NOT NULL,
    PRIMARY KEY(actor,item),
    FOREIGN KEY(actor,item) REFERENCES pmc_entry,
    FOREIGN KEY(request,item) REFERENCES policies
) STRICT;

-- Only completed server objectives are represented here.
CREATE TABLE burials (
    event TEXT PRIMARY KEY,
    raid TEXT NOT NULL REFERENCES insured_raids,
    actor TEXT NOT NULL REFERENCES participants,
    item TEXT NOT NULL REFERENCES items,
    carried_before INTEGER NOT NULL CHECK(carried_before >= 1),
    command TEXT NOT NULL,
    UNIQUE(raid,item),
    UNIQUE(actor,carried_before)
) STRICT;
CREATE TABLE return_batches (
    batch TEXT PRIMARY KEY,
    raid TEXT NOT NULL REFERENCES insured_raids,
    player TEXT NOT NULL REFERENCES profiles,
    trader TEXT NOT NULL CHECK(trader IN ('PRAPOR','THERAPIST','JAEGER')),
    due INTEGER NOT NULL CHECK(due>0),
    delivered INTEGER CHECK(delivered IS NULL OR delivered>=due),
    expires INTEGER CHECK(expires IS NULL OR expires>delivered),
    UNIQUE(raid,player,trader),
    CHECK((delivered IS NULL)=(expires IS NULL))
) STRICT;
CREATE TABLE insurance_claims (
    request TEXT PRIMARY KEY,
    player TEXT NOT NULL REFERENCES profiles,
    batch TEXT NOT NULL REFERENCES return_batches,
    taken INTEGER NOT NULL CHECK(taken>0),
    command TEXT NOT NULL
) STRICT;
CREATE TABLE field_archive (
    raid TEXT NOT NULL REFERENCES insured_raids,
    item TEXT NOT NULL REFERENCES items,
    revision INTEGER NOT NULL CHECK(revision>=0),
    direct INTEGER NOT NULL CHECK(direct IN (0,1)),
    burial TEXT REFERENCES burials,
    batch TEXT REFERENCES return_batches,
    claimed TEXT REFERENCES insurance_claims,
    PRIMARY KEY(raid,item),
    CHECK(burial IS NULL OR batch IS NULL),
    CHECK(claimed IS NULL OR batch IS NOT NULL)
) STRICT;

-- A pending overflow belongs to exactly one SCAV result or one mail collection.
CREATE TABLE handoffs (
    actor TEXT PRIMARY KEY,
    player TEXT NOT NULL REFERENCES profiles,
    source TEXT NOT NULL UNIQUE REFERENCES roots,
    tray TEXT NOT NULL UNIQUE REFERENCES roots,
    archive TEXT NOT NULL UNIQUE REFERENCES roots,
    revision INTEGER NOT NULL CHECK(revision >= 0),
    complete INTEGER NOT NULL CHECK(complete IN (0,1)),
    mail TEXT UNIQUE REFERENCES insurance_claims,
    guest TEXT GENERATED ALWAYS AS (CASE WHEN mail IS NULL THEN actor END) STORED REFERENCES scav_results,
    CHECK(mail IS NULL OR mail=actor)
) STRICT;
PRAGMA user_version = 6;
