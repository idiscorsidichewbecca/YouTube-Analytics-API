# Chewbecca Growth Hub — weekly backend

This module uses an independent PostgreSQL database, while the existing application's H2 database and provider credentials remain untouched. No new paid service, AI API subscription, asset storage or image generation is required.

## Configuration

- `APP_GROWTH_HUB_ENABLED=true`: enables the new REST/MCP modules and single scheduler.
- `GROWTH_HUB_JDBC_URL`: dedicated PostgreSQL JDBC URL, TLS required in production.
- `GROWTH_HUB_DB_USERNAME`, `GROWTH_HUB_DB_PASSWORD`: least-privilege app credentials. Never commit.
- `APP_GROWTH_HUB_DRY_RUN=true`: safe default; does not perform external writes. Existing community/performance dry-run switches also apply.
- Schema: `src/main/resources/growth-hub/V1__weekly_hub.sql` is applied separately to the dedicated database by its owner, not to the existing H2 Flyway schema.

Default admin schedule: Sunday 15:00, next day 07:00, Europe/Rome. Initially disabled until admin enables it. A change to the schedule affects future weeks; an existing week's execution deadline remains fixed. A missed report can be collected later the scheduled day; it is not replayed automatically on another day.

## Frontend REST contract

Same-origin dashboard planned; do not expose database credentials or share the admin/MCP token.

| Method | Path | Authorization |
|---|---|---|
| GET | /growth-hub/me | X-Growth-Token (individual) |
| GET | /growth-hub/weeks/{weekId}/tasks | X-Growth-Token (individual) |
| POST | /growth-hub/tasks/{id}/decision | X-Growth-Token (individual) |
| GET | /admin/growth-hub/status | existing admin |
| GET | /admin/growth-hub/members | existing admin |
| PUT | /admin/growth-hub/schedule | existing admin + X-Growth-Admin: true |
| POST | /admin/growth-hub/members/{id}/rotate-token | existing admin + X-Growth-Admin: true |
| POST | /admin/growth-hub/members/{id}/revoke-token | existing admin + X-Growth-Admin: true |

A new member token is returned once and stored only as a SHA-256 digest; rotate it if lost. Members are inactive until provisioned. The frontend must use HTTPS, avoid putting tokens in URLs or local logs and render all text as text, not untrusted HTML. Add a dedicated auth/session and CORS policy if hosting the frontend on a different origin.

Schedule body: {"day":7,"reportTime":"15:00","executionTime":"07:00","enabled":true,"revision":1}. Only admin can change it, optimistic revision required.

Decision body: {"revision":1,"decision":"APPROVED"}. Allowed decisions APPROVED, REJECTED, or DONE (only already-approved manual tasks). The server binds approvals to the authenticated assignee and immutable task revision. Every change is audited. Automatic tasks accept decisions only before the persisted deadline.

## Execution feedback for the team dashboard

Every task returned by the REST API (including after a decision) carries a `feedback` object:

- `approvalStatus`: PENDING, APPROVED, REJECTED (independent of execution outcome).
- `executionStatus`: WAITING_APPROVAL, NOT_PLANNED, MANUAL_PENDING, SCHEDULED, RUNNING, COMPLETED, SUCCEEDED, SIMULATED, BLOCKED, FAILED, NEEDS_REVIEW, EXPIRED.
- `label` and `message`: Italian user-facing text, derived from the durable status and result code; never a raw Google error body.
- `attentionRequired`: highlight failed, blocked, uncertain or previously approved expired operations.
- Existing task fields include `decidedAt`, `executionStartedAt`, `completedAt` and `resultCode`. Timestamps are returned separately, so a failed execution does not overwrite the approval.

Example: an approved title change blocked by a subsequent manual edit has approvalStatus APPROVED, executionStatus BLOCKED, label "Modifica bloccata", a reason explaining that the content changed, and attentionRequired true. A dry-run remains SIMULATED, never SUCCEEDED. The completion of manual tasks is declared by the member, not verified as a YouTube write. Ambiguous writes require manual inspection; no automatic retry is introduced. Reports and feedback retain the existing 28-day retention window.

Use GET /growth-hub/weeks/{weekId}/tasks after the scheduled execution to refresh results. No new binary uploads, notification service, schema, or paid storage is needed. The Angular dashboard still needs to render these fields.

## Reports and responsibilities

Six independent reports, each max 64 KiB, up to 10 automatically collected manual tasks. Collectors run sequentially. Missing or partial provider data are labeled instead of substituted with zero. Filippo receives only thumbnail review candidates, no generated images or stored binary assets. Reports use conservative YouTube data cutoff; comments scan a bounded two pages and can be partial.

The deterministic backend produces the six data reports. ChatGPT can enrich them with exact proposals using:
- chewbecca_hub_status
- chewbecca_hub_member_report
- chewbecca_hub_stage_video_action (Nicola; TITLE or DESCRIPTION)
- chewbecca_hub_stage_comment_action (Pietro; single reply)

MCP access is the existing administrator connection, NOT six separately authenticated team accounts. It cannot approve or execute Hub tasks. The authenticated REST dashboard is the approval boundary. An independent ChatGPT scheduled AI enrichment and the Angular frontend are not part of this backend release. Other actions (playlist, scheduling, stories, translations, thumbnail production) remain manual/assisted until a dedicated persisted approval adapter is implemented.

## Worker and retention

Single scheduled worker, up to 5 claims per tick and 20 executable proposals per week. Claims use PostgreSQL row locks and revision checks. Exact original and proposed text is revalidated by existing optimization/community services. No automatic replay of uncertain writes; stale content or changed draft is blocked. Disable the admin schedule to suspend future claims (a request already sent to a provider cannot be recalled).
Memory guard pauses at 80% of cgroup limit and resumes at 70%; fallback heap signal if unavailable. This is not a guarantee against container OOM, especially under concurrent legacy operations. Pool max 2, min idle 0. Reports and related tasks expire after 28 days; interrupted execution becomes UNKNOWN, no blind retries. No long-term archive of raw YouTube data is enabled here. API-policy review, real integration tests, and load tests remain necessary before live automated writes.

The feature is initially deployed in dry-run. No external publication, title edit or comment reply is authorized merely by deployment.
