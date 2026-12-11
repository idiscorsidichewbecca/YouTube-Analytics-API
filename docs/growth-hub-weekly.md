# Chewbecca Growth Hub — mobile-first team app

This module uses an independent PostgreSQL database, while the existing application's H2 database and provider credentials remain untouched. No new paid service, AI API subscription, asset storage or image generation is required.

## Configuration

- `APP_GROWTH_HUB_ENABLED=true`: enables the new REST/MCP modules and single scheduler.
- `GROWTH_HUB_JDBC_URL`: dedicated PostgreSQL JDBC URL, TLS required in production.
- `GROWTH_HUB_DB_USERNAME`, `GROWTH_HUB_DB_PASSWORD`: least-privilege app credentials. Never commit.
- `APP_GROWTH_HUB_DRY_RUN=true`: safe default; does not perform external writes. Existing community/performance dry-run switches also apply.
- Schema: `src/main/resources/growth-hub/V1__weekly_hub.sql` is applied separately to the dedicated database by its owner, not to the existing H2 Flyway schema. Apply `V2__proposal_lifecycle.sql` separately before deploying the mobile app (dedicated Neon database only).

Default admin schedule: Sunday 15:00, next day 07:00, Europe/Rome. Initially disabled until admin enables it. A change to the schedule affects future weeks; an existing week's execution deadline remains fixed. A missed report can be collected until the original execution deadline. An interrupted or failed report has its outcome recorded for the safety pause.

## Automation health and API budget

Apply [growth-hub-v8.sql](growth-hub-v8.sql) and then [growth-hub-v9.sql](growth-hub-v9.sql) to the dedicated PostgreSQL database before deploying this version. The migration is additive. The separate H2 database is unaffected.

- The Hub counts application requests before sending them. The YouTube Data API, Analytics, Reporting, search and upload have separate counters. The day resets at midnight in America/Los_Angeles. Approved executions and API writes can use the Data API and Analytics reserves.
- Default local ceilings are 4,000 Data units (1,000 reserved), 450 Analytics requests (75 reserved), 160 Reporting requests, 25 search requests and 25 upload initiations. These are starting settings for this deployment. Adjust `GROWTH_HUB_DATA_UNITS`, `GROWTH_HUB_DATA_RESERVE`, `GROWTH_HUB_ANALYTICS_REQUESTS`, `GROWTH_HUB_ANALYTICS_RESERVE`, `GROWTH_HUB_REPORTING_REQUESTS`, `GROWTH_HUB_SEARCH_REQUESTS` and `GROWTH_HUB_UPLOAD_REQUESTS` after comparing measured application use with the project's actual allocations and other clients. The panel shows application use, not the Google Cloud project's aggregate consumption.
- A local quota deferral is not a failed run. The report can resume before the week's existing execution deadline. An approved action rejected locally before dispatch remains approved and is retried after reset where the provider draft is still safely reusable.
- Three consecutive failed report runs or three failed execution batches trigger a persistent pause for new scheduled Growth Hub collections and applications. Successful runs reset the series for their phase. A dry run and local quota wait do not reset or increment the failure series. Admin can remove the pause explicitly. In-flight provider calls may complete.
- The admin state and `chewbecca_hub_status` expose `schedulingAllowed`, `automationHealth` and `apiBudget`. Any externally managed Growth Hub schedule should check `schedulingAllowed` before doing work and stop when it is false. Changing or resuming this app's scheduler does not edit those schedules.
- The weekly editorial automation waits for the current ISO week's report before collecting. Discovery of catalog relaunches has its own persistent 48-hour interval and only runs while that week's approval queue is open. It starts with catalog metadata, queries views for at most 60 shortlisted IDs in one batch, and stages at most two verifiable links for Nicola. The existing member approval and publication batch apply.
- Growth Hub Instagram collection and approved Meta actions have a separate local budget of 180 requests with 40 reserved. Set `GROWTH_HUB_META_REQUESTS` and `GROWTH_HUB_META_RESERVE` to fit the operating budget. This is a local quota for the Growth Hub; unrelated Reel and Story publication workflows keep their existing behavior.
- Three consecutive failed discovery runs also trip the same protection. A deferral resumes at the next local quota reset, without incrementing the failure streak.

## Frontend REST contract

React + TypeScript + Vite dashboard: open `/hub/`. The build is embedded in the existing Spring Boot jar and requires no separate Render service. Session tokens are held in page memory only, not browser storage. The admin switches profiles in read-only mode; an individual username/password-backed session is required to approve proposals.

| Method | Path | Authorization |
|---|---|---|
| GET | /growth-hub/me | X-Growth-Token (individual) |
| GET | /growth-hub/weeks/{weekId}/tasks | X-Growth-Token (individual) |
| POST | /growth-hub/tasks/{id}/decision | X-Growth-Token (individual) |
| GET | /admin/growth-hub/status | existing admin |
| GET | /admin/growth-hub/members | existing admin |
| GET | /admin/growth-hub/members/{id}/overview | existing admin, read-only |
| PUT | /admin/growth-hub/schedule | existing admin + X-Growth-Admin: true |
| POST | /admin/growth-hub/automation/resume | existing admin + X-Growth-Admin: true |
| POST | /growth-hub/admin/automation/resume | Hub admin session |
| POST | /growth-hub/session/login | username and password |
| POST | /growth-hub/session/password | limited first-login token |
| POST | /growth-hub/session/logout | session token |
| GET / PUT | /growth-hub/admin/accounts[/username] | Hub admin session |
| POST | /growth-hub/admin/accounts/{username}/disable | Hub admin session |
| GET / PUT | /admin/growth-hub/accounts[/username] | existing admin, X-Growth-Admin: true for writes |

Apply V3__individual_login.sql to the separate Neon database. Account identities are pre-seeded without passwords. To configure credentials, use the initial administrator setup link on the login screen and authenticate with the existing Chewbecca Studio administrator. The Hub admin is a separate account, with no authority over the existing MCP or global admin APIs. Temporary passwords are BCrypt-hashed, first login requires rotation, five failed attempts lock that account for 15 minutes, limited first-login tokens expire in 10 minutes, normal sessions in eight hours. Only session digests are stored. No credential material is committed. A new login revokes the previous session. The Hub admin can manage team passwords but cannot reset its own account; the original administrator can reset it through initial setup. Use HTTPS and do not share passwords in group chats.

Schedule body: {"day":7,"reportTime":"15:00","executionTime":"07:00","enabled":true,"revision":1}. Only admin can change it, optimistic revision required.

Decision body: {"revision":1,"decision":"APPROVED"}. Allowed decisions APPROVED, REJECTED, or DONE (only already-approved manual tasks). The server binds approvals to the authenticated assignee and immutable task revision. Every change is audited. A pending proposal may be approved until 15 days after creation. Approvals after the first execution slot are queued for the next weekly slot, with exact-text and provider-side revalidation. Manual tasks must be completed within the same 15-day window. Discarding deletes the task row; minimal hashed dedupe and audit metadata are retained for the report retention period.

## Execution feedback for the team dashboard

Every task returned by the REST API (including after a decision) carries a `feedback` object:

- `approvalStatus`: PENDING, APPROVED, REJECTED (independent of execution outcome).
- `executionStatus`: WAITING_APPROVAL, NOT_PLANNED, MANUAL_PENDING, SCHEDULED, RUNNING, COMPLETED, SUCCEEDED, SIMULATED, BLOCKED, FAILED, NEEDS_REVIEW, EXPIRED.
- `label` and `message`: Italian user-facing text, derived from the durable status and result code; never a raw Google error body.
- `attentionRequired`: highlight failed, blocked, uncertain or previously approved expired operations.
- Existing task fields include `decidedAt`, `executionStartedAt`, `completedAt` and `resultCode`. Timestamps are returned separately, so a failed execution does not overwrite the approval.

Example: an approved title change blocked by a subsequent manual edit has approvalStatus APPROVED, executionStatus BLOCKED, label "Modifica bloccata", a reason explaining that the content changed, and attentionRequired true. A dry-run remains SIMULATED, never SUCCEEDED. The completion of manual tasks is declared by the member, not verified as a YouTube write. Ambiguous writes require manual inspection; no automatic retry is introduced. Reports and feedback retain the existing 28-day retention window.

Use GET /growth-hub/weeks/{weekId}/tasks after the scheduled execution to refresh results. No new binary uploads, notification service, schema, or paid storage is needed. The React dashboard renders these fields in the Results section.

## Reports and responsibilities

Six independent reports, each max 64 KiB, at most ten new proposals per person per week and ten active proposals per person across all weeks. The cap applies to manual and AI proposals together. The weekly registry counts discarded proposals too. Recent unchanged expired proposals are blocked; the MCP report exposes expired items so new proposals can be based on fresh evidence. Collectors run sequentially. Missing or partial provider data are labeled instead of substituted with zero. Filippo receives only thumbnail review candidates, no generated images or stored binary assets. Reports use conservative YouTube data cutoff; comments scan a bounded two pages and can be partial.

The deterministic backend produces the six data reports. ChatGPT can enrich them with exact proposals using:
- chewbecca_hub_status
- chewbecca_hub_member_report
- chewbecca_hub_stage_video_action (Nicola; TITLE or DESCRIPTION)
- chewbecca_hub_stage_comment_action (Pietro; single reply)

MCP access is the existing administrator connection, NOT six separately authenticated team accounts. It cannot approve or execute Hub tasks. The authenticated REST dashboard is the approval boundary. An independent ChatGPT scheduled AI enrichment remains to be configured; the React frontend is included. Other actions (playlist, scheduling, stories, translations, thumbnail production) remain manual/assisted until a dedicated persisted approval adapter is implemented.

## Worker and retention

Single scheduled worker, up to 5 claims per tick; at most 10 new and 10 active proposals per person. Claims use PostgreSQL row locks and revision checks. Exact original and proposed text is revalidated by existing optimization/community services. No automatic replay of uncertain writes; stale content or changed draft is blocked. Disable the admin schedule to suspend future claims (a request already sent to a provider cannot be recalled).
Memory guard pauses at 80% of cgroup limit and resumes at 70%; fallback heap signal if unavailable. This is not a guarantee against container OOM, especially under concurrent legacy operations. Pool max 2, min idle 0. Reports and related tasks expire after 28 days; interrupted execution becomes UNKNOWN, no blind retries. No long-term archive of raw YouTube data is enabled here. API-policy review, real integration tests, and load tests remain necessary before live automated writes.

The feature is initially deployed in dry-run. No external publication, title edit or comment reply is authorized merely by deployment.

## First access by invitation

Apply `V4__first_access.sql` before deploying. The existing administrator can generate a private single-use invitation for each unconfigured identity (including the separate Hub admin). The Hub admin can invite team members only. Invite links contain a high-entropy secret in the fragment, removed from the browser address on load. The database holds only its digest and seven-day expiry. The invite is consumed atomically when the recipient chooses a password (14 characters minimum). No username-only public registration. The legacy administrator bootstrap remains protected by existing global authentication. The Hub-specific exception handler preserves 401/403/409 HTTP responses instead of mapping them to 500.


## Test straordinari Admin

La sezione Admin → Test automazioni consente di richiedere REPORT, RECENT, MID,
HISTORICAL, THUMBNAILS, RESULTS oppure ALL. Il worker esistente prepara o riutilizza
la settimana corrente e ripara esclusivamente i campi di calendario nulli di
settimane aperte, senza rischedulare attività o modificare scadenze già salvate.
Non pubblica modifiche e non modifica gli orari ricorrenti.

Il runner ChatGPT esterno deve prima chiamare `chewbecca_hub_status`, poi
`chewbecca_hub_test_claim(job)`. Se claimed è falso non esegue il test. Se vero,
usa il runId e weekId ricevuti, applica il proprio prompt con budget, cooldown e
staging PENDING, e chiama `chewbecca_hub_test_finish(run_id,job,outcome,detail)`
soltanto dopo il riscontro effettivo. Gli step sono serializzati; un errore
indipendente non blocca gli altri. Un test non sblocca le protezioni di quota,
autorizzazione, scadenze o approvazione.

**Limiti:** l'API backend non può invocare direttamente le automazioni ChatGPT
dell'account: serve un runner che interroghi il claim. La coda e il suo stato
sono attualmente in memoria del singolo worker; un riavvio li cancella, mentre
le proposte già salvate nel database rimangono. In caso di timeout, non
ripetere automaticamente un'operazione non confermata: verificare lo staging.
Prima di abilitare l'esecuzione automatica da Admin, collegare un runner e
verificare il suo ciclo end-to-end.
