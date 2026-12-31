# ZSRetail-Back — Backend Guide

Spring Boot backend for ZS Retail. See `../../CLAUDE.md` for the project-wide map and
the development contract; this file covers backend specifics only.

## Stack

- Java 11 · Spring Boot 2.3.9 · two applications, each packaged as a **WAR** (deployed to Tomcat 9)
- Spring Security + JWT · JPA/Hibernate · SQL Server
- Maven, several projects under one parent `com.digithink:zsretail-parent` (the `pom.xml` of this folder), one
  version for all of them: the product version, currently 3.13.1 (release/3.13.0 keeps 3.13.0, release/3.12.0 keeps 3.12.0, release/3.11.0 keeps 3.11.0, release/3.10.0 keeps 3.10.0, release/3.9.1 keeps 3.9.1, release/3.9.0 keeps 3.9.0, release/3.8.0 keeps 3.8.0, release/3.7.0 keeps 3.7.0, release/3.6.0 keeps 3.6.0, release/3.5.0 keeps 3.5.0, release/3.4.0 keeps 3.4.0, release/3.3.0 keeps 3.3.0, release/3.2.0 keeps 3.2.0, release/3.1.2 keeps 3.1.2, release/3.1.1 keeps 3.1.1, release/3.1.0 keeps 3.1.0, release/2.3.0 keeps 2.3.0, release/2.2.2 keeps 2.2.x for hotfixes)
- springdoc-openapi UI for API docs
- Context path `/zsretail/api`, port `444`

## Maven projects (code cleanup step 6)

Each folder below is a project with its `pom.xml`; the parent lists them. What goes where and the rules between them:
`docs/projects.md`; the two WARs: `docs/deploy-note.md`.

| Folder | Artifact | Package root | Uses (of ours) |
|---|---|---|---|
| `erp-api` | `zsretail-erp-api` | `com.digithink.zsretail.erp.api` | nothing |
| `connectors` | `zsretail-connectors` (pom) | the list of the connector projects, the one dependency of the WARs | |
| `connectors/happyness` | `zsretail-connector-happyness` | `com.digithink.zsretail.connector.happyness` | erp-api |
| `connectors/emtop` | `zsretail-connector-emtop` | `com.digithink.zsretail.connector.emtop` | erp-api |
| `connectors/parafendri` | `zsretail-connector-parafendri` (3.1.2, step 0: settings + connection test; a store connector) | `com.digithink.zsretail.connector.parafendri` | erp-api |
| `connectors/zen` | `zsretail-connector-zen` (3.1.0, item variants; its own tests on the API samples) | `com.digithink.zsretail.connector.zen` | erp-api |
| `core` | `zsretail-core` | `com.digithink.zsretail.core` | erp-api |
| `store` | `zsretail-store` (WAR, main class `StoreApplication`) | `com.digithink.zsretail.store` | core; the connectors at runtime |
| `headoffice` | `zsretail-headoffice` (WAR, main class `HeadOfficeApplication`) | `com.digithink.zsretail.headoffice` | core; the connectors at runtime |
| `network-tests` | `zsretail-network-tests` (tests only) | tests | store, headoffice (their `classes` jars), the connectors |

A connector is taken at `runtime` scope: it is in the WAR, but a class of an application that names one does not compile.
A class of a project lives under the project's package root (`ProjectSortingGuardTest`).

## Layout

The sub-packages of before stay under each root: `core.model`, `core.service`, `core.controller`, `store.service`,
`store.holink` (the store's link to its head office), `headoffice.service`, ...

```
core/src/main/java/com/digithink/zsretail/core/
  config/  security/  model/ (+ enumeration/)  repository/  service/ (incl. ZZDataInitializer)  controller/
  dto/ (+ report/)  erp/ (jobs, engine, admin)  link/ (the store / head office messages, the /ho/** chain)
  exception/  utils/
store/src/main/java/com/digithink/zsretail/store/
  StoreApplication  controller/ service/ model/ repository/ dto/ (sales, sessions, payments, returns, invoices)
  holink/  analytics/  inventory/  erp/ (the sales exports to the ERP)
headoffice/src/main/java/com/digithink/zsretail/headoffice/
  HeadOfficeApplication  controller/ service/ model/ repository/ dto/ security/ enumeration/
```

`core/src/main/resources/` (in both WARs, inside the core jar)
- `application.properties`: the common keys of both applications
- `db/<product-version>/` — SQL migration scripts grouped by release (e.g. `db/1.11.0/`)
- `license/` — public key material for offline licensing (`public_key.pem`, gitignored, kept on the machine)
- `META-INF/spring.factories`: the configuration's post-processors

The two type files (configuration step C1, "what this installation is"; the database password from
`ZSRETAIL_DB_PASSWORD`): `store/src/main/resources/application-store.properties` and
`headoffice/src/main/resources/application-headoffice.properties`. The application is the type (step 6.5; it states `node.type` itself, step 8): an
installation names no type. An optional outside file per installation (usually where it runs; it may change owners),
named by `-Dzsretail.machine-file=<path>` or found as `${catalina.base}/conf/zsretail/<context name>.properties`;
without one the type file applies. Step 8: a `spring.profiles.active` or `node.type` line, an old connector line
(`erp.<name>.enabled`) or a key of an old connector block, from any source, stops the startup naming it
(`docs/deploy-note.md`, "Upgrade from 2.2.2 to 2.3.0"). Outside files of this repo:
`configs/` (model, dev machines, customer values). See `docs/deployment-modes.md`.

## Conventions

- **Generic CRUD first.** New entities extend `_BaseEntity` and reuse
  `_BaseRepository` / `_BaseService` / `_CrudController` (GET, GET /{id}, POST, PUT, DELETE; `_BaseController`, its parent, opens no
  address: a document extends that one, 3.12.0). Read `docs/generics.md` before hand-writing a controller.
- **Controllers are named `<Entity>API.java`**, not `*Controller`.
- **A new class goes to its project**: used by both applications, core; only by a store, store; only by a head office,
  headoffice; under that project's package root.
- **A new configuration key goes into the reference files.** Every key the code reads is in
  `docs/config/reference-store.properties` and/or `docs/config/reference-headoffice.properties` (what it does, its
  values, its default, who needs it); `ReferenceConfigFilesTest` (network-tests) fails until it is added, and fails on a
  key no code reads any more. Those two files are the models of a new installation's outside file.
- **DB changes ship as a numbered SQL script** under `core/src/main/resources/db/<next version>/`
  and are reflected in the matching module doc. Never edit a released script. A statement on a table of one
  application only is guarded (`IF OBJECT_ID(...)`): a store database has no head office table, and the reverse.
- **Role enforcement** is mostly in the frontend: the menu shows entries by CASL permission, and the route guard checks
  routes with `meta.resource`. The API has no `@PreAuthorize` and the JWT carries no authorities; only some endpoints check
  a permission themselves (`CurrentUserProvider.currentUserHasPermission`), `/user-account` and `PUT /company-info` among
  them since 3.1.2, the writes of `/app-roles` since 3.2.0 (`write:admin-roles`, `delete:admin-roles`; head office
  `read:admin-headoffice-roles`), every call of `/communication` since 3.3.0 (`read:admin-communication`,
  `write:admin-communication`, given to ADMIN where the store sends: `COMMUNICATION_ADMIN_PERMISSIONS`), the Data import's
  preview and import since 3.7.0 (`read:admin-data-import`, `write:admin-data-import`; head office
  `read:admin-headoffice-data-import` for both), the discounts per item of a head office since 3.12.0
  (`write:admin-item-discounts`, with `itemdiscount.enabled`), the writes of `/general-setup` since 3.12.0
  (`read:admin-general-setup`; head office `read:admin-headoffice-general-setup`), "set as default" of a customer
  (`write:admin-customers`) and of a location (`read:admin-locations`) since 3.12.0, the payment methods of a head office since 3.12.0
  (`write:admin-payment-methods`, with `paymentmethod.enabled`; without it no such API there) and its settings of the stores
  (`read:` and `write:admin-headoffice-store-settings`, with `storesettings.enabled`, the same), its company information of the stores
  (`read:` and `write:admin-headoffice-store-company-info`, with `companyinfo.enabled`, the same, 3.13.0), its sellers of the stores
  (`read:` and `write:admin-headoffice-sellers`, with `seller.enabled` there, the same), and since 3.13.0 their users and roles
  (`read:` and `write:admin-headoffice-store-users`, with `user.enabled`, the same; `docs/modules/store-users.md`). **Since
  3.12.0 every address that is not a read has its line in `core/src/main/resources/api-rights.txt`** (its right, OPEN and why, or CLOSED;
  `ApiRightsListTest` fails without it), read by `ApiRightsGuard`: `apirights.mode=LOG` (default) only writes in the log, REFUSE answers 403
  (`docs/modules/api-rights.md`). While it is LOG, a new endpoint that changes something sensitive also checks its permission itself, and
  its key joins `ZZDataInitializer.API_CHECKED_ADMIN_PERMISSIONS` (or a set given to ADMIN where the page exists).
- **Money and VAT**: totals are computed VAT-inclusive first, then reduced backwards to
  the excluding-VAT amounts. See `docs/modules/discounts.md`.
- New public endpoints must be added to `SecurityConfig` `permitAll()` explicitly, with their verb when only the reading is public.
- **Sign-in** (3.12.0, `docs/modules/sign-in.md`): a new database has `admin` alone, who chooses a password first (`FactoryPasswords`); the key is the installation's own (`SignInKey`), `JwtTokens` makes and checks every token,
  each request reads whether the user is active and their password unchanged; `signin.hours`. No secret in the source.

## Tests (code cleanup step 6.7)

Each project tests its own classes in its `src/test/java`, with what it sees: core's tests need only core, a store test
only core and the store, a head office test only core and the head office. `network-tests` holds what needs both
applications or a connector with core: the store / head office round trips, the configuration and installation proofs
(`ConfigurationKeysProofTest`, `InstallationBeansProofTest`, their records in `network-tests/src/test/resources/config/`),
the guards over every project (`ProjectSortingGuardTest`, `ConnectorNamesGuardTest`, `ConnectorDependenciesGuardTest`,
`AspectPointcutsGuardTest`, `ClassNamesInStringsGuardTest`, `OldKeysGuardTest`, `BeanConstructorsGuardTest`), the connector tests (they read the deploy files through
`Installations`, which needs both type files). Test helpers: `core.support` (`Repo`, `InMemoryLoyalty`, `InMemoryItems`, `InMemoryStock`, `TestModes`...),
`store.support`, `headoffice.support` (each project publishes its helpers as a test-jar), `support` in network-tests
(`Installations`, `Starts`, `ClassRenames`).

## Commands

Always from this folder (the parent): Maven builds the projects in dependency order.

```bash
mvn -q -DskipTests compile        # fast syntax/compile check
mvn -q -DskipTests package        # build the two WARs: store/target/zsretail-store-<v>.war, headoffice/target/zsretail-headoffice-<v>.war
mvn clean test --fail-at-end     # every project in one go; reports in <project>/target/surefire-reports
mvn test -pl store -am            # one project (here store) with what it depends on (core's tests run too)
mvn test -Dtest=SomeTest -Dsurefire.failIfNoSpecifiedTests=false   # one test class (the other projects have none)
```

A failed test fails the build (code cleanup step 8: no `testFailureIgnore` any more). `--fail-at-end` lets every project
run its tests before the build fails, except a project that depends on one whose tests failed: Maven skips it
(`SKIPPED` in the summary), so after a failure in core the applications' tests run only once core is fixed. Offline build
(no network): add `-o`. The full command of this machine is in `../../CLAUDE.md`.

## Never commit

`private_key.pem` / `*.pem` (licensing), `/uploads/`, `target/` (of every project).
`LicenseGenerator/` is developer-side tooling — read `docs/modules/licensing.md` before
touching it.

## Documentation

All ZS Retail documentation lives in `docs/` in this repo — index in `docs/README.md` (and `../../CLAUDE.md`); what past
steps did is in `docs/history/`.
Keep the relevant `docs/modules/*.md` updated in the same commit as the code change.

**CHANGELOG.md** (root of this repo): every commit that changes behaviour, a DB script or a config key adds its line
under the version of its branch (Features / Enhancements / Fixes / DB script / Config). When a version is closed, its
`APP_RELEASE_NOTES` in `db/<version>/update.sql` are written from it.
