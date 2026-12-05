# PayFlow: Planned Project Structure (Milestone 3)

**Status:** APPROVED v1.0 (2026-12-04), approved by Nitya on 2026-12-05 (Milestone 3).
**Baselines:** `REQUIREMENTS.md` v1.3.1 · `DATABASE_DESIGN.md` v3.2 · `API_SPECIFICATION.md` v1.0.
**Repository root (Windows):** `D:\IIITB\COURSE MATERIAL\ESD\MINI PROJECT\PayFlow`

> **No directories or files have been created yet.**
> - Milestone 4 generates the backend with Spring Initializr (Maven Wrapper included).
> - Milestone 14 generates the frontend with `npm create vite`.
>
> Creating empty folders now would clash with those generators, and Git can't track empty folders anyway. Each folder below is created by the milestone that first puts a real file in it.

---

## 1. Top level

```
PayFlow/
├── backend/                 Spring Boot 3.5.16 application (Maven Wrapper, Java 17)
├── frontend/                React 19 + Vite 8 single-page application
├── docs/                    Approved specifications and API docs
│   ├── REQUIREMENTS.md
│   ├── DATABASE_DESIGN.md
│   ├── API_SPECIFICATION.md
│   ├── PROJECT_STRUCTURE.md
│   └── postman/
│       └── PayFlow.postman_collection.json   (M19: exported, no secrets)
├── README.md                Setup, run and test instructions (Windows / PowerShell / IntelliJ)
├── PROJECT_PROGRESS.md      Milestones, decisions, last commit
├── .gitignore               target/, node_modules/, dist/, .idea/ (selected), *.iml, .env, logs/
├── .gitattributes           *.sh/mvnw → LF, *.cmd → CRLF (so the Windows Maven Wrapper keeps working)
└── .env.example             Every required environment variable, with placeholder values only
```

### Configuration and secrets (applies to both apps)
- **No secret is ever committed.** `.env` is git-ignored; `.env.example` documents the names.
- **Backend variables** (read through `application.yml` placeholders). The IntelliJ run configuration supplies them; alternatively `spring.config.import=optional:file:../.env[.properties]` for local use.

| Variable | Purpose |
|---|---|
| `PAYFLOW_DB_URL`, `PAYFLOW_DB_USERNAME`, `PAYFLOW_DB_PASSWORD` | MySQL connection |
| `PAYFLOW_DB_MIGRATION_USERNAME`, `PAYFLOW_DB_MIGRATION_PASSWORD` | Flyway migration account (`payflow_migrator`), used at start-up only (added in Milestone 5) |
| `PAYFLOW_MAIL_HOST`, `PAYFLOW_MAIL_PORT`, `PAYFLOW_MAIL_USERNAME`, `PAYFLOW_MAIL_PASSWORD`, `PAYFLOW_MAIL_FROM` | SMTP |
| `PAYFLOW_FRONTEND_BASE_URL` | Base URL used to build activation and reset links |
| `PAYFLOW_ALLOWED_ORIGINS` | CORS allow-list (prod only) |
| `PAYFLOW_HIGHER_ADMIN_EMAIL`, `_FIRST_NAME`, `_LAST_NAME`, `_PHONE` | One-time Higher Admin bootstrap. No password variable exists |
| `PAYFLOW_BUSINESS_TIMEZONE` | Default `Asia/Kolkata` |
| `SPRING_PROFILES_ACTIVE` | `dev` or `prod`. Tests use `test` automatically |

---

## 2. Backend: `backend/`

**Architecture:** packages are organized **by feature**, with the same layers inside each feature:

`controller → service → repository → database`, plus `dto` and `entity`.

Controllers only validate input, call one service method and map the result. Business rules, transactions, locking, audit and notifications live in services. The feature names match the frontend `features/` folders and the API spec sections.

```
backend/
├── mvnw, mvnw.cmd, .mvn/wrapper/              Maven Wrapper (no global Maven needed)
├── pom.xml                                    Parent spring-boot-starter-parent 3.5.16; deps in §2.4
└── src/
    ├── main/
    │   ├── java/com/payflow/
    │   │   ├── PayFlowApplication.java
    │   │   │
    │   │   ├── common/                         Cross-cutting building blocks (no business rules)
    │   │   │   ├── config/                     ClockConfig (business-time-zone Clock bean), JacksonConfig
    │   │   │   │                               (BigDecimal as string, ISO dates), SchedulingConfig, OpenApiConfig
    │   │   │   ├── exception/                  ErrorCode enum (catalogue §1.6 of the API spec), PayFlowException,
    │   │   │   │                               GlobalExceptionHandler (@RestControllerAdvice → ProblemDetail),
    │   │   │   │                               DataIntegrityViolation → 409 translator
    │   │   │   ├── validation/                 @StrongPassword, @IndianMobile, @NotFutureDate, @MoneyAmount,
    │   │   │   │                               @YearMonthValue validators
    │   │   │   ├── web/                        PageResponse, SortWhitelist, @IdempotencyKey argument resolver
    │   │   │   └── util/                       Money (scale-2 HALF_UP helpers), BusinessCalendar
    │   │   │                                   (current month, days in month, financial year)
    │   │   │
    │   │   ├── security/                       SecurityConfig (SecurityFilterChain, deny-by-default URL rules),
    │   │   │                                   CsrfConfig (cookie token repo, SPA handler), CorsConfig (prod),
    │   │   │                                   SessionVersionFilter, PayFlowUserDetailsService, CurrentUser,
    │   │   │                                   JSON login success/failure handlers, LoginRateLimiter,
    │   │   │                                   ForgotPasswordRateLimiter (in-memory, documented limits)
    │   │   │
    │   │   ├── auth/                           E01–E09
    │   │   │   ├── controller/AuthController
    │   │   │   ├── service/                    AuthService, PasswordService (policy + BCrypt),
    │   │   │   │                               AccountTokenService (SHA-256 hashing, single-use conditional update)
    │   │   │   ├── repository/AccountTokenRepository
    │   │   │   ├── entity/AccountToken (+ enum TokenType)
    │   │   │   └── dto/
    │   │   │
    │   │   ├── account/                        Users, My Account, reference data (E10, E14, E29)
    │   │   │   ├── controller/                 MyAccountController, ReferenceDataController, ActivationLinkController
    │   │   │   ├── service/UserAccountService
    │   │   │   ├── repository/UserRepository
    │   │   │   ├── entity/User (+ enums Role, AccountStatus)
    │   │   │   └── dto/
    │   │   │
    │   │   ├── admin/                          Admin management (E15–E20)
    │   │   │   ├── controller/AdminController
    │   │   │   ├── service/AdminService
    │   │   │   └── dto/
    │   │   │
    │   │   ├── faculty/                        Faculty records, Employee IDs, employment periods (E21–E24, E28)
    │   │   │   ├── controller/FacultyController
    │   │   │   ├── service/                    FacultyService (atomic create), EmployeeIdGenerator (counter row lock),
    │   │   │   │                               DuplicateFacultyChecker, EmploymentRangeService
    │   │   │   │                               (THE employed-ranges rule incl. SCHEDULED-reactivation projection)
    │   │   │   ├── repository/                 FacultyRepository, EmploymentPeriodRepository, EmployeeIdCounterRepository
    │   │   │   ├── entity/                     Faculty, EmploymentPeriod, EmployeeIdCounter (+ enums Designation,
    │   │   │   │                               EmploymentStatus)
    │   │   │   └── dto/
    │   │   │
    │   │   ├── statuschange/                   Deactivation / reactivation (E18, E19, E26, E27)
    │   │   │   ├── controller/                 (endpoints live on AdminController / FacultyController; this
    │   │   │   │                               package holds the shared logic)
    │   │   │   ├── service/                    StatusChangeService (scheduling guards: decision 5 + guard A),
    │   │   │   │                               ScheduledChangeApplier (claim → validate B → apply/VOID, REQUIRES_NEW)
    │   │   │   ├── job/ScheduledChangeProcessor  @Scheduled daily + hourly, ApplicationReadyEvent (downtime catch-up),
    │   │   │   │                               also invoked at login
    │   │   │   ├── repository/AccountStatusChangeRepository
    │   │   │   ├── entity/AccountStatusChange (+ enums ChangeType, ChangeState, StatusReason)
    │   │   │   └── dto/
    │   │   │
    │   │   ├── profilechange/                  Profile change requests & approvals (E11–E13, E25, E30–E33)
    │   │   │   ├── controller/                 MyProfileChangeController, ProfileChangeApprovalController
    │   │   │   ├── service/ProfileChangeService (applies fields; DOJ → supersede INITIAL proposal)
    │   │   │   ├── repository/, entity/        ProfileChangeRequest, ProfileChangeItem (+ enums)
    │   │   │   └── dto/
    │   │   │
    │   │   ├── salary/
    │   │   │   ├── policy/                     E34–E37: controller, service, repository, entity SalaryPolicyVersion, dto
    │   │   │   ├── revision/                   E38–E46: SalaryRevisionController, MySalaryController,
    │   │   │   │                               SalaryRevisionService (propose/approve/reject/withdraw, Q5,
    │   │   │   │                               deferral creation), entity SalaryRevision (+ enums), dto
    │   │   │   └── calculation/                PURE, framework-free, heavily unit-tested:
    │   │   │                                   SalaryComponentCalculator, ProrationCalculator,
    │   │   │                                   LopAllocator (integer HALF_UP, eligible-day basis),
    │   │   │                                   PayrollCalculator (periods → amounts), CalculationVersion ("CALC-1")
    │   │   │
    │   │   ├── lop/                            E47–E55
    │   │   │   ├── controller/                 LopRecordController, MyLopController, LopCorrectionController
    │   │   │   ├── service/                    LopRecordService (lock rule incl. QUEUED), LopCorrectionService
    │   │   │   ├── repository/, entity/        LopRecord, LopCorrectionRequest
    │   │   │   └── dto/
    │   │   │
    │   │   ├── payroll/                        E56–E70
    │   │   │   ├── controller/                 PayrollPreparationController, PayrollSubmissionController,
    │   │   │   │                               PayrollBatchController, EntitlementController, PayrollApprovalController
    │   │   │   ├── service/
    │   │   │   │   ├── PayrollEligibilityService       candidates + exclusion reasons (shared by E56/E57/Tx 1)
    │   │   │   │   ├── BatchSubmissionService          Tx 1: idempotency, month rule, locks, freeze inputs, reserve
    │   │   │   │   ├── ItemMaterializer                SEPARATE BEAN, REQUIRES_NEW per item (self-invocation pitfall)
    │   │   │   │   ├── BatchFinalizer                  counts + COMPLETED / PARTIALLY_COMPLETED
    │   │   │   │   ├── PayrollApprovalService          approve (→ slip) / reject / bulk-approve (per-item tx)
    │   │   │   │   └── DeferralService
    │   │   │   ├── job/BatchRecoveryRunner             ApplicationReadyEvent: resume every PROCESSING batch
    │   │   │   ├── repository/                 PayrollBatch, PayrollBatchItem, PayrollDeferral, PayrollEntitlement,
    │   │   │   │                               PayrollAttempt, PayrollAttemptPeriod repositories
    │   │   │   ├── entity/                     the six payroll entities (+ enums BatchType, ProcessingStatus,
    │   │   │   │                               ItemStatus, ExclusionReason, EntitlementStatus, AttemptDecision, …)
    │   │   │   └── dto/
    │   │   │
    │   │   ├── slip/                           E71–E74
    │   │   │   ├── controller/                 SalarySlipController, MySalaryHistoryController
    │   │   │   ├── service/                    SalarySlipService (number format, SHA-256), SlipPdfGenerator (OpenPDF)
    │   │   │   ├── repository/, entity/SalarySlip
    │   │   │   └── dto/
    │   │   │
    │   │   ├── notification/                   E75–E78: controller, NotificationService (same-tx insert), repository,
    │   │   │                                   entity Notification, dto, NotificationType enum
    │   │   ├── audit/                          E83–E84: controller, AuditService (same-tx success /
    │   │   │                                   REQUIRES_NEW failure), repository, entity AuditLog, dto
    │   │   ├── mail/                           MailService (Spring Mail, sends AFTER_COMMIT via
    │   │   │                                   @TransactionalEventListener), DevMailLinkLogger (dev profile only),
    │   │   │                                   MailTemplates
    │   │   ├── report/                         E79–E82: ReportController, ReportService (queries),
    │   │   │                                   exporter/PdfReportExporter (OpenPDF), exporter/XlsxReportExporter (POI)
    │   │   ├── dashboard/                      E85–E87: DashboardController, DashboardService (read-only aggregates)
    │   │   └── bootstrap/                      HigherAdminBootstrapRunner (creates the single HA from env vars
    │   │                                       if none exists; logs the one-time setup link in dev only)
    │   │
    │   └── resources/
    │       ├── application.yml                 Shared settings, ${ENV} placeholders, session timeout, Flyway locations:
    │       │                                   classpath:db/migration/common,classpath:db/migration/{vendor}
    │       ├── application-dev.yml             Local MySQL, mail link logging ON, springdoc UI ON
    │       ├── application-prod.yml            Secure cookies, CORS allow-list, link logging OFF, springdoc UI OFF
    │       ├── db/migration/
    │       │   ├── common/                     Portable SQL (runs on MySQL and H2). Planned:
    │       │   │                               V1__identity_and_accounts.sql   (users, faculty, employment_periods,
    │       │   │                                                                employee_id_counter, account_tokens,
    │       │   │                                                                account_status_changes,
    │       │   │                                                                profile_change_requests/items)
    │       │   │                               V2__salary_policy_and_revisions.sql
    │       │   │                               V3__lop.sql
    │       │   │                               V4__payroll.sql   (batches, batch_items, deferrals, entitlements,
    │       │   │                                                  attempts, attempt_periods)
    │       │   │                               V5__slips_notifications_audit.sql
    │       │   │                               V6__seed_policy_and_counter.sql  (policy v1 20/10/5/12/1, counter = 1)
    │       │   └── mysql/                      MySQL-only (design §10). Planned:
    │       │                                   V100__immutability_triggers.sql, V101__phone_regex_check.sql
    │       └── branding/payflow-logo.png       Logo embedded in slip PDFs and report exports
    │
    └── test/
        ├── java/com/payflow/
        │   ├── salary/calculation/             Pure unit tests: rounding, proration, LOP allocation (all Q1 and
        │   │                                   decision-3 examples, leap years, ties), net ≤ 0
        │   ├── <feature>/service/              Service tests with H2 (@SpringBootTest, test profile)
        │   ├── <feature>/controller/           @WebMvcTest + spring-security-test: status codes, validation,
        │   │                                   403/401 for every role, CSRF required
        │   ├── payroll/                        Integration: duplicate prevention, idempotency replay, partial
        │   │                                   approval, resubmission, recovery from QUEUED, deferral exception
        │   ├── statuschange/                   Processor idempotency, downtime catch-up, VOIDED path
        │   └── security/                       Session invalidation after password change/reset/deactivation
        └── resources/application-test.yml      H2 in MySQL mode, Flyway common migrations only, mail disabled
```

### 2.1 Layer rules (enforced by code review)
| Layer | May call | Must not |
|---|---|---|
| controller | its feature's service; `common.web` | repositories, entities in responses, business rules |
| service | own repositories, other features' **services**, `calculation`, `notification`, `audit` | return entities to controllers (they map to DTOs) |
| repository | the database (Spring Data JPA; JPQL / derived queries; `@Lock(PESSIMISTIC_WRITE)` for row locks) | contain business logic |
| calculation | nothing but JDK types (`BigDecimal`, `LocalDate`, `YearMonth`) | touch Spring, the database or the clock |

### 2.2 Where the critical workflows live
| Workflow | Location |
|---|---|
| Create Faculty (atomic, incl. employment period) | `faculty/service/FacultyService` + `EmployeeIdGenerator` |
| Employed-ranges rule (projection lifecycle) | `faculty/service/EmploymentRangeService`, used by payroll, LOP and the processor |
| Scheduling guards and applying scheduled changes | `statuschange/service/*`, `statuschange/job/ScheduledChangeProcessor` |
| Salary revision lifecycle + deferral creation | `salary/revision/service/SalaryRevisionService` → `payroll/service/DeferralService` |
| Batch Tx 1 / per-item / finalize / recovery | `payroll/service/BatchSubmissionService`, `ItemMaterializer`, `BatchFinalizer`, `payroll/job/BatchRecoveryRunner` |
| Approval → slip PDF | `payroll/service/PayrollApprovalService` → `slip/service/SalarySlipService` + `SlipPdfGenerator` |
| Emails after commit | `mail/MailService` (`@TransactionalEventListener(phase = AFTER_COMMIT)`) |
| Audit + notifications | `audit/AuditService`, `notification/NotificationService` |

### 2.3 Profiles
| Profile | Database | Notes |
|---|---|---|
| `dev` | MySQL 8 (local, via env vars) | Activation/reset links also logged to console; Swagger UI at `/swagger-ui.html` |
| `test` | H2 in-memory, MySQL mode | Common migrations only; no MySQL triggers; mail sender mocked |
| `prod` | MySQL 8 | Secure cookie, CORS allow-list, no link logging, Swagger UI off |

### 2.4 Backend dependencies (versions verified in `API_SPECIFICATION.md` §22)
`spring-boot-starter-web`, `-security`, `-data-jpa`, `-validation`, `-mail`, `flyway-core` + `flyway-mysql`, `mysql-connector-j` (runtime), `springdoc-openapi-starter-webmvc-ui` **2.10.1**, `openpdf` **2.0.6**, `poi-ooxml` **5.5.1**; test: `spring-boot-starter-test`, `spring-security-test`, `h2`.
No Lombok, no MapStruct (plain constructors/records and small mapper classes keep the code readable for learning).

---

## 3. Frontend: `frontend/`

Organized **by feature** (same names as the backend). Shared building blocks sit outside `features/`. Pages call **feature API modules**, never Axios directly.

```
frontend/
├── index.html
├── package.json                     Scripts: dev, build, preview, test (vitest), lint
├── vite.config.js                   React plugin, @tailwindcss/vite, dev proxy /api → http://localhost:8080,
│                                    vitest config (jsdom, setup file)
├── eslint.config.js                 As generated by the Vite template
├── public/
│   └── payflow-logo.svg, favicon.svg
└── src/
    ├── main.jsx                     Mounts <App/>
    ├── App.jsx                      Providers (AuthProvider, ToastProvider) + RouterProvider
    ├── styles/index.css             @import "tailwindcss"; theme tokens (blue accent, card styles)
    │
    ├── app/
    │   ├── router.jsx               createBrowserRouter: public routes, /faculty/*, /admin/*, /higher-admin/*
    │   └── routes/                  facultyRoutes.jsx, adminRoutes.jsx, higherAdminRoutes.jsx, publicRoutes.jsx
    │
    ├── api/
    │   ├── client.js                ONE Axios instance: baseURL "/api", withCredentials, XSRF cookie→header,
    │   │                            401 → redirect to /login, ProblemDetail → ApiError
    │   ├── apiError.js              Parses { code, detail, fieldErrors, details } for forms and toasts
    │   └── idempotency.js           newIdempotencyKey() (crypto.randomUUID) — created when a confirm dialog opens
    │
    ├── auth/
    │   ├── AuthContext.jsx          Current user from E04; login/logout; role
    │   ├── ProtectedRoute.jsx       Requires a session (UX only — backend enforces)
    │   └── RequireRole.jsx          Hides routes for other roles (UX only — backend enforces)
    │
    ├── layouts/
    │   ├── AppLayout.jsx            Navbar + role Sidebar + <Outlet/>
    │   ├── PublicLayout.jsx         Login / activation / reset pages
    │   ├── Navbar.jsx               Logo, NotificationDropdown, profile menu (My Account, Change Password, Logout)
    │   ├── Sidebar.jsx
    │   └── navigation.js            Sidebar items per role (matches §16 page lists)
    │
    ├── components/                  Reusable, feature-agnostic UI
    │   ├── StatCard.jsx, DataTable.jsx (server-side paging/sorting), Pagination.jsx
    │   ├── StatusBadge.jsx          Colour per status enum (PENDING_APPROVAL, SUCCESSFUL, REJECTED, …)
    │   ├── ConfirmModal.jsx         Generates the Idempotency-Key on open for payroll confirmations
    │   ├── ApprovalModal.jsx        Approve / reject with mandatory reason
    │   ├── NotificationDropdown.jsx Unread count polling (60 s), mark read
    │   ├── FormField.jsx, PasswordInput.jsx (show/hide), MoneyText.jsx, EmptyState.jsx,
    │   │   LoadingSpinner.jsx, Toast.jsx, ErrorBanner.jsx
    │   └── charts/                  Recharts wrappers (ExpenditureTrendChart, StatusTotalsChart)
    │
    ├── hooks/                       usePagedQuery, useApiAction (loading/error state), useDebounce, usePolling
    ├── utils/
    │   ├── money.js                 Formats decimal STRINGS for display (₹ 56,645.16) — never does arithmetic
    │   ├── dates.js                 IST display helpers, YYYY-MM handling
    │   └── labels.js                Enum → human label (falls back to E14 reference data)
    │
    ├── features/                    One folder per backend feature; each has api.js, pages/, components/
    │   ├── auth/                    LoginPage, ForgotPasswordPage, ActivateAccountPage, ResetPasswordPage,
    │   │                            ChangePasswordPage                                      (E01–E09)
    │   ├── account/                 MyAccountPage, MyProfilePage, MyRequestsPage            (E10–E14)
    │   ├── admins/                  AdminManagementPage, AdminDetailPage, CreateAdminForm   (E15–E20, E29)
    │   ├── faculty/                 FacultyManagementPage / FacultyDirectoryPage, FacultyDetailPage,
    │   │                            CreateFacultyForm (duplicate-warning dialog), DeactivateDialog,
    │   │                            ReactivateDialog                                        (E21–E29)
    │   ├── profileChanges/          FacultyRequestsPage (Admin), ApprovalCentre tab (HA), RequestDetail
    │   │                                                                                    (E11–E13, E25, E30–E33)
    │   ├── salaryPolicy/            SalaryPolicySettingsPage                                (E34–E37)
    │   ├── salary/                  SalaryManagementPage (A), SalaryRevisionsPage (HA), ProposeSalaryForm
    │   │                            (preview + comparison), MySalaryPage (F)                (E38–E46)
    │   ├── lop/                     LopMonthGridPage (A), UnpaidLeavePage (F), CorrectionRequestDialog
    │   │                                                                                    (E47–E55)
    │   ├── payroll/                 PayrollPreparationPage (individual + bulk selection, deferred mode),
    │   │                            BatchResultPage, DisbursementsPage, TransactionHistoryPage,
    │   │                            ApprovalCentre payroll tab, DisbursementManagementPage, ResubmitDialog
    │   │                                                                                    (E56–E70)
    │   ├── salaryHistory/           SalaryHistoryPage (F), SlipDownloadButton, SlipRegister (A/HA)  (E71–E74)
    │   ├── notifications/           NotificationsPage                                       (E75–E78)
    │   ├── reports/                 ReportsAnalyticsPage, ExportButtons                     (E79–E82)
    │   ├── audit/                   AuditLogsPage                                           (E83–E84)
    │   └── dashboard/               FacultyDashboard, AdminDashboard, HigherAdminDashboard  (E85–E87)
    │
    └── test/
        └── setup.js                 jest-dom matchers; tests live beside code as *.test.jsx
```

### 3.1 Frontend rules
- **The UI only reflects backend responses.** Amounts, totals, eligibility and exclusion reasons come from the API (e.g. E57 for bulk totals); `money.js` formats, never computes.
- **Role checks in the UI are convenience only.** A hidden button never replaces backend authorization.
- **Every payroll confirmation** creates its `Idempotency-Key` when the dialog opens and reuses it on retry; buttons are disabled while a request is in flight (extra UX protection, not the guarantee).
- State: React hooks (`useState`, `useEffect`) + context for auth/toasts. No Redux or extra state libraries.

### 3.2 Frontend dependencies (verified in `API_SPECIFICATION.md` §22)
`react`/`react-dom` 19.3.1, `react-router` 8.5.3, `axios` 1.22.0, `lucide-react` 1.87.0, `recharts` 3.11.3, `tailwindcss` + `@tailwindcss/vite` 4.3.5, `vite` 8.4.1, `@vitejs/plugin-react` 6.3.1; dev/test: `vitest` 5.1.2, `jsdom` 31.0.1, `@testing-library/react` 16.3.3, `@testing-library/jest-dom` 8.0.0, `@testing-library/user-event` 14.6.14. All support Node 26.

---

## 4. Feature alignment (backend ↔ frontend ↔ API)

| Feature | Backend package | Frontend folder | Endpoints |
|---|---|---|---|
| Authentication | `auth`, `security` | `features/auth`, `auth/` | E01–E09 |
| My account, reference data | `account` | `features/account` | E10, E14 |
| Admin management | `admin` | `features/admins` | E15–E20 |
| Faculty management | `faculty` | `features/faculty` | E21–E24, E28 |
| Deactivation / reactivation | `statuschange` | `features/faculty`, `features/admins` (dialogs) | E18, E19, E26, E27 |
| Activation links | `account` | `features/faculty`, `features/admins` | E29 |
| Profile changes | `profilechange` | `features/profileChanges`, `features/account` | E11–E13, E25, E30–E33 |
| Salary policy | `salary.policy` | `features/salaryPolicy` | E34–E37 |
| Salary revisions | `salary.revision`, `salary.calculation` | `features/salary` | E38–E46 |
| LOP | `lop` | `features/lop` | E47–E55 |
| Payroll | `payroll` | `features/payroll` | E56–E70 |
| Slips & salary history | `slip` | `features/salaryHistory` | E71–E74 |
| Notifications | `notification` | `features/notifications`, `components/NotificationDropdown` | E75–E78 |
| Reports | `report` | `features/reports` | E79–E82 |
| Audit | `audit` | `features/audit` | E83–E84 |
| Dashboards | `dashboard` | `features/dashboard` | E85–E87 |
| Email (no API) | `mail` | — | side effect of E06, E15, E29, E42, processor |
| Higher Admin bootstrap (no API) | `bootstrap` | — | start-up |
| Scheduled jobs (no API) | `statuschange.job`, `payroll.job` | — | start-up, daily/hourly, login |

---

## 5. Generated documents and static assets
| Artifact | Where it lives | Notes |
|---|---|---|
| Salary slip PDFs | **Database** (`salary_slips.pdf_content`) | Generated once at approval; never written to disk; served by E74 |
| Report exports (PDF/XLSX) | Streamed in the HTTP response | Generated per request; not stored |
| Logo | `backend/src/main/resources/branding/` (PDFs), `frontend/public/` (UI) | Simple original PayFlow mark |
| API docs | springdoc at `/v3/api-docs` + Swagger UI (dev); `docs/API_SPECIFICATION.md` is the contract of record | |
| Postman collection | `docs/postman/` (M19) | Uses variables; no real credentials |
| Build output | `backend/target/`, `frontend/dist/` | Git-ignored |
