-- Dedicated Growth Hub PostgreSQL database. Apply after v8, before deploying incremental discovery.
BEGIN;
ALTER TABLE gh_automation_health ADD COLUMN claimed_at timestamptz;
ALTER TABLE gh_automation_health ADD COLUMN next_attempt_at timestamptz;
INSERT INTO gh_automation_health (job) VALUES ('DISCOVERY');
COMMIT;
