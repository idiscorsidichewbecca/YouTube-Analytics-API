-- Apply only to the dedicated Growth Hub PostgreSQL database before deployment.
-- Existing weeks and decisions retain their original deadlines; nullable snapshots
-- deliberately use the legacy fallback for historical rows.
BEGIN;
ALTER TABLE gh_schedule
  ADD COLUMN IF NOT EXISTS execution_day integer NOT NULL DEFAULT 7 CHECK (execution_day BETWEEN 1 AND 7),
  ADD COLUMN IF NOT EXISTS editorial_expiry_day integer NOT NULL DEFAULT 1 CHECK (editorial_expiry_day BETWEEN 1 AND 7),
  ADD COLUMN IF NOT EXISTS editorial_expiry_time time NOT NULL DEFAULT '09:00',
  ADD COLUMN IF NOT EXISTS thumbnail_day integer NOT NULL DEFAULT 1 CHECK (thumbnail_day BETWEEN 1 AND 7),
  ADD COLUMN IF NOT EXISTS thumbnail_time time NOT NULL DEFAULT '12:00',
  ADD COLUMN IF NOT EXISTS thumbnail_expiry_day integer NOT NULL DEFAULT 2 CHECK (thumbnail_expiry_day BETWEEN 1 AND 7),
  ADD COLUMN IF NOT EXISTS thumbnail_expiry_time time NOT NULL DEFAULT '09:00';
ALTER TABLE gh_week
  ADD COLUMN IF NOT EXISTS editorial_expiry_at timestamptz,
  ADD COLUMN IF NOT EXISTS thumbnail_execute_at timestamptz,
  ADD COLUMN IF NOT EXISTS thumbnail_expiry_at timestamptz;
COMMIT;
