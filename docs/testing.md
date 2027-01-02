# Testing Guide

The backend is tested with JUnit, Spring Boot test support and H2, the frontend with Karma and Jasmine, and the
browser flows with Playwright. CI runs them as described in the [Deployment Guide](./deployment.md).

## Running Tests

From the repository root:

```bash
mask test               # both applications, with coverage
mask test-indezy-server # ./mvnw verify
mask test-indezy-web    # npm run test:ci
```

Coverage reports: `indezy-server/target/site/jacoco/index.html` and `indezy-web/coverage/index.html`.

The server's tests run in the `Europe/Paris` time zone (surefire's `argLine`), the zone the application dates invoices,
reports and reminders in, so a test's "today" is the server's at any hour.

In `indezy-server` (`mvnw.cmd` on Windows):

```bash
./mvnw verify                                   # Checkstyle, tests, JaCoCo's 80 percent check, SpotBugs
./mvnw test -Dtest=ProjectServiceTest           # one class
./mvnw test -Dtest=ProjectServiceTest#create_WithValidData_ShouldCreateProject
./mvnw checkstyle:check                         # Checkstyle findings, without compiling
./mvnw compile spotbugs:check                   # SpotBugs findings, without the tests
```

Checkstyle runs in Maven's `validate` phase and fails the build on any warning, so `test`, `package` and
`spring-boot:run` stop on one too. SpotBugs runs in `verify` and fails on any finding; `spotbugs-exclude.xml` leaves
out only the MapStruct-generated `*MapperImpl` classes.

In `indezy-web`:

```bash
npm test                                        # Karma in watch mode
npm run test:ci                                 # once, in headless Chrome
npm run test:ci -- --include=src/app/services/offer/offer.service.spec.ts
npm run test:e2e                                # Playwright
npm run test:e2e -- e2e/offers.spec.ts
npm run test:node                               # browser extension and build scripts, with Node's test runner
npm run lint
```

## Where Tests Live

- Backend tests are under `indezy-server/src/test/java`, in the package of the class they test, named `<Class>Test`.
  Tests that go through HTTP, security and the database are `*IntegrationTest` classes, most in the `integration`
  package. Spring tests run on H2 with the `test` profile (`application-test.properties`), which turns the offer
  collection and geocoding off and sets `indezy.security.permit-all=true`; tests of access rules set it back to
  `false`.
- Tests of what one account may see of another extend `TwoAccountsIntegrationTest`: two real accounts registered
  through the API, calling it with their tokens.
- The job board readers read hand-written samples of each site's pages under `src/test/resources/offers/` through
  `FakeFetcher`.
- Frontend specs sit beside the code they test as `*.spec.ts`; `api-services.spec.ts` checks each HTTP call of the
  simple API services in one table.

A few suites enforce a rule for all new code:

- `WorkspaceIsolationIntegrationTest`: one account never reads or changes another's records. Add a case for a new
  workspace-owned resource.
- `SensitiveToStringTest`: no class of the `dto` and `model` packages — nor records / Lombok `@Value` classes in `admin`, `ai`, `config`, `controller`, `exception`, `mail`, `mapper`, `media`, `pdf`, `push`, `realtime`, `scraping`, `security`, `service`, `simulator`, `tax`, `util`, and `validation` — prints a password, token, two-factor secret or
  code, backup code, API key, Web Push key (`p256dh`/`auth`), or contact/financial/identity field (`*Email`, `*Phone`, `*Iban`, `*Bic`, `*Siret`, `*Siren`, `*VatNumber`, `*RecipientName`, `*ConsultantName`, `*AuthorName`, `*FreelancerName`, `*ContactName(s)`, `*ClientName`, `*CompanyName`, `*LegalName`, `*PartnerName`, `*ValidatorName(s)`, `*Employer`, `*Handle`, `*PostalCode`; see
  [Development](./development.md#adding-backend-features)).
- `OpenApiDocumentationIntegrationTest`: every operation has a summary, its success status and its error answers, and
  every example under `src/main/resources/openapi/examples/` fits its schema.
- `EnumCheckConstraintsTest` and `ColumnLengthsTest`: a new enum value or a longer column reaches a schema created
  before it.
- `RetiredOfferSitesTest`: a job board removed from `OfferSite` leaves no row in a site column, nor anything referring
  to its offers.
- `app.routes.spec.ts`: every page loads lazily (a redirect, or a route whose guard always leads elsewhere, such as
  `/network/saved`, loads none).
- `i18n.spec.ts`: `en.json` and `fr.json` have the same keys and no empty value.
- `coverage-sources.spec.ts`: imports every source file listed in `src/app/coverage-sources.ts`, so the coverage report
  counts files no spec imports. Run `npm run coverage-sources` after adding or removing a file; `npm run lint` fails
  while the list is out of date.

## Coverage

`./mvnw verify` fails when JaCoCo's instruction or branch coverage falls under 80 percent. CI runs the same suites in
two parallel jobs, `02-test: [server]` with that check reporting only (`-Djacoco.haltOnFailure=false`) and
`02-test: [web]`; then `02-coverage` checks the combined backend and frontend line coverage against 80 percent and
reports a miss as a failed JUnit result, without blocking delivery.

The server tests run in one JVM locally. CI forks one JVM per two CPUs of its job (`-Dtest.forkCount`, four at most),
each taking whole test classes in turn; the forks share no state: each has its own in-memory H2 databases and Spring
contexts, the fake servers listen on free ports, and the JaCoCo agents append to the one `target/jacoco.exec` the report
reads. To run them as CI does: `./mvnw verify -Dtest.forkCount=4 -Dtest.jvmArgs=-XX:MaxRAMPercentage=15`.

## Playwright E2E

The specs are in `indezy-web/e2e`, one per feature. The configuration starts the Angular development server (or reuses
the one running), waits up to 10 seconds per assertion, and keeps the HTML report and the traces of failed tests.

No spec needs the backend: each intercepts the API with `page.route`. `e2e/helpers/workspace.ts` stores a browser-only
session (`mockWorkspaceSession`), `e2e/helpers/workspace-data.ts` answers every call with a small workspace (calls it
does not list answer an empty list), and `e2e/helpers/offer-feed.ts` serves the offer feed. Most specs run on a desktop
and on a phone, many in both languages; several audit the page or dialog they open with `@axe-core/playwright`.
`accessibility.spec.ts` runs the WCAG 2.1 and 2.2 A and AA rules on every main page, in the light theme on a desktop and the
dark theme on a phone, and expects no violation; every other audit runs the same rules (2.2 adds the 24-pixel minimum
target size, 2.5.8), and the public pages are audited in the dark theme too.

## Reader Canaries

The readers are tested on hand-written samples of each site's pages, which a site redesign does not change, so the
feed could quietly empty. `ReaderCanaryTest` reads every site the feed reads, live, through its reader and the
collection's polite client, up to the first page holding a freelance offer (five pages at most), and fails naming each
site whose freelance offers no longer yield a title, a link and a date (only title and link for the sites that date no
offer), or that answers with an error. The pages read from a failing site are written to
`indezy-server/target/reader-canary/<SITE>/` to update the test samples.

The test carries the JUnit tag `canary`, which `mvn test` and `mvn verify` leave out (`test.excludedGroups` in
`pom.xml`). Run it locally with:

```bash
cd indezy-server
./mvnw test -Dgroups=canary -Dtest.excludedGroups=none
```

CI runs it in `04-reader-canary`, only in a pipeline whose `READER_CANARY` variable is `true`, started by a schedule or
by hand from the GitLab interface; every other job skips such a pipeline, so it never builds, releases or deploys. Its
JUnit report and samples are kept 30 days. To set the weekly run up, create a pipeline schedule on `main` (CI/CD →
Schedules, for instance `0 6 * * 1` in `Europe/Paris`) with the variable `READER_CANARY` set to `true`.

## Scheduled E2E Runs

On a push or merge request the Playwright suite (`01-e2e`) waits to be started by hand. A pipeline whose
`PLAYWRIGHT_SCHEDULE` variable is `true`, started by a schedule or by hand, builds and tests, and runs the
suite beside them (it serves the sources, so it waits for none of them) and fails when it fails; packaging, the quality and security reports, the release and the deploy skip such a
pipeline. To run it every night, create a pipeline schedule on `main` (CI/CD → Schedules, for instance `30 2 * * *` in
`Europe/Paris`) with the variable `PLAYWRIGHT_SCHEDULE` set to `true`. Its report is kept 7 days, as on any pipeline.

## Search Load Test

`OfferSearchLoadTest` checks the offer feed stays fast with a production-sized catalogue. It collects 50,000 offers into
PostgreSQL through the real `OfferNormalizer` and `OfferStore` (`LoadTestOffers` writes the same ones on every run),
computes the rate medians, and creates a workspace with a profile and offers it saved, hid, read and noted. It times
the feed's common searches and side requests alone, then sends them 20 at a time over HTTP, 400 searches in all,
writes the timings to `indezy-server/target/load-test/report.md`, and fails when a request is not answered, when a search
alone takes 300 ms or more (its median), or when the 95th percentile of the searches under load reaches one second
(the target set on 2026-11-20 for real use, to revisit with real traffic). The last full run, on 2026-12-03 with Spring Boot 4.2 (PostgreSQL 16, four
cores): every search alone under 300 ms (Best match 171 ms), the 95th percentile under the one-second target (680 ms), the slowest
search 785 ms; on 2026-12-02 with 4.1.3, 813 ms and 1.2 s; on 2026-11-29, 764 ms and 1.0 s; on 2026-11-25 the 95th percentile was 927 to 1,036 ms over three runs.

The test carries the JUnit tag `load`, which `mvn test` and `mvn verify` leave out. It needs a disposable PostgreSQL;
the offers are kept there for the next run, so only the first run collects them (about three minutes on two cores).
`-Dindezy.load.rounds=2` sends 40 searches instead of 400. Locally, on the loopback interface only:

```bash
docker run -d --name indezy-load-pg -p 127.0.0.1:55432:5432 --cpus=2 --memory=1g \
  -e POSTGRES_USER=indezy -e POSTGRES_PASSWORD=indezy -e POSTGRES_DB=indezy_load postgres:18.7-alpine3.24
cd indezy-server
./mvnw test -Dtest=OfferSearchLoadTest -Dgroups=load -Dtest.excludedGroups=none -Djacoco.skip=true
docker rm -f indezy-load-pg
```

`INDEZY_LOAD_DATABASE_URL`, `INDEZY_LOAD_DATABASE_USER` and `INDEZY_LOAD_DATABASE_PASSWORD` point it at another
database. Never point it at a database holding real data: it adds its offers and accounts there. The test's
connections take the planner settings the database setup hook gives the application's role (`jit = off`,
`random_page_cost = 1.1`, `plan_cache_mode = force_custom_plan`, see [Architecture](./architecture.md#offer-search-at-scale)).

## PostgreSQL Specifics

`PostgresSpecificsTest` checks what only PostgreSQL runs, the tests' H2 standing in otherwise: a network event goes out
as a `NOTIFY` and comes back through `NetworkEventRelay`'s own listening connection (as it does between replicas), and
`OfferSearchIndex` built the offers' trigram index and the index of those whose mentions are still to record, and set their row size target (`toast_tuple_target = 256`), and that
`EnumCheckConstraints` and `ColumnLengths` let every enum value (each job board) and every declared length into the schema. It
carries the JUnit tag `postgres`, left out like `load`, and uses the same disposable database and variables as the load
test:

```bash
cd indezy-server
./mvnw test -Dtest=PostgresSpecificsTest -Dgroups=postgres -Dtest.excludedGroups=none -Djacoco.skip=true
```

The last run, on 2026-12-02 (PostgreSQL 16, the 50,000 offers of the load database): passed, the mentions' index built at startup in 53 ms.

## Factur-X Validation

`FacturXStyleTest` renders an issued invoice in every font and layout, with a logo, the page zones (`{{page}}`,
`{{pages}}`, `{{logo}}`) and styled, reordered body blocks, and checks the PDF/A-3B identification, the embedded fonts
and the `factur-x.xml` written from the invoice's data. The Mustang validator (PDF/A and EN 16931 rules) is not part of
the build; to run it on those files, keep them and validate each with the Mustang command-line tool:

```bash
cd indezy-server
./mvnw -q test -Dtest=FacturXStyleTest -DargLine="-Dindezy.facturx.samples=/tmp/facturx" -Dcheckstyle.skip -Dspotbugs.skip -Djacoco.skip
for f in /tmp/facturx/*.pdf; do java -jar Mustang-CLI.jar --no-notices --action validate --source "$f" | grep '<summary'; done
```

Every summary must read `status="valid"` (the last run, on 2026-11-23: the nine font and layout combinations valid).

## Troubleshooting

- **Karma cannot find Chrome**: it launches the browser `CHROME_BIN` names. Install Chromium with
  `npx playwright install chromium` in `indezy-web`, then
  `export CHROME_BIN="$(node -e "console.log(require('playwright-core').chromium.executablePath())")"`.
- **A backend test passes alone but fails in the suite**: look for database state another test left; set it up and
  clean it in the test, or roll it back with `@Transactional`.
- **A frontend HTTP spec fails with an unexpected request**: check the service builds its URL from
  `environment.apiUrl` and that the spec flushes every request and calls `httpMock.verify()`.
