-- Apply once to chewbecca_growth, not neondb or the primary application database.
-- Additive, idempotent and compatible with the previous backend.
BEGIN;
ALTER TABLE gh_proposal_registry ADD COLUMN IF NOT EXISTS lane varchar(24) NOT NULL DEFAULT 'LEGACY';
UPDATE gh_proposal_registry p SET lane=CASE
  WHEN t.member_id='matteo-galli' AND t.kind='COMMENT_REPLY' THEN 'YOUTUBE_COMMUNITY'
  WHEN t.member_id='matteo-galli' AND t.kind IN ('IG_COMMENT_REPLY','IG_COMMENT_HIDE') THEN 'INSTAGRAM_COMMUNITY'
  ELSE 'EDITORIAL' END
FROM gh_task t WHERE p.week_id=t.week_id AND p.member_id=t.member_id
  AND p.key_hash=encode(sha256(convert_to(t.dedupe_key,'UTF8')),'hex') AND p.lane='LEGACY';
-- Removed/rejected legacy rows cannot be classified; count them conservatively in every lane.
CREATE INDEX IF NOT EXISTS gh_registry_lane_idx ON gh_proposal_registry(member_id,week_id,lane);
CREATE TABLE IF NOT EXISTS gh_opportunity (
  week_id varchar(36) NOT NULL REFERENCES gh_week(id) ON DELETE CASCADE,
  source varchar(24) NOT NULL CHECK(source IN ('CATALOG','ARCHIVE','YOUTUBE_COMMENT','INSTAGRAM_COMMENT')),
  target_id varchar(160) NOT NULL,
  evidence_json jsonb NOT NULL,
  priority double precision NOT NULL DEFAULT 0,
  review_state varchar(16) NOT NULL DEFAULT 'NEW' CHECK(review_state IN ('NEW','REVIEWED','BLOCKED','PROPOSED')),
  review_reason varchar(1000),
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY(week_id,source,target_id),
  CHECK(octet_length(evidence_json::text)<=8192)
);
CREATE INDEX IF NOT EXISTS gh_opportunity_queue_idx ON gh_opportunity(week_id,source,review_state,priority DESC,target_id);
-- Existing dedicated app role, if provisioned. No new role or credential.
DO $ BEGIN
  IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='chewbecca_growth_app') THEN
    GRANT SELECT,INSERT,UPDATE ON gh_opportunity TO chewbecca_growth_app;
  END IF;
END $;
COMMIT;
