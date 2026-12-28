-- Only one replica may bootstrap an empty database at a time.
BEGIN;
SELECT pg_advisory_xact_lock(30420971);
CREATE TABLE IF NOT EXISTS jobs (
    id uuid PRIMARY KEY,
    request_key varchar(100) UNIQUE NOT NULL,
    spec text NOT NULL,
    kind text NOT NULL,
    priority int NOT NULL CHECK (priority BETWEEN 0 AND 9),
    state text NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING','RUNNING','SUCCEEDED','DEAD')),
    attempts int NOT NULL DEFAULT 0,
    max_attempts int NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    due timestamptz NOT NULL,
    owner text,
    lease_until timestamptz,
    result text,
    error text,
    finished_at timestamptz,
    CHECK ((state='RUNNING') = (lease_until IS NOT NULL))
);
CREATE INDEX IF NOT EXISTS ready_jobs ON jobs (priority DESC, due, id) WHERE state='WAITING';
CREATE INDEX IF NOT EXISTS stale_jobs ON jobs (lease_until) WHERE state='RUNNING';
CREATE INDEX IF NOT EXISTS recent_jobs ON jobs (created_at DESC);
CREATE TABLE IF NOT EXISTS workers (
    name text PRIMARY KEY,
    seen timestamptz NOT NULL
);
CREATE INDEX IF NOT EXISTS workers_seen ON workers (seen, name);
CREATE TABLE IF NOT EXISTS schedules (
    id uuid PRIMARY KEY,
    cron text NOT NULL,
    spec text NOT NULL,
    due timestamptz NOT NULL
);
COMMIT;
