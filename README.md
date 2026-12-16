# Card Authorization Engine

When someone swipes a company card, this service decides **approve or decline** in milliseconds, sets the money aside, and charges the final amount later. It's a small version of the systems behind corporate cards like Ramp and Brex: spending rules per card, holds, tips, refunds, and a double-entry ledger where every cent is accounted for.

![Live dashboard: swipes print as receipts with an approved or declined stamp, the reason, and the decision time](docs/dashboard.png)

<!-- After deploying, add: **Live demo:** https://your-dashboard.vercel.app -->

## What it does

- **Approves or declines swipes** and always says why: frozen card, blocked merchant category, over the per-purchase or monthly limit, not enough money.
- **Holds:** an approved swipe sets the money aside. The final charge comes later and can include a tip (up to 20% more). Uncharged holds expire after 7 days.
- **Cancellations and refunds**, never more than was charged.
- **No double charges:** the card network can send the same swipe or charge twice; it's recorded once and gets the same answer.
- **No overspending under load:** simultaneous swipes can't spend the same money or squeeze past a monthly limit.
- **Live dashboard:** every swipe prints as a receipt. Click one to see every rule that was checked. One button fires 1,000 swipes at once and then proves the books still balance.

## The hard problems, and how they're solved

| Problem | Solution |
|---|---|
| Rounding errors with money | Whole cents everywhere, never `double` ([`Money.java`](src/main/java/com/cardauth/engine/money/Money.java)) |
| A bug creating or destroying money | Postgres rejects any ledger transaction that doesn't sum to zero, any overdraft, and any edit to history |
| Two swipes spending the same last $40 | Row locks on the card and the company's account. Tested: 10 simultaneous $30 swipes on $40, exactly one approved |
| Deadlocks between swipes, charges and refunds | One fixed lock order everywhere. Tested: 80 concurrent operations on one company, zero deadlocks |
| The network sends the same message twice | Unique network ids; a repeat returns the original answer. Tested with both arriving at the same instant |
| A client retrying a top-up | `Idempotency-Key` header: same key, same response, money moved once |
| Explaining a decline | Every rule that ran is stored with the decision and shown on the receipt |

Why each choice was made: [docs/decisions.md](docs/decisions.md) · Step-by-step money flows: [docs/authorize-flow.md](docs/authorize-flow.md) · API: [docs/api.md](docs/api.md)

## Tech stack

**API:** Java 21, Spring Boot 3.5, PostgreSQL 16, Flyway, plain SQL with `JdbcClient` (no ORM, so every lock is visible), Server-Sent Events
**Tests:** JUnit 5, Testcontainers (real Postgres), MockMvc, k6 load test
**Dashboard:** React, TypeScript, Vite, Tailwind CSS, Motion, Recharts
**Ops:** Docker, Docker Compose, GitHub Actions

## Run it locally

You need **Java 21**, **Docker** and, for the dashboard, **Node 20+**. You don't need Maven: `./mvnw` downloads it.

```bash
make run          # starts Postgres and the API on :8080 (tables and demo data are created on first start)
make dashboard    # in a second terminal: the dashboard on http://localhost:5173
```

API docs: http://localhost:8080/swagger-ui.html

No `make`? Run `docker compose up -d`, then `./mvnw spring-boot:run`, and in another terminal `cd dashboard && npm install && npm run dev`.

### Try the API

```bash
# Swipe Maya's card (software only, $200 per purchase, $500 a month) at Figma
curl -s -X POST localhost:8080/network/authorizations -H 'Content-Type: application/json' -d '{
  "network_auth_id": "net_demo_1",
  "card_id": "d0000000-0000-0000-0000-000000000001",
  "amount_minor": 4900, "currency": "USD",
  "merchant": {"name": "Figma", "mcc": "5817", "country": "US"}}'
# → {"authorization_id":"...","approved":true,"available_after_minor":995100,"decision_ms":3.4}

# Same card at a bar: declined, and the response says why
# (change network_auth_id and set "mcc": "5813")
```

## Tests

```bash
make test       # every Java test, against a throwaway Postgres in Docker
make loadtest   # k6: realistic swipes at a running API, target p99 < 50 ms
```

What's covered: every decline reason, duplicate and simultaneous swipes, monthly limits under concurrency, captures with tips, partial captures, reversals, refunds, hold expiry, idempotent top-ups, the database's own money rules, and a 300-swipe stress test that checks the books afterwards.

## Demo data

Loaded automatically into an empty database:

| Card | Company | Rules |
|---|---|---|
| Maya `4242` | Acme Robotics ($10,000) | Software only, $200 per purchase, $500 a month |
| Leo `1881` | Acme Robotics | Travel and meals, $2,000 a month, no bars or gambling |
| Old Contractor `0007` | Acme Robotics | Frozen |
| Sam `5150` | Tiny Coffee Co ($40) | No gambling; the company only has $40 |

## Project structure

```
src/main/java/com/cardauth/engine/
  authorization/   approve/decline (AuthorizationService, AuthorizationRules),
                   captures, reversals, refunds (ClearingService), hold expiry job
  ledger/          double-entry ledger: the only way money moves
  card/            cards and spending rules
  company/         companies and top-ups
  simulator/       fake card network, stress test, demo data
  events/          live event stream for the dashboard
  idempotency/     safe retries
  money/           Money type (cents, no floats)
src/main/resources/db/migration/   schema, ledger rules and triggers (Flyway)
dashboard/                         React dashboard
docs/                              decisions, money flows, API, deploy guide
```

## Deploy

API on Railway (or any Docker host), dashboard on Vercel. Step by step: [docs/DEPLOY.md](docs/DEPLOY.md).

## License

MIT
