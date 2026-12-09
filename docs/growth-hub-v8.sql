-- Dedicated Growth Hub PostgreSQL database. Apply before deploying the scheduler changes.
BEGIN;

CREATE TABLE gh_api_usage (
    quota_day date NOT NULL,
    bucket varchar(32) NOT NULL,
    used integer NOT NULL CHECK (used >= 0),
    PRIMARY KEY (quota_day, bucket)
);

CREATE TABLE gh_automation_health (
    job varchar(20) PRIMARY KEY,
    observed_after timestamptz NOT NULL DEFAULT now(),
    last_slot timestamptz,
    last_outcome varchar(16),
    last_code varchar(80),
    last_run_at timestamptz,
    consecutive_failures integer NOT NULL DEFAULT 0 CHECK (consecutive_failures BETWEEN 0 AND 3),
    blocked_at timestamptz
);

INSERT INTO gh_automation_health (job) VALUES ('REPORT'), ('EXECUTION');

ALTER TABLE gh_week ADD COLUMN report_started_at timestamptz;
ALTER TABLE gh_week ADD COLUMN report_retry_at timestamptz;
ALTER TABLE gh_task ADD COLUMN execution_retry_at timestamptz;

CREATE FUNCTION gh_block_new_proposals() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM gh_automation_health WHERE blocked_at IS NOT NULL) THEN
        RAISE EXCEPTION 'Growth Hub automation is paused' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER gh_task_pause_guard
BEFORE INSERT ON gh_task FOR EACH ROW
WHEN (NEW.status = 'PENDING')
EXECUTE FUNCTION gh_block_new_proposals();

GRANT SELECT, INSERT, UPDATE, DELETE ON gh_api_usage TO chewbecca_growth_app;
GRANT SELECT, UPDATE ON gh_automation_health TO chewbecca_growth_app;

COMMIT;
