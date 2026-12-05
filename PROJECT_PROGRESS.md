# PayFlow: Project Progress

_Last updated: 2026-12-05_

## Status at a glance
| Item | Value |
|---|---|
| Current milestone | **M5 in progress.** Implementation stages A–E done and pushed (2026-12-05); the MySQL verification stage F waits on the binary-logging pre-flight (see Open questions). M6 not started |
| Repository | Initialized 2026-12-05 at `PayFlow/`, branch `main`, remote `origin` → `github.com/nitya098/PayFlow-Faculty-Salary-Management-System` |
| Last M4 commit | `53c6612`: `docs: record Milestone 4 backend initialization`, pushed to `origin/main` on 2026-12-05. Last M4 code commit: `675d20d` (`test(backend): add application context startup test`). A commit never records its own hash; each progress update records the hashes before it |
| Code written | Backend skeleton (M4) plus the M5 database layer: dev/test/prod profiles, Flyway migrations V1–V6 (21 tables and seed data) and the MySQL-only V100–V101, 75 automated tests on H2, and the MySQL verification harness. No business logic or entities |

## Milestones
| # | Milestone | Status |
|---|---|---|
| M1 | Requirements clarification and engineering decisions | ✅ Done (approved 2026-12-04) |
| M2 | Database design | ✅ **COMPLETED / APPROVED**: Database Design v3.2 (21 tables), approved 2026-12-04 |
| M3 | API specification and project structure | ✅ **COMPLETED / APPROVED**, 2026-12-05: API specification v1.1 (87 endpoints) + project structure v1.0 |
| M4 | Initialize repo, Spring Boot backend (3.5.x) and Git | ✅ **COMPLETED**, 2026-12-05: Spring Boot 3.5.16 on Java 17, Maven Wrapper, startup test passing, `clean verify` green |
| M5 | MySQL / H2 profiles, Flyway, connectivity test | 🔶 Stages A–E done; MySQL verification (stage F) pending |
| M6 | Entities, repositories, DTOs, exception handling | ⏳ |
| M7 | Authentication: sessions, CSRF, activation, reset, Higher Admin bootstrap | ⏳ |
| M8 | Account management: Admin and Faculty creation, deactivation and reactivation, profile requests | ⏳ |
| M9 | Salary policy versions and salary revisions with approval | ⏳ |
| M10 | LOP records and correction requests | ⏳ |
| M11 | Payroll preparation, submission, approval, resubmission | ⏳ |
| M12 | Salary slips (PDF), history, notifications, audit logs | ⏳ |
| M13 | Dashboards, reports, PDF and XLSX export | ⏳ |
| M14 | React app setup (Vite, Tailwind, router, Axios, proxy) | ⏳ |
| M15–M19 | Frontend by role, integration and end-to-end testing | ⏳ |
| M20 | Final fixes, README, API docs, GitHub readiness | ⏳ |

(The roadmap is revised for the PayFlow scope. Backend milestones come before frontend milestones, as in the original plan.)

## Decision log
See `docs/REQUIREMENTS.md` §21 for the full list. In short:
- D1: MySQL 8 for the app and H2 for tests (Spring profiles).
- Q1 to Q10 and assumptions A1 to A13 approved on 2026-12-04.
- M2-1 to M2-7 and corrections A to C (database review) approved on 2026-12-04.
- **Visibility decisions (approved 2026-12-05, recorded in `docs/API_SPECIFICATION.md` §21):**
  - **VD-1:** Faculty members cannot see payroll rejection reasons. They see the status "Under correction" and receive a notification.
  - **VD-2:** The Higher Admin cannot directly edit Admin details. Admins submit profile-change requests, which the Higher Admin approves or rejects.
  - **VD-3:** The Higher Admin has read-only access to LOP records and LOP correction requests. Only Admins edit LOP records and decide correction requests.
- Rejected and never to be reintroduced: JWT, bank simulation, payment failures or retries, a Department field, an Employment Type field, department-wise reports.

## Milestone 2 history
- v1 (2026-12-04): 19 tables proposed, with 7 open items.
- v2 (2026-12-04): Nitya's decisions applied. Added `employment_periods`, `payroll_batch_items` (replaces `payroll_batch_exclusions`) and `payroll_deferrals`. Added the WITHDRAWN and SUPERSEDED revision statuses, batch processing status and recovery. Reactivation remarks are optional. 21 tables. The structure and reconciliations were approved.
- v3 (2026-12-04):
  - Deterministic batch recovery: frozen inputs and a reservation on `payroll_batch_items`; month rule checked only at submission.
  - The initial employment period is created in the Create Faculty transaction.
  - Scheduled-change processor (§2.7), with the `VOIDED` state and a reactivation guard.
  - No table added or removed: still 21.
- v3.1 (2026-12-04): reactivation scheduling guard (payroll-aware, at scheduling only) separated from application-time validation (no payroll checks). Added `account_status_changes.basis_period_id`. SUCCESSFUL rule reworded. Still 21 tables.
- v3.2 (2026-12-04): projection lifecycle defined (projected only while SCHEDULED, replaced by its real period when APPLIED, removed when VOIDED). VOIDED → QUEUED items excluded via fingerprint mismatch, materialized entitlements flagged but not modified. Header now references REQUIREMENTS v1.3.1. No schema change; still 21 tables.

## Milestone 3 record (2026-12-04)
- **Inspected:**
  - `docs/REQUIREMENTS.md` v1.3.1, `docs/DATABASE_DESIGN.md` v3.2 and this file.
  - The PayFlow Git repository doesn't exist yet; it is created in M4. No local project folder was connected to this session, so nothing on the local disk was inspected.
- **Deliverables created:**
  - `docs/API_SPECIFICATION.md` v1.0: **87 endpoints**, conventions, error catalogue, authorization matrix, traceability, consistency review, verified versions.
  - `docs/PROJECT_STRUCTURE.md` v1.0: backend and frontend trees by feature, layer rules, profiles, migrations plan, test layout, feature alignment table.
- **Directory skeleton:** deliberately **not** created yet. Spring Initializr (M4) and `npm create vite` (M14) generate the base structure, and Git doesn't track empty folders.
- **Decisions made (API-level, no database impact):**
  - JSON money as strings.
  - RFC 9457 Problem Details errors with a stable `code`.
  - Cookie-based CSRF (`XSRF-TOKEN` → `X-XSRF-TOKEN`).
  - Vite proxy in dev (no CORS); CORS allow-list in prod.
  - `Idempotency-Key` required on payroll submissions.
  - An ineligible *individual* submission returns 409 and isn't stored as a batch.
  - LOP edit is blocked while a correction request is pending.
  - In-memory login throttle.
  - Ownership violations return 404.
- **Verified versions:**
  - Backend: Spring Boot 3.5.16, springdoc 2.10.1, OpenPDF 2.0.6 (2.1+ needs Java 21), Apache POI 5.5.1.
  - Frontend: Vite 8.4.1, React 19.3.1, React Router 8.5.3, Tailwind 4.3.5, Axios 1.22.0, lucide-react 1.87.0, Recharts 3.11.3, Vitest 5.1.2. All compatible with Node 26.
- **Database design:** v3.2 is **unchanged**. No table, column or constraint was added.
- **Inconsistencies found:** none that require a database change. Note: `DATABASE_DESIGN.md` describes an individual submission as a "batch of 1"; the API stores it only when eligible (no schema impact).

## Repository initialization record (2026-12-05)
- Created `PayFlow/` inside `MINI PROJECT`. The existing IntelliJ `.idea` folder stays outside the repository.
- `git init -b main`; the five planning documents were **copied** from Downloads (originals unchanged).
- Only the outdated approval-status lines in `docs/DATABASE_DESIGN.md` and `docs/PROJECT_STRUCTURE.md` were corrected. No technical content changed.
- Added `.gitignore` (Spring Boot, Maven, React, Node.js, IntelliJ, environment files and secrets), `README.md`, and `backend/.gitkeep` and `frontend/.gitkeep`.
- Staged files were inspected before committing: 9 files, no secrets, generated files or IDE files.
- Initial commit `3793f16` pushed to `origin/main` and verified against GitHub.
- This is the repository part of M4 only. The Spring Boot backend has **not** been generated.

## Open questions
- **OQ-M5-1 (open, Nitya to decide):** MySQL binary logging. Both local MySQL servers (`MySQL80` on port 3307 and `MySQL267`, MySQL Server 26.7, on port 3306) have `log-bin` set in `my.ini` and no `log_bin_trust_function_creators` setting (default OFF), and no persisted override exists. If the read-only pre-flight confirms `@@log_bin = 1` and `@@log_bin_trust_function_creators = 0`, V100 would be refused with error 1419, so stage F stops before the first start. Nothing has been changed. The pre-flight needs Nitya's admin account; it has not been run.
- **OQ-M5-2 (open):** which local server M5 verifies against. The approved plan names MySQL 8.0; on this machine 8.0 listens on 3307, while `.env.example`'s URL (`localhost:3306`) reaches the 26.7 server.
- OQ-1 to OQ-3 were resolved on 2026-12-05 as VD-1 to VD-3 (see the decision log).

## Milestone 4 record (started and completed 2026-12-05)
- **Versions (confirmed by the build):** Spring Boot **3.5.16** (parent POM), Java **17.0.12** (`release 17`), Maven Wrapper **3.3.4** running Maven **3.9.16**. Source encoding UTF-8.
- **Coordinates:** `groupId` `com.payflow`, `artifactId` `payflow-backend`, root package `com.payflow`, main class `PayFlowApplication`.
- **How it was generated:** start.spring.io no longer generates Spring Boot 3.5.x (it rejects `bootVersion=3.5.16` and offers only 4.x). The project was generated there and the parent was pinned to 3.5.16 before the first build; Spring Boot 4 was never built. The wrapper's Maven was set to 3.9.16 (the 3.9 line Spring Boot 3.5 is built and tested with) instead of Initializr's default 3.10.2.
- **Dependencies (M4 scope only):** `spring-boot-starter`, `spring-boot-starter-test`. Web, Security, JPA, Validation, Mail, Flyway, MySQL, H2, springdoc, OpenPDF and POI are added in the milestones that use them (versions per `docs/API_SPECIFICATION.md` §22).
- **Files:** `backend/pom.xml`, `backend/mvnw`, `backend/mvnw.cmd`, `backend/.mvn/wrapper/maven-wrapper.properties`, `backend/src/main/java/com/payflow/PayFlowApplication.java`, `backend/src/main/resources/application.yml`, `backend/src/test/java/com/payflow/PayFlowApplicationTests.java`, root `.gitattributes` (`mvnw` → LF, `*.cmd` → CRLF). `backend/.gitkeep` removed.
- **Verification (actual results):**
  - `.\mvnw.cmd spring-boot:run`: `Started PayFlowApplication in 0.93 seconds`; no database needed.
  - `.\mvnw.cmd test`: Tests run: 1, Failures: 0, Errors: 0, Skipped: 0. BUILD SUCCESS.
  - `.\mvnw.cmd clean verify`: same test result, jar `payflow-backend-0.0.1-SNAPSHOT.jar` repackaged by spring-boot 3.5.16. BUILD SUCCESS.
- **Commits (all pushed to `origin/main` and verified against GitHub):**
  - `985480d` chore(backend): initialize Spring Boot Maven project
  - `0d192cd` chore(backend): add base application configuration
  - `675d20d` test(backend): add application context startup test
  - `53c6612` docs: record Milestone 4 backend initialization
- **Known issues / notes:**
  - `JAVA_HOME` is not set on this machine. Builds work because `java` 17 is on PATH, but setting `JAVA_HOME=C:\Program Files\Java\jdk-17` is recommended (IntelliJ uses its own JDK setting).
  - Maven prints harmless `[INFO] Artifact ... cached from a remote repository ID that is unavailable` lines because the local `~/.m2` cache was filled by other projects. They don't affect the build.
  - `.env.example` (planned at the repo root) is deferred to M5, when the first environment variables are actually read.
  - The GitHub repository is intentionally **public** (Nitya's decision, 2026-12-05).
- **Remaining M4 tasks:** none.

## Current milestone
**M5: MySQL / H2 profiles, Flyway and the 21-table schema.** The M5 plan (revision 3.4) and Database Design v3.3 were approved by Nitya on 2026-12-05. The full M5 record is added when stage F (MySQL verification) has passed.

Progress so far (all commits pushed to `origin/main` and checked against GitHub):
- **A. Documents:** `3658e6f` docs: correct M4 progress record; `783975a` docs: update database design to v3.3 (status APPROVED).
- **B. Configuration:** `24b8808` build(backend): add database dependencies and dev/test/prod profiles (Flyway 11.7.2, MySQL Connector/J 9.7.0, H2 2.3.232 test-only, `.env.example`); `8baf90f` test(backend): verify missing database credentials fail clearly.
- **C. Schema:** `9a61fea`, `e249a2c`, `003b260`, `4eb691c`, `be27e7b` feat(db): V1–V5 (21 tables); `7084777` V6 seed (policy v1, Employee ID counter).
- **D. Tests:** `42f28b7` test(db): add schema constraint and migration history tests; `515137e` feat(db): add MySQL-only immutability triggers and phone check (V100, V101), checked statement by statement with Flyway's own MySQL parser.
- **E. Harness and docs:** `3dcae8f` test(db): add MySQL verification harness and account scripts (24 checks, `MySqlVerificationIT`); `fd6b9a4` docs: add database setup and MySQL verification instructions.
- **Results (actual):** `.\mvnw.cmd test`: Tests run: 75, Failures: 0, Errors: 0, Skipped: 0. `.\mvnw.cmd clean verify`: same, BUILD SUCCESS; the jar holds the 8 migrations, Flyway and the MySQL driver, and no `h2-*.jar`. `MySqlVerificationIT` without the switch: 24 skipped.
- **Implementation notes for the final record:**
  - MySQL and H2 accept a CHECK whose condition is UNKNOWN, so every marker condition is written `m IS NOT NULL AND m = 'Y'`.
  - Marker 7 has its own tie CHECK `ck_payroll_batch_items_reservation_marker`, so the approved QUEUED CHECK stays verbatim.
  - The audit role list is `ck_audit_logs_actor_role_value`; the 10A actor rule is `ck_audit_logs_actor_role`.
  - `RequiredDatabaseSettings` (registered in `META-INF/spring.factories`) makes a missing `PAYFLOW_DB_*` value fail at start-up before any bean is created, naming the variable.
  - Flyway 11 on H2 writes one extra history row (rank -1, type `TABLE`) when it creates the history table; MySQL does not (checked in the Flyway source). The H2 history test accounts for it; the MySQL harness expects exactly 8 `SQL` rows.
- **Remaining:** stage F (Nitya's manual MySQL run, plan section 8.2, steps 1–9), then the M5 record.

## Documents
- `docs/REQUIREMENTS.md`: finalized requirements v1.3.1
- `docs/DATABASE_DESIGN.md`: approved database design v3.3 (approved 2026-12-05 during M5; v3.2 was the M2 approval)
- `docs/API_SPECIFICATION.md`: approved v1.1 (87 endpoints, visibility decisions VD-1 to VD-3)
- `docs/PROJECT_STRUCTURE.md`: approved v1.0
