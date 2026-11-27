# SentraX — Real-Time Transaction Fraud Detection System

SentraX is a Java web application that evaluates financial transactions
against a set of weighted fraud-detection rules and gives each one a
risk score (Safe / Suspicious / Fraud). Analysts log in to a dashboard
to submit transactions, watch scores come back in real time, and
resolve the alerts that get raised automatically.

Built for the HCL GUVI hackathon (Java Web track) using core Java,
JDBC and Servlets + JSP — no Spring, no frontend framework, so the
mapping to the marking rubric below stays clear and every line of
logic is easy to walk through in a review.

## Tech stack

| Layer          | Technology                                   |
|----------------|-----------------------------------------------|
| Language       | Java 11                                        |
| Web layer      | Servlets 4.0 + JSP (Tomcat 9) + CSRF Filter   |
| Persistence    | JDBC + HikariCP + MySQL 8                      |
| Security       | BCrypt (`jbcrypt`) + Synchronizer CSRF Tokens |
| Build          | Maven                                          |
| Tests          | JUnit 4 + H2 (MySQL-mode integration tests)    |

## Architecture

```
Browser (JSP pages)
      │  HTTP
      ▼
Servlets  (LoginServlet, DashboardServlet, TransactionServlet, AlertServlet)
      │
      ▼
FraudDetectionService  ──uses──▶  RiskScoringEngine  ──runs──▶  FraudRule implementations
      │                                                          (AmountThresholdRule, VelocityRule,
      │                                                           LocationMismatchRule, OddHourRule,
      │                                                           NewDeviceRule)
      ▼
DAO layer (TransactionDAO, CustomerDAO, AlertDAO, AppUserDAO)
      │  JDBC (PreparedStatement)
      ▼
MySQL (customer, transaction, alert, app_user)
```

Each submitted transaction is validated, scored against every rule,
saved, and — if any rule fires — has its alerts written on a small
background thread pool so the analyst's page response isn't held up by
alert persistence.

## Project structure

```
sentrax/
├── pom.xml
├── schema.sql                  ← run this first, in MySQL
├── src/main/resources/
│   └── db.properties.example   ← copy to db.properties with local MySQL credentials
├── src/main/java/com/synapsecalyx/sentrax/
│   ├── model/                  ← Transaction, Customer, Alert, AppUser, RuleConfig, AuditLogEntry, RiskLevel, Role
│   ├── exception/               ← InvalidTransactionException, FraudDetectionException
│   ├── rules/                   ← FraudRule interface + AbstractFraudRule + 5 concrete rules
│   ├── engine/                  ← RiskScoringEngine (per-rule breakdown + dynamic config), FraudDetectionService,
│                                   AlertWebhookNotifier (optional async HTTP webhook)
│   ├── dao/                     ← GenericDAO<T,ID> + Transaction/Customer/Alert/AppUser/RuleConfig/AuditLog DAOs
│   ├── db/                      ← DBConnection (HikariCP pool + ACID transaction runner)
│   ├── util/                    ← PasswordUtil (BCrypt), CsrfUtil, HtmlUtil (XSS/CSV), JsonUtil, LoginRateLimiter
│   └── servlet/                 ← Login, Logout, Dashboard, Transaction, TransactionDetail, TransactionExport,
│                                   TransactionApi, BatchImport, Alert, Customer, PasswordChange, AdminUser, Metrics servlets,
│                                   SecurityHeadersFilter, CsrfFilter, AuthFilter, AppLifecycleListener
├── src/main/webapp/
│   ├── WEB-INF/web.xml          ← ordered filter chain + session/error config
│   ├── css/style.css            ← Dark SOC Command Center default + Light Ops theme tokens
│   ├── js/app.js                ← SVG gauges, 7-day trend chart, Quick-Inspector drawer, shortcuts, live KPIs
│   └── *.jsp                    ← login, dashboard, newTransaction, importTransactions, transactionResult,
│                                   transactionDetail, alerts, customers, customerDetail, changePassword,
│                                   adminUsers, error
└── src/test/java/com/synapsecalyx/sentrax/
    ├── engine/                  ← RiskScoringEngineTest, AlertWebhookNotifierTest, ConcurrentFraudDetectionIntegrationTest
    ├── db/                      ← DatabaseTransactionIntegrationTest
    ├── servlet/                 ← AuthenticationAndCsrfIntegrationTest, SecurityAndAuthFilterIntegrationTest,
    │                               WorkflowIntegrationTest, Stage4IntegrationTest, Stage5IntegrationTest, Stage6IntegrationTest
    └── util/                    ← PasswordUtilTest, HtmlUtilTest
```

## How the risk score works

Every rule looks at the new transaction plus the customer's recent
history and returns a 0–100 score. The engine combines all rule scores
using each rule's weight, caps the total at 100, and classifies it:

- **0–34 → Safe**
- **35–69 → Suspicious**
- **70–100 → Fraud** (status is set to `FLAGGED`)

| Rule                 | Weight | What it checks                                              |
|-----------------------|-------|---------------------------------------------------------------|
| Amount Threshold      | 0.30  | Amount vs. this customer's own average recent spend           |
| Transaction Velocity  | 0.25  | More than 2 transactions within a 10-minute window             |
| Location Mismatch     | 0.20  | Transaction location vs. home / last known location            |
| Odd Hour               | 0.10  | Transaction made between 1 AM–4 AM                             |
| New Device             | 0.15  | Device not previously associated with the customer             |

Adding a new rule means writing one new class that implements
`FraudRule` and adding it to the list in `RiskScoringEngine` — nothing
else in the codebase needs to change.

## Setup

**Prerequisites:** JDK 11+, Maven, MySQL 8.x, Apache Tomcat 9.

1. **Create the database**
   ```bash
   mysql -u root -p < schema.sql
   ```
   This creates the `sentrax` database, its six tables (`app_user`,
   `customer`, `transaction`, `alert`, `fraud_rule_config`, `audit_log`),
   demo logins (`analyst` / `analyst123` and `admin` / `admin123`),
   seeded fraud rule weights, and three demo customers with transaction
   history.

2. **Configure the connection**
   Copy `src/main/resources/db.properties.example` to `src/main/resources/db.properties`
   and edit it with your MySQL username, password, and optional HikariCP pool settings.

3. **Build the WAR**
   ```bash
   mvn clean package
   ```
   This produces `target/sentrax.war`.

4. **Deploy to Tomcat**
   Copy `target/sentrax.war` into Tomcat's `webapps/` folder (or deploy
   it through the Tomcat Manager app), then start Tomcat and open:
   ```
   http://localhost:8080/sentrax/
   ```

5. **Log in** with `analyst` / `analyst123` (or `admin` / `admin123` for the Admin Console), then use **New Transaction**
   to submit one (or click **Simulate Anomaly**). Inspect the per-rule
   breakdown, investigate cases from the dashboard, manage customers, or
   tune rule weights and view the audit trail in **Admin**.

6. **Run the tests**
   ```bash
   mvn test
   ```

## Marking rubric coverage (Java Web track)

| Criterion                          | Where it's demonstrated |
|------------------------------------|--------------------------|
| Problem Understanding & Solution Design | `README` architecture section; rule-based scoring engine modeling a real fraud workflow |
| Core Java Concepts | Interfaces (`FraudRule`, `GenericDAO<T,ID>`), abstract classes (`AbstractFraudRule`), inheritance (5 rule subclasses), polymorphism (engine calls every rule through one interface), custom checked/unchecked exceptions, generics, `Comparable`, enums with behavior (`RiskLevel.fromScore`), named executor thread pool with graceful shutdown |
| Database Integration (JDBC) | `DBConnection` (HikariCP pool + `executeInTransaction` ACID commit/rollback), `PreparedStatement`-based DAO layer, `schema.sql` with foreign keys |
| Servlets & Web Integration | 5 servlets (`@WebServlet` annotations + `web.xml`), `CsrfFilter` (`@WebFilter`), `AppLifecycleListener` (`@WebListener`), session-fixation protection, request dispatch to JSP, form handling |

## Production hardening & design notes

- **Salted password hashing & login protection**: `PasswordUtil` uses BCrypt (`jbcrypt`, cost 12) with per-user random salting and constant-time verification; `LoginRateLimiter` enforces temporary lockouts after repeated failed attempts.
- **Connection pooling & ACID transactions**: `DBConnection` manages a HikariCP `HikariDataSource` and provides `executeInTransaction(...)` so multi-DAO operations (like case disposition + alert closure) commit or roll back atomically.
- **CSRF, XSS & header protection**: `SecurityHeadersFilter`, `CsrfFilter`, `AuthFilter`, `CsrfUtil`, and `HtmlUtil` enforce strict CSP/frame headers, synchronizer CSRF tokens on state-changing requests, role-based access (`ANALYST`/`ADMIN`), HTML escaping, and CSV formula-injection protection.
- **Lifecycle & thread shutdown**: `AppLifecycleListener` awaits termination of background alert worker threads in `FraudDetectionService` before closing the HikariCP pool on container undeploy.
- **Configurable rules, audit trail & telemetry**: Admins can toggle rules and adjust weights live (`RuleConfigDAO`), inspect security/compliance events (`AuditLogDAO`), and analysts can export filtered CSVs or enable live KPI polling via `/api/metrics`.
- **Batch ingestion, bulk triage & customer risk tiers**: Analysts can import comma-separated transaction batches (`/transactions/import`), bulk-resolve open alerts atomically, view per-rule trigger analytics, and escalate customers across `STANDARD`, `WATCHLIST`, and `BLOCKED` tiers.
- **SOC Command Center UI & real-time integrations**: Dark SOC default theme with Light Ops toggle, animated SVG risk gauges, 7-day trend chart, slide-over Quick-Inspector drawer (`/api/transactions/detail`), keyboard shortcuts, editable rule thresholds/windows, and optional async webhook notifications (`alert.webhook.url`).
