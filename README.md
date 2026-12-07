# RailGo — Train Ticket Booking Platform

[![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.3.4-6DB33F?style=for-the-badge&logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![React](https://img.shields.io/badge/React-18-61DAFB?style=for-the-badge&logo=react&logoColor=black)](https://reactjs.org/)
[![Tailwind CSS](https://img.shields.io/badge/Tailwind_CSS-3.4-38B2AC?style=for-the-badge&logo=tailwind-css&logoColor=white)](https://tailwindcss.com/)
[![MySQL](https://img.shields.io/badge/MySQL-8.0-4479A1?style=for-the-badge&logo=mysql&logoColor=white)](https://www.mysql.com/)
[![Flyway](https://img.shields.io/badge/Flyway-Migrations-CC0200?style=for-the-badge&logo=flyway&logoColor=white)](https://flywaydb.org/)
[![JWT](https://img.shields.io/badge/Security-Spring_Security_%2B_JWT-000000?style=for-the-badge&logo=json-web-tokens&logoColor=white)](https://jwt.io/)

A full-stack demonstration **Train Ticket Booking Platform** built with **Spring Boot 3 (Java 21), React 18 (Vite + Tailwind CSS + Framer Motion), MySQL 8.0, Flyway, Spring Security + JWT**, and OpenPDF for electronic ticket slips.

> **Disclaimer & Scope:** RailGo is an independently operated demonstration/staging railway reservation application using synthetic schedules, fares, and sandbox payment simulation. It is not an official Indian Railways / IRCTC booking service. Do not deploy publicly until security hardening phases in `implementation_plan.md` are completed.

---

## Architecture & Database Schema

- **Backend (`backend/`)**: Spring Boot 3.3.4 layered monolith (`controller`, `service`, `repository`, `entity`, `dto`, `security`, `config`), Flyway schema migrations (`src/main/resources/db/migration/`), and OpenPDF ticket rendering.
- **Frontend (`frontend/`)**: React 18 SPA bundled with Vite, Tailwind CSS, Axios, and React Router.
- **Core Tables**: `users`, `refresh_sessions`, `account_action_tokens`, `saved_travelers`, `stations`, `trains`, `train_stops`, `coaches`, `seats`, `train_schedules`, `journey_operational_events`, `seat_leg_inventories`, `reservation_holds`, `reservation_hold_items`, `quota_configs`, `queue_entries`, `booking_idempotency_records`, `booking_audit_events`, `notification_outbox`, `notification_delivery_logs`, `bookings`, `passengers`, `payments`, `payment_orders`, `payment_provider_events`, `refunds`, `admin_reconciliation_exceptions`, `notifications`, `admin_audit_logs`, `booking_migration_quarantine`, `legacy_seat_inventory_backup`.

### Authentication & Isolation Model (Phase 1)
- Short-lived JWT access tokens (`purpose=access`, `iss`, `aud`, `tv`, `fam`, subject = `userId`) are held **in frontend memory only** (`localStorage` is never used for tokens or user PII).
- Long-lived refresh tokens (`purpose=refresh`) are stored as SHA-256 hashes in `refresh_sessions`, issued via `HttpOnly`, `SameSite=Lax` cookies scoped to `/api/auth`, rotated on every refresh with reuse-detection family revocation, and protected by double-submit CSRF (`XSRF-TOKEN` cookie + `X-XSRF-TOKEN` header).
- All passenger endpoints (`/api/bookings/**`, `/api/payments/orders/**`, `/api/users/**`) enforce authenticated principal ownership (`findByPnrAndUserId`, `findByIdAndUserId`) returning `404` for foreign resources; admin operations and payment/refund reconciliation queues live on separate audited `/api/admin/**` routes.

For full audit details, endpoint inventory, and phase tracking, see:
- [`docs/baseline-audit.md`](docs/baseline-audit.md)
- [`docs/api-docs.md`](docs/api-docs.md)
- [`docs/phase-status.md`](docs/phase-status.md)
- [`docs/test-matrix.md`](docs/test-matrix.md)
- [`docs/qa-security-performance-report.md`](docs/qa-security-performance-report.md)

---

## Prerequisites

- **Java**: JDK 21+ (Maven build targets Java 21)
- **Maven**: Apache Maven 3.9+
- **Node.js / npm**: Node 18+ and npm 9+
- **MySQL**: MySQL 8.0 (local install or Docker container)

---

## Environment Configuration & Profiles

Never commit real `.env` files, signing keys, or credentials. Templates are provided in:
- Root: [`.env.example`](.env.example)
- Backend: [`backend/.env.example`](backend/.env.example)
- Frontend: [`frontend/.env.example`](frontend/.env.example)

### Spring Boot Profiles
| Profile | Database | Hibernate `ddl-auto` | Flyway | Swagger / H2 Console | Purpose |
|---|---|---|---|---|---|
| `dev` (default) | MySQL 8.0 | `validate` | Enabled (`baseline-on-migrate: false`) | Swagger ON / H2 OFF | Local development |
| `test` | H2 in-memory (`MODE=MySQL`) | `create-drop` | Disabled | Both OFF | Automated unit/MockMvc tests |
| `prod` | MySQL 8.0 (`useSSL=true&requireSSL=true`) | `validate` | Enabled (`baseline-on-migrate: false`) | Both OFF | Production (fail-fast guards active) |

### `.env` Loading Behavior (`spring-dotenv`)
The backend uses `me.paulschwarz:spring-dotenv`, which loads `.env` from the **process working directory**:
- Running from `backend/` (`cd backend && mvn spring-boot:run`) loads `backend/.env`.
- Running from repository root (`java -jar backend/target/railgo-backend-1.0.0.jar`) loads `./.env` (or uses explicit OS/container environment variables).
- IDE run configurations must either set the working directory to `backend/` or pass environment variables explicitly.

### Required Variables
1. Generate a strong Base64 JWT signing key (64 random bytes):
   - **Unix/macOS:** `openssl rand -base64 64`
   - **PowerShell:** `[Convert]::ToBase64String((1..64 | ForEach-Object { Get-Random -Maximum 256 }) -as [byte[]])` (or Python `secrets.token_bytes(64)`).
2. Configure `JWT_SECRET`, `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD` in your local ignored `backend/.env` (use a least-privilege MySQL user, never `root`).
3. Optional dev seeding (`APP_SEED_DEMO=true` in `dev` only): creates synthetic stations/trains/schedules idempotently. Demo accounts are created only if `APP_DEMO_ADMIN_EMAIL`/`APP_DEMO_ADMIN_PASSWORD` and `APP_DEMO_USER_EMAIL`/`APP_DEMO_USER_PASSWORD` are set in your local `.env`.

### Production Fail-Fast Guards
When `SPRING_PROFILES_ACTIVE=prod`, startup fails immediately if:
- `JWT_SECRET` is missing, shorter than 32 bytes, or matches a previously exposed key.
- `APP_SEED_DEMO=true`, `APP_PAYMENT_MODE=mock` (or blank), `spring.h2.console.enabled=true`, or Swagger/OpenAPI is enabled.
- `APP_CORS_ALLOWED_ORIGINS` is blank or contains `*`.
- `DB_USERNAME` is `root`.

---

## Database Setup & Flyway Migrations

- **Fresh MySQL database:** Start the backend with `SPRING_PROFILES_ACTIVE=dev`. Flyway automatically runs `V1__baseline_schema.sql` and Hibernate validates the schema (`ddl-auto: validate`).
- **Existing pre-Flyway database (already populated by Hibernate):**
  1. **Back up the database first** (`mysqldump`).
  2. Run a single explicit baseline startup (never leave `baseline-on-migrate=true` in config):
     ```bash
     cd backend
     mvn spring-boot:run -Dspring-boot.run.arguments="--spring.flyway.baseline-on-migrate=true --spring.flyway.baseline-version=1"
     ```
  3. Stop and restart normally (`mvn spring-boot:run`) with `baseline-on-migrate=false`.

---

## Quick Start

### 1. Backend
```bash
cd backend
cp .env.example .env   # Populate DB_* and generated JWT_SECRET
mvn spring-boot:run
```
- API Base: `http://localhost:8080/api`
- Swagger UI (`dev` profile only): `http://localhost:8080/swagger-ui.html`

### 2. Frontend
```bash
cd frontend
npm ci
npm run dev
```
- Frontend Dev Server: `http://localhost:5173` (proxies `/api` to `http://localhost:8080`)

---

## Testing & Verification

### Backend Tests
```bash
cd backend
mvn test
```
Runs unit and integration tests (`FareServiceTest`, `ConfigurationSecurityTest`, `PassengerIsolationSecurityTest`, `SecurityThreatAndApiContractTest`, `MySqlFlywayAndTransactionIntegrationTest`, `AdminFleetManagementTest`, `SegmentInventoryAndDateSearchTest`, `ReservationConcurrencyAndHoldsTest`, `PaymentAndCancellationLifecycleTest`, `ReservationQueueAndQuotaTest`, `PassengerLifecycleAndNotificationsTest`, `RailwayOperationsAndAnalyticsTest`) under the `test` profile (Testcontainers executes `MySqlFlywayAndTransactionIntegrationTest` against `mysql:8.0` when Docker is available).

### Frontend Tests, E2E & Build
```bash
cd frontend
npm ci
npm test           # Vitest + React Testing Library unit/component tests
npm run test:e2e   # Playwright Chromium browser smoke tests (requires live backend & dev server)
npm run build
```

### Secret Scanning
Run a secret scanner locally on working changes and repository history before committing:
```bash
# Example with Gitleaks (via Docker or local binary)
gitleaks detect --source . --verbose
```
Verify ignored env paths with:
```bash
git check-ignore -v .env backend/.env frontend/.env
```
