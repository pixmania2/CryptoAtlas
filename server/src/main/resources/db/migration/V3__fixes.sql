-- One row per try of a fix. A finished one is never changed, except to note the branch that was made from it.
create table fix (
    id              bigint generated always as identity primary key,
    application_id  bigint      not null references application on delete cascade,
    finding_id      text        not null,
    algorithm       text        not null,
    place           text        not null,
    recipe          text,
    title           text        not null,
    status          text        not null check (status in ('QUEUED', 'RUNNING', 'DONE', 'FAILED', 'CANCELLED')),
    progress        text        not null default '',
    problem         text,
    attempts        int         not null default 0,
    requested_at    timestamptz not null default now(),
    started_at      timestamptz,
    finished_at     timestamptz,
    heartbeat_at    timestamptz,
    result          text check (result in ('PASSED', 'FAILED', 'INCOMPLETE', 'PLAN')),
    report          jsonb,
    branch          text
);
create index fix_by_finding on fix (application_id, finding_id, id desc);
create index fix_waiting on fix (id) where status in ('QUEUED', 'RUNNING');
create unique index fix_one_active on fix (application_id, finding_id) where status in ('QUEUED', 'RUNNING');
