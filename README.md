# PayFlow: Faculty Salary Management System

PayFlow is a full-stack web application for managing faculty salaries in an academic institution. It is being built as the Enterprise Software Design (ESD) mini project.

> **Development status:** Planning is complete (Milestones 1 to 3), and the Spring Boot backend skeleton exists (Milestone 4). **No application features have been implemented yet.** The features described below are the planned scope, not implemented functionality. See [PROJECT_PROGRESS.md](PROJECT_PROGRESS.md) for the current milestone.

## Overview

PayFlow is planned to support three roles:

| Role | Responsibility (planned) |
|---|---|
| Higher Admin | Exactly one per system. Manages Admin accounts, approves salary structures and payroll, views reports and audit logs |
| Admin | Creates and manages Faculty accounts, maintains Loss of Pay (LOP) records, prepares and submits payroll |
| Faculty | Views their own profile, salary history and salary slips, and requests profile changes |

Planned functional areas:

- Account management with email-based activation (no public registration)
- Deactivation and scheduled reactivation of accounts
- Profile change requests with approval
- Versioned salary policies and salary revisions with approval
- Loss of Pay (LOP) records and correction requests
- Payroll preparation, submission, approval and resubmission
- PDF salary slips, notifications and audit logs
- Role-based dashboards and reports with PDF and XLSX export

The full scope is defined in [docs/REQUIREMENTS.md](docs/REQUIREMENTS.md).

## Technology stack (planned)

| Layer | Technology |
|---|---|
| Backend | Java 17, Spring Boot 3.5.x, Maven Wrapper, Spring Web, Spring Security (server-side sessions), Spring Data JPA / Hibernate, Bean Validation, Spring Mail, Flyway, springdoc-openapi, OpenPDF, Apache POI |
| Database | MySQL 8 (application), H2 (automated tests) |
| Frontend | React with Vite (JavaScript), Tailwind CSS, React Router, Axios, Lucide React, Recharts |
| Tooling | Git, GitHub, IntelliJ IDEA, Node.js / npm |

## Repository structure

```
PayFlow/
├── backend/              Spring Boot 3.5.16 application (Maven Wrapper, Java 17)
├── frontend/             React application (generated in Milestone 14)
├── docs/
│   ├── REQUIREMENTS.md
│   ├── DATABASE_DESIGN.md
│   ├── API_SPECIFICATION.md
│   └── PROJECT_STRUCTURE.md
├── PROJECT_PROGRESS.md
├── README.md
├── .gitattributes        Line endings for the Maven Wrapper scripts
└── .gitignore
```

## Documentation

| Document | Description | Status |
|---|---|---|
| [docs/REQUIREMENTS.md](docs/REQUIREMENTS.md) | Functional and technical requirements | Finalized, v1.3.1 |
| [docs/DATABASE_DESIGN.md](docs/DATABASE_DESIGN.md) | Database schema and data rules (21 tables) | Approved, v3.3 |
| [docs/API_SPECIFICATION.md](docs/API_SPECIFICATION.md) | REST API contract (87 endpoints) | Approved, v1.1 |
| [docs/PROJECT_STRUCTURE.md](docs/PROJECT_STRUCTURE.md) | Planned backend and frontend layout | Approved, v1.0 |
| [PROJECT_PROGRESS.md](PROJECT_PROGRESS.md) | Milestone tracker and decision log | Living document |

## Getting started

### Backend

Requires JDK 17. No global Maven install is needed: the Maven Wrapper downloads the right Maven version. Run these in PowerShell from `PayFlow\backend`:

```powershell
.\mvnw.cmd test            # run the automated tests (in-memory H2, no MySQL needed)
.\mvnw.cmd clean verify    # full build: compile, test, package
```

The backend has the database schema (Milestone 5) but no API endpoints yet. Frontend instructions will be added in Milestone 14.

### Database (MySQL 8)

The schema is created by Flyway when the application starts: migrations `V1` to `V6` in `db/migration/common` and the MySQL-only `V100` (immutability triggers) and `V101` (phone format check) in `db/migration/mysql`. Tests run the common migrations on H2 and never touch MySQL. Flyway `clean` is disabled in every profile.

Three MySQL accounts, all limited to `localhost` and the `payflow` schema:

| Account | Privileges | Used by |
|---|---|---|
| `payflow_migrator` | SELECT, INSERT, UPDATE, CREATE, ALTER, INDEX, REFERENCES, TRIGGER | Flyway, at start-up only |
| `payflow_app` | SELECT, INSERT, UPDATE | The application's connection pool |
| `payflow_verifier` | SELECT, INSERT; DELETE on six tables | The verification harness only; dropped afterwards |

**First-time setup** (run the SQL with your own admin account, never with the application accounts):

1. Pre-flight, read-only. Run `SELECT @@version, @@log_bin, @@log_bin_trust_function_creators;`. If `@@log_bin` is 1 and `@@log_bin_trust_function_creators` is 0, stop: MySQL would refuse the `V100` triggers with error 1419. Do not change server settings to get past this; report it.
2. Run [`backend/src/test/sql/mysql/m5_accounts.sql`](backend/src/test/sql/mysql/m5_accounts.sql) with your own passwords in place of the placeholders. It creates the database, `payflow_migrator` and `payflow_app`.
3. Copy `.env.example` to `PayFlow\.env` (git-ignored) and fill in the app and migration values. Then start the application with the `dev` profile, which reads `..\.env`:

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=dev"
```

The log should show 8 migrations applied. If a required `PAYFLOW_DB_*` value is missing, start-up stops before any database connection with a message naming it.

If a migration ever fails part-way, stop. Do not rerun, repair, drop or edit anything; record `SHOW TRIGGERS FROM payflow;`, `SHOW TABLES FROM payflow;` and the `flyway_schema_history` rows with the exact error.

**Verification harness** (`MySqlVerificationIT`, 24 checks; never part of a normal build):

1. After the first start, run [`backend/src/test/sql/mysql/m5_verifier_account.sql`](backend/src/test/sql/mysql/m5_verifier_account.sql) as admin with your own password, and add `PAYFLOW_VERIFY_USERNAME` and `PAYFLOW_VERIFY_PASSWORD` to `.env`.
2. Open a new PowerShell window in `PayFlow\backend` and load only the five values the harness uses into that window (nothing is written to your user or system environment, and no value is printed):

```powershell
# Run from PayFlow\backend. Copies five values from ..\.env into THIS window only.
$envFile = '..\.env'
$wanted  = 'PAYFLOW_DB_URL', 'PAYFLOW_DB_USERNAME', 'PAYFLOW_DB_PASSWORD',
           'PAYFLOW_VERIFY_USERNAME', 'PAYFLOW_VERIFY_PASSWORD'
if (-not (Test-Path -LiteralPath $envFile -PathType Leaf)) { throw "Not found: $envFile (run this from PayFlow\backend)" }
foreach ($line in Get-Content -LiteralPath $envFile -Encoding UTF8) {
    $text = $line.TrimStart()
    if ($text -eq '' -or $text.StartsWith('#') -or $text.StartsWith('!')) { continue }
    $eq = $text.IndexOf('=')
    if ($eq -lt 1) { continue }
    $name = $text.Substring(0, $eq).Trim()
    if ($wanted -notcontains $name) { continue }
    $value = $text.Substring($eq + 1).TrimStart()
    [Environment]::SetEnvironmentVariable($name, $value, 'Process')
}
foreach ($name in $wanted) {
    if ([string]::IsNullOrEmpty([Environment]::GetEnvironmentVariable($name, 'Process'))) { "MISSING  $name" }
    else { "loaded   $name" }
}
```

All five lines must say `loaded`. Then turn the harness on for this window and run it:

```powershell
$env:PAYFLOW_MYSQL_VERIFY = "true"
.\mvnw.cmd test "-Dtest=MySqlVerificationIT"
```

Expect `Tests run: 24, Failures: 0, Errors: 0, Skipped: 0` (`Skipped: 24` means the switch was not set in this window). Every check rolls back. When finished, close the window or clear the values:

```powershell
Remove-Item Env:PAYFLOW_DB_URL, Env:PAYFLOW_DB_USERNAME, Env:PAYFLOW_DB_PASSWORD, Env:PAYFLOW_VERIFY_USERNAME, Env:PAYFLOW_VERIFY_PASSWORD, Env:PAYFLOW_MYSQL_VERIFY
```

3. As admin, confirm the 10 triggers: `SELECT TRIGGER_NAME, EVENT_OBJECT_TABLE, ACTION_TIMING, EVENT_MANIPULATION FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA = 'payflow' ORDER BY TRIGGER_NAME;`
4. Clean up: as admin, run `DROP USER 'payflow_verifier'@'localhost';`, confirm `SELECT user, host FROM mysql.user WHERE user = 'payflow_verifier';` returns no rows, and delete the two `PAYFLOW_VERIFY_*` lines from `.env`.

| Credentials | Read by | How they get there |
|---|---|---|
| `PAYFLOW_DB_URL`, `PAYFLOW_DB_USERNAME`, `PAYFLOW_DB_PASSWORD` | The application, and the harness's app connection | `.env` import (app); the loader above (harness) |
| `PAYFLOW_DB_MIGRATION_USERNAME`, `PAYFLOW_DB_MIGRATION_PASSWORD` | Flyway at application start-up only | `.env` import; never loaded into the harness window |
| `PAYFLOW_VERIFY_USERNAME`, `PAYFLOW_VERIFY_PASSWORD` | The harness's verifier connection only | The loader above; the application never reads them |
| `PAYFLOW_MYSQL_VERIFY` | The harness's on/off switch | Typed in the window for each run; not in `.env` |

## Security note

Credentials and secrets are never committed. Local configuration such as database passwords and mail credentials is supplied through environment variables or the git-ignored `.env` file (see [.env.example](.env.example) and [.gitignore](.gitignore)).
