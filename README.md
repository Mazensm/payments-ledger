# Payments Ledger

[![CI](https://github.com/Mazensm/payments-ledger/actions/workflows/ci.yml/badge.svg)](https://github.com/Mazensm/payments-ledger/actions/workflows/ci.yml)
![Java](https://img.shields.io/badge/Java-21-orange)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.5-6db33f)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-336791)

A double-entry payments ledger service: the core that sits underneath a wallet, a neobank, or a marketplace payout system. It moves money between accounts with the guarantees real payment systems need:

* **Money is never created or destroyed.** Every operation is a balanced transaction whose entries sum to zero.
* **No double spending under concurrency.** Hundreds of simultaneous transfers can't overdraw an account, lose an update, or deadlock.
* **Retries are safe.** A client that times out and retries with the same `Idempotency-Key` moves money exactly once, even if both requests arrive at the same moment.
* **History is immutable.** Mistakes are fixed with reversal transactions, never by editing rows. The database refuses updates and deletes on ledger tables.
* **The books can prove they balance.** A reconciliation endpoint checks every invariant on demand.

## How it works

### Double-entry accounting

Every account's balance is the sum of its entries. A $25 transfer from Alice to Bob is one transaction with two entries:

| Account | Amount (cents) |
| --- | --- |
| Alice | −2500 |
| Bob | +2500 |

Deposits and withdrawals work the same way against a per-currency `SYSTEM` account that represents the outside world, so even money entering the ledger is balanced. Amounts are `long` minor units (cents), never floating point.

### Concurrency: pessimistic locks in a global order

A transfer runs in one database transaction that:

1. Locks every account involved with `SELECT ... FOR UPDATE`, **always sorted by account id**
2. Checks currency and available funds against the locked, current balances
3. Writes the entries (with the running balance after each) and updates the cached balances

Because every transaction acquires locks in the same order, A→B and B→A transfers can't deadlock each other. A Postgres `CHECK` constraint backs up the overdraft rule in case application code ever had a bug.

### Idempotency done right

Money-moving endpoints require an `Idempotency-Key` header. The key and the response are stored **in the same database transaction as the money movement**, so they're committed together or not at all.

* Same key + same request → the original response is replayed (`Idempotency-Replayed: true`)
* Same key + different request → `422 idempotency-key-reused`
* Same key, two requests at the *same instant* → both run, but only one can insert the key (primary key). The other's entire transaction, transfer included, rolls back, and it replays the winner's response.

The test suite fires 12 identical requests concurrently and asserts exactly one transfer happened.

### Immutable history and reversals

`POST /api/transactions/{id}/reversal` posts the exact opposite of a transaction and links it with `reverses_id`, which is `UNIQUE` in the database so a transaction can only ever be reversed once. Reversals respect balances too: you can't reverse a payment the recipient already withdrew.

### Reconciliation

`GET /api/admin/reconciliation` verifies that all entries sum to zero, every transaction balances, and every cached account balance equals the sum of its entries. The integration tests run this check after **every** test.

## API

Interactive docs at `/docs` (OpenAPI / Swagger UI). Errors are [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) `application/problem+json` with a stable `code` field.

| Method | Path | |
| --- | --- | --- |
| POST | `/api/accounts` | open an account `{ownerName, currency}` |
| GET | `/api/accounts/{id}` | balance (minor units and formatted) |
| GET | `/api/accounts/{id}/statement` | paginated entries with running balance |
| POST | `/api/accounts/{id}/deposits` | 🔑 add money from outside |
| POST | `/api/accounts/{id}/withdrawals` | 🔑 send money out |
| POST | `/api/transfers` | 🔑 move money between accounts |
| GET | `/api/transactions/{id}` | a transaction and its entries |
| POST | `/api/transactions/{id}/reversal` | 🔑 undo a transaction |
| GET | `/api/admin/reconciliation` | prove the books balance |

🔑 = requires `Idempotency-Key`

```bash
curl -X POST localhost:8080/api/transfers \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: order-1234-payout' \
  -d '{"fromAccountId":"…","toAccountId":"…","amountMinor":2500,"description":"Order #1234"}'
```

| Error code | Status | Meaning |
| --- | --- | --- |
| `insufficient-funds` | 422 | includes `availableMinor` and `requestedMinor` |
| `currency-mismatch` | 422 | accounts use different currencies |
| `idempotency-key-reused` | 422 | key already used for a different request |
| `already-reversed` | 409 | transaction was already reversed |
| `not-found` | 404 | unknown account or transaction |

## Run it

```bash
docker compose up --build        # API on :8080, docs at http://localhost:8080/docs
```

Or with a local Postgres: `mvn spring-boot:run` (configure `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD`).

## Tests

```bash
mvn verify
```

Integration tests run over real HTTP against real Postgres (Testcontainers locally, a Postgres service container in CI):

* 200 random concurrent transfers across 4 accounts: no 500s, no deadlocks, no negative balances, total money conserved
* 12 concurrent requests with one idempotency key: exactly one transfer
* Retry replay, key reuse, overdraft rejection with nothing written, currency mismatch, reversal and double-reversal, reversal after funds were spent
* Reconciliation is asserted healthy after every test

## Design notes and next steps

* **Hot accounts.** Every deposit locks the per-currency system account, which caps deposit throughput. At scale I'd shard it into N sub-accounts and pick one at random.
* **Multi-currency.** FX would be two transactions through currency-specific system accounts at a quoted rate.
* **Outbox.** Publishing `transfer.completed` events reliably would use the transactional outbox pattern so events are never lost or sent for rolled-back transfers.
* **Key expiry.** Idempotency keys would expire after 24 to 72 hours via a cleanup job.

## Tech

Java 21 · Spring Boot 3.5 (Web, Data JPA, Validation, Actuator) · PostgreSQL 16 · Flyway · springdoc-openapi · JUnit 5 · AssertJ · Testcontainers · Docker · GitHub Actions
