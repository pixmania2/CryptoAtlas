-- What the scores assume. There is one set for everything, so there is at most one row.
create table assumptions (
    only_row  boolean primary key default true check (only_row),
    value     jsonb not null
);

-- What people know about a part that no scan can find out. It belongs to the application, so it outlives each scan.
create table part_facts (
    application_id  bigint not null references application on delete cascade,
    part            text   not null,
    exposure        double precision check (exposure between 0 and 1),
    criticality     double precision check (criticality between 0 and 1),
    secret_years    double precision check (secret_years between 0 and 100),
    trust_years     double precision check (trust_years between 0 and 100),
    primary key (application_id, part)
);

-- A plan is kept as it was calculated, so that a later one can be compared with it.
create table saved_plan (
    id              bigint generated always as identity primary key,
    application_id  bigint references application on delete cascade,
    name            text        not null,
    scenario        jsonb       not null,
    plan            jsonb       not null,
    created_at      timestamptz not null default now()
);
