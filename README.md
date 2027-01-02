# Usage Wallet

A prepaid credit service for AI and API products that charge per use. Customers top up a wallet, and your product charges each request to it or reserves credits before a long job.

![Demo page with the balance, a top-up button and the transaction history](docs/demo.png)

- The balance can never go below zero, even with many requests at once.
- Sending the same request twice moves credits once.
- The ledger is append-only. Corrections are new entries.

Built with Java 21, Spring Boot 4.2, PostgreSQL 18 and Flyway.

## Run it

You need Docker.

```bash
cp .env.example .env      # then fill in the four passwords
docker compose up --build
```

| Address | What it is |
|---|---|
| http://localhost:8080 | Demo page, for local use. Off unless `DEMO_PAGE=true`, which Docker Compose sets. Sign in as `admin` with your `ADMIN_PASSWORD`. |
| http://localhost:8080/swagger-ui.html | API documentation |
| http://localhost:8080/actuator/health | Health check |

If a port is taken, set `APP_PORT` or `DB_PORT` in `.env`.

Without Stripe keys, the demo's top-up button adds test credits directly. With [test keys](#stripe), it opens Stripe Checkout.

## Use the API

These commands need `curl` and `jq`.

```bash
API=http://localhost:8080/api/v1
AUTH="admin:<your ADMIN_PASSWORD>"
post() { curl -s -u "$AUTH" -H 'Content-Type: application/json' -H "Idempotency-Key: $2" "$API$1" -d "$3"; }

WALLET=$(post /wallets - '{"customerId":"acme"}' | jq -r .id)
post /wallets/$WALLET/topups  topup-1  '{"amount":1000}'
post /wallets/$WALLET/charges charge-1 '{"amount":30}'
post /wallets/$WALLET/charges charge-1 '{"amount":30}'   # same key: same answer, no second charge

# Reserve before a job, then capture what it really cost. The rest is freed.
JOB=$(post /wallets/$WALLET/reservations job-1 '{"amount":500}' | jq -r .id)
post /wallets/$WALLET/reservations/$JOB/capture job-1-done '{"amount":320}'

curl -s -u "$AUTH" $API/wallets/$WALLET                  # balance: 650
curl -s -u "$AUTH" "$API/wallets/$WALLET/transactions?limit=10"
```

| Endpoint under `/api/v1` | Purpose | Account |
|---|---|---|
| `POST /wallets` | Create a wallet | service |
| `GET /wallets/{id}` | Balance, reserved and available credits | service |
| `GET /wallets/{id}/transactions` | History, newest first. Pass `nextBefore` as `before` for the next page | service |
| `POST /wallets/{id}/charges` | Charge usage | service |
| `POST /wallets/{id}/reservations` | Hold credits for 15 minutes, or `expiresInSeconds` up to 24 hours | service |
| `POST /wallets/{id}/reservations/{rid}/capture` | Charge the real cost, once | service |
| `POST /wallets/{id}/reservations/{rid}/release` | Cancel the hold | service |
| `POST /wallets/{id}/checkouts` | Start a Stripe test payment | service |
| `POST /wallets/{id}/topups` | Add credits without a payment | admin |
| `POST /wallets/{id}/adjustments` | Correct a mistake, with a reason | admin |

The `admin` account can use every endpoint. Everything that moves credits or starts a payment needs an `Idempotency-Key` header. Errors use RFC 9457 problem details, with a stable `type` such as `urn:usage-wallet:insufficient-credits`.

Credits are whole numbers. 1 credit is worth $0.001, so 1 cent buys 10 credits.

## How it stays correct

**One conditional update.** PostgreSQL locks the row and checks the condition again for each waiting request. No request can spend credits that another has just taken.

```sql
UPDATE wallet SET balance = balance + :balanceChange, reserved = reserved + :reservedChange
WHERE id = :id AND balance + :balanceChange - reserved - :reservedChange >= 0
```

**One transaction.** The balance change, its ledger entry and the saved idempotent response commit together or not at all. A rejected request saves nothing, so it can be retried with the same key.

**The database has the last word.** Check constraints refuse a negative balance and a capture above the reserved amount. Triggers refuse any update, delete or truncate on the ledger, a balance that does not match the last ledger entry, a change to a closed reservation, and refunding an entry twice.

**One winner per reservation.** Capture, release and expiry each require the status to be `HELD`. An expiry job runs every second.

**Stripe is credited once.** Credits are added only after a signed webhook says the payment is paid. The checkout session id is unique in the ledger, because Stripe may repeat an event or send two events for one payment.

## Tests

```bash
mvn verify      # needs Java 21, Maven and Docker
```

The tests run against real PostgreSQL through Testcontainers, mostly over real HTTP. Among other things, they check that:

- 200 simultaneous 1-credit charges on a wallet with 100 credits give exactly 100 successes and a balance of 0
- the same charge sent twice moves credits once
- the balance equals the sum of the ledger after 1,600 random operations from 16 workers
- capturing more than was reserved is rejected

No load benchmark has been run, so this README makes no claim about throughput.

## Stripe

Only test mode works. The app refuses to start with a live key and rejects live-mode events.

You do not need a Stripe account. Logged out, a recent [Stripe CLI](https://docs.stripe.com/stripe-cli) can create an anonymous test sandbox that lasts 7 days:

```bash
stripe sandbox create --email you@example.com     # prints the secret key
stripe listen --print-secret                      # prints the webhook secret
```

Put them in `.env` as `STRIPE_SECRET_KEY` and `STRIPE_WEBHOOK_SECRET`, both or neither, and restart the app. Then forward Stripe's events to it and pay with the test card 4242 4242 4242 4242:

```bash
stripe listen --forward-to localhost:8080/api/v1/stripe/webhook
```

**What has been tested:** one payment from the demo page through Stripe's hosted checkout in such a sandbox, including Stripe sending the same event again, which credited nothing extra. The automated tests use a fake Stripe server and locally signed events. Live payments have never been tested.

## Limits

- **Refunds and disputes** are not handled automatically. The credits may already be spent, and a balance cannot go below zero. Use an adjustment.
- **One busy wallet** processes its changes one at a time. A request that waits 2 seconds for it gets a 503 and can be retried with the same key. All wallets share one connection pool, so a stuck wallet can slow the others down for about that long.
- **Late captures fail.** If a job outlives its reservation, the capture is rejected. Choose a long enough expiry.
- **Idempotency records** are never deleted.
- **The ledger rules** stop the app's own database account, which cannot change entries or remove triggers. They cannot stop the database owner, which only migrations use.
- **One product per deployment.** There are two shared accounts and no multi-tenancy.
- **HTTPS is required** in front of any real deployment, because passwords are sent with every request.
