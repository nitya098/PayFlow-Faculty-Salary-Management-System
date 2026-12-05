# PayFlow: REST API Specification (Milestone 3)

**Status:** **APPROVED** v1.1 (Milestone 3 approved 2026-12-05). v1.1 records the visibility decisions VD-1 to VD-3 (§21). There are no open questions.
**Baselines:** `docs/REQUIREMENTS.md` v1.3.1 · `docs/DATABASE_DESIGN.md` v3.2 (approved, unchanged by this document).
**Scope:** the complete HTTP contract between the React frontend and the Spring Boot backend. **87 endpoints.**
**Not in scope:** implementation. This document defines contracts only.

---

## 0. How to read this document

Each endpoint has an id (`E01`…`E87`) and this block:

| Field | Meaning |
|---|---|
| **Roles** | `F` = FACULTY, `A` = ADMIN, `HA` = HIGHER_ADMIN, `Public` = no login. **Always enforced by the backend** (Spring Security rules + method checks); the frontend only hides what the user can't use |
| **Tx** | ✔ = one database transaction (details in `DATABASE_DESIGN.md` §11). `per-item` = one transaction per item. ✘ = read-only |
| **Audit** | Action name written to `audit_logs` (§8 of the design). Failures and denials are also audited where marked |
| **Notify** | Who receives an in-app notification |
| **Errors** | Error codes from §1.6, with HTTP status |

DTO names (`…Request`, `…Response`) are defined next to the endpoint that first uses them, or in §2 when shared. **Entities are never exposed.**

---

## 1. Global conventions

### 1.1 Base URL and format
- **Base path:** `/api`. There is no version segment for this academic app; breaking changes would introduce `/api/v2`.
- **Format:** `application/json; charset=UTF-8`. Field names use camelCase, and enum values use UPPER_SNAKE_CASE, matching the database CHECK values.
- **Dates:** `YYYY-MM-DD`. **Timestamps:** ISO-8601 in UTC (`2026-12-04T10:15:30Z`). The frontend displays them in Asia/Kolkata.
- **Business "today" and "current month"** are always evaluated by the backend in the business time zone **Asia/Kolkata**. The client never sends "today".
- **Salary month:** `salaryYear` (int) + `salaryMonth` (1–12) in bodies. In query strings, `yearMonth=YYYY-MM` is used.
- **Money:** a **JSON string** with exactly 2 decimals, for example `"45000.00"`. This avoids JavaScript floating-point errors. The server parses it into `BigDecimal`. **Percentages:** strings with 2 decimals, for example `"20.00"`.
- **Server-calculated amounts are never accepted from the client.** Salary components, gross, deductions, net and LOP are always computed by the backend. Requests contain only Basic Pay, dates and day counts.

### 1.2 Authentication, sessions, CSRF, CORS and cookies
- **Session:** Spring Security, server-side `HttpSession`. **No JWT.**
  - The cookie is `JSESSIONID`, set `HttpOnly`, `SameSite=Lax`, and `Secure` in the prod profile.
  - The session id changes at login (session-fixation protection).
  - Idle timeout is **30 minutes** (configurable).
- **Session validity:** each request compares the session's stored `sessionVersion` with `users.session_version` and checks `account_status = ACTIVE` (design §9). On a mismatch the session is invalidated and the response is `401 SESSION_EXPIRED`.
- **CSRF:** enabled for every state-changing request (POST, PUT, PATCH, DELETE), including login and the public token endpoints.
  - **Mechanism:** a cookie-based CSRF token repository. The cookie `XSRF-TOKEN` is readable by JavaScript and is echoed back in the `X-XSRF-TOKEN` header. This is the Spring Security "SPA" configuration.
  - **Bootstrapping:** the frontend calls **E01** once at start-up to obtain the cookie. Axios sends the header automatically for same-origin requests.
  - **Missing or invalid token:** `403 CSRF_TOKEN_INVALID`.
- **CORS:**
  - **Dev:** the Vite dev server proxies `/api` to `http://localhost:8080`, so the browser sees one origin and **no CORS is needed.**
  - **Prod:** allowed origins come from the `PAYFLOW_ALLOWED_ORIGINS` environment variable. Credentials are allowed, methods are GET/POST/PUT, and the headers allowed are `Content-Type`, `X-XSRF-TOKEN` and `Idempotency-Key`. Wildcards are never used with credentials.
- **401 vs 403:**
  - `401 UNAUTHENTICATED`: no valid session.
  - `403 ACCESS_DENIED`: logged in, but the role doesn't allow the action.
  - **Ownership checks** (for example, a Faculty member opening someone else's slip) return **`404 NOT_FOUND`**. This avoids revealing that the record exists.

### 1.3 Pagination, filtering and sorting
- **Query parameters:**
  - `page` (0-based, default 0)
  - `size` (default 20, max 100; larger values → `400 VALIDATION_FAILED`)
  - `sort=field,asc|desc` (repeatable). The allowed sort fields are listed per endpoint; any other field → `400 INVALID_SORT_FIELD`.
- **Paged response envelope (`PageResponse<T>`):**
```json
{ "content": [ ... ], "page": 0, "size": 20, "totalElements": 134, "totalPages": 7, "sort": ["createdAt,desc"] }
```
- **Filters:** plain query parameters, combined with AND. Text search uses `q` and is case-insensitive.

### 1.4 Error response format
Every error uses **RFC 9457 Problem Details** (`application/problem+json`), as produced by Spring's `ProblemDetail`, with two PayFlow extension fields:
```json
{
  "type": "https://payflow.local/errors/email-already-exists",
  "title": "Conflict",
  "status": 409,
  "detail": "An account with this email address already exists. Please use a different email address.",
  "instance": "/api/faculty",
  "code": "EMAIL_ALREADY_EXISTS",
  "timestamp": "2026-12-04T10:15:30Z",
  "fieldErrors": [ { "field": "email", "message": "An account with this email address already exists. Please use a different email address." } ],
  "details": { }
}
```
- `code` is stable and machine-readable; the frontend switches on it. `detail` is the user-facing message.
- `fieldErrors` is present for validation errors. `details` carries structured extras, for example `matches` for the duplicate-faculty warning or `earliestEffectiveFrom`.
- **`500 INTERNAL_ERROR` never reveals** stack traces, SQL or class names. It contains a `traceId` that is also written to the server log.

### 1.5 Idempotency and concurrency
- **`Idempotency-Key` header (UUID v4)** is **required** on payroll submissions (E58, E59, E60). It maps to `payroll_batches.idempotency_key` (UNIQUE).
  - The browser generates the key **when the confirmation dialog opens**, and reuses it for retries of that dialog.
  - **Same key + same payload** → the original batch is returned (`200`), and it is resumed if it is still PROCESSING.
  - **Same key + different payload** → `409 IDEMPOTENCY_KEY_REUSED`.
  - **Missing or malformed key** → `400 IDEMPOTENCY_KEY_REQUIRED`.
- **Decisions** (approve, reject, withdraw) use conditional updates (`WHERE status = pending`). A second or concurrent decision gets `409 ALREADY_DECIDED` and changes nothing. Bulk approve (E70) has an optional key, because it is naturally idempotent per item.
- **Optimistic locking:** editable resources return `version`. Update requests that send `version` get `409 STALE_VERSION` if someone else changed the record first. This applies to LOP edits (E48).
- **Database UNIQUE violations** caused by races (email, entitlement per faculty-month, reservation, pending markers) are translated to the matching `409` code. They are never shown as a 500.

### 1.6 Error code catalogue

| HTTP | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Bean Validation failure; `fieldErrors` lists each field |
| 400 | `MALFORMED_REQUEST` | Unparseable JSON, wrong types, unknown enum value |
| 400 | `INVALID_SORT_FIELD` | Sort field not allowed |
| 400 | `PASSWORD_POLICY_VIOLATION` | Fewer than 8 characters, or missing an uppercase letter, lowercase letter, digit or special character |
| 400 | `PASSWORD_CONFIRMATION_MISMATCH` | New password ≠ confirmation |
| 400 | `CURRENT_PASSWORD_INCORRECT` | Change password: current password wrong |
| 400 | `IDEMPOTENCY_KEY_REQUIRED` | Missing or invalid `Idempotency-Key` |
| 400 | `DATE_IN_FUTURE` | DOB or DOJ in the future |
| 400 | `DATE_IN_PAST` | Revision, deactivation, reactivation or policy effective date before today |
| 400 | `INVALID_PHONE` | Not 10 digits starting with 6–9 |
| 400 | `UNPAID_DAYS_OUT_OF_RANGE` | Negative, not a whole number, or more than the calendar days |
| 400 | `UNPAID_DAYS_EXCEED_ELIGIBLE_DAYS` | More than the eligible employment days in that month |
| 400 | `NET_SALARY_NOT_POSITIVE` | PF + PT ≥ Gross (salary proposal) |
| 400 | `FIELD_NOT_CHANGEABLE` | Field not allowed for this request kind or role |
| 400 | `REASON_NOT_ALLOWED_FOR_ROLE` | For example TRANSFERRED for a Faculty member |
| 401 | `UNAUTHENTICATED` | No session |
| 401 | `SESSION_EXPIRED` | Session timed out or invalidated (password change or reset, deactivation) |
| 401 | `INVALID_CREDENTIALS` | Wrong email or password (generic; doesn't reveal which) |
| 403 | `ACCESS_DENIED` | Role not permitted |
| 403 | `CSRF_TOKEN_INVALID` | Missing or invalid CSRF token |
| 403 | `ACCOUNT_DEACTIVATED` | Correct credentials, but the account is deactivated |
| 404 | `NOT_FOUND` | Resource missing **or not visible to this user** |
| 404 | `TOKEN_INVALID` | Unknown activation or reset token |
| 409 | `EMAIL_ALREADY_EXISTS` | The exact required message |
| 409 | `POSSIBLE_DUPLICATE_FACULTY` | Name + DOB match. `details.matches[]`; resend with `confirmDifferentPerson=true` |
| 409 | `ALREADY_DECIDED` | The request, revision or attempt is no longer pending |
| 409 | `PENDING_REQUEST_EXISTS` | An open profile-change request already exists for that person |
| 409 | `PENDING_REVISION_EXISTS` | The Faculty member already has a pending salary revision |
| 409 | `SALARY_MONTH_OCCUPIED` | Another live salary start already exists in that month (decision 2) |
| 409 | `REVISION_MONTH_LOCKED_BY_PAYROLL` | Q5: payroll exists or is queued for that month. `details.earliestEffectiveFrom` |
| 409 | `INITIAL_SALARY_STATE_CONFLICT` | INITIAL proposed when one is already pending or approved, or a REVISION before the initial salary is approved |
| 409 | `FACULTY_NOT_ACTIVE` | Action requires employment status ACTIVE |
| 409 | `DOJ_LOCKED` | Initial salary is already approved (decision 7) |
| 409 | `LOP_LOCKED` | The month is QUEUED, PENDING_APPROVAL or SUCCESSFUL |
| 409 | `LOP_MONTH_NOT_EDITABLE` | A future month, or a past month without a REJECTED entitlement or OPEN deferral |
| 409 | `PENDING_LOP_CORRECTION_EXISTS` | Open LOP correction request for that month |
| 409 | `STALE_VERSION` | Optimistic-lock conflict |
| 409 | `SCHEDULED_CHANGE_EXISTS` | A deactivation or reactivation is already scheduled |
| 409 | `ACCOUNT_STATE_CONFLICT` | For example, deactivating an already deactivated account, reactivating an active one, or resending activation for an ACTIVE account |
| 409 | `DEACTIVATION_BLOCKED_BY_PAYROLL` | Decision 5: the month containing E has a QUEUED item or PENDING_APPROVAL |
| 409 | `DEACTIVATION_BEFORE_PAID_MONTH_END` | Decision 5: SUCCESSFUL month; `details.earliestEffectiveDate` = last day of that month |
| 409 | `REACTIVATION_BLOCKED_BY_PAYROLL` | Scheduling guard A: QUEUED or PENDING_APPROVAL in month(R) |
| 409 | `REACTIVATION_MONTH_ALREADY_PAID` | Scheduling guard A: SUCCESSFUL in month(R); `details.earliestEffectiveDate` = 1st of next month |
| 409 | `PAYROLL_MONTH_NOT_OPEN` | Not the current month, and no OPEN deferral |
| 409 | `DUPLICATE_PAYROLL_SUBMISSION` | Individual submission for a faculty-month that already has an entitlement or reservation |
| 409 | `PAYROLL_NOT_ELIGIBLE` | Individual submission is ineligible; `details.reasonCode` uses the batch reason codes |
| 409 | `ENTITLEMENT_NOT_REJECTED` | Resubmission of an entitlement that isn't REJECTED |
| 409 | `BATCH_NOT_PROCESSING` | Resume on a finished batch (informational; returns the batch) |
| 409 | `IDEMPOTENCY_KEY_REUSED` | Same key, different payload |
| 410 | `TOKEN_EXPIRED_OR_USED` | Activation or reset token expired, used or revoked |
| 429 | `RATE_LIMITED` | Too many login or forgot-password attempts (in-memory limiter). `Retry-After` header |
| 500 | `INTERNAL_ERROR` | Unexpected failure; the transaction is rolled back; `traceId` |

### 1.7 Audit and notification principles
- Successful state-changing actions write their audit row **in the same transaction**. Failed or denied attempts at sensitive actions are written in a **separate** transaction (`REQUIRES_NEW`). These include login failure, authorization denial on mutation endpoints, and payroll exclusions.
- Notifications are inserted in the same transaction as the action. **Emails** (activation and reset only) are sent **after commit**.
- Read-only endpoints are not audited, except audit-log access itself (`AUDIT_LOG_VIEWED`, rate-limited to one entry per session per hour).

---

## 2. Shared DTOs

**`CurrentUserResponse`**
```json
{ "userId": 12, "role": "FACULTY", "firstName": "Asha", "lastName": "Rao", "email": "asha.rao@uni.edu",
  "accountStatus": "ACTIVE", "dashboardPath": "/faculty/dashboard",
  "faculty": { "facultyId": 7, "employeeId": "007", "designation": "ASSISTANT_PROFESSOR" } }
```
`faculty` is `null` for Admin and Higher Admin. `dashboardPath` is `/faculty/dashboard`, `/admin/dashboard` or `/higher-admin/dashboard`; the backend decides the role-based landing page.

**`UserSummary`**: `{ userId, role, firstName, lastName, email, phone, accountStatus, createdAt }`

**`FacultySummary`**: `{ facultyId, userId, employeeId, firstName, lastName, email, designation, employmentStatus, accountStatus, dateOfJoining, onboardingStage }`
- `onboardingStage` is derived:
  - `AWAITING_INITIAL_SALARY`: no live INITIAL proposal
  - `INITIAL_SALARY_PENDING`
  - `INITIAL_SALARY_REJECTED`: the last INITIAL proposal was rejected, withdrawn or superseded, with none live
  - `AWAITING_ACTIVATION`: approved, account INVITED
  - `ACTIVE`, or `DEACTIVATED`

**`FacultyDetailResponse`**: `FacultySummary` plus `{ phone, dateOfBirth, residentialAddress, initialSalaryApproved, scheduledStatusChange: StatusChangeResponse|null, currentSalary: SalaryComponents|null, version }`

**`SalaryComponents`** (always server-computed):
```json
{ "basicPay": "50000.00",
  "hraPct": "20.00", "hraAmount": "10000.00",
  "daPct": "10.00", "daAmount": "5000.00",
  "otherAllowancePct": "5.00", "otherAllowanceAmount": "2500.00",
  "grossAmount": "67500.00",
  "pfPct": "12.00", "pfAmount": "6000.00",
  "professionalTaxPct": "1.00", "professionalTaxAmount": "500.00",
  "totalDeductions": "6500.00", "netAmount": "61000.00" }
```

**`StatusChangeResponse`**: `{ changeId, userId, changeType: DEACTIVATION|REACTIVATION, reasonCode|null, effectiveDate, remarks|null, state: SCHEDULED|APPLIED|VOIDED, appliedAt|null, voidedAt|null, voidReason|null, actor: {userId, name, role}, createdAt }`

**`DeactivationRequest`**: `{ reasonCode (required; role-specific list), effectiveDate (required, ≥ today), remarks (optional, ≤ 500) }`
**`ReactivationRequest`**: `{ effectiveDate (required, ≥ today), remarks (optional, ≤ 500) }`

**`DecisionRejectRequest`**: `{ reason: string (required, 1–1000, trimmed, not blank) }`
**`WithdrawRequest`**: `{ reason: string (required, 1–1000) }`

**`ActorRef`**: `{ userId, name, role }`

---
## 3. Authentication, sessions and passwords

#### E01 `GET /api/auth/csrf`: Get the CSRF token
- **Roles:** Public · **Tx:** ✘
- **Response:** `204 No Content`. Sets the `XSRF-TOKEN` cookie. Called once when the SPA loads, and again after logout.

#### E02 `POST /api/auth/login`: Log in (one login page for all roles)
- **Roles:** Public · **Tx:** ✔ (`last_login_at`) · **Audit:** `LOGIN_SUCCEEDED`; `LOGIN_FAILED` (separate transaction; the email is recorded but never the password)
- **Body `LoginRequest`:** `{ email: string (required, email format, ≤ 254), password: string (required, ≤ 128) }`
- **200:** `CurrentUserResponse`. A new session cookie is issued; the frontend navigates to `dashboardPath`.
- **Errors:**
  - `400 VALIDATION_FAILED`
  - `401 INVALID_CREDENTIALS`: wrong email or password, **or** the account has no password yet (CREATED or INVITED). It is the same message in every case, to prevent user enumeration.
  - `403 ACCOUNT_DEACTIVATED`: only after a correct password.
  - `429 RATE_LIMITED`: 5 failures per email + IP within 15 minutes; in memory.
- **Rules:**
  - Before credentials are checked, any **due scheduled change** for that user is applied by the processor (design §2.7).
  - The email is matched against `email_normalized`.
  - The session stores `userId`, `role` and `sessionVersion`.

#### E03 `POST /api/auth/logout`: Log out
- **Roles:** F, A, HA · **Tx:** ✘ · **Audit:** `LOGOUT`
- **204.** Invalidates the session, clears `JSESSIONID`, and issues a new CSRF token.

#### E04 `GET /api/auth/me`: Current user
- **Roles:** F, A, HA · **200** `CurrentUserResponse` · **401** `UNAUTHENTICATED` or `SESSION_EXPIRED`
- Used on page refresh to restore the session state and choose the role layout.

#### E05 `POST /api/auth/password/change`: Change password
- **Roles:** F, A, HA · **Tx:** ✔ · **Audit:** `PASSWORD_CHANGED` · **Notify:** the user ("Your password was changed")
- **Body `ChangePasswordRequest`:** `{ currentPassword (required), newPassword (required, policy), confirmNewPassword (required) }`
- **204.**
- **Errors:** `400 CURRENT_PASSWORD_INCORRECT`, `PASSWORD_POLICY_VIOLATION`, `PASSWORD_CONFIRMATION_MISMATCH`, and `VALIDATION_FAILED` when the new password equals the current one.
- **Rules:** BCrypt hash; `session_version` + 1. **The current session is refreshed with the new version and stays logged in. Every other session is invalidated.**

#### E06 `POST /api/auth/password/forgot`: Request a reset link
- **Roles:** Public · **Tx:** ✔ (token) · **Audit:** `PASSWORD_RESET_REQUESTED` (only when the account exists)
- **Body:** `{ email (required, email format) }`
- **202** with an identical body every time: `{ "message": "If an account exists for this email, a password reset link has been sent." }`
- **Errors:** `429 RATE_LIMITED` per IP (10 per 15 min). The per-email limit (3 per 15 min) **silently** returns 202, so it doesn't reveal whether the address exists.
- **Rules:**
  - Only `ACTIVE` accounts get a link. Earlier reset tokens are revoked.
  - The token is random, and only its SHA-256 is stored. It expires after **30 minutes** (configurable).
  - The email is sent after commit. The dev profile also logs the link; prod never does. No password is ever emailed.

#### E07 `POST /api/auth/tokens/inspect`: Check an activation or reset link before showing the form
- **Roles:** Public · **Tx:** ✘
- **Body:** `{ token (required), purpose: ACTIVATION|PASSWORD_RESET (required) }`. It's a POST so that the token stays out of URLs and access logs.
- **200:** `{ purpose, valid: true, maskedEmail: "a***@uni.edu", firstName, expiresAt }`
- **Errors:** `404 TOKEN_INVALID` · `410 TOKEN_EXPIRED_OR_USED`

#### E08 `POST /api/auth/activate`: Activate an account by setting a password
- **Roles:** Public · **Tx:** ✔ · **Audit:** `ACCOUNT_ACTIVATED` · **Notify:** for Faculty, the Admins; for an Admin, the Higher Admin
- **Body `SetPasswordWithTokenRequest`:** `{ token, newPassword, confirmNewPassword }` (all required; password policy)
- **204.** The user must then log in through E02.
- **Errors:** `400 PASSWORD_POLICY_VIOLATION` / `PASSWORD_CONFIRMATION_MISMATCH` · `404 TOKEN_INVALID` · `410 TOKEN_EXPIRED_OR_USED`
- **Rules:**
  - The single-use token is consumed with a conditional update, so a double submit is harmless (`410`).
  - The account moves `INVITED → ACTIVE`, and `password_hash` and `activated_at` are set.
  - This also covers the **Higher Admin's one-time setup link** created at bootstrap.

#### E09 `POST /api/auth/password/reset`: Reset the password with a link
- **Roles:** Public · **Tx:** ✔ · **Audit:** `PASSWORD_RESET_COMPLETED` · **Notify:** the user
- **Body:** `SetPasswordWithTokenRequest` · **204**
- **Errors:** same as E08
- **Rules:** the token is consumed, the password updated, and `session_version` + 1, which **invalidates all existing sessions**.

---

## 4. My account and reference data

#### E10 `GET /api/me/account`: My Account / My Profile
- **Roles:** F, A, HA · **Tx:** ✘
- **200 `MyAccountResponse`:** `{ user: UserSummary, faculty: FacultyDetailResponse|null, pendingProfileRequest: ProfileChangeRequestResponse|null, canRequestChanges: boolean }`
- `canRequestChanges` is false for the Higher Admin, whose detail changes are handled outside the app.

#### E11 `POST /api/me/profile-change-requests`: Request a change to my own details
- **Roles:** F (kind `FACULTY_SELF` → approver ADMIN) or A (kind `ADMIN_SELF` → approver HIGHER_ADMIN). **HA → `403 ACCESS_DENIED`**, because that is a system-level procedure.
- **Tx:** ✔ · **Audit:** `PROFILE_CHANGE_REQUESTED` · **Notify:** for a Faculty request, all Admins; for an Admin request, the Higher Admin
- **Body `ProfileChangeCreateRequest`:**
```json
{ "changes": [ { "field": "PHONE", "newValue": "9876543210" }, { "field": "RESIDENTIAL_ADDRESS", "newValue": "..." } ],
  "explanation": "Moved house" }
```
  - **Allowed `field` values:**
    - Faculty: `FIRST_NAME`, `LAST_NAME`, `EMAIL`, `PHONE`, `DATE_OF_BIRTH`, `RESIDENTIAL_ADDRESS`, `DESIGNATION`, `DATE_OF_JOINING`
    - Admin: `FIRST_NAME`, `LAST_NAME`, `EMAIL`, `PHONE`
  - **Limits:** 1–8 distinct fields. Each `newValue` is validated with that field's rules (email format, phone pattern, DOB not in the future, designation enum, and so on). `explanation` is optional (≤ 1000).
- **201** `ProfileChangeRequestResponse`
- **Errors:**
  - `400 VALIDATION_FAILED` / `FIELD_NOT_CHANGEABLE`. `DATE_OF_JOINING` after initial salary approval → `409 DOJ_LOCKED`. In practice a Faculty member can only log in after that approval, so DOJ is effectively not self-changeable.
  - `409 PENDING_REQUEST_EXISTS`: one open request per person.
  - `409 EMAIL_ALREADY_EXISTS`: checked now, and **checked again at approval**.
- **Rules:** official values stay unchanged until approval; `old_value` is captured now.

**`ProfileChangeRequestResponse`:** `{ requestId, kind, approverRole, target: UserSummary, requestedBy: ActorRef, items: [{ field, oldValue, newValue }], explanation, status: PENDING|APPROVED|REJECTED, decidedBy: ActorRef|null, decidedAt, rejectionReason, createdAt }`

#### E12 `GET /api/me/profile-change-requests`: My requests
- **Roles:** F, A · **Query:** `status`, `page`, `size`, `sort` (`createdAt`) · **200** `PageResponse<ProfileChangeRequestResponse>`

#### E13 `GET /api/me/profile-change-requests/{requestId}`
- **Roles:** F, A (own requests only; otherwise `404`) · **200** `ProfileChangeRequestResponse`

#### E14 `GET /api/reference-data`: Enumerations for forms
- **Roles:** F, A, HA · **Tx:** ✘
- **200:**
  - `designations[]`
  - `facultyDeactivationReasons[]` and `adminDeactivationReasons[]`
  - `profileFields` by role
  - `payrollExclusionReasons[]` with labels
  - `businessTimeZone`
  - `currentYearMonth`, the server's business "now"
- Single source for dropdowns, so the frontend never hard-codes business lists.

---

## 5. Admin account management (Higher Admin)

#### E15 `POST /api/admins`: Create an Admin account
- **Roles:** HA · **Tx:** ✔ · **Audit:** `ADMIN_CREATED` · **Notify:** — (the activation **email** is sent after commit)
- **Body `CreateAdminRequest`:** `{ firstName (1–60), lastName (1–60), email (email, ≤ 254), phone (^[6-9][0-9]{9}$) }`, all required
- **201** `UserSummary` with `accountStatus: INVITED`
- **Errors:** `400 VALIDATION_FAILED` / `INVALID_PHONE` · `409 EMAIL_ALREADY_EXISTS`
- **Rules:** inserts `users` with role ADMIN and `created_by` = the Higher Admin, then `CREATED → INVITED` with an `ACTIVATION` token (48 h), all in one transaction. **No endpoint can create a HIGHER_ADMIN.**

#### E16 `GET /api/admins`: List Admins
- **Roles:** HA · **Query:** `q` (name or email), `accountStatus`, `page`, `size`, `sort` (`lastName`, `createdAt`) · **200** `PageResponse<UserSummary>`

#### E17 `GET /api/admins/{userId}`
- **Roles:** HA · **200** `{ user: UserSummary, scheduledStatusChange: StatusChangeResponse|null }` · `404`

#### E18 `POST /api/admins/{userId}/deactivations`: Schedule or perform an Admin deactivation
- **Roles:** HA · **Tx:** ✔ · **Audit:** `ACCOUNT_DEACTIVATION_SCHEDULED` (the processor later writes `ACCOUNT_DEACTIVATED`) · **Notify:** the Admin
- **Body:** `DeactivationRequest`, with `reasonCode` ∈ `RESIGNED | TRANSFERRED | TERMINATED | OTHER`
- **201** `StatusChangeResponse` (`SCHEDULED`). Login is blocked from `effectiveDate + 1`.
- **Errors:** `400 DATE_IN_PAST` / `REASON_NOT_ALLOWED_FOR_ROLE` · `404` · `409 ACCOUNT_STATE_CONFLICT` (already DEACTIVATED) / `SCHEDULED_CHANGE_EXISTS`
- **Rules:** a Higher Admin target is impossible (404, since this endpoint only finds ADMIN users).

#### E19 `POST /api/admins/{userId}/reactivations`: Schedule an Admin reactivation
- **Roles:** HA · **Tx:** ✔ · **Audit:** `ACCOUNT_REACTIVATION_SCHEDULED` · **Notify:** —
- **Body:** `ReactivationRequest` · **201** `StatusChangeResponse`
- **Errors:** `400 DATE_IN_PAST` · `409 ACCOUNT_STATE_CONFLICT` (not DEACTIVATED) / `SCHEDULED_CHANGE_EXISTS`
- **Rules:** applied automatically on the effective date (design §2.7). The account returns to `ACTIVE`, or to `INVITED` with a fresh activation link if a password was never set.

#### E20 `GET /api/admins/{userId}/status-changes`: Deactivation and reactivation history
- **Roles:** HA · **Query:** `page`, `size` · **200** `PageResponse<StatusChangeResponse>`

---

## 6. Faculty management

#### E21 `POST /api/faculty`: Create a Faculty record (onboarding step 1)
- **Roles:** A · **Tx:** ✔ (counter lock → `users` → `faculty` → initial `employment_periods` → audit; all or nothing) · **Audit:** `FACULTY_CREATED` · **Notify:** —
- **Body `CreateFacultyRequest`:**

| Field | Type | Validation |
|---|---|---|
| firstName, lastName | string | required, 1–60 |
| email | string | required, email, ≤ 254, globally unique (case-insensitive) |
| phone | string | required, `^[6-9][0-9]{9}$` |
| dateOfBirth | date | required, not in the future |
| residentialAddress | string | required, 1–500 |
| designation | enum | required: `HOD`, `ASSOCIATE_PROFESSOR`, `ASSISTANT_PROFESSOR`, `LAB_ASSISTANT` |
| dateOfJoining | date | required, not in the future |
| confirmDifferentPerson | boolean | optional, default false |

  There is **no** `employeeId`, `employmentStatus`, `department` or `employmentType` field. Sending them → `400 MALFORMED_REQUEST`, because unknown properties are rejected.
- **201** `FacultyDetailResponse`, with the generated `employeeId` (for example `"008"`), `employmentStatus: ACTIVE`, `accountStatus: CREATED` and `onboardingStage: AWAITING_INITIAL_SALARY`
- **Errors:**
  - `400 VALIDATION_FAILED` / `DATE_IN_FUTURE` / `INVALID_PHONE`
  - `409 EMAIL_ALREADY_EXISTS`
  - `409 POSSIBLE_DUPLICATE_FACULTY`: `details.matches: [{ facultyId, employeeId, name, dateOfBirth, designation, employmentStatus }]`. Nothing is created. The Admin cancels, or resends with `confirmDifferentPerson: true` (the confirmation is audited).
- **Rules:**
  - **No activation email yet.** It is sent only after the initial salary is approved (E42).
  - The Employee ID comes from the locked counter, so it is never reused. A rollback also rolls back the increment.

#### E22 `GET /api/faculty`: Faculty list (Admin "Faculty Management", Higher Admin "Faculty Directory")
- **Roles:** A, HA · **Tx:** ✘
- **Query:** `q` (name, email or Employee ID), `designation`, `employmentStatus`, `accountStatus`, `onboardingStage`, `page`, `size`, `sort` (`employeeId`, `lastName`, `dateOfJoining`)
- **200** `PageResponse<FacultySummary>`

#### E23 `GET /api/faculty/{facultyId}`
- **Roles:** A, HA · **200** `FacultyDetailResponse` · `404`

#### E24 `GET /api/faculty/{facultyId}/employment-periods`
- **Roles:** A, HA · **200** `[{ periodId, startDate, endDate|null, startedByChangeId, endedByChangeId }]`, oldest first
- Also returns `projectedReactivation: { changeId, effectiveDate }|null` when a reactivation is SCHEDULED. This is the same rule payroll uses (design §2.6).

#### E25 `POST /api/faculty/{facultyId}/profile-change-requests`: Admin correction of Faculty details
- **Roles:** A · kind `ADMIN_CORRECTS_FACULTY` → approver **HA** · **Tx:** ✔ · **Audit:** `PROFILE_CHANGE_REQUESTED` · **Notify:** the Higher Admin
- **Body:** `ProfileChangeCreateRequest` (Faculty field list) · **201** `ProfileChangeRequestResponse`
- **Errors:** as E11, plus `404`
- **Rules:**
  - `DATE_OF_JOINING` is accepted only while `initialSalaryApproved = false`; otherwise `409 DOJ_LOCKED`.
  - The new DOJ must not fall in a month already occupied by another live salary start (`409 SALARY_MONTH_OCCUPIED`). It must also not be in the future.

#### E26 `POST /api/faculty/{facultyId}/deactivations`: Schedule a Faculty deactivation
- **Roles:** A, HA · **Tx:** ✔ (faculty row lock) · **Audit:** `ACCOUNT_DEACTIVATION_SCHEDULED` · **Notify:** the Faculty member (if activated), the Higher Admin (when an Admin acted), and the Admins (when the Higher Admin acted)
- **Body:** `DeactivationRequest`, with `reasonCode` ∈ `RESIGNED | RETIRED | CONTRACT_ENDED | TERMINATED | OTHER`
- **201** `StatusChangeResponse`
- **Errors:**
  - `400 DATE_IN_PAST` / `REASON_NOT_ALLOWED_FOR_ROLE`
  - `409 ACCOUNT_STATE_CONFLICT` / `SCHEDULED_CHANGE_EXISTS`
  - **`409 DEACTIVATION_BLOCKED_BY_PAYROLL`:** the month containing E has a QUEUED item or a PENDING_APPROVAL entitlement
  - **`409 DEACTIVATION_BEFORE_PAID_MONTH_END`:** the month is SUCCESSFUL; `details.earliestEffectiveDate`
- **Rules:**
  - The open employment period gets `end_date = E` **now** (design §2.6).
  - The login block, `INACTIVE` status, token revocation and session invalidation happen at the start of E + 1, through the processor.

#### E27 `POST /api/faculty/{facultyId}/reactivations`: Schedule a Faculty reactivation
- **Roles:** HA · **Tx:** ✔ (user and faculty locks) · **Audit:** `ACCOUNT_REACTIVATION_SCHEDULED` · **Notify:** the Admins
- **Body:** `ReactivationRequest` · **201** `StatusChangeResponse`
- **Errors:**
  - `400 DATE_IN_PAST`
  - `409 ACCOUNT_STATE_CONFLICT` / `SCHEDULED_CHANGE_EXISTS`
  - **`409 REACTIVATION_BLOCKED_BY_PAYROLL`**: QUEUED or PENDING_APPROVAL in month(R)
  - **`409 REACTIVATION_MONTH_ALREADY_PAID`**: SUCCESSFUL in month(R); `details.earliestEffectiveDate` = the 1st of the following month, whose own state is checked on resubmission
- **Rules:**
  - Scheduling guard A runs **only here** (design §2.6).
  - `basis_period_id` is recorded.
  - From commit onward, payroll projects employment from R.
  - The period is opened by the processor on R, including when it runs late after downtime, and the last approved salary resumes unchanged.

#### E28 `GET /api/faculty/{facultyId}/status-changes`
- **Roles:** A, HA · **200** `PageResponse<StatusChangeResponse>`

#### E29 `POST /api/users/{userId}/activation-link`: Resend an activation link
- **Roles:** A (target must be FACULTY) · HA (target must be ADMIN) · **Tx:** ✔ · **Audit:** `ACTIVATION_LINK_RESENT`
- **202** `{ "expiresAt": "..." }`
- **Errors:** `403 ACCESS_DENIED` (wrong target role) · `404` · `409 ACCOUNT_STATE_CONFLICT` (account not `INVITED`; a Faculty member still waiting for initial salary approval is `CREATED` and can't receive a link yet)
- **Rules:** older activation tokens are revoked, and a new token is created with a 48 h expiry. The email is sent after commit.

---

## 7. Profile change approvals (approver side)

#### E30 `GET /api/profile-change-requests`: Approval queue
- **Roles:** A (sees `approverRole = ADMIN`, the Faculty self-requests) · HA (sees `approverRole = HIGHER_ADMIN`: Admin corrections and Admin self-requests)
- **Query:** `status` (default PENDING), `kind`, `targetUserId`, `page`, `size`, `sort` (`createdAt`)
- **200** `PageResponse<ProfileChangeRequestResponse>`

#### E31 `GET /api/profile-change-requests/{requestId}`
- **Roles:** the approver role for that request, or HA (who can read any) · **200** · `404`

#### E32 `POST /api/profile-change-requests/{requestId}/approve`
- **Roles:** the request's `approverRole` only. An Admin can never approve their own `ADMIN_SELF` request, because its approver is HA.
- **Tx:** ✔ (target faculty or user row lock) · **Audit:** `PROFILE_CHANGE_APPROVED`, with each field's old and new value · **Notify:** the requester and the target
- **Body:** none · **200** `ProfileChangeRequestResponse` (APPROVED)
- **Errors:** `403` · `404` · `409 ALREADY_DECIDED` / `EMAIL_ALREADY_EXISTS` (re-checked) / `DOJ_LOCKED` / `SALARY_MONTH_OCCUPIED`
- **Side effects:**
  - The official fields are updated in this transaction.
  - **DOJ change:** the first employment period's start is updated. The pending INITIAL proposal becomes `SUPERSEDED` and a replacement INITIAL proposal is created (same Basic Pay, new effective date, policy in force on the new DOJ). The Higher Admin is notified (design §2.2).
  - **Email change:** `email` and `email_normalized` are updated.

#### E33 `POST /api/profile-change-requests/{requestId}/reject`
- **Roles:** as E32 · **Tx:** ✔ · **Audit:** `PROFILE_CHANGE_REJECTED` · **Notify:** the requester and the target
- **Body:** `DecisionRejectRequest` · **200** · **Errors:** `400` (reason missing) · `409 ALREADY_DECIDED`

---
## 8. Salary policy (versioned)

**`PolicyVersionResponse`:** `{ policyId, versionNumber, effectiveFrom, hraPct, daPct, otherAllowancePct, pfPct, professionalTaxPct, remarks, createdBy: ActorRef|null, createdAt, status: IN_FORCE|SCHEDULED|SUPERSEDED }`

`status` is derived for display: the version in force today, a future-dated version, or an older one.

#### E34 `GET /api/salary-policies`: Version history
- **Roles:** A, HA (Admins see the percentages they work with) · **Query:** `page`, `size`, `sort` (`versionNumber`, `effectiveFrom`) · **200** `PageResponse<PolicyVersionResponse>`

#### E35 `GET /api/salary-policies/effective?date=YYYY-MM-DD`: Version in force on a date
- **Roles:** A, HA · `date` defaults to today · **200** `PolicyVersionResponse`
- **Rule:** the version with the latest `effective_from ≤ date`; on a tie, the highest `version_number` wins.

#### E36 `GET /api/salary-policies/{policyId}`
- **Roles:** A, HA · **200** · `404`

#### E37 `POST /api/salary-policies`: Create (schedule) a new policy version
- **Roles:** HA · **Tx:** ✔ · **Audit:** `POLICY_VERSION_CREATED` · **Notify:** all Admins
- **Body `CreatePolicyVersionRequest`:** `{ effectiveFrom (required, ≥ today), hraPct, daPct, otherAllowancePct, pfPct, professionalTaxPct (all required, decimal strings 0.00–100.00, at most 2 decimals), remarks (optional ≤ 500) }`
- **201** `PolicyVersionResponse`
- **Errors:** `400 VALIDATION_FAILED` / `DATE_IN_PAST`
- **Rules:**
  - **There is no update or delete endpoint.** Scheduled versions can't be edited or cancelled; a correction is a new version, which may share the same date (the higher version wins).
  - Existing approved salary structures **and pending proposals** keep their percentages (correction C).

---

## 9. Salary structures and revisions

**`SalaryRevisionResponse`:**
```json
{ "revisionId": 41, "faculty": { "facultyId": 7, "employeeId": "007", "name": "Asha Rao" },
  "revisionType": "REVISION", "effectiveFrom": "2027-01-01", "status": "PENDING_APPROVAL",
  "policy": { "policyId": 3, "versionNumber": 3 },
  "components": { ...SalaryComponents },
  "previousApproved": { "revisionId": 22, "effectiveFrom": "2026-04-01", "components": { ... } },
  "newerPolicyAvailable": true,
  "proposedBy": { ... }, "proposedAt": "...", "decidedBy": null, "decidedAt": null,
  "rejectionReason": null, "closureReason": null, "supersededByRevisionId": null, "version": 0 }
```
- `newerPolicyAvailable` is computed at read time. It is the notice shown to the Higher Admin, and it never changes the proposal.
- `status` is one of `PENDING_APPROVAL | APPROVED | REJECTED | WITHDRAWN | SUPERSEDED`.

#### E38 `POST /api/salary-revisions/preview`: Calculate and compare without saving
- **Roles:** A · **Tx:** ✘ (read-only)
- **Body:** `{ facultyId (required), revisionType: INITIAL|REVISION (required), basicPay (required, decimal string > 0, ≤ 9999999999.99), effectiveFrom (required for REVISION; ignored for INITIAL, which uses the DOJ) }`
- **200:** `{ components: SalaryComponents, policy: PolicyVersionResponse, effectiveFrom, current: SalaryComponents|null, difference: { grossAmount, netAmount }, blockingIssues: [ { code, message } ] }`
  - `blockingIssues` previews what E39 would reject, for example `NET_SALARY_NOT_POSITIVE`, `SALARY_MONTH_OCCUPIED` or `REVISION_MONTH_LOCKED_BY_PAYROLL`.
- **Errors:** `400 VALIDATION_FAILED` · `404`

#### E39 `POST /api/salary-revisions`: Propose an initial salary or a revision
- **Roles:** A · **Tx:** ✔ (faculty row lock) · **Audit:** `SALARY_REVISION_PROPOSED` · **Notify:** the Higher Admin
- **Body `ProposeSalaryRequest`:** same fields as E38. **Only `basicPay` and `effectiveFrom` come from the client.**
- **201** `SalaryRevisionResponse` (`PENDING_APPROVAL`)
- **Errors:**
  - `400 VALIDATION_FAILED` / `NET_SALARY_NOT_POSITIVE` / `DATE_IN_PAST` (REVISION only; checked **at proposal time**)
  - `404`
  - `409 FACULTY_NOT_ACTIVE` / `INITIAL_SALARY_STATE_CONFLICT` / `PENDING_REVISION_EXISTS` / `SALARY_MONTH_OCCUPIED` / `REVISION_MONTH_LOCKED_BY_PAYROLL` (`details.earliestEffectiveFrom`)
- **Rules:**
  - The policy version is the one in force on `effectiveFrom` **now**, and it is stored permanently with the proposal (correction C).
  - The new effective date must be later than the latest approved one.
  - The database constraints (pending marker, month key) are the final guarantee, and races map to the same 409 codes.

#### E40 `GET /api/salary-revisions`: Revision list (Admin "Salary Management", Higher Admin "Salary Revisions")
- **Roles:** A, HA · **Query:** `facultyId`, `status`, `revisionType`, `effectiveYearMonth`, `newerPolicyAvailable` (boolean), `page`, `size`, `sort` (`proposedAt`, `effectiveFrom`)
- **200** `PageResponse<SalaryRevisionResponse>`

#### E41 `GET /api/salary-revisions/{revisionId}`
- **Roles:** A, HA · **200** · `404`

#### E42 `POST /api/salary-revisions/{revisionId}/approve`
- **Roles:** HA · **Tx:** ✔ (faculty lock + conditional update) · **Audit:** `SALARY_REVISION_APPROVED` · **Notify:** the proposing Admin; the Faculty member if activated (for a REVISION)
- **Body:** none · **200** `{ revision: SalaryRevisionResponse, activationLinkIssued: boolean, deferralCreated: { deferralId, yearMonth }|null }`
- **Errors:** `404` · `409 ALREADY_DECIDED`
- **Side effects:**
  - **INITIAL:**
    - `initial_salary_approved = true`, which locks the DOJ
    - user `CREATED → INVITED`, plus an activation token
    - the **activation email is sent after commit**
  - **Effective month already past and no entitlement for it:** an OPEN `payroll_deferrals` row is created (decision 6).
  - Approval is allowed after the effective month has ended. The stored policy is used even if `newerPolicyAvailable`.

#### E43 `POST /api/salary-revisions/{revisionId}/reject`
- **Roles:** HA · **Tx:** ✔ · **Audit:** `SALARY_REVISION_REJECTED` · **Notify:** the proposing Admin
- **Body:** `DecisionRejectRequest` · **200** `{ revision, deferralCreated|null }`
- **Errors:** `400` · `409 ALREADY_DECIDED`
- **Rules:**
  - The month is released (month key set to NULL).
  - For a past effective month with no entitlement, an OPEN deferral is created. That month is then paid with the last approved salary.
  - A rejected INITIAL proposal moves the onboarding stage to `INITIAL_SALARY_REJECTED`, and the Admin proposes again.

#### E44 `POST /api/salary-revisions/{revisionId}/withdraw`
- **Roles:** A, **only the proposing Admin** (others → `403`) · **Tx:** ✔ · **Audit:** `SALARY_REVISION_WITHDRAWN` · **Notify:** the Higher Admin
- **Body:** `WithdrawRequest` · **200** `{ revision, deferralCreated|null }`
- **Errors:** `403` · `409 ALREADY_DECIDED`
- **Rules:** same month-release and deferral rules as a rejection. This is the "explicitly withdrawn" path of correction C.

#### E45 `GET /api/faculty/{facultyId}/salary-structure`
- **Roles:** A, HA · **200:** `{ current: { revisionId, effectiveFrom, components }|null, upcoming: [ approved future-dated revisions ], pending: SalaryRevisionResponse|null, history: [ approved revisions, newest first ] }`

#### E46 `GET /api/me/salary-structure`: My Salary (Faculty)
- **Roles:** F · **200:** `{ current, upcoming, history }`. Only **APPROVED** structures are shown; pending, rejected, withdrawn and superseded proposals are internal.

---

## 10. Unpaid leave (LOP)

**`LopRecordResponse`:** `{ lopRecordId|null, facultyId, employeeId, name, salaryYear, salaryMonth, daysInMonth, eligibleDays, unpaidDays, recorded: boolean, locked: boolean, lockReason: QUEUED|PENDING_APPROVAL|SUCCESSFUL|null, pendingCorrection: { requestId, requestedUnpaidDays }|null, editable: boolean, version|null, updatedBy, updatedAt }`
- `recorded: false` means no row exists yet; the value 0 applies, and the row is created on first save or at payroll submission.
- `eligibleDays` uses the employed-ranges rule (design §2.6).

#### E47 `GET /api/lop-records`: Month grid of unpaid days
- **Roles:** A · HA (read-only)
- **Query:** `yearMonth` (required, YYYY-MM), `q`, `facultyId`, `onlyRecorded` (boolean), `page`, `size`, `sort` (`employeeId`, `lastName`)
- **200** `PageResponse<LopRecordResponse>`. It includes every Faculty member with at least one eligible day that month.

#### E48 `PUT /api/lop-records/{facultyId}/{year}/{month}`: Enter or edit unpaid days (upsert)
- **Roles:** A · **Tx:** ✔ (faculty row lock) · **Audit:** `LOP_RECORDED` or `LOP_UPDATED` (old → new)
- **Body:** `{ unpaidDays: integer (required, 0–31), version: long (required when the record exists) }`
- **200** `LopRecordResponse` (`201` when it was created)
- **Errors:**
  - `400 UNPAID_DAYS_OUT_OF_RANGE` (more than the calendar days, leap-year aware) / `UNPAID_DAYS_EXCEED_ELIGIBLE_DAYS`
  - `404`
  - `409 LOP_LOCKED` / `LOP_MONTH_NOT_EDITABLE` / `PENDING_LOP_CORRECTION_EXISTS` / `STALE_VERSION`
- **Rules:**
  - The month must be the **current month**, or a past month that has a REJECTED entitlement or an OPEN deferral. **Future months can't be edited.**
  - An edit is refused while a Faculty correction request for that month is pending. The Admin decides the request instead (E54 or E55), so the two can't overwrite each other.

#### E49 `GET /api/me/lop-records`: My unpaid leave and LOP (Faculty)
- **Roles:** F · **Query:** `year`, `page`, `size`
- **200** `PageResponse<MyLopMonthResponse>`, where `MyLopMonthResponse` = `{ salaryYear, salaryMonth, unpaidDays, eligibleDays, lopAmount|null, lopAvailable: boolean, locked, pendingCorrection|null, canRequestCorrection }`
- `lopAmount` comes from the month's latest attempt snapshot (submitted payroll only).

#### E50 `POST /api/me/lop-records/{year}/{month}/correction-requests`: Request an LOP correction
- **Roles:** F (own records only) · **Tx:** ✔ (faculty lock) · **Audit:** `LOP_CORRECTION_REQUESTED` · **Notify:** all Admins
- **Body:** `{ requestedUnpaidDays: integer (required, 0–31), explanation: string (required, 1–1000) }`
- **201** `LopCorrectionResponse`
- **Errors:** `400 UNPAID_DAYS_OUT_OF_RANGE` / `UNPAID_DAYS_EXCEED_ELIGIBLE_DAYS` / `VALIDATION_FAILED` (requested value equals the current one) · `409 LOP_LOCKED` / `PENDING_LOP_CORRECTION_EXISTS` / `LOP_MONTH_NOT_EDITABLE`
- **Rules:**
  - A 0-day official record is created if none exists.
  - `current_unpaid_days` is captured.
  - **While the request is pending, that Faculty member's payroll for the month is blocked**; other Faculty members are unaffected.

**`LopCorrectionResponse`:** `{ requestId, lopRecordId, faculty: {facultyId, employeeId, name}, salaryYear, salaryMonth, currentUnpaidDays, requestedUnpaidDays, explanation, status: PENDING|APPROVED|REJECTED, decidedBy, decidedAt, rejectionReason, createdAt }`

#### E51 `GET /api/me/lop-correction-requests`
- **Roles:** F · **Query:** `status`, `page`, `size` · **200** `PageResponse<LopCorrectionResponse>`

#### E52 `GET /api/lop-correction-requests`: Admin "Faculty Requests" (LOP tab)
- **Roles:** A · HA (read-only) · **Query:** `status` (default PENDING), `facultyId`, `yearMonth`, `page`, `size`, `sort` (`createdAt`) · **200** `PageResponse<LopCorrectionResponse>`

#### E53 `GET /api/lop-correction-requests/{requestId}`
- **Roles:** A, HA, or the owning F (anyone else gets `404`) · **200**

#### E54 `POST /api/lop-correction-requests/{requestId}/approve`
- **Roles:** A · **Tx:** ✔ (faculty lock) · **Audit:** `LOP_CORRECTION_APPROVED` (old → new days) · **Notify:** the Faculty member
- **200** `LopCorrectionResponse`
- **Errors:** `409 ALREADY_DECIDED` / `LOP_LOCKED` · `400 UNPAID_DAYS_EXCEED_ELIGIBLE_DAYS` (re-validated now)
- **Rules:** the official `unpaid_days` is updated and `version` incremented, and the payroll block is lifted.

#### E55 `POST /api/lop-correction-requests/{requestId}/reject`
- **Roles:** A · **Tx:** ✔ · **Audit:** `LOP_CORRECTION_REJECTED` · **Notify:** the Faculty member
- **Body:** `DecisionRejectRequest` · **200** · **Errors:** `400` · `409 ALREADY_DECIDED`
- **Rules:** the official count is unchanged, and the payroll block is lifted.

---
## 11. Payroll preparation and submission

**Terms:**
- **Individual** = one Faculty member, one request (E58).
- **Bulk** = many Faculty members in one batch (E59).
- **Resubmission** = correcting one REJECTED entitlement (E60).

All three create a `payroll_batches` row and go through the same pipeline (design §6.2):
1. **Transaction 1:** the submission. The month rule is checked once, inputs are frozen, and each faculty-month is reserved.
2. **One transaction per item:** materialization.
3. **Finalize.**

**`PayrollCandidateResponse`** (calculated, never persisted):
```json
{ "facultyId": 7, "employeeId": "007", "name": "Asha Rao", "designation": "ASSISTANT_PROFESSOR",
  "salaryYear": 2026, "salaryMonth": 12, "daysInMonth": 31, "eligibleDays": 31, "unpaidDays": 2,
  "periods": [ { "periodNumber": 1, "revisionId": 22, "start": "2026-12-01", "end": "2026-12-31", "eligibleDays": 31,
                 "unpaidDaysAllocated": 2, "components": { ...prorated SalaryComponents... }, "lopAmount": "4354.84" } ],
  "grossAmount": "67500.00", "pfAmount": "6000.00", "professionalTaxAmount": "500.00", "lopAmount": "4354.84",
  "totalDeductions": "10854.84", "netAmount": "56645.16",
  "eligible": true, "exclusionReason": null, "exclusionMessage": null,
  "existingEntitlement": null, "openDeferralId": null }
```
- `exclusionReason` uses the batch reason codes: `NET_NOT_POSITIVE`, `PENDING_LOP_CORRECTION`, `PENDING_SAME_MONTH_REVISION`, `ALREADY_SUBMITTED`, `NOT_ELIGIBLE_INACTIVE`, `NO_APPROVED_SALARY`, `UNPAID_DAYS_EXCEED_ELIGIBLE_DAYS` and `NOT_ELIGIBLE_FOR_DEFERRED_MONTH`.

#### E56 `GET /api/payroll/candidates`: Payroll Preparation list
- **Roles:** A · **Tx:** ✘
- **Query:**
  - `yearMonth` (optional; defaults to the current month)
  - `mode` = `CURRENT` (default) | `DEFERRED`. With `DEFERRED`, the list shows only faculty-months with an OPEN deferral, and `yearMonth` is ignored.
  - `q`, `designation`, `eligibleOnly` (boolean), `page`, `size`, `sort` (`employeeId`, `lastName`, `netAmount`)
- **200** `PageResponse<PayrollCandidateResponse>`
- **Errors:** `409 PAYROLL_MONTH_NOT_OPEN` (CURRENT mode with a month that isn't the current one; future months are always refused)
- **Rules:** this endpoint has no side effects and creates no LOP rows. It shows exactly what E59 would calculate at this moment.

#### E57 `POST /api/payroll/preview`: Totals for a selection (bulk review screen)
- **Roles:** A · **Tx:** ✘
- **Body:** `{ mode: CURRENT|DEFERRED, salaryYear, salaryMonth (CURRENT only), facultyIds: [long] (1–500, unique) }`
- **200:** `{ items: [PayrollCandidateResponse], eligibleCount, excludedCount, totalGross, totalDeductions, totalNet }`
- This is the authoritative total shown before confirmation. The frontend never sums the amounts itself.

#### E58 `POST /api/payroll/submissions/individual`: Submit one Faculty member's salary
- **Roles:** A · **Header:** `Idempotency-Key` (required) · **Tx:** Transaction 1 + 1 item + finalize (design §11) · **Audit:** `PAYROLL_SUBMITTED` (ineligible: `PAYROLL_SUBMISSION_REFUSED`, separate transaction) · **Notify:** the Higher Admin
- **Body:** `{ facultyId (required), salaryYear (required), salaryMonth (required) }`
- **Batch type:** `INDIVIDUAL` when the month is the current one; `DEFERRED_MONTH` for a past month with an OPEN deferral.
- **201** `PayrollBatchResponse` (`processingStatus: COMPLETED`, 1 item SUBMITTED, with `entitlementId` and `attemptId`)
- **200:** an idempotent replay with the same key and payload.
- **Errors:**
  - `400 IDEMPOTENCY_KEY_REQUIRED` / `VALIDATION_FAILED`
  - `404`
  - `409 PAYROLL_MONTH_NOT_OPEN`
  - **`409 DUPLICATE_PAYROLL_SUBMISSION`**: the faculty-month already has an entitlement or a reservation
  - `409 PAYROLL_NOT_ELIGIBLE` (`details.reasonCode`, `details.message`)
  - `409 IDEMPOTENCY_KEY_REUSED`
- **Rules:** if the single Faculty member is ineligible, Transaction 1 rolls back and **nothing is stored except the audit row**. A batch of one with an exclusion has no value. This is an API-level choice that is compatible with the design.

#### E59 `POST /api/payroll/batches`: Bulk salary submission
- **Roles:** A · **Header:** `Idempotency-Key` (required) · **Tx:** Transaction 1 (locks the selected faculty rows in id order) → **per-item** materialization → finalize · **Audit:** `PAYROLL_BATCH_SUBMITTED`, one `PAYROLL_SUBMITTED` per item, `PAYROLL_ITEM_EXCLUDED` per exclusion · **Notify:** the Higher Admin (one summary notification per batch)
- **Body `BulkPayrollRequest`:** `{ batchType: BULK|DEFERRED_MONTH (required), salaryYear, salaryMonth (required for BULK; for DEFERRED_MONTH, the deferral's month), facultyIds: [long] (required, 1–500, unique) }`
- **201** `PayrollBatchResponse`. **200** on an idempotent replay. If the request is interrupted, the batch stays `PROCESSING` and E63 finishes it.
- **Request-level errors** (nothing stored):
  - `400 IDEMPOTENCY_KEY_REQUIRED` / `VALIDATION_FAILED` (empty list, duplicate ids, more than 500)
  - `409 PAYROLL_MONTH_NOT_OPEN` (BULK with a month other than the current one)
  - `409 IDEMPOTENCY_KEY_REUSED`
- **Item-level outcomes** never fail the request. Each item ends up:
  - **`SUBMITTED`** (with `entitlementId` and `attemptId`), or
  - **`EXCLUDED`** with a reason. Exclusions recorded at submission use the candidate codes. `ALREADY_SUBMITTED` covers an existing entitlement **or** an active reservation in another batch. Exclusions at materialization use `ALREADY_SUBMITTED` or `SUBMISSION_VERIFICATION_FAILED`.
- **Processing status:** `COMPLETED` if every item was submitted, otherwise `PARTIALLY_COMPLETED`.
- **Rules:**
  - The amounts paid are exactly the frozen expected amounts shown at submission.
  - `submitted_at` on every attempt = the batch's `created_at`.
  - Q5, the LOP lock and the deactivation and reactivation scheduling guards treat a **QUEUED item as submitted**.

**`PayrollBatchResponse`:**
```json
{ "batchId": 15, "batchReference": "PB-2026-12-0007", "batchType": "BULK", "salaryYear": 2026, "salaryMonth": 12,
  "processingStatus": "PARTIALLY_COMPLETED", "selectedCount": 20, "submittedCount": 17, "excludedCount": 3,
  "submittedTotalNet": "987650.00", "createdBy": { ... }, "createdAt": "...", "processingFinishedAt": "...", "recoveryCount": 0,
  "items": [ { "facultyId": 7, "employeeId": "007", "name": "Asha Rao", "itemStatus": "SUBMITTED",
               "entitlementId": 88, "attemptId": 120, "expectedNet": "56645.16", "reasonCode": null, "reasonMessage": null } ] }
```

#### E60 `POST /api/payroll/entitlements/{entitlementId}/resubmissions`: Correct and resubmit a rejected payment
- **Roles:** A · **Header:** `Idempotency-Key` (required) · **Tx:** a `RESUBMISSION` batch of 1 (same pipeline) · **Audit:** `PAYROLL_RESUBMITTED` · **Notify:** the Higher Admin
- **Body:** `{ correctionNote: string (required, 1–1000) }`. It describes what was corrected, for example the LOP days (E48) or employment dates.
- **201** `PayrollBatchResponse` (the item holds attempt N+1)
- **Errors:** `400` · `404` · **`409 ENTITLEMENT_NOT_REJECTED`** · `409 PAYROLL_NOT_ELIGIBLE` (for example, a pending LOP correction) · `409 IDEMPOTENCY_KEY_REUSED`
- **Rules:**
  - Allowed **after the month has ended** (Q6). This is not a new submission; it corrects the existing entitlement.
  - The calculation uses the data as of this submission, frozen in Transaction 1.
  - The previous rejected attempts are preserved.

#### E61 `GET /api/payroll/batches`: Batch history
- **Roles:** A, HA · **Query:** `yearMonth`, `batchType`, `processingStatus`, `createdBy`, `page`, `size`, `sort` (`createdAt`) · **200** `PageResponse<PayrollBatchResponse>` (without `items`)

#### E62 `GET /api/payroll/batches/{batchId}`: Batch summary with every item and exclusion reason
- **Roles:** A, HA · **200** `PayrollBatchResponse` · `404`

#### E63 `POST /api/payroll/batches/{batchId}/resume`: Recover an interrupted batch
- **Roles:** A · **Tx:** per QUEUED item, then finalize · **Audit:** `PAYROLL_BATCH_RECOVERED` (`recovery_count` + 1)
- **Body:** none · **200** `PayrollBatchResponse`
- **Errors:** `404`; `409 BATCH_NOT_PROCESSING`, which still returns the batch in `details`
- **Rules:**
  - Recovery runs **automatically at start-up** as well; this endpoint is the manual trigger.
  - It **adds no items, checks no month rule, and uses only the frozen inputs.** Finished items are never recalculated.
  - The faculty and item row locks make concurrent resumes safe.

#### E64 `GET /api/payroll/deferrals`: Months blocked by a late salary-revision decision
- **Roles:** A, HA · **Query:** `status` (OPEN|USED), `facultyId`, `page`, `size`
- **200** `PageResponse<{ deferralId, faculty, salaryYear, salaryMonth, blockReason, revisionId, revisionOutcome, recordedAt, status, entitlementId|null }>`

---

## 12. Disbursements, approval and transaction history

**`EntitlementSummary`:** `{ entitlementId, faculty: {facultyId, employeeId, name, designation}, salaryYear, salaryMonth, status: PENDING_APPROVAL|REJECTED|SUCCESSFUL, submissionBasis: CURRENT_MONTH|DEFERRED_MONTH, latestAttemptNumber, netAmount (of the latest attempt), approvedAt|null, slipId|null, slipNumber|null }`

**`AttemptResponse`:** `{ attemptId, entitlementId, attemptNumber, batchId, batchReference, daysInMonth, eligibleDays, unpaidDays, periodCount, totalEarnings, totalPf, totalProfessionalTax, totalLop, totalDeductions, netAmount, correctionNote, decision: PENDING|APPROVED|REJECTED, submittedBy, submittedAt, materializedAt, decidedBy, decidedAt, rejectionReason, periods: [PeriodResponse] }`

**`PeriodResponse`:** `{ periodNumber, revisionId, periodStart, periodEnd, eligibleDays, unpaidDaysAllocated, monthlyBasic, monthlyGross, hraPct, daPct, otherAllowancePct, pfPct, professionalTaxPct, basicAmount, hraAmount, daAmount, otherAllowanceAmount, grossAmount, pfAmount, professionalTaxAmount, lopAmount }`

All of these are **read-only snapshots**; no endpoint modifies them.

#### E65 `GET /api/payroll/entitlements`: Disbursements (Admin) / Disbursement Management (Higher Admin)
- **Roles:** A, HA · **Query:** `yearMonth`, `status`, `facultyId`, `q`, `submissionBasis`, `page`, `size`, `sort` (`salaryMonth`, `employeeId`, `netAmount`, `approvedAt`)
- **200** `PageResponse<EntitlementSummary>`, plus `totals: { count, totalNet }` for the filter

#### E66 `GET /api/payroll/entitlements/{entitlementId}`: Full entitlement with all attempts
- **Roles:** A, HA · **200** `{ entitlement: EntitlementSummary, attempts: [AttemptResponse] (oldest first, rejected ones included), deferral|null, slip|null }`

#### E67 `GET /api/payroll/attempts`: Transaction History and the Approval Centre queue
- **Roles:** A, HA
- **Query:** `decision` (PENDING|APPROVED|REJECTED), `yearMonth`, `batchId`, `facultyId`, `submittedFrom`, `submittedTo`, `page`, `size`, `sort` (`submittedAt`, `decidedAt`, `netAmount`)
- **200** `PageResponse<AttemptResponse>` (without `periods`), plus `totals: { count, totalNet }`
- The Higher Admin's approval queue is `decision=PENDING`.

#### E68 `POST /api/payroll/attempts/{attemptId}/approve`: Approve one payment
- **Roles:** HA · **Tx:** ✔ (conditional update → entitlement SUCCESSFUL → **generate the PDF** → insert the slip; all or nothing) · **Audit:** `PAYROLL_APPROVED` · **Notify:** the Faculty member ("Salary for Dec 2026 credited") and the submitting Admin
- **Body:** none · **200** `{ entitlement: EntitlementSummary (SUCCESSFUL), slip: { slipId, slipNumber } }`
- **Errors:** `404` · **`409 ALREADY_DECIDED`** (a double click or another tab) · `500 INTERNAL_ERROR` (PDF failure; everything rolls back and the attempt stays PENDING)
- **Rules:**
  - **Approval = SUCCESSFUL.** There is no bank step.
  - Slip number: `PF-SLIP-{employeeId}-{MM}-{YYYY}`.
  - The approval may happen after the month ends (Q6).

#### E69 `POST /api/payroll/attempts/{attemptId}/reject`
- **Roles:** HA · **Tx:** ✔ · **Audit:** `PAYROLL_REJECTED` · **Notify:** the submitting Admin (with the reason); the Faculty member (status "Under correction" only, with no reason; decision VD-1)
- **Body:** `DecisionRejectRequest` · **200** `{ entitlement (REJECTED), attempt }`
- **Errors:** `400` · `409 ALREADY_DECIDED`
- **Rules:** the LOP record for that month is unlocked again, so the Admin can correct it and resubmit (E60).

#### E70 `POST /api/payroll/attempts/bulk-approve`: Approve several or all eligible pending payments
- **Roles:** HA · **Header:** `Idempotency-Key` (optional) · **Tx:** **per-item** (each as E68) · **Audit:** one `PAYROLL_APPROVED` per item, plus `PAYROLL_BULK_APPROVAL` · **Notify:** per item, as E68
- **Body:** either `{ "attemptIds": [ ... ] }` (1–500), **or** `{ "scope": "ALL_PENDING", "yearMonth": "2026-12" (optional), "batchId": 15 (optional) }`
- **200:** `{ requested, approved, skipped, failed, results: [ { attemptId, outcome: APPROVED|SKIPPED|FAILED, code (for example ALREADY_DECIDED), slipNumber|null } ] }`
- **Rules:**
  - For `ALL_PENDING`, the set of attempt ids is fixed when the request starts and is returned in `results`.
  - A failure on one item never rolls back the others.
  - Individual **rejections** always use E69, because each needs its own reason.

---

## 13. Salary history and salary slips

#### E71 `GET /api/me/salary-history`: Faculty Salary History
- **Roles:** F · **Query:** `year`, `yearMonth`, `status`, `page`, `size`, `sort` (`salaryMonth`)
- **200** `PageResponse<MySalaryMonthResponse>`, where `MySalaryMonthResponse` = `{ entitlementId, salaryYear, salaryMonth, status, netAmount, grossAmount, totalDeductions, approvedAt|null, slipId|null, slipNumber|null }`
- **Rules:** only the Faculty member's own records. Months without an entitlement are not listed.

#### E72 `GET /api/me/salary-history/{entitlementId}`: Breakdown of one month
- **Roles:** F (own only, otherwise `404`)
- **200:** `{ month: MySalaryMonthResponse, breakdown: AttemptResponse (the approved attempt, or the latest one if not yet approved; without internal fields such as batch and rejection reasons; decision VD-1) }`
- **VD-1:** a REJECTED month is shown to the Faculty member as **"Under correction"**. The rejection reason is never included in any Faculty-facing response (E71, E72, E85) or notification.

#### E73 `GET /api/salary-slips`: Slip register
- **Roles:** A, HA · **Query:** `facultyId`, `yearMonth`, `q`, `page`, `size` · **200** `PageResponse<{ slipId, slipNumber, faculty, salaryYear, salaryMonth, netAmount, generatedAt }>`

#### E74 `GET /api/salary-slips/{slipId}/pdf`: Download a slip
- **Roles:** F (own slips only; otherwise `404`), A, HA · **Tx:** ✘
- **200** `application/pdf`, with `Content-Disposition: attachment; filename="PF-SLIP-007-12-2026.pdf"` and an `X-Content-SHA256` header
- **Rules:**
  - The **stored bytes** are served and never regenerated, so slips are immutable.
  - The stored SHA-256 is verified before sending; a mismatch → `500` plus an audit entry (`SLIP_INTEGRITY_FAILURE`).
  - Downloads by an Admin or the Higher Admin are audited (`SALARY_SLIP_DOWNLOADED`).

---

## 14. Notifications

**`NotificationResponse`:** `{ notificationId, type, title, message, linkPath, relatedEntityType, relatedEntityId, isRead, readAt, createdAt }`

#### E75 `GET /api/notifications`
- **Roles:** F, A, HA (own only) · **Query:** `unreadOnly` (boolean), `page`, `size` (default 10 for the dropdown) · **200** `PageResponse<NotificationResponse>`, newest first

#### E76 `GET /api/notifications/unread-count`
- **Roles:** F, A, HA · **200** `{ "unreadCount": 4 }`. Polled every 60 s by the bell; there is no push.

#### E77 `POST /api/notifications/{notificationId}/read`
- **Roles:** owner · **Tx:** ✔ · **204** (idempotent) · `404` if it isn't the user's own

#### E78 `POST /api/notifications/read-all`
- **Roles:** F, A, HA · **Tx:** ✔ · **204**

**Notification triggers (summary):**
- Admin and Faculty account changes
- Profile request submitted, approved or rejected
- Salary revision proposed, approved, rejected or withdrawn
- Policy version created
- LOP correction requested, approved or rejected
- Payroll batch submitted, payment approved or rejected
- Deactivation or reactivation scheduled or applied (including VOIDED)
- Password changed or reset

Every notification carries a `linkPath` to the relevant page.

---

## 15. Reports and analytics (Higher Admin)

#### E79 `GET /api/reports/monthly-expenditure`: Expenditure and trends
- **Roles:** HA · **Query:** `from` (YYYY-MM, required), `to` (YYYY-MM, required, ≤ 36 months after `from`)
- **200:** `{ months: [ { yearMonth, successfulCount, successfulTotalNet, pendingCount, pendingTotalNet, rejectedCount, rejectedTotalNet, totalGross, totalDeductions } ], totals: { ... } }`
- **Rules:**
  - Successful = SUCCESSFUL entitlements (approved attempt amounts).
  - Pending and rejected = entitlements currently in that status (latest attempt amounts).
  - There is **no department dimension.**

#### E80 `GET /api/reports/faculty-summary`: Faculty-wise summary
- **Roles:** HA · **Query:** `financialYear` (for example `2026-27`, which means 1 Apr 2026 to 31 Mar 2027; required), `q`, `designation`, `page`, `size`, `sort` (`totalNet`, `employeeId`)
- **200** `PageResponse<{ faculty, monthsPaid, totalGross, totalDeductions, totalLop, totalNet, pendingCount, rejectedCount }>`

#### E81 `GET /api/reports/faculty/{facultyId}/history`: One Faculty member's salary history
- **Roles:** HA · **Query:** `from`, `to` (YYYY-MM) · **200** `{ faculty, months: [EntitlementSummary + gross/deductions/lop] , totals }`

#### E82 `GET /api/reports/{reportName}/export`: Export as PDF or XLSX
- **Roles:** HA · **Tx:** ✘ · **Audit:** `REPORT_EXPORTED`
- **Path:** `reportName` ∈ `monthly-expenditure | faculty-summary | faculty-history`
- **Query:** `format=PDF|XLSX` (required), plus the same parameters as E79, E80 or E81 (for `faculty-history`, a `facultyId` query parameter)
- **200:**
  - PDF: `application/pdf`, generated with OpenPDF.
  - XLSX: `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`, generated with Apache POI.
  - `Content-Disposition: attachment; filename="payflow-monthly-expenditure-2026-04_2027-03.xlsx"`
- **Errors:** `400 VALIDATION_FAILED` (unknown report, format or range) · `404`
- **Rules:** exports contain exactly the data of the matching JSON report. They are generated on request and not stored.

---

## 16. Audit logs (Higher Admin only)

**`AuditLogResponse`:** `{ auditId, actor: { userId|null, name, role }, action, entityType, entityId, oldValues: object|null, newValues: object|null, outcome: SUCCESS|FAILURE|DENIED, createdAt }`

#### E83 `GET /api/audit-logs`
- **Roles:** **HA only.** A and F → `403`, and the denial is itself audited.
- **Query:** `actorUserId`, `actorRole`, `action`, `entityType`, `entityId`, `outcome`, `from`, `to` (ISO date-time), `page`, `size`, `sort` (`createdAt`, default desc)
- **200** `PageResponse<AuditLogResponse>`

#### E84 `GET /api/audit-logs/{auditId}`
- **Roles:** HA · **200** `AuditLogResponse` · `404`
- **No create, update or delete endpoints exist.** In MySQL, triggers also block UPDATE and DELETE.

---

## 17. Dashboards

#### E85 `GET /api/dashboard/faculty`
- **Roles:** F
- **200:**
  - `profile: { employeeId, name, designation, email, phone, dateOfJoining }`
  - `currentSalary: SalaryComponents|null`
  - `latestDisbursement: MySalaryMonthResponse|null`
  - `financialYear: { label: "2026-27", totalReceivedNet }`: SUCCESSFUL entitlements with salary months April to March
  - `pendingProfileRequests: int`, `pendingLopCorrections: int`
  - `currentMonthUnpaidDays: { yearMonth, unpaidDays, recorded }`
  - `recentSalaryHistory: [MySalaryMonthResponse] (last 6)`
  - `unreadNotifications: int`

#### E86 `GET /api/dashboard/admin`
- **Roles:** A
- **200:**
  - `activeFacultyCount`
  - `pendingFacultyDetailRequests` (Faculty self-requests awaiting an Admin)
  - `pendingLopCorrections`
  - `pendingSalaryRevisionApprovals` (proposals awaiting the Higher Admin)
  - `pendingDisbursementApprovals`
  - `currentMonth: { yearMonth, eligibleCount, submittedCount, successfulCount, pendingCount, rejectedCount, successfulTotalNet, pendingTotalNet }`
  - `openDeferrals: int`
  - `processingBatches: int` (interrupted batches that need "Resume")
  - `quickActions: ["CREATE_FACULTY", "PREPARE_BULK_PAYROLL"]`

#### E87 `GET /api/dashboard/higher-admin`
- **Roles:** HA
- **200:**
  - `adminCount`, `facultyCount` (by account status)
  - `pendingAdminDetailRequests` (including Admin corrections of Faculty)
  - `pendingSalaryRevisions` (with `nearMonthEndWarnings`: pending revisions effective this month, within 5 days of the month end)
  - `pendingDisbursements: { individual, bulkBatches, totalNet }`
  - `monthlyExpenditure: [last 12 months, successfulTotalNet]` (for Recharts)
  - `currentPolicy: PolicyVersionResponse`, `scheduledPolicy|null`
  - `recentActivity: [AuditLogResponse] (last 10 important actions)`
  - `voidedStatusChanges: int` (needing attention)

---
## 18. Authorization matrix (backend-enforced)

✔ = allowed · R = read-only · own = only the caller's own records (others get 404) · — = 403

| Area | Endpoints | F | A | HA | Public |
|---|---|---|---|---|---|
| CSRF, login, forgot, inspect token, activate, reset | E01, E02, E06–E09 | | | | ✔ |
| Logout, me, change password | E03–E05 | ✔ | ✔ | ✔ | |
| My account | E10 | own | own | own | |
| My profile-change requests | E11–E13 | own | own | — | |
| Reference data | E14 | ✔ | ✔ | ✔ | |
| Admin management | E15–E20 | — | — | ✔ | |
| Create Faculty | E21 | — | ✔ | — | |
| Faculty list, detail, periods, status history | E22–E24, E28 | — | R | R | |
| Admin correction of Faculty details | E25 | — | ✔ | — | |
| Deactivate Faculty | E26 | — | ✔ | ✔ | |
| Reactivate Faculty | E27 | — | — | ✔ | |
| Resend activation link | E29 | — | Faculty targets | Admin targets | |
| Profile approvals | E30–E33 | — | approver = ADMIN | approver = HIGHER_ADMIN (and may read all) | |
| Policy read | E34–E36 | — | R | R | |
| Policy create | E37 | — | — | ✔ | |
| Salary preview, propose | E38, E39 | — | ✔ | — | |
| Salary revision read | E40, E41, E45 | — | R | R | |
| Approve or reject revision | E42, E43 | — | — | ✔ | |
| Withdraw revision | E44 | — | proposer only | — | |
| My salary structure | E46 | own | — | — | |
| LOP grid | E47 | — | ✔ | R | |
| LOP edit | E48 | — | ✔ | — | |
| My LOP and corrections | E49–E51 | own | — | — | |
| LOP correction queue, detail | E52, E53 | own (E53) | ✔ | R | |
| LOP correction decision | E54, E55 | — | ✔ | — | |
| Payroll candidates, preview, submit, resubmit, resume | E56–E60, E63 | — | ✔ | — | |
| Batches, deferrals, entitlements, attempts (read) | E61, E62, E64–E67 | — | R | R | |
| Payroll approve, reject, bulk approve | E68–E70 | — | — | ✔ | |
| My salary history | E71, E72 | own | — | — | |
| Slip register | E73 | — | R | R | |
| Slip PDF | E74 | own | ✔ | ✔ | |
| Notifications | E75–E78 | own | own | own | |
| Reports and exports | E79–E82 | — | — | ✔ | |
| Audit logs | E83, E84 | — | — | ✔ | |
| Dashboards | E85 / E86 / E87 | E85 | E86 | E87 | |

**Enforcement layers (all server-side):**
1. A `SecurityFilterChain` URL rule per path prefix (for example, `/api/audit-logs/**` requires `hasRole('HIGHER_ADMIN')`).
2. `@PreAuthorize` on every controller method.
3. Ownership and approver checks inside the services, for example `request.approverRole == currentUser.role` or `slip.facultyId == currentUser.facultyId`.

**Every endpoint that isn't listed as Public requires a valid session. Anything not explicitly permitted is denied by default.**

---

## 19. Requirements → endpoints traceability

| Requirement (REQUIREMENTS.md section) | Endpoint(s) |
|---|---|
| §2 Three roles; one Higher Admin; no public registration | E15 (Admins only), E21 (Faculty only); no signup endpoint; no Higher Admin creation endpoint |
| §3 Session login, one login page, role-based dashboard | E01–E04 (`dashboardPath`) |
| §3 Password policy (activation, reset, change) | E05, E08, E09 |
| §3 Forgot password: generic, rate-limited, single-use links, sessions invalidated | E06, E07, E09 |
| §3 Change password + invalidate other sessions | E05 |
| §3 CSRF, CORS, cookies, logout | §1.2, E01, E03 |
| §4.1 Faculty creation fields; Active by default; auto Employee ID | E21 |
| §4.2 Global case-insensitive email uniqueness + exact message | E15, E21, E11, E25, E32 (`409 EMAIL_ALREADY_EXISTS`) |
| §4.3 Duplicate-faculty warning with confirm | E21 (`POSSIBLE_DUPLICATE_FACULTY`, `confirmDifferentPerson`) |
| §4.4 Onboarding: initial salary → Higher Admin approval → activation email | E38, E39 (INITIAL), E42, E29, E08 |
| §4.4a DOJ change until initial approval, then locked | E25, E32 (supersede), `409 DOJ_LOCKED` |
| §4.5, §4.6 Admin fields, Indian mobile, Admin onboarding | E15, E08, E29 |
| §5 Deactivation (roles, reasons, effective date, last day inclusive, payroll guard) | E18, E26 (+ processor) |
| §5 Reactivation (Higher Admin; first day inclusive; salary resumes; scheduling guard; automatic application) | E19, E27 (+ processor), E24 (projection) |
| §5 History, never delete | E20, E28; no DELETE endpoints anywhere |
| §6 Profile change approvals (who approves whom; old and new values; reasons) | E11–E13, E25, E30–E33 |
| §7 Salary policy versions, scheduling, immutability | E34–E37 |
| §7.1 Formulas, rounding, net > 0 | E38, E39 (server-computed `SalaryComponents`), `NET_SALARY_NOT_POSITIVE` |
| §8 Revisions: propose, compare, approve, reject, withdraw; no past dates; no overlap; one start per month | E38–E44 |
| §8 Q5 payroll lock; late decisions (decision 6) | E39 (`REVISION_MONTH_LOCKED_BY_PAYROLL`), E42–E44 (`deferralCreated`) |
| §8 Policy consistency for pending proposals | E40, E41 (`newerPolicyAvailable`), E42 (stored policy), E44 |
| §8.1 Split months and proration | E56, E57 (`periods[]`), E66 (`PeriodResponse`) |
| §9 Monthly unpaid days per faculty-month; validation; lock | E47, E48 |
| §9 Faculty view + correction requests; Admin decision | E49–E55 |
| §9 Pending correction blocks only that member | E56–E59 (`PENDING_LOP_CORRECTION`) |
| §9.1 Allocation rule | E56, E57, E66 (`unpaidDaysAllocated`, `lopAmount`) |
| §10 Current-month-only preparation; review totals | E56, E57, E58, E59 (`PAYROLL_MONTH_NOT_OPEN`) |
| §10 Individual vs bulk submission | E58 vs E59 |
| §10 Deferred-month exception | E64, E56 (`mode=DEFERRED`), E58, E59 (`DEFERRED_MONTH`) |
| §10 Duplicate prevention (DB + backend + 409; not button-only) | E58 (`DUPLICATE_PAYROLL_SUBMISSION`), E59 (`ALREADY_SUBMITTED`), `Idempotency-Key` |
| §10 Net ≤ 0 excluded with reason; others proceed | E56, E57, E59 (`NET_NOT_POSITIVE`), E62 |
| §10 Batch processing status and recovery | E59, E61–E63 |
| §10 Higher Admin approve or reject individually; approve all; partial approval | E67–E70 |
| §10 Correct and resubmit rejected payments; preserve attempts | E60, E66 |
| §11 Slip at approval; number format; immutable PDF | E68, E73, E74 |
| §11 Faculty salary history with filters and slip download | E71, E72, E74 |
| §12 In-app notifications | E75–E78 + per-endpoint `Notify` |
| §13 Audit logs, Higher Admin only, immutable | E83, E84 + per-endpoint `Audit` |
| §14 Dashboards (three roles) | E85–E87 |
| §16 Pages: My Account, Change Password, My Requests, Transaction History, Approval Centre, and so on | E10, E05, E12 + E51, E67, E30 + E40 + E67 |
| §17 Reports + PDF/XLSX export; no department reports | E79–E82 |
| §18 Validation rules (backend-enforced) | §1.6 codes on every write endpoint |

---

## 20. Consistency review (Milestone 3 checklist)

This review was done by **reading** the documents against each other. No code was compiled or run, because none exists yet.

| # | Check | Result |
|---|---|---|
| 1 | Every REQUIREMENTS feature has an API contract | ✔ (§19). Three open questions remain about visibility (§21) |
| 2 | Correct permissions for all three roles | ✔ (§18). Higher Admin self-changes have no endpoint (system-level procedure, as required) |
| 3 | No protected operation relies only on the frontend | ✔. URL rules + `@PreAuthorize` + service ownership checks; deny by default |
| 4 | Contracts respect DB constraints and lifecycles | ✔. Every UNIQUE or marker constraint maps to a 409 code; lifecycles match design §2.6, §2.7, §4.2, §6 |
| 5 | Transaction boundaries for payroll, approvals, salary and accounts | ✔. Each mutation lists Tx; per-item bulk transactions; approval + slip are atomic |
| 6 | Batch recovery and idempotency | ✔. `Idempotency-Key` (E58–E60), E63 resume, frozen inputs, reservations |
| 7 | DTO consistency | ✔. Shared DTOs in §2; amounts are always server-computed strings; same enum names as the database |
| 8 | Error format and status codes | ✔. One ProblemDetail format; catalogue in §1.6 |
| 9 | Frontend and backend feature organization match | ✔. See `PROJECT_STRUCTURE.md` §4 (same feature names on both sides) |
| 10 | No unapproved database change | ✔. No table, column or constraint was added; `DATABASE_DESIGN.md` v3.2 is untouched |

**API-level choices made within the approved design (no database impact):**
- An ineligible **individual** submission (E58) is rejected with a 409 and is **not** stored as a batch. Only the audit row is kept. Bulk exclusions are stored as before.
- An Admin can't edit LOP while a Faculty correction request for that month is pending (E48). The request must be decided first, so the two never overwrite each other.
- Money and percentages are JSON strings.
- Login has an in-memory throttle (5 failures per 15 min per email + IP).
- Notification badge polling interval: 60 s.

---

## 21. Final visibility decisions (approved 2026-12-05)

These were open questions OQ-1 to OQ-3 in v1.0. Nitya accepted the proposed defaults, and they are now **final**. **No open questions remain.**

| # | Decision | Enforced by |
|---|---|---|
| VD-1 (was OQ-1) | **Faculty members cannot see payroll rejection reasons.** A REJECTED entitlement is shown to them as **"Under correction"**, and they receive a notification without the reason. Reasons are visible only to the Higher Admin and Admins | E69 notification content; E71, E72 and E85 Faculty DTOs omit `rejectionReason` and attempt-level internals |
| VD-2 (was OQ-2) | **The Higher Admin cannot directly edit Admin details.** Admins submit profile-change requests (E11, kind `ADMIN_SELF`), which the Higher Admin approves or rejects (E32, E33) | There is no Admin-update endpoint; E15–E20 offer no PUT or PATCH on Admin details |
| VD-3 (was OQ-3) | **The Higher Admin has read-only access to LOP records and LOP correction requests.** Only Admins edit LOP (E48) and decide correction requests (E54, E55) | §18 matrix: E47, E52 and E53 are R for HA; E48, E54 and E55 are `ADMIN` only via `@PreAuthorize` |

None of these affects the database design.

---

## 22. Verified dependency versions (2026-12-04)

| Dependency | Version | Why it was chosen |
|---|---|---|
| Spring Boot (parent) | **3.5.16** | Latest 3.5.x patch (25 Jun 2026). Free OSS support for 3.5 ended in June 2026; we stay on 3.5 by your decision (Q10) |
| Java | 17 | Installed 17.0.12 LTS |
| springdoc-openapi-starter-webmvc-ui | **2.10.1** | Its parent POM is Spring Boot **3.5.16**, an exact match. The 3.x line is for Spring Boot 4 |
| OpenPDF (`com.github.librepdf:openpdf`) | **2.0.x (2.0.6)** | **2.1.x and later require Java 21**, and 3.x+ moved to `org.openpdf`. 2.0.x is the newest line that supports Java 17 (classes in `com.lowagie.text`) |
| Apache POI (`poi-ooxml`) | **5.5.1** | Mature, widely documented, Java 17 compatible. 6.0.0 (Oct 2026) is a brand-new major version; we avoid it to keep tutorials and examples applicable |
| Flyway, MySQL Connector/J, H2, Spring Mail, Security, Validation | managed by Spring Boot 3.5.16 | No overrides; Spring Boot's dependency management guarantees compatibility |
| Node.js / npm | 26.13.0 / 11.0.0 | Installed |
| Vite + `@vitejs/plugin-react` | **8.4.1** + **6.3.1** | Node `^20.19 \|\| >=22.12`, so Node 26 is OK |
| React / React DOM | **19.3.1** | |
| React Router (`react-router`) | **8.5.3** | Requires Node ≥ 22.22, so Node 26 is OK. Used in data-router mode (`createBrowserRouter`) |
| Tailwind CSS + `@tailwindcss/vite` | **4.3.5** | Tailwind v4 uses the Vite plugin; no PostCSS config needed |
| Axios | **1.22.0** | Built-in XSRF cookie and header support matches Spring's `XSRF-TOKEN` / `X-XSRF-TOKEN` |
| lucide-react | **1.87.0** | |
| Recharts | **3.11.3** | Node ≥ 18 |
| Vitest + jsdom + Testing Library | **5.1.2**, **31.0.1**, `@testing-library/react` **16.3.3**, `jest-dom` **8.0.0**, `user-event` **14.6.14** | Frontend tests. Vitest shares Vite's configuration. All support Node 26 |

**How the versions were checked:**
- npm versions came from `npm view` on 2026-12-04.
- springdoc, POI and OpenPDF versions came from Maven Central metadata and POMs, and the OpenPDF README.
- Spring Boot came from versionlog.com and the spring.io release posts.

The versions are pinned when the projects are generated (M4 for the backend, M14 for the frontend), and the build confirms them then.
