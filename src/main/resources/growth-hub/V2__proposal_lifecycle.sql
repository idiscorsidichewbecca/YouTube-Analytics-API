alter table gh_task add column expires_at timestamptz not null default (now()+interval '15 days');
alter table gh_task add column execution_due_at timestamptz;
create table gh_proposal_registry (week_id varchar(36) not null references gh_week(id) on delete cascade, member_id varchar(32) not null references gh_member(id), key_hash varchar(64) not null, created_at timestamptz not null, discarded_at timestamptz, primary key(week_id,key_hash));
create index gh_proposal_registry_member on gh_proposal_registry(member_id,week_id);
create index gh_task_due on gh_task(status,execution_due_at);
create index gh_task_active on gh_task(member_id,status,expires_at);
