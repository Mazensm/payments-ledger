-- Accounts hold a cached balance for fast reads. The source of truth is the sum of entries,
-- which the reconciliation endpoint verifies.
create table accounts (
    id              uuid primary key,
    owner_name      varchar(120) not null,
    currency        varchar(3)   not null,
    type            varchar(16)  not null,
    allow_negative  boolean      not null default false,
    balance_minor   bigint       not null default 0,
    version         bigint       not null default 0,
    created_at      timestamptz  not null default now(),
    -- Defense in depth: even if application code had a bug, Postgres refuses an overdraft.
    constraint balance_non_negative check (allow_negative or balance_minor >= 0),
    constraint currency_format check (currency ~ '^[A-Z]{3}$')
);

-- Exactly one "external world" account per currency, used for deposits and withdrawals.
create unique index one_system_account_per_currency on accounts (currency) where type = 'SYSTEM';

create table ledger_transactions (
    id           uuid primary key,
    kind         varchar(16)  not null,
    description  varchar(255),
    -- unique: a transaction can be reversed at most once, enforced by the database.
    reverses_id  uuid unique references ledger_transactions (id),
    created_at   timestamptz  not null default now()
);

create table entries (
    id                   bigserial primary key,
    transaction_id       uuid        not null references ledger_transactions (id),
    account_id           uuid        not null references accounts (id),
    amount_minor         bigint      not null check (amount_minor <> 0),
    balance_after_minor  bigint      not null,
    created_at           timestamptz not null default now()
);

create index entries_by_account on entries (account_id, id desc);
create index entries_by_transaction on entries (transaction_id);

create table idempotency_keys (
    key              varchar(128) primary key,
    request_hash     varchar(64)  not null,
    response_status  integer      not null,
    response_body    text         not null,
    created_at       timestamptz  not null default now()
);

-- The ledger is append-only. Corrections are new reversal transactions, never edits.
create function forbid_ledger_mutation() returns trigger as $$
begin
    raise exception 'ledger rows are immutable (% on %)', tg_op, tg_table_name;
end;
$$ language plpgsql;

create trigger entries_are_immutable
    before update or delete on entries
    for each row execute function forbid_ledger_mutation();

create trigger transactions_are_immutable
    before update or delete on ledger_transactions
    for each row execute function forbid_ledger_mutation();
