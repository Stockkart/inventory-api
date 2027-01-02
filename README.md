# Stock Kart – Inventory API

Backend API for the Stock Kart inventory management system. A Spring Boot–based multi-module application with MongoDB, supporting inventory, billing, plans, OCR invoice parsing, and extensible plugins.

---

## Table of Contents

- [Project Overview](#project-overview)
- [Local Setup with Docker](#local-setup-with-docker)
- [Deploying](docs/deploying.md) — staging, production, branch deploys, rollback
- [Multimodule Structure](#multimodule-structure)
- [Project Structure](#project-structure)
- [Contributing Guidelines](#contributing-guidelines)

---

## Project Overview

Stock Kart Inventory API provides:

- **Inventory & product management** – Lots, units, pricing, stock tracking
- **Checkout & sales** – Cart, billing, tax, schemes, refunds
- **Plans & usage** – Subscription plans, usage tracking, payment webhooks
- **OCR invoice parsing** – Parse invoices via AWS Textract, OpenAI, or Gemini
- **Documents & invoicing** – Invoice generation, PDF handling
- **User & shop management** – Multi-shop, roles, invitations
- **Reminders** – Low-stock alerts, SSE events, expiry reminders
- **Notifications** – Email (Resend), WhatsApp-ready; signup/login emails
- **Analytics** – Customer analytics, dashboards
- **Plugin engine** – Extensible domain plugins (medical, sports, …)
- **Vertical schemas** – DB-backed `vertical_schemas`; schema-driven validation and UI metadata

**Tech stack:** Java 21, Spring Boot 3.3, MongoDB, Maven, MapStruct, Lombok

---

## Local Setup with Docker

### Prerequisites

- **Docker** and **Docker Compose**
- **Java 21** (for local Maven builds)
- **Maven 3.9+** (or use `./mvnw` if available)
- **MongoDB** – local or hosted (e.g. MongoDB Atlas)

### 1. Clone and configure environment

```bash
git clone <repository-url>
cd inventory-api
```

Copy the example environment file and edit it:

```bash
cp .env.example .env
```

Edit `.env` and set at least:

| Variable | Description | Example |
|----------|-------------|---------|
| `DB_URI` | MongoDB connection URI | `mongodb://localhost:27017/inventory` or Atlas URI |
| `CLIENT_URL` | Frontend origin for CORS | `http://localhost:3000` |
| `CAFE_GUEST_URL` | Optional separate host for cafe table-QR links (same web app behind it); also allowed by CORS on `/api/public/cafe/**`. Blank uses the first `CLIENT_URL` origin | `https://order.stockkart.co.in` |
| `OCR_PROVIDER` | OCR provider: `aws-textract`, `chatgpt`, `gemini` | `chatgpt` |
| `OPENAI_API_KEY` | Required when `OCR_PROVIDER=chatgpt` | `sk-...` |
| `GEMINI_API_KEY` | Required when `OCR_PROVIDER=gemini` | `...` |
| `UPLOAD_TOKEN_EXPIRY_MINUTES` | Upload token validity | `15` |

Optional (for AWS Textract):

- `AWS_ACCESS_KEY`, `AWS_SECRET_ACCESS`, `AWS_REGION`

Optional (for the admin app):

StockKart admins are separate from shop users: they live in `admin_users`, sign in at
`POST /api/v1/admin/auth/login`, and their sessions work only on `/api/v1/admin/**`. Shop-user
tokens get 401 on those paths, and admin tokens get 401 everywhere else. Shop approval
(`/api/v1/shops/admin/**`) is not an admin-session path: it needs a shop-app `SUPER_USER` sign-in.

Admin sign-in refuses every failure with one message, and failed attempts are limited per container
(`admin.sign-in.*` in `application.properties`): 5 per client address and account and 20 per client
address in 15 minutes, 300 per minute overall (then 429); 20 failures on one account lock it for 15
minutes. Sign-ins, failures, locks, sign-outs and password changes are written to `audit_entries`.

| Variable | Description | Example |
|----------|-------------|---------|
| `ADMIN_CLIENT_URL` | Admin app origin; the only origin CORS allows on admin paths, and the base of password-reset links (`<url>/reset-password?token=…`) | `https://admin.stockkart.in` |

The first admin account is written to `admin_users` by the owner with a script (BCrypt `passwordHash`,
`active: true`, `mustChangePassword: true`); the API creates none on startup. Further admins are added
from the admin app, which shows the new admin's one-time password once.

### Brokers

Brokers are a third kind of account, separate from shop users and admins: they live in `broker_users`,
sign in at `POST /api/v1/broker/auth/login`, and their sessions work only on `/api/v1/broker/**`
(admin and shop tokens get 401 there, broker tokens get 401 everywhere else). Sign-in behaves like
admin sign-in (same refusal message, `AdminSignInLimiter`, 20-failure lock, 12-hour sessions).

Statuses: `INVITED` (no password yet) -> `PENDING` (invite accepted, awaiting
admin) -> `APPROVED` or `REJECTED`; an approved broker can be `SUSPENDED` and reinstated. Admin approves
every broker; a child cannot be approved before its parent is `APPROVED`. KYC is not needed for approval:
a broker submits it before or after approval, and withdrawals are refused ("Complete your KYC before
withdrawing") until it is in.
Only `APPROVED` brokers can invite. The tree is `parentBrokerId` plus stored `ancestorIds`
(top -> parent); brokers see only their own subtree (id, name, status, counts).

Rulings: (1) status changes, KYC submit and the withdrawals-blocked flag are conditional field updates
in `BrokerUserWriter` (a request that lost a race gets "changed meanwhile", never overwrites); (2) an
invite for an email that is already an admin, shop or broker account answers an admin inviter with
"This email cannot be invited" but answers a broker inviter with a normal-looking success (nothing is
saved or sent), so brokers cannot probe which emails have accounts.

Invite links are single use, valid 7 days, and a resend voids the old link (only the SHA-256 is stored).
They point at `ADMIN_CLIENT_URL` (`<url>/broker/accept-invite?token=...`).

When the broker's invite e-mail cannot be sent (the BROKER sender is off or not configured), the invite and
resend responses carry `inviteLink` so the inviter can pass it on; otherwise it is absent. In the same case
broker forgot-password answers "Ask your admin for a reset link", and the admin uses
`POST /api/v1/admin/brokers/{id}/reset-link`.

**E-mail senders.** Four setting groups, each with `_RESEND_API_KEY`, `_RESEND_FROM_EMAIL` and
`_RESEND_FROM_NAME`: `RESEND_*` (DEFAULT), `SIGNUP_OTP_RESEND_*` (falls back to DEFAULT when its key is
blank), `LOGIN_ALERT_RESEND_*` and `BROKER_RESEND_*` (off when the key is blank). A sender with a key but
no from-address is skipped with a warning. Five switches turn kinds off: `EMAIL_LOGIN_ALERT_ENABLED`,
`EMAIL_FORGOT_PASSWORD_ENABLED`, `EMAIL_PAYSLIP_ENABLED`, `EMAIL_BROKER_ENABLED` (default `true`) and
`EMAIL_SIGNUP_OTP_ENABLED` (default `false` until Resend delivery is verified).

| Variable | Description | Example |
|----------|-------------|---------|
| `BROKER_DATA_KEY` | AES-256-GCM key for broker Aadhaar and bank account numbers: base64 of 32 bytes (`openssl rand -base64 32`). Required before any KYC is submitted; losing it makes stored values unreadable | (secret, never commit) |

Aadhaar and account numbers are stored encrypted with their last four digits beside them; every
response shows only `XXXX-XXXX-1234` and `••••6621`. The admin `kyc/reveal` call returns the full values
and writes a `BROKER_KYC_REVEALED` audit entry without them.

Indexes are created by the owner script `broker-indexes-20261209.py` (in `stockkart-local`, run per
environment; the API creates none).

| Endpoint | Notes |
|---|---|
| `POST /api/v1/broker/auth/login`, `/accept-invite`, `/forgot-password`, `/reset-password` | Public. Accept-invite `{ token, password }` signs the broker in |
| `POST /api/v1/broker/auth/logout`, `/change-password`, `GET /auth/me` | Broker session |
| `PUT /api/v1/broker/me/kyc` | First KYC and bank details, once, while `PENDING`, `APPROVED` or `SUSPENDED`: refused when `kycSubmittedAt` is set (enforced by a conditional update, so parallel submits cannot both win); later changes use `/kyc-change` |
| `POST/GET /api/v1/broker/invites`, `POST /invites/{id}/resend` | Approved brokers invite and resend for direct children |
| `GET /api/v1/broker/network` | Own subtree, no contact or KYC data |
| `POST /api/v1/admin/brokers/invite`, `/{id}/resend-invite` | Admin invites top-level brokers |
| `GET /api/v1/admin/brokers?status=`, `/tree`, `/{id}` | Masked list, whole forest, one broker |
| `POST /api/v1/admin/brokers/{id}/approve`, `/reject`, `/suspend`, `/reinstate` | Reject, suspend and reinstate need `{ reason }` |
| `PUT /api/v1/admin/brokers/{id}/withdrawals-blocked` | `{ blocked, reason }` |
| `POST /api/v1/admin/brokers/{id}/kyc/reveal` | Full Aadhaar and account number; audited |
| `POST /api/v1/admin/brokers/{id}/reset-link` | Admin only. Returns `{ link, expiresAt }`: a 1 h link that replaces any earlier one, so an admin can set a broker's password; audited as `BROKER_PASSWORD_RESET_LINK` |
| `POST /api/v1/auth/signup/otp` | Public. Body is the sign-up details; answers `{ otpRequired, expiresInSeconds?, resendAfterSeconds? }` and e-mails the code when one is needed. Limits: 10 per hour per IP, 60 s between sends, 5 sends per e-mail a day, `SIGNUP_OTP_DAILY_CAP` a day overall (`429` when hit) |

#### Broker rules, vouchers and moving a broker

One `broker_rules` document per broker: a pool rule (top-level brokers only, admin-set; margin <= 100% and
payment + training bonus <= 100%), a commission rule (every other broker, set by its parent only; each
cut 0-100%) and sell rights (plan code + max discount as a percent of the room between the plan's yearly price and its base
price, GST included: 100% is the base price, so a right can never take a plan below it). Admin sets a top-level broker's
rights; for any other broker only its parent can, inside the parent's own rights, and admin only reads them. A broker's
effective rights are its own narrowed by every ancestor's (`BrokerRightsResolver`), recomputed on every
use. Every real change writes `broker_rule_changes`, an audit entry, a `broker_notices` row and an email;
saving the same value writes nothing. Rule changes apply to future sales only.

A broker voucher is a plan voucher (`target=PLAN`, `singleUsePerShop=true`) with `brokerId` set. Creation
needs an `APPROVED` broker, a plan in its effective rights, a discount (in rupees at the list price) no
more than the broker's max, and a price not below the plan's base price. At checkout `BrokerVoucherGate`
checks the same against the broker's current rights and rejects with one generic message. A voucher
without `brokerId` is an admin voucher and is never touched by the gate.

Brokers cannot sell HR plans: giving selling rights on one is refused for admins and parents alike
(`BrokerPlanPort`), a broker cannot make a voucher for one, and the gate rejects any that exists. An admin's
HR plan voucher can pay one broker instead, see "Broker cut on an HR plan voucher" below.

Rulings: only an `APPROVED` broker can edit its children's rules or change a voucher's active flag. A
voucher an admin turned off carries `deactivatedByType=ADMIN`; the broker cannot turn it back on. When a
broker's sell rights are saved, every descendant whose effective rights shrink gets one notice and
email (moves already notify each cut broker through the same rule-change path).

Admin moves a broker (and its branch) with `BROKER_MOVE`: the new parent must be approved and not the
broker or inside its branch; the new rule comes with the move (pool rule if it becomes top-level, else a
commission rule); sell rights wider than the new parent allows are cut down, listed by the preview.

| Endpoint | Notes |
|---|---|
| `GET /api/v1/broker/me/rules`, `/notices`, `POST /notices/{id}/read` | Own rules (with effective rights) and notices |
| `GET /api/v1/broker/network/{childId}/rules`, `PUT .../commission-rule`, `PUT .../sell-rights` | Direct children only; anyone else is 404 `Broker not found` |
| `GET/POST /api/v1/broker/vouchers`, `POST /preview`, `PUT /{id}/active` | A broker's own plan vouchers |
| `GET /api/v1/admin/brokers/{id}/rules`, `PUT .../pool-rule`, `.../commission-rule`, `.../sell-rights`, `GET .../rule-changes` | Admin reads any broker; writes pool rule and sell rights of top-level brokers only (a child's rules are its parent's to set) |
| `POST /api/v1/admin/brokers/{id}/move/preview`, `POST .../move` | Body `{ newParentBrokerId, commissionRule \| poolRule, reason }` |

Indexes for these collections are in the owner script `broker-rules-indexes-20261209.py`.

#### Broker sale ledger

A shop's first paid plan bought with a broker's voucher is paid out by `BrokerSaleStep` (fulfilment order
35, before the referral step). `S` (the plan line after the broker voucher; wallet credit never cuts it, spec 2.4, and an upgrade credit taken off the line does) and `B` (the
plan's `basePrice`) are taken ex-GST at the order's GST rate, the pool is `(S-B) x margin% + B x
payment% + B x training%` (never above `S`, margin 0 when `S < B`), and it is split up the chain: each
broker keeps what is left after its parent's cut of everything it holds (`BrokerPoolCalculator`, rounded
to paise so the rows add up to the pool exactly). The shop gets one `broker_shop_links` row (unique per
shop; first paid wins, later orders pay nothing) and one `broker_ledger` SALE row per broker and part
(unique `(orderId, brokerId, part)`), written together in `MongoTx.BROKER_SALE`. A sale also supersedes the
shop's referral attribution (`SUPERSEDED`), so no referral reward is paid for it. A broker voucher is
refused at checkout when the shop is linked to any broker or has ever paid for a plan (admin grants at
amount 0 do not count); `BrokerSaleService` re-checks the paid-before rule ignoring the order's own
transaction. The referral supersede runs inside the `BROKER_SALE` transaction, `BrokerSaleStep` rethrows
every failure so fulfilment retries the order, and a chain with a missing broker pays nobody and throws.

**Broker cut on an HR plan voucher.** An admin's `PLAN` voucher for an HR plan with a `basePrice` above 0 can name an
`APPROVED` broker and a cut: `cutBrokerId`, `cutType` (`PERCENT` or `FLAT`) and `cutValue`, all set or all
empty. `brokerId` stays null, so no pool or chain rule applies. `BrokerCutCalculator` takes the percent from
what the shop paid for the plan (after the voucher, without GST or extra staff) and never lets the cut go
above that amount less the base price without GST. Creation refuses a larger cut and names the most allowed, and
refuses a cut that rounds to 0;
if the plan's price or base price changes later, the sale lowers the cut to fit. The whole cut is one
`VOUCHER_CUT` row for that broker, `AVAILABLE` (`HELD_REVIEW` when the broker owns the shop), written with the
shop link in the same transaction; the snapshot keeps `cutType`, `cutValue`, `cutMax` and `cutAmount`. No
row, no link and no change to the shop's referral when the broker is not `APPROVED` at the sale, the shop paid for a
plan before, or the cut is 0; the order completes and the discount stands.

The ledger is append-only: no code updates or deletes a row. SALE rows start `AVAILABLE` (margin, payment, voucher cut)
or `HELD_TRAINING`; when the shop's owner or contact matches the seller or any broker above it (email or
phone) every row starts `HELD_REVIEW` and the link has `selfSale=true`. Every later change is a follow-up
row pointing at the SALE row (`refRowId`), at most one per `step` (unique `(refRowId, step)`):
`REVIEW` (`REVIEW_APPROVED` or `FORFEITED`, by admin), `PAYOUT` (`TRAINING_RELEASED` or `FORFEITED`) and
`REVERSAL` (`REVERSED`, the negative amount, on a lost chargeback or exceptional refund via
`BrokerSaleReversalStep`; never on forfeited rows). A row's status and every balance are derived from its
follow-ups (`BrokerBalanceService.statusOf`); a reviewed self-sale's training part still waits for sign-off.
Balances can go negative after a reversal. Follow-up rows carry the sale row's amount, so **never sum
ledger rows by amount**: every balance and every row total goes through `statusOf` (the only plain sum,
the review queue's `totalAmount`, adds SALE rows already filtered to `HELD_REVIEW`). Reversal and review
decisions read their rows inside `MongoTx` (`BROKER_REVERSAL`, `BROKER_REVIEW`).

**Concurrent flows (guard documents).** MongoDB aborts a transaction only when two of them write the same
document, and these flows each insert different ledger rows, so they would never collide on their own. Each
flow therefore first bumps a guard document (`$inc version`, upserted by `_id` in `broker_ledger_guards`,
`BrokerLedgerGuard`) as its first write inside `MongoTx`, and reads its rows only afterwards: the flows that
decide from an order's rows (reversal, review approve/forfeit) bump `order:<orderId>`; a reversal also bumps
`broker:<brokerId>` for every broker it writes a row for, before inserting. The loser gets a write conflict,
`MongoTx` runs it again, and the second read sees the winner's rows. Guard documents are never read and need
no index.

| Endpoint | Notes |
|---|---|
| `GET /api/v1/broker/balance`, `/earnings?page=&size=` | Own balance (available, heldTraining, heldReview, reversedTotal) and own SALE rows, newest first |
| `GET /api/v1/admin/broker-ledger?brokerId=&orderId=` | Every row (follow-ups included) of a broker and/or an order |
| `GET /api/v1/admin/broker-reviews` | Self-sales waiting for a decision, one entry per order |
| `POST /api/v1/admin/broker-reviews/{orderId}/approve` (optional `{ reason }`), `/forfeit` (`{ reason }` required) | One follow-up per held row; a second decision is refused |

Indexes for the ledger are in the owner script `broker-ledger-indexes-20261209.py`; run it before the sale
step is live (its unique indexes are what prevent a double payout).

#### Broker training, withdrawals and bank changes

Training: a TRAINING row stays `HELD_TRAINING` until an admin signs off the sale. `POST
/api/v1/admin/broker-training/{orderId}/confirm` inserts `TRAINING_RELEASED` (step `PAYOUT`) for every
held TRAINING row of the order, `.../forfeit` (`{ reason }` required) inserts `FORFEITED`; one decision
per order (a second one, or one after a reversal, is refused). `GET /api/v1/admin/broker-training?status=PENDING`
lists the orders still waiting.

Pool preview: `GET /api/v1/admin/broker-pool-preview?planCode=&marginPct=&paymentBonusPct=&trainingBonusPct=[&shopPays=]`
is a read-only worked example for the admin's pool rule form. It validates the percentages like a save
would and returns what one sale of the plan puts in the pool (`saleExGst`, `baseExGst`, `margin`,
`payment`, `training`, `total`); `shopPays` (GST included) defaults to the plan's yearly price. A plan with
no base price returns `message` and no amounts. Nothing is saved.

Sell right preview: `GET /api/v1/admin/broker-sell-right-preview?planCode=&maxDiscountPercent=` is the same kind of
read-only example for a sell right: the plan's yearly price, the base price, the room between them
(`maxAmount`, what 100% means), the entered percent of that room in rupees (`discount`) and the price after it.
A broker sees the same example for the rights it really holds: `GET /api/v1/broker/me/sell-right-preview` returns
one row per effective right (parents' limits applied).

Withdrawals: `POST /api/v1/broker/withdrawals` (no body) asks to be paid the whole available balance,
which must be at least `broker.withdrawal.minimum` (default `5000.00`). APPROVED and SUSPENDED brokers can
apply; refused when `withdrawalsBlocked`, KYC is not submitted ("Complete your KYC before withdrawing"), a bank change is awaiting approval, a
request is already OPEN, or the balance is below the minimum or negative. One `MongoTx` (`BROKER_WITHDRAWAL`)
inserts a negative `WITHDRAWAL_HOLD` ledger row (so the amount leaves `available`) and the `broker_withdrawals`
request, which copies the amount, the masked bank snapshot and the TDS figures (`broker.withdrawal.tds-percent`,
default `0`, recorded as `tdsPercent`, `tdsAmount`, `netPayable`; not enabled). Admin: `GET
/api/v1/admin/broker-withdrawals?status=`, `POST .../{id}/pay` (`{ utr, note }`, UTR 6-40 letters or digits,
unique) inserts `WITHDRAWAL_PAID` and `POST .../{id}/reject` (`{ reason }`) inserts `WITHDRAWAL_RELEASED`
(step `WITHDRAWAL_DECISION`, once per hold). The status update is conditional on `OPEN`, so of two admins one
wins and the other is told the request was already decided. The balance adds `withdrawalPending`,
`withdrawnTotal` and `debt` (a reversal after payout leaves `available` negative, which blocks the next
apply until it is positive again).

KYC lock and change requests: KYC details cannot be edited once submitted. An APPROVED (or SUSPENDED) broker
who has submitted KYC (else "Submit your KYC first") asks for a change with `PUT /api/v1/broker/me/kyc-change` `{ address?, qualification?, aadhaarNumber?,
bankHolderName?, bankName?, bankAccountNumber?, ifsc? }` (bank fields all or none; fields equal to the live
values are dropped; nothing left means "Nothing to change"; same validation as KYC). `GET .../kyc-change` returns
the pending request or null. `PUT/GET /api/v1/broker/me/bank` remain as bank-only aliases. It stores a
`broker_bank_changes` row (the collection keeps its old name) with Aadhaar and account encrypted; one PENDING per
broker, a new submit replaces it. Responses carry each requested value and its current counterpart
(`address/currentAddress`, `qualification`, `aadhaarMasked` as XXXX-XXXX-1234, `accountMasked` as ••••1234, ...),
`status`, `rejectReason`, `requestedAt`, `decidedAt`, and `brokerName` on the admin list. Admin:
`GET /api/v1/admin/brokers/kyc-changes?status=PENDING`, `POST .../{id}/approve`, `POST .../{id}/reject`
`{ reason }` (`/admin/brokers/bank-changes` is the same controller). Approval writes only the requested fields.
While a change with bank fields is pending new withdrawal requests are refused; a non-bank change never blocks
withdrawals. An open request keeps
its own snapshot, which also keeps the account number encrypted (`bankAccountCipher`, never in a response);
`POST /api/v1/admin/broker-withdrawals/{id}/reveal-bank` returns `{ holderName, bankName, accountNumber, ifsc }`
for that request and audits the reveal without the values. Approving a change with bank fields is refused while the
broker has an OPEN withdrawal request ("A withdrawal request is open; decide it first"). Approve and reject
are conditional on `PENDING` and run in `MongoTx.BROKER_BANK_CHANGE`; the withdrawal apply reads the broker's
standing, the open request and the balance inside its own transaction, after bumping the broker's guard document
(`broker_ledger_guards`, see "Concurrent flows" under the ledger): a reversal that lowers the same broker's balance
bumps the same document, so the two conflict, `MongoTx` retries the loser, and its re-read sees the other's rows.
Training confirm/forfeit is refused while the order has any refund (`refundedAmount > 0`, `refundedAt` or
status `REFUNDED`); the refund and ledger reads happen inside the transaction, after the order's guard document was bumped, so a
concurrent reversal or review of the same order makes one of the two retry.

Rulings: a child can be approved under a `SUSPENDED` parent (spec 8.1 only bars rejected or never-approved
parents; a suspended parent still earns). TDS: section 194H works on a yearly threshold per payee, so
`broker.withdrawal.tds-percent` is a flat placeholder (default 0) until accounting decides (spec 11).

Indexes: owner script `broker-withdrawal-indexes-20261209.py` (open request per broker, unique UTR, one
pending bank change per broker); run it before withdrawals are live.

| Endpoint | Notes |
|---|---|
| `POST /api/v1/admin/auth/login` | Public. `{ email, password }` → `{ token, expiresAt, admin }` |
| `POST /api/v1/admin/auth/reset-password` | Public. `{ token, newPassword }` from the emailed reset link (single use, 30 minutes) → the admin; signs out every session |
| `POST /api/v1/admin/admins/{id}/reset-password` | Another admin's account only; body `{ reason }`. Signs the account out, its old password stops working, and a reset link is emailed to the account's address. Returns the admin (no password). Needs `ADMIN_CLIENT_URL` |
| `POST /api/v1/admin/shops/{shopId}/plan-grants` | Admin plan grant without payment. Body `{ planCode, durationMonths (1–36), reason (required, ≤ 200) }`; the plan must be active. The same plan extends from the later of now and the current expiry; another plan is refused while the shop has paid days left. Records an `ADMIN_GRANT` plan transaction and a `PLAN_GRANTED` audit entry; returns the shop's plan status |

Optional (Stockkart Team; see [Stockkart Team (worker-app)](#stockkart-team-worker-app)):

| Variable | Property | Description | Default |
|----------|----------|-------------|---------|
| `GOOGLE_OAUTH_CLIENT_IDS` | `google.oauth.client-ids` | Comma-separated OAuth client ids whose Google ID tokens `GoogleTokenVerifier` accepts: the web client id and the Stockkart Team app's Android client id. A token for any other audience is `INVALID_CREDENTIALS`. Empty = every Google token is refused | empty |
| `HR_WORKER_EXIT_ENABLED`, `HR_WORKER_EXIT_INTERVAL_MS` | `hr.worker-exit.*` | `WorkerExitJob`: ends the `WORKER` membership of linked employees whose exit date has arrived and resets join requests left `APPROVING` for over 5 minutes. Same shape as `HR_PAIRING_EXIT_*` (`PairingExitJob`); listed in `.env.example` and `docker-compose.yml` with the defaults, which are right everywhere | `true`, `60000` |

Only the first two are in `.env.example` and `docker-compose.yml`; the job switches are `application.properties` defaults.

### 2. Run with Docker Compose

Build and start the app (and image-preprocess if configured):

```bash
docker compose up --build
```

The API will be available at **http://localhost:8080**.

**Note:** If the `image-preprocess` service fails (e.g. missing `image_preprocess/Dockerfile`):

- Set `OCR_PREPROCESS_MODE=none` in `.env`, and in `docker-compose.yml` comment out:
  - the entire `image-preprocess` service block
  - the `depends_on` block under the `app` service
- Otherwise, add the image preprocessing service and Dockerfile if you need OCR preprocessing.

### 3. Run MongoDB locally (optional)

If you prefer a local MongoDB instead of Atlas, uncomment the `mongodb` service in `docker-compose.yml` and set:

```
DB_URI=mongodb://${DB_USERNAME}:${DB_PASSWORD}@mongodb:27017/inventory?authSource=admin
```

### 4. Run without Docker (local dev)

For faster feedback during development:

```bash
# Ensure MongoDB is running (local or Atlas)
cp .env.example .env
# Edit .env with your values

# Build all modules
mvn clean install -DskipTests

# Run the app
mvn -pl app spring-boot:run
```

The app loads `.env` from the project root and exposes:

- **API:** http://localhost:8080  
- **Health:** http://localhost:8080/actuator/health  
- **Prometheus:** http://localhost:8080/actuator/prometheus  

### Grafana Cloud (optional)

The API **pushes** metrics (OTLP) and INFO logs (Loki HTTP) to Grafana Cloud. Nothing extra runs on the app server. Leave the `GRAFANA_CLOUD_*` vars empty locally.

On **DigitalOcean App Platform** set:

| Variable | Description |
|----------|-------------|
| `SPRING_PROFILES_ACTIVE` | `prod` (INFO logs; sets `env=prod` on metrics/logs) |
| `GRAFANA_CLOUD_OTLP_URL` | OTLP metrics URL from Grafana Cloud (…`/otlp/v1/metrics`) |
| `GRAFANA_CLOUD_OTLP_USER` | Prometheus / OTLP instance user id |
| `GRAFANA_CLOUD_LOKI_URL` | Loki push URL (`…/loki/api/v1/push`) |
| `GRAFANA_CLOUD_LOKI_USER` | Loki instance user id |
| `GRAFANA_CLOUD_API_TOKEN` | Access policy with metrics write + logs write (encrypted) |

In Grafana Explore (Loki): `{service="inventory-api"} | json | shopId="..."` or `requestId="..."`. Dashboard refresh 60s. Responses include `X-Request-Id`.

---

## Multimodule Structure

The project is a Maven multi-module build:

```
inventory-api/
├── app/                 # Main Spring Boot application (entry point)
├── core/                # Core business modules
│   ├── common/          # Shared utilities, exceptions, constants
│   ├── product/         # Inventory, checkout, refunds, lots
│   ├── plan/            # Subscription plans, usage, webhooks
│   ├── pricing/         # Pricing abstraction (AOP handlers)
│   ├── user/            # Users, shops, customers, vendors
│   ├── documentservice/ # Invoice generation, documents
│   ├── ocr/             # OCR providers (Textract, OpenAI, Gemini)
│   ├── reminders/       # Events, reminders, low-stock SSE
│   ├── notifications/   # Email (Resend), WhatsApp; async queue
│   ├── analytics/       # Customer analytics, reports
│   └── taxation/        # Tax calculations
├── plugins/             # Domain plugins
│   └── medical/         # Medical/healthcare plugin
└── pluginengine/        # Plugin loading and discovery
```

### Module roles

| Module | Purpose |
|--------|---------|
| **app** | Bootstraps Spring Boot; wires core + plugins; configures CORS, security, MongoDB |
| **core/common** | Shared exceptions, constants, base DTOs, validation |
| **core/product** | Inventory, purchases, cart, checkout, refunds, lots, business types |
| **core/plan** | Plans, usage, payment webhooks, trial logic |
| **core/pricing** | Pricing read/write AOP and handlers |
| **core/user** | Users, shops, customers, vendors, invitations |
| **core/documentservice** | Invoice generation and document handling |
| **core/ocr** | OCR for invoice parsing (AWS, OpenAI, Gemini) |
| **core/reminders** | Events, reminders, low-stock SSE alerts |
| **core/notifications** | Email (Resend), WhatsApp; async queue with retry |
| **core/analytics** | Customer analytics and reporting |
| **core/taxation** | Tax calculation logic |
| **pluginengine** | Plugin discovery and registration |
| **plugins/medical** | Medical-domain extensions |
| **plugins/sports** | Sports-domain extensions |
| **plugins/hr** | "HR only" business type: no inventory, no sell navigation or returns |

### Documentation

- [Vertical Plugin Architecture v4.9](docs/VERTICAL_PLUGIN_ARCHITECTURE.md) — architecture, **implementation status**, phases 1–7 roadmap
- [Vertical Plugin Architecture (HTML)](docs/VERTICAL_PLUGIN_ARCHITECTURE.html) — same doc for browser / print / PDF

### Plan pricing rules

`core/plan` `OrderPricingService.price()` is the only place a plan cart becomes money; quote and
checkout both call it, and clients show the quote without recomputing it.

- A voucher has a `target`: `ADD_ON` (the default; a null `target` on an old row means add-on, so no
  migration) with an `addOnCode`, or `PLAN` with a `planCode` and no `addOnCode`. A plan voucher is
  `PERCENT_OFF` or `FLAT_OFF` only (no `FREE_ADDON`, no quantity) and applies to that plan's line;
  add-on vouchers still apply to add-on lines only. Reservations and redemptions record `target` and
  `planCode`; the admin list applies one filter at a time: `planCode`, else `addOnCode`, else `target`.
- A plan voucher may never take a plan below its floor: `basePrice`, or ₹1 when the plan has no base
  price (so a voucher alone, and voucher plus wallet credit, stop at ₹1). The floor and the maximum
  discount come from `PlanVoucherPricing`, used by creation, preview and checkout alike. Creation
  rejects a voucher that would cross the floor; `POST /api/v1/admin/vouchers/plan-preview` takes
  `planCode`, `type`, `value` and returns price, discount, price after voucher, base price, max flat,
  max percent and whether it is allowed, without writing anything. With the cut fields it also returns
  `cutAmount`, `cutMax`, `cutAllowed` and `cutMessage` (null without a cut).
- A plan voucher's discount may be 0 only when it carries a broker cut; checkout then accepts the code at
  full price and counts the redemption.
- At checkout a plan voucher is capped at the plan's current floor (the price may have changed since
  creation) and rejected (`NOT_APPLICABLE_TO_CART`) when the cart has no plan line, has another plan,
  already carries a voucher, or the capped discount is 0 (unless the voucher was made with a 0 discount to
  pay a broker cut).
- A refund never gives a voucher slot back (plan vouchers too), so a capped voucher cannot be cycled.
- Wallet credit pays the plan line first, then add-ons and OCR scan packs in cart order; a cart the
  wallet covers in full (a scan pack alone too) is paid with provider `wallet`, no gateway.
- A plan's `basePrice` is the floor for its line: wallet credit stops at `arcPrice - basePrice`, and
  the rest flows on to add-ons. Admins set it on the plan (`basePrice <= arcPrice`); null means no
  floor. Add-ons and OCR top-ups have no floor.
- `listPrice` (`arcPrice` + ₹3,000) is a struck-through display anchor and is never charged.
- Add-on-only orders (no `planCode`/`planId`, at least one add-on or voucher code) top up a shop on
  an active paid plan: priced against its current plan (`EntitlementService.paidTerm`) at full
  price, no proration, no plan line, no plan floor, `durationMonths` ignored, `addOnOnly: true` on
  the quote, checkout and order. Trial, expired or undated subscriptions are rejected, and so are
  legacy plans (no catalogue code: they already have every feature with no user or OCR limit).
  A non-stackable add-on the shop already holds live cannot be bought again; seats and OCR credits
  can. The priced term's end is `termEndsAt` on the quote, checkout response and order; annual
  add-ons end then, even if the shop renews before fulfilment. OCR credits never expire, so an
  OCR-only order always grants; an order with annual add-ons paid after `termEndsAt`, or after the
  paid plan ended or was refunded, grants nothing and goes straight to `FULFILMENT_FAILED` for an
  operator refund; so does one whose non-stackable add-on the shop got from another order meanwhile. No referral reward, and referral
  approval rewards the referee's first fulfilled order that is not add-on-only.
- Which add-ons can be bought is decided by the API (`AddOnEligibility`, the rule checkout uses):
  `GET /api/v1/plans/addons?planCode=X` (for a cart that buys plan X) and
  `GET /api/v1/plans/shop/addon-options` (the shop's add-on-only top-up; RBAC module paymentPlan)
  return each add-on with `eligible` and `ineligibleReason`. Without `planCode`, `/plans/addons`
  is the plain catalogue (`eligible` null). `GET /api/v1/plans/shop/status` carries
  `canBuyAddOnsAlone` (an active paid plan).
- Extra staff (`STAFF` add-ons, HR plans only). A plan cart must cover the staff counted now
  (`StaffCountPort`), and an early renewal of the same plan also the allowance the shop has; else the
  quote and checkout answer `409 STAFF_NOT_COVERED` (6021) with `counted`, `needed`, `included` and
  `extraNeeded` in `details`. A line costs unit price x quantity x `years`: 1 in a plan cart, and in an
  add-on-only cart every paid term left (at least 1; months an admin granted are not charged). `years`
  never multiplies the staff granted. Null `years` (every other line, older orders) means one. No
  vouchers can be issued for them.
- Extra staff bought with a plan count from that term's start, a top-up from now; both end with the
  plan. Admin plan months move only the set ending with the plan. An upgrade credits their unused paid
  share. A top-up paid after the plan changed, or after a term it was priced for was refunded, goes to
  `FULFILMENT_FAILED`.
- Starting an HR plan afresh (paid or granted, not a renewal) ends its older staff that an upgrade already
  credited (`upgradeCredit` on an unrefunded term of another plan bought after them), with nothing owed.
  Staff no upgrade credited, for example after the plan was refunded, stay. Terms bought before the shop
  moved to another plan are not charged on a top-up.
- The staff limit (`StaffLimitGuard` in HR). An HR plan's `staffLimit` applies even when the plan has
  `unlimited` billing; only an empty `staffLimit` means no limit. An employee counts when `ACTIVE`, or `EXITED` with an exit date
  after today (Asia/Kolkata); the owner's own linked record never does. A create, update, exit or
  join-request approval that newly makes someone count while the shop is at or over the limit answers
  `402 HR_STAFF_LIMIT_REACHED` (8053) with `staffLimit` and `staffCount` in `details`. Every other save
  works, over the limit too, as does leaving the shop. `staffCount` on the entitlements response is
  the same count, for HR shops only.
- Refunding a plan order ends top-up staff with the plan that is left (`StaffTermRefundStep`). What was
  paid for the lost years is only recorded, as audit entry `STAFF_TERM_REFUND_OWED` on the order that
  bought the staff: an operator pays it back by hand. Nothing happens when the shop is on another plan.
- SMS add-ons are not sold in any cart until StockKart sends SMS; via a voucher this is a
  `VOUCHER_REJECTED` (`NOT_APPLICABLE_TO_CART`).
- `PricingConstants.PRICING_VERSION` is stored on every order; bump it when a rule changes (2 = base-price floor, 3 = plan vouchers).

### Shop purchase history

`GET /api/v1/plans/shop/transactions` is served by `PurchaseHistoryService`: one query for the shop's
plan transactions and one for its paid or refunded orders, joined in memory on `paymentOrderId`
(each order appears once). Each row has a `kind`:

- `PLAN`: a plan term from a paid order, or an assign row whose `paymentOrderId` matches a real paid
  or refunded order of the shop; orders not yet granted, failed in fulfilment or refunded before
  grant also show as `PLAN`, with `status` and no term dates.
- `ADD_ON_ONLY`: an add-on-only top-up order (term end = the order's `termEndsAt`).
- `ASSIGNED`: set by an admin or the assign endpoint with no verified charge; amount hidden (null).

Rows carry the line breakdown (`PurchaseLineResponse`), subtotal, discount, wallet credit and the paid
amount, the payment split, and refund figures:

- `totalAmount` is the full price before wallet credit: `walletAmount` + `gatewayAmount`.
- `walletAmount` is the part paid from the shop wallet (the order's `walletCredit`, 0 when none).
- `gatewayAmount` is the part paid through Razorpay; it equals `amount` (kept for older clients),
  so a wallet-paid order has `amount` 0. All three are null where `amount` is (`ASSIGNED`).

- `refundedAt` is the order's `refundedAt`, else the transaction's.
- `refundedToPaymentMethod` is the order's `refundedAmount` whenever it is above 0, including a
  partial refund on a `FULFILLED` order.
- `walletCreditReturned` is the order's `walletCredit`, only when the order is `REFUNDED` and the
  wallet credit is above 0.

### Implementation status (vertical plugins)

| Phase | Status |
|-------|--------|
| 1 — Foundation | **Shipped** |
| 2 — Dynamic UI | **Mostly shipped** (platform) |
| 3 — Extension storage | **Shipped** |
| 4 — Search providers | **Shipped** |
| 5 — Second vertical proof | **Partial** (sports done; apparel/cafe planned) |
| 6 — Import, widgets | Planned |
| 7 — Scale & analytics | Planned |

### Vertical plugins & schema API

## GSTIN verification and where a party is (taxation module)

Vendor and customer GSTINs are checked in three steps: offline format + check character (`Gstin` in `core/common`), the `gstin_registry` collection (one record per GSTIN, shared by every shop), and only for a GSTIN never seen before, one call to the configured provider (`GstinLookupProvider` in `core/taxation`). Switch providers with `GSTIN_PROVIDER` (`gstinapi` needs `GSTINAPI_KEY`; `none` keeps offline checks only). Vendors save either way — a failed lookup leaves the vendor unverified, never blocked.

Whether a supply is interstate (IGST) or local (CGST + SGST) is decided in one place, `SupplyPlacement` (implemented by `SupplyPlacementService` in taxation): shop by its GSTIN then address; vendor/customer by the registry record, then their GSTIN, then the state on their address (`postalAddress.stateCode`). A vendor must have a valid GSTIN or that state. Stock-in writes the answer on the purchase invoice (`interstate`) and the ledger, vendor returns and GSTR-2 read it from there.

Shops are bound to a **vertical** (`Shop.verticalId` + `Shop.pluginVersion`). Field definitions live in MongoDB (`vertical_schemas`), seeded from `core/product/src/main/resources/seeds/*.json` on boot.

| Endpoint | Purpose |
|----------|---------|
| `GET /api/v1/verticals?include=` | List ACTIVE verticals (onboarding catalog). `hr` is listed only with `include=hr`, so older apps never offer it; other `include` values change nothing |
| `GET /api/v1/verticals/{verticalId}/schema?mode=` | Public schema preview (no shop context) |
| `GET /api/v1/shops/me/schema?mode=regular\|basic\|invoice` | Filtered schema for logged-in shop UI |

**HR only (`hr`):** signup as `hr` needs no `shopType` and no licence fields: `hr-v1.json` has no inventory or shop fields. It works only once an ACTIVE `hr` row exists in `vertical_schemas` (written from that seed on boot); without one it is refused like any unknown vertical. A build without the seed leaves the row in place, so after a rollback to one, set the row's `status` to something other than `ACTIVE` by hand (no restart needed: signup and the list read Mongo directly). Do it only once no instance that holds the seed can boot again, or that boot sets it back to `ACTIVE`. Its capabilities have no navigation and both returns off.

**Inventory search & expiry (Phase 4):**

| Endpoint | Purpose |
|----------|---------|
| `GET /api/v1/inventory/search` | Unified `q`, `sort`, `limit`, `cursor` → `meta.nextCursor` |
| `GET /api/v1/inventory/expiry-buckets` | Expiry bucket counts (Analytics) |
| `GET /api/v1/reminders/expiry-buckets` | Expiry bucket cards (Reminders dashboard) |
| `PUT /api/v1/inventory/{id}` | Edit one lot (product search Edit). Sent fields only; prices go to the lot's pricing record, and the response carries the prices as stored after the update |

**Removed:** `GET /inventory/near-expiry`, `GET /inventory/fefo`.

**Modes:** `regular` (full registration), `basic` (quick stock-in), `invoice` (print surfaces). Required fields respect `showIn` per mode after Phase 2 filter updates.

- **`basic` needs explicit tags.** A required field reaches `basic` only when its `showIn` is empty or lists `"basic"`; an optional field needs `tier: "basic"` or `"basic"` in `showIn`. A seed with no such fields returns an empty inventory list, and stock-in in Basic mode cannot add products. `VerticalSchemaSeedFilesTest` checks the sports seed.
- **Sports inventory fields** (`sports-v1.json`, stored in `inventory_ext_sports`): required `sport` (enum), `brand`, `model`; optional `size` (string, max 32) and `warrantyMonths`. `size` is tagged `"basic"` in `showIn`, so it appears in quick stock-in too; `warrantyMonths` stays regular-only.
- **Shop licence fields** sit in the seed's `shop` entity with `showIn: ["onboarding"]`: `dlNo` (medical), `fssai` (grocery, cafe).

**After changing seed JSON**, restart the app: `VerticalSchemaSeeder` overwrites rows it created (`createdBy` starts with `seed:`) and then `SchemaLoader.warmCache()` runs. Rows published another way are skipped, so delete or update those (e.g. `medical_1.0.0`) by hand.

**Seed mirrors:** `docs/seeds/medical-v1.json`, `docs/seeds/sports-v1.json`

**Frontend (inventory-platform):** consumes schema APIs for onboarding, product registration, scan-sell, product search (cursor pagination), and reminders expiry buckets — see architecture doc § Implementation status.

**Remaining:** M8 core field strip migration; scan-sell detail modal schema columns; apparel vertical (Phase 5); import mappers + widgets (Phase 6).

### Shop vouchers

Paid (`CRM_LOYALTY`). The owner makes vouchers (`GET/POST /api/v1/shop-vouchers`, `PUT /{code}/active`, `DELETE /{code}`); customers apply one themselves on the cafe QR order page (`POST /api/public/cafe/t/{token}/voucher` previews it; `voucherCode` on the order applies it). It is a discount on that order's lines, so GST falls with it. A use is counted when the order is placed and given back when it is rejected. Only the owner of a cafe with QR ordering switched on can make one (core/product answers `VoucherShopPort`). The per-customer limit is counted in one write on `voucher_customer_uses` (`voucherId:phone`). A line cut below the quantity the discount was given for keeps the same share of it; added items get no more. The bill prints `Voucher CODE: Rs. X off (included above)`. Owner-run index: `shop_vouchers {shopId:1}`.

### Cafe kitchen tickets

Cafe KOT lives in `plugins/cafe`. Calls between it and `core/product` go through `pluginengine` (`CafeKotPort`, implemented by `CafeKotAdapter`); the plugin imports nothing from core. The punch reads and updates the bill (`items[].kotSentQuantity` and `cafeKotPunches` in `purchases`) only through `CafeCartPunchPort`, which `core/product` implements (`CafeCartPunchPortImpl`, with the single-write pipeline in `CafeCartPuncher`). Ticket PDFs are rendered through `documentservice`'s `KotDocuments` api.

The Sell screen punches a cart and the server owns the delta: each line sends `baseQuantity - kotSentQuantity`, so a second press sends only what was added, and a press with nothing new creates nothing. Only an open bill (`CREATED` / `PENDING`) of a cafe shop can be punched. Tickets are grouped by station (`department`) and have deterministic ids (`punchId:department:kind`); they are **inserted**, never saved, so a concurrent recovery of the same punch reads the stored ticket back instead of renumbering it. Reprint is a field-level update of `reprintCount` plus `reprintIdempotencyKey` -- a replay of the same key does not bump the count.

Indexes are not created by the app. Before deploying, create the indexes declared on `CafeKot` (`shop_punch`, `shop_purchase_created`), `cafe_sequences` (`shop_date_series_unique`, unique `{shopId, businessDate, series}`) and `cafe_token_counters` (`shop_date_scope_unique`, unique `{shopId, businessDate, scope}`), and stamp legacy `cafe_token_counters` rows that have no `scope` with `scope: BILL`. These are run by hand against the database; no script is kept in the repo.

| Endpoint | Purpose |
|----------|---------|
| `POST /api/v1/cafe/purchases/{purchaseId}/kots` | Punch the cart. Requires `Idempotency-Key`. Optional body `{orderType}`: `DINE_IN` or `TAKE_AWAY`; missing means `DINE_IN`. |
| `GET /api/v1/cafe/purchases/{purchaseId}/kots` | Tickets this bill has issued, newest first (the Sell screen's "Sent rounds"). |
| `GET /api/v1/cafe/kots/{kotId}/document` | Thermal PDF for a ticket. |
| `POST /api/v1/cafe/kots/{kotId}/reprint` | Reprint stamp. Requires `Idempotency-Key`. Same key is a no-op bump. |
| `POST /api/v1/cafe/table-groups/{groupId}/served` | Mark a table session's food served: its bill's unserved kitchen rounds and its phone orders in the kitchen. Requires `Idempotency-Key`. See Dine In → Served. |
| `DELETE /api/v1/cafe/table-groups/{groupId}/served` | "Not served yet": take back the session's last Served press. Requires `Idempotency-Key`. |

**Clearing a field on a lot edit.** In `PUT /api/v1/inventory/{id}` a field left out or sent as `null` keeps its value. To empty one, name it in `clearFields`: `barcode`, `description`, `companyName`, `location`, `hsn`, `discountApplicable`, `thresholdCount` (lot) and `saleAdditionalDiscount`, `purchaseAdditionalDiscount`, `saleScheme`, `purchaseScheme` (pricing record). Any other name, or a name also sent with a value, is a 400. A clear needs the same product-search grant as setting the field (`saleScheme` → `schemeType`, `purchaseScheme` → `purchaseSchemeType`).

**Granting product-search fields to a member.** In a permission-based shop the owner grants each member fields with `PATCH /api/v1/shops/{shopId}/rbac/members/{userId}` (`productSearchEditableFields`). Only the fields in `RbacService.CORE_PRODUCT_SEARCH_FIELDS` can be granted (name, description, company, location, batch, expiry, cost, PTR, MRP, selling price, HSN, CGST, SGST, barcode, base unit, pack size). Any other name is a 400 naming it. The exception is a name the member already held, which is dropped, so the access screen can still save a member whose stored grants predate the list. Rates, the default rate, discounts and schemes are therefore editable only by the owner, or by members with edit access in a full-edit shop.

### Cafe menu portions

A cafe menu item is priced **either** by one `sellingPrice` **or** by named portions (`rates`: Qtr / Half / Full, each a `MenuRate { id, name, price }`), never both. The portion `id` is a slug frozen when the portion is first named (`MenuRates.normalize`, run on save before validation), so renaming "Half" never orphans a cart line. A cart line names its portion in the sellable ref, `menu:<itemId>@<rateId>` (`SellableRef`), and the price is always resolved from the menu on the server, never taken from the request. Validation (`CafeMenuVerticalValidator`): every portion needs an id, a name and a positive price, ids and names unique within the item.

Menu lines also carry the kitchen `department` (station, blank means `KITCHEN`, see `MenuDepartments`) and an optional `note`, frozen onto the cart line when it is added.

### Cafe menu extras (shared option groups)

Extras (crust, toppings, add-ons) are defined once on the menu and attached to many dishes. The menu carries `extraGroups` (`ExtraGroup { id, name, required, min, max, options[] }`, each `ExtraOption { id, name, price, foodType, available }`), and each dish names the groups it uses in `extraGroupIds`. Group and option ids are slugs frozen when first named (`ExtraGroups.normalize`, run on save), so renaming or re-ordering never changes a ref. A save that sends no `extraGroups` keeps the stored ones, and a dish that sends no `extraGroupIds` keeps its own; both are merged **before** validation, and only an explicit empty list clears. `CafeMenuVerticalValidator` checks unique ids, `0 <= min <= max <= options`, required means `min >= 1`, and refuses removing a group a dish still uses (the message names the dishes).

A cart line names its choices in the sellable ref: `menu:<itemId>@<portionId>~<groupId>=<optionId>~...`, with no portion as `menu:<itemId>@~<groupId>=<optionId>`. Choices are sorted by `(groupId, optionId)` so one selection has one ref (`MenuChoices`); a repeated, unsorted, or unknown choice is refused. The price is always computed on the server: portion or item price plus the chosen options' prices, with `maximumRetailPrice` equal to it (no phantom discount); takebacks never require extras. A dish is **sold out** when a required group has fewer available options than it needs (`ExtraGroups.isSoldOut`): the guest menu marks it `soldOut` and the Sell catalogue hides it. A line sent without a required choice gets "This dish has changed. Reload the menu."

Guest side: the public menu response carries `extraGroups` and each dish's `extraGroupIds`, and `POST /api/public/cafe/t/{qrToken}/quote` prices one line (`{ sellableRef, quantity }`) with the same code the order uses, so the app never adds prices itself. It is rate limited to 600 quotes a minute per table and IP address. The chosen extras' names travel on the order, the cashier queue, KOT lines and tickets, the bill and the credit note (names only; their prices are already inside the line's one amount). A line without extras prints exactly as before.

### Cafe recipes (ingredient stock taken per sale)

A recipe says what one dish portion or one extra option uses: ingredients (shop products, not lots) and a whole number per plate in the ingredient's base unit. Targets: `menu:<itemId>@<portionId>`, `menu:<itemId>` for a dish without portions, and `extra:<groupId>=<optionId>` (`=` because it can never be part of an id; `CafeRecipeTargets`). Stock items placed on the menu take their own lot and have no recipe. An ingredient must be counted in grams, millilitres or pieces (`RecipeUnits`); one in KGS, LTR or a pack is refused with the fix (register it again in g / ml / pcs; buying in kg stays possible as a pack of 1000). "No ingredients to track" (`noIngredients: true`, no lines) counts as a recipe.

| Endpoint | Purpose |
|----------|---------|
| `GET /api/v1/cafe/recipes[?missing=true]` | Every dish portion and extra option in menu order with `status` `MISSING` / `NO_INGREDIENTS` / `SET`, its lines (ingredient name and base unit) and `missingCount`. |
| `PUT /api/v1/cafe/recipes` | `{ target, noIngredients, lines: [{ productId, quantity }] }` replaces that target's recipe. |
| `DELETE /api/v1/cafe/recipes?target=` | Removes one recipe. |

All three are for the owner, a manager or an admin (`ShopPermissions.hasManagerAccess`, the stock-correction approval rule); anyone else gets 403 `ACCESS_DENIED`. The target goes in the body or query, never the path.

Deduction (`CafeRecipeDeduction`): when a bill with a menu line completes, an after-commit hook hands the shop to an `@Async` catch-up, so recipes can never fail or slow a sale. It finishes, oldest first and up to 50 at a time, every completed menu bill of the shop sold in the last 2 days, after the shop's first recipe, and not yet marked `stockDeducted` (the bill that triggered it included). Each bill is one `MongoTx` flow `recipe_deduction`: a `cafe_recipe_consumptions` record whose id is the bill id (so a bill is deducted at most once), one `$inc` per lot, then `purchases.stockDeducted: true`. Portion recipe and each chosen extra's recipe × quantity are summed per ingredient and taken from its lots earliest expiry first, then lots without expiry by earliest received (`IngredientLots`). Short stock takes the lots to 0 and records `deducted` and `shortfall` separately; a portion or extra with no recipe deducts nothing and is listed in `missingTargets`. Stock only: `currentBaseCount` / `currentCount` move; `soldBaseCount`, bill cost, profit and the books do not. Returns never put ingredients back.

The cutoff (`cafe_recipe_cutoffs`, id = shop id, `firstRecipeAt`) is inserted once when the shop saves its first recipe and never changes, even if that recipe is deleted; bills sold before it are never deducted, so no backfill is needed. Indexes, created by the owner before deploy: `cafe_recipes {shopId: 1, target: 1}` unique (`shop_target_unique`), `cafe_recipe_consumptions {shopId: 1, soldAt: -1}` (`shop_soldAt`), and `purchases {shopId: 1, status: 1, soldAt: -1}` if not already there.

### Cafe throw away and stock count

Every endpoint in this section is for cafes only: a shop whose vertical is not `cafe` is refused with a validation error (`IngredientStock.requireCafe`), so staff elsewhere cannot get around stock approval.

Throw away (`POST /api/v1/cafe/waste`, `{ requestId, productId, quantity, reason, note }`, reason `ROTTEN` / `SPILLED` / `EXPIRED` / `OTHER`) is open to every staff member and stored with the user in `cafe_waste`. It takes the quantity off the product's lots earliest expiry first, then lots without expiry by earliest received (`IngredientLots`, the order recipe deduction uses). More than system stock is never refused: the lots go to 0 and the record keeps `deducted` and `shortfall`.

The cafe sidebar lists both (`CafeUiContributor`: Throw away `/dashboard/cafe-throw-away`, Count `/dashboard/cafe-count`, after Recipes); the web hides Count from anyone but the owner, a manager or an admin.

A stock count is for the owner, a manager or an admin (`ShopPermissions.hasManagerAccess`, the stock-correction approval rule; anyone else gets 403 `ACCESS_DENIED`):

| Endpoint | Purpose |
|----------|---------|
| `GET /api/v1/cafe/counts/sheet` | Ingredients the shop's recipes use, with `systemStock` now. |
| `POST /api/v1/cafe/counts` | `{ requestId, lines: [{ productId, systemAtEntry, counted }] }`, counted lines only. |
| `GET /api/v1/cafe/counts` | The latest 20 counts, newest first. |
| `GET /api/v1/cafe/counts/report?from=&to=` | Per ingredient between two counts: `received`, `recipeEstimate`, `thrownAway`, `loss`, and what was counted at each end. |

Saving applies `counted - systemAtEntry` to current stock as a relative change, not an overwrite, so sales made between reading the sheet and saving are kept. The line stores `systemAtEntry`, `systemAtSave`, `counted`, `loss` (`systemAtEntry - counted`; negative = extra found) and `applied` (what stock moved; smaller than the loss when less stock was left, never below 0). A loss is taken earliest expiry first; extra found goes on the first lot in that order that still has stock, or the newest lot when all are empty. An ingredient that was never received cannot gain stock from a count. The report covers the time after the opening count up to and including the closing one: lots received in it (`receivedBaseCount` by `receivedDate`, else `createdAt`), recipe `expected` of bills sold in it, waste entered in it, and the loss of every count in it.

Both writes are one `MongoTx` flow (`throw_away`, `stock_count`) on the recipe deduction's turn key (`recipe:<shopId>`, so a sale never waits for them): record first, then one guarded `$inc` per lot. The record id is `<shopId>|<requestId>` (`requestId` made by the client, 8-64 of `A-Z a-z 0-9 _ -`), so a repeat or a double tap is applied once and returns the stored record; the same `requestId` with a different ingredient, amount or reason is refused with 409 `IDEMPOTENCY_KEY_REUSED`. Quantities are whole numbers in the base unit, at most 100,000,000; a lot is never pushed past the int32 limit. The count sheet and the count save first finish the shop's pending recipe deductions on the caller's thread (`CafeRecipeDeduction.finishPending`), so a bill sold before the count is never taken again after it. A busy turn during the catch-up is not counted as one of a bill's 3 attempts. Stock only: `currentBaseCount` / `currentCount` move; sold and received counts, cost and the books do not. Indexes, created by the owner before deploy: `cafe_waste {shopId: 1, createdAt: -1}` (`shop_createdAt`), `cafe_stock_counts {shopId: 1, countedAt: -1}` (`shop_countedAt`).

### Cafe usage-based restock and recipe suggestions

Restock (`GET /api/v1/inventory/purchase-suggestions`) reads real use, not only sales, so ingredients get planned: per lot, the recipe use actually taken off it (`cafe_recipe_consumptions` lot takes, i.e. `deducted`; never the shortfall, which never left the shelf) and the throw-aways taken off it (`cafe_waste` lot takes), bucketed by day like sales; plus each stock count's loss (`-applied`; extra found lowers use), spread evenly over the days since the previous count of that product, or since it was first received, so a count never shows as a one-day spike (`PurchaseSuggestionMath.spread`, pure). Direct sales after returns are counted as before. No block or week goes below 0. Three extra indexed reads (`PurchaseSuggestionQueries.usage`), made only for a cafe; counts are read back 180 days to find the previous one.

Recipe suggestions are for the owner, a manager or an admin (`ShopPermissions.hasManagerAccess`; anyone else gets 403 `ACCESS_DENIED`) and never change a recipe on their own:

| Endpoint | Purpose |
|----------|---------|
| `GET /api/v1/cafe/recipes/suggestions` | One card per ingredient: `realUse`, `expected`, `ratio`, `plates`, the two counts, `recipeCount`, `note` when it is in several recipes, and `lines` (each recipe with `current` and `suggested`). Heavy (`ANALYTICS`), like Restock. |
| `POST /api/v1/cafe/recipes/suggestions/accept` | `{ countId, target, productId }`: rebuilds the list, writes that one recipe line's suggested amount through the normal recipe save, and records the accept. Refused when the line is no longer shown. Heavy (`ANALYTICS`), as it rebuilds the list. |
| `POST /api/v1/cafe/recipes/suggestions/ignore` | Same body: hides that recipe line until a newer count of the ingredient; a no-op on a line already accepted. |

The window is the ingredient's two latest counts of the last 90 days (`countId` above is the later one). Each count's figure is the stock right after its save (`systemAtSave + applied`), not the typed amount, since its time is the save time and recipe use between entry and save is in the expected figure. Real use = opening + received (`receivedBaseCount` by `receivedDate`, else `createdAt`) ± approved stock corrections (requested − previous base count) − closing − thrown away (as typed) − direct sales after returns that went back into stock (by the date of the sale they reverse) − vendor returns. Expected = the recipes' `expected` (deducted + shortfall). A card shows only when: the window starts after the shop's first recipe; at least 20 plates (`RecipeSuggestions.MIN_PLATES`) of dishes whose portion or extras use it; |ratio − 1| > 15%; no consumption record in the window lists a `missingTargets` entry and no menu bill in it is still undeducted ("No ingredients to track" is a recipe); and none of its recipes was changed after that dish's first sale in the window (a change before that sale is fine). A recipe edited after the closing count is not suggested for that window, unless the edit was an accept of it. New amount = current × ratio: pieces to whole, g / ml to 5 (to whole below 20), never below 1; a line that would not change is left out.

Accepts and ignores are stored in `cafe_recipe_suggestion_marks`, id `<shopId>|<countId>|<target>|<productId>`. Only the latest recipe `updatedAt` is known, so a change that removed an ingredient from a recipe during the window is not seen. Indexes, created by the owner before deploy: `cafe_recipe_suggestion_marks {shopId: 1, countId: 1}` (`shop_countId`), and if not already there `vendor_purchase_returns {shopId: 1, createdAt: -1}`, `inventory_corrections {shopId: 1, "lines.processedAt": -1}`, `inventory {shopId: 1, productId: 1}` (exists as `shop_product_idx`).

### Cafe tables and QR ordering (tables, settings, plan feature)

A cafe owner names its tables (`cafe_tables`: name, active, sortOrder, `qrToken`) and chooses how QR ordering behaves (`cafe_qr_settings`, one document per shop, id = shop id: enabled, `PAY_FIRST`/`PAY_LAST`, whether to show the shop's UPI id or scanner image). Both live in core/product (`CafeTableService`, `CafeTableController` under `/api/v1/cafe/tables` and `/api/v1/cafe/qr-settings`) because the plugin may not depend on plan or product. The whole controller needs `PlanFeature.CAFE_QR_ORDERING` (`@RequiresEntitlement`). The token is 128 random bits (URL-safe, 22 chars) and is all the public side will ever see of a table; regenerating it retires the printed QR. A table cannot be deleted while a group of guests is open at it (`cafe_table_groups`), only disabled. Indexes are created by hand before deploy: `cafe-qr-indexes-*.py` (`qr_token` unique, `shop_name_key` unique). Plan feature and add-on rows are written in the database by the owner after this code is live on prod; writing `CAFE_QR_ORDERING` into a plan document earlier makes prod unable to read that plan.

### Cafe QR ordering: the guest side (no login)

`CafeQrPublicController` under `/api/public/cafe` (listed public in `AuthenticationInterceptor` and `CorsConfig`, AGENTS X3). A guest scans a table's QR: `GET t/{qrToken}/menu`, `POST t/{qrToken}/orders` (opens a session `cafe_table_groups`, returns its `groupSecret`), then sends `X-Group-Secret` (header only, never the URL) for `GET/POST g/orders` and `POST g/orders/{id}/paid-claim`. Every order needs an `Idempotency-Key`; a retry returns the same order and claims nothing. An order may carry `orderType` (`DINE_IN` or `TAKE_AWAY`; missing means `DINE_IN`). Prices and GST mode come from the shop's own cart contributor, never the request; the amount is derived on read through `CheckoutService.applyCartTotals` (same as Sell), never stored. Direct-sell stock is held per lot (`CafeStockHoldService`) before the order is inserted. Caps: 3 open orders per session, 10 per table, 20 placements a minute per (table, IP), 30 lines, quantity 20. Not-found, disabled, QR-off and not-on-plan all answer the same 404 (`CAFE_ORDERING_UNAVAILABLE`); an ended session answers 410 (`CAFE_GROUP_CLOSED`) and the phone starts fresh. With `multipleCustomersPerTable` off, a first order at a held table joins the session if the phone number is the same and is otherwise refused with 409 (`CAFE_TABLE_TAKEN`); the menu says `tableTaken`, and `CafeTableClaim` lets only one new session win a free table. A session ends with the IST business day, checked on read.

Saving the menu (`PUT /api/v1/shops/me/menu`) is for the owner, a manager or an admin (`ShopPermissions.hasManagerAccess`, the stock-correction approval rule); any other member gets 403 `ACCESS_DENIED`. A cashier marks a dish available or sold out with `PATCH /api/v1/shops/me/menu/availability` (`{ items: [{ id, available }] }`, any member of the shop): one atomic update of that flag only, which also bumps the menu `revision` (so an open editor's next save is refused as stale), and refuses an unknown dish or the same dish twice.

Dish details ride the same menu: `foodType`, `spicy`, `description`, `photoKey` on each item, and `bestseller` (computed, never stored: at least 3 plates in 30 days and in the top fifth of the shop's dishes, from one aggregation on `purchases` using `{shopId, status, soldAt}`, cached per shop for an hour). Dish photos: `PUT /api/v1/shops/me/menu/photos` (multipart `file`, JPEG or PNG, owner, manager or admin only, stored under `shops/<shopId>/menu/dish-<id>.jpg|png`, upload at most 2 MB, re-encoded by the server to at most 1200 × 1200 pixels and 200 KB) and `GET /api/v1/shops/me/menu/photos?key=` for the editor. Guests read a photo through `GET /api/public/cafe/t/{qrToken}/photos/{file}`: public like the rest of `/api/public/cafe`, answered only for a key under the table's own shop, `Cache-Control` immutable, `nosniff`, limited to 600 a minute per table and IP.

### Cafe QR ordering: the cashier side

`CafeQrCashierController` (`/api/v1/cafe/table-orders`, `table-groups`; plan feature `CAFE_QR_ORDERING`). `GET table-orders` is the queue: open orders plus today's rejected ones that still owe the guest money, with amount / paid / balance derived on read (negative balance = "return ₹X"), a hold badge (`live` / `expired` / `none`) and the shop customer the phone matches. The cashier can edit lines (re-claims stock; a paid order raised above what was paid goes back to waiting), add payments (CASH/UPI/BANK/CARD; one request may carry `legs`, cash plus one other mode, saved in one write; a cash leg above what is due minus the other leg is refused, and `cashReceived` records what the customer handed over, the API returns the change; `paidBreakdown` says how an order was paid) and refunds, reject, move to another open session at the table, move a guest to another table (`POST table-groups/{id}/table` `{ tableId }`, `CafeTableMove`: the session, its orders and its open shared bill take the new table, printed tickets keep the old name; with one customer per table only to a table nobody holds, whose claim the guest takes; an ended session does not move; a retry changes nothing), merge sessions (orders and bill lines move; the source bill is cancelled, its kitchen tickets keep the old bill id), (a session whose bill is settled or cancelled is not listed, takes no orders and cannot be merged into; a settled one cannot be merged away either), and close a session ("Free table": waiting orders rejected, bill untouched, the table's claim released). Every cashier write re-takes the order's stock holds and keeps them to IST midnight.

**A paid order gets its own bill.** When what was paid covers the order, Print KOT makes a bill for that order alone (`purchases.cafeTableOrderId`), sends the ticket and completes the bill in the same press; the table's shared bill and the later orders are untouched. Each bill counts only its own orders' prepaid money. Money above the amount is handed back first, and once billed it goes back only through Return to customer. The plan's bill limit is checked before the ticket is sent. If completing still fails, the ticket is returned with `billError`, the order stays on the queue as `kotPending`, and pressing again only completes the bill.

**Cooking, delivered and printing.** `GET table-orders/kitchen` lists the sent orders of the last 24 hours as `cooking` and `delivered`; `POST` / `DELETE table-orders/{id}/delivered` moves one between them. `POST table-orders/{id}/print?bill=true` returns one PDF: the order's kitchen tickets, then its own bill on the shop's receipt roll once completed (`bill=false`: tickets only). `.../print-parts` returns the same documents one by one, for the desktop app. Tickets printed before are stamped REPRINT; `reprint=true` or `false` overrides that (Reprint KOT always stamps; a printer that got nothing does not). The guest's order response says `delivered`.

`POST table-orders/{id}/kot` runs idempotent steps: claim `READY → SENT` with a punch id; make the session's bill if it has none (owned by the shop: `Purchase.cafeTableGroupId`, linked to the shop customer for the phone, made if absent); put the order's lines on it once, keeping the price the guest saw (found again by `lineRef` `qr:<orderId>:<n>`, so a repeat adds nothing), with the order's `orderType` on each line; drop the holds; punch the bill with key `qr-<punchId>`. A press sends every unsent line on the bill, so its tickets split by station, issue or cancel, and order type: new food is take away if the press or its line says so, a cancel follows its line, and only `TAKE_AWAY` prints on the slip. Press it again after a failure and it carries on. If the table's bill was already settled the press is refused with a message; close the session and the guest scans again. Settlement stays in Sell.

**Counter orders.** `POST /api/v1/cart/quotations` with `cafeTableId` opens a table session and its bill together (`CafeTableBills`; needs `CAFE_QR_ORDERING`, an active table of the shop; name and phone optional). With `multipleCustomersPerTable` on it always starts a new customer. Off, a taken table answers with the bill of the session that has it, and a session still being saved by another request with 409 `CAFE_ORDER_CHANGED` ("This table is being opened. Try again."). Opening cancels the table's older bills that have no items, no prepaid money and no change for 30 seconds; an add to such a bill is then refused with 400 "This bill was closed. Open the table again." `CafeTableBills.ensureTableBill` is the only place a session's shared bill is made, for the counter and for Print KOT. Every cart write of a table bill is one update that matches only the bill as it was read; when someone else changed it first the server tries again from the new bill, and after 5 retries answers 409 `CAFE_ORDER_CHANGED`. Table bills do not count towards the 30 open bills, an add without a bill id never picks one, `GET cart/quotations` marks them `tableBill`, and `GET cart?excludeTableBills=true` leaves them out. Moving or merging into a session with no name keeps the guest's name and phone and gives them to it. A session that has orders is not closed when its old empty bill is cancelled; it only loses the bill.

**Ending a session.** Settling or cancelling the shared bill ends its session (`CafeTableSessionEnd`); an order's own bill (`cafeTableOrderId`) ends nothing. Before anything is written, both are refused with 400 while an order is stalled ("Order #12 did not finish sending. Retry it or reject it first.") or waiting, a fully paid unsent one included ("1 order is waiting at this table. Send or reject it first."). Cancelling, by `DELETE cart/quotations/{id}` or a status update to `CANCELLED`, is also refused while the bill carries prepaid money ("Hand back the guest's payment first."). The `DELETE` is refused too when the bill changed since it was read, so an item another cashier adds at that moment is never lost. After the commit the group is stored `CLOSED` (`closedReason` `SETTLED` or `CANCELLED`), its claim released and its unpaid open orders rejected, with stock and voucher given back; a failure there is only logged, because the settled bill itself already ends the session. A guest's secret of an ended session answers 410 `CAFE_GROUP_CLOSED`, and so does an order saved while its session was ending: it is rejected (one that a merge had already moved to another session stands).

**Dine In.** `GET /api/v1/cafe/tables/board` (any staff member; needs `CAFE_QR_ORDERING`) is the table grid the web polls (`CafeTableBoard`): `multipleCustomers` and every table in its saved order with the `sessions` that hold it, oldest first; no sessions means free, and an inactive table is listed only while held. `CafeTableOccupancy` alone decides who holds a table. Per session: `groupId`, the open shared bill (`purchaseId`, `billStatus`, null without one), `customerName` (may be null), `openedAt`, `waitingCount`, `stalledCount`, `paidOnly` (held only by paid orders not yet delivered), `amountDue` (the shared bill less what was prepaid on it, plus the unpaid part of each waiting order), `amountPaid` (all the guests paid, less refunds, rejected orders left out), `itemCount` (items by quantity, as the order panel counts them, on the shared bill plus those of orders whose food is not on it: waiting ones, and ones sent on a bill of their own and not yet delivered), `unsentCount` (shared bill lines whose quantity is not what the kitchen has, i.e. what the next KOT would send), `cookingCount` (phone orders sent in the last 24 hours and not delivered, as the Cooking tab), `inKitchenCount` (food still with the kitchen: the shared bill's counter rounds not marked served, plus `cookingCount`), `servedAt` (the session's last Served press, which undo takes back; null when there is none), `phoneOrderCount` (orders the session placed from a phone, rejected ones left out), `paidNotServed` (see below), `lastPaymentMode`, `lastPaymentAt`, `lastPaymentAmount` (the paid shared bill's method, time and total, else the latest payment on one of the session's phone orders; null when nothing is paid) and `paidClaimedAt` (when a guest said they paid, on an order the cashier has not checked yet). The number of reads is fixed, whatever the number of tables and orders: open bills and today's paid ones come from one query (`PurchaseRepository.findCafeTableBillsHolding`).

**A paid table stays taken until its food is served.** A session whose shared bill was completed today (IST, by `soldAt`) still holds its table while a counter round on the bill is not marked served or one of its phone orders is not delivered (`CafeTableOccupancy.isPaidNotServed`). It is freed by Served, by Free table (`table-groups/{id}/close`, which also accepts such a session although its payment closed it as `SETTLED`), or at the end of the shop's day: the rule is read on every request, there is no job. A bill that sent nothing to the kitchen has nothing to serve and frees on payment. On the board such a session reads `billStatus` `COMPLETED`, `paidNotServed` true, `amountDue` 0, `unsentCount` 0 and `paidOnly` true. The session is still over for ordering (`hasEnded`): its guest's phone sees it as ended, it takes no new order, bill, move or merge; with one customer per table a new guest (or the same one scanning again) is told the table is taken, and a cashier opening a bill there is asked to mark it Served or free it first.

**Served.** `POST /api/v1/cafe/table-groups/{groupId}/served` (any staff member, as sending a KOT; requires `Idempotency-Key`) marks the session's food served (`CafeTableServing`): every kitchen round on its shared bill (open, or paid and still holding the table) that sent food and is not served (`cafeKotPunches[].servedAt`, `servedBy`), and every phone order of the session in the kitchen (`deliveredAt`, as `table-orders/{id}/delivered` writes it). A phone order's own round on the bill (key `qr-…`) is served only through its order. All of one press share one instant, kept as the group's `servedAt`. A retry of the same key marks nothing again, even a round sent in between; nothing in the kitchen marks nothing. `DELETE` on the same path ("Not served yet", requires `Idempotency-Key`) takes back the last press only, rounds and orders alike; a retry of the same key is a no-op, and nothing left to take back is 400. Returns `{groupId, servedAt, rounds, orders}`. A paid session whose food is served stops holding the table (`isPaidHolding` for a prepaid phone order, `isPaidNotServed` for a paid shared bill). Writes are field-level, so a punch or a payment at the same moment is kept.

**Notes and captain.** `PUT /api/v1/cafe/purchases/{id}/line-note` (`{ lineRef | sellableRef, note }`) sets the kitchen note of one line of an open bill, at most 120 characters, blank takes it off; refused once the whole line has been sent, because no ticket would carry it. `PUT table-groups/{id}/captain` (`{ name }`, at most 60 characters, blank takes it off) says who serves the table; the board returns `captainName`, and a merge gives the source's captain to a target without one. `GET /api/v1/cafe/captain-choices` is the picker (`CafeCaptains`, three reads): `{ people: [{name, kind}], recent: [name] }` with the active employees (`StaffNamesPort`, implemented by HR; empty when the plan has neither HR feature) and the shop's active logins (`ShopTeam.activeLoginNames`, always) merged by name without regard to case (`kind` `EMPLOYEE` when the name is an employee's, else `LOGIN`), sorted, and up to 5 captain names this shop's sessions had in the last 7 days, newest first. `GET /api/v1/cafe/captains` still answers the employees' names alone (`string[]`) for the earlier web. Any name can be typed.

**Data the earlier version stored.** Before Served (above) the API kept one `SENT` `CafeTableOrder` with `counter: true` per Print KOT press on a table bill, and a session that paid with food still cooking stayed `OPEN` with `purchaseId` null and `settledAt` set (its sent orders stamped `settledBillId`), closing as `SERVED` on the last Delivered. Nothing writes these any more; they are read like this, with no migration: a counter record is a round of its bill, never an order (`CafeTableOccupancy.isCounterRecord`): the board, Served, `table-orders/kitchen`, the queue and the guest's phone leave it out, and it never holds a table, so it is not counted as a phone order, food or money a second time. Its Delivered mark still counts: a round whose record was delivered (or rejected when its dishes were taken back) is served (`CafeTableServing.servedEarlier`), so a table that version freed stays free. A session kept open after paying is over for ordering (`hasEnded`) and holds its table only as paid and not served (its paid bill is found by `cafeTableGroupId`), until Served, Free table or midnight, as any paid table. `SERVED` counts as freed. `settledBillId` still keeps that bill's prepaid money off a later bill of the session (`CafeTablePrepaid`).

### Cafe menu prices with or without GST

`ShopMenuDocument.menuPricesIncludeGst` (null reads as true) says whether the prices on the menu already contain GST; `PUT` of the menu may carry it, and a save that omits it leaves the stored choice alone. A menu line freezes the choice when it is added (`PurchaseItem.priceIncludesGst`, read from `ShopMenuLookup.menuPricesIncludeGst`), so flipping the setting never changes an open or past bill. `CheckoutUtils.isPriceGstInclusive` is the one rule: the line's own flag when it has one, else the old "sold at MRP" rule, so every bill, invoice, GSTR-1 row and return reads the same way. Inclusive reuses the at-MRP arithmetic (GST taken out of the price, each head rounded once, bill rounded to the rupee); exclusive adds GST on top. A menu line has always had MRP = price, so menus were billed inclusive before the setting existed and true is the default.

### Cafe stock items in menu sections

A sell-direct stock lot can be placed in a menu section as a `MenuItem` with `sellMode: direct` and `inventoryId` (no new collection). The lot keeps owning price and stock: `MenuDirectLinks.normalize` clears any price, portions or GST sent on a placement, and the cart still sells it by its `inventory:` ref, so checkout, stock decrement and refunds are unchanged. The placement decides only the station: a stock cart line freezes the placement's `department` (`ShopMenuLookup.findDirectLink`), and an unplaced lot keeps `KITCHEN`. A placement's own `menu:` ref is refused for sale.

`NONE` is a real station meaning "billed, but no ticket" (a bottle from the counter fridge): the punch claims the line but creates no KOT and burns no number (`MenuDepartments.emitsTicket`). Saving the menu: a lot may be placed once ("Lassi is already in Beverages"), a save over a stored menu must carry its revision, and a placement whose lot was deleted stays saveable.

### Catalog products at stock-in (product)

Every stock-in line is linked to a shop `product` (catalog identity: name, company, barcode, HSN, packaging, …) by `ProductService.resolveForRegistration`; lot edits (`PUT /api/v1/inventory/{id}`) go through it too. It reuses the shop's existing product whenever the line describes the same item, so one medicine is not stored as several products:

- **Loose comparison.** Name, company, description and unit ignore case and repeated spaces (names are saved with single spaces, and a search space matches any number of them); the business type ignores case and reads `PHARMACEUTICAL` and `PHARMACY` as `MEDICAL`; a missing item type is `NORMAL`. Name, HSN, item type and pack size must still agree.
- **Barcodes.** A line that was not picked from the suggestions reuses a product only with the same barcode, or with none on both. A barcode separates variants that share a name (a sports model or size, a pack size), so a line never takes over a product with a different barcode or none.
- **Picked product.** When the user picked a product (or edits a lot) and the line still matches it, that product is kept and corrected in place: a new barcode replaces its own, unless another copy of the item already carries that code (that copy is reused instead); repeated spaces in its name are removed; company, description and unit take the line's spelling; business type and item type are only upgraded from an older spelling (`PHARMACEUTICAL`, `PHARMACY`, missing), never downgraded. A stock-in line is saved as the user sees it: a blank barcode leaves the product without one (the product entry screen fills the barcode in when a suggestion is picked). A lot edit changes the barcode only when it sends one, or empties it with `barcode` in `clearFields`. When the line no longer matches, the shop is searched for a matching product before a new one is created. Among several matching copies, the first one found is reused.

`GET /api/v1/products/suggest?q=` offers each product once: copies of one item fold into one row (the copy with a barcode first, then the oldest), while copies with different barcodes stay separate rows. Up to 10 rows.

**Barcodes page.** `GET /api/v1/barcodes?source=GENERATED|EXISTING&status=&q=&limit=` lists the shop's codes. `GENERATED` (default) lists `barcode_pool` rows; `status` is `UNUSED`, `ATTACHED` or `DELETE_REQUESTED` (UNUSED rows waiting for the owner's delete decision) and also applies while searching. `EXISTING` lists barcodes saved only on products (manufacturer codes), one row per code, for products whose Available (current stock minus open quotation reservations) is above zero, in at most six queries. `productCount` is how many stickers the code prints: one per product carrying it that has any lot, sold-out ones included, as `labels` prints them. `POST /api/v1/barcodes/labels` prints any of them, reading products, pool rows, lots and prices once per request.

| Endpoint | Who | Does |
|---|---|---|
| `POST /api/v1/barcodes/delete` `{codes}` | Owner | Permanently deletes the UNUSED codes (at most 500); `{deleted, skipped}`. A code attached meanwhile is kept. A deleted code can be issued again |
| `POST /api/v1/barcodes/delete-requests` `{codes}` | Anyone in the shop | Marks UNUSED codes as waiting for the owner, with the asker's name (`deleteRequestedByName` on the row); a code already waiting keeps its first asker; `{requested}` |
| `POST /api/v1/barcodes/delete-requests/reject` `{codes}` | Owner | Clears the requests; the codes stay UNUSED |

Approving a request is the owner's delete. Attaching a code clears its request. Non-owners get 403 on the owner calls.

Products duplicated before this rule are not merged automatically.

### Cart and settlement writes

`CheckoutService` no longer replaces a bill with `purchaseRepository.save`. Cart edits and settlement go through `PurchaseTargetedWriter`, which writes only the fields that changed (lines addressed by `lineRef`, else `sellableRef`), so a concurrent writer -- a kitchen punch recording `kotSentQuantity` -- is never deleted by a cart write. A cart write that cannot address its line is refused rather than replacing the bill.

Settlement is guarded: if the bill changed after its total was computed, the write is refused (400, "This bill changed while it was being settled") and nothing irreversible has happened. Stock is only checked before that write and taken off after it succeeds, so a refused settle and its retry never decrement stock twice. There is no Mongo transaction manager; nothing here relies on multi-document atomicity.

### One customer's balance and bills (credit, product, analytics)

The Sell screen's balance tag and the Customer Analytics record read the same three endpoints, so their figures agree:

| Endpoint | Returns |
|----------|---------|
| `GET /api/v1/credit/customers/{customerId}/balance` | `{customerId, status, amount}`: `DUE` (customer owes), `ADVANCE` (shop owes) or `CLEAR`; `amount` is never negative and rounded to the paisa. No credit account in this shop is `CLEAR`. Needs `CREDIT_BALANCE`. |
| `GET /api/v1/purchases/search?customerId=` | That customer's completed sales, newest first. Combines with `from`, `to`, `page` and `limit` only; with `invoiceNo`, `customer` or `product` it is a 400. |
| `GET /api/v1/analytics/customers?customerId=` | The usual response for that customer only: `topCustomers` holds them, or is empty when they have no bill in this shop. |

The bill reads are served by the existing `purchases` index `{shopId: 1, customerId: 1, soldAt: -1}`.

### Customer Paid and Amount Refund (checkout, invoices)

`UpdatePurchaseStatusRequest.cashReceived` is optional. When the cashier types what the customer handed over for the counter's cash, `CashChange` checks it (cash leg present, at least the cash due, change under 2000) before the invoice number is drawn, and the bill stores `cashReceived` and `changeReturned` (`Purchase`, `CheckoutResponse`). Absent means exact cash and nothing is stored or printed. The cash / online / credit legs, totals, tax and journals are unchanged: change is not revenue. On a QR table bill the counter cash is the bill total minus the guest's prepaid money, so change is measured against that. `POST /api/v1/cart/cash-change` `{cashDue, cashReceived}` returns `{changeReturned}` for the live line on the payment box; it reads nothing and writes nothing. Printed bills (A4, 3-inch thermal, dot-matrix, preview) show each leg of a split bill, then Customer Paid and Amount Refund (and Cash due now on a table bill with prepaid cash) unless the shop turns off `showCashReceived` in invoice settings. Old bills carry no Customer Paid or Amount Refund, so those two lines never print for them. An old split bill (Cash + Online) already stores both amounts, so a reprint now lists each leg.

### Token number on the cafe bill

A cafe bill's daily token (`Purchase.tokenNo`, the number on its kitchen ticket) prints large at the top of the kitchen ticket and of the thermal bills (above the shop name), and with the invoice number on the A4 bill. A bill served at a table prints none (`InvoiceService.isServedAtTable`). The shop turns it off with `showTokenNo` in invoice settings; a shop that never chose has it on. The switch covers bills only. The dot-matrix bill does not print it, and a bill or ticket without a token prints nothing.

### GST reports (taxation)

| Endpoint | Purpose |
|----------|---------|
| `GET /api/v1/taxation/gstr1` | Outward supplies (sales) |
| `GET /api/v1/taxation/gstr2` | Inward supplies (purchases) |
| `GET /api/v1/taxation/gstr3b` | Summary return |

**Shop state is required for GSTR-1 and GSTR-2.** The shop's state comes from its GSTIN, else the state on its address. Without either, `GET /taxation/gstr1` and `GET /taxation/gstr2` (and their downloads) return **422** with error code **7000 `GST_CONFIGURATION_MISSING`**, because an interstate supply (IGST) cannot be told from a local one (CGST + SGST). GSTR-1 previously wrote an empty place of supply instead. Set the shop's GSTIN or address state, then generate the return again.

**Return months and dates are Indian time.** GSTR-1, GSTR-2 and GSTR-3B take a month as midnight to midnight in Asia/Kolkata and date every document by its Indian date (`GstPeriods` in `core/taxation/utils`), whatever zone the server runs in. They used the JVM default zone, so on a UTC server a bill made between 00:00 and 05:30 IST on the first of a month went into the previous month, dated the previous day.

**Which sales and notes a GSTR-1 period holds.** A sale belongs to the month of its `soldAt`; `updatedAt` counts only for a legacy sale with no `soldAt`. (Before, any sale edited, paid or renumbered in a later month was filed again in that month.) A credit note belongs to the month it was raised (`createdAt`), whatever month its sale was in. Each note is split per rate from its lines (each line's refund amount, tax backed out at the sale's rate, the same reading the sale gets) and taken off the tables its sale went into:

| Buyer of the sale | Note reported on | Also taken off |
|---|---|---|
| Registered (GSTIN) | `cdnr` (workbook sheet and portal JSON) | B2B HSN summary |
| Unregistered, B2CL sale | `cdnur` (workbook only; the JSON has no B2CL/CDNUR yet) | B2C HSN summary |
| Unregistered, any other sale | nowhere of its own (cdnur is only for B2CL and exports) | `b2cs` and B2C HSN summary |

Every note is one "Credit Note" series in the document summary, written to the JSON as `doc_num` 5 (the portal's code, not a position). The JSON's HSN rows leave `desc` empty, as in the returns filed by hand; the workbook keeps the description.

**HSN codes.** A taxable (non-BASIC) lot must carry an HSN of 4, 6 or 8 digits on stock-in (`HsnCodes.isValid`, checked by `InventoryValidator`); a BASIC lot may have none, but one it states must be valid. Valid also means listed: the code must be an exact entry of the official GSTN HSN/SAC list (`hsn-sac-master.json`), because the portal rejects a GSTR-1 filed under a well-formed code that is not a tariff line (`RET191349`, e.g. `30049009`). Otherwise create (single and bulk, per row) and update fail with 400 `HSN code <code> is not in the GST HSN list`; a malformed code keeps `HSN code must be 4, 6 or 8 digits`. Product asks through the `common/gst/HsnDirectory` port, which taxation's `HsnSacCatalog` implements (exact key, no parent fallback, so the list's few 5- and 7-digit rows never match). Editing a lot that still carries an unlisted code is blocked until its HSN is fixed. A lot edit may not send a malformed or unlisted code, nor blank or clear (`clearFields: ["hsn"]`) the code of a lot that stays taxable. Lots saved before this rule keep what they have until edited. `GET /api/v1/taxation/gstr1` lists every line it would still file under a blank, invalid or unlisted HSN in `hsnIssues` (`documentNo`, `itemName`, `hsn`, null when there is none), so the product can be fixed before the return is downloaded.

**IGST on interstate sales.** A sale to a customer whose GSTIN places them in another state is billed as IGST at the combined rate (CGST and SGST zero); an unregistered or unplaceable customer is local. The decision is `GstStateCode.isInterstate` (`core/common/util`), shared by checkout and GSTR-2, and is stored on the sale (`interstate`, `igstAmount`) so GSTR-1 (B2B, B2CL, B2CS and the HSN summary, under IGST), the invoice and estimate conversion read it rather than deciding again. Sale responses (`PurchaseSummaryDto`, `AddToCartResponse`, `CheckoutResponse`) carry `igstAmount` and `interstate`, and `taxSummary` gives IGST per rate (`rates[].igstAmount`, `igstTotal`). Printed invoices (A4, thermal, dot matrix) read the sale's `interstate` flag: an interstate bill prints an IGST% column from each line's combined rate and one IGST row per rate, never CGST/SGST beside it. The journal posts output IGST. A return of an interstate sale reverses IGST (`SalesReturnValuation`), posts it as output IGST, and its credit note states IGST.

**Lines sold at MRP.** A cart line whose price equals its MRP is billed with the GST inside the MRP, never on top. It stays at MRP when its sale unit is switched (strip to tablet and back) or its quantity changed: the line MRP and price are reset to the batch MRP for that unit (`CheckoutService.updateCart`, `resolveMaximumRetailPriceForSaleUnit`), and a per-tablet MRP is rounded down so the bill never exceeds the MRP. A price sent with a quantity change is ignored; a price-only edit (no quantity change) is kept as typed, so the line may leave MRP. A return of an at-MRP line states the GST inside it (`SalesReturnValuation`, sharing `CheckoutUtils.getTaxableLineValue` and `gstHeadAmount` with the sale): CGST and SGST use the line's own rates, i.e. the same heads as the sale; an interstate sale gets IGST = CGST + SGST with CGST and SGST zero. The refund amount does not change; taxable value is the line total less the GST. It does so only when the original sale stated that GST (`SalesReturnValuation.statedAtMrpGst`): no sale line records it, so the evidence is the sale header, whose tax, less the below-MRP lines' GST, must cover at least half the GST inside its at-MRP lines (a below-MRP line without its own rates counts at the shop's default CGST/SGST, as the sale taxed it). Sales made before #229 stated none, so their at-MRP returns keep zero GST with the whole amount taxable until those bills are backfilled. Lines below MRP and composition (BASIC) billing are otherwise unchanged.

**Unit switch below MRP.** A switch keeps the line total. A price sent with it is for the new unit (ScanSell rescales the price before sending, 140 a strip to 14.00 a tablet) and goes on as sent; with no price sent, the line's own price is rescaled to the new unit. Before, a sent price was rescaled a second time (14.00 became 1.40). Returns saved earlier are not restated.

**Returns in pieces.** A line may be returned over several returns. Each return's amounts (taxable, each GST head, COGS, refund) are the sold line's amounts for everything returned so far, this return included, less those for what earlier returns took back (`SalesReturnValuation.lineAmounts`, earlier returns read from the sale's refund records by `RefundService`). Each is a share of the sold line's billable quantity, never the scheme worked out again on the returned quantity, and is rounded once, so the pieces of a line add up to returning it whole: an at-MRP line's GST heads to the sale's heads and its refunds to what the customer paid. Refunds cannot be cancelled, so every refund record of the sale counts.

**Return history states the credit note's figures.** `GET /api/v1/refund` gives each return `taxableTotal`, `cgstAmount`, `sgstAmount`, `igstAmount`, `taxTotal`, `roundOff` and `interstate` beside `refundAmount` (the grand total), and each line `gstRatePct` (CGST + SGST rate, e.g. 5) and `igstAmount`. They come from `CreditNoteFigures` (`core/product/.../utils`), which the printed credit note also reads, so the screen and the paper cannot disagree. A refund saved before its header carried totals is stated from its lines, and its round-off is whatever separates the refund from taxable value plus tax.

**Purchase tax basis.** GSTR-2 and the purchase journal both take each supplier invoice's tax from `PurchaseTaxBasisResolver` (`core/product/.../utils`), which works it out from the lines: quantity × cost after the purchase scheme and additional discount, less the bill-level discount shared across lines by value, then tax at each lot's rate added on top, or taken out for a bill marked `INCLUSIVE`.

A deal ratio counts as a scheme: the line count is everything received, so "19+1" makes the line `count × cost × 19/20`. MAHAMAYA A012392 bills 20 at 121.90 less 19+1 less 8% as 2130.81 taxable, and 600 received as 540 paid + 60 free under 9+1 is taxed on the 540. Bills stocked in from 2026-10-04 until this fix left the deal ratio out, so their stored taxable value and tax are overstated.

**Purchase tax at stock-in.** `POST /api/v1/inventory/bulk` with a `vendorPurchaseInvoice` header:

- **Totals:** line subtotal, tax total and invoice total are saved from the request (the stock-in screen sends the server's bill preview figures). `PurchaseTaxRecorder` stores the per-line taxable value and tax, and fills in any total the client left out from the lines. The line subtotal is before the bill-level discount; the invoice total is taxable + tax + shipping + other charges + round-off.
- **Refused (400, validation errors):** a negative line subtotal, tax total, invoice total, shipping charge, other charges or overall discount. Rules live in `VendorPurchaseInvoiceValidator`.
- **Never blocks stock-in:** if the totals cannot be worked out, they stay empty and the reports resolve the lines on read.

**Landed cost and GST.** `pricing.effectiveCostPrice` is the cost after the purchase scheme and additional discount, **before GST**. A lot stocked in from a bill marked `INCLUSIVE` has `pricing.costPriceIncludesTax: true` (set from the bill's tax treatment, never from the client), and `PricingUtils.computeEffectiveCostPrice` takes the GST out at the lot's rate (`landed × 100 / (100 + sgst + cgst)`): 99 less 24% at 5% inclusive lands at 71.6571, so 36 units value at 2579.66, the bill's taxable value. Exclusive lots and records written before the flag are unchanged. Margin, stock valuation and COGS read this figure.

**Previewing a bill before stock-in.** `POST /api/v1/vendor-purchase-invoices/preview-totals` takes the stock-in screen as it stands (`vendorId`, `taxTreatment`, the same `items` rows `POST /inventory/bulk` takes, and any typed `shippingCharge`, `otherCharges`, `overallDiscount`, `roundOff`) and returns `taxTreatment` with `taxTreatmentSource` (`STATED`, `LINES`, `VENDOR`, `NONE`), `lineSubTotal`, `taxTotal`, `itemsTotal` (items only), `invoiceTotal`, `productCount`, `totalQuantity` and per-row `lines` (`taxable`, `ratePct`, `centralTax`, `stateTax`, `integratedTax`, `tax`). Nothing is saved. It runs the stock-in rules (same item mapping, tax treatment, `PurchaseTaxBasisResolver` and `PurchaseTaxRecorder` totals), so the figures it returns are the ones stock-in stores, and the frontend shows them read-only instead of computing GST or totals itself.

**GST rates offered for an HSN.** `GET /api/v1/taxation/hsn-gst-rates?hsn=33061020` returns the rates the CBIC notifications allow for the HSN, each split into CGST and SGST (`rates[]: gstRate, cgst, sgst`), with the code that matched (`matchedHsn`, the HSN or its six- or four-digit parent) and the notification entries (`ref`). `known` says whether the HSN, read as its digits, is exactly an entry of the GST HSN list (what product entry requires), and `description` is that entry's official description (null when not known; no parent fallback). The stock-in row offers them as GST choices; CGST and SGST stay editable for an HSN not on file or goods the table does not name. Rates come from `core/taxation/src/main/resources/hsn/hsn-gst-rates.json` (`HsnGstRateMaster`, beside the HSN descriptions in `hsn-sac-master.json`, 1,204 codes from 9/2025, 10/2025, 19/2025 and 01/2026-CT(Rate)); an HSN spanning two entries lists both (3306: 5% or 18%). HSN codes are read by `common/util/HsnCodes`, shared with the GSTR HSN descriptions (`HsnSacCatalog`).

**Vendor tax treatment.** A vendor carries `defaultTaxTreatment` (`EXCLUSIVE` or `INCLUSIVE`, set on `POST`/`PUT /api/v1/vendors`). A stock-in that leaves the invoice's treatment empty reads it from the lines first: every line costed at its MRP is `INCLUSIVE` (MRP always includes GST), every line costed below its MRP is `EXCLUSIVE`; lines that disagree, or have no MRP, decide nothing and the vendor's default applies (`PurchaseTaxTreatmentResolver`). A treatment chosen on the bill, or taken from the vendor, is still checked against the rows: if they contradict it, the preview returns `taxTreatmentConflict` (a message) and `taxTreatmentFromLines`, and `POST /inventory/bulk` refuses the bill (400, same message) unless `vendorPurchaseInvoice.confirmTaxTreatment: true` is sent -- the operator confirms it from the paper. A stock-in that states one explicitly also updates the vendor's default (the latest bill wins); leaving it empty changes nothing.

**Amending a purchase invoice header.** `PATCH /api/v1/vendor-purchase-invoices/{id}` corrects the header against the paper bill (shipping, other charges, overall discount, round-off, tax treatment) and needs a `reason`. The subtotal, tax and invoice total are worked out again from the lines. Lines are not amendable. The previous header, who changed it and why are kept on the invoice. The amendment is validated like stock-in, the totals are worked out again, and the purchase journal entry is **reversed and posted again** with the corrected figures (the invoice's `ledgerSourceId` names the live entry). The vendor's credit ledger (`core/credit`) is not adjusted yet. Before saving, `POST /api/v1/vendor-purchase-invoices/{id}/amend-preview` (same body, reason optional) works the correction out without saving and returns `saved` and `corrected` header figures, `changedFields` and `journalReposted`, so the form shows the operator what moves. A correction that would change nothing is refused (400). The invoice detail carries `previousHeader` after a correction.

### Rate rules (product, pricing)

A shop can define named rate rules once (for example `Rate-A` = PTR - 8% + 10+1) and every batch gets the matching rates generated from its own PTR or MRP. The rules live in `shop_rate_rules` (`ShopRateRulesDocument`, one per shop, unique `shopId` index `shop_rate_rules_shop_unique_idx`, created by hand on each database). All arithmetic is in `RateRuleCalculator` (`core/pricing`); the settings code only stores rules and previews them.

| Endpoint | Purpose |
|----------|---------|
| `GET /api/v1/shops/active-shop/rate-rules` | `enabled` (false for cafe), `baseOptions` (`sellingPrice` for a RETAILER; `priceToRetail`, `maximumRetailPrice` otherwise), `rules`, and `canEdit` for the caller. Shop access only. |
| `PUT /api/v1/shops/active-shop/rate-rules` | Replaces the ordered rule list. Needs the `rateRulesEdit` grant (owner always; others only when the owner grants it on the access screen), else 403 `ACCESS_DENIED`. Two saves at once: a racing first save is retried once on the document the other created; a save on a stale version (`ShopRateRulesDocument.version`) is 409 `RATE_RULES_CONFLICT` (3004). |
| `POST /api/v1/shops/active-shop/rate-rules/preview` | Body: base values, the raw cost inputs (`costPrice`, `costPriceIncludesTax`, `purchaseAdditionalDiscount`, `purchaseScheme`, `sgst`, `cgst`) and optionally unsaved `rules`. Returns each generated rate (`baseValue`, `afterDiscount`, `price`, `gstMode`, `termsText`) and the rules skipped below cost. Cost is resolved as on save. |

A rule needs a discount above 0 (up to 100), a scheme, or both. Names are unique ignoring case and may not be a built-in price's name (`SystemRateNames`): `priceToRetail`, `maximumRetailPrice`, `costPrice`, or the counter labels `PTR`, `MRP`, `Cost`, in any case. Base options depend on the shop type: a RETAILER may use only `sellingPrice`; every other non-cafe shop uses `priceToRetail` or `maximumRetailPrice`; a cafe has no rate rules. Errors (all 400): 3002 `RATE_RULE_INVALID` (bad rule, or `PUT` on a cafe shop), 3003 `RATE_RULE_BASE_NOT_ALLOWED` (base not offered to this shop type), and 1006 `VALIDATION_ERROR` for a bad scheme shape. A denied edit is 403 `ACCESS_DENIED` (1003). Shops with rules report `features.rateRules = true` in their capabilities.

**Generation and recalculation.** A rate's price is `base x (1 - disc/100)`, then the scheme (percentage cut, or for fixed units `x pay-for / (pay-for + free)` in one divide, so PTR 500 - 8% at 10+1 is 418.18), rounded to 2 dp once at the end (`RateRuleCalculator`). The disc % and a percentage scheme are divided by 100 at 6 dp, as the purchase cost is (`PricingUtils.computeEffectiveCostPrice`), so 7.125% off PTR 100 is 92.88. Checkout divides a line's additional disc % and percentage scheme at 6 dp too (`CheckoutService.calculateItemTotalAmount` and `calculateAdditionalDiscountTotal`, `CheckoutUtils.getTaxableLineValue`, `SchemePriceUtils.percentagePrice`, `PurchaseMapper`), as does a return (`SalesReturnValuation`), so the bill matches the rate: one unit at that rate is a 92.88 line, 104.02 with 12% GST. A % with up to 2 decimals gives the same result as before; money is still rounded to 2 dp where it was. The shop's rules are read once per save. `RateGenerationService` builds a batch's rates from the shop's rules, matching by exact rate name, in these cases:

- **New batch** (`PricingService.createAndReturnEntity`, including stock-in): create always generates rule rates from the rules; rule rates sent by the client, with any disc % or scheme they carry, are replaced by generated ones, and no grant is checked. Overrides are made on saved batches only (the pricing screen, `PATCH`).
- **Inventory update** (`PricingService.update`): when the request sends rates or a `defaultRate`, or changes `priceToRetail`, `maximumRetailPrice` or `sellingPrice` (a value differing from the stored one; a base sent unchanged does not count), rule rates are recalculated against the new bases. This path takes no `resetRates`; reset a rate with `PATCH`.
- **`PATCH /api/v1/pricing/{id}` and `POST /api/v1/pricing/bulk-update`:** when the request sends `rates`, `resetRates` or a `defaultRate`. Each rate sent needs a `price`, even for a terms-only override (send the current price; it is ignored for a rule rate). Both writes need the product-search grant for `rates` and `defaultRate`, as sending those fields to `PUT /api/v1/inventory/{id}` does (`RbacModuleInterceptor`): the owner, or a member with edit access when the shop's mode is full edit; else 403 `ACCESS_DENIED`. `GET /api/v1/pricing/{id}` stays open to shop members.
- **A retailer with rules** keeps generated rates on inventory save (`InventoryPricingWriteHandler`) and they are rebuilt from the selling price; an inventory update that sends only the selling price sends it as MRP and PTR too, as create does. A retailer without rules still has no rates and keeps today's edit behaviour. A shop without rules is otherwise untouched.

Rates that match no rule are stored with their name and price only, marked `manual`; any other field sent with them (`base`, `baseValue`, disc %, scheme, `gstMode`) is dropped, so checkout bills them as legacy rates. They need no grant. A shop without rules stores every rate sent the same way, on create, `PATCH` and inventory update. A stored rule rate whose rule is gone (a rule removed, or `PUT` with `rules: []`) is stripped the same way on the batch's next write that would regenerate; until then checkout (`CartRateResolver`, which checks the shop's live rules) bills it as a legacy rate, price only, and does not apply it as a default rule rate. A rule skipped for a batch (base value missing) produces no rate. A rule that takes over a hand-typed rate's name replaces it and the `PATCH` / bulk-update response warns `{name, reason: "REPLACED_BY_RULE"}`. On a saved batch a rate sent whose name differs from a rule's only in case (`rate-a` against `Rate-A`) is 400 (also on an inventory update, which then saves nothing; other pricing failures there are still logged and skipped); so is (on inventory create and update, `PATCH` and bulk-update, rules or not) a rate sent with a built-in price's name (`MRP`, `PTR`, `Cost`, `priceToRetail` ...).

**Overrides.** A rule rate sent with a disc % or scheme that differs from the stored one (or from the rule, if nothing is stored) is an override. It changes the terms only: the base stays the rule's base, the price is recalculated from the rate's own terms (a price sent for a rule rate is ignored), and the rate is marked `manual`, so later base changes recalculate it from its own terms instead of the rule's. A null term means unchanged, and disc 0 equals no disc. An override, or a name in `resetRates` (regenerate from the rule), needs the `rateRulesEdit` grant, else 403 `ACCESS_DENIED` (1003). Disc is validated 0 to 100 and the scheme shape as for a rule (1006). An override of a rate whose base has no value on the batch (an MRP rule on a batch without MRP) is 400 naming the rate. An override is never dropped for being below cost; it is kept, and the response of `PATCH` and bulk-update lists it in `warnings: [{name, reason}]` (an inventory update applies it but returns no `warnings`) (`reason` `BELOW_COST`), together with any rule skipped below cost. `warnings` is null when there are none. Pricing responses (`GET` and `PATCH /api/v1/pricing/{id}`, bulk-update) and inventory reads give each rate its terms (`base`, `baseValue`, `discountPercent`, `scheme`, `manual`, `gstMode`) and a read-only `termsText` (e.g. `PTR 100.00 − 8% · 10+1`); all are null for a legacy rate. Pricing responses also carry `defaultRateOptions`: the names the batch's `defaultRate` may take, `priceToRetail`, `maximumRetailPrice`, `costPrice`, then every rate not built on the selling price and not named like a built-in price (`PricingUtils.defaultRateOptions`, the same selling-price test as the fallback below).

**Delivery charge.** A purchase bill's delivery charge, with the GST on it, is shared equally over the bill's lines (rounded down to the paisa, the last line takes the rest) and stored on each line's pricing as `deliveryCharge`, which pricing responses return (null = none). It is written at stock-in and again by a header amendment (`DeliveryChargeRecorder`); a charge recorded only is shared too. Nothing prices from it. A bill recorded before the field existed stays null until it is amended.

**Below cost.** A generated rate whose price is under the batch cost (`effectiveCostPrice`, falling back to the cost price) is skipped, so no rate is stored for that rule on that batch (`inventory_pricing_rate_rule_skipped_total`, tag `reason=BELOW_COST`). An inclusive price is compared ex-GST, divided by 1 + GST%. The rate-rules preview lists these as skipped.

**GST mode.** A rate's `gstMode` is `INCLUSIVE` when its base equals the batch MRP (the price includes GST, as for any line sold at MRP), otherwise `EXCLUSIVE` (GST on top). How an at-MRP line is billed and kept at MRP is described under "Lines sold at MRP" above.

**Default rate.** A batch's `defaultRate` that names a rate no longer generated (for example skipped below cost), or one built on the selling price (also when it is the only thing a `PATCH` or inventory update sends), falls back to `priceToRetail` and is logged (`inventory_pricing_rate_default_fallback_total`). A named default rate then sets the selling price to that rate's price; `priceToRetail`, `maximumRetailPrice` and `costPrice` as default leave it as it was.

**Checkout with a rate (`rateName`).** `POST` add-to-cart items take an optional `rateName`. A rule rate puts its base on the line with its own disc and scheme (`CartRateResolver`), so Rate-A on PTR 100 goes on as price 100, 8%, 10+1 and bills 920.00 before GST for 11 units -- never the final 83.64 with the terms on top. In an item carrying `rateName` the rate's disc and scheme replace the batch's sale defaults and any disc/scheme sent in the same item, and a scheme the rate does not have is cleared; `rateName` with quantity 0 re-terms a line already in the cart. A legacy rate (name and price only) gives its price and leaves the terms as they were.

- **Per sale unit.** A rate's figures are per pack (the pricing unit, e.g. a strip). Picked on a line sold by another unit (a tablet line), the price goes on per tablet, base / pack rounded down as the per-tablet MRP is (`CheckoutService.perPackToSaleUnit`), with the line MRP for a tablet; disc and scheme apply unchanged, the scheme on the tablets paid for. PTR 100, strip of 10, 110 tablets of Rate-A bill 10.00 x 100 x 0.92 = 920.00 + GST. An at-MRP rate on a strip of 15 at MRP 100 goes on at 6.66 a tablet, at MRP, GST inside. A first add by the tablet, by `rateName` or by the batch's default rule rate, goes on the same way; the line MRP is the tablet's also when a disc or scheme sent with it leaves no applied rate.
- **System options.** `rateName` may name a built-in price (`SystemRateNames`): `priceToRetail`, `maximumRetailPrice` or `costPrice` (also `PTR`, `MRP`, `Cost`, any case). It always means the batch field, never a stored rate of the same name: that field goes on the line (per sale unit, as above). On a line at a rule rate (its `appliedRateName` is a live rule rate) disc and scheme go back to the batch's own sale defaults, replacing the rule's terms. On any other line disc and scheme stay as they are (a typed 5% survives a PTR pick, as before rate rules), and a first add takes disc/scheme sent with it or else the batch's. 400 if the batch has no value for it.
- **Applied rate.** Each cart line stores `appliedRateName` (on `PurchaseItem`, returned on cart responses): the picked rate's name, the system key (`priceToRetail`, `maximumRetailPrice`, `costPrice`) for a system pick, or the batch's default rule rate on a first add. A manual price, disc or scheme edit that changes the line clears it (null), also when sent with a unit switch (a price sent to a line held at MRP is ignored and keeps it); a + that resends the line's own disc, or a switch that sends the line's own price for the new unit, keeps it. Null on lines at the batch's own price and on lines saved before this.
- **Lines keep their own terms.** With no `rateName`, an incoming line's price is always the batch's, and its disc and scheme are the batch's unless the request sent them (`PurchaseItem.batchFilledPrice` / `batchFilledDisc` / `batchFilledScheme`, request-scoped). A line already in the cart keeps its own price, disc and scheme on +/-, scan-again and unit switch unless the request sent them, whatever the batch's default rate. So a picked Rate-B gains no batch 5+1 on +, a picked Rate-A keeps its price, and a manual price edit survives +1 for every shop (before, +1 reset the price to the batch selling price). An at-MRP line is still held at MRP on a quantity change ("Lines sold at MRP").
- **Default rate.** A lot new to the cart, with no `rateName`, whose batch `defaultRate` is a rule rate gets the rate's base, disc and scheme in place of the batch's sale defaults (disc/scheme sent with the item still win, and then the line records no applied rate). The default rate never re-terms a line already in the cart.
- **No unit sent.** An item with no `unit` for a lot already in the cart is for that line's unit: a quantity-0 pick or edit on a tablet line prices the tablet line rather than switching it to strips. A lot new to the cart with no `unit` takes the batch's pack unit, as before.
- **Errors.** `rateName` with a unit change (switch the unit, then pick), or with a quantity decrease (a "-"), is 400 `VALIDATION_ERROR`. An unknown `rateName` is 400. `rateName` with quantity 0 for a lot not in the cart is 404.

GST then follows the line: inclusive when its price is its MRP, on top otherwise, which is the rate's `gstMode`.

### Dot-matrix printing (documentservice)

A dot-matrix printer cannot take a PDF, so these documents are served as fixed-width plain text. The shop's print bridge sends the text to the printer and owns the ESC/P control bytes and where the paper sits. The backend owns the layout and every figure on it.

| Endpoint | Returns |
|----------|---------|
| `GET /api/v1/invoices/{purchaseId}/dot-matrix` | The sale invoice, or the estimate for a `BASIC` sale |
| `GET /api/v1/refund/{refundId}/dot-matrix` | The customer credit note |
| `GET /api/v1/vendor-purchase-returns/{returnId}/dot-matrix` | The vendor debit note |

All three are `text/plain;charset=UTF-8`, rendered by `InvoiceTextRenderer` (`core/documentservice/.../service`). An estimate is 80 columns. A tax invoice is 137 columns condensed (8 inches): the masthead, then the buyer, tax-id and document columns (45 + 44 + 46), then the items, then one GST row per rate (`taxRateRows`). On an interstate bill that row is IGST at the combined rate (`igstPercent`), never SGST and CGST. Round-off is signed by direction.

Thermal PDFs (bills, estimates, credit and debit notes, kitchen tickets) are one page, 72mm wide on a 3-inch (80mm) roll and 48mm on a 2-inch (58mm) roll (`PrinterType.THERMAL_3INCH`, `THERMAL_2INCH`), cut to the length of the document (`HtmlToPdfConverter.convertToRoll`, 80mm minimum; 60mm for a 2-inch kitchen ticket, or 88mm when it has one item, because a 2-inch printer printed nothing for a shorter one-item ticket; every 2-inch document ends with a line, so the desktop app does not cut the blank paper before it), because a receipt roll has no page. Both rolls share one template per document; the 2-inch roll only switches on its `narrowRoll` styles. Kitchen tickets and the table-order bill follow the shop's default printer: 2-inch when that is the default, 3-inch otherwise (`InvoiceSettingsService.receiptRoll`).

The in-app preview for a dot-matrix printer (`DotMatrixInvoicePreviewRenderer`) shows the same text rather than a separate template, so the preview and the paper cannot disagree. Laser (`NormalInvoicePreviewRenderer`) and thermal (`Thermal3InchInvoicePreviewRenderer`, `Thermal2InchInvoicePreviewRenderer`) are previewed from their Thymeleaf templates, through the shared `AbstractTemplateInvoicePreviewRenderer`. Each printer type has exactly one renderer (`InvoicePreviewRenderer.supports`); a printer type without one fails rather than borrowing another printer's template.

The shop's invoice settings decide which columns print. `showPack` turns the PACK column off.

**Print jobs: the backend decides, the browser carries.** Printing on dot matrix goes through three endpoints in `core/product` (`service/printing/`). The browser probes the bridge (only a page on the shop PC can reach `127.0.0.1:9110`), reports what it saw, and does what it is told.

| Endpoint | Purpose |
|----------|---------|
| `GET /api/v1/print-bridge/connection` | Where the browser reaches the bridge and how long it waits: `origin` (loopback only; the app refuses to start otherwise), `healthTimeoutMs` (for `GET /health` and `GET /jobs`), `printTimeoutMs` (for `POST /print`). Read before the first probe. |
| `POST /api/v1/print-bridge/status` | Body: what the probe saw (`reachable`, `version`, `selectedPrinter`). Returns `state` (`NOT_DETECTED`, `OUTDATED`, `CONNECTED`), `latestVersion`, `minimumVersion`, `downloadUrl`. An outdated bridge still prints. |
| `POST /api/v1/print-jobs` | Body: `source` (`SALE`, `REFUND`, `VENDOR_RETURN`), `documentId`, `bridge` (the probe), `pendingAgeMs` (how long ago this browser sent the same document without seeing it finish; null if it has not). Renders the document and returns `action`: `BRIDGE` (send `bridgeRequest` to the bridge unchanged), `DOWNLOAD` (no bridge: save `download`, a `.prn` file) or `IN_PROGRESS` (`pendingAgeMs` is within `inFlightTtlMs`; send nothing). Also `reason`, `documentKind` (`INVOICE`, `ESTIMATE`, `CREDIT_NOTE`, `DEBIT_NOTE`, decided by the same rule that labels the paper), `documentNumber`, `poll` (`intervalMs`, `budgetMs`) and `inFlightTtlMs`. |
| `POST /api/v1/print-jobs/outcome` | Body: `source`, `observation` (`PRINTED`, `FAILED`, `STILL_QUEUED`, `UNREACHABLE`, `DUPLICATE`, `REJECTED`, `EXPIRED`), `bridgeJobId`, `error`. Returns `outcome` as a code (`EXPIRED` gives `UNCONFIRMED`) plus `shouldClose`, `retryable` and `downloadInstead`. The frontend words the code. |

`bridgeRequest` asks the bridge for its own configured copies (`copies: 0`). Nothing is stored: the bridge holds the job, and the browser keeps what it sent in `localStorage` for `print-bridge.in-flight-timeout` (2 minutes, sent as `inFlightTtlMs`) and reports it as `pendingAgeMs`. A job the browser never saw finish within that time is reported `EXPIRED` and comes back `UNCONFIRMED`, which means outcome unknown, not "did not print". Two tabs racing within milliseconds are caught by the bridge's own duplicate check (409, `ALREADY_SENT`); two different PCs are not deduplicated. Physical printing is at-least-once: a refusal from a bridge that was reached (`BRIDGE_REJECTED`) offers no fallback file, because the job may already have printed.

The bridge offered to shops is set per environment: `PRINT_BRIDGE_ORIGIN` (default `http://127.0.0.1:9110`), `PRINT_BRIDGE_HEALTH_TIMEOUT_MS` (default 1200), `PRINT_BRIDGE_PRINT_TIMEOUT_MS` (default 8000), `PRINT_BRIDGE_DOWNLOAD_URL`, `PRINT_BRIDGE_LATEST_VERSION` (default `0.12.0`) and `PRINT_BRIDGE_MINIMUM_VERSION` (default `0.11.0`, the first release that gives an estimate its own page length). The default download URL is the release on Google Drive; it must be shared as "Anyone with the link", or a shop that is not signed in to that Google account cannot download it.

### Shop grid layouts (product)

The product entry grid view lays out its columns the way a spreadsheet does: column order, widths and hidden columns belong to the **shop**, so every member and every device sees the same layout. Scroll position and how many columns fit on screen stay with each browser. Only an **owner or admin** may change the layout (`RbacService.canManageShopLayouts`); everyone else uses it. The list view uses the same hidden columns to hide optional fields (no widths or order there).

| Endpoint | Purpose |
|----------|---------|
| `GET /api/v1/shops/active-shop/grid-layouts/{gridId}` | The saved layout or the default, plus `catalog` (every column the grid can show, its display `label` and its rules), `canEdit` for the caller, and `revision` (null on the default). |
| `PATCH /api/v1/shops/active-shop/grid-layouts/{gridId}` | One change: `{ type: "RESIZE", key, widthPx }`, `{ type: "SET_HIDDEN", key, hidden }` or `{ type: "MOVE", key, beforeKey }` (`beforeKey` null = last movable). 400 when it breaks a column rule, 403 for a non-admin. |
| `DELETE /api/v1/shops/active-shop/grid-layouts/{gridId}` | Reset to the default (owner or admin). |

**Column rules are separate from field rules.** Each catalog entry carries `required` (must be filled in to save: from the vertical schema, or a core stock-in field), and, for layout only, `hideable`, `reorderable` and `position` (`FIRST`, `ANY`, `LAST`). A required column cannot be hidden but can move; `rowNo` is `FIRST` and `actions` is `LAST`, and neither moves nor hides. The catalog (`GridCatalogs` looks up the `GridCatalog` for the grid; product entry is `ProductEntryGridCatalog`, `core/product/.../gridlayout`) lists every column any billing mode can show; vertical schema fields appear as `field:<schemaKey>`, so a new vertical gets its columns with no grid code.

**Another screen.** The layout API, storage, concurrency and permissions are generic over `gridId`. To give another grid a shop-shared layout, add its id to `GridIds` and a Spring bean implementing `GridCatalog` (its columns, in default order; `SchemaGridColumns` turns vertical schema fields into columns). Nothing else on the backend changes.

**Concurrent changes.** A change is applied to the latest saved layout under an optimistic lock (`@Version revision` on `shop_grid_layouts`); if another member saved in between, it is re-applied on top of theirs (up to 3 times, then 409). Changes to different columns both survive; two changes to the same column: the later one wins. Other members' browsers pick the new layout up when they refetch (window focus, after their own change).

**Schema changes.** Stored keys only, one document per shop and grid; the unique `(shopId, gridId)` index is created at startup by `GridLayoutIndexMigration` (automatic index creation is off). On read, unknown keys are dropped, widths are clamped, required columns are shown and new columns are placed after their catalog neighbour (`GridLayoutResolver`), so a shop keeps its layout across schema versions.

### Invoice logo, signature and watermark (product)

A shop can keep three images for its bills: a logo, a signature and a watermark. They are stored privately (never on a public URL) and are part of the shop's invoice settings. Any member can read the settings and the images; only the **owner, an admin or a manager** (`ShopPermissions.hasManagerAccess`, the rule that also decides who may approve stock corrections) can upload, remove or change how an image is shown. Printing them on the bill is a separate change; today they are stored and served only.

| Endpoint | Purpose |
|----------|---------|
| `GET /api/v1/shops/active-shop/invoice-settings` | The settings, now with `branding`: `canEdit` for the caller and `logo`, `signature`, `watermark`, each with `present`, `enabled`, its choices, `width`, `height`, `bytes` and `updatedAt`. All three parts are always there (`present: false` and the default choices when nothing is uploaded). Where an image is stored is never returned. |
| `PUT /api/v1/shops/active-shop/invoice-settings` | Optional `branding` with `logo {enabled, position, size}`, `signature {enabled, size}`, `watermark {enabled, placement, fade}`; a field left out is not changed. An unknown value is 400. A request that carries `branding` needs the edit right (403 otherwise); without it any member may save, as before. |
| `POST /api/v1/shops/active-shop/invoice-settings/preview` | Accepts the same optional `branding` choices on the draft (any member). |
| `PUT /api/v1/shops/active-shop/invoice-settings/branding/{kind}` | `multipart/form-data`, part `file`; `{kind}` is `logo`, `signature` or `watermark` (anything else is 404). Stores the image, keeps the choices already saved for that kind (or sets the defaults on a first upload), then removes the image it replaces. Returns the settings. Edit right needed. One upload runs at a time per container (`@HeavyRequest(IMPORT)`). |
| `DELETE /api/v1/shops/active-shop/invoice-settings/branding/{kind}` | Removes the image and its choices. Returns the settings; 200 also when there was none. Edit right needed. |
| `GET /api/v1/shops/active-shop/invoice-settings/branding/{kind}` | The image bytes with `Content-Type` `image/png` or `image/jpeg`, `Cache-Control: private, no-store` and `X-Content-Type-Options: nosniff`. Any member. 404 when there is none. |

Choices and defaults: logo `position` `LEFT` \| `CENTER` \| `RIGHT` (default `LEFT`) and `size` `SMALL` \| `MEDIUM` \| `LARGE` (default `MEDIUM`); signature `size` (default `MEDIUM`); watermark `placement` `CENTER` \| `DIAGONAL` (default `CENTER`) and `fade` `LIGHT` \| `MEDIUM` \| `STRONG` (default `LIGHT`). `enabled` is true when an image is first uploaded.

**What an upload goes through** (`BrandingImageIntake`). The file must be at most 2 MB. Its format is read from the bytes, not from the file name or the declared type; only PNG and JPEG are accepted (an SVG, GIF or WebP is 400). Width and height are read from the header first and a picture over 4000 pixels on a side is refused before it is decoded. The picture is then shrunk (never enlarged) to fit 600 x 300 (logo), 500 x 200 (signature) or 1000 x 1000 (watermark) and written again from its pixels, which drops metadata and anything appended to the file. A picture with see-through pixels stays a PNG; otherwise the smaller of PNG and JPEG is kept. The stored image is at most 100 KB (logo, watermark) or 50 KB (signature); a picture that is still larger is made smaller until it fits. EXIF rotation is not applied.

**Where the images are kept** (`ShopAssetStore`). `ASSETS_STORE=database` (default) keeps them in the `shop_asset_blobs` collection. `ASSETS_STORE=r2` keeps them in a private Cloudflare R2 bucket through the S3 API and needs `R2_ENDPOINT`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY` and `R2_BUCKET`; if one is missing the application does not start and the message names it. Object keys are `shops/{shopId}/invoice/{kind}-{uuid}.{png|jpg}`, built from the signed-in shop and a random id. Switching the store does not move images already uploaded.

### Stockkart staff (SUPER_USER, user)

`SUPER_USER` is a platform role for internal Stockkart staff, not a shop role. A SUPER_USER account has no shop (`shopId` null) and no shop memberships. Stockkart HQ signs these accounts in through `POST /api/v1/auth/login` and admits only `user.role == "SUPER_USER"`.

- No API grants it: signup, invitations, join requests and shop-member role changes reject `SUPER_USER` (400). Invitations, join requests, shop registration and membership creation also reject a SUPER_USER account (400).
- Shop RBAC denies a SUPER_USER account (`RbacService`, 403), so it cannot act inside any shop. `UserShopMembershipService.hasAccess`/`hasOwnerAccess` are false for it, so an `X-Shop-Id` header from staff is ignored.
- Only the operator script `scripts/super-user.mongodb.js` grants or revokes it; see [docs/deploying.md](docs/deploying.md#granting-or-revoking-super_user).

| Endpoint | Who |
|----------|-----|
| `POST /api/v1/auth/login`, `GET /api/v1/auth/me` | Any account; return `role` (`SUPER_USER` for staff) and work with no shop. |
| `POST /api/v1/auth/change-password` | Signed-in account only (Bearer token); body `{ currentPassword, password }`; changes the token's account and logs out its other sessions (the caller's token stays valid). Not public. |
| `POST /api/v1/shops/admin/shops/{shopId}/approve` | SUPER_USER only; anyone else gets 403. Body `{ approve, userLimit }` (`userLimit` > 0 to approve). |

### Worker accounts (user)

`WORKER` is the role of an account created from the *Stockkart Team* app. Its one shop is `UserAccount.shopId`, written by HR when a manager approves the worker's join request (`WorkerAccountService.claimShop`, one conditional update, so two shops cannot both win) and cleared on exit or "Leave this shop" (`releaseShop`, which also ends the `WORKER` membership). `GET /api/v1/shops/{shopId}/users` rows now carry `email`, and `linkedEmployeeCode` for `WORKER` rows, so the Users page can group workers below the staff; workers are not plan seats (`staffCountForShop`). Index `worker_shopId` (partial, `role = WORKER`) is ensured by `UserTokenIndexMigration`.

Sign-up and sign-in are the existing `POST /api/v1/auth/signup` and `POST /api/v1/auth/login`, with two additive fields: `role: "WORKER"` on sign-up (the only way to get the role: add-user, update-role, invitations and staff join requests refuse it with "WORKER is set only by approving a worker's join request"), and `source` (`"web"` default, `"worker-app"`) on both, which tags `inventory_user_auth_total{source}` and the welcome / login e-mail. A web e-mail/password sign-up for a non-worker role also needs `otp`, the code from `POST /api/v1/auth/signup/otp`, when `EMAIL_SIGNUP_OTP_ENABLED` is on and the SIGNUP_OTP e-mail can be sent; a wrong or missing code is refused. Google, worker and switch-off sign-ups skip it. Before deploying, the owner runs `signup-otp-indexes-20261210.py` (in `stockkart-local`; creates the `signup_otps` and `signup_otp_sends` TTL indexes and `users.email_ci`). A WORKER sign-up needs `phone` (a 10-digit Indian mobile) on the password and the Google path alike, and starts with `shopId = null`, no membership and no employee. A `source = worker-app` sign-up is admitted by HR's per-IP limit first (20 per address per rolling hour, `429 HR_TOO_MANY_ATTEMPTS` "Too many attempts, try again later", nothing read or written). Google ID tokens are accepted only for the client ids in `GOOGLE_OAUTH_CLIENT_IDS`. A Google login whose e-mail has no account answers `401 OAUTH_ACCOUNT_NOT_FOUND` (4004) "No account found for this Google account. Please sign up first." (the text the web always showed; the app matches the code and opens its phone step with the same token instead of showing it), while a wrong password and a token for another client stay `INVALID_CREDENTIALS`. One Stockkart Team app session per account (team-app-fixes R7): a successful `source = worker-app` sign-in or sign-up removes the account's other `worker-app` tokens (web and desktop tokens stay) and remembers each removed token's SHA-256 in `ended_sessions` until the token would have expired (≤ 7 days); that token's next request is `401` with `data.code = "SIGNED_IN_ELSEWHERE"` (4011) and `data.details.reason = "SIGNED_IN_ELSEWHERE"`, message "You signed in on another phone.". Everything the worker does *with* the login is under `/api/v1/hr/worker/**`; see [Stockkart Team (worker-app)](#stockkart-team-worker-app).

| Endpoint | Who | Notes |
|----------|-----|-------|
| `PUT /api/v1/users/me/profile` | Bearer, own account, any role, any shop state | `{ name?, phone }`: phone required, a 10-digit Indian mobile (`+91`, spaces, hyphens stripped); name optional, 2–100 characters after trimming when given, **absent or blank = unchanged** (the Stockkart Team app's "Add your phone number" step sends the phone alone). A blank or invalid phone is 400 and changes nothing. The e-mail cannot be changed. Returns the account |
| `PUT /api/v1/users/me/photo` | Bearer, own account | `multipart/form-data`, one part `photo`: JPEG or PNG, ≤ 300 KB, ≤ 512 × 512 pixels, decoded to prove it is an image; anything else is 400, nothing is resized. One photo per account (`user_photos`). Returns `{ photoUrl, contentType, bytes, updatedAt }` |
| `DELETE /api/v1/users/me/photo` | Bearer, own account | Removes the photo |
| `GET /api/v1/users/{userId}/photo` | Bearer; the account itself, an approver of a shop where it has a Pending or recently Rejected join request (HR decides), or an active member of a shop it is an active member of | Image bytes (`image/jpeg` or `image/png`), `Cache-Control: private, max-age=300`; `me` = the caller. 403 before 404, so a stranger learns nothing. Never a public URL |

### HR (hr)

Employees, attendance, leave, salary advances, payroll, salary payments, payslips and HR registers (`core/hr`, spec `.kiro/specs/hr-module`). Every path needs a Bearer token except the Attendance app device paths listed in the second table below, which are authenticated by a per-phone signature instead. Staff paths sit behind the RBAC module `hr` (member switch `modules.hr`, `null` = on) and an action permission from the person's own HR permissions or, without any, the shop's HR role grid (owner: all); `/api/v1/hr/me/**` and `/api/v1/hr/worker/**` skip the module check and work only on the caller's own linked employee (`404 HR_NOT_LINKED` when the login has none, except notifications; the worker paths have their own rule, below). Shop and caller always come from the request attributes. Pay amounts and full bank/UPI details need `VIEW_SALARIES`. Endpoints marked *heavy* run under the heavy-request limiter kind `hr` (2 at once, 4 waiting, 10 s, then 503 with `Retry-After`). Plan expiry blocks HR like the rest of the app, except `/api/v1/hr/me/payslips/**`, `/api/v1/hr/worker/**` and the Attendance app device paths. An expired HR-only shop may also call `GET /api/v1/hr/employees` and `POST /api/v1/hr/employees/{id}/exit` (exact method and path, usual permissions), so it can mark staff as left and renew for fewer; while expired, a leaving date after today is refused with `400` "Leaving date must be today or earlier".

| Endpoint | Permission | Purpose |
|----------|------------|---------|
| `GET /api/v1/hr/settings`, `PUT /api/v1/hr/settings`, `GET /api/v1/hr/setup-status` | any HR permission; PUT `MANAGE_SETTINGS` | Weekly off (with `effectiveFrom`), hours, grace, break (`breakTime {breakStart, breakMinutes 5–180, breakBufferMinutes 0–60}` on PUT, replaced as a whole, empty = no break; flat `breakStart`, `breakMinutes`, `breakBufferMinutes` in the response), half-day, overtime, per-day basis, leave-year start; `attendanceCapture.biometricApp` (the Biometric app check-in switch, default off, read on every app punch) and `pairedEmployeeCount` in the response; `payslip` (the payslip template: `layout` STANDARD/COMPACT, `accent` GREY/NAVY/GREEN/MAROON/PURPLE, `showLogo`, `showSignature`, `sections {…}`, `title` 1–40, `headerNote` ≤ 100, `footerNote` ≤ 300; replaced as a whole on PUT, null = today's payslip) and `payslipPictures {logo, signature}` (the bill pictures from Profile → Invoice) in the response |
| `POST /api/v1/hr/settings/payslip-preview` | `MANAGE_SETTINGS` | Body: an unsaved `payslip` template → `text/html` of a sample payslip (made-up employee and figures, the shop's real name, address and bill pictures) |
| `GET`, `PUT /api/v1/hr/role-permissions` | owner | Role grid, closed under the dependency rules on save. The answer's `members[] {userId, role, permissions[]}` lists people with their own permissions |
| `PUT`, `DELETE /api/v1/hr/role-permissions/members/{userId}` | owner | One person's own permissions (`{permissions[], knownPermissions[]}`, both required), used instead of their role's row while they keep the role they had when it was saved; DELETE puts them back on the role's row. `400` for the owner or a worker, `404` for someone who is not an active member. Answers with the role grid |
| `GET`, `POST /api/v1/hr/holidays`, `PUT`, `DELETE /api/v1/hr/holidays/{id}` | GET any HR; writes `MANAGE_SETTINGS` | Holidays per year |
| `GET`, `POST /api/v1/hr/leave-types`, `PUT /api/v1/hr/leave-types/{id}` | GET any HR; writes `MANAGE_SETTINGS` | Leave types (three seeded defaults). `maxConsecutiveDays` (1–90, null = no limit; a full value on PUT like the quota): a request whose run with the employee's touching PENDING/APPROVED/CANCEL_REQUESTED requests of the type (only weekly offs and holidays between) has more working days is refused with `HR_LEAVE_MAX_CONSECUTIVE` (8050). A newly seeded Casual starts at 3 |
| `GET`, `POST /api/v1/hr/employees`, `GET`, `PUT /api/v1/hr/employees/{id}`, `POST /api/v1/hr/employees/{id}/salary-revisions`, `POST /api/v1/hr/employees/{id}/exit`, `GET /api/v1/hr/employees/designations`, `GET /api/v1/hr/linkable-logins` | `VIEW_EMPLOYEES` / `ADD_EDIT_EMPLOYEES` (+ `VIEW_SALARIES` for pay) | Employees, masked without `VIEW_SALARIES` |
| `POST /api/v1/hr/employees/{id}/request-profile` | `ADD_EDIT_EMPLOYEES` | "Request profile details" (worker-app R8.7): stamps `profileRequestedAt` (now on `EmployeeResponse`), writes a `PROFILE_REQUESTED` audit row and a `PROFILE_REQUESTED` notification to the linked worker account, which shows "Your shop has asked for your details" in the app. No body; returns the employee |
| `GET /api/v1/hr/attendance/daily?asOf=`, `PUT /api/v1/hr/attendance/days` (≤ 500 rows), `POST /api/v1/hr/attendance/mark-unmarked-present`, `GET /api/v1/hr/attendance/month?period=&employeeId=`, `GET /api/v1/hr/attendance/history?employeeId=&date=` | `VIEW_ATTENDANCE` / `MARK_ATTENDANCE` | Daily and month registers, bulk save, history with actor names. A day holds `sessions [{in, out}]` (punches alternate IN/OUT by order; a day stored before sessions reads as one `[inTime, outTime]` session); `workedMinutes` = Σ complete sessions minus the break when no check-out covered it (`breakDeductedMinutes`); flags `late`, `lateFromBreak`, `missingCheckOut` (odd count, day over). A save row may send `sessions` (≤ 10) instead of `inTime`/`outTime`; a hand-marked daily row adds `punchSessions` from the day's punches; month cells add `workedMinutes`, `lateFromBreak`. Rows carry `punchSource`, `markReasonRequired`, `noPunchYet`; a hand-made mark takes `reason` (`FORGOT_PHONE`, `PHONE_NOT_WORKING`, `NO_NETWORK`, `BIOMETRIC_NOT_WORKING`, `OTHER` + `reasonText` 1–200 chars), required when Biometric app check-in is on and the employee has a paired phone. Hand marks (this save and `mark-unmarked-present`) write one `ATTENDANCE_MARKED` bell row per linked worker and call ("Your attendance for Fri, 1 Jan was marked: Half day, 10:33–14:00", or the number of days); nothing when only the note changed, for the caller's own days, or without a login |
| `POST /api/v1/hr/attendance/cards` `{employeeIds}` (≤ 100), `POST …/cards/{employeeId}/replace` | `ADD_EDIT_EMPLOYEES` | Printed QR cards for staff without a phone → `[{employeeId, code, name, designation, shopName, qrPayload}]`, current staff only. A first card is made when there is none; printing again gives the same one. Replacing cancels the old card at once (audit `STAFF_CARD_REPLACED`, without the code). Stored in `hr_staff_cards`, `_id` = employee id, so no index |
| `POST /api/v1/hr/attendance/cards/scan` `{card}`, `POST …/cards/punch` `{card, direction, punchId}` | `MARK_ATTENDANCE` | The scan stores nothing and answers who it is, `nextDirection`, today's `sessions` and `reason` (why they cannot be checked in now). The confirmed punch is stored at server time with source `CARD` and the scanning user; a repeated `punchId` is stored once, and a `direction` that is no longer next is `409 HR_CONCURRENT_UPDATE`, also for the second of two managers confirming at the same moment (dedupe key `C:<employeeId>:<date>:<position in the day>`). Refused like any other check-in (not employed, full-day leave, closed month) and on a day marked by hand (`HR_DAY_MARKED_BY_HAND`). `404 HR_CARD_NOT_VALID` (8054) for a replaced card, another shop's, a person who left, or any other QR |
| `GET /api/v1/hr/employees/{id}/pairing`, `POST /api/v1/hr/employees/{id}/pairing-codes`, `POST /api/v1/hr/employees/{id}/pairing/unpair` | `ADD_EDIT_EMPLOYEES` | Attendance app pairing for one employee: state (`NOT_PAIRED` \| `PAIRED` with phone model, since, last punch, `attested` true \| false \| null), a 15-minute one-time code as QR payload + 8 characters (cancels the previous unused code), unpair now. `GET /api/v1/hr/employees?paired=true\|false` filters the list by active pairing |
| `POST /api/v1/hr/attendance/rederive?period=YYYY-MM` | `MARK_ATTENDANCE` | Works out the salary month's days that came from punches again by today's rules (sessions, break) → `{period, from, to, updated, unchanged, handMarked, skipped}`. Hand-made marks and cleared days are not touched. `409 HR_PERIOD_LOCKED` for a finalised month (`HR_PERIOD_CLOSED` during the review without `RUN_PAYROLL`); audited as `ATTENDANCE_REDERIVED` |
| `GET /api/v1/hr/attendance-app/health` | `VIEW_ATTENDANCE` (Bearer chain; the one `/attendance-app` path that is **not** a device path) | Open signature-failure alerts `{alerts: [{shopId, rate, failed, attempts, raisedAt}]}` for the HR dashboard panel; an alert opens when a shop's rate exceeds 1 % over 60 minutes with ≥ 20 attempts and clears after a full window at or below 1 % |
| `GET /api/v1/hr/attendance/month/export?period=` *heavy* | `VIEW_ATTENDANCE` | Month attendance register (xlsx) |
| `GET`, `POST /api/v1/hr/leave-requests`, `GET /api/v1/hr/leave-requests/preview`, `POST /api/v1/hr/leave-requests/{id}/approve`, `/reject`, `/cancel` | `VIEW_ATTENDANCE`, `MARK_ATTENDANCE`, `APPROVE_LEAVE` | Leave requests (with `leaveTypeName`). The preview adds `maxConsecutiveDays`, `consecutiveDays`, `blocked`, `blockedCode`, `blockedMessage`. Cancelling approved leave here re-derives its dates from punches |
| `POST /api/v1/hr/leave-requests/{id}/cancel/approve`, `/cancel/keep` | `APPROVE_LEAVE` | A worker's request to cancel approved leave (status `CANCEL_REQUESTED`): approve → `CANCELLED` and the dates re-derived from punches in one `MongoTx` (`leave_cancel_approve`), refused in a finalised month; keep → `APPROVED`. The worker gets `LEAVE_CANCEL_APPROVED` / `LEAVE_CANCEL_KEPT` |
| `GET /api/v1/hr/profile-changes?status=`, `POST /api/v1/hr/profile-changes/{id}/approve`, `/reject` | `ADD_EDIT_EMPLOYEES` | Workers' name/phone changes from the Team app (`hr_profile_change_requests`, one PENDING per employee). Approve writes the account and the employee in one `MongoTx` (`profile_change_approve`), clears `profileRequestedAt`, audits `EMPLOYEE_CHANGED`; the worker gets `PROFILE_CHANGE_APPROVED` / `PROFILE_CHANGE_REJECTED` |
| `GET /api/v1/hr/leave-balances?year=&employeeId=` | `VIEW_ATTENDANCE` | Prorated quota, used, available per type; one employee with `employeeId` |
| `GET /api/v1/hr/leave-balances/export?year=` *heavy* | `VIEW_ATTENDANCE` | Leave balance list (xlsx) |
| `GET`, `POST /api/v1/hr/advances`, `POST /api/v1/hr/advances/{id}/cancel`, `GET /api/v1/hr/employees/{id}/advance-statement` | `MANAGE_ADVANCES` | Salary advances (posted to 1250) and statement |
| `GET /api/v1/hr/payroll-runs`, `GET /api/v1/hr/payroll-runs/{runId}`, `GET /api/v1/hr/payroll-runs/{runId}/unmarked` | `RUN_PAYROLL` or `RECORD_PAYMENTS` | Runs with lines; who still has unmarked days |
| `POST /api/v1/hr/payroll-runs` *heavy*, `POST /api/v1/hr/payroll-runs/{runId}/recalculate` *heavy*, `PUT /api/v1/hr/payroll-runs/{runId}/lines/{lineId}/adjustments` | `RUN_PAYROLL` | Draft for a month, recalculation, manual items and advance override |
| `POST /api/v1/hr/payroll-runs/{runId}/finalise` *heavy*, `POST /api/v1/hr/payroll-runs/{runId}/reopen` | `RUN_PAYROLL` | Finalise (oldest month first, one `PAYROLL_RUN` journal) and reopen with a reason (newest first, refused while anything is paid) |
| `POST /api/v1/hr/payroll-runs/{runId}/payments` | `RECORD_PAYMENTS` | `{lineIds[] ≤ 50 \| all: true, date, method CASH\|BANK\|UPI, reference?}`: one batch, one `SALARY_PAYMENT` journal; per-line status |
| `POST /api/v1/hr/payroll-runs/{runId}/lines/{lineId}/payment/undo` | `RECORD_PAYMENTS` | `{reason?}`: compensating journal for that line only, line back to pending |
| `GET /api/v1/hr/payroll-runs/{runId}/lines/{lineId}/payslip` | `VIEW_SALARIES` | Payslip PDF of a finalised run |
| `POST /api/v1/hr/payroll-runs/{runId}/payslips/email` | `RUN_PAYROLL` | `{lineIds[] ≤ 300}` → `{queued, skippedNoEmail[]}`; the outbox renders each PDF when it sends (10 per tick) |
| `GET /api/v1/hr/payroll-runs/{runId}/register?format=xlsx\|pdf` *heavy* | `VIEW_SALARIES` | Salary register |
| `GET /api/v1/hr/me`, `GET /api/v1/hr/me/attendance?period=`, `GET /api/v1/hr/me/leave?year=`, `GET /api/v1/hr/me/leave/preview` | linked employee | Own profile (own pay shown, bank/UPI masked), month, balances and requests |
| `POST /api/v1/hr/me/leave-requests`, `POST /api/v1/hr/me/leave-requests/{id}/cancel`, `POST /api/v1/hr/me/leave-requests/{id}/cancel/withdraw` | linked employee | Request or cancel own leave: pending is cancelled at once, approved becomes `CANCEL_REQUESTED` (approvers get `LEAVE_CANCEL_REQUESTED`) until decided or withdrawn |
| `GET /api/v1/hr/me/payslips`, `GET /api/v1/hr/me/payslips/{lineId}/pdf` | linked employee (allowed while the plan is expired) | Own payslips of finalised months; another employee's line is 404 |
| `GET /api/v1/hr/me/notifications?since=`, `POST /api/v1/hr/me/notifications/{id}/read`, `POST /api/v1/hr/me/notifications/read-all` | any shop member | HR inbox (polled every 60 s) |
| `GET /api/v1/hr/me/check-in`, `POST /api/v1/hr/me/check-in` | linked employee with `SELF_CHECK_IN` | My HR self check-in: today's state and button label; record a punch (source `SELF`) under the shop's Location check |
| `GET /api/v1/hr/me/pairing`, `POST /api/v1/hr/me/pairing-codes` | linked employee | Pair the caller's own phone to the Attendance app: same shapes as the manager endpoints above, `pairedBy = "self"`; unpairing from My HR is not offered (the worker uses the app's "Remove this phone") |

#### Attendance app device paths (`/api/v1/hr/attendance-app/**`, `AttendanceAppController`)

A punch never needs an account (worker-app R9.10), so these paths are outside the Bearer, RBAC-module and plan-expiry interceptors (`CorsConfig`, `AuthenticationInterceptor.PUBLIC_ENDPOINT_PATTERNS`, listed one by one as `AttendanceAppAuthInterceptor.DEVICE_PATH_PATTERNS`: `/me`, `/punches`, `/consent/**`, `/pairings/me/**`) and are guarded by `AttendanceAppAuthInterceptor`, registered on exactly that list. Every call except `GET /consent/latest` carries a **signed request envelope**: headers `X-Pairing-Id`, `X-Request-Timestamp` (epoch seconds, within ±10 min of server time), `X-Request-Nonce` (UUID, single use for 15 min) and `X-Request-Signature` (Base64 DER ECDSA P-256/SHA-256 over the canonical `SKAT-REQ-1` lines, made with the pairing's non-exportable *device key*). The interceptor resolves the pairing (`ACTIVE` only), sets `pairingId`, `shopId`, `employeeId` as request attributes (the controller never reads them from the body) and adds `X-Server-Time` to every response. A failed envelope is `403 HR_APP_NOT_PAIRED` when the pairing is unpaired or unknown (a pairing replaced by another phone's adds `code` and `details.pairingStatus = "REPLACED"`, and the worker got a `DEVICE_REPLACED` notification), else `422 HR_APP_NOT_VERIFIED`; both count as `signature_failed`. A device request that also carries an `Authorization` header is `400 HR_TWO_CREDENTIALS` before any handler and counts as `signature_failed` too (worker-app R9.1: a login and a phone signature never travel together). There is no shop-wide or app-wide secret; the server holds public keys only. `GET /api/v1/hr/attendance-app/health` is **not** a device path and stays on the Bearer chain (table above). There is **no pairing handshake here** (worker-app D11, DD4): a pairing code is redeemed only on `/api/v1/hr/worker/pairings/claim|complete|abandon` with the Bearer token, by a signed-in worker for their own employee record (below). The old unsigned `/attendance-app/pairings/claim|complete|abandon` handlers are gone; those paths are ordinary unknown `/api` routes (401 without a token, 404 with one) and read or count nothing.

| Endpoint | Auth | Purpose |
|----------|------|---------|
| `GET /api/v1/hr/attendance-app/me` | signed envelope | Home screen: names, today, `biometricApp`, `canPunch`, `nextDirection` (IN with an even number of punches, else OUT), today's in/out, `todaySessions`, `todayWorkedMinutes`, the shop's Location check settings (coordinates go to a paired phone only, so the phone can compute its distance), consent state |
| `POST /api/v1/hr/attendance-app/punches` | signed envelope; 20 per pairing per rolling 60 s (`429 HR_TOO_MANY_ATTEMPTS`) | The ten canonical `SKAT-PUNCH-1` fields + `signature` made with the biometric-gated *punch key* → `{outcome STORED \| REPLAYED, direction, at, atLocal, flags[], duplicate, todayIn?, todayOut?, nextDirection, todaySessions[], todayWorkedMinutes?}`; every punch counts, however soon after the last one, and `direction` is its place among the day's punches (1st, 3rd … IN; 2nd, 4th … OUT). `duplicate` is always `false`, kept for older app versions. Same refusal order and messages as My HR (`HR_APP_OFF`, not employed, on leave, locked, location); offline punches (`offline=1`) use the phone time, must be ≤ 24 h old and ≤ 5 min ahead (`HR_APP_TOO_LATE`, `HR_APP_CLOCK_WRONG`) and get the flag `RECORDED_OFFLINE`; a mock location is `HR_FAKE_LOCATION` or the flag `FAKE_LOCATION`. Dedupe key `B:<employeeId>:<punchId>`: a resend answers the stored result, a resend with different content is `HR_APP_NOT_VERIFIED` |
| `GET /api/v1/hr/attendance-app/punches?from=&to=` | signed envelope | The caller's own punches in a window of ≤ 31 days, newest first, with `flags`, `source` and `counted` (always `true`, kept for older clients) |
| `POST /api/v1/hr/attendance-app/presence-events` | signed envelope (no punch signature); 20 per pairing per rolling 60 s, own key | Away alerts: `{events: [{eventId, kind LEFT\|RETURNED, phoneTime, distanceMetres?, accuracyMetres?, mock?}]}` (1–20) → `{stored, duplicates, ignored}`. See [Away alerts](#away-alerts-hr) |
| `POST /api/v1/hr/attendance-app/consent` | signed envelope | `{version}` → `{agreedVersion, at}`: agree to a newer consent text (re-consent) |
| `GET /api/v1/hr/attendance-app/consent/latest` | none (carries no shop data) | The current consent text and version; also the source of the privacy note shown from HR Settings |
| `POST /api/v1/hr/attendance-app/pairings/me/unpair` | signed envelope | "Remove this phone": the pairing becomes `UNPAIRED` (reason `WORKER`), the phone then wipes its storage |

**Key attestation (task 16.4, recorded only).** An Android phone may add `attestationChain` to `complete`: the key attestation certificate chain of its punch key (Base64 DER X.509, leaf first), generated with the claim token as `setAttestationChallenge`. `KeyAttestation` (`core/hr/utils`, no library: `java.security` for certificates and signatures, a small DER walker for the extension) checks that every certificate is signed by the next and the chain ends in one of the embedded Google Hardware Attestation Root keys (RSA-4096 root of 2016/2022 and the EC P-384 "Key Attestation CA1" that signs from 2026-02; `KeyAttestation.GOOGLE_ROOTS`, extend the list when Google publishes another); that the first key-description extension counted from the root says `attestationSecurityLevel` is `TrustedEnvironment` or `StrongBox`; that the signed challenge is the claim token; that the hardware-enforced authorisation list has `purpose` ∋ SIGN, `algorithm` EC, `ecCurve` P-256, a strong biometric in `userAuthType` with no `noAuthRequired`, and `authTimeout` absent, 0 or ≤ 30 s; and that the attested public key is the `punchPublicKey` being registered. The verdict goes on the pairing (`attested` true/false/null, `attestationSecurityLevel`, `attestationFailureReason`), into the `DEVICE_PAIRED` / `DEVICE_REPLACED` audit row (`attested`, never the chain) and into `inventory_hr_app_pairings_total{event="attestation", reason=ok|<check>}`. iOS and older app builds send no chain and nothing changes for them. **Not enforced yet**: a failed or missing attestation never refuses a pairing; turning the verdict into a refusal (with a per-shop or global switch, and a grace period for already-paired phones) is a later version. Not checked in this version: certificate validity dates, Google's revocation status list, the provisioning-information extension, and iOS (App Attest).

**Load test (task 16.2, R10.9–R10.10).** `perf/attendance-app-punches.js` (k6 ≥ 1.0) drives 100 signed punches/s for 10 minutes plus `me`, history and pairing traffic against a seeded throwaway environment (`perf/seed-attendance-app.mjs`) and reads the pass/fail from the server's own `inventory_http_latency_bucket_total` histogram, not from k6's client-side timers. How to seed, run and read it: [`perf/README.md`](perf/README.md).

#### Away alerts (hr)

Spec `.kiro/specs/away-alerts`. With HR settings → `attendanceCapture.awayAlerts {enabled, awayAfterMinutes 5–120 (10), notifyApprovers (true), notifyWorker (true), workHoursOnly (true)}` on (it needs the location check with the shop location and the Attendance app; a PUT that turns it on without them is refused with a sentence naming what is missing), a checked-in worker's phone watches the shop circle and sends only "left" / "back" events with the distance, never coordinates. `Employee.awayAlertsExempt` leaves field or delivery staff out. `GET /attendance-app/me` → `location.awayAlerts {awayAfterMinutes}` only when in force for that employee, else `null`.

- **Events** (`hr_presence_events`, unique `(shopId, eventId)`, `(shopId, employeeId, at)`, partial `(at)` on LEFT events neither alerted nor settled). `at` = the phone's time when at most 24 h old and at most 5 min ahead (the offline punch window), else the server's. Events are kept only for a checked-in employee (by the day's punch order) of a shop with Away alerts in force and not left out; the rest are answered as `ignored`.
- **Stretch** (`AwayStretches`, pure): a LEFT to the next RETURNED, the check-out of that session, or midnight. It counts when it lasts `awayAfterMinutes` and, with `workHoursOnly`, overlaps the employee's hours (else the shop's). Registers: daily rows carry `awaySessions [{from, to?}]` and `awayMinutes`, month cells `awayFromShop`; one `hr_presence_events` read per register. Away time never changes worked minutes, half-day or pay.
- **Job** `PresenceAwayJob` (every 60 s, `HR_PRESENCE_AWAY_ENABLED` / `HR_PRESENCE_AWAY_INTERVAL_MS`, default `true` / `60000`): open stretches that reached the limit while still checked in are claimed by a conditional `notifiedAt` update (once per stretch, safe with several instances) and raise `PRESENCE_AWAY` to `MARK_ATTENDANCE` holders ("Ravi Kumar left the shop area at 14:05") and `PRESENCE_AWAY_SELF` to the worker's login ("You left the shop area at 14:05. Check out if you are leaving."). Holds no in-memory state; it needs a row in the handbook's `IN_MEMORY_STATE.md`. Metrics `inventory_hr_presence_events_total{result}`, `inventory_hr_presence_alerts_total`.
- **Location off** (L1): an app punch with the location check on and no distance is refused with `HR_LOCATION_OFF` 8051 (422) "Turn on location on your phone to check in", under Block and Allow-and-flag. Consent version 2 (`RECONSENT_REQUIRED`) covers Away alerts.

#### Stockkart Team (worker-app)

The Stockkart Team app (spec `.kiro/specs/worker-app`) gives each worker a login (`WORKER` role, [Worker accounts](#worker-accounts-user)). A worker asks to join a shop by the owner's e-mail, a manager approves from the Employees page, and approval creates the employee from the sign-up details and links it to the login. Biometric check-in still needs the manager's pairing code, which must now be for the signed-in worker's own record. Two credentials exist and never travel together (`400 HR_TWO_CREDENTIALS` on either side): the **Bearer token** for everything the worker does with the login, and the **device envelope** for punches. A pairing code is redeemed only on `/hr/worker/pairings/*` with the Bearer token; a punch never needs an account session (R9.10): its outcome is the same whether the phone's session is live, expired or logged out. Nothing is in production, so there is no flow for a phone paired before accounts existed (D11).

**Worker endpoints (`/api/v1/hr/worker/**`, `WorkerController`).** Bearer token; `RbacModuleInterceptor` skips the prefix (a WORKER membership has every module off, HR included) and `PlanExpiryInterceptor` exempts it, so Home, state, history and profile keep working while the shop's plan is expired. The employee is always the token's: no handler reads an employee id from the request. A request carrying `X-Pairing-Id` or `X-Request-Signature` is refused by `WorkerCredentialInterceptor` before the token is read. Any role may call `GET /me`; a staff account (OWNER/ADMIN/MANAGER/CASHIER) with no linked ACTIVE employee gets `STAFF_NO_EMPLOYEE` there and `403 HR_WORKER_ONLY` everywhere else, except the three notification routes when it has a `team` section ([Owners and managers in the Team app](#owners-and-managers-in-the-team-app)). Rate limits are per backend instance, in memory (`AppRateLimiter`): `lookup:<userId>` 10/h, `join:<userId>` 5/24 h, `signup-ip:<ip>` 20/h; a refusal is `429 HR_TOO_MANY_ATTEMPTS` "Too many attempts, try again later" and reads or writes nothing.

| Endpoint | Request | Response | Notes |
|----------|---------|----------|-------|
| `GET /api/v1/hr/worker/me` | — | `WorkerStateResponse {state NO_SHOP \| PENDING \| ACTIVE \| STAFF_NO_EMPLOYEE, account, request?, lastOutcome?, shop?, employee?, modules[], pairing?, today?, notifications {unread, top ≤ 3}, unreadNotices?, serverTime, team?}` | `unreadNotices` (`ACTIVE` only): notices not yet opened among the newest 50 the Notices page lists. The one answer the app routes on, in this order: a linked ACTIVE employee (WORKER or staff) → `ACTIVE`; else a Pending request → `PENDING`; else a staff role → `STAFF_NO_EMPLOYEE`; else `NO_SHOP`. `modules` is `["ATTENDANCE","HISTORY","PROFILE"]` (`WorkerModules.forShop`) when `ACTIVE`, `[]` otherwise; `lastOutcome` is the last rejected or withdrawn request within 90 days, `NO_SHOP` only; `today` comes from today's punches. Polled every 60 s while waiting and on every foreground |
| `GET /api/v1/hr/worker/shops?ownerEmail=` | ≤ 254 chars | `{shops: [{shopId, shopName, ownerFirstName}]}` | 10/h per account. Every miss (no such account, not an owner, owner with no shop) is the same empty list, so the lookup never says whether an e-mail is a Stockkart account |
| `POST /api/v1/hr/worker/join-requests` | `{shopId}` | `JoinRequestSelfResponse {id, shopName, status, requestedAt}` | 5/24 h. Refused with `HR_WORKER_ONLY` for a staff account, `HR_WORKER_HAS_SHOP` when the account has a shop or a linked ACTIVE employee anywhere, `HR_WORKER_REQUEST_PENDING` when one is already open (also enforced by a partial unique index on `hr_join_requests(userId)` where `status in [PENDING, APPROVING]`). Inserts `PENDING` with a snapshot of the account as it is now (`name, phone, email, hasPhoto`; never updated), notifies the shop's `ADD_EDIT_EMPLOYEES` holders (`JOIN_REQUEST_RECEIVED`) |
| `POST /api/v1/hr/worker/join-requests/{id}/withdraw` | — | `JoinRequestSelfResponse` | Own request, Pending only (one conditional update); otherwise `HR_REQUEST_ALREADY_HANDLED`; 404 for someone else's |
| `POST /api/v1/hr/worker/pairings/claim`, `/complete`, `/abandon` | the device-path bodies | `ClaimPairingResponse`, `PairingBootstrap`, `{abandoned: true}` | The same `DevicePairingService` handshake, lockout and key rules as the device path, plus one rule: the code's employee must be the caller's linked ACTIVE employee (`HR_WORKER_NOT_ACTIVE` when the caller has none), else `403 HR_PAIRING_WRONG_EMPLOYEE` — the code stays valid for the right worker, one attempt is counted on it and a `PAIRING_CODE_REFUSED` audit row names the caller. A self-pairing code made from My HR is accepted only by the account that made it. `employeeName` / `shopName` in the claim answer are the caller's own |
| `GET /api/v1/hr/worker/punches?from=&to=` | ISO dates, ≤ 31 days (default: the last 31 including today) | `PunchResponse[]` newest first | The History module. Employee from the token; includes punches made before the login was linked (same employee) |
| `GET /api/v1/hr/worker/attendance?period=` | `YYYY-MM` (default: this month) | `{period, totals, days[] {date, status, otherHalf, future, late, missingCheckOut, markedByHand, sessions, workedMinutes, flags}}` | The Timesheet: the caller's own month as the shop's register has it, hand marks included. `days` is empty for a month outside the employment |
| `GET /api/v1/hr/worker/profile` | — | `WorkerProfileResponse {name, phone, email, photoUrl?, shopName?, employeeCode?, joinDate?, profileRequested, pairingState, pendingChange?}` | No pay, bank or UPI field exists on this DTO. `pendingChange` is the name/phone change waiting for approval |
| `PUT /api/v1/hr/worker/profile` | `{name, phone}` | `WorkerProfileResponse` | Name 2–100 after trim (blank = keep), phone a 10-digit Indian mobile. With a linked ACTIVE employee nothing is applied: the edit opens the employee's change request (`pendingChange`); a later edit withdraws the open one and opens a new one with a new id, so an approver never approves values they did not see. Approvers get `PROFILE_CHANGE_REQUESTED` (a withdrawn request's row is removed); sending the stored values again only withdraws. Without an employee the account changes at once (`WorkerAccountService.updateProfile`). Photos are separate and immediate |
| `GET /api/v1/hr/worker/profile/change-request`, `POST /api/v1/hr/worker/profile/change-request/withdraw` | — | `ProfileChangeRequestResponse` (GET: `null` when none) | The caller's waiting change; withdraw is `HR_REQUEST_ALREADY_HANDLED` when nothing waits |
| `POST /api/v1/hr/worker/leave` | — | `WorkerStateResponse` | "Leave this shop": exits the caller's own employee today (`EXITED`, `exitDate = today` Asia/Kolkata, actor `self`), which releases the account's shop and ends the `WORKER` membership at once; answers the new state (`NO_SHOP`), after which a new join request is allowed |
| `GET /api/v1/hr/worker/notifications` | — | `{items: HrNotificationResponse[] ≤ 20, unread}` | The account's rows across shops (a worker with a pending request has no shop yet), unread first then newest; rows carry `joinRequestId`. With a `team` section also the shop's approver rows (below) |
| `POST /api/v1/hr/worker/notifications/{id}/read` | — | `{read: true}` | Own rows only; with a `team` section also the approver rows the bell lists |
| `POST /api/v1/hr/worker/notifications/read-all` | — | `{marked}` | Every own unread row, across shops; with a `team` section also the unread approver rows the bell lists |
| `POST /api/v1/hr/worker/leave-requests/{id}/cancel`, `POST /api/v1/hr/worker/leave-requests/{id}/cancel/withdraw` | `{note?}` / — | `LeaveRequestResponse` (with `cancelRequestedAt`, `cancelReason`, `cancelDecisionNote`) | Cancel: pending is cancelled at once; approved becomes `CANCEL_REQUESTED` (still approved leave everywhere) and approvers get `LEAVE_CANCEL_REQUESTED`. Withdraw takes the cancellation request back (`APPROVED`); from any other status `409 HR_LEAVE_STATE_CONFLICT` |
| `GET /api/v1/hr/worker/pay` | — | `WorkerPayResponse {salary?, statutory, advance?, month {period, fromDate, toDate, days, dates {absent[], leave[{date, typeName, paid, half}], halfDay[], unmarked[]}}, review?}` | The current salary month so far as payroll counts it; `dates` are the days behind the counts, in date order (team-app-fixes R11) |

#### Owners and managers in the Team app

Spec `.kiro/specs/team-app-manager`. A staff login does its HR work from the Team app by calling the web HR routes (`/api/v1/hr/leave-requests`, `/attendance-requests`, `/profile-changes`, `/join-requests`, `/attendance/daily`, `/attendance/days`, `/employees`, the pairing routes) with its Bearer token; those check permissions, plan, period locks and audit exactly as for the web. The server adds two things only:

| Endpoint | Change | Notes |
|----------|--------|-------|
| `GET /api/v1/hr/worker/me` | `team? {shopId, shopName, permissions[], modules[], counts {approvals}}` | Present only for a staff account (not `WORKER`) whose shop (`account.shopId`, the token's shop) gives it an HR permission other than `SELF_CHECK_IN` (role grid + member HR switch, as `GET /shops/me/access` → `hr.permissions`) and whose plan passes the `BIOMETRIC_ATTENDANCE` entitlement check the attendance routes carry (same enforcement mode) and has not expired (`PlanStatus.isPlanExpired`, the rule behind 402 `PLAN_EXPIRED`; an expired shop's staff see Blocked again). Left out of the JSON otherwise, so a worker's answer is unchanged. `state` is unchanged too: an owner with no employee stays `STAFF_NO_EMPLOYEE` (older apps keep showing Blocked), a manager with an employee is `ACTIVE` with both `modules` and `team`. `permissions`: effective HR permissions, enum order. `modules` (`TeamModules.of`): `SCAN_CARD` (MARK_ATTENDANCE), `APPROVALS` (APPROVE_LEAVE, MARK_ATTENDANCE or ADD_EDIT_EMPLOYEES), `TEAM_TODAY` and `LEAVE_CALENDAR` (VIEW_ATTENDANCE), `EMPLOYEES` (VIEW_EMPLOYEES), `NOTICES_SEND` (SEND_NOTICES), `PAYROLL` (RUN_PAYROLL or RECORD_PAYMENTS), `ADVANCES` (MANAGE_ADVANCES), in that order. `counts.approvals` (≤ 99): leave `PENDING` + `CANCEL_REQUESTED` (APPROVE_LEAVE), attendance requests `PENDING` (MARK_ATTENDANCE), profile changes and join requests `PENDING` (ADD_EDIT_EMPLOYEES); one `count` per permitted kind on its existing `(shopId, status, …)` index, 3 s limit; a kind not permitted costs no read. A staff state read with all four kinds is 10 database reads (`HrPerformanceIT`) |
| `GET /api/v1/hr/worker/notifications`, `POST …/{id}/read`, `POST …/read-all` and the `notifications` summary of `GET /me` | own rows **+** the shop's `APPROVERS` rows | For an account with a `team` section only: the approver rows of the types its permissions show on the web bell (`GET /hr/me/notifications`: leave rows with APPROVE_LEAVE, join and profile-change rows with ADD_EDIT_EMPLOYEES, attendance rows with MARK_ATTENDANCE, closing reminders with APPROVE_LEAVE or MARK_ATTENDANCE, payroll rows with RUN_PAYROLL). Same order and size (unread first, then newest, ≤ 20; banner top ≤ 3) and one `unread` total over both kinds; each read is one `$or` of the two branches, so the bell is still three reads. Read marks are the same `readByUserIds` entry the web bell uses, so reading on the phone clears the web bell and back. Such an account passes these three routes even without an employee; a staff account with neither an employee nor a `team` still gets `403 HR_WORKER_ONLY`. Workers are unchanged |

**Manager inbox (`/api/v1/hr/join-requests/**`, `JoinRequestInboxController`).** Bearer token, RBAC module `hr` on (not skipped), `ADD_EDIT_EMPLOYEES` in every handler, plan expiry applies like every staff screen. A `WORKER` token is 403 here (its membership has no HR module). Decisions keep their own code and text and leave the request Pending when refused. Every decision writes one HR audit row (`JOIN_REQUEST_APPROVED` with the outcome, mode and employee id; `JOIN_REQUEST_REJECTED` with the reason) and one notification to the worker (`JOIN_REQUEST_APPROVED` whichever mode was used, R10.2; `JOIN_REQUEST_REJECTED`; texts carry the shop name and the reason, never the phone or e-mail). The bell shows `JOIN_REQUEST_RECEIVED` rows to `ADD_EDIT_EMPLOYEES` holders. Decided requests are kept 90 days (`expiresAt` TTL), then removed with their snapshot.

| Endpoint | Request | Response | Notes |
|----------|---------|----------|-------|
| `GET /api/v1/hr/join-requests?status=PENDING\|REJECTED&page=&size=` | `status` default `PENDING`; `size` ≤ 200 | `JoinRequestsPageResponse {items: JoinRequestRow[], pendingCount, page, size, totalItems, totalPages}` | Newest first. `JoinRequestRow = {id, name, phone, email, photoUrl?, requestedAt, status, hasPossibleMatch}` and nothing else; `photoUrl` is the Bearer-protected `/api/v1/users/{userId}/photo`. `pendingCount` is the tab label |
| `GET /api/v1/hr/join-requests/{id}` | 24-hex id | `JoinRequestDetail = JoinRequestRow + possibleMatch? {employeeId, code, name, status, linked}` | The possible match is a shop employee (ACTIVE or EXITED) whose e-mail equals the snapshot's case-insensitively or whose phone equals it after `PhoneNumbers.normalise`; `linked` = it already has a login |
| `POST /api/v1/hr/join-requests/{id}/approve` | `{mode: CREATE \| LINK, employeeId?}` (`employeeId` required with `LINK`) | `JoinRequestDecision {id, outcome APPROVED_CREATED \| APPROVED_LINKED, employeeId}` | One MongoDB transaction (`MongoTx.WORKER_JOIN_APPROVE`): lock `PENDING → APPROVING` (else `HR_REQUEST_ALREADY_HANDLED`) → `WorkerAccountService.claimShop` (another shop holds the account → `HR_WORKER_LOGIN_IN_OTHER_SHOP`, rollback) → `CREATE`: a new ACTIVE employee from the snapshot, `joinDate` today, auto code, `userId` = the worker; `LINK`: `employeeId`'s `userId` set (`HR_MATCH_LINKED_ELSEWHERE` when it has another login, `HR_MATCH_EXITED` when exited) → a `WORKER` membership when the account is WORKER (a staff account keeps its own) → `APPROVED`. Any failure rolls back and the request is Pending again; audit, notification and counter run after commit |
| `POST /api/v1/hr/join-requests/{id}/reject` | `{reason?}` | `JoinRequestDecision {id, outcome REJECTED}` | Reason trimmed; blank → none; over 200 characters → 400 "The reason must be at most 200 characters". Pending only, else `HR_REQUEST_ALREADY_HANDLED` |
| `POST /api/v1/hr/join-requests/bulk/approve` | `{ids[] ≤ 50}` | `BulkJoinResult {approved, skipped: [{id, reason: POSSIBLE_MATCH}], failed: [{id, message}]}` | Each id its own transaction with `mode CREATE`; ids with a possible match are skipped and stay Pending so the manager can choose link-or-create by hand |
| `POST /api/v1/hr/join-requests/bulk/reject` | `{ids[] ≤ 50, reason?}` | `BulkJoinResult` | One reason for every selected request |

**Error codes 8035–8047 (`ErrorCode`, texts shown word for word in the app or the inbox), plus `OAUTH_ACCOUNT_NOT_FOUND` 4004 in the user range.** 8042, 8043 and 8046 are unused: they belonged to the removed legacy pairing flows (D11); the gaps are kept so nothing is renumbered.

| Code | HTTP | Message | When |
|------|------|---------|------|
| `OAUTH_ACCOUNT_NOT_FOUND` 4004 | 401 | No account found for this Google account. Please sign up first. | `POST /auth/login` with a Google ID token whose e-mail has no account; the app opens its phone step (sign-up with the same token) instead of showing the text. Not an HR code: it is an answer of `/auth/login` |
| `HR_WORKER_HAS_SHOP` 8035 | 409 | You are already part of a shop. Leave it first. | join request from an account with a shop or a linked ACTIVE employee |
| `HR_WORKER_REQUEST_PENDING` 8036 | 409 | You already have a request waiting. | second open request |
| `HR_WORKER_LOGIN_IN_OTHER_SHOP` 8037 | 409 | This login is already part of another shop. | approval that would give the account a second shop |
| `HR_REQUEST_ALREADY_HANDLED` 8038 | 409 | This request was already handled | approve, reject or withdraw on a request no longer Pending |
| `HR_MATCH_LINKED_ELSEWHERE` 8039 | 409 | %s is already linked to another login | "Link to existing" on an employee with another login (`%s` = employee code) |
| `HR_MATCH_EXITED` 8040 | 422 | %s has exited. Create a new employee instead. | "Link to existing" on an EXITED employee |
| `HR_PAIRING_WRONG_EMPLOYEE` 8041 | 403 | This code is for a different employee. Ask your manager. | Bearer claim/complete with another employee's code |
| `HR_TWO_CREDENTIALS` 8044 | 400 | A request may carry a login or a phone signature, not both. | Bearer path with an envelope header, or device path with `Authorization` |
| `HR_WORKER_NOT_ACTIVE` 8045 | 409 | You are not part of a shop. | worker pairing call from an account with no linked ACTIVE employee |
| `HR_WORKER_ONLY` 8047 | 403 | This app is for workers. Ask your manager to link your login to your employee record from the Employees page. | staff account without an employee on any worker path but `GET /me` |
| `SIGNED_IN_ELSEWHERE` 4011 | 401 | You signed in on another phone. | an app token ended by a Team-app sign-in on another phone; body has `code` and `details.reason` (team-app-fixes R7) |
| `HR_LEAVE_MAX_CONSECUTIVE` 8050 | 422 | e.g. "Casual leave: at most 3 days in a row" | leave over the type's `maxConsecutiveDays`; body has `code` and `details {leaveTypeId, maxConsecutiveDays, consecutiveDays}` |
| `HR_TOO_MANY_ATTEMPTS` 8028 | 429 | Too many attempts, try again later | the worker paths' text (`ErrorCode.HR_TOO_MANY_ATTEMPTS_WORKER_MESSAGE`); the punch and pairing paths keep "Too many attempts, wait a minute" |

**Jobs, indexes, metrics.** `WorkerExitJob` (every 60 s, `HR_WORKER_EXIT_*`) ends the `WORKER` membership and releases the account's shop for linked employees whose exit date has arrived (`membershipEndedAt` is the ledger; a staff account's membership is untouched) and resets join requests left `APPROVING` for over 5 minutes to `PENDING`. `HrIndexMigration` adds the `hr_join_requests` indexes (inbox list, one-open-per-account partial unique, last outcome, 90-day TTL), the `hr_employees` exit scan and possible-match indexes and `hr_notifications (recipientUserId, createdAt)`. The four `inventory_hr_worker_*` counters are incremented in one class, `HrWorkerCounters` ([docs/metrics.md](docs/metrics.md)); Grafana `03-module.json` has the panel "Join requests per event".

### Plan revenue MIS (plan)

`GET /api/v1/admin/mis/plans?from=&to=` (admin session; days inclusive, Asia/Kolkata, at most 366). Amounts are GST-inclusive, and `revenue` also gives each split: `grossRevenue` = `grossTaxable` + `grossGst`, `refundedAmount` = `refundedTaxable` + `refundedGst`, `netRevenue` = `netTaxable` + `netGst` (an order's stored split, or for older orders its amount split at `plan.gst-rate-percent`). A refund counts what the gateway reported (`refundedAmount`); an admin refund or a lost chargeback with nothing counted is the whole order; any other refunded order with no counted amount counts 0 and is logged. OCR top-up credits are counted as priced on the order line. Wallet liability is summed in the database.

### Plan checkout orders (plan)

A plan purchase is a `plan_payment_orders` row moving CREATED → PAYMENT_PENDING → PAID → FULFILLED (or PAYMENT_FAILED / EXPIRED / CANCELLED unpaid, FULFILMENT_FAILED for an operator); every move is a conditional update. The plan is granted in the same request that confirms the payment (verify or webhook); the attempt granting it holds `claimedAt` on the PAID order, so two callers never grant it at once. An order left PAID (crash or failed grant) is granted again by `PaidOrderRecovery` when the app next starts. `PaymentOrderMaintenanceJob` (every `plan.checkout.maintenance-interval-ms`, default 5 min) only expires unpaid orders past `expiresAt` and gives back their holds. A payment that arrives after its order ended is honoured: the order goes to PAID with `latePayment`, its voucher and wallet holds are taken again (a voucher even past its limit, the wallet only what is left), and the plan is granted. Responses carry the raw `status` and a `phase` the apps show instead of reading status names: `AWAITING_PAYMENT` (open the gateway), `PROCESSING` (payment received, confirming), `FULFILLED` (done), `FAILED` (no payment taken), `ENDED` (expired or cancelled).

| Endpoint | Purpose |
|---|---|
| `POST /api/v1/plans/orders/quote` | Price a cart. For a signed-in shop whose paid plan still has days left: renewing the same plan is allowed; upgrading to a higher plan is allowed and credited (`upgradeCredit`, `upgradeFromPlanName`, `upgradeDaysLeft`: what the shop paid for that plan's unused days, taken off `grandTotal` last; the new plan starts now for its full term); a lower plan is refused (`409 PLAN_CHANGE_NOT_ALLOWED`, code 6020). An HR plan without enough extra staff is refused (`409 STAFF_NOT_COVERED`, code 6021). |
| `POST /api/v1/plans/payment/checkout` | Create the order. `Idempotency-Key` is optional: a repeated key returns its order (a different cart with the same key is `409 IDEMPOTENCY_KEY_REUSED`); without a key, a still-open unexpired order for the same cart is returned instead of a second one. Same plan-change and staff rules as the quote. RBAC module `paymentPlan`. |
| `POST /api/v1/plans/payment/verify` | Confirm a Razorpay payment. `success` is true only when the order is FULFILLED; `phase` PROCESSING means paid and still being applied. A second payment captured for an order already paid is logged and written to `audit_entries` (`PLAN_PAYMENT_DUPLICATE_CAPTURE`, source SYSTEM) for a refund; nothing more is granted. |
| `GET /api/v1/plans/orders/{orderId}` | One order of the caller's shop for the payment result page (shop from the request, never the path; another shop's order or an unknown id is `404`). Returns `result` (SUCCESS, PENDING, PROCESSING, FAILED, EXPIRED, REFUNDED, from `OrderResult`), a fixed buyer-facing `message`, `polling` (true only while CREATED, PAYMENT_PENDING or PAID), the gateway transaction id, the bought lines and totals, `validTill` (from the grant record) and `retryPlanId` (failed or expired plan orders). Failure and refund reasons are never returned. `taxableAmount`, `gstAmount` and `gstRatePercent` are sent only when `plan.gst-rate-percent` (env `PLAN_GST_RATE_PERCENT`, default 18) is above 0: the stored split, or `amount` split at the configured rate for older orders. Readable after the plan expired. Also `receiptAvailable` (true once the payment went through: statuses PAID, FULFILLED, FULFILMENT_FAILED, REFUNDED) and `receiptNumber` (null until numbered). RBAC module `paymentPlan`. |
| `GET /api/v1/plans/orders/{orderId}/receipt` | The payment receipt PDF of the caller's own paid order (shop from the request; another shop's order or an unknown id is `404`; an order whose payment has not gone through is `409 RECEIPT_NOT_AVAILABLE`, code 5004). A4 page rendered by documentservice (`PlanReceiptDocuments`, template `templates/plan/payment-receipt.html`) with the StockKart logo and the embedded Noto Sans (so the rupee sign prints); a payment receipt, not a tax invoice. Number `SKR/<financial year>/<6 digits>` from the counter collection `plan_receipt_sequences`, one document per Indian financial year (April to March, IST), taken by the call that marks the order PAID and stored once in `receiptNumber`; an order that is paid but unnumbered (a crash between the two) takes its number on the first download. File name `StockKart-receipt-SKR-2026-27-000123.pdf`, never the order id. GST rows follow the same rule as the result page. `PlanTransactionResponse` (purchase history) carries `receiptAvailable` and `receiptNumber` only on rows backed by the shop's own paid order, one row per order. RBAC module `paymentPlan`. |
| `POST /api/v1/plans/orders/{orderId}/cancel` | Cancel the caller's own unpaid order (shop from the request, never the path) and give back its voucher and wallet holds. Repeating it, or cancelling an order that already expired or failed, returns it unchanged; a paid order is `409 ORDER_NOT_CANCELLABLE` (code 5003). RBAC module `paymentPlan`. |

`GET /api/v1/plans/shop/status` also tells the plan cards what to offer, so the apps never compare plans themselves: `trialAvailable` (true only for a shop that never had a plan or a trial; trials start at registration) and `planOptions`, one per catalogue plan in catalogue order, `{planId, planCode, action, actionAvailable, unavailableReason, availableFrom}`. `action` is `CURRENT` (the shop's paid plan, also after it ended: renew), `UPGRADE` (a plan above it in catalogue order; a legacy plan outside the catalogue is ranked by yearly price) or `BUY` (a plan below it, or any plan while the shop has no paid plan). While the paid plan has days left, `CURRENT` and `UPGRADE` stay available (an upgrade is credited for the unused days, `UpgradeCreditService`) and every `BUY` option has `actionAvailable` false, the `PLAN_CHANGE_NOT_ALLOWED` message as `unavailableReason` and the expiry as `availableFrom`, the same rule quote and checkout apply (`PlanOptions`).

Plan prices are GST-inclusive. Each new order stores its split: `taxableAmount` + `gstAmount` == `amount`, at `gstRatePercent` (`plan.gst-rate-percent`, env `PLAN_GST_RATE_PERCENT`, default 18; `PlanGstUtils`, paise rounded HALF_UP). Orders created before this have no split; readers split `amount` at the configured rate.

Granting a paid order runs in one MongoDB transaction (`MongoTx` flow `plan_grant`): the `plan_transactions` row (unique per order, index `paymentOrderId_unique`), the shop's plan fields and its `shop_subscriptions` row. Renewing the same plan starts the new term at the current expiry, so no paid day is lost. An unpaid order that ends gives back its holds only while it is still ended (`reservationsReleasedAt`), so a late payment and the release cannot both win. Indexes (created by the owner with `stockkart-local/plan-orders-db-setup-20261129.py`, not by the app): `shop_idempotency_key_unique`, `status_expiresAt`, `status_paidAt`, `provider_providerOrderId_unique`, `shop_status_paidAt`, `shop_status_fulfilledAt`, `shop_requestHash_status` on `plan_payment_orders`; `shop_createdAt` and `paymentOrderId_unique` on `plan_transactions` (the script refuses to create it while older duplicate rows exist and lists them).

### Plans, add-ons, referrals and platform admin (plan, user)

Shop-facing paths take the shop from the request (never the path or body) and sit under the plan-expiry allow-list (`/api/v1/plans`, `/api/v1/referrals`); `/api/v1/plans`, `/api/v1/plans/{planId}`, `/api/v1/plans/payment/config`, `/api/v1/plans/payment/webhook/{provider}` and `/api/v1/campaigns/active` are public. Money, tax and derived flags come from the API; the apps only show them.

| Endpoint | Purpose |
|---|---|
| `GET /api/v1/plans`, `GET /api/v1/plans/{planId}` | Active catalogue. Each plan carries `trialDays` (from `plan.trial-days`), `selectable` (false for legacy add-on rows sold at payment) and `billingLimitLabel` ("Unlimited" or lakh rupees such as "₹1.5L"). |
| `GET /api/v1/plans/addons` | Active add-on catalogue. |
| `GET /api/v1/campaigns/active` | The running sale campaign, if any (public). |
| `GET /api/v1/plans/shop/status` | The shop's plan, trial, usage and limits; `trialDays`, `trialAvailable` and `planOptions` (what each plan card offers: `CURRENT`, `UPGRADE` or `BUY`, and whether it is available now; see Plan checkout orders). Read-only (never writes the subscription). |
| `GET /api/v1/plans/shop/entitlements` | Features, limits and enforcement mode (always `ENFORCE` for an HR shop); `seatLimitReached`, `ocrLimitReached` (included scans and purchased credits both used up); `staffLimit` (staff an HR shop's plan and extra-staff add-ons cover; null means no limit) and `staffCount` (staff counted against it; null when not counted). |
| `GET /api/v1/plans/shop/addons`, `/shop/transactions`, `/shop/usage`, `/shop/wallet` | The shop's add-ons, plan transactions, month usage and referral wallet (RBAC module `paymentPlan` for transactions, usage, wallet). The shop wallet lists only rows that moved the available balance (a paid order's `ORDER_REDEMPTION` only spends what its checkout hold already took); the admin wallet shows every ledger row. |
| `GET /api/v1/plans/vouchers/validate` | Check a voucher code for the shop; unknown codes are rate-limited (`429 TOO_MANY_REQUESTS`, code 1009). |
| `GET /api/v1/referrals/me`, `/referrals/rewards`, `/referrals/validate` | The shop's referral summary and rewards (RBAC module `paymentPlan`), and a referral-code check for sign-up. |

**Plan-gated endpoints** (`@RequiresEntitlement`, 402 `FEATURE_NOT_IN_PLAN` when the plan lacks the feature and `PLAN_ENTITLEMENTS_ENFORCEMENT=ENFORCE`; HR shops are always enforced, whatever the setting). Each is the API behind a screen the web app shows as locked:

| Feature | Endpoints |
|---|---|
| `ACCOUNTING` | `/api/v1/accounting/**` |
| `CREDIT_BALANCE` | credit balances. Included with `ACCOUNTING` (plan or add-on): `ShopEntitlements` adds it whenever the shop has Accounting, so there is no separate Credit add-on |
| `BARCODE_GENERATOR` | barcode labels |
| `SALARY` | `/api/v1/hr/payroll-runs/**`, `/api/v1/hr/advances/**` and employee advance statements, salary register export |
| `BIOMETRIC_ATTENDANCE` | `/api/v1/hr/attendance/**`, `/api/v1/hr/attendance-requests/**`, month attendance export |
| `LOW_STOCK_NOTIFICATION` | `/api/v1/reminders/**`, `GET /api/v1/inventory/low-stock` |

**Free trial:** while a shop's trial is running (status `TRIAL`, end date in the future) `EntitlementService` gives it every `PlanFeature`, so no screen is locked; seat and OCR limits stay the trial plan's. When the trial ends the shop falls back to the trial plan's own feature set.

Left open on purpose: the Stockkart Team app (`/api/v1/hr/attendance-app/**`), employee self-service (`/api/v1/hr/me/**`, including payslips), the notification stream (`/api/v1/events/stream`) and the dashboard's low-stock count. `PlanGatedControllersTest` pins this list. WhatsApp marketing and `CRM_LOYALTY` (CRM + loyalty, sold with Enterprise Plus) have no endpoint yet.

Platform-admin paths (`/api/v1/admin/**`) need an admin session (`POST /api/v1/admin/auth/login`), not a shop sign-in; none of the shop interceptors run there, and the actor of every change is recorded in `audit_entries` (`actorType` ADMIN). Shop approval (`/api/v1/shops/admin/**`) is not one of them: it needs a `SUPER_USER` shop sign-in (see Stockkart staff above).

| Endpoint | Purpose |
|---|---|
| `POST /api/v1/admin/auth/login`, `/logout`, `/change-password`, `GET /auth/me` | Admin sign-in. Failures get one generic 401; too many from one address or overall → `429 TOO_MANY_REQUESTS` (`admin.sign-in.*`). |
| `POST /api/v1/admin/auth/reset-password` | Public: set a new password with the one-time token from a reset email (valid 30 min, single use; signs out every session). |
| `GET/POST /api/v1/admin/admins`, `PATCH /admins/{id}/active`, `POST /admins/{id}/reset-password` | Admin accounts. A reset signs the target out, invalidates the old password and emails the target a reset link (`ADMIN_CLIENT_URL/reset-password?token=…`); the response never carries a credential. |
| `GET/POST /api/v1/admin/plans`, `PUT /plans/{id}`, `PATCH /plans/{id}/active` | Plan catalogue. |
| `GET/POST /api/v1/admin/addons`, `PUT /addons/{id}`, `PATCH /addons/{id}/active`, `GET/POST /addons/grants` | Add-on catalogue (billing type, stacking and grant quantity default from the grant type) and manual add-on grants. Extra staff can be granted only for the paid plan the shop is on. |
| `POST /api/v1/admin/shops/{shopId}/plan-grants` | Grant a plan without payment: `{planCode, durationMonths (1..36), reason}`; the same plan extends from the current expiry, another plan only once the paid one has ended. Audited `PLAN_GRANTED`; returns the shop's plan status. |
| `GET/POST /api/v1/admin/campaigns`, `PUT /campaigns/{id}`, `PATCH /campaigns/{id}/active` | Sale campaigns. |
| `GET/POST /api/v1/admin/vouchers`, `PUT /vouchers/{id}`, `PATCH /vouchers/{id}/active`, `GET /vouchers/{id}/redemptions` | Vouchers; the list takes `page` (from 0) and `size` (1–500, default 100). |
| `GET /api/v1/admin/referrals/attributions`, `/rewards`; `POST …/attributions/{id}/approve`, `/reject`; `POST …/rewards/{id}/void`, `/clawback` | Referral review. A reward is credited to the referrer's wallet as soon as the referee's first plan order is paid and fulfilled (no hold, no scheduled job, no reward approval); a refund claws it back. |
| `GET /api/v1/admin/wallets/{shopId}`, `POST /wallets/{shopId}/adjustments`, `POST /wallets/{shopId}/adjustments/preview` | Wallet balance and manual adjustments (at most ₹10,000 either way); the preview returns `currentBalance` and `resultingBalance` without writing. |
| `POST /api/v1/admin/plan-orders/{id}/refund` | Refund a plan order. May leave extra staff money to pay back by hand: audit action `STAFF_TERM_REFUND_OWED`. |
| `GET /api/v1/admin/mis/plans` | Plan revenue MIS (taxable and GST separately). |
| `GET /api/v1/admin/audit/shops`, `/shops/export`, `/shops/{shopId}` | Shops audit: plan state, contacts, lifetime paid, wallet, add-ons. List params: `q`, `status`, `expiringWithinDays`, `planCode`, `hasAddOns`, `includeInactive`, `sort`, `page`, `size`. Detail adds subscription history, add-ons, referrals and wallet balances. See "Admin audit pages". |
| `GET /api/v1/admin/audit/transactions`, `/transactions/export` | Every plan and add-on order with its money split. Params: `dateBy` (`paid` default, or `created`), `from`, `to`, `status`, `refunded`, `shopId`, `kind`, `q`, `page`, `size`. |
| `GET /api/v1/admin/audit/wallet`, `/wallet/export` | Referral wallet ledger, one row per `shop_credit_entries` row. Params: `from`, `to`, `shopId`, `source`, `q`, `page`, `size`. |
| `GET /api/v1/admin/audit/users`, `/users/export`, `/users/{userId}` | User accounts and their shop memberships (never passwords or tokens). List params: `q`, `role`, `shopId`, `active`, `membership` (`OWNER`, `INVITED`, `NONE`), `multiShop`, `sort`, `page`, `size`. |

### Admin audit pages (plan, user)

Read-only admin views under `/api/v1/admin/audit/**` (admin session). Dates are days, inclusive, Asia/Kolkata; the default range is 30 days and the most is 366. `page` starts at 0, `size` defaults to 25 and is at most 100. Every list has a `/export` twin that returns `text/csv` (`@HeavyRequest(HeavyKind.EXPORT)`) with the same filters, at most 5000 rows, and a formula guard: a cell starting with `=`, `+`, `-`, `@`, a tab or a carriage return is prefixed with `'` so a spreadsheet does not run it.

- Money and days-left are worked out in the API. `GET /audit/transactions` with `dateBy=paid` and no other filter returns totals (`count`, `charged`, `taxable`, `gst`, `refunded`, `net`) equal to `revenue` in Revenue MIS (`GET /admin/mis/plans`) for the same range; `GET /audit/wallet` totals use the same buckets as the MIS wallet block. Legacy rows (a `plan_transactions` row with no order) have their own totals outside that promise.
- `shopId` on Transactions or Wallet without `from` and `to` returns that shop's whole history, not the last 30 days. On Transactions this includes unpaid attempts (failed, expired, cancelled orders).
- `GET /audit/shops/{shopId}` gives one shop's subscription history (grants and refunded rows tagged), add-ons including expired ones and ones that have not started (`startsAt`), referrals and wallet balances; its orders and wallet ledger come from the Transactions and Wallet endpoints with `shopId`.
- `GET /audit/users/{userId}` lists the account's memberships across shops, plus its pending invitations and pending join requests. Password hashes, tokens and reset tokens are never returned.
- Indexes for these pages are not created by the app. The owner runs `plan-audit-indexes-20261207.py` (dry run by default, `--apply` to write; it only creates missing ones: `plan_payment_orders` `{createdAt}` and `{paidAt}`, `shop_credit_entries` `{createdAt}` and `{shopId, createdAt}`, `shop_add_ons` `{shopId}`, `plan_transactions` `{shopId}` and `{createdAt}`, `user_shop_memberships` `{shopId, relationship}`).

### Build commands

```bash
# Build everything
mvn clean install

# Build only app and its dependencies
mvn -pl app -am clean package

# Build a single module (e.g. product)
mvn -pl core/product compile

# Run tests
mvn test
```

---

## Project Structure

```
inventory-api/
├── .env.example              # Example environment variables
├── docker-compose.yml        # Docker Compose (app + image-preprocess)
├── Dockerfile                # Multi-stage build for app
├── pom.xml                   # Parent POM
│
├── app/
│   ├── pom.xml
│   └── src/main/
│       ├── java/com/inventory/app/
│       │   ├── AppApplication.java      # Main entry point
│       │   ├── config/                  # CORS, security, Mongo
│       │   └── interceptor/             # Auth interceptor
│       └── resources/
│           ├── application.properties
│           └── static/
│
├── core/
│   ├── pom.xml
│   ├── common/
│   ├── product/
│   ├── plan/
│   ├── pricing/
│   ├── user/
│   ├── documentservice/
│   ├── ocr/
│   ├── reminders/
│   ├── notifications/
│   ├── analytics/
│   └── taxation/
│
├── plugins/
│   ├── pom.xml
│   └── medical/
│
└── pluginengine/
```

### Typical per-module layout

Each core module usually follows:

```
core/<module>/
├── pom.xml
└── src/main/java/com/inventory/<module>/
    ├── domain/
    │   ├── model/           # Entities
    │   ├── repository/      # Spring Data repositories
    │   └── enums/           # Domain enums
    ├── service/             # Business logic
    ├── rest/
    │   ├── controller/      # REST controllers
    │   └── dto/             # Request/response DTOs
    ├── mapper/              # MapStruct mappers
    ├── validation/          # Validators
    └── utils/               # Module-specific utilities
```

---

## Contributing Guidelines

### Code style and conventions

1. **Java 21** – Use language features appropriately.
2. **Formatting** – Use project formatter and follow existing style (indentation, line length).
3. **Naming** – Use clear, consistent names; follow Java conventions.
4. **Dependencies** – Add new ones only when necessary; prefer existing libraries.

### Architecture

1. **Layering** – Keep REST, service, domain, and repository layers separate.
2. **Mappers** – Use MapStruct for DTO ↔ entity mapping instead of manual setters.
3. **Validators** – Use dedicated validators for input validation instead of inline logic in services.
4. **Utils** – Extract reusable logic into small static utils (e.g. `CheckoutUtils`) rather than large service methods.
5. **Dependencies** – Core modules should not depend on `app`; `app` aggregates core modules.

### Service layer

- Keep services focused and avoid deep nesting.
- Use mappers for object construction; avoid manual `new` + setters where a mapper exists.
- Validate inputs via validators before processing.
- Avoid business logic in controllers.

### Testing

- Add unit tests for non-trivial logic.
- Add integration tests for important flows where appropriate.
- Run `mvn test` before pushing.

### Pull requests

1. Create a feature branch from `main` (or default branch).
2. Make focused commits with clear messages.
3. Ensure build and tests pass locally.
4. Update docs if behavior or setup changes.
5. Request review from maintainers.
6. Resolve feedback before merge.

### Branch naming

- `feature/<short-description>` – New features
- `fix/<short-description>` – Bug fixes
- `refactor/<short-description>` – Refactoring
- `docs/<short-description>` – Documentation only

### Commit messages

Use clear, imperative-style messages, for example:

```
Add PurchaseMapper.toPurchaseListResponse for paginated responses
Fix inventory billing mode validation in checkout
Refactor CheckoutService to use CheckoutUtils
```

---

## License

See the project license file for details.
