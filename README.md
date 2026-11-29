# SentraX — Real-Time Transaction Fraud Detection & SOC Operations Platform

SentraX is a full-stack Java web application for **real-time financial transaction fraud scoring, case investigation, alert triage, and security operations**. Every incoming transaction is validated, scored against configurable weighted fraud rules and customer behavioral baselines, persisted inside an ACID database transaction, and surfaced in a **Dark SOC Command Center** UI with animated SVG visualizations, slide-over quick inspection, live KPI telemetry, and optional outbound webhook alerting.

Built using **Core Java 11, Servlets 4.0, JSP, JDBC, HikariCP, and MySQL 8** with **zero external application or UI frameworks**—keeping every layer of concurrency, transaction management, security filtering, and SQL completely transparent and auditable.

---

## Table of Contents

1. [Key Capabilities](#key-capabilities)
2. [Tech Stack](#tech-stack)
3. [System Architecture](#system-architecture)
4. [Request & Transaction Lifecycle](#request--transaction-lifecycle)
5. [Fraud Scoring Engine & Rule Mathematics](#fraud-scoring-engine--rule-mathematics)
6. [Database Schema & Connection Pooling](#database-schema--connection-pooling)
7. [Security Architecture](#security-architecture)
8. [Concurrency, Webhooks & Graceful Lifecycle Shutdown](#concurrency-webhooks--graceful-lifecycle-shutdown)
9. [SOC Command Center UI/UX](#soc-command-center-uiux)
10. [Complete Endpoint & JSON API Reference](#complete-endpoint--json-api-reference)
11. [Project Structure](#project-structure)
12. [Setup, Build & Deployment](#setup-build--deployment)
13. [Testing & Verification](#testing--verification)
14. [Evolution from Review 1 to Final Submission](#evolution-from-review-1-to-final-submission)

---

## Key Capabilities

- **Real-Time Fraud Scoring Engine:** Evaluates transactions across 5 polymorphic `FraudRule` implementations (`AmountThresholdRule`, `VelocityRule`, `LocationMismatchRule`, `OddHourRule`, `NewDeviceRule`) with per-rule explainability breakdowns.
- **Customer Risk Tiers (`STANDARD`, `WATCHLIST`, `BLOCKED`):** Escalate or block monitored accounts; `WATCHLIST` applies a `+15.0` risk uplift with monitoring alerts, and `BLOCKED` auto-flags all activity (`100.0 / FRAUD`).
- **Batch CSV Ingestion & Formula-Safe CSV Export:** Score up to `200` CSV rows in one batch (`/transactions/import`) with per-row error isolation, or export filtered transaction views (`/transactions/export`) with spreadsheet formula-injection neutralization.
- **Case Investigation & Bulk Alert Triage:** Investigate cases with linked alerts, resolve individual or bulk-selected alerts (`resolveBatch`), and record atomic case dispositions (`CLEARED` / `CONFIRMED_FRAUD`) inside a single JDBC transaction.
- **Admin Governance Console:** Manage `ANALYST` and `ADMIN` accounts, dynamically tune rule weights, thresholds, time windows, and active toggles (`fraud_rule_config`), and inspect the security/compliance `audit_log`.
- **SOC Command Center UI:** Dark SOC default theme with Light Ops toggle, animated SVG risk gauges, 7-day stacked trend SVG chart, slide-over Quick-Inspector drawer (`/api/transactions/detail`), live KPI polling (`/api/metrics`), toast notifications, and keyboard shortcuts.

---

## Tech Stack

| Layer | Technology | Role |
|---|---|---|
| **Language** | Java 11 | Core business logic, OOP rules, concurrency, Java 11 `HttpClient` |
| **Web & View** | Servlets 4.0 + JSP + Vanilla CSS/SVG/JS | `13` servlets/APIs, `3` ordered filters, `1` lifecycle listener, `11` JSP views |
| **Container** | Apache Tomcat 9 (`javax.servlet`) | Servlet container & JSP Jasper runtime |
| **Persistence** | JDBC + HikariCP 5.1.0 + MySQL 8 | Pooled connections, `PreparedStatement` DAOs, `ThreadLocal` ACID transactions |
| **Security** | `jbcrypt` 0.4 + `SecureRandom` + CSP | BCrypt cost-12 hashing, CSRF tokens, RBAC, login rate limiting, XSS/CSV escaping |
| **Logging** | SLF4J (`slf4j-jdk14`) + `java.util.logging` | Unified pool and lifecycle logging |
| **Build & Test** | Maven (`war`) + JUnit 4 + H2 2.3.232 | Automated MySQL-mode integration & unit test suite (`41` tests) |

---

## System Architecture

```mermaid
flowchart TB
    Browser["Browser (Dark SOC / Light Ops JSP + SVG + Vanilla JS)"]

    subgraph FilterChain["Ordered Servlet Filter Chain (WEB-INF/web.xml)"]
        F1["1. SecurityHeadersFilter (CSP, X-Frame-Options: DENY, nosniff, Referrer-Policy)"]
        F2["2. CsrfFilter (Synchronizer _csrf / X-CSRF-Token validation via SecureRandom)"]
        F3["3. AuthFilter (Session validation + ADMIN RBAC enforcement on /admin/*)"]
    end

    subgraph WebControllers["Servlets & JSON APIs"]
        AuthServlets["LoginServlet · LogoutServlet · PasswordChangeServlet"]
        OpsServlets["DashboardServlet · TransactionServlet · TransactionDetailServlet · BatchImportServlet · TransactionExportServlet"]
        MgmtServlets["AlertServlet · CustomerServlet · AdminUserServlet"]
        ApiServlets["MetricsServlet (/api/metrics) · TransactionApiServlet (/api/transactions/detail)"]
    end

    subgraph CoreEngine["Service & Scoring Layer"]
        Service["FraudDetectionService (ACID Tx Coordinator + Named Alert Executor)"]
        Engine["RiskScoringEngine (Polymorphic FraudRule Pipeline + RuleConfig Overrides)"]
        Webhook["AlertWebhookNotifier (Optional Async HTTP POST via Java 11 HttpClient)"]
    end

    subgraph DataLayer["Persistence & Pooling"]
        DAOs["DAOs: TransactionDAO · CustomerDAO · AlertDAO · AppUserDAO · RuleConfigDAO · AuditLogDAO"]
        Pool["DBConnection (HikariCP Pool + ThreadLocal Non-Closing Connection Proxy)"]
        MySQL[("MySQL 8 (6 Tables) / H2 MySQL-Mode (Tests)")]
    end

    Browser -->|HTTP| F1 --> F2 --> F3 --> WebControllers
    WebControllers --> Service
    WebControllers --> DAOs
    Service --> Engine
    Service --> DAOs
    Service -.->|Async FRAUD Alerts| Webhook
    DAOs --> Pool --> MySQL
```

---

## Request & Transaction Lifecycle

```mermaid
sequenceDiagram
    actor Analyst
    participant Filter as Filter Chain (Headers -> CSRF -> Auth)
    participant Servlet as TransactionServlet
    participant Service as FraudDetectionService
    participant Engine as RiskScoringEngine
    participant DB as DBConnection / MySQL (HikariCP)
    participant Pool as Alert Worker Pool
    participant Hook as AlertWebhookNotifier

    Analyst->>Filter: POST /transaction/new (_csrf + form fields)
    Filter->>Filter: Validate CSRF token & active session
    Filter->>Servlet: Forward request
    Servlet->>Service: processTransactionWithDetails(txn)
    Service->>DB: Begin ACID Transaction (autoCommit=false)
    DB-->>Service: Customer + recent 20 txns + RuleConfig map
    Service->>Engine: score(txn, customer, history, ruleConfigs)
    Engine-->>Service: ScoringResult (0-100 score, RiskLevel, RuleEvaluations)
    Service->>Service: Apply WATCHLIST (+15) / BLOCKED (100) tier policy
    Service->>DB: INSERT transaction + COMMIT
    Service-->>Servlet: ProcessedTransaction (saved txn + rule breakdown)
    Servlet-->>Analyst: Render transactionResult.jsp (SVG Gauge + Breakdown)

    par Asynchronous Alert Persistence & Webhook
        Service->>Pool: Submit alert task (sentrax-alert-worker-1/2)
        Pool->>DB: INSERT alert rows for triggered rules
        opt alert.webhook.url configured & RiskLevel == FRAUD
            Pool->>Hook: POST JSON FRAUD_ALERT (3s timeout)
        end
    end
```

---

## Fraud Scoring Engine & Rule Mathematics

Every enabled rule inspects the candidate transaction, customer profile, and up to `20` recent customer transactions, returning a score in `0–100`. `RiskScoringEngine` computes the weighted sum across all enabled rules, caps it at `100.0`, and derives the risk classification:

- **`0.0 – 34.99` → `SAFE`** (`Transaction.Status.APPROVED`)
- **`35.0 – 69.99` → `SUSPICIOUS`** (`Transaction.Status.APPROVED`; alerts created for any rule scoring ≥ `40.0`)
- **`70.0 – 100.0` → `FRAUD`** (`Transaction.Status.FLAGGED`; alerts created + optional webhook dispatched)

### Concrete `FraudRule` Implementations

| Rule | Default Weight | Scoring Logic (`0–100`) | Alert Trigger | Admin-Tunable Parameters |
|---|---|---|---|---|
| **`AmountThresholdRule`** | `0.30` | Returns `100` if `amount >= hardCeiling` (`200,000`). Otherwise compares `ratio = amount / avgSpend`: `0` if `ratio <= 2.0`, else `min(100, ((ratio - 2.0) / 8.0) * 100)`. | Raw ≥ `40` | `weight`, `enabled`, `thresholdValue` (hard ceiling) |
| **`VelocityRule`** | `0.25` | Counts prior transactions within `±windowMinutes` (`10` min). `0` if `count <= safeCount` (`2`), else `min(100, (count - safeCount) * 25)`. | Raw ≥ `40` | `weight`, `enabled`, `thresholdValue` (`safeCount`), `windowMinutes` |
| **`LocationMismatchRule`** | `0.20` | `0` if matching `homeLocation`; `15` if matching `lastLocation` (travel continuity); `60` on sudden unfamiliar city. | Raw ≥ `40` | `weight`, `enabled` |
| **`OddHourRule`** | `0.10` | `40` if transaction hour falls inside `[startHour, endHour]` (default `1 AM–4 AM`; supports midnight wrap such as `22–3`); else `0`. | Raw ≥ `40` | `weight`, `enabled`, `thresholdValue` (start hour), `windowMinutes` (end hour) |
| **`NewDeviceRule`** | `0.15` | `0` if matching `registeredDeviceId`; `10` if previously seen in recent history; `50` if never seen for this customer. | Raw ≥ `40` | `weight`, `enabled` |

### Customer Risk Tier Enforcement
Applied inside `FraudDetectionService` after rule scoring:
- **`STANDARD`**: Uses rule engine output as-is.
- **`WATCHLIST`**: Adds `+15.0` uplift (capped at `100.0`), recomputes `RiskLevel`, and raises a `Watchlist Customer` alert if elevated.
- **`BLOCKED`**: Forces score to `100.0`, `RiskLevel.FRAUD`, `Status.FLAGGED`, and raises a `Blocked Customer` alert.

---

## Database Schema & Connection Pooling

### Entity-Relationship Diagram

```mermaid
erDiagram
    APP_USER {
        BIGINT id PK
        VARCHAR username UK
        VARCHAR password_hash
        VARCHAR full_name
        VARCHAR role
    }
    CUSTOMER {
        BIGINT id PK
        VARCHAR full_name
        VARCHAR email
        VARCHAR home_location
        VARCHAR registered_device_id
        VARCHAR risk_tier
    }
    TRANSACTION {
        BIGINT id PK
        BIGINT customer_id FK
        DECIMAL amount
        VARCHAR currency
        VARCHAR merchant
        VARCHAR location
        VARCHAR device_id
        DATETIME txn_time
        VARCHAR status
        DOUBLE risk_score
        VARCHAR risk_level
        VARCHAR reviewed_by
        DATETIME reviewed_at
        VARCHAR resolution_note
    }
    ALERT {
        BIGINT id PK
        BIGINT transaction_id FK
        VARCHAR rule_name
        VARCHAR message
        DATETIME created_at
        BOOLEAN resolved
        VARCHAR resolved_by
        DATETIME resolved_at
    }
    FRAUD_RULE_CONFIG {
        VARCHAR rule_name PK
        DOUBLE weight
        BOOLEAN enabled
        DOUBLE threshold_value
        INT window_minutes
        VARCHAR updated_by
        DATETIME updated_at
    }
    AUDIT_LOG {
        BIGINT id PK
        VARCHAR actor
        VARCHAR action
        VARCHAR target
        VARCHAR details
        DATETIME created_at
    }

    CUSTOMER ||--o{ TRANSACTION : "places"
    TRANSACTION ||--o{ ALERT : "triggers"
```

### HikariCP Pooling & `ThreadLocal` ACID Transactions (`DBConnection`)
- Reads `/db.properties` (with sensible defaults and optional test overrides via `DBConnection.configure(...)`) to initialize a `HikariDataSource` (`SentraX-HikariPool`, default `maximumPoolSize=10`, `minimumIdle=2`, prepared-statement caching enabled for MySQL).
- `DBConnection.executeInTransaction(...)` acquires a pooled connection, sets `autoCommit = false`, binds it to a `ThreadLocal`, and exposes a non-closing `java.lang.reflect.Proxy` via `DBConnection.getConnection()`. Every DAO called inside that block automatically participates in the same atomic transaction—committing on normal return, rolling back on any `Throwable`, and returning the connection cleanly to HikariCP in `finally`.

---

## Security Architecture

| Defense | Implementation | Details |
|---|---|---|
| **Password Hashing** | `PasswordUtil` (`jbcrypt`) | BCrypt cost factor `12` with random per-user salt; constant-time verification; rejects null, blank, and legacy SHA-256 hashes. |
| **Brute-Force Protection** | `LoginRateLimiter` | Tracks failures per `IP:username`; blocks for `5` minutes after `5` consecutive failed logins prior to BCrypt hashing. |
| **Session Fixation** | `LoginServlet` | Calls `req.changeSessionId()` and rotates the CSRF token on successful authentication. |
| **CSRF Protection** | `CsrfFilter` + `CsrfUtil` | 32-byte `SecureRandom` synchronizer tokens checked via constant-time `MessageDigest.isEqual` on `_csrf` form fields and `X-CSRF-Token` headers; `POST`-only logout (`GET /logout` → `405`). |
| **Role-Based Access** | `AuthFilter` | Protects all non-static routes and restricts `/admin/*` to `Role.ADMIN` (`403 Forbidden` for `ANALYST`). |
| **Security Headers** | `SecurityHeadersFilter` | Enforces `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: strict-origin-when-cross-origin`, and strict CSP (`default-src 'self'; style-src 'self'; script-src 'self'; connect-src 'self'; form-action 'self'; frame-ancestors 'none'`). |
| **XSS & CSV Injection** | `HtmlUtil` + `error.jsp` | Escapes all dynamic JSP output (`HtmlUtil.escape`), URL-encodes filter query parameters (`HtmlUtil.encodeUrlParam`), neutralizes CSV formula triggers (`=`, `+`, `-`, `@`, `\t`, `\r`), and hides internal exception messages. |
| **Audit Logging** | `AuditLogDAO` | Records `LOGIN_SUCCESS`, `LOGIN_FAILED`, `LOGIN_LOCKED`, `PASSWORD_CHANGED`, `USER_CREATED`, `USER_DELETED`, `RULE_UPDATED`, `CASE_DISPOSITION`, `ALERT_RESOLVED`, `ALERTS_BULK_RESOLVED`, `CUSTOMER_CREATED`, `CUSTOMER_TIER_UPDATED`, `BATCH_IMPORTED`, and `CSV_EXPORTED`. |

---

## Concurrency, Webhooks & Graceful Lifecycle Shutdown

- **Bounded Named Worker Pool:** `FraudDetectionService` creates a 2-thread `ExecutorService` (`sentrax-alert-worker-1`, `-2`) and tracks active futures in a `ConcurrentHashMap.newKeySet()` so callers/tests can deterministically await completion via `awaitPendingAlerts(...)`.
- **Optional Outbound Webhook (`AlertWebhookNotifier`):** When `alert.webhook.url` is configured in `db.properties` (or `-Dsentrax.alert.webhook.url`), `FRAUD` transactions trigger an asynchronous JSON `POST` via Java 11 `HttpClient` with a 3-second timeout—never delaying the analyst HTTP response.
- **Ordered Shutdown (`AppLifecycleListener`):**
  1. `contextInitialized`: Initializes `DBConnection` pool and stores the shared `FraudDetectionService` in `ServletContext`.
  2. `contextDestroyed`: Calls `service.shutdown(15, TimeUnit.SECONDS)` (draining in-flight alert inserts/webhooks with `shutdownNow()` timeout fallback) **before** calling `DBConnection.shutdown()`, preventing Tomcat thread leaks and mid-write connection errors.

---

## SOC Command Center UI/UX

- **Dual Theme System:** Defaults to **Dark SOC Command Center** (`#0b1120` obsidian canvas, glassmorphic sticky topbar with live pulse indicator, tabular numerals) with a persistent **Light Ops** toggle saved in `localStorage`.
- **Zero-Framework SVG Visualizations:**
  - Animated semi-circular **SVG Risk Score Gauge** (`0–100`) on `transactionResult.jsp` and `transactionDetail.jsp`.
  - **7-Day Transaction Volume Stacked Bar SVG** and **Rule Trigger Analytics** bars on `dashboard.jsp`.
- **Slide-Over Quick-Inspector Drawer:** Clicking `Quick View` on any dashboard row fetches `/api/transactions/detail?id=...` and lets analysts review alerts and submit CSRF-protected dispositions (`Clear Legitimate` / `Confirm Fraud`) in-place with toast notifications and live KPI updates.
- **Keyboard Shortcuts:** `/` Focus dashboard search · `N` New Transaction · `A` Alerts Console · `T` Toggle Dark/Light theme · `Esc` Close drawer.

---

## Complete Endpoint & JSON API Reference

| Route | Methods | Access | Description |
|---|---|---|---|
| `/` (`index.jsp`) | `GET` | Public | Redirects to `/dashboard` (if signed in) or `/login` |
| `/login` | `GET`, `POST` | Public | BCrypt authentication, rate limiting, session & CSRF rotation |
| `/logout` | `POST` | Authenticated | CSRF-validated session invalidation (`GET` returns `405`) |
| `/dashboard` | `GET` | Authenticated | KPIs, 7-day trend chart, search/filter/pagination, flagged queue, rule analytics |
| `/transaction/new` | `GET`, `POST` | Authenticated | Single transaction evaluation with baseline quick-fill & per-rule breakdown |
| `/transactions/import` | `GET`, `POST` | Authenticated | Bulk CSV ingestion (`customerId,amount,currency,merchant,location,deviceId`, max 200 rows) |
| `/transactions/detail` | `GET`, `POST` | Authenticated | Case inspection view + atomic disposition (`CLEARED` / `CONFIRMED_FRAUD`) |
| `/transactions/export` | `GET` | Authenticated | Filtered CSV export (`Content-Type: text/csv`) with formula-injection protection |
| `/alerts` | `GET`, `POST` | Authenticated | Open / Resolved tabs; single-alert and bulk-checkbox transactional resolution |
| `/customers`, `/customers/detail` | `GET`, `POST` | Authenticated | Customer directory, registration, Customer 360 baseline metrics, risk-tier escalation |
| `/account/password` | `GET`, `POST` | Authenticated | Self-service BCrypt password rotation |
| `/admin/users` | `GET`, `POST` | `ADMIN` only | User creation/removal, dynamic rule weight/threshold/window tuning, audit trail |
| `/api/metrics` | `GET` | Authenticated | JSON telemetry: KPI counts, `ruleTriggers`, and 7-day `dailyTrend` |
| `/api/transactions/detail` | `GET`, `POST` | Authenticated | JSON case payload (`GET`) and CSRF-protected quick disposition (`POST`) |

---

## Project Structure

```text
sentrax/
├── pom.xml                                  ← Maven WAR build (Java 11, HikariCP, jBCrypt, MySQL, JUnit 4, H2)
├── schema.sql                               ← MySQL 8 DDL (6 tables), default rule configs, demo users & history
├── PRESENTATION_GUIDE.md                    ← 16-slide PPT outline, speaker notes & presenter Q&A
├── src/main/resources/
│   └── db.properties.example                ← Template for gitignored db.properties & optional webhook URL
├── src/main/java/com/synapsecalyx/sentrax/
│   ├── model/                               ← Transaction, Customer, Alert, AppUser, RuleConfig, AuditLogEntry, RiskLevel, Role
│   ├── exception/                           ← InvalidTransactionException, FraudDetectionException
│   ├── rules/                               ← FraudRule, AbstractFraudRule + 5 rule implementations
│   ├── engine/                              ← RiskScoringEngine, FraudDetectionService, AlertWebhookNotifier
│   ├── dao/                                 ← GenericDAO<T,ID> + Transaction, Customer, Alert, AppUser, RuleConfig, AuditLog DAOs
│   ├── db/                                  ← DBConnection (HikariCP pool + ThreadLocal ACID executeInTransaction)
│   ├── util/                                ← PasswordUtil, CsrfUtil, HtmlUtil, JsonUtil, LoginRateLimiter
│   └── servlet/                             ← 13 Servlets/APIs, ServletSupport, 3 Filters, AppLifecycleListener
├── src/main/webapp/
│   ├── WEB-INF/web.xml                      ← Authoritative filter ordering, session timeout & error page
│   ├── css/style.css                        ← Dark SOC Command Center default + Light Ops theme tokens
│   ├── js/app.js                            ← Theme toggle, SVG gauges & trend chart, Quick Drawer, shortcuts, live KPIs
│   └── *.jsp / nav.jspf                     ← 11 JSP views + shared navigation bar
└── src/test/java/com/synapsecalyx/sentrax/
    ├── testsupport/                         ← TestDatabaseSupport (H2 MySQL-mode + HikariCP), ServletTestSupport
    ├── engine/                              ← RiskScoringEngineTest, AlertWebhookNotifierTest, ConcurrentFraudDetectionIntegrationTest
    ├── db/                                  ← DatabaseTransactionIntegrationTest
    ├── servlet/                             ← AuthenticationAndCsrfIntegrationTest, SecurityAndAuthFilterIntegrationTest,
    │                                           WorkflowIntegrationTest, Stage4IntegrationTest, Stage5IntegrationTest,
    │                                           Stage6IntegrationTest, EndpointAndEdgeCaseAuditTest
    └── util/                                ← PasswordUtilTest, HtmlUtilTest
```

---

## Setup, Build & Deployment

**Prerequisites:** JDK 11+, Maven 3.8+, MySQL 8.x, Apache Tomcat 9.

1. **Initialize MySQL:**
   ```bash
   mysql -u root -p < schema.sql
   ```
   Creates the `sentrax` schema, all `6` tables, default `fraud_rule_config` rows, `3` demo customers with history, and demo accounts:
   - **Analyst:** `analyst` / `analyst123` (`ANALYST`)
   - **Admin:** `admin` / `admin123` (`ADMIN`)

2. **Configure Database Connection:**
   ```powershell
   Copy-Item src\main\resources\db.properties.example src\main\resources\db.properties
   ```
   Set `db.url`, `db.user`, and `db.password` in `src/main/resources/db.properties` (and optionally `alert.webhook.url`).

3. **Build & Run Automated Tests:**
   ```bash
   mvn clean package
   ```
   Runs all `41` unit and integration tests and produces `target/sentrax.war`.

4. **Deploy to Apache Tomcat 9:**
   - Copy `target/sentrax.war` into Tomcat 9's `webapps/` folder (if redeploying over an older version, clear `work/Catalina/localhost/sentrax` so Jasper recompiles updated JSPs).
   - Start Tomcat and open:
     ```text
     http://localhost:8080/sentrax/
     ```

---

## Testing & Verification

Tests run automatically during `mvn test` or `mvn clean package` against an isolated H2 in-memory database (`MODE=MySQL`) managed by HikariCP and Servlet 4.0 `Proxy` test doubles—requiring no external database server.

| Test Suite | Coverage |
|---|---|
| `PasswordUtilTest` | BCrypt salt uniqueness, legacy SHA-256 rejection, `schema.sql` demo hash verification |
| `HtmlUtilTest` | HTML XSS escaping and CSV formula-injection neutralization |
| `RiskScoringEngineTest` | Normal, multi-anomaly, velocity burst, per-rule breakdown, and dynamic threshold/window overrides |
| `AlertWebhookNotifierTest` | Embedded JDK `HttpServer` JSON webhook delivery and disabled-state behavior |
| `DatabaseTransactionIntegrationTest` | HikariCP connection reuse, atomic multi-DAO commit, exception & FK rollbacks, isolation, nested transactions |
| `ConcurrentFraudDetectionIntegrationTest` | 8-thread concurrent scoring, velocity fraud burst, post-shutdown rejection, `AppLifecycleListener` shutdown order |
| `AuthenticationAndCsrfIntegrationTest` | CSRF validation, session ID & token rotation on login, POST-only logout |
| `SecurityAndAuthFilterIntegrationTest` | Strict CSP/security headers, `AuthFilter` RBAC (`ADMIN` vs `ANALYST`), `LoginRateLimiter` lockouts, password rotation |
| `WorkflowIntegrationTest` | Atomic case disposition, dashboard filtering/pagination, CSV export, customer & admin CRUD |
| `Stage4IntegrationTest` | Admin rule weight/enable tuning, `MetricsServlet`, `AuditLogDAO` tracking |
| `Stage5IntegrationTest` | `WATCHLIST`/`BLOCKED` customer tiers, CSV batch import with row error isolation, bulk alert resolution |
| `EndpointAndEdgeCaseAuditTest` | Full 3-filter chain across all 12 protected routes, `NaN`/`Infinity`/null/oversized input guards, midnight-wrap `OddHourRule` |

---

## Evolution from Review 1 to Final Submission

| Dimension | Review 1 Baseline | Final Production-Hardened Platform |
|---|---|---|
| **Passwords & Auth** | Unsalted SHA-256 | **BCrypt** (cost 12, random salt), `LoginRateLimiter`, session & CSRF rotation, self-service password change |
| **Database & Tx** | Unpooled `DriverManager` | **HikariCP** pooling + `ThreadLocal` **ACID transactions** (`commit`/`rollback` across DAOs) |
| **Web Security** | Basic session check | Ordered `SecurityHeadersFilter` (strict CSP) → `CsrfFilter` → `AuthFilter` (`ADMIN` RBAC), XSS & CSV escaping |
| **Threads & Lifecycle** | Unmanaged 2-thread pool | Named workers + `AppLifecycleListener` draining alert threads before pool shutdown + optional async webhook |
| **Operations & UI** | Basic light JSP tables | Dark SOC default + Light Ops toggle, SVG gauges, 7-day trend chart, Quick-Inspector drawer, Batch CSV import, Bulk triage, Customer 360 & Risk Tiers, Admin rule tuning, Audit log |
| **Test Coverage** | 3 unit tests | **41 automated unit & integration tests** across 15 test files |
