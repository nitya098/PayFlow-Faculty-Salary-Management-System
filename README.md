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
| [docs/DATABASE_DESIGN.md](docs/DATABASE_DESIGN.md) | Database schema and data rules (21 tables) | Approved, v3.2 |
| [docs/API_SPECIFICATION.md](docs/API_SPECIFICATION.md) | REST API contract (87 endpoints) | Approved, v1.1 |
| [docs/PROJECT_STRUCTURE.md](docs/PROJECT_STRUCTURE.md) | Planned backend and frontend layout | Approved, v1.0 |
| [PROJECT_PROGRESS.md](PROJECT_PROGRESS.md) | Milestone tracker and decision log | Living document |

## Getting started

### Backend (skeleton only, Milestone 4)

Requires JDK 17. No global Maven install or database is needed: the Maven Wrapper downloads the right Maven version. Run these in PowerShell from `PayFlow\backend`:

```powershell
.\mvnw.cmd test            # run the automated tests
.\mvnw.cmd clean verify    # full build: compile, test, package
.\mvnw.cmd spring-boot:run # start the application
```

The backend currently only starts and stops; it has no API endpoints yet. Database setup instructions will be added in Milestone 5, and frontend instructions in Milestone 14.

## Security note

Credentials and secrets are never committed. Local configuration such as database passwords and mail credentials will be supplied through environment variables or ignored local files (see [.gitignore](.gitignore)).
