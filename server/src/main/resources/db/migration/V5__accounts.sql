-- People who sign in. As long as there are none, Crypto Atlas answers only this computer and asks for no password.
create table account (
    id          bigint generated always as identity primary key,
    name        text        not null,
    password    text        not null,
    role        text        not null check (role in ('VIEWER', 'EDITOR', 'ADMIN')),
    created_at  timestamptz not null default now()
);
create unique index account_name on account (lower(name));

-- What programs show instead of a password. They can only read. Only a digest is kept, so a token cannot be shown again.
create table access_token (
    id          bigint generated always as identity primary key,
    account_id  bigint      not null references account on delete cascade,
    name        text        not null,
    digest      text        not null unique,
    created_at  timestamptz not null default now(),
    used_at     timestamptz
);
create index access_token_by_account on access_token (account_id);

-- Entries from before this have nobody's name.
alter table audit_entry add column who text not null default '';
