# PayFlow: Database Design (Milestone 2, revision 3.3, approved)

**Status:** APPROVED (v3.3, approved by Nitya on 2026-12-05 during Milestone 5). v3.3 adds only those two changes: a frozen resubmission correction note on `payroll_batch_items`, and the anonymous actor for failed logins (§18). v3.2 was APPROVED on 2026-12-04. v3.1 separated the reactivation *scheduling guard* from *application-time validation* (§16). v3.2 defines the projection lifecycle of a scheduled reactivation (§17). This includes Nitya's §14 decisions 1–7, corrections A–C (v2) and the three targeted corrections from the v2 review (v3: deterministic batch recovery, initial employment period, scheduled reactivation processing). Approved by Nitya on 2026-12-04 (Milestone 2). No entities, migrations or database have been created.
**Targets:** MySQL 8.0 (application) and H2 in MySQL mode (tests). Flyway manages the schema.
**Based on:** `docs/REQUIREMENTS.md` v1.3.1.

---

## 0. Conventions (and why)

| Convention | Choice | Why |
|---|---|---|
| Primary keys | `id BIGINT AUTO_INCREMENT` | Simple, fast and JPA-friendly. Business identifiers (Employee ID, slip number) are separate columns, so they can follow their own format rules |
| Money | `DECIMAL(12,2)` ↔ `BigDecimal` | Exact decimal arithmetic. Floating point can't represent 0.1 exactly |
| Percentages | `DECIMAL(5,2)`, `CHECK 0–100` | For example 20.00 means 20% |
| Enum-like values | `VARCHAR(30)` + `CHECK (col IN (...))`, mapped with JPA `EnumType.STRING` | Readable in Workbench, works on both MySQL and H2, and adding a value is just a migration. MySQL's `ENUM` type is avoided because H2 handles it differently |
| Dates and times | `DATE` for business dates. `DATETIME(6)` stored in **UTC** for timestamps | Business rules such as "current month" or "not in the past" are evaluated in a configurable business time zone, **Asia/Kolkata** |
| Optimistic locking | `version BIGINT` on rows that change status | Two people editing the same row: the second save fails cleanly instead of silently overwriting the first |
| Immutability | Snapshot rows have no update path in the app. In MySQL, triggers also reject `UPDATE`/`DELETE` (see §10) | Slips, attempts, policies and audit logs must never change |
| "Only one X at a time" | The **marker-column pattern** (explained below) | MySQL has no partial or filtered unique indexes |

### The marker-column pattern
Sometimes we need a rule like "only one *pending* revision per faculty", while any number of *rejected* revisions is fine.
- PostgreSQL would use a partial unique index, `WHERE status='PENDING'`. MySQL doesn't have one.
- Instead, we add a nullable column such as `pending_marker CHAR(1)` and a `UNIQUE(faculty_id, pending_marker)` constraint.
- The service sets the marker to `'Y'` while the row is pending and back to `NULL` when it is decided.
- A unique index allows any number of NULLs but only one `'Y'` per faculty. So the database itself refuses a second pending row, even if two requests arrive at the same millisecond.
- A `CHECK` ties the marker to the status, so they can't disagree.

---

## 1. Table list

| # | Table | Responsibility |
|---|---|---|
| 1 | `users` | Every login account (Faculty, Admin, Higher Admin): identity, credentials, role, account state |
| 2 | `faculty` | Faculty-only data: Employee ID, DOB, address, designation, joining date, current employment status |
| 3 | `employment_periods` | **(new in v2)** Each continuous stretch of employment: joining → deactivation, then reactivation → … |
| 4 | `employee_id_counter` | One-row counter that hands out Employee IDs safely |
| 5 | `account_tokens` | Activation and password-reset tokens (hashed, single-use, time-limited) |
| 6 | `account_status_changes` | Deactivation and reactivation history, including scheduled future-dated changes |
| 7 | `profile_change_requests` | Requests to change a user's official details, and their decision |
| 8 | `profile_change_items` | One row per field in a request (old value → proposed value) |
| 9 | `salary_policy_versions` | Versioned HRA / DA / Other / PF / PT percentages with effective dates |
| 10 | `salary_revisions` | Every proposed salary structure (initial or revision) with calculated amounts, approval state and history |
| 11 | `lop_records` | Official unpaid days per faculty per month |
| 12 | `lop_correction_requests` | Faculty requests to correct unpaid days, and their decision |
| 13 | `payroll_batches` | One row per payroll submission action (individual = batch of 1), with **processing status** and summary counts |
| 14 | `payroll_batch_items` | **(new in v2, replaces `payroll_batch_exclusions`)** One row per faculty selected in a batch: queued → submitted or excluded (with reason). In v3 it also holds the **frozen calculation inputs** and a **reservation** on the faculty-month, so recovery is deterministic |
| 15 | `payroll_deferrals` | **(new in v2)** Proof that a month's payroll was blocked by a pending same-month revision. The *only* thing that allows a past-month first submission |
| 16 | `payroll_entitlements` | **One logical salary entitlement per faculty per month.** The duplicate-payment guard |
| 17 | `payroll_attempts` | Each submission of an entitlement (immutable salary snapshot) and its approval or rejection |
| 18 | `payroll_attempt_periods` | 1 or 2 salary periods inside an attempt (split months), with per-period components |
| 19 | `salary_slips` | Immutable PDF slip generated at approval |
| 20 | `notifications` | In-app notifications per user |
| 21 | `audit_logs` | Append-only audit trail |

There are **no tables for sessions or rate limiting.** Sessions are in-memory Spring Security sessions, controlled through `users.session_version` (§9). Rate limiting is in memory, as approved.

### Relationship overview

```
users 1 ── 0..1 faculty                 (only FACULTY users have a faculty row)
faculty 1 ── 1..* employment_periods   (≥ 1 from creation; at most 1 open)
employment_periods * ── 0..1 account_status_changes   (started_by / ended_by, each UNIQUE)
users 1 ── * account_tokens
users 1 ── * account_status_changes     (subject) ; users 1 ── * (actor)
users 1 ── * profile_change_requests (target) 1 ── * profile_change_items
salary_policy_versions 1 ── * salary_revisions
faculty 1 ── * salary_revisions
faculty 1 ── * lop_records 1 ── * lop_correction_requests
faculty 1 ── * payroll_entitlements 1 ── 1..* payroll_attempts 1 ── 1..2 payroll_attempt_periods
payroll_batches 1 ── * payroll_batch_items ── 0..1 payroll_attempts
payroll_batch_items * ── 0..1 lop_records, 0..2 salary_revisions (p1/p2), 0..1 payroll_deferrals, 0..1 payroll_entitlements (expected, resubmission)   (frozen inputs)
faculty 1 ── * payroll_deferrals 0..1 ── 0..1 payroll_entitlements
salary_revisions 1 ── 0..1 payroll_deferrals      (the revision that caused the block)
payroll_attempt_periods * ── 1 salary_revisions   (which structure was used)
payroll_attempts * ── 0..1 lop_records            (which LOP record was used)
payroll_entitlements 1 ── 0..1 salary_slips ── 1 payroll_attempts (the approved one)
users 1 ── * notifications ; users 1 ── * audit_logs (actor)
```

---

## 2. Identity and accounts

### 2.1 `users`
| Column | Type | Null | Notes |
|---|---|---|---|
| id | BIGINT | PK | |
| email | VARCHAR(254) | no | Exactly as typed, for display |
| email_normalized | VARCHAR(254) | no | `lower(trim(email))`. **UNIQUE** → case-insensitive, global uniqueness |
| password_hash | VARCHAR(100) | yes | BCrypt hash. NULL until the account is activated |
| role | VARCHAR(20) | no | CHECK IN (`FACULTY`,`ADMIN`,`HIGHER_ADMIN`) |
| higher_admin_marker | CHAR(1) | yes | Marker pattern: `'Y'` only for the Higher Admin. **UNIQUE** → at most one |
| first_name | VARCHAR(60) | no | |
| last_name | VARCHAR(60) | no | |
| phone | CHAR(10) | no | Indian mobile: 10 digits starting with 6–9. Validated in the backend. The DB CHECK `phone REGEXP '^[6-9][0-9]{9}$'` lives in the MySQL-only migration (§10), because H2's regex syntax differs. The same four fields (name, email, phone) are used for **all** roles. Admin and Higher Admin have no DOB, address or designation |
| account_status | VARCHAR(20) | no | CHECK IN (`CREATED`,`INVITED`,`ACTIVE`,`DEACTIVATED`) |
| session_version | INT | no | Default 0. Increased to invalidate all sessions (§9) |
| activated_at | DATETIME(6) | yes | |
| last_login_at | DATETIME(6) | yes | |
| created_by_user_id | BIGINT | yes | FK → users. NULL only for the bootstrap Higher Admin |
| created_at, updated_at | DATETIME(6) | no | |
| version | BIGINT | no | Optimistic lock |

**Constraints**
- `UNIQUE(email_normalized)` gives the "An account with this email address already exists…" error, even under concurrent creation.
- `UNIQUE(higher_admin_marker)`, plus `CHECK ((role='HIGHER_ADMIN' AND higher_admin_marker='Y') OR (role<>'HIGHER_ADMIN' AND higher_admin_marker IS NULL))`. Together they mean **at most one Higher Admin.** The bootstrap step makes sure there is **at least one**, so there is exactly one. The app has no endpoint that creates a HIGHER_ADMIN.
- Account status lifecycle:
  - `CREATED → INVITED` when the activation link is issued. For Faculty, that happens only after initial salary approval.
  - `INVITED → ACTIVE` when the user sets a password.
  - `ACTIVE` or `INVITED → DEACTIVATED`.
  - On reactivation, `DEACTIVATED → ACTIVE` if a password was ever set. Otherwise `DEACTIVATED → INVITED`, and a fresh activation link is issued.
- Login requires `account_status='ACTIVE'`.

### 2.2 `faculty`
| Column | Type | Null | Notes |
|---|---|---|---|
| id | BIGINT | PK | Referenced by all salary and payroll tables |
| user_id | BIGINT | no | FK → users, **UNIQUE** (1:1) |
| employee_number | INT | no | **UNIQUE**. The raw sequence value (1, 2, …) |
| employee_id | VARCHAR(10) | no | **UNIQUE**. Formatted `001`, …, `1000`. Never updated |
| date_of_birth | DATE | no | Not in the future (backend) |
| residential_address | VARCHAR(500) | no | |
| designation | VARCHAR(30) | no | CHECK IN (`HOD`,`ASSOCIATE_PROFESSOR`,`ASSISTANT_PROFESSOR`,`LAB_ASSISTANT`) |
| date_of_joining | DATE | no | Not in the future |
| employment_status | VARCHAR(10) | no | CHECK IN (`ACTIVE`,`INACTIVE`). Always ACTIVE on insert. A convenience flag mirroring the open employment period |
| initial_salary_approved | BOOLEAN | no | Default false. Once true, `date_of_joining` is **locked** (decision 7) |
| version, created_at, updated_at | | | |

- **Index:** `(last_name, first_name)` on users and `(date_of_birth)` on faculty, for the duplicate-faculty warning (a lookup only; it never blocks creation).
- Department and employment type are deliberately absent.
- **Changing Date of Joining** (decision 7) is allowed only through the profile-change workflow, and only while `initial_salary_approved = false`. In the approval transaction:
  - `faculty.date_of_joining` and the first employment period's `start_date` are updated.
  - The pending INITIAL proposal is **not edited in place**, because correction C forbids silently changing a proposal. It is marked `SUPERSEDED`, with the reason "Date of Joining changed".
  - A new pending INITIAL proposal is created with the same Basic Pay, the new effective date (= new DOJ), and the policy version in force on the new DOJ.
  - Both rows stay in history, and the Higher Admin is notified that a fresh proposal is waiting.

### 2.3 `employment_periods` (new in v2)
| Column | Type | Null | Notes |
|---|---|---|---|
| id | BIGINT | PK | |
| faculty_id | BIGINT | no | FK → faculty |
| start_date | DATE | no | First eligible day, **inclusive**. Date of Joining for the first period, reactivation effective date for later ones |
| end_date | DATE | yes | Last eligible day, **inclusive**. NULL = still employed |
| started_by_change_id | BIGINT | yes | FK → account_status_changes (the reactivation). **UNIQUE**: one reactivation can open at most one period. NULL for the joining period |
| ended_by_change_id | BIGINT | yes | FK → account_status_changes (the deactivation). **UNIQUE** |
| open_marker | CHAR(1) | yes | `'Y'` while `end_date IS NULL`. `UNIQUE(faculty_id, open_marker)` → at most one open period |

- `CHECK (end_date IS NULL OR end_date >= start_date)`.
- `CHECK ((end_date IS NULL AND open_marker = 'Y') OR (end_date IS NOT NULL AND open_marker IS NULL))`. The marker can't disagree with the end date.
- `UNIQUE(faculty_id, start_date)`.
- The service guarantees that a new period starts after the previous one ends.

**Initial period (correction 2, v3).** The **Create Faculty** transaction (§11) inserts the first period together with the faculty record:
- `start_date = date_of_joining`
- `end_date = NULL`
- `started_by_change_id = NULL`
- `open_marker = 'Y'`

The counter update, `users`, `faculty`, this period and the audit row commit together or not at all. So **no Faculty member can exist without an employment period**, and every new Faculty member has exactly one open period.

**Invariants**
- At most one open period per Faculty member, always. The database enforces this.
- An employed Faculty member with no deactivation scheduled has **exactly one** open period.
- While a deactivation is scheduled, the latest period carries its future `end_date`, so there are 0 open periods.
- After a reactivation is applied, there is exactly one open period again.
- A DOJ change (decision 7) updates the `start_date` of this first period, in the same transaction.

**Why a separate table?** A single `employment_end_date` column (v1) can't describe someone who left in March and came back in July. With periods, **eligible days in a month** are simply the overlap between the month and the faculty member's periods:
- Joining month: from DOJ (inclusive).
- Exit month: up to the last eligible day (inclusive).
- Reactivation month: from the reactivation date (inclusive).

### 2.4 `employee_id_counter`
| Column | Type | Notes |
|---|---|---|
| id | TINYINT | PK, CHECK (id = 1). A single row |
| next_value | INT | Starts at 1 |

Creating a faculty member runs `SELECT … FOR UPDATE` on this row, uses `next_value`, then increments it, all in the same transaction as the `users` and `faculty` inserts.
- **Never reused:** the counter only goes up. If the transaction rolls back, the increment rolls back with it, so no gaps appear either.
- **Concurrent creations queue on the row lock.** The `UNIQUE(employee_number)` constraint is the final safety net.

### 2.5 `account_tokens`
| Column | Type | Null | Notes |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | no | FK → users |
| token_type | VARCHAR(20) | no | CHECK IN (`ACTIVATION`,`PASSWORD_RESET`). The Higher Admin's one-time setup link is an `ACTIVATION` token |
| token_hash | CHAR(64) | no | **UNIQUE**. SHA-256 of the random token. The raw token exists only in the email link, so a database leak can't be used to log in |
| expires_at | DATETIME(6) | no | Suggested: activation 48 h, reset 30 min (configurable) |
| used_at | DATETIME(6) | yes | Set once |
| revoked_at | DATETIME(6) | yes | Set when a newer token of the same type is issued, or on deactivation |
| created_at | DATETIME(6) | no | |

- **Single use:** `UPDATE … SET used_at=now WHERE id=? AND used_at IS NULL AND revoked_at IS NULL AND expires_at>now`. Exactly one request can win, so a double-clicked link can't be used twice.
- Admins can resend an expired activation link. The new token revokes the old one.

### 2.6 `account_status_changes`
| Column | Type | Null | Notes |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | no | FK → users (the account changed) |
| change_type | VARCHAR(15) | no | CHECK IN (`DEACTIVATION`,`REACTIVATION`) |
| reason_code | VARCHAR(20) | yes | CHECK IN (`RESIGNED`,`RETIRED`,`CONTRACT_ENDED`,`TERMINATED`,`TRANSFERRED`,`OTHER`). Required for deactivation. The service enforces the role-specific list (Faculty: no TRANSFERRED; Admin: no RETIRED or CONTRACT_ENDED) |
| effective_date | DATE | no | Today or later, for both kinds. Deactivation: the **last** eligible day (inclusive). Reactivation: the **first** eligible day (inclusive) |
| remarks | VARCHAR(500) | yes | **Optional** for every change, including reactivations (correction B) |
| state | VARCHAR(10) | no | CHECK IN (`SCHEDULED`,`APPLIED`,`VOIDED`) |
| applied_at | DATETIME(6) | yes | Set when APPLIED |
| voided_at | DATETIME(6) | yes | Set when VOIDED |
| void_reason | VARCHAR(500) | yes | CHECK: required when VOIDED. Why the processor refused to apply it |
| basis_period_id | BIGINT | yes | **v3.1.** Reactivations of Faculty only: FK → employment_periods. The closed period this reactivation follows, captured at scheduling. Used to detect out-of-band changes to employment history when the reactivation is applied |
| actor_user_id | BIGINT | no | FK → users |
| created_at | DATETIME(6) | no | |
| scheduled_marker | CHAR(1) | yes | `'Y'` while SCHEDULED. `UNIQUE(user_id, scheduled_marker)`, so at most one pending scheduled change per user |

**When a deactivation is scheduled** (by the Faculty member's or Admin's effective date *E*):
- The open employment period gets `end_date = E` immediately, so payroll calculations see the shortened month at once.
- The **login block** is applied at the start of *E + 1* by a daily job, with a check at login as a backup. Applying it sets `users.account_status=DEACTIVATED` and `faculty.employment_status=INACTIVE`, revokes tokens, and increases `session_version`.

**Deactivation guard for Faculty (decision 5).** This is checked under the faculty row lock, against the entitlement of the month containing *E*:
| Entitlement for that month | Rule |
|---|---|
| None | Normal rules (today or later) |
| `PENDING_APPROVAL` | **Refused** until the Higher Admin decides |
| `SUCCESSFUL` | *E* must be **on or after the last calendar day** of that month (no overpayment) |
| `REJECTED` | Allowed. A later resubmission recalculates using the shortened employment period |

The same check runs for any later month that already has an entitlement. It can't occur in practice, because entitlements only exist for the current month or a deferred past month.
- **v3:** a **QUEUED batch item** for that month (§6.2) is treated exactly like `PENDING_APPROVAL`. Deactivation is refused until the batch finishes, which normally takes seconds.

**Reactivation (decision 4)**, effective on day *R* (today or later). There are **two separate checks**, at two different moments (v3.1):

| | **A. Scheduling guard** | **B. Application-time validation** (§2.7) |
|---|---|---|
| When | Once, when the Higher Admin schedules the reactivation | When the processor applies it, on or after *R* |
| Question | "Would adding employment from *R* make month(*R*)'s **existing** payroll inconsistent?" | "Is this scheduled change still applicable, or has a genuine out-of-band change invalidated it?" |
| Looks at payroll state? | **Yes** | **No.** Payroll created after scheduling already includes the reactivation (projection), so it can never be a reason to void it |

**Scheduling a reactivation** (Higher Admin, under the user and faculty row locks):
1. Insert an `account_status_changes` row (`REACTIVATION`, `SCHEDULED`) with `basis_period_id` = the faculty member's latest, closed employment period.
2. No employment period is created yet; it is opened when the reactivation is **applied** (§2.7).
3. **Payroll projection and its lifecycle (v3.2).** There is one rule for computing a Faculty member's **employed date ranges**. Every payroll eligibility calculation and every employment-fingerprint computation, whether at capture or at verification (§6.2), uses it:

   > Employed ranges = all `employment_periods` rows **plus**, for a reactivation whose `account_status_changes.state = 'SCHEDULED'` (and only then), a projected range from its *R* onward.

   The projection depends **only** on the reactivation's current `state`:

   | Reactivation `state` | Included in eligibility and fingerprints? | Effect on employed ranges |
   |---|---|---|
   | `SCHEDULED` | **Yes**, as a projection from *R* | Ranges include *R* onward |
   | `APPLIED` | No longer projected. Its real `employment_periods` row (start = original *R*) is counted instead | **Identical** to the projection, so eligible days and fingerprints don't change |
   | `VOIDED` | **No.** It is neither projected nor backed by a period | The *R*-onward range **disappears**. Any fingerprint captured with the projection no longer matches |

   Because the state change and the period insert happen in **one transaction** (§2.7), no reader can ever see the reactivation counted twice (projection plus period) or not at all while it is being applied.
4. **Scheduling guard (A, mirrors decision 5).** A reactivation adds eligible days to month(*R*). It may only be scheduled if month(*R*)'s payroll was not already fixed without those days:

| Payroll state of month(*R*) at scheduling time | Rule |
|---|---|
| No entitlement and no QUEUED item | **Allowed** |
| QUEUED item, or `PENDING_APPROVAL` entitlement | **Refused** for any *R* in that month, until the batch finishes or the Higher Admin decides. The Higher Admin may instead choose an *R* in a later month |
| `SUCCESSFUL` entitlement | **Refused for any *R* in that month.** The earliest possible *R* is the **1st day of the following month**. That month's payroll state is then evaluated **independently** with this same table |
| `REJECTED` entitlement | **Allowed.** A resubmission recalculates with the reactivation |

The guard is evaluated **only at scheduling**. Any QUEUED item or entitlement for month(*R*) created **after** a reactivation was validly scheduled was calculated with the projected employment from *R*, so it is consistent by construction and is **never** grounds for voiding.

This doesn't create a second entitlement or change the one-entitlement-per-faculty-month rule.

**Effects once applied:**
- the account becomes usable from *R*
- the **last approved salary structure resumes unchanged**, even if newer policy versions exist (policy changes only reach a salary through a new revision)
- the reactivation month is prorated from *R*
- the Admin may then propose a revision through the normal workflow

### 2.7 Scheduled-change processor (deactivations and reactivations, v3)
A single processor applies **all** due `SCHEDULED` rows in `account_status_changes`, for Faculty and Admin accounts alike.

**When it runs**
- At **application start-up**, which catches up after downtime.
- **Daily** shortly after midnight in the business time zone (Asia/Kolkata), plus hourly as a safety net.
- **At login**, for the user who is logging in, before credentials are accepted.

**What is due**
- A deactivation is due when `effective_date < today`. It takes effect at the start of *E + 1*.
- A reactivation is due when `effective_date ≤ today`.
- Due rows are processed oldest effective date first, **each in its own transaction**.

**Processing one reactivation (all steps in one transaction):**
1. Lock the user row (and the faculty row, for Faculty).
2. **Claim it:** `UPDATE account_status_changes SET state='APPLIED', applied_at=now, scheduled_marker=NULL WHERE id=? AND state='SCHEDULED'`. If 0 rows change, another run already handled it, so stop. This makes the processor **safe to run any number of times** and safe if two runs overlap.
3. **Application-time validation (B).** This checks only whether *this scheduled change* is still applicable. **It does not re-run the scheduling guard and does not look at payroll state** (v3.1):
   - the user is still `DEACTIVATED` and still has the same role
   - (Faculty) there is no open employment period
   - (Faculty) the latest employment period is still `basis_period_id`, and its `end_date` is before *R*. That means the employment history the reactivation was scheduled against hasn't been altered or extended out of band.

   If any check fails, the same row is set to `VOIDED` with a `void_reason` instead, and nothing else changes. An audit entry with outcome `FAILURE` is written, and the Higher Admin is notified.
   - Because payroll may already have projected this reactivation, the notification lists any QUEUED item or entitlement for month(*R*) or later.
   - **QUEUED items:** from the moment the VOIDED state commits, the projection is no longer part of the employed ranges (§2.6, step 3). When such an item is materialized, its recomputed fingerprint differs from the captured one, so the item is committed as `EXCLUDED` with `SUBMISSION_VERIFICATION_FAILED` and **is never materialized with the stale projected employment** (§6.2).
   - **Entitlements already materialized** (PENDING_APPROVAL or SUCCESSFUL) that included the projected days are **not modified**. Their attempt snapshots and slips stay as they are. They are flagged to the Higher Admin, who rejects a PENDING_APPROVAL attempt (the normal workflow) or handles a SUCCESSFUL payment through the secure system-level procedure. Everything is audited.

   Voiding can only result from an **out-of-band** change. PayFlow has no user-facing "cancel scheduled change" action, and the one-scheduled-change-per-user marker stops another change being queued behind it.
4. (Faculty) **Open the new employment period** with:
   - `start_date = R`, the effective date, **not** the processing date, so a late run after downtime still starts on the correct day
   - `end_date = NULL`, `open_marker = 'Y'`
   - `started_by_change_id` = this change

   The UNIQUE constraints on `started_by_change_id` and `(faculty_id, open_marker)` make a duplicate period impossible, even if steps 1–2 were somehow bypassed.
5. Set `faculty.employment_status = 'ACTIVE'`.
6. Set the account status:
   - `ACTIVE` if a password was ever set
   - otherwise `INVITED`, with a fresh `ACTIVATION` token (any older token was already revoked at deactivation). The email is sent after commit.
7. **Salary:** nothing is written. The salary timeline (§4.2) has no end date, so the last approved structure applies again automatically from *R*. **No newer policy is applied.**
8. **Sessions:** increase `session_version`. A deactivated user has no valid sessions anyway, so this is a defensive refresh: any stale cookie is rejected and the user logs in fresh.
9. Write an audit entry (`ACCOUNT_REACTIVATED`, actor SYSTEM, with the change id) and notify the user (where activated), the Higher Admin and the Admins.

**Processing one deactivation** uses the same claim, validate and apply pattern. As with reactivations, application-time validation never re-checks payroll guards: the deactivation guard ran at scheduling, and the period's `end_date` was written then:
- the period's `end_date` was already set when the deactivation was scheduled
- status becomes `DEACTIVATED` / `INACTIVE`
- tokens are revoked
- `session_version` is increased
- the action is audited

**Downtime and overdue changes**
- An overdue change is applied on the next start-up or login with its **original** effective date, so employment periods and payroll are exactly as if the processor had run on time.
- Payroll prepared during the downtime window already counted the scheduled reactivation (projection rule above), so nothing needs recalculating.
- Between *R* and processing, the user can't log in yet. The login-time check closes that gap as soon as they try.

---

## 3. Profile change approvals

### 3.1 `profile_change_requests`
| Column | Type | Null | Notes |
|---|---|---|---|
| id | BIGINT | PK | |
| target_user_id | BIGINT | no | FK → users (whose details change) |
| requested_by_user_id | BIGINT | no | FK → users |
| request_kind | VARCHAR(30) | no | CHECK IN (`FACULTY_SELF`,`ADMIN_CORRECTS_FACULTY`,`ADMIN_SELF`) |
| approver_role | VARCHAR(20) | no | `ADMIN` for FACULTY_SELF; `HIGHER_ADMIN` for the other two |
| explanation | VARCHAR(1000) | yes | |
| status | VARCHAR(10) | no | CHECK IN (`PENDING`,`APPROVED`,`REJECTED`) |
| decided_by_user_id | BIGINT | yes | FK → users |
| decided_at | DATETIME(6) | yes | |
| rejection_reason | VARCHAR(1000) | yes | CHECK: required when REJECTED |
| pending_marker | CHAR(1) | yes | `UNIQUE(target_user_id, pending_marker)` → one open request per person, so two requests can't fight over the same field |
| created_at, version | | | |

### 3.2 `profile_change_items`
| Column | Type | Notes |
|---|---|---|
| id | BIGINT | PK |
| request_id | BIGINT | FK → profile_change_requests |
| field_name | VARCHAR(30) | CHECK IN (`FIRST_NAME`,`LAST_NAME`,`EMAIL`,`PHONE`,`DATE_OF_BIRTH`,`RESIDENTIAL_ADDRESS`,`DESIGNATION`,`DATE_OF_JOINING`) |
| old_value | VARCHAR(500) | Official value when requested |
| new_value | VARCHAR(500) | Proposed value |

- `UNIQUE(request_id, field_name)`.
- Official columns change **only** inside the approval transaction. For an EMAIL change, uniqueness is checked again then (the `UNIQUE(email_normalized)` constraint makes that race-proof).
- `DATE_OF_JOINING` items:
  - They are refused once `faculty.initial_salary_approved = true`. Later corrections are a system-level procedure.
  - Before that, approving one also updates the first employment period and supersedes the pending INITIAL proposal (§2.2).
  - A request is also refused if the new DOJ would fall in a month that is already occupied by another live salary start.

---

## 4. Salary policy and salary structures

### 4.1 `salary_policy_versions`
| Column | Type | Null | Notes |
|---|---|---|---|
| id | BIGINT | PK | |
| version_number | INT | no | **UNIQUE**, increasing |
| effective_from | DATE | no | Today or later when created by the Higher Admin. The seed version uses a fixed early date, so a policy always exists |
| hra_pct, da_pct, other_allowance_pct, pf_pct, professional_tax_pct | DECIMAL(5,2) | no | CHECK 0–100. Seed: 20 / 10 / 5 / 12 / 1 |
| remarks | VARCHAR(500) | yes | |
| created_by_user_id | BIGINT | yes | FK → users (NULL for the seed) |
| created_at | DATETIME(6) | no | |

- **Index:** `(effective_from, version_number)`.
- **Which policy applies on date X?** The row with the latest `effective_from ≤ X`. If two rows share that date, the higher `version_number` wins. That is how a scheduled policy is "corrected" without editing it: a new version is added for the same date.
- **No update or delete in the app**, and MySQL triggers block them (§10).

### 4.2 `salary_revisions`
One table holds **both proposals and approved structures**. An approved row *is* the salary structure for its period, so no data is copied between "proposal" and "salary" tables.

| Column | Type | Null | Notes |
|---|---|---|---|
| id | BIGINT | PK | |
| faculty_id | BIGINT | no | FK → faculty |
| revision_type | VARCHAR(10) | no | CHECK IN (`INITIAL`,`REVISION`) |
| effective_from | DATE | no | INITIAL = date_of_joining (may be in the past). REVISION = today or later **at the moment of proposal**. Approval may come later, even after the month ends (decision 6) |
| effective_month_key | INT | yes | `YYYYMM` while `PENDING_APPROVAL` or `APPROVED`. Set to NULL when the row is `REJECTED`, `WITHDRAWN` or `SUPERSEDED`, which **releases the month** for a corrected proposal. `UNIQUE(faculty_id, effective_month_key)` → at most one live salary start per calendar month, the initial salary included (decision 2) |
| policy_version_id | BIGINT | no | FK → salary_policy_versions in force on `effective_from` **at proposal time**. Never changed afterwards (correction C) |
| basic_pay | DECIMAL(12,2) | no | CHECK > 0 |
| hra_pct, da_pct, other_allowance_pct, pf_pct, professional_tax_pct | DECIMAL(5,2) | no | **Copied** from the policy, so this row is self-contained |
| hra_amount, da_amount, other_allowance_amount | DECIMAL(12,2) | no | Each rounded HALF_UP |
| gross_amount | DECIMAL(12,2) | no | basic + the three allowances |
| pf_amount, professional_tax_amount | DECIMAL(12,2) | no | |
| total_deductions | DECIMAL(12,2) | no | pf + pt |
| net_amount | DECIMAL(12,2) | no | gross − deductions. **CHECK net_amount > 0** |
| status | VARCHAR(20) | no | CHECK IN (`PENDING_APPROVAL`,`APPROVED`,`REJECTED`,`WITHDRAWN`,`SUPERSEDED`) |
| pending_marker | CHAR(1) | yes | `UNIQUE(faculty_id, pending_marker)` → **at most one pending revision per faculty** |
| proposed_by_user_id, proposed_at | | no | |
| decided_by_user_id, decided_at | | yes | The Higher Admin (approve or reject), the Admin (withdraw) or SYSTEM (supersede) |
| rejection_reason | VARCHAR(1000) | yes | CHECK: required when REJECTED |
| closure_reason | VARCHAR(1000) | yes | CHECK: required when WITHDRAWN or SUPERSEDED |
| superseded_by_revision_id | BIGINT | yes | FK → salary_revisions. Set when SUPERSEDED |
| version | BIGINT | no | |

- **Database CHECKs** also verify the arithmetic: `gross_amount = basic_pay + hra_amount + da_amount + other_allowance_amount`, `total_deductions = pf_amount + professional_tax_amount` and `net_amount = gross_amount - total_deductions`.

**How history and "no overlap" work**
- Approved rows for a faculty member, ordered by `effective_from`, form a timeline. Each one applies from its `effective_from` until the day before the next approved one. The end date is **derived, not stored**, so approving a new revision never modifies an older row.
- Overlap is impossible because:
  - only one revision can be pending per faculty (`pending_marker`)
  - two live revisions can never start in the same month (`effective_month_key`), so two can't share a start date either
  - the service rejects a new `effective_from` that is not later than the latest approved one
- Rejected, withdrawn and superseded rows stay forever with their reason, so the history is complete.
- A revision **can't start in the DOJ month** while the INITIAL salary occupies it. The month-key constraint enforces this directly.
- **Q5 checks** run under a lock on the `faculty` row (§11):
  - Payroll is blocked while a pending revision is effective in the current month.
  - Once an entitlement exists for month M, **or a QUEUED batch item reserves it (v3)**, a new revision needs `effective_from ≥ first day of M+1`.

**Policy version consistency (correction C)**
- A pending proposal **keeps its `policy_version_id` and its copied percentages and amounts**, even if the Higher Admin creates a newer policy version in the meantime. Nothing is recalculated silently.
- The approval screen shows a notice when a newer policy version would now apply to that effective date, so the Higher Admin can make an informed decision.
- To use the newer policy, the proposal is closed explicitly and a new one is proposed (history preserved):
  - the Higher Admin **rejects** it, or
  - the proposing Admin **withdraws** it (`WITHDRAWN`, with a required `closure_reason`).
- `WITHDRAWN` is the "otherwise explicitly withdrawn" path from correction C. It is limited to the Admin's own **pending** proposals.

**Approval after the effective month has ended (decision 6)**
- A pending revision **can still be approved or rejected** after its month ends, because the effective date was validated at proposal time.
- If, at decision time, the effective month is already in the past **and** that month has no entitlement, the decision transaction also records a `payroll_deferrals` row (§6.3).
- That row is the evidence that the month's payroll was blocked by this pending revision.
- The same applies when such a revision is withdrawn after its month has ended.

---

## 5. Loss of Pay

### 5.1 `lop_records`
| Column | Type | Null | Notes |
|---|---|---|---|
| id | BIGINT | PK | |
| faculty_id | BIGINT | no | FK → faculty |
| salary_year | SMALLINT | no | CHECK 2000–2100 |
| salary_month | TINYINT | no | CHECK 1–12 |
| unpaid_days | SMALLINT | no | CHECK 0–31. The backend also checks the exact days in the month, including leap-year February (`YearMonth.lengthOfMonth()`) |
| entered_by_user_id, entered_at | | no | |
| updated_by_user_id, updated_at | | yes | |
| version | BIGINT | no | |

- **UNIQUE(faculty_id, salary_year, salary_month)**, so there is exactly one official record per month and earlier months are never overwritten.
- **Edits** are allowed only while the month has no QUEUED batch item and its entitlement doesn't exist or is `REJECTED`. That is checked under the faculty lock. Every edit writes an audit log entry with old and new values.
- **Missing record at payroll time:** a record with 0 days is created inside submission Transaction 1 (§6.2), so every attempt points to a real, locked record.
- **Lock rule:** the value is locked while a **QUEUED batch item** reserves the month (v3), and while the entitlement is `PENDING_APPROVAL` or `SUCCESSFUL`. It unlocks again only if the entitlement is `REJECTED`, so the Admin can correct it before resubmitting (Q6).

### 5.2 `lop_correction_requests`
| Column | Type | Null | Notes |
|---|---|---|---|
| id | BIGINT | PK | |
| lop_record_id | BIGINT | no | FK → lop_records |
| requested_by_user_id | BIGINT | no | FK → users (the Faculty member) |
| current_unpaid_days | SMALLINT | no | Official value when requested |
| requested_unpaid_days | SMALLINT | no | CHECK 0–31 |
| explanation | VARCHAR(1000) | no | Required |
| status | VARCHAR(10) | no | `PENDING`/`APPROVED`/`REJECTED` |
| decided_by_user_id, decided_at | | yes | Admin |
| rejection_reason | VARCHAR(1000) | yes | CHECK: required when REJECTED |
| pending_marker | CHAR(1) | yes | `UNIQUE(lop_record_id, pending_marker)` → one open request per month |
| created_at, version | | | |

- A Faculty member can submit a request only while the LOP record is unlocked.
- **While a request is pending, payroll submission for that faculty-month is refused** with the reason `PENDING_LOP_CORRECTION`.

### 5.3 Eligible-day limit and split-month allocation (decision 3)
- **Limit:** unpaid days ≤ **eligible employment days** in that month, which is the overlap of the month with `employment_periods`.
  - In joining, exit and reactivation months this is stricter than the calendar-day limit.
  - It is checked when the Admin enters or edits the value, and again at submission. Employment can change in between, for example when a deactivation is scheduled.
- **Allocation basis:** eligible days per salary period. With e₁ and e₂ eligible days in the old and new periods, E = e₁ + e₂, and U unpaid days:
  - `u₁ = (2·U·e₁ + E) div (2·E)` (integer HALF_UP; ties go to the old period)
  - `u₂ = U − u₁`
  - In a fully employed month, eᵢ = dᵢ and E = D, so this is exactly the approved Q1 rule.
- **Money always divides by calendar days:** `LOP_i = round_HALF_UP(monthly_gross_i × u_i ÷ D)`, where **D = actual calendar days in the month**, never eligible days.
  - Example: 31-day month, 20 eligible days, 1 unpaid day → `LOP = Monthly Gross ÷ 31 × 1`.
- **Storage:** the allocation is **calculated at submission time, not stored as a separate LOP row.** It is frozen in `payroll_attempt_periods.unpaid_days_allocated`. That keeps one official monthly count (as required) and also preserves exactly how it was split.

---

## 6. Payroll, attempts, snapshots and slips

### 6.1 `payroll_batches`
| Column | Type | Null | Notes |
|---|---|---|---|
| id | BIGINT | PK | |
| batch_reference | VARCHAR(30) | no | UNIQUE, for example `PB-2026-12-0007`, for display |
| batch_type | VARCHAR(20) | no | CHECK IN (`INDIVIDUAL`,`BULK`,`RESUBMISSION`,`DEFERRED_MONTH`) |
| salary_year, salary_month | | no | The batch's salary month |
| idempotency_key | CHAR(36) | no | **UNIQUE.** A UUID the browser creates when the confirm dialog opens. A repeat click returns the original batch instead of creating a new one |
| processing_status | VARCHAR(25) | no | CHECK IN (`PROCESSING`,`COMPLETED`,`PARTIALLY_COMPLETED`) (correction A) |
| selected_count | INT | no | Written when the batch is created |
| submitted_count, excluded_count | INT | yes | Written when processing finishes |
| submitted_total_net | DECIMAL(14,2) | yes | Total net submitted, written when processing finishes |
| processing_started_at | DATETIME(6) | no | |
| processing_finished_at | DATETIME(6) | yes | |
| recovery_count | INT | no | Default 0. How many times recovery resumed this batch |
| created_by_user_id | BIGINT | no | Admin who submitted |
| created_at | DATETIME(6) | no | **The original submission timestamp.** Never changed. Recovery and every attempt created from this batch use it as their submission time (v3) |

**Processing status meanings**
- `PROCESSING`: items are still queued, either because the batch is running now or because it was interrupted.
- `COMPLETED`: every item was submitted.
- `PARTIALLY_COMPLETED`: every item is finished, but at least one was excluded. This includes the case where *all* items were excluded; the summary then shows 0 submitted.
- `CHECK`: `processing_finished_at` and the counts are set exactly when the status is not PROCESSING.

### 6.2 `payroll_batch_items` (replaces `payroll_batch_exclusions`; frozen inputs added in v3)
| Column | Type | Null | Notes |
|---|---|---|---|
| id | BIGINT | PK | |
| batch_id | BIGINT | no | FK → payroll_batches |
| faculty_id | BIGINT | no | FK → faculty |
| salary_year, salary_month | | no | Copied from the batch, so the reservation constraint below can use them |
| item_status | VARCHAR(15) | no | CHECK IN (`QUEUED`,`SUBMITTED`,`EXCLUDED`) |
| reservation_marker | CHAR(1) | yes | **v3.** `'Y'` while QUEUED. `UNIQUE(faculty_id, salary_year, salary_month, reservation_marker)` → a faculty-month can be queued in **only one** batch at a time |
| attempt_id | BIGINT | yes | FK → payroll_attempts, **UNIQUE**. Set when SUBMITTED |
| reason_code | VARCHAR(40) | yes | Set when EXCLUDED. CHECK IN (`NET_NOT_POSITIVE`,`PENDING_LOP_CORRECTION`,`PENDING_SAME_MONTH_REVISION`,`ALREADY_SUBMITTED`,`NOT_ELIGIBLE_INACTIVE`,`NO_APPROVED_SALARY`,`UNPAID_DAYS_EXCEED_ELIGIBLE_DAYS`,`NOT_ELIGIBLE_FOR_DEFERRED_MONTH`,`SUBMISSION_VERIFICATION_FAILED`) |
| reason_message | VARCHAR(500) | yes | Human-readable, shown in the batch summary |
| processed_at | DATETIME(6) | yes | When the item reached SUBMITTED or EXCLUDED |
| **Frozen inputs (v3).** Set for every item that was QUEUED. NULL for items excluded during submission | | | |
| calculation_version | VARCHAR(20) | yes | Version of the salary-calculation rules used, for example `CALC-1` |
| days_in_month | TINYINT | yes | |
| eligible_days | TINYINT | yes | |
| employment_fingerprint | CHAR(64) | yes | SHA-256 of the employed date ranges inside the month, **including a projected scheduled reactivation** (§2.6) |
| lop_record_id | BIGINT | yes | FK → lop_records |
| lop_record_version | BIGINT | yes | The LOP record's `version` when captured |
| unpaid_days | SMALLINT | yes | The value captured |
| period_count | TINYINT | yes | 1 or 2 |
| p1_revision_id, p2_revision_id | BIGINT | yes | FK → salary_revisions (APPROVED rows, immutable). p2 is NULL for single-period months |
| p1_start, p1_end, p2_start, p2_end | DATE | yes | Each period's range in the month |
| p1_eligible_days, p2_eligible_days | TINYINT | yes | |
| expected_entitlement_id | BIGINT | yes | RESUBMISSION only: the REJECTED entitlement being corrected |
| expected_attempt_number | INT | yes | 1 for a first submission; N + 1 for a resubmission |
| deferral_id | BIGINT | yes | DEFERRED_MONTH only: FK → payroll_deferrals (must be OPEN) |
| expected_gross, expected_total_deductions, expected_net | DECIMAL(12,2) | yes | The amounts shown to the Admin at submission. `CHECK expected_net > 0` |
| correction_note | VARCHAR(1000) | yes | **v3.3.** The Admin's resubmission correction note, captured in Transaction 1 when the item is QUEUED. While QUEUED it must be NULL for a first submission (`expected_attempt_number = 1`) and non-NULL for a resubmission (`expected_attempt_number > 1`). Copied unchanged to `payroll_attempts.correction_note` at materialization |

- `UNIQUE(batch_id, faculty_id)`.
- `CHECK`s keep the status and its columns consistent:
  - QUEUED ⇔ `reservation_marker='Y'`, frozen inputs set, `attempt_id` and `reason_code` NULL, and (**v3.3**) the correction-note rule: a first submission has no note and a resubmission has one. The complete QUEUED CHECK is below
  - SUBMITTED ⇔ `attempt_id` is set and `reservation_marker` is NULL
  - EXCLUDED ⇔ `reason_code` is set and `reservation_marker` is NULL

**The complete QUEUED consistency CHECK (v3.3).** The frozen-input list is the one approved for Milestone 5 (decision 5). The p2 consistency rule for QUEUED rows is a separate CHECK and is unchanged. v3.3 adds only the last condition:

```sql
CHECK (item_status <> 'QUEUED' OR (
      reservation_marker = 'Y'
  AND attempt_id IS NULL
  AND reason_code IS NULL
  AND calculation_version IS NOT NULL
  AND days_in_month IS NOT NULL
  AND eligible_days IS NOT NULL
  AND employment_fingerprint IS NOT NULL
  AND lop_record_id IS NOT NULL
  AND lop_record_version IS NOT NULL
  AND unpaid_days IS NOT NULL
  AND period_count IS NOT NULL
  AND p1_revision_id IS NOT NULL
  AND p1_start IS NOT NULL
  AND p1_end IS NOT NULL
  AND p1_eligible_days IS NOT NULL
  AND expected_attempt_number IS NOT NULL
  AND expected_gross IS NOT NULL
  AND expected_total_deductions IS NOT NULL
  AND expected_net IS NOT NULL
  AND (
        (expected_attempt_number = 1 AND correction_note IS NULL)
     OR (expected_attempt_number > 1 AND correction_note IS NOT NULL)
  )
))
```

- Because the same CHECK requires `expected_attempt_number IS NOT NULL`, the note condition is always TRUE or FALSE for a QUEUED row, never UNKNOWN.
- A value below 1 fails both branches, so a QUEUED row is rejected unless `expected_attempt_number` ≥ 1. Neither v3.2 nor the M5 plan defines any other CHECK on `expected_attempt_number`, and none is removed.
- The database does **not** reject a note that is blank or whitespace-only. That is the application's job (below).

#### Batch processing and recovery: "freeze at submission, materialize later" (corrections A and 1)

**The key idea.** The Admin's submission happens **once**, in Transaction 1. In that transaction PayFlow:
- decides eligibility,
- runs the full salary calculation, and
- **freezes every input the calculation needs** on the item.

Later transactions never look up "current" salary, LOP or employment data again. They **re-run the same calculation on the frozen inputs** and write the payroll rows. Whether that happens a second later or after a crash on 2 January, the inputs are the same, so the result is the same.

**Transaction 1: submission** (the only place where the submission rules are checked)
1. Insert the batch (`PROCESSING`, `created_at` = now). For a repeated idempotency key, return the existing batch instead, and resume it if it is still PROCESSING.
2. **Check the month rule once, here:**
   - INDIVIDUAL / BULK: the salary month must be the current month, as of `created_at`.
   - DEFERRED_MONTH: an OPEN deferral must exist.
   - RESUBMISSION: the entitlement must be REJECTED.
3. Lock all selected faculty rows (in ascending id order, which avoids deadlocks). Create a 0-day LOP record where one is missing. For each faculty member, run the eligibility checks and the calculation:
   - **eligible** → insert the item as `QUEUED` with `reservation_marker='Y'` and the frozen inputs listed above. For a RESUBMISSION this includes the correction note from the request (v3.3)
   - **ineligible** → insert the item directly as `EXCLUDED` with its reason (net ≤ 0, pending LOP correction, and so on)
4. Commit. From this moment a QUEUED item is a **reservation**: every guard in the system treats that faculty-month as *submitted* (see "Why the frozen inputs can't legitimately change" below).

**Transaction per item: materialization.** This is the same code for the first run and for recovery. It runs in a separate Spring bean (`REQUIRES_NEW`).
1. Lock the faculty row, then the item row. **If the item is not QUEUED, stop**; it was already completed, and completed items are never recalculated.
2. **Duplicate and state verification:**
   - INDIVIDUAL / BULK / DEFERRED_MONTH: no entitlement may exist for the faculty-month. DEFERRED_MONTH also requires the deferral to still be OPEN.
   - RESUBMISSION: the entitlement must be `expected_entitlement_id`, still REJECTED, with `latest_attempt_number = expected_attempt_number − 1`.
   - If that fails: when the existing attempt already belongs to this item, reconcile the item to SUBMITTED (defensive). Otherwise mark it `EXCLUDED` with `ALREADY_SUBMITTED`.
3. **Input verification:**
   - the LOP record's `version` and `unpaid_days` equal the captured values
   - the recomputed employment fingerprint equals the captured one. It is recomputed with the **same employed-ranges rule** as at capture (§2.6, step 3): a reactivation counts only while SCHEDULED (projected) or once APPLIED (as its real period), never once VOIDED.
   - the referenced revisions are still APPROVED

   **Race with the processor (v3.2):** both this step and the scheduled-change processor lock the **faculty row**, so they run strictly one after the other.
   - If the processor voids the reactivation **first**, this step sees `VOIDED`. The fingerprint mismatches, and the exclusion commits.
   - If this step runs **first**, it sees `SCHEDULED` and materializes consistently. A void that happens later finds an existing entitlement and follows the flag-for-review path in §2.7.
   - A stale projection can never be materialized after a void has committed.

   Any mismatch → `EXCLUDED` with `SUBMISSION_VERIFICATION_FAILED` and a message naming the input that changed. An audit entry with outcome `FAILURE` is written, and the Admin and Higher Admin are notified.
4. **Calculate from the frozen inputs only**, using `calculation_version`. The result must equal `expected_gross`, `expected_total_deductions` and `expected_net` **exactly**. Otherwise the item is excluded with `SUBMISSION_VERIFICATION_FAILED`. PayFlow never pays an amount different from the one the Admin reviewed.
5. Write the payroll rows:
   - the entitlement: inserted for a first submission, moved back to PENDING_APPROVAL for a resubmission
   - the attempt, with `submitted_at = batch.created_at`, `submitted_by = batch.created_by` and, for a resubmission, `correction_note` = the item's frozen note (v3.3)
   - its periods
   - the deferral → USED (DEFERRED_MONTH)
   - the item → SUBMITTED, with `attempt_id` set and `reservation_marker` cleared
   - a notification to the Higher Admin

   Commit. The item's new status and its payroll rows commit together, so an item is never half-done.

**The correction note (v3.3).** A resubmission's note is a frozen input like the others:
- **Validation, before Transaction 1 writes anything:** the application rejects a note that is blank after trimming whitespace, or longer than 1,000 characters (API E60 already requires 1–1000). The `VARCHAR(1000)` column is a database backstop for length only. The database CHECK doesn't detect blank text.
- It is captured once, in Transaction 1, when the RESUBMISSION item is inserted as QUEUED. A first-submission item always stores NULL.
- Materialization, on the first run and in recovery, copies it unchanged into the new attempt. It never asks the Admin, or any other source, for a replacement.
- No code path updates it after the item is queued. A failed item transaction rolls back and leaves the item QUEUED with the same note, so every retry writes the same text.

**Final transaction:** lock the batch row and check that no QUEUED items remain. Write the counts and set `COMPLETED` or `PARTIALLY_COMPLETED` with a conditional `WHERE processing_status='PROCESSING'`.

**Recovery**
- Recovery runs at start-up, plus an Admin **"Resume batch"** action, for every batch still `PROCESSING`. It runs the materialization step for QUEUED items only, then the final transaction.
- Recovery creates no batch, adds no items and checks no month rule. It only finishes the reservations made in Transaction 1, at the original timestamp, for the original month and for the original faculty members.
- **No path inserts items after Transaction 1.** So recovery can never become a new past-month submission, and the decision-6 exception is not expanded.

**Why the frozen inputs can't legitimately change while an item is QUEUED**

| Possible change | Why it can't affect a QUEUED item |
|---|---|
| LOP edit or LOP correction request | The LOP lock treats QUEUED like PENDING_APPROVAL (§5.1), so it is refused |
| New salary revision | Q5 treats QUEUED as submitted, so the revision must start next month or later |
| Pending same-month revision | The item would have been excluded at submission, so it can't be QUEUED |
| Approved revision, policy version | Immutable; a policy never changes an approved revision |
| *Scheduling* a new deactivation or reactivation | Both scheduling guards refuse while QUEUED (§2.6) |
| *Applying* an already-scheduled change (processor) | Already counted at submission: a deactivation's end date is written at scheduling, and a SCHEDULED reactivation is projected from its *R*. Applying it opens a period starting exactly on *R* (even after downtime), so the employed date ranges and **the fingerprint are unchanged**. The processor's application-time validation never looks at payroll state, so a QUEUED item or pending entitlement can't cause it to void the reactivation (v3.1) |
| *Voiding* a scheduled reactivation (out-of-band conflict only) | The projection disappears with the VOIDED state (§2.6). The fingerprint no longer matches, so the item is **EXCLUDED** with `SUBMISSION_VERIFICATION_FAILED` and is never materialized with stale employment (v3.2) |
| DOJ change | Locked after initial salary approval, which payroll requires |
| Another batch for the same faculty-month | The reservation UNIQUE refuses it, and entitlement UNIQUE is the final guarantee |

So a mismatch at materialization can only come from an **out-of-band** change, such as a system-level procedure or a manual database edit. In that case PayFlow records a visible exclusion, with the item, its frozen inputs, the reason and audit entries all preserved, rather than paying a wrong amount.
- If the month is still current, the Admin can submit that faculty member again.
- If the month has passed, PayFlow does **not** open a new past-month path. The case is flagged to the Higher Admin for the secure system-level procedure.

Operational rule (README): don't deploy a change to the salary-calculation rules while any batch is PROCESSING. Such a change gets a new `calculation_version`.

**Crash scenarios**

| Crash point | State afterwards | What recovery does |
|---|---|---|
| Before Transaction 1 commits | Nothing stored | Nothing to recover. The Admin's retry is a **new** submission, and normal month rules apply |
| After Transaction 1, before any item | Batch PROCESSING, items QUEUED | Materializes each item from its frozen inputs |
| Inside an item transaction | That item rolled back; still QUEUED | Retries that item. Earlier items are SUBMITTED and skipped |
| After the last item, before the final transaction | No QUEUED items, batch PROCESSING | Writes the counts and status only |
| Two recoveries at once (start-up + "Resume") | | Faculty and item row locks, the QUEUED re-check and the conditional updates mean each item is done exactly once |

### 6.3 `payroll_deferrals` (new in v2, decision 6)
| Column | Type | Null | Notes |
|---|---|---|---|
| id | BIGINT | PK | |
| faculty_id | BIGINT | no | FK → faculty |
| salary_year, salary_month | | no | The **original** blocked month |
| block_reason | VARCHAR(40) | no | CHECK IN (`PENDING_SAME_MONTH_REVISION`). It is the only allowed reason |
| salary_revision_id | BIGINT | no | FK → salary_revisions. The revision that was pending in that month |
| revision_outcome | VARCHAR(20) | no | CHECK IN (`APPROVED`,`REJECTED`,`WITHDRAWN`) |
| recorded_at | DATETIME(6) | no | When the late decision was made |
| status | VARCHAR(10) | no | CHECK IN (`OPEN`,`USED`) |
| entitlement_id | BIGINT | yes | FK → payroll_entitlements, **UNIQUE**. Set when USED |

- `UNIQUE(faculty_id, salary_year, salary_month)`, so there is at most one deferral per faculty-month.

**When a deferral is created** (only inside the revision decision transaction). All of these must hold:
- the revision was validly proposed (its effective date was today or later at proposal; checked back then)
- its effective month is **earlier than the current month** at decision time
- the revision was still `PENDING_APPROVAL` at the end of that month, which is necessarily true since it is being decided now
- **no entitlement exists** for that faculty-month

Under Q5 the month's payroll could not have been submitted while the revision was pending, so these facts *prove* the block. Nothing is inferred from the UI or from logs.

**Using a deferral (the narrow exception)**
- The Admin may create a **first** entitlement for a past month **only** if an `OPEN` deferral exists for exactly that faculty-month. This uses batch type `DEFERRED_MONTH`, individually or in bulk.
- In the same transaction, the deferral becomes `USED` and is linked to the new entitlement. That makes the exception one-time.
- The salary used depends on the revision's outcome:
  - **APPROVED:** the new structure applies from its effective date (a normal split month).
  - **REJECTED or WITHDRAWN:** the last approved structure applies for the whole month.
- Employment periods, LOP and all other rules apply exactly as for a current-month submission.
- Any past-month first submission **without** an open deferral is refused (`409`, with the reason "Payroll for previous months cannot be newly submitted"). There is no general relaxation.
- **Preserved:** the original month (deferral and entitlement), the blocking reason, the revision and its decision, and all attempts.

### 6.4 `payroll_entitlements` (the duplicate-payment guard)
| Column | Type | Null | Notes |
|---|---|---|---|
| id | BIGINT | PK | |
| faculty_id | BIGINT | no | FK → faculty |
| salary_year | SMALLINT | no | |
| salary_month | TINYINT | no | CHECK 1–12 |
| submission_basis | VARCHAR(20) | no | CHECK IN (`CURRENT_MONTH`,`DEFERRED_MONTH`) |
| deferral_id | BIGINT | yes | FK → payroll_deferrals, UNIQUE. CHECK: set ⇔ basis = DEFERRED_MONTH |
| status | VARCHAR(20) | no | CHECK IN (`PENDING_APPROVAL`,`REJECTED`,`SUCCESSFUL`) |
| latest_attempt_number | INT | no | |
| approved_at | DATETIME(6) | yes | Set once, when SUCCESSFUL |
| created_at, updated_at, version | | | |

- **`UNIQUE(faculty_id, salary_year, salary_month)` is the core rule.** A second entitlement for the same faculty and month cannot exist, whatever the code, the UI, a crash recovery or a race does. A violation becomes **HTTP 409**.
- **Status transitions:**
  - `PENDING_APPROVAL → SUCCESSFUL` (Higher Admin approves; terminal)
  - `PENDING_APPROVAL → REJECTED` (Higher Admin rejects, with a reason)
  - `REJECTED → PENDING_APPROVAL` (Admin corrects and resubmits, creating a new attempt; allowed even after the month ends, per Q6)
- There is no other path. `SUCCESSFUL` never changes again.
- **A new entitlement can be created only** (the rule is checked once, in submission Tx 1, against the batch's `created_at`):
  - for the current month (basis `CURRENT_MONTH`), or
  - for a past month with an open deferral (basis `DEFERRED_MONTH`).
- An existing entitlement can be resubmitted at any later time.

### 6.5 `payroll_attempts` (immutable snapshot of one submission)
| Column | Type | Null | Notes |
|---|---|---|---|
| id | BIGINT | PK | |
| entitlement_id | BIGINT | no | FK → payroll_entitlements |
| attempt_number | INT | no | `UNIQUE(entitlement_id, attempt_number)` |
| batch_id | BIGINT | no | FK → payroll_batches |
| lop_record_id | BIGINT | no | FK → lop_records |
| days_in_month | TINYINT | no | 28–31 |
| eligible_days | TINYINT | no | Employed days in the month, from `employment_periods` (joining, exit and reactivation months are prorated) |
| unpaid_days | SMALLINT | no | **Copied** from the LOP record at submission. `CHECK unpaid_days <= eligible_days` |
| period_count | TINYINT | no | CHECK IN (1,2) |
| total_earnings (gross) | DECIMAL(12,2) | no | Sum of the rounded period amounts |
| total_pf, total_professional_tax, total_lop | DECIMAL(12,2) | no | |
| total_deductions | DECIMAL(12,2) | no | |
| net_amount | DECIMAL(12,2) | no | **CHECK net_amount > 0** (Q2, enforced by the database too) |
| correction_note | VARCHAR(1000) | yes | Required on resubmission: what was corrected |
| decision | VARCHAR(10) | no | CHECK IN (`PENDING`,`APPROVED`,`REJECTED`) |
| pending_marker | CHAR(1) | yes | `UNIQUE(entitlement_id, pending_marker)` → only one attempt awaiting approval |
| submitted_by_user_id, submitted_at | | no | `submitted_at` = the batch's `created_at`, the original submission time, even when the attempt is written later by recovery (v3) |
| materialized_at | DATETIME(6) | no | When this row was actually written (v3) |
| decided_by_user_id, decided_at | | yes | |
| rejection_reason | VARCHAR(1000) | yes | CHECK: required when REJECTED |

- **The snapshot columns are written once.** Only `decision`, `decided_*`, `rejection_reason` and `pending_marker` change, exactly once, from PENDING.
- That one-time change uses a conditional update, `WHERE decision='PENDING'`, so a double-clicked approval changes nothing the second time and gets a 409.
- Rejected attempts are never deleted. This is the "preserve original rejection records" requirement.

### 6.6 `payroll_attempt_periods`
| Column | Type | Notes |
|---|---|---|
| id | BIGINT | PK |
| attempt_id | BIGINT | FK → payroll_attempts |
| period_number | TINYINT | CHECK IN (1,2). `UNIQUE(attempt_id, period_number)` |
| salary_revision_id | BIGINT | FK → salary_revisions (the approved structure used) |
| period_start, period_end | DATE | Inclusive |
| eligible_days | TINYINT | |
| unpaid_days_allocated | SMALLINT | From the approved Q1 rule |
| monthly_basic, monthly_gross | DECIMAL(12,2) | Full-month figures. `monthly_gross` drives LOP |
| hra_pct, da_pct, other_allowance_pct, pf_pct, professional_tax_pct | DECIMAL(5,2) | Copied for the slip |
| basic_amount, hra_amount, da_amount, other_allowance_amount | DECIMAL(12,2) | **Prorated** and rounded for this period |
| gross_amount | DECIMAL(12,2) | Sum of the four above |
| pf_amount, professional_tax_amount, lop_amount | DECIMAL(12,2) | Prorated or allocated, rounded |

**What a "period" is:** the part of the month covered by **one salary structure**. A month has at most two, because of the one-salary-start-per-month rule.
- `period_start` and `period_end` are that structure's date range inside the month.
- `eligible_days` counts only the employed days inside that range. Gaps from a deactivation followed by a reactivation in the same month are simply not counted.
- So every case (joining, exit, reactivation, mid-month revision or a mix) fits in one or two rows, and the decision-3 allocation uses these `eligible_days`.

Why copy values instead of only pointing at `salary_revisions`? Because a slip must be reproducible **from the payroll tables alone**, and this exact breakdown (including period split and allocation) is what the slip prints. A full month is simply one period with `eligible_days = days_in_month`.

### 6.7 `salary_slips`
| Column | Type | Notes |
|---|---|---|
| id | BIGINT | PK |
| entitlement_id | BIGINT | FK, **UNIQUE** (one slip per faculty-month) |
| attempt_id | BIGINT | FK, **UNIQUE** (the approved attempt) |
| slip_number | VARCHAR(40) | **UNIQUE**. `PF-SLIP-{employee_id}-{MM}-{YYYY}` |
| pdf_content | MEDIUMBLOB | The generated PDF (about 50 KB) |
| pdf_sha256 | CHAR(64) | Checksum, so tampering can be detected |
| generated_at | DATETIME(6) | Equals the approval time |

The PDF is generated **inside the approval transaction**. A slip therefore exists if and only if the entitlement is `SUCCESSFUL`: if PDF generation fails, the approval rolls back. The stored bytes are served on download and never regenerated, so slips can't change.

---

## 7. Notifications: `notifications`
| Column | Type | Notes |
|---|---|---|
| id | BIGINT | PK |
| recipient_user_id | BIGINT | FK → users |
| type | VARCHAR(40) | For example `SALARY_REVISION_APPROVED`, `PAYROLL_REJECTED`, `LOP_REQUEST_SUBMITTED` |
| title | VARCHAR(150) | |
| message | VARCHAR(500) | |
| link_path | VARCHAR(255) | Frontend route opened on click, for example `/faculty/salary-history?month=2026-12` |
| related_entity_type, related_entity_id | VARCHAR(40), BIGINT | |
| is_read | BOOLEAN | Default false |
| read_at | DATETIME(6) | |
| created_at | DATETIME(6) | |

**Index:** `(recipient_user_id, is_read, created_at)`, which serves the unread count and the dropdown. Notifications are inserted **in the same transaction** as the action, so a rolled-back action never leaves a stray notification.

## 8. Audit: `audit_logs`
| Column | Type | Notes |
|---|---|---|
| id | BIGINT | PK |
| actor_user_id | BIGINT | FK → users. NULL for SYSTEM (scheduled jobs, bootstrap) and for an unauthenticated actor (v3.3) |
| actor_name | VARCHAR(130) | Copied, so the log stays readable after a name change. `ANONYMOUS` for an unauthenticated actor (v3.3) |
| actor_role | VARCHAR(20) | `FACULTY`/`ADMIN`/`HIGHER_ADMIN`/`SYSTEM`. NULL only for an unauthenticated actor (v3.3) |
| action | VARCHAR(60) | For example `FACULTY_CREATED`, `SALARY_REVISION_APPROVED`, `LOP_UPDATED`, `POLICY_VERSION_CREATED`, `ACCOUNT_DEACTIVATED`, `LOGIN_FAILED` |
| entity_type, entity_id | VARCHAR(40), BIGINT | Affected record |
| old_values, new_values | TEXT | JSON text. `TEXT` instead of MySQL `JSON`, for H2 compatibility |
| outcome | VARCHAR(10) | CHECK IN (`SUCCESS`,`FAILURE`,`DENIED`) |
| created_at | DATETIME(6) | |

**Indexes:** `(created_at)`, `(entity_type, entity_id)` and `(actor_user_id)`.
- Successful actions are logged **in the same transaction**, so the log and the change commit together.
- Failed or denied attempts are logged in a **separate transaction** (`REQUIRES_NEW`), so the entry survives the rollback.
- **Unauthenticated actor (v3.3).** A `LOGIN_FAILED` for an email that has no account is recorded with `actor_user_id = NULL`, `actor_role = NULL` and `actor_name = 'ANONYMOUS'`, and the typed email in `new_values`.
  - A failed login for an existing account records that user as the actor, as before.
  - Passwords and other authentication secrets are never stored in `audit_logs`.
  - `CHECK (actor_role IS NOT NULL OR actor_user_id IS NULL)`: a row that names a user always has a role. The role's allowed values are unchanged.
  - **API follow-up (documentation only, no M5 scope change):** API Specification v1.1 defines `AuditLogResponse.actor.role` as non-nullable. Before the audit-log response is implemented, the API specification must be updated so that this field permits `null` for an anonymous actor. The anonymous actor is never assigned an invented role.

---

## 9. Activation, resets, sessions and roles
- **Roles:** the single `users.role` column. Spring Security turns it into `ROLE_FACULTY` and so on, and every endpoint is authorized by role.
  - "Is this *my* record?" checks, such as Faculty seeing only their own slips, are done in the services by comparing against the logged-in user's `faculty.id`.
- **Activation:**
  1. An `ACTIVATION` token is created. For Faculty, that happens only in the initial-salary approval transaction.
  2. The email is sent **after commit** (a `@TransactionalEventListener(AFTER_COMMIT)`), so no email goes out for a rolled-back action.
  3. When the user opens the link, the token is consumed (single-use update), `password_hash` is set and the account becomes `ACTIVE`.
- **Password reset:**
  1. The response is always the same, and requests are rate-limited in memory.
  2. If the account exists and is ACTIVE, earlier reset tokens are revoked, a new one is created, and the email is sent after commit.
  3. On a successful reset, the token is consumed, the password is updated and `session_version` is increased.
- **Session invalidation without an extra dependency:**
  - At login, the session stores the user's `session_version`.
  - On each request, a small filter compares it with the database value, which is a cheap lookup by primary key, and also checks `account_status='ACTIVE'`.
  - If they differ, the session is invalidated and the user gets a 401.
  - Increasing `session_version` therefore logs the user out **everywhere**. That covers a password reset, deactivation, and a password change (where the current session is refreshed with the new value and stays logged in).

## 10. Immutability enforcement
1. **Application:** no update or delete methods or endpoints for policies, attempt snapshots, periods, slips or audit logs.
2. **Database (MySQL only):** a MySQL-specific Flyway migration adds `BEFORE UPDATE` and `BEFORE DELETE` triggers that raise an error (`SIGNAL SQLSTATE '45000'`) on:
   - `audit_logs`, `salary_slips` and `payroll_attempt_periods`
   - `salary_policy_versions`
   - `payroll_attempts`, but only when a snapshot column changes; the one-time decision update is allowed
   - The same MySQL-only migration also holds the `users.phone` REGEXP check.
3. H2 tests skip the MySQL-only migration, because H2 triggers must be Java classes and H2's regex syntax differs. The application rule (1) is tested instead.

## 11. Transaction boundaries and concurrency

| Operation | One transaction contains | Concurrency protection |
|---|---|---|
| **Create Faculty** (v3) | Counter lock and increment, insert `users`, insert `faculty`, **insert the initial `employment_periods` row** (start = DOJ, end NULL, started_by NULL, open marker 'Y'), audit. Any failure rolls back **everything**, including the counter increment | Counter row lock. UNIQUE on `email_normalized`, `employee_number` and `(faculty_id, open_marker)` |
| Propose salary (initial or revision) | Lock `faculty` row, check rules (Q5, one pending, month key), insert revision, notify Higher Admin, audit | `SELECT … FOR UPDATE` on faculty. UNIQUE `pending_marker` and `effective_month_key` |
| Approve, reject or withdraw revision | Lock faculty row. Conditional update `WHERE status='PENDING_APPROVAL'`. Release the month key unless approved. If INITIAL and approved: `initial_salary_approved=true`, user → INVITED, activation token. **If the effective month has passed and has no entitlement: insert `payroll_deferrals` (OPEN).** Notify, audit. Email after commit | Faculty lock + conditional update + `@Version`. A double approval gets 409. UNIQUE deferral per faculty-month |
| Approve DOJ change | Lock faculty row. Check `initial_salary_approved=false`. Update DOJ and the first employment period. Supersede the pending INITIAL proposal and insert its replacement (new policy lookup). Audit, notify | Faculty lock. Month-key UNIQUE |
| Edit LOP / decide LOP request | Lock faculty row, verify unlocked, update, audit | Faculty lock. UNIQUE pending marker |
| **Submit payroll: Tx 1** (all batch types, v3) | Idempotency check; insert the batch (`PROCESSING`); **month rule checked once, against `created_at`**; lock the selected faculty rows (ascending id); create missing LOP records; eligibility + calculation; insert items as QUEUED (frozen inputs, including a resubmission's correction note (v3.3), + reservation) or EXCLUDED (reason) | UNIQUE `idempotency_key`. Faculty locks. **Reservation UNIQUE** (faculty, year, month, marker) |
| **Materialize one item** (first run and recovery, v3) | Separate bean, `REQUIRES_NEW`: lock faculty + item; skip unless QUEUED; verify duplicates/state and frozen inputs (fingerprint recomputed with the employed-ranges rule: SCHEDULED reactivations projected, VOIDED ones excluded); calculate **from frozen inputs only**; must equal the expected amounts; insert or update entitlement, attempt (`submitted_at = batch.created_at`; correction note copied from the item, v3.3) and periods; deferral → USED; item → SUBMITTED; or item → EXCLUDED (`ALREADY_SUBMITTED` / `SUBMISSION_VERIFICATION_FAILED`) | Faculty + item locks. **UNIQUE(faculty, year, month)** on entitlements → 409. UNIQUE `attempt_id` on items. One failing member never rolls back the others |
| **Finalize batch** | Lock the batch row; confirm no QUEUED items; counts; `COMPLETED` / `PARTIALLY_COMPLETED` | Conditional `WHERE processing_status='PROCESSING'` |
| Recovery (start-up / "Resume batch") | Re-runs **Materialize** for QUEUED items, then **Finalize**. No new batch, no new items, no month-rule check | As above |
| Resubmit rejected | A `RESUBMISSION` batch through the same three steps. The item freezes `expected_entitlement_id`, the next attempt number and the correction note (v3.3) | Entitlement status + `latest_attempt_number` verified at materialization; `@Version` |
| **Approve payment** | Conditional update attempt → APPROVED, entitlement → SUCCESSFUL, generate PDF, insert slip, notify Faculty, audit | Conditional update `WHERE decision='PENDING'`. UNIQUE slip on entitlement. "Approve all eligible" = one transaction per item, with results reported per item |
| Schedule deactivation | Lock faculty row, apply the decision-5 guard (QUEUED counts as pending), insert the change (SCHEDULED), set the open period's `end_date` and `ended_by_change_id`, audit | Faculty lock. Scheduled marker unique |
| Schedule reactivation (v3.1) | Lock user and faculty rows, apply the **scheduling guard** against month(*R*)'s payroll state (the only point where payroll state is checked), record `basis_period_id`, insert the change (SCHEDULED), audit. **No period is created yet.** From commit, payroll projects employment from *R* | Faculty lock. Scheduled marker unique |
| **Apply a due scheduled change** (processor: start-up, daily/hourly, login; v3) | One change per transaction: lock rows; **claim** with `UPDATE … SET state='APPLIED' … WHERE state='SCHEDULED'` (0 rows → already done, stop); **application-time validation** (still DEACTIVATED, no open period, latest period = `basis_period_id` and ends before *R*; **no payroll-state checks**) or else → VOIDED with reason, audit FAILURE, notify the Higher Admin, listing any affected payroll. The VOIDED state removes the projection in the same commit: QUEUED items later fail verification and are excluded, and materialized entitlements are flagged, never modified. Reactivation: open period (start = **effective date**), employment ACTIVE, account ACTIVE or INVITED (+ token), salary untouched, increase `session_version`, audit, notify. Deactivation: status DEACTIVATED / INACTIVE, revoke tokens, increase `session_version`, audit | Conditional claim (safe to re-run or overlap). UNIQUE `started_by_change_id` and open-period marker → no duplicate period |
| Policy version | Insert only | UNIQUE `version_number` |

Why one transaction per faculty member in bulk operations? If all 20 shared one transaction, a single duplicate or validation error would roll back the other 19. That contradicts "exclude that faculty member without blocking the remaining eligible faculty".

Watch out: Spring ignores `@Transactional` when a method calls another method **in the same class**, because the call skips Spring's proxy. That is why the per-item work lives in a separate bean.

## 12. Reporting support
- **Monthly expenditure and successful totals:** `SUM(attempt.net_amount)` over approved attempts, grouped by `(salary_year, salary_month)`.
- **Pending and rejected totals:** grouped by entitlement status.
- **Trends:** the same queries over a range of months.
- **Faculty-wise history:** queried per `faculty_id`.
- **Index:** `(salary_year, salary_month, status)` on `payroll_entitlements`.
- **Financial-year totals:** months April through March, computed in the service.
- There is no department dimension anywhere, as required.

---

## 13. Traceability: requirement → tables and constraints

| Requirement | Supported by |
|---|---|
| Three roles, one Higher Admin | `users.role` CHECK; `higher_admin_marker` UNIQUE + CHECK; bootstrap |
| No public registration; who creates whom | `users.created_by_user_id`; service role checks; audit |
| Activation and reset links (single-use, time-limited) | `account_tokens` (hash UNIQUE, `expires_at`, conditional `used_at`) |
| Invalidate sessions on reset or change | `users.session_version` + request filter |
| Case-insensitive global email uniqueness | `users.email_normalized` UNIQUE |
| Employee ID: sequential, never reused, ≥ 3 digits | `employee_id_counter` row lock; `faculty.employee_number` / `employee_id` UNIQUE |
| Every Faculty member has an initial employment period, created atomically (v3 correction 2) | Create Faculty transaction (§11); `employment_periods` open-marker CHECK + UNIQUE |
| Duplicate-faculty warning | Index on name + DOB (lookup only) |
| Faculty always Active on creation; status only via workflow | `faculty.employment_status` default; `account_status_changes` |
| Deactivation and reactivation history (reason, date, actor, remarks) | `account_status_changes` |
| Deactivation month prorated; last day inclusive | `employment_periods.end_date`; `payroll_attempts.eligible_days`; periods |
| Reactivation: first day inclusive, last approved salary resumes, month prorated | `employment_periods` (new row); `salary_revisions` timeline (no automatic policy change) |
| Scheduled reactivation applied automatically, idempotent, safe after downtime (v3 correction 3) | §2.7 processor; `account_status_changes.state` (SCHEDULED / APPLIED / VOIDED) conditional claim; UNIQUE `employment_periods.started_by_change_id`; start = effective date |
| Reactivation scheduling guard against already-fixed months (SUCCESSFUL month(*R*) → earliest *R* is the 1st of the following month) | Faculty lock + entitlement / QUEUED-item check, **at scheduling only** (§2.6) |
| A validly scheduled reactivation survives later payroll submission and recovery (v3.1) | Payroll projection; application-time validation without payroll checks; `account_status_changes.basis_period_id`; fingerprint unchanged on application |
| Projection lifecycle: included only while SCHEDULED, replaced by its real period when APPLIED, removed when VOIDED (v3.2) | `account_status_changes.state`; single employed-ranges rule (§2.6) used for eligibility, capture and verification; faculty row lock serializes the processor and materialization; `SUBMISSION_VERIFICATION_FAILED`; materialized entitlements flagged, not modified |
| Deactivation guard when payroll is already submitted (decision 5) | Faculty lock + entitlement status check |
| Admin and Higher Admin fields; Indian mobile format | `users` (name, email, phone); phone CHECK (MySQL) + backend validation |
| Reactivation remarks optional (correction B) | `account_status_changes.remarks` nullable |
| DOJ locked after initial salary approval (decision 7) | `faculty.initial_salary_approved`; supersede + new INITIAL proposal |
| Profile changes need approval; old and new values kept | `profile_change_requests` + `profile_change_items` |
| Versioned salary policy; scheduled versions immutable | `salary_policy_versions` (insert-only, triggers) |
| Revision uses the policy in force on its effective date; values frozen | `salary_revisions.policy_version_id` + copied percentages and amounts |
| Revision approval history; rejection reason | `salary_revisions.status`, `decided_*`, `rejection_reason` CHECK |
| No overlapping revisions; one salary start per month (decision 2) | `pending_marker` UNIQUE; `effective_month_key` UNIQUE (released on reject, withdraw or supersede); service ordering check |
| Pending proposal keeps its policy version (correction C) | `salary_revisions.policy_version_id` never updated; WITHDRAWN / REJECTED + new proposal |
| Initial salary from DOJ before activation | `revision_type='INITIAL'`; token issued only on its approval |
| Q5 payroll lock | Faculty row lock + service checks against `payroll_entitlements` and `salary_revisions` |
| LOP per faculty-month; validation | `lop_records` UNIQUE + CHECKs; backend month-length check |
| LOP corrections block that member's payroll | `lop_correction_requests` pending marker; exclusion reason |
| LOP locked after submission | Entitlement status check; `payroll_attempts.unpaid_days` copy |
| Q1 split-month allocation; eligible-day basis and calendar-day money (decision 3) | `payroll_attempt_periods.eligible_days`, `unpaid_days_allocated`, `lop_amount`; `payroll_attempts.days_in_month` |
| Unpaid days ≤ eligible days | Backend check at entry and submission; `CHECK unpaid_days <= eligible_days` on attempts |
| Current month only for new submissions | Service check (business time zone) when creating an entitlement; `submission_basis` |
| Narrow past-month exception (decision 6) | `payroll_deferrals` (created only by a late revision decision; one-time USED); `payroll_entitlements.deferral_id` |
| Late approval of a validly proposed revision | Effective date validated at proposal only; decision allowed after the month ends |
| One entitlement per faculty-month; 409 | `payroll_entitlements` UNIQUE(faculty, year, month) |
| Double-click protection | `payroll_batches.idempotency_key` UNIQUE; conditional decision updates |
| Partial approval; per-item tracking | One attempt per faculty; per-item decision |
| Rejected attempts preserved; resubmission | `payroll_attempts` (never deleted), `attempt_number`, `correction_note`; the note frozen on `payroll_batch_items.correction_note` so recovery writes the same text (v3.3) |
| Net > 0 | CHECK on `salary_revisions.net_amount` and `payroll_attempts.net_amount`; exclusion `NET_NOT_POSITIVE` |
| Batch summary with excluded members | `payroll_batches` counts + `payroll_batch_items` (EXCLUDED + reason) |
| Bulk crash recovery without duplicates (correction A) | `payroll_batches.processing_status`; QUEUED items; item status committed with its payroll rows; entitlement UNIQUE |
| Deterministic recovery across month-end (v3 correction 1) | `payroll_batch_items` frozen inputs + `expected_*` amounts + `calculation_version`; reservation UNIQUE; month rule only in Tx 1; `payroll_attempts.submitted_at` = `payroll_batches.created_at`; `SUBMISSION_VERIFICATION_FAILED` exclusion |
| Original submission timestamp, month and selected faculty preserved | `payroll_batches.created_at` / salary month (immutable); items inserted only in Tx 1 |
| Approval = SUCCESSFUL + slip | Approval transaction; `salary_slips` UNIQUE on entitlement |
| Slip number format | `salary_slips.slip_number` UNIQUE |
| Immutable history and slips | Snapshot columns, stored PDF + SHA-256, MySQL triggers |
| Split-month slip | `payroll_attempt_periods` (1–2 rows) |
| Notifications | `notifications` + index |
| Failed login with an unknown email audited without inventing a user or role (v3.3) | `audit_logs`: NULL `actor_user_id` and `actor_role`, `actor_name = 'ANONYMOUS'`, email in `new_values`; CHECK role present whenever a user is named |
| Immutable audit logs, Higher Admin only | `audit_logs` (insert-only, triggers); endpoint secured to HIGHER_ADMIN |
| Dashboards and reports; no department reporting | Aggregates over entitlements, attempts, users, requests; indexes |
| Indian financial year | Service-level date range (Apr–Mar) |

---

## 14. Decisions incorporated in v2 (all §14 items are resolved)

| Item | Final decision | Where in this design |
|---|---|---|
| 1 | Admin and Higher Admin: first name, last name, email, phone (Indian mobile 6–9 + 9 digits) | §2.1 |
| 2 | One pending or approved salary start per faculty per month, initial included. Rejection (and withdrawal or supersession) releases the month | §4.2 |
| 3 | Unpaid days ≤ eligible days. Allocation by eligible days per period. Money divides by calendar days | §5.3, §6.6 |
| 4 | Reactivation: today or later, first day inclusive, last approved salary resumes (no automatic new policy), month prorated | §2.3, §2.6 |
| 5 | Deactivation guard against PENDING / SUCCESSFUL / REJECTED entitlements | §2.6 |
| 6 | **Changed from v1:** late decision allowed; a narrow past-month exception through `payroll_deferrals` | §4.2, §6.3, §6.4 |
| 7 | DOJ changeable through approval until initial salary approval, then locked | §2.2, §3.2 |
| A | Batch processing status + queued items + recovery | §6.1, §6.2, §11 |
| B | Reactivation remarks optional | §2.6 |
| C | Pending proposals keep their policy version. Change only through reject / withdraw + new proposal | §4.2 |

### How I reconciled your instructions (please check)
1. **Decision 7 vs correction C.** Decision 7 says the pending initial salary's effective date "must be updated" when the DOJ changes, while C says proposals must never be silently modified.
   - I satisfy both by **superseding**: the old proposal is closed as `SUPERSEDED`, and a new pending INITIAL proposal is created with the new DOJ and the policy in force on it. Both stay in history, and the Higher Admin is notified.
2. **Withdrawal.** C mentions "explicitly withdrawn", so the proposing Admin can withdraw their own **pending** revision, with a required reason. This is the only new user action in v2.
3. **Remarks on "Other".** v1 required remarks when the reason is OTHER. The requirements say remarks are optional, so v2 makes remarks optional everywhere.
4. **Recovery across month end.** A bulk batch created during its month but finished by recovery after the month ends still counts as an in-month submission (§6.2, step 5). This doesn't expand the exception: recovery only completes items that were queued in time.

There are **no remaining open questions** that affect the schema.

## 15. Changes in v3 (targeted corrections from the v2 review)

| # | Correction | Sections changed |
|---|---|---|
| 1 | **Deterministic batch recovery.** The submission (Tx 1) freezes every calculation input on the item and reserves the faculty-month. Materialization, including recovery, calculates from the frozen inputs only, must reproduce the reviewed amounts, uses the original submission time, and never re-checks the month rule. Added the frozen-input and reservation columns to `payroll_batch_items`, the `SUBMISSION_VERIFICATION_FAILED` reason, and `payroll_attempts.materialized_at`. The LOP lock, Q5 and the deactivation guard now treat a QUEUED item as submitted | §1, relationship overview, §4.2, §5.1, §6.1, §6.2, §6.5, §11, §13 |
| 2 | **Initial employment period** created inside the Create Faculty transaction (start = DOJ, end NULL, started_by NULL, marker 'Y'). Added a marker/end-date CHECK and UNIQUE on `started_by_change_id` and `ended_by_change_id` | §2.3, §11, §13 |
| 3 | **Scheduled reactivation processing.** New §2.7 processor for both kinds of change: start-up + daily/hourly + login trigger; conditional claim; validation with a new `VOIDED` state and `void_reason`; the period opens on the effective date; salary untouched; sessions refreshed; audited. Payroll projects a scheduled reactivation. A reactivation guard mirrors decision 5 | §2.6, §2.7, §11, §13 |

**Table count:** still **21**. No table was added or removed in v3; only columns and constraints changed.

**One consistency rule added (please check):** the **reactivation guard** in §2.6.
- Without it, someone deactivated mid-month whose month was already paid for the days before the deactivation could be reactivated later in that same month. Their post-reactivation days could then never be paid, because there is one entitlement per month.
- The guard mirrors decision 5 exactly, so it doesn't change any settled decision.

## 16. Change in v3.1 (reactivation guard vs application validation)

| Change | Sections |
|---|---|
| Split the single "reactivation guard" into **A. a scheduling guard** (checks month(*R*)'s payroll state, once, at scheduling) and **B. application-time validation** (checks only that the scheduled change is still applicable; **never** checks payroll state) | §2.6, §2.7 |
| Added `account_status_changes.basis_period_id` (nullable FK), so application can detect genuine out-of-band changes to employment history | §2.6, §2.7, §11 |
| Reworded the SUCCESSFUL rule: if month(*R*) is already SUCCESSFUL, no reactivation can take effect in that month. The earliest *R* is the 1st of the following month, whose payroll state is evaluated independently | §2.6 |
| Clarified that a QUEUED item or entitlement created **after** scheduling already includes the projected employment, and that applying the reactivation leaves the fingerprint unchanged | §2.6, §6.2, §11, §13 |
| VOIDED handling for genuine out-of-band conflicts now also flags affected payroll | §2.7 |

**Table count:** still **21** (one nullable column added).

**Worked example: reactivation effective 15 December**
1. **1 Dec:** the Higher Admin schedules a reactivation with *R* = 15 Dec. December has no entitlement or QUEUED item, so **scheduling guard A allows it**, and `basis_period_id` is recorded.
2. **5 Dec:** the Admin submits December payroll. Projection gives eligible days 15–31 (17 days). The item is QUEUED with a fingerprint over {15–31 Dec}, and the reviewed amounts use those 17 days.
3. **15 Dec:** the processor claims the reactivation. **Application validation B** checks only that the user is still DEACTIVATED, there is no open period, and the latest period is still `basis_period_id` and ends before 15 Dec. All of these pass. It does **not** look at the QUEUED item or any PENDING_APPROVAL entitlement, so it does not void the reactivation.
4. The period opens with `start_date` = 15 Dec. The employed ranges are still {15–31 Dec}, so the fingerprint is identical.
5. **Recovery:** if the batch crashed and resumes on 16 Dec, or on 3 Jan, materialization recomputes the fingerprint. It matches, so the item is SUBMITTED for exactly the 17 days and amounts the Admin reviewed, at the original submission time.
6. **Downtime:** if the processor only runs on 18 Dec, it still opens the period from 15 Dec, so the result is the same.
7. **Out of band:** only a genuine out-of-band change, for example a system-level edit to the employment history, makes validation B fail. Then the reactivation is VOIDED with a reason, audited, and the Higher Admin is notified, with the affected December payroll listed. From that commit the projection is gone: a still-QUEUED December item is EXCLUDED with `SUBMISSION_VERIFICATION_FAILED`, and an already-materialized entitlement is flagged for review, not modified (lifecycle defined in v3.2, §17).

## 17. Change in v3.2 (projection lifecycle and metadata)

| Change | Sections |
|---|---|
| Defined **one employed-ranges rule**, used for eligibility, fingerprint capture and fingerprint verification. A reactivation is projected **only while `state = SCHEDULED`**. Once APPLIED, its real period (start = original *R*) replaces the projection with identical ranges. Once VOIDED, it is not counted at all | §2.6 |
| VOIDED consequences made explicit:<br>• QUEUED items that captured the projection fail verification and are committed as EXCLUDED (`SUBMISSION_VERIFICATION_FAILED`), never materialized with stale employment.<br>• Already-materialized entitlements are flagged for Higher Admin review and are **not modified** | §2.7, §6.2 |
| Documented that the faculty row lock serializes the processor and item materialization, so a void and a materialization can't interleave | §6.2, §11 |
| Header source reference corrected to `REQUIREMENTS.md` v1.3.1 | Header |

**Table count:** still **21**. There are no schema changes in v3.2: the existing `account_status_changes.state` column already carries the lifecycle.

## 18. Changes proposed in v3.3 (Milestone 5 planning)

| Change | Sections |
|---|---|
| **Frozen correction note (decision 9A).** New nullable column `payroll_batch_items.correction_note VARCHAR(1000)`. The QUEUED consistency CHECK gains `(expected_attempt_number = 1 AND correction_note IS NULL) OR (expected_attempt_number > 1 AND correction_note IS NOT NULL)`. The application rejects blank (after trimming) and over-1,000-character notes. The note is captured in Transaction 1, copied unchanged into the attempt at materialization, never replaced during recovery, and has no update path after queueing | §6.2, §11, §13 |
| **Anonymous actor for failed logins (decision 10A).** `audit_logs.actor_role` may be NULL, but only for an unauthenticated actor. A `LOGIN_FAILED` for an unknown email stores NULL user and role, `actor_name = 'ANONYMOUS'` and the typed email in `new_values`. New `CHECK (actor_role IS NOT NULL OR actor_user_id IS NULL)`. Known-user failures are unchanged, and secrets are never stored. Follow-up: API v1.1 must allow a `null` `AuditLogResponse.actor.role` before the audit-log response is implemented | §8, §13 |

**Table count:** still **21**. One new column (`payroll_batch_items.correction_note`) and the related constraints: the extended QUEUED consistency CHECK and the new `audit_logs` actor CHECK. No existing business workflow or table was otherwise changed. The two approved additions are limited to the frozen resubmission correction note and the anonymous failed-login audit representation. Both additions introduce new rules: the two-way correction-note rule (with its application validation) and the anonymous-actor rule for failed logins.

Individual decisions 9A and 10A were approved on 2026-12-05, and this complete v3.3 document was **APPROVED** by Nitya on 2026-12-05.

