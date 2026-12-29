# EcommerceHub: Enterprise Multi-Vendor Platform

![JaCoCo Coverage](https://img.shields.io/badge/coverage-JaCoCo%20report-blue)
![CI](https://github.com/FILIPIOAN10/e-commerce-app/actions/workflows/ci.yml/badge.svg)

A full-stack, multi-vendor e-commerce marketplace with separate portals for **admin**, **seller**, and **customer** users. Built with **Spring Boot** and **React**, it covers product catalog, order management, payments, AI-powered search, recommendations, and real-time inventory.

The stack is containerized with **Docker Compose** and uses **PostgreSQL + pgvector**, **Redis**, and **HashiCorp Vault** for data, caching, and secrets.

## What it does

- **Multi-role marketplace** — admin, seller, and customer portals with role-based access control.
- **Product & inventory** — product management, categories, low-stock alerts, image galleries, and recently viewed tracking.
- **Cart & checkout** — stackable coupons, shipping cost estimation, guest checkout, cart save-for-later, and Stripe payments.
- **AI search & recommendations** — natural language product search and "Recommended for You" / "Similar Products" powered by OpenAI embeddings and pgvector.
- **Security** — JWT authentication, OAuth2 (GitHub, Google), TOTP 2FA with purpose-scoped challenge tokens, CSRF protection, and Vault-backed secrets.
- **Observability & scale** — Redis caching, rate limiting, audit logging, Flyway migrations, and JaCoCo test coverage.

## Tech Stack

### Backend
- Java 21, Spring Boot 4.1.0, Spring Security, Spring AI 2.0.0, Spring Cloud 2025.1.2
- PostgreSQL 16 + pgvector, Spring Data JPA / Hibernate, Flyway
- Redis 7.4 (caching, rate limiting, recently viewed)
- HashiCorp Vault (secrets)
- JWT, OAuth2 (GitHub + Google), TOTP 2FA
- Stripe SDK, SpringDoc OpenAPI

### Frontend
- React, Redux, React Router
- Vite, Tailwind CSS, Material UI
- React.lazy + Suspense (code-splitting)

### Infrastructure
- Docker Compose
- PostgreSQL 16 + pgvector extension
- Redis 7.4 Alpine
- HashiCorp Vault
- Maven Eclipse Temurin 21

## Key Features

### Catalog & Discovery

| Feature | Description |
|---|---|
| Product Management | Full CRUD with pagination, sorting, and `@Version` optimistic locking; admin sees all, sellers see their own |
| Category Management | Admin CRUD with category → products browsing |
| Product Image Gallery | Multiple images per product with carousel, thumbnails, and signed image URLs |
| Faceted Search | `/public/products/search/faceted` with computed facet dimensions and filter composition |
| Keyword Search & Autocomplete | Cached SQL keyword search plus a type-ahead autocomplete endpoint |
| Semantic Search | OpenAI embeddings + pgvector (HNSW, cosine) with a NoOp fallback so the app runs with AI disabled |
| Search Reindex | Admin-triggered re-embedding of the product catalogue |
| AI Recommendations | "Recommended for You" and "Similar Products" via vector similarity |
| Frequently Bought Together | Co-purchase suggestions on the product detail page |
| Featured Products | Curated homepage product rail |
| Recently Viewed | Per-user product tracking in Redis |
| Product Q&A | Customer questions with seller/admin answers, public read |
| Reviews & Ratings | Per-product reviews with pagination, helpful/unhelpful votes, and denormalised rating aggregates |
| Wishlist | Per-user wishlist with add/remove/list |
| Product Compare | Client-side side-by-side comparison page |
| Product Bundles | Admin-managed bundles, public browse, add-bundle-to-cart |
| Bulk Product Import | Admin file import for catalogue seeding |

### Cart & Checkout

| Feature | Description |
|---|---|
| Shopping Cart | Add/update/remove with one cart per user enforced at the DB level |
| Save for Later | Move items out of the cart and back without losing them |
| Guest Checkout | Full purchase flow with no account required |
| Abandoned Cart Recovery | Advisory-locked sweep that sends staged reminders through the outbox with a tokenised recovery link |
| Coupon System | Admin-managed discount coupons with expiry, usage limits, and checkout validation |
| Promo Campaigns | Scheduled campaigns that apply and revert product pricing idempotently |
| Pricing Pipeline | Ordered rules — coupon discount → shipping → VAT — over a shared BigDecimal breakdown |
| VAT / Tax | Per-country rates with configurable default, taxable-shipping toggle, and a global off switch |
| Order Preview | Price breakdown (subtotal + shipping + VAT) before payment |
| Shipping Estimation | Per-address shipping cost lookup |
| Stock Reservation | Redis-held checkout reservation with a TTL so carts cannot oversell |
| Address Book | Full CRUD for user addresses with ownership checks |
| Geo City Lookup | Backend-served city index so the address form no longer ships a 7.9 MB dataset to the browser |

### Payments, Orders & Money

| Feature | Description |
|---|---|
| Stripe Payments | PaymentIntent flow with order creation and inventory consumption; an order counts as paid only when Stripe confirms it |
| Pluggable Payment Gateways | `PaymentGateway` + registry so a provider is a new bean, not an if/else branch |
| Stripe Webhooks | Single signature-verified endpoint deduped on event id, dispatching to typed handlers |
| Idempotency Keys | `Idempotency-Key` header makes state-changing requests replay-safe under a unique DB claim |
| Order Lifecycle | Status transitions for admin and seller, customer-facing tracking, and customer cancel |
| Invoice Generation | OpenPDF invoices backed by a gapless invoice-number sequence |
| Order Export | Admin CSV and PDF exports of the order book |
| Returns (RMA) | Customer return requests with admin approve/reject/refund and courier tracking |
| Automated Refunds | Stripe refunds for returns and cancelled orders, driven through the outbox with a refund status machine |
| Disputes & Chargebacks | `charge.dispute.*` webhooks create dispute records; admins upload evidence into a non-web-served directory with deadline alerts |
| Subscriptions | Public plans, Stripe checkout, my-subscriptions, cancel, and admin plan CRUD |
| Subscription Lifecycle | Handlers for checkout completed, invoice paid/failed, subscription updated/deleted, with renewal sweep |
| Multi-Currency | Frankfurter/ECB rate provider with fixed-rate fallback, cached rates, presentation-only conversion over a USD base |
| Money Precision | BigDecimal end to end — no money field or column is a float |

### Inventory

| Feature | Description |
|---|---|
| Stock Movement Ledger | Every quantity change appends an append-only movement row with a reason code |
| Stock Reconciliation | Hourly sweep flagging any product whose movements no longer sum to its quantity |
| Low Stock Alerts | Threshold monitoring with admin/seller notifications, counts, and summary |
| Admin Stock Views | Per-product movement history and a discrepancy report |

### Authentication & Security

| Feature | Description |
|---|---|
| Multi-role RBAC | Admin, Seller, Customer portals with route and API authorization |
| JWT Auth | Access tokens in HttpOnly cookies, stateless Spring Security |
| Refresh Token Rotation | Redis-backed refresh sessions with rotation on every use |
| Device / Session Management | List active devices and revoke one or all sessions |
| OAuth2 Login | GitHub and Google login with auto user provisioning |
| 2FA / TOTP | Time-based one-time passwords with purpose-scoped JWT challenge tokens and QR enrolment |
| Email Verification | Signup verification link with resend |
| Password Reset | Forgot-password and tokenised reset flow |
| Login Lockout | Failed-attempt lockout with a self-service unlock request and admin unlock |
| Rate Limiting | Redis fixed-window limiting across ~16 per-endpoint rules keyed by IP or user, failing open |
| CSRF Protection | CookieCsrfTokenRepository for SPA state-changing operations |
| CORS Allow-list | Configurable origin list shared with the WebSocket handshake |
| Vault Integration | Centralized secrets management — zero secrets in version control, fail-fast if unset |
| Audit Logging | Admin audit log plus per-user activity tracking, both queryable in the admin UI |
| GDPR Export | Art. 15 async ZIP export delivered as a single-use expiring link, purged on TTL |
| GDPR Erasure | Art. 17 two-step deletion — password plus emailed confirmation — anonymising what must be kept |

### Async & Messaging

| Feature | Description |
|---|---|
| Transactional Outbox | Events written in the business transaction, drained with `FOR UPDATE SKIP LOCKED`, exponential backoff, and dead-lettering |
| Outbox Handlers | Eleven handlers: order confirmation, order status, cart abandonment, GDPR export, refund, payment without order, dispute opened/closed, subscription ended, subscription payment failed, support chat erasure |
| Domain Events | Order-lifecycle listeners for email, invoice, notification, and activity log on a bounded executor |
| Transactional Email | Seven HTML templates covering verification, reset, orders, cart recovery, and GDPR |
| Real-time Notifications | STOMP/WebSocket authenticated at the handshake from the auth cookie, with per-user push |
| Notification Bell | Unread count, notification list, and mark-all-read in the SPA |
| Scheduled Jobs | Six schedulers: outbox dispatcher, abandoned-cart sweep, promo sweep, stock reconciliation, subscription renewal, GDPR purge |

### Admin & Analytics

| Feature | Description |
|---|---|
| Admin Dashboard | Sales over time, top products, order-status split, and revenue by category |
| Admin Console | Fourteen managed areas: dashboard, products, bundles, subscriptions, sellers, orders, returns, categories, coupons, low stock, activity logs, import, campaigns, users |
| Seller Portal | Seller-scoped products, orders, and low-stock views |
| User Management | List users, change roles, delete accounts, unlock locked accounts |
| GraphQL Admin API | Read-side queries for products, categories, orders, users, coupons, campaigns, and returns alongside REST |
| Contact Form | Public contact endpoint with rate limiting |

### Frontend Platform

| Feature | Description |
|---|---|
| Localised Routing | Language in the URL (`/:lang/...`) as the single source of truth, with a language switcher |
| i18n | Three locales (English, French, Romanian) via react-i18next |
| SEO Meta | hreflang, canonical, and og:locale per language route |
| Dark Mode & Theming | Tailwind v4 and MUI driven by one shared token set and one toggle |
| Code Splitting | React.lazy + Suspense for route-level lazy loading |
| UI State Kit | Skeletons, empty states, error boundary, spinners, status badges, trust badges, breadcrumbs |
| Admin Data Grids | MUI X DataGrid tables with server-side pagination and row actions |
| Accessible Forms | react-hook-form fields with announced validation errors |
| Redux State | Nineteen reducers with an axios client carrying auth and CSRF interceptors |

### Platform & Operations

| Feature | Description |
|---|---|
| Flyway Migrations | 35 versioned migrations with `ddl-auto=validate` drift detection |
| Redis Caching | Nine named caches with per-cache TTLs and transaction-aware eviction |
| Observability | Actuator + Micrometer/Prometheus metrics, Grafana dashboard, alert rules emailed through Alertmanager, JSON logging |
| Docker Compose | Local stack: Postgres+pgvector, Redis, Vault, vault-init, backend, frontend, Prometheus, Grafana, and Alertmanager with the `monitoring` profile |
| Integration Testing | 114 backend test classes on Testcontainers Postgres + Redis, with RestAssured and OpenAPI request validation |
| Frontend & E2E Testing | Vitest component suites, eight Playwright specs, and a Selenium page-object suite |
| CI/CD | Five GitHub Actions workflows — CI, CodeQL, GHCR build-push, deploy, Selenium — plus gitleaks and Dependabot |
| Coverage Gate | JaCoCo enforcing ≥60% line coverage on the service layer at `verify`; Vitest refusing a drop below 49% of the lines of the whole frontend |
| API Documentation | SpringDoc OpenAPI with Swagger UI and a Postman collection |


## Engineering decisions
1. Authentication & Security (JWT, OAuth2, CSRF)
What to test: Login, registration, token refresh, and CSRF protection on state-changing routes.

Prerequisites: Running frontend (:5173) and backend, test user created.

Steps:

Go to /login and submit valid credentials. Verify you receive the HttpOnly auth cookie and redirect to the correct base language route (e.g., /en/products).

Test a state-changing endpoint like /api/auth/signout without a valid session/token. Verify it is rejected (CSRF active).

Sign in, click "Sign out", and verify cookies/session are properly cleared.

Expected Result: Secure authentication flow; unprotected routes reject unauthorized access; sign-out cleanly drops the session.

2. Multi-Currency Selector
What to test: Switching currencies on the frontend and verifying correct presentation conversion.

Prerequisites: App running, products available in the catalogue.

Steps:

Open the homepage/product list (/en/products).

Use the currency picker (header/settings) to switch from USD to EUR (or JPY).

Observe product prices updating instantly on the UI.

Expected Result: Prices convert based on the cached exchange rates (fetched from ECB/config) while the base settlement in the backend remains in USD.


3. Cart & Checkout (Stock Locking & Money Precision)
What to test: Adding items, Redis stock reservation, exact BigDecimal calculation (including VAT & Shipping).

Prerequisites: Logged-in user, active product with stock.

Steps:

Add an item to the cart. Verify Redis holds a temporary stock reservation.

Proceed to checkout, enter a shipping address, and review the price breakdown (Subtotal + Shipping + VAT).

Complete payment via Stripe.

Expected Result: Order is placed, stock is permanently consumed in Postgres via the stock movement service, exact cent precision is maintained, and an outbox event triggers the confirmation email.

4. Stripe Subscriptions & Webhooks
What to test: Subscription lifecycle management via unified Stripe webhooks.

Prerequisites: Stripe CLI configured for webhook forwarding to /api/public/webhooks/stripe.

Steps:

Trigger a test subscription checkout.

Simulate Stripe events via CLI (e.g., stripe trigger customer.subscription.created, invoice.payment_failed).

Expected Result: The single deduped webhook endpoint processes the event, updates the subscription state via SubscriptionLifecycleService, and triggers outbox notifications for failures/cancellations.

5. Chargebacks & Disputes (New Feature - V33)
What to test: Handling Stripe dispute events, evidence uploads, and dispute state machines.

Prerequisites: Admin privileges, existing order in the system.

Steps:

Simulate a charge.dispute.created webhook event from Stripe.

Log in as an admin, navigate to the disputes panel, and upload a supporting evidence file.

Verify the file goes through FileService into the secure, non-web-served directory (app.disputes.evidence-dir).

Expected Result: Dispute record is created in NEEDS_RESPONSE status, outbox fires the deadline alert, and evidence files are securely stored without public web access.

6. Admin Actions & Sweeps (Async Outbox & Background Jobs)
What to test: Outbox dispatcher processing and campaign/stock sweeps.

Prerequisites: Background schedulers active (or triggered via test profiles).

Steps:

Trigger actions that generate outbox events (e.g., order creation or refund).

Observe the outbox poller claim rows with FOR UPDATE SKIP LOCKED, then run each handler with exponential backoff on failure.

Watch a row through one delivery: it goes PENDING → IN_PROGRESS (claimed) → DONE, and the claim commits before the handler starts — a `SELECT status FROM outbox_event` from psql reads IN_PROGRESS while the handler is still working.

Expected Result: Background tasks run safely without overlapping, and emails/invoices are processed reliably.

7. Outbound Email (SMTP Timeouts)
What to test: That a mail server which stops responding fails the send instead of hanging it.

Prerequisites: A way to black-hole SMTP — a firewall DROP rule to port 587, or point `spring.mail.host` at an address that accepts connections and never replies.

Steps:

Trigger any email (register an account, or place an order).

Watch the outbox row and the backend log.

Expected Result: The send gives up after `mail.smtp.timeout` (10s by default) rather than blocking forever. The outbox records the failure, backs the event off, and retries it later; the dispatcher keeps draining everything else in the queue.

Why it matters: all three JavaMail timeouts default to infinite. A server that accepts the TCP connection and then stops answering — a partial outage, a firewall that black-holes rather than rejects, a throttled sender — parks the calling thread permanently, with no exception and no log line, because the call never returns. Mail is sent from the outbox dispatcher, so a single stalled send would stop the queue that also carries refunds and GDPR exports, and only a restart would clear it. The defaults here are 5s connect and 10s read/write, overridable with `MAIL_SMTP_CONNECT_TIMEOUT_MS`, `MAIL_SMTP_READ_TIMEOUT_MS` and `MAIL_SMTP_WRITE_TIMEOUT_MS`. Connect is the tightest of the three: a TCP handshake either happens quickly or is not going to, while delivering the message legitimately takes longer. `SmtpTimeoutConfigurationTest` asserts them off the `JavaMailSender` bean rather than out of the environment — a misspelled key would still be present as a property and still be silently ignored by JavaMail.
Why the claim is a lease, not a lock: handlers do slow external work — a Stripe refund, an SMTP send, building a GDPR archive — and `processBatch()` used to be `@Transactional`, so all of it ran inside the transaction that claimed the batch. That transaction held a pooled connection and the claimed rows' locks throughout. Stripe's client defaults to an 80s read timeout, so one latency spike against a batch of 20 could park one of `DB_POOL_MAX` connections for close to half an hour while the storefront's own checkouts timed out on `hikari.connection-timeout` — the same failure `StripeServiceImpl` documents for the request path. The dispatcher now opens only short transactions (claim, then record each outcome) and runs handlers with none. What keeps a second dispatcher off a row while its handler runs is the lease written at claim time (`app.outbox.lease-seconds`, default 300); once it expires the row is claimable again, which is how an event survives a process that died mid-handler without needing a reaper job. The attempt is counted at claim rather than on failure, so an event that takes the process down still exhausts its budget and dead-letters. Handlers must be idempotent — at-least-once delivery already required that.

8. Checkout Address Form (City Lookup)
What to test: That the country → state → city dropdowns still cascade, and that opening the form no longer downloads a multi-megabyte dataset.

Prerequisites: App running, signed-in user with something in the cart.

Steps:

Open devtools on the Network tab, then go to /en/checkout and open the address form.

Pick a country, then a state, and watch the requests.

Expected Result: Two lazy chunks load (country ~96 KB, state ~555 KB), and picking a state fires GET /api/public/geo/cities?country=RO&state=CJ returning a few KB of names. The city dropdown populates from that response. No chunk over 1 MB is fetched. A second visit re-uses the cached city response for a day.

Why it matters: the form used to resolve cities in the browser from the country-state-city package, whose city.json is 7.9 MB — 92% of an 8.7 MB chunk (2.3 MB gzipped) downloaded the moment the address form opened, which is the single highest-value moment in the app and often the worst connection. Countries and states together are only 635 KB, so they stay client-side for instant dropdowns; only the cities moved to the backend. The package's barrel re-exports City, so importing it drags city.json in even when City is never called — hence the deep imports of `country-state-city/lib/country` and `/lib/state` in AddAddressForm. The backend reads a reshaped copy of the dataset (grouped by country-state, names only: 7.7 MB → 2.0 MB) that is parsed on first request rather than at startup; regenerate it with `python scripts/generate-city-index.py` after upgrading the npm package. If the lookup is unreachable the city list stays empty and the address can still be saved — a dropdown that never populates must not become a checkout the customer cannot complete.

9. AI Customer Support (SupportPilot + DocuAsk)
What to test: A signed-in customer asks the support chat about an order and a policy, asks for a refund, and an admin approves it.

Prerequisites: `docker compose -f docker-compose.yml -f docker-compose.support.yml up -d --build` with the four support keys set in `.env`; an order of `user1` moved to Delivered by an admin. With `SUPPORT_LLM_PROVIDER=fake` use a 4–6 digit order number.

Steps:

Sign in as user1, open the chat bubble, ask "Where is my order 1042?" and "How much does shipping cost?".

Ask "I want a refund for order 1042, it arrived broken". The input locks while a colleague decides.

As admin open AI Refunds, read the transcript and approve.

Expected Result: The order answer comes from the real order; the policy answer cites `support/policies/shipping.md`. After approval the customer's chat unlocks with the agent's answer, Returns shows the return APPROVED with an AI badge, and the order is Returned. No money moves until the return is marked refunded, exactly as for a customer-filed return.

Why it matters: the agent and the RAG service are separate Python services (`roadmaps/ai-engineer/supportpilot`, `.../docuask`), and the shop is their gateway and system of record. The browser only calls `/api/support/**`, so no service key reaches it and the customer id SupportPilot sees (`u-<userId>`, never the email) is set by the shop. SupportPilot calls back into `/internal/support/**`, a separate filter chain authenticated by its own key and not proxied by nginx; its refund call becomes `ReturnService.requestReturn` + `approveReturn`, idempotent on the agent's key, with ownership, Delivered and the 30-day window (`orders.delivered_at`, V37) re-checked by the shop. The LangGraph interrupt is the one human gate, transcripts stay in SupportPilot's MongoDB, and GDPR erasure reaches them through the outbox. Full walkthrough: `docs/supportpilot-integration/GUIDE.md`.

10. Stripe Webhook Reachability & Settlement Currency
What to test: That Stripe's webhook gets past the security chain, and that a payment can only settle in the shop's own currency.

Prerequisites: Backend running; for the payment half, the Stripe CLI (`stripe listen --forward-to localhost:8080/api/public/webhooks/stripe`) and a signed-in user with something in the cart.

Steps:

Run `curl -i -X POST localhost:8080/api/public/webhooks/stripe -H "Stripe-Signature: t=1,v1=x" -d "{}"` with no cookie and no CSRF token.

Pay for an order with a test card while `stripe listen` is forwarding, and watch its output.

Expected Result: The curl gets 400 "Invalid Stripe webhook signature" (our check), never 403 (the CsrfFilter). `stripe listen` shows 200s for `payment_intent.succeeded`. The PaymentIntent in the Stripe dashboard is in USD whatever currency the storefront displays.

Why it matters: two independent holes on the payment path. First, the webhook's CSRF exemption was dropped by a merge, so Stripe's cookie-less POST got a 403 before reaching the controller and every payment, refund, subscription and dispute event was refused; the service tests were Mockito-only and never went through the filter chain, so nothing caught it. `StripeWebhookCsrfTest` now posts exactly what Stripe sends, through the real chain, and also checks that the exemption is the one exact path and no wider. Second, the PaymentIntent took its currency from the request body while its amount is computed server-side in USD cents, and verification compared status and amount only — so 8900 JPY (about $60) passed as $89.00. The currency is now pinned to `StripeService.SETTLEMENT_CURRENCY` when the intent is created and checked again in `StripePaymentGateway.verify`, because the intent id at checkout comes from the client and could name an intent created some other way; the request DTO no longer has a currency field at all. The display currency (V32) is unaffected: it is still frozen onto the order for invoices, it is just never what Stripe charges in. What the events do once they arrive is section 13.

11. Two-Factor Login (Throttling the Second Factor)
What to test: That a wrong TOTP code is counted, that the account's 2FA step locks after five of them, and that the lock is not escapable by asking for a new challenge token.

Prerequisites: App running, a user with 2FA enabled (Profile → enable 2FA and pair an authenticator), Redis up.

Steps:

Sign in with the correct password. You are handed a challenge, not a session.

Submit a wrong six-digit code five times. Watch the message count down, then answer 429 with `{"locked": true}`.

Sign in again with the correct password to mint a fresh challenge token, and submit another wrong code.

Wait for the window to pass (or `DEL 2fa_attempts:<username>` in Redis) and submit the correct code.

Expected Result: The first four wrong codes answer 401 with the number of attempts remaining. The fifth locks the account's second factor for fifteen minutes. The fresh token from step 3 is refused with the same 429 — a new token does not buy new attempts. After the window, the correct code completes the login and the counter resets.

Why it matters: the second factor was the least protected step in the login, not the most. `RateLimitFilter` throttles only paths that match a rule in `RateLimitConfig` — `findRule()` is an allowlist, and an unmatched path passes straight through — and `POST /api/auth/public/verify-2fa-login` had no rule. Nothing else was counting either: reaching the challenge means the password already succeeded, and `AuthServiceImpl` calls `resetAttempts()` on success, so the password lockout had just been cleared. What remained between a stolen password and the account was a six-digit number with unlimited guesses, bounded only by the challenge token's five-minute life — and signing in again mints another, so the space was exhaustible in about an hour. Two layers now: rate limit rules cap `verify-2fa-login` per IP and `verify-2fa` per user, and `TwoFactorAttemptService` locks the account after five wrong codes. The counter is keyed on the username, not on the token, because a token is free — a lock keyed on one is escaped by asking for the next; the username is the part an attacker cannot vary. A rejected token is deliberately *not* counted, or anyone could lock any account out of its second factor by posting garbage without knowing the password, and a rejected token answers with the same "Invalid 2FA code" as a rejected code, since telling them apart tells an attacker whether a challenge is still live. `AccountLockedException` reaches the global handler as 429 rather than being flattened into the 401 of a merely wrong code, which is why `TwoFactorController` catches the two credential exceptions by name instead of `RuntimeException`.

12. Subscription Lookups (Indexing the Stripe Ids)
What to test: That the columns `user_subscriptions` is searched by are indexed, and that two rows cannot claim the same Stripe subscription.

Prerequisites: Migrations applied through V38.

Steps:

`\d user_subscriptions` in psql, and read the index list.

`EXPLAIN SELECT * FROM user_subscriptions WHERE stripe_subscription_id = 'sub_x';` — confirm an Index Scan rather than a Seq Scan.

Try inserting two rows with the same `stripe_subscription_id`.

Expected Result: Four indexes: the primary key, `idx_user_subscriptions_plan`, the two partial uniques on the Stripe ids, and the composite on `(email, created_at DESC)`. The duplicate insert is rejected by `uk_user_subscriptions_stripe_id`.

Why it matters: V8 created this table with no index of its own and V28 added only the `plan_id` foreign key, so all three of its real access paths were sequential scans — `findByStripeSubscriptionId` on every recurring webhook, `findByStripeCheckoutSessionId` on every new subscription, and `findByEmailOrderByCreatedAtDesc` on the account page and in the GDPR export. `ForeignKeyIndexTest` could not catch it because none of the three is a foreign key. The table only grows, since cancelled subscriptions are kept as history, so the scan gets slower for the life of the install on the one path with a deadline attached: Stripe gives a webhook 20 seconds, then redelivers it into the same handler. Both Stripe ids are UNIQUE rather than plain, because the repository returns `Optional` for each — a second row would not be a duplicate to live with, it would throw `IncorrectResultSizeDataAccessException` inside a webhook handler — and because `refunds` and `disputes`, the later Stripe-backed tables, already carry exactly that constraint. They are partial (`WHERE ... IS NOT NULL`) so the abandoned checkouts that never reached Stripe neither collide with each other nor sit in the index — which on a real install is most of the rows. If either index fails to build, the database holds rows that disagree about which subscription is which, and Postgres names the duplicated value in the error; V38 does not clamp them automatically, because choosing which subscription row survives is a billing decision.

13. Payment Integrity (Paid Means Paid)
What to test: That an order is only recorded as paid when Stripe confirms it, that cancelling a paid order sends the money back, and that every Stripe event is applied once.

Prerequisites: Backend running with migrations through V39, `stripe listen --forward-to localhost:8080/api/public/webhooks/stripe`, a signed-in user.

Steps:

POST a guest order with `"paymentMethod": "Stripe", "pgStatus": "succeeded"` and no `pgPaymentId`.

Pay for an order with a test card, then cancel it with `PUT /api/orders/{id}/cancel` while it is still Placed.

Refund part of another order's payment from the Stripe dashboard, then resend the same event with `stripe events resend`.

Expected Result: The forged order gets 400. The cancelled order has one row in `refunds` for the full amount, the outbox sends it to Stripe, and the order ends as Refunded. The partial refund leaves its order where it was, with the payment at `partially_refunded`; the resent event answers 200 and changes nothing.

Why it matters: verification used to be skipped whenever there was nothing to verify — no payment id, or a gateway nobody recognised — and the payment row then copied `pgStatus` from the request, so a guest could type "succeeded" and get the goods. Now there are two ways through and no third: a gateway confirms the payment, or the method is on a short list the shop collects itself, and is recorded as `pending`. What a client says about its own payment is ignored. Cancelling only changed the status, so the shop kept the money; and it was allowed for shipped orders, putting goods back on the shelf that were in a van. The refund is now queued in the cancelling transaction itself, for whatever Stripe still holds (V39 keeps the running total, since a dashboard refund leaves no other trace here), and a customer can cancel until the parcel leaves. The webhook had the classic rollback-only trap: catching an exception from a joined `@Transactional` call does not save the outer transaction, so a duplicate event or a move the state machine refuses was caught, logged as harmless, and then failed at commit with a 500 that Stripe retried for days, losing the payment status along the way. Duplicates are now claimed with `ON CONFLICT DO NOTHING` and the state machine is asked before the order is moved. Two events used to vanish instead: one sent under a different Stripe API version (every SDK upgrade) was answered 200 and dropped, and a payment whose browser tab closed before the order was placed left only a log line; the first is now read, or fails loudly, and the second alerts the admins after thirty minutes. It alerts rather than refunds because the customer may well prefer the order. Because cancelling now moves money, the seller endpoint checks ownership too, which it never did: a seller's role was enough to move any order in the shop. A seller can move an order made up only of their own products; one shared with other sellers is left to an admin, since an order has a single status and a single payment. Trade-off: a full dashboard refund on an order already shipped is recorded on the payment only, since no order status is true of a parcel that is paid back and still travelling. `PaymentIntegrityFlowTest` runs all of this against Postgres through the real security chain; the older Mockito tests were green throughout, because a mocked repository has no transaction to poison.

14. Account Security (Whoever Is Inside Has to Be the Owner)
What to test: That a new password signs everyone else out, that 2FA cannot be removed without the authenticator, and that a social login never opens an account its owner did not set up.

Prerequisites: App running, a user with 2FA enabled, Google or GitHub login configured, two browsers.

Steps:

Sign in from both browsers. In one of them reset the password through "Forgot password", then reload the profile in the other.

In Profile, turn 2FA off with a wrong code, then with the right one.

Register an account with a Google address, do not open the verification email, then use "Login with Google" with that address. Sign out and try the password from the registration.

Turn 2FA on and log in with Google again.

Expected Result: The second browser is signed out at once. The wrong code is refused and counted, five of them lock the step for fifteen minutes. Google opens the account and the registration password no longer works. With 2FA on, Google leads to the code screen, not into the shop.

Why it matters: a reset used to change the password and nothing else, so an intruder's refresh token kept working for a week. Every refresh token now goes, and since an access token is never looked up, a per-user cutoff in Redis refuses those issued before the reset. Changing the password does the same and gives the current device a new session. Turning 2FA off, or enrolling a second authenticator over the first, took only an open session, which is the very thing 2FA exists to distrust; both now need the current code, on the same attempt counter as sign-in. A 2FA login also never sent its refresh cookie, so those users were signed out after fifteen minutes. Social login was the widest gap: it marked any account with a matching address as verified, so someone could register a stranger's address, wait for them to arrive with Google, and then sign in with the password they had chosen. Now an account nobody proved loses every credential before its owner is let in. Changing the email in the profile makes it unproven again, or the same trick works from there. Accounts are matched on provider and id together, on an address only when the provider has verified it, and never on `<login>@github.com`, which handed an account to whoever took over a GitHub name its owner gave up. Trade-offs: someone who registered, never confirmed and later uses Google has to set a password again; and a lost authenticator can no longer be removed from a browser that is still signed in, as there are no recovery codes yet. `AccountSecurityTest` covers all of this through the real security chain.

15. The Production Edge (One Address Between the Browser and the Shop)
What to test: That the production stack serves the shop over HTTPS on one address, that every visitor has their own rate limit, and that uploads outlive a deploy.

Prerequisites: `docker-compose.prod.yml` running on a host with a public name, `.env` filled in from `.env.example` (see `docs/deployment.md`).

Steps:

Open `http://<domain>`, then sign in and look at the network tab.

Send six wrong sign-ins within a minute from one connection, adding an invented `X-Forwarded-For` header to the last one. Then try from another connection.

Press "Login with Google".

Upload a product image, run `docker compose -f docker-compose.prod.yml up -d --force-recreate backend`, and open the image again.

Expected Result: The browser is moved to HTTPS with a valid certificate, and requests go to `/api/...`. The sixth sign-in gets a 429 whatever the header says, and the other connection is not affected. Google is given `https://<domain>/login/oauth2/code/google`. The image is still there.

Why it matters: the backend only ever saw nginx's address, so the five-a-minute sign-in limit was shared by the whole shop and one person could lock everybody out. The obvious fix, reading the first entry of `X-Forwarded-For`, trades that for no limit at all, because the visitor writes that entry. Tomcat now reads the header from the right and stops at the first address that is not a private one, which is the one nginx saw; the same setting makes the Google redirect address `https`. Four things were wrong only in the production build, so no test saw them: the API address came out as `/api/api`, social login was answered with the shop's own index page, the Stripe key was never passed to the build so the card form could not appear, and uploaded files lived inside the container that each deploy replaces. The image build now stops when the Stripe key is missing. nginx gets and renews its own Let's Encrypt certificate; with `EDGE_MODE=plain` it leaves HTTPS to whatever stands in front. Trade-off: a proxy that connects from a public address has to be listed by hand, or its visitors share one limit again. `RateLimitClientAddressTest` reads the setting from the production profile itself.

16. An Honest Checkout (What the Customer Sees Is What Happened)
What to test: That the amount on the Pay button is the amount charged, that the confirmation page only confirms orders that exist, and that someone without an account sees the full total and can follow the order.

Prerequisites: App running with Stripe test keys, a signed-in customer, a coupon, a private window for the guest.

Steps:

Apply the coupon, choose Stripe and look at the button. Go back, remove the coupon and return to the payment.

Pay with a test card, then reload the confirmation page.

Open `/en/checkout/order-confirm?payment_intent=pi_1&redirect_status=failed`.

In the private window, order something from `/en/guest-checkout`, changing the country on the way. Then open `/en/track-order` and search for the order, once with another email.

Expected Result: The button follows the coupon and matches the charge in the Stripe dashboard. The order is confirmed with its number and total, and the reload shows the same order. The third page says that the payment failed. The guest sees shipping and VAT before ordering and lands on the order; with another email it is not found.

Why it matters: the button showed the cart total while Stripe charged the total with discount, shipping and VAT. The confirmation page said "Payment Successful" whatever had happened, even for a refused card, and that hid a worse fault. Returning from Stripe loads the page again, the coupon was only in memory, so the order arrived without it, no longer matched the payment and was refused: the customer had paid, had no order, and read that all was well. The coupons and the address now cross in `localStorage`, tied to the payment, and the page has a different answer for a registered order, a refused card, a payment still in progress and a payment without an order; in the last case it asks the customer not to pay again and gives the payment reference. A new payment is opened on every visit to the step, because the old one kept its old amount. Reloading the checkout emptied the cart on screen, and the summary asked for prices without end; checkout now hands the server the cart first and prices it once. Guests get their total from the server through the same pricing code as the order, and look an order up by number and email; every miss gets the same answer, so the endpoint does not reveal which orders exist. An order or an address sent with the id of somebody else's address used to overwrite it; ids in those requests are now ignored. Trade-offs: leaving the payment step and returning leaves an unpaid payment behind in Stripe, where it is never charged; and an order placed from an account cannot be tracked without signing in. `GuestOrderFlowTest`, `StripePayment.test.jsx`, `PaymentConfirmation.test.jsx`, `GuestOrder.test.jsx` and `Checkout.test.jsx` cover this, and `stripeCheckout.spec.js` makes the whole trip in a browser with a stand-in for Stripe.

17. Alerts That Arrive (Monitoring With Somebody at the Other End)
What to test: That a fault in production sends an email, and that every rule can fire at all.

Prerequisites: The production stack with `METRICS_SCRAPE_PASSWORD`, `ALERT_EMAIL_TO` and `COMPOSE_PROFILES=monitoring` in `.env` (see `docs/deployment.md`).

Steps:

Stop the backend with `docker compose -f docker-compose.prod.yml stop backend`, wait three minutes, start it again.

Send a test alert with `docker compose -f docker-compose.prod.yml exec alertmanager amtool alert add TestAlert --alertmanager.url=http://localhost:9093`.

Run `docker run --rm -v "$PWD/monitoring:/m:ro" --entrypoint promtool prom/prometheus:v3.1.0 test rules /m/alert-rules.test.yml`.

Expected Result: An email "ALERT: BackendDown", then "OK again". An email "ALERT: TestAlert" within a minute. The rule examples pass.

Why it matters: the rules existed, and nobody would ever have heard of them. Prometheus had no Alertmanager to pass an alert to, production had no Prometheus, and two of the five rules asked for metrics the backend did not produce: failed sign-ins were not counted, and response times had no histogram to take a percentile from. A rule on a metric that does not exist is not an error in Prometheus, it is silence. `AlertRulesTest` therefore reads the rules file, takes the metric names out of it and looks for each on the real `/actuator/prometheus` page, and the examples in `alert-rules.test.yml` check the arithmetic; CI runs both. Attempts against a locked account count as failed sign-ins too, or an attack would go quiet as soon as the lock worked; the rule is about guessing from several addresses at once, since a single one is already held to five tries a minute. Two new rules watch the outbox, where a confirmation email that failed for good used to stay unnoticed. The frontend had the same kind of false comfort: its coverage was measured only over the files some test had loaded. Counted over all of them it was 23%; it is now 50%, with a floor in CI. The new tests go through the real API client, with only the network replaced (`fakeServer.js`), and found faults on the way: a saved address opened without its country and city; a country without regions could not be used at all; a refused address, or a refused seller, closed the form and lost what was typed; a category the server refused to delete vanished from the list; and a failed image upload left its button blocked. The browser tests, repeated, gave one more: the price asked for as the checkout opens could arrive after a coupon was applied, and quietly took it off, so the customer paid in full; an answer that is no longer the latest is now ignored. Trade-off: Prometheus runs on the server it watches, so it cannot report that the whole server is down; that takes a check from outside.

## Getting Started
 
### Prerequisites
- Docker & Docker Compose
- Node.js 18+ (for frontend)
 
### Backend & Infrastructure
```bash
# Clone the repository
git clone https://github.com/FILIPIOAN10/e-commerce-app.git
cd e-commerce-app
 
# Configure environment variables
cp .env.example .env
# Edit .env with your secrets (JWT_SECRET, OPENAI_API_KEY, STRIPE_SECRET_KEY, etc.)
 
# Start all services
docker compose up --build
```

`docker-compose.yml` contains **no secrets**. Every credential is read from the
git-ignored `.env`, forwarded into HashiCorp Vault by `scripts/vault-init.sh`, and
resolved by Spring Cloud Vault at startup. Required variables have no fallback
defaults, so Compose fails fast with a clear message if one is missing.

The stack runs under the **`local`** Spring profile. Vault and Spring AI are the
only things disabled (both incompatible with Spring Boot 4.1 in local Docker) —
rate limiting and the email-verification signup flow run exactly as in
production. If you have no SMTP server, run a fake one (`npx maildev --smtp 1025`)
or set `APP_SKIP_VERIFICATION_EMAIL=true` in `.env`; set `RATE_LIMIT_ENABLED=false`
only for load tests.

### Database migrations

The schema is owned by **Flyway**, not by Hibernate. Migrations live in
`ecom-backend/src/main/resources/db/migration` and run automatically on startup.
There are **35 versioned migrations** covering **38 tables**:

| Migration | Purpose |
|---|---|
| `V1__baseline_schema.sql` | Baseline: 17 tables, FKs, unique constraints, indexes |
| `V2__seed_roles_and_users.sql` | Roles and demo users (replaces the old `data.sql`) |
| `V3__add_cart_checkout_columns.sql` | Cart-item and order columns needed by checkout |
| `V4__reviews_social_and_questions.sql` | Helpful/unhelpful votes on reviews, plus the product Q&A table |
| `V5__admin_analytics.sql` | `user_activity_logs`, `promo_campaigns`, `promo_campaign_products` |
| `V6__return_tracking_columns.sql` | Courier tracking columns on return requests |
| `V7__create_bundles.sql` | `bundles` + `bundle_products` |
| `V8__create_subscriptions.sql` | `subscription_plans` + `user_subscriptions` |
| `V9__db_indexes.sql` | Performance indexes for orders, cart items and products |
| `V10__create_processed_webhook_events.sql` | Webhook dedup table — the unique event id is the exactly-once claim |
| `V11__create_admin_audit_logs.sql` | Admin audit trail |
| `V12__seed_demo_products.sql` | Demo catalogue for local/Selenium runs (removed again by V34) |
| `V13__unique_payment_intent.sql` | One order per Stripe payment id; NULL/empty (COD) excluded |
| `V14__stock_and_coupon_integrity.sql` | Database-level invariants for stock and coupon usage, after clamping bad rows |
| `V15__hnsw_vector_index.sql` | HNSW index on the semantic-search vector store |
| `V16__create_idempotency_keys.sql` | `Idempotency-Key` records — request hash + stored response, replayed on retry |
| `V17__add_optimistic_lock_versions.sql` | `version` columns so concurrent edits 409 instead of last-write-wins |
| `V18__create_invoice_numbering.sql` | Gapless per-year fiscal invoice numbering (a SEQUENCE would burn numbers) |
| `V19__create_outbox.sql` | Transactional outbox for durable post-commit side effects |
| `V20__abandoned_cart_recovery.sql` | `last_activity_at` on carts, reminder stages, recovery tokens |
| `V21__gdpr_export_and_erasure.sql` | Art. 15 export records and Art. 17 erasure/anonymisation support |
| `V22__product_rating_denormalisation_and_facet_indexes.sql` | Denormalised product rating + facet indexes for filtered search |
| `V23__create_stock_movement.sql` | Append-only stock ledger behind `products.quantity` |
| `V24__order_money_to_numeric.sql` | Order money: `DOUBLE PRECISION` → `NUMERIC` |
| `V25__product_and_cart_money_to_numeric.sql` | Product and cart money → `NUMERIC` |
| `V26__carts_one_per_user.sql` | One cart per user, enforced by the database |
| `V27__promo_campaign_apply_and_revert.sql` | Remembers original prices so a campaign can be reverted |
| `V28__missing_foreign_key_indexes.sql` | The foreign keys that were still unindexed |
| `V29__order_tax_amount.sql` | `tax_amount` on orders for the VAT line |
| `V30__legacy_money_fields_to_numeric.sql` | The last four money columns leave `double` — no float money remains |
| `V31__create_refunds.sql` | `refunds` table behind automated Stripe refunds |
| `V32__multi_currency.sql` | Presentation currency on top of the USD base |
| `V33__disputes.sql` | `disputes` + `dispute_evidence_files` for chargebacks |
| `V34__remove_demo_catalog_seed.sql` | Drops the V12 demo catalogue everywhere except the Selenium suite |
| `V35__outbox_in_progress_lease.sql` | Outbox claim becomes a lease (IN_PROGRESS + expiry) so handlers run outside the claim transaction |
| `V39__payment_refunded_amount.sql` | How much of each payment Stripe has already sent back |

The Selenium suite drives fixed URLs (`/products/1`) and needs a known catalogue,
so its workflow re-adds the seed by appending `classpath:db/seed` (the repeatable
`R__demo_catalog.sql`) to `spring.flyway.locations`. Every other database stays
without it.

Hibernate runs with `ddl-auto=validate`, so the application refuses to start if an
entity ever drifts out of sync with the schema.

To add a change, create a new file — never edit an applied one:

```bash
# ecom-backend/src/main/resources/db/migration/V36__add_product_sku.sql
ALTER TABLE products ADD COLUMN sku VARCHAR(64);
```

An existing database created by the previous `ddl-auto=update` setup is adopted
automatically: `baseline-on-migrate` stamps it at version 1 and continues from V2,
so no data is lost. To rebuild from scratch:

```bash
docker compose down -v && docker compose up --build
```

Inspect applied migrations at any time:

```bash
docker exec -it ecommerce-postgres psql -U postgres -d ecommerce \
  -c "SELECT version, description, success FROM flyway_schema_history ORDER BY installed_rank;"
```

### Frontend

```bash
cd ecom-frontend
npm install
npm run dev
```

The app is served at `http://localhost:5173`, the API at `http://localhost:8080`,
and Swagger UI at `http://localhost:8080/swagger-ui.html`.

### Demo accounts

| Username | Password | Roles |
|---|---|---|
| `admin` | `adminPass` | USER, SELLER, ADMIN |
| `user1` | `password1` | USER |
| `seller1` | `password2` | SELLER |

### Test Coverage (JaCoCo)

```bash
# Run tests and generate coverage report:
cd ecom-backend && ./mvnw test
# Open the HTML report:
# target/site/jacoco/index.html
# The verify phase enforces >= 60% line coverage on the service layer:
./mvnw verify
```

<!-- CI trigger test - 2026-08-12 -->
