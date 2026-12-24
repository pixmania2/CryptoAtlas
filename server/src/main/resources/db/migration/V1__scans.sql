create table application (
    id          bigint generated always as identity primary key,
    name        text        not null unique,
    folder      text        not null,
    created_at  timestamptz not null default now()
);

-- One row per scan. A finished scan is never changed, so any two of them can be compared later.
create table scan (
    id              bigint generated always as identity primary key,
    application_id  bigint      not null references application on delete cascade,
    status          text        not null check (status in ('QUEUED', 'RUNNING', 'DONE', 'FAILED', 'CANCELLED')),
    options         jsonb       not null,
    progress        text        not null default '',
    problem         text,
    attempts        int         not null default 0,
    requested_at    timestamptz not null default now(),
    started_at      timestamptz,
    finished_at     timestamptz,
    heartbeat_at    timestamptz,
    tool_version    text,
    counts          jsonb,
    coverage        jsonb,
    conflicts       jsonb
);
create index scan_by_application on scan (application_id, id desc);
create index scan_waiting on scan (id) where status in ('QUEUED', 'RUNNING');
-- Two scans of one application at once would only repeat the same work.
create unique index scan_one_active on scan (application_id) where status in ('QUEUED', 'RUNNING');

-- Exactly what the scan returned, for exports that must match the command line tool's.
create table scan_document (
    scan_id  bigint primary key references scan on delete cascade,
    result   jsonb not null
);

create table finding (
    scan_id       bigint  not null references scan on delete cascade,
    id            text    not null,
    position      int     not null,
    algorithm     text    not null,
    family        text    not null,
    primitive     text    not null,
    verdict       text    not null,
    evidence      text    not null,
    resolution    text    not null,
    context       text    not null,
    part          text    not null,
    api           text    not null,
    raw_value     text,
    path          text    not null,
    line          int     not null,
    symbol        text    not null,
    reachable     boolean,
    seen_running  boolean,
    primary key (scan_id, id)
);

create table map_node (
    scan_id   bigint not null references scan on delete cascade,
    key       text   not null,
    kind      text   not null,
    label     text   not null,
    detail    text   not null,
    verdict   text,
    findings  text[] not null,
    primary key (scan_id, key)
);
create index map_node_by_key on map_node (key);

create table map_edge (
    scan_id   bigint not null references scan on delete cascade,
    source    text   not null,
    target    text   not null,
    link      text   not null,
    findings  text[] not null,
    primary key (scan_id, source, target, link)
);

-- Kept when an application is removed, so it has no reference to one.
create table audit_entry (
    id       bigint generated always as identity primary key,
    at       timestamptz not null default now(),
    action   text        not null,
    subject  text        not null,
    detail   text        not null default ''
);
