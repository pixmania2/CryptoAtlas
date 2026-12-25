-- One row per walk through the past of a project. Like a scan, a finished one is never changed.
create table replay (
    id              bigint generated always as identity primary key,
    application_id  bigint      not null references application on delete cascade,
    status          text        not null check (status in ('QUEUED', 'RUNNING', 'DONE', 'FAILED', 'CANCELLED')),
    steps           text        not null check (steps in ('AUTO', 'RELEASES', 'COMMITS')),
    most            int         not null check (most between 2 and 60),
    progress        text        not null default '',
    problem         text,
    attempts        int         not null default 0,
    requested_at    timestamptz not null default now(),
    started_at      timestamptz,
    finished_at     timestamptz,
    heartbeat_at    timestamptz
);
create index replay_by_application on replay (application_id, id desc);
create index replay_waiting on replay (id) where status in ('QUEUED', 'RUNNING');
create unique index replay_one_active on replay (application_id) where status in ('QUEUED', 'RUNNING');

-- What the project looked like at one commit, and what changed since the row before it.
create table replay_point (
    replay_id  bigint      not null references replay on delete cascade,
    position   int         not null,
    hash       text        not null,
    at         timestamptz not null,
    name       text        not null,
    subject    text        not null,
    counts     jsonb       not null,
    point      jsonb       not null,
    primary key (replay_id, position)
);

-- The exceptions that the last scan saw in atlas.yaml, so that the log can say when one came or went.
create table exceptions_seen (
    application_id  bigint primary key references application on delete cascade,
    exceptions      jsonb  not null
);
