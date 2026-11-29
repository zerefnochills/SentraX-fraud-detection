# SentraX — Presentation & Technical Deep-Dive Guide

> **Purpose:** Complete slide-by-slide blueprint, architecture diagrams, feature walkthroughs, mathematical scoring formulas, security architecture, and speaker notes to build a comprehensive project presentation (PPT).

---

## 1. Quick Project Snapshot (For Slide 1 / Executive Summary)

- **Project Name:** **SentraX** — Real-Time Transaction Fraud Detection & SOC Operations Platform
- **Track / Stack:** Core Java 11, Servlets 4.0, JSP, JDBC, MySQL 8, Apache Tomcat 9, Maven (`war` packaging), HikariCP 5.1.0, jBCrypt 0.4, JUnit 4 + H2 (MySQL-mode tests)
- **Zero Framework Philosophy:** No Spring, no Hibernate, no frontend JS/CSS frameworks (pure vanilla CSS/SVG/JS) — every layer of security, concurrency, connection pooling, and SQL is explicit and auditable.
- **Scale of Implementation:**
  - `57` main Java classes (`model`, `rules`, `engine`, `dao`, `db`, `util`, `servlet`, `exception`)
  - `17` web assets (`11` JSP pages, `1` shared nav fragment, `style.css`, `app.js`, `web.xml`)
  - `6` normalized MySQL tables (`app_user`, `customer`, `transaction`, `alert`, `fraud_rule_config`, `audit_log`)
  - `15` test files (`41` unit & integration tests, 0 failures)

---

## 2. Recommended Slide-by-Slide Deck Outline (16 Slides)

### Slide 1 — Title Slide
- **Title:** SentraX: Real-Time Transaction Fraud Detection & Operations Platform
- **Subtitle:** Core Java 11 · Servlets 4.0 · JDBC + HikariCP · MySQL 8 · SOC Command Center UI
- **Visual:** Screenshot of the Dark SOC Command Center dashboard (`http://localhost:8080/sentrax/dashboard`).
- **Speaker Notes:** Introduce SentraX as an end-to-end fraud operations system built in pure Java without heavyweight frameworks, covering real-time rule scoring, ACID persistence, asynchronous alerting, role-based security, and a live analyst console.

### Slide 2 — Problem Statement & Why SentraX
- **Problem:** Financial transactions happen in milliseconds; manual review cannot scale, while black-box ML models are hard to audit in regulated environments.
- **Solution:** An **auditable, rule-based real-time scoring engine** combined with **customer behavioral baselines**, **watchlist tiers**, and a **Security Operations Center (SOC) workflow** where analysts triage alerts and close cases atomically.
- **Key Objectives:**
  1. Score transactions in real time (`0–100`) with transparent per-rule breakdowns.
  2. Never block the analyst UI on alert persistence or outbound webhooks.
  3. Harden web and database layers to production standards (BCrypt, HikariCP, ACID transactions, CSRF, CSP, XSS escaping, RBAC, rate limiting).

### Slide 3 — Evolution from Review 1 to Final Submission
| Area | Review 1 Baseline | Final Production-Hardened System |
|---|---|---|
| **Password Hashing** | Unsalted SHA-256 | **BCrypt** (`jbcrypt`, cost 12, random per-user salt) + login rate limiting |
| **Database Layer** | Raw `DriverManager` per call | **HikariCP** connection pool + thread-bound **ACID `executeInTransaction`** |
| **Web Security** | Basic session check only | Ordered filter chain (`SecurityHeadersFilter` → `CsrfFilter` → `AuthFilter`), strict CSP, XSS & CSV formula escaping |
| **Concurrency & Shutdown** | Unnamed executor, no shutdown hook | Named non-daemon worker pool + **`AppLifecycleListener`** graceful drain before DB pool close |
| **Fraud Workflows** | Single transaction submit & basic alert list | Case disposition, **Batch CSV Import**, **Bulk Alert Triage**, **Customer 360 & Risk Tiers**, **Admin Rule Tuning**, **Audit Log**, **Quick-Inspector Drawer** |
| **Testing** | 3 unit tests | **41 unit & integration tests** (ACID rollbacks, CSRF/RBAC, 8-thread concurrency, full filter chain) |

### Slide 4 — System Architecture & Request Lifecycle
- **Visual Diagram (use Mermaid or recreate as boxes in PPT):**

```mermaid
flowchart TB
    Browser["Browser (Dark SOC / Light Ops JSP + SVG + Vanilla JS)"]
    subgraph WebLayer["Servlet Filter Chain (web.xml ordered)"]
        F1["1. SecurityHeadersFilter (CSP, X-Frame-Options, nosniff)"]
        F2["2. CsrfFilter (Synchronizer Token _csrf / X-CSRF-Token)"]
        F3["3. AuthFilter (Session Check + ADMIN RBAC on /admin/*)"]
    end
    Servlets["Servlets & JSON APIs (Login, Dashboard, Transaction, Detail, Import, Export, Alerts, Customers, Admin, Metrics)"]
    Service["FraudDetectionService (ACID Tx Boundary + Async Alert Pool)"]
    Engine["RiskScoringEngine (Polymorphic FraudRule Pipeline + Dynamic RuleConfig)"]
    DAO["DAO Layer (PreparedStatement + GenericDAO&lt;T,ID&gt;)"]
    DB[("DBConnection (HikariCP Pool + ThreadLocal Tx) -> MySQL 8")]
    Async["Named Alert Workers -> AlertDAO + AlertWebhookNotifier"]

    Browser --> F1 --> F2 --> F3 --> Servlets
    Servlets --> Service
    Service --> Engine
    Service --> DAO --> DB
    Service --> Async --> DB
```

- **Speaker Notes:** Walk top-to-bottom: every HTTP request passes through 3 ordered filters before reaching any servlet or JSP, then `FraudDetectionService` coordinates scoring and ACID persistence before handing alert writes to background workers.

### Slide 5 — Core Java & OOP Design Patterns Demonstrated
- **Polymorphism & Open/Closed Principle:** `RiskScoringEngine` evaluates `List<FraudRule>` through one `FraudRule` interface (`AmountThresholdRule`, `VelocityRule`, `LocationMismatchRule`, `OddHourRule`, `NewDeviceRule`) extending `AbstractFraudRule`. Adding a new rule requires zero changes to the scoring loop.
- **Generics & Repository Pattern:** `GenericDAO<T, ID>` standardizes `save`, `findById`, `findAll`, `deleteById` across `TransactionDAO`, `CustomerDAO`, `AlertDAO`, and `AppUserDAO`.
- **Behavioral Enums & Comparable:** `RiskLevel.fromScore(double)` maps numeric scores to `SAFE`/`SUSPICIOUS`/`FRAUD`; `Transaction implements Comparable<Transaction>` sorts descending by risk score.
- **Dynamic Proxy for JDBC Transactions:** `DBConnection.getConnection()` returns a `java.lang.reflect.Proxy` non-closing handle inside `executeInTransaction(...)` so all DAOs share one `Connection` without changing `GenericDAO` signatures.
- **Custom Checked & Unchecked Exceptions:** `InvalidTransactionException` (recoverable validation feedback on forms) vs. `FraudDetectionException` (rule/engine errors).

### Slide 6 — How the Fraud Scoring Engine Works (Math & Rules)
Each rule returns a raw score from `0` to `100`. The engine multiplies each enabled rule's raw score by its configured weight, caps the sum at `100.0`, and classifies the transaction:
- **0 – 34.99 → `SAFE`** (`Status.APPROVED`)
- **35 – 69.99 → `SUSPICIOUS`** (`Status.APPROVED`, alerts raised for any rule ≥ `40`)
- **70 – 100 → `FRAUD`** (`Status.FLAGGED`, alerts raised + optional webhook fired)

| Rule | Default Weight | How It Scores (`0–100`) | Trigger Threshold (Alert) | Dynamic Config Support |
|---|---|---|---|---|
| **Amount Threshold** | `0.30` | `100` if `amount ≥ hardCeiling` (`200,000`); else compares `ratio = amount / avgSpend`. If `ratio ≤ 2.0` → `0`; else `min(100, ((ratio - 2.0) / 8.0) * 100)` | Raw ≥ `40` | `weight`, `enabled`, `thresholdValue` (ceiling) |
| **Transaction Velocity** | `0.25` | Counts history txns within `±windowMinutes` (`10` min). If `count ≤ safeCount` (`2`) → `0`; else `min(100, (count - safeCount) * 25)` | Raw ≥ `40` | `weight`, `enabled`, `thresholdValue` (`safeCount`), `windowMinutes` |
| **Location Mismatch** | `0.20` | `0` if matches `homeLocation`; `15` if matches `lastLocation` (travel continuity); `60` if sudden unfamiliar city | Raw ≥ `40` | `weight`, `enabled` |
| **Odd Hour** | `0.10` | `40` if `txn_time` hour falls inside configured night window (`1 AM–4 AM`, supports midnight wrap e.g. `22–3`); else `0` | Raw ≥ `40` | `weight`, `enabled`, `thresholdValue` (start hr), `windowMinutes` (end hr) |
| **New Device** | `0.15` | `0` if matches `registeredDeviceId`; `10` if seen in recent history; `50` if never seen before | Raw ≥ `40` | `weight`, `enabled` |

- **Customer Risk Tier Uplift (in `FraudDetectionService`):**
  - `STANDARD`: normal rule scoring.
  - `WATCHLIST`: adds **`+15.0`** uplift (capped at `100.0`); if elevated (`SUSPICIOUS`/`FRAUD`), raises a `Watchlist Customer` alert.
  - `BLOCKED`: overrides score to **`100.0` (`FRAUD` / `FLAGGED`)** regardless of amount/location and raises a `Blocked Customer` alert.

### Slide 7 — Database Design & Connection Pooling (`schema.sql` & `DBConnection`)
- **Visual:** Entity-Relationship diagram of the 6 MySQL tables:
  1. `app_user` (`id`, `username` UNIQUE, `password_hash`, `full_name`, `role`)
  2. `customer` (`id`, `full_name`, `email`, `home_location`, `registered_device_id`, `risk_tier`)
  3. `transaction` (`id`, `customer_id` FK, `amount`, `currency`, `merchant`, `location`, `device_id`, `txn_time`, `status`, `risk_score`, `risk_level`, `reviewed_by`, `reviewed_at`, `resolution_note`)
  4. `alert` (`id`, `transaction_id` FK, `rule_name`, `message`, `created_at`, `resolved`, `resolved_by`, `resolved_at`)
  5. `fraud_rule_config` (`rule_name` PK, `weight`, `enabled`, `threshold_value`, `window_minutes`, `updated_by`, `updated_at`)
  6. `audit_log` (`id`, `actor`, `action`, `target`, `details`, `created_at`)
- **How `DBConnection` Works:**
  - Initializes a `HikariDataSource` (`SentraX-HikariPool`, default max `10`, min idle `2`, MySQL `cachePrepStmts=true`) from `/db.properties`.
  - `executeInTransaction(...)` binds one `Connection` (`autoCommit=false`) to a `ThreadLocal`, wraps it in a non-closing `Proxy` so DAOs share it seamlessly, commits on success, rolls back on any `Throwable`, and returns the connection to HikariCP in `finally`.

### Slide 8 — Multithreading, Async Alerts, Webhooks & Clean Shutdown
- **Why Async?** Analysts get immediate scoring feedback without waiting for multiple alert `INSERT`s or external HTTP webhook calls.
- **How It Works (`FraudDetectionService` + `AppLifecycleListener`):**
  1. Scoring + `transactionDAO.save(...)` commit **inside** `executeInTransaction(...)` *before* submitting background tasks — preventing foreign-key race conditions on `alert.transaction_id`.
  2. Triggered rules are dispatched to a 2-thread `ExecutorService` with named workers (`sentrax-alert-worker-1`, `-2`) and tracked via `ConcurrentHashMap.newKeySet()` of `CompletableFuture`s.
  3. If `alert.webhook.url` is configured and `riskLevel == FRAUD`, `AlertWebhookNotifier` sends an async JSON `POST` using Java 11 `HttpClient` (3-second timeout).
  4. On Tomcat undeploy/shutdown, `AppLifecycleListener.contextDestroyed(...)` calls `service.shutdown(15, TimeUnit.SECONDS)` **before** `DBConnection.shutdown()`, ensuring in-flight alert writes complete before the HikariCP pool closes.

### Slide 9 — End-to-End Security Architecture
- **Authentication & Password Storage:**
  - `PasswordUtil`: **BCrypt** (`jbcrypt`, 12 log rounds) with automatic random per-user salt and constant-time check (`matches` rejects null/empty/non-BCrypt hashes).
  - `LoginRateLimiter`: Tracks failed attempts per `IP:username` using `ConcurrentHashMap`; locks out for **5 minutes** after **5 consecutive failures** before BCrypt runs (prevents CPU DoS).
  - `LoginServlet`: Calls `req.changeSessionId()` (session fixation protection) and rotates the CSRF token upon login.
- **Ordered Filter Chain (`web.xml`):**
  1. `SecurityHeadersFilter`: Sets `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: strict-origin-when-cross-origin`, and strict `Content-Security-Policy` (`default-src 'self'; style-src 'self'; script-src 'self'; connect-src 'self'; form-action 'self'; frame-ancestors 'none'`).
  2. `CsrfFilter`: Generates 32-byte `SecureRandom` tokens (`CsrfUtil`), validates `_csrf` form inputs or `X-CSRF-Token` headers on all state-changing HTTP methods (`POST`/`PUT`/`DELETE`/`PATCH`) with `MessageDigest.isEqual`, and forces `POST`-only logout (`GET /logout` → `405`).
  3. `AuthFilter`: Centralizes login enforcement across all protected routes and restricts `/admin/*` to `Role.ADMIN` (`403 Forbidden` for `ANALYST`).
- **Injection & XSS Defenses:**
  - All SQL uses `PreparedStatement` parameters.
  - `HtmlUtil.escape(...)` escapes HTML on every JSP output; `HtmlUtil.escapeCsvCell(...)` neutralizes spreadsheet formula prefixes (`=`, `+`, `-`, `@`, `\t`, `\r`) during CSV export.
  - `error.jsp` hides internal exception/SQL messages from end users.

### Slide 10 — SOC Command Center UI/UX Design
- **Dual Theme System:** Defaults to **Dark SOC Command Center** (`#0b1120` obsidian canvas, `#111827` cards, emerald/amber/crimson severity indicators, blurred sticky topbar with live pulse dot) with a persistent **Light Ops** toggle (`localStorage` key `sentrax.theme`, shortcut `T`).
- **Interactive SVG Visualizations (Zero External Libraries):**
  - Animated semi-circular **SVG Risk Score Gauge** (`0–100` arc sweep) on Evaluation Result and Case Detail pages.
  - **7-Day Transaction Volume Stacked Bar SVG** on the Dashboard fed by `/api/metrics`.
  - **Rule Trigger Analytics** progress bars showing which fraud rules fire most often.
- **Analyst Productivity UX:**
  - **Slide-Over Quick-Inspector Drawer:** Click `Quick View` on any dashboard row to inspect customer tier, linked alerts, and submit `Clear` / `Confirm Fraud` dispositions via `/api/transactions/detail` without leaving the page, accompanied by toast notifications.
  - **Keyboard Shortcuts:** `/` Focus search · `N` New transaction · `A` Alerts · `T` Toggle theme · `Esc` Close drawer.

### Slide 11 — Key Analyst Workflows (Walkthrough Part 1)
1. **Single Transaction Evaluation (`/transaction/new`):**
   - Customer selector displays home location and registered device hints (`app.js`), plus `Fill Baseline` and `Simulate Anomaly` demo buttons.
   - Validation errors preserve sticky inputs.
   - Result page (`/transactionResult.jsp`) shows the SVG risk gauge and a per-rule breakdown table (weight, raw score, weighted contribution, outcome).
2. **Batch CSV Ingestion (`/transactions/import`):**
   - Paste up to `200` CSV rows (`customerId,amount,currency,merchant,location,deviceId`) or click `Load Sample Batch`.
   - Scores every valid row, summarizes Safe / Suspicious / Fraud counts, and reports invalid line errors without aborting valid rows.

### Slide 12 — Case Investigation, Alerts & CSV Export (Walkthrough Part 2)
1. **Dashboard Search, Pagination & Export (`/dashboard`, `/transactions/export`):**
   - Filter by free-text query (`customer`, `merchant`, `location`, `device`), `RiskLevel`, or `Status`, with 15-row SQL pagination and formula-safe CSV export.
   - Optional **Live Refresh** button polls `/api/metrics` every 10 seconds and raises toast notifications when new alerts arrive.
2. **Case Investigation (`/transactions/detail?id=...`):**
   - Displays full transaction metadata, audit trail, and linked alerts.
   - Analyst submits `CLEARED` or `CONFIRMED_FRAUD` + investigation note; `FraudDetectionService.resolveTransactionCase(...)` updates the transaction, closes all open alerts, and records `CASE_DISPOSITION` in `audit_log` inside **one atomic DB transaction**.
3. **Alerts Console (`/alerts`):**
   - Separate **Open Alerts** and **Resolved History** tabs (`resolvedBy`, `resolvedAt`).
   - Supports single-alert resolve or **Bulk Triage** (`Select All` + `Resolve Selected` via JDBC batch update inside a transaction).

### Slide 13 — Customer 360 & Admin Governance (Walkthrough Part 3)
1. **Customer Directory & Customer 360 (`/customers`, `/customers/detail?id=...`):**
   - Register new customers with initial `riskTier` (`STANDARD`, `WATCHLIST`, `BLOCKED`).
   - View aggregated customer baseline metrics (`txCount`, `avgSpend`, `maxSpend`, `distinctLocations`, `distinctDevices`), full transaction history, and escalate/de-escalate `riskTier`.
2. **Account Security (`/account/password`):**
   - Analysts and admins can rotate their own BCrypt password (requires current password verification and ≥ 8 chars).
3. **Admin Console (`/admin/users`, `ADMIN` role only):**
   - Create `ANALYST` or `ADMIN` accounts, remove accounts (self-deletion blocked).
   - Tune live fraud rule **weights**, **thresholds/start-hours**, **windows/end-hours**, and **active toggles** persisted in `fraud_rule_config`.
   - Inspect the **Security & Compliance Audit Trail** (last 25 events: logins, lockouts, password rotations, user changes, rule updates, case dispositions, bulk alerts, batch imports, CSV exports).

### Slide 14 — Complete Endpoint & API Inventory
| Route | Methods | Access | Purpose |
|---|---|---|---|
| `/login` | `GET`, `POST` | Public | BCrypt auth, rate limiting, session & CSRF rotation |
| `/logout` | `POST` | Authenticated | CSRF-protected session invalidation (`GET` → `405`) |
| `/dashboard` | `GET` | Authenticated | KPIs, 7d chart, filtered/paginated txns, flagged queue, rule analytics |
| `/transaction/new` | `GET`, `POST` | Authenticated | Single transaction scoring + per-rule breakdown |
| `/transactions/import` | `GET`, `POST` | Authenticated | Bulk CSV ingestion (up to 200 rows) |
| `/transactions/detail` | `GET`, `POST` | Authenticated | Case detail view + atomic disposition (`CLEARED`/`CONFIRMED_FRAUD`) |
| `/transactions/export` | `GET` | Authenticated | Filtered CSV download with formula-injection protection |
| `/alerts` | `GET`, `POST` | Authenticated | Open/Resolved tabs, single & bulk alert resolution |
| `/customers`, `/customers/detail` | `GET`, `POST` | Authenticated | Directory, registration, Customer 360 baseline, risk tier updates |
| `/account/password` | `GET`, `POST` | Authenticated | Self-service BCrypt password rotation |
| `/admin/users` | `GET`, `POST` | `ADMIN` only | User CRUD, dynamic rule tuning, audit trail viewer |
| `/api/metrics` | `GET` | Authenticated | JSON KPIs, `ruleTriggers`, and 7-day `dailyTrend` |
| `/api/transactions/detail` | `GET`, `POST` | Authenticated | JSON case details & quick disposition for slide-over drawer |

### Slide 15 — Verification & Testing Strategy (41 Passing Tests)
- **Test Architecture:** Uses an isolated **H2 in-memory database in MySQL compatibility mode** (`MODE=MySQL`) backed by HikariCP plus lightweight Servlet 4.0 `Proxy` doubles (`ServletTestSupport`) — runs cleanly via `mvn clean package` with zero external setup.
- **Test Suites (`41` total tests, `0` failures, `0` errors, `0` skipped):**
  - `PasswordUtilTest` (4): BCrypt salting, legacy SHA-256 rejection, `schema.sql` demo hash verification.
  - `HtmlUtilTest` (2): HTML XSS escaping & CSV formula neutralization.
  - `RiskScoringEngineTest` (4): Safe/suspicious/velocity scoring, per-rule breakdown, dynamic threshold/window overrides.
  - `AlertWebhookNotifierTest` (2): Embedded JDK `HttpServer` JSON webhook delivery.
  - `DatabaseTransactionIntegrationTest` (6): HikariCP reuse under pool limits, atomic multi-DAO commit, rollback on exception & FK violation, isolation, nested transactions.
  - `ConcurrentFraudDetectionIntegrationTest` (4): 8-thread concurrent scoring (24 txns), velocity fraud burst, post-shutdown `IllegalStateException`, `AppLifecycleListener` ordered shutdown.
  - `AuthenticationAndCsrfIntegrationTest` (2): Login CSRF, session ID & token rotation, POST-only logout.
  - `SecurityAndAuthFilterIntegrationTest` (4): CSP/security headers, `AuthFilter` RBAC (`ADMIN` vs `ANALYST`), `LoginRateLimiter` lockout/expiry, password rotation.
  - `WorkflowIntegrationTest` (3): Atomic case disposition, dashboard filtering + CSV export, customer & admin CRUD.
  - `Stage4IntegrationTest` (2): Dynamic rule weight/disable overrides, `MetricsServlet` JSON & audit trail.
  - `Stage5IntegrationTest` (3): `WATCHLIST`/`BLOCKED` tiers, batch CSV import, bulk alert triage & rule analytics.
  - `EndpointAndEdgeCaseAuditTest` (2): Full 3-filter chain across all 12 protected routes, `NaN`/`Infinity`/oversized/null input edge cases, midnight-wrap `OddHourRule`.

### Slide 16 — Live Demo Script & Future Scope
- **3-Minute Live Demo Flow:**
  1. Open `http://localhost:8080/sentrax/` (Dark SOC theme) → log in as `analyst` / `analyst123`.
  2. Show Dashboard KPIs, 7-day SVG chart, and Rule Trigger Analytics; toggle `Light Mode` (`T`) and back to `Dark SOC`.
  3. Go to **New Transaction** → click **Simulate Anomaly** → submit → show animated SVG Risk Gauge & per-rule breakdown.
  4. Return to Dashboard → click **Quick View** → mark `Confirm Fraud` in slide-over drawer → show toast & live KPI update.
  5. Show **Batch Import** (`Load Sample Batch`) and **Customers** (Customer 360 + `WATCHLIST`/`BLOCKED` tier).
  6. Log out (POST-protected) → log in as `admin` / `admin123` → tune a rule weight/threshold in **Admin** and show the **Audit Trail**.
- **Future Enhancements:**
  - Per-customer ML anomaly scoring / velocity Redis cache for multi-node horizontal scaling.
  - Email / Slack / PagerDuty alert channel adapters implementing the webhook pattern.
  - Multi-currency FX normalization before `AmountThresholdRule` comparison.

---

## 3. Quick Cheat-Sheet for Presenter Q&A

- **Why no Spring Boot?** Designed intentionally for the Core Java + Servlets/JSP + JDBC track so filters, connection pooling, `ThreadLocal` transactions, and lifecycle shutdown are transparent and easy to audit line-by-line.
- **How are concurrent transactions kept consistent?** Each transaction runs inside `DBConnection.executeInTransaction(...)` (HikariCP pooled connection with `autoCommit=false`), ensuring `transaction` rows commit before background alert workers insert foreign-keyed `alert` rows.
- **What prevents Tomcat thread leaks on shutdown?** `AppLifecycleListener.contextDestroyed(...)` awaits completion of `FraudDetectionService`'s named worker threads (`sentrax-alert-worker-*`) *before* closing `HikariDataSource`.
- **What happens if `LoginServlet` receives brute-force attempts?** `LoginRateLimiter` blocks the `IP:username` pair for 5 minutes after 5 failed attempts before invoking BCrypt, protecting CPU resources and logging `LOGIN_LOCKED` to `audit_log`.
