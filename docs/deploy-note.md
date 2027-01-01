# Deploy note: two applications, two WARs

**Since code cleanup steps 6.5 (head office) and 6.6 (store)** the store and the head office are two applications, each
its WAR. The application is the installation type: a store runs the store WAR, a head office the head office WAR. Each WAR is deployed **alone in its
Tomcat, under the context name `zsretailws`**, as the single WAR was.

**Version 2.3.0** (Zein, 2026-10-11) is the first release of the two applications: `zsretail-store-2.3.0.war` and
`zsretail-headoffice-2.3.0.war`, database script `db/2.3.0/update.sql`. `release/2.2.2` keeps the numbers 2.2.x for the
hotfixes of the single WAR.

| Application | Main class | Built as | Delivered as |
|---|---|---|---|
| store | `StoreApplication` (was `POSMainApp`) | `store/target/zsretail-store-<version>.war` (since step 6.6; `app/target/zsretailws.war` in step 6.5) | `store/zsretailws.war` |
| head office | `HeadOfficeApplication` | `headoffice/target/zsretail-headoffice-<version>.war` | `headoffice/zsretailws.war` |

## Release

`mvn -DskipTests clean package` at the root builds both. The delivery puts each WAR **in its own folder, named by its
application, under the deploy name `zsretailws.war`**: `store/zsretailws.war` and `headoffice/zsretailws.war`. Never two
`zsretailws.war` side by side in one folder: the name says where it is deployed, the folder which application it is.
On this PC `devenv\build.ps1` does the same for the dev instances (`C:\zsretail-dev\artifacts\store\` and
`artifacts\headoffice\`, `zsretailws-<time>-<commit>.war`).

## Installation

- **A store**: `store/zsretailws.war` into its Tomcat's `webapps\`; its outside file stays
  `<Tomcat>\conf\zsretail\zsretailws.properties`.
- **A head office**: `headoffice/zsretailws.war` into its own Tomcat's `webapps\`; the same outside file convention.
- A store and a head office cannot share a Tomcat (both are `zsretailws`); each has its own, as on every site today.
- **The outside file of a new installation**: copied from `docs/config/reference-store.properties` or
  `docs/config/reference-headoffice.properties` (3.6.0: every key of that type, mandatory ones active, optional ones
  commented with their default; they replaced `configs/machine-model.properties`).
- **The outside file names no type** (code cleanup step 8): the application is the type, and a `spring.profiles.active`
  or `node.type` line stops the start (below, "Upgrade from 2.2.2 to 2.3.0"). With the old lines changed, every key resolves as
  before (`ConfigurationKeysProofTest`).
- **The Windows time zone of every server and POS is Tunis** (3.12.0): "today", the day a discount per item starts or ends, is the day of
  the machine. On each one:

  ```
  tzutil /g
  ```

  It must answer `W. Central Africa Standard Time` (UTC+01:00 all year). Otherwise `tzutil /s "W. Central Africa Standard Time"` as an
  administrator, then restart the application. "Romance Standard Time" (Paris) shows the right time in winter and is one hour ahead in
  summer: a discount would start and end one hour early.
- **Stores, 3.12.0: the back end and the front together, the store closed**, then **every POS page reloaded (F5)** before the first sale:
  - *Store closed, no customer at a POS*: **a reload empties the cart in progress** (written in the event log, "Panier perdu au
    rechargement"): scan again. A held ticket is kept, only the changes made since it was opened are lost.
  - *Both installed before the store opens again*: a page of 3.11.0 on the 3.12.0 back end cannot save a ticket (below), and the 3.12.0
    page on a 3.11.0 back end may show wrong prices (it reads them from the 3.12.0 calculation).
  - *Why every page is reloaded*: a page of 3.11.0 left open does not say which lines have a manual discount and does not show every
    "buy A, get B" on the payment page. **The customer may pay more on such a page**: a code typed or removed at the payment loses the
    "buy A, get B" (200 paid instead of 150). The back end therefore refuses its sales, holds, updates, split bills and exchanges
    (409 `POS_PAGE_OLD`): "Rechargez la page (F5), puis scannez à nouveau.", in the three languages (short: such a page shows it 3 seconds), nothing saved.
  - **F5 always brings the new page**: Tomcat answers a reload with the files just copied, without a restart (checked on Tomcat 9.0.43 with
    the `web.xml` we deliver). **Closing the window and opening it from the desktop icon may not**, the first time: Tomcat says no
    duration for `index.html` and the browser may show its own copy for some days. A page of 3.11.0 does not reload itself: press F5
    on each POS (right-click, "Actualiser", without a keyboard), then one sale on each.
- **Everybody signs in again once after the update to 3.12.0** (`modules/sign-in.md`), store and head office: each installation makes its own key at its
  first start; nothing to write. *Before the update*: finish the tickets or put them on hold, close or count the sessions as usual. *A POS page left
  open during the update*: its next action brings the login page; a held ticket is safe, and after the sign-in the page of 3.11.0 still has to be reloaded
  (above), which empties a cart that was not on hold. From 3.12.0 on, the login page says why and keeps the ticket in progress for the same user.
- **`signin.hours`** (optional, 10): the hours without activity after which a user signs in again. Not needed in an outside file.
- **The passwords given at the installation** (3.12.0, `modules/sign-in.md`): a new installation has the user `admin` alone, who chooses a
  password at the first sign-in, then creates the others. *An existing one*: `admin` and `responsible` still on such a password are asked for a new
  one at their next sign-in: **tell the customer before the update, and have them keep it safe**; `cashier` goes on, with a warning on the Users
  page. Never `signin.factory-passwords=true` at a customer's. *admin's password forgotten*: `signin.reset-admin=<the day>` in the outside
  file, restart, sign in with the installation's password, choose a new one, remove the line.
- **`apirights.mode`** (optional, LOG): the log names, once a day, who changed something without the right of its page (`Rights of the API`); nothing
  is refused. Not needed in an outside file. REFUSE only after the logs were read (`modules/api-rights.md`).
- **The page number (from 3.12.0): when to raise it.** The POS page has a number of its own, apart from the version: `PAGE_NUMBER` in the
  front (`src/libs/page-number.js`), `PosPageNumber.MINIMUM` in the back end, both at 1. The page says its number with each sale, hold,
  update, split bill and exchange; without a number or below the minimum it is refused, equal or higher it passes. The versions are not
  compared.
  - **Raise both by hand, to the same number, only when an older page would give wrong prices or save wrong data.** That delivery is then
    installed as 3.12.0: front and back end together, store closed, POS pages reloaded. The back end's changelog says it under "Before
    deployment".
  - **A normal correction, of the front alone or of the back end alone, changes neither number and blocks nobody.** Do not raise "to be
    safe": a minimum raised without its front stops the sales of the store.
  - The front's `node tools/page-number-check.mjs` refuses a page number below the minimum: run it before a delivery.
  - *The page that reloads itself*: a page below the minimum (the browser's old copy opened by the desktop icon) reloads once, at the very
    start of the page, before anything is on the screen: no cart, payment or hold can be in progress. Never once the page is open: it is
    then refused as above, and the cashier presses F5. Never while the tab keeps a cashier's ticket (a visit "Gestion"). Never twice for
    one minimum in one window: if the page is still too old (the front not copied), it opens and its sales are refused.
  - A script that saves tickets says the number too, and is raised with it: `devenv/api.ps1` reads it in the sources;
    `D:\ZS Retail\Docs\presentation\tools\seed-demo.mjs` has its own line (`POS_PAGE`).
- **After a change of the fiscal stamp** (on or off, or its amount, in General setup): nothing to do since 3.12.0. The POS reads it again when
  a ticket starts or is taken back: an open ticket keeps the amount shown to the customer, the new one counts from the next ticket.
- **Head office, after the update to 3.12.0**: a user already signed in must sign out and in again to see "Importer des remises (Excel)".
- **Upgrade of an existing installation**: change its outside file (below), then deploy the WAR of its type (a store:
  the store WAR; a head office: the head office WAR), after the database scripts of the version as before.

## Upgrade from 2.2.2 to 2.3.0: the outside file

Since code cleanup step 8 (decision of 2026-10-11) the old configuration lines are no longer read: a start that finds
one, in the outside file or anywhere else (a `-D`, an environment variable, the Tomcat options), stops, and its message
names each old line, where it is and what to write instead. Nothing else behaves differently. **Keep a copy of the 2.2.2
outside file** (a rollback needs it, below), then change the outside file
(`<Tomcat>\conf\zsretail\zsretailws.properties`) **before** deploying the new WAR:

| 2.2.2 line | Now |
|---|---|
| `spring.profiles.active=store` or `=headoffice` (or any value) | removed: the application is the type |
| `node.type=STORE` or `=HEAD_OFFICE` | removed |
| `erp.dynamicsnav.enabled=true` | `erp.connector=emtop` |
| `erp.navpospages.enabled=true` | `erp.connector=happyness` |
| `erp.dynamicsnav.enabled=false`, `erp.navpospages.enabled=false` | removed (no `erp.connector` line, or `erp.connector=none`: no connector) |
| `erp.dynamicsnav.<key>` | `erp.emtop.<key>`, same value |
| `erp.navpospages.<key>` | `erp.happyness.<key>`, same value |
| `erp.navpospages.location-code`, `.invoices.years`, `.invoices.start-number`, `.deactivate-guard-percent` (or under `erp.happyness.`) | removed: nothing reads them |
| `franchise.admin`, `franchise.customer`, `franchise.customer.allow-local-items`, `franchise.api-key`, `franchise.remote.url`, `franchise.sync.sales.cron` (any value) | removed: the franchise profiles are gone |

`erp.sync.enabled` and `erp.sync.scheduler.delay` are not old lines: they stay as they are. The values do not change;
below, `...` stands for the line's value as it is.

**An EMTOP store** (Dynamics NAV, e.g. `configs/customers/erp-prod.properties`):

```properties
# remove
spring.profiles.active=store
node.type=STORE
erp.dynamicsnav.enabled=true
erp.dynamicsnav.base-url=...
erp.dynamicsnav.company=...
erp.dynamicsnav.domain=...
erp.dynamicsnav.username=...
erp.dynamicsnav.password=...
# write
erp.connector=emtop
erp.emtop.base-url=...
erp.emtop.company=...
erp.emtop.domain=...
erp.emtop.username=...
erp.emtop.password=...
```

**A Happyness head office** (its catalogue from the ERP's POS pages; its 2.3 form: `configs/customers/happyness-headoffice.properties`):

```properties
# remove
spring.profiles.active=headoffice
erp.navpospages.enabled=true
erp.navpospages.base-url=...
erp.navpospages.company=...
erp.navpospages.domain=...
erp.navpospages.username=...
erp.navpospages.password=...
erp.navpospages.location-code=...
erp.navpospages.default-vat=...
erp.navpospages.price-includes-vat=...
erp.navpospages.invoices.years=...
erp.navpospages.invoices.seller-name=...
# write
erp.connector=happyness
erp.happyness.base-url=...
erp.happyness.company=...
erp.happyness.domain=...
erp.happyness.username=...
erp.happyness.password=...
erp.happyness.default-vat=...
erp.happyness.price-includes-vat=...
erp.happyness.invoices.seller-name=...
```

`location-code` and `invoices.years` have not been read since 2.2 (the head office's points de stock and the General
Setup "Read ERP invoices after number" replaced them): they are under "remove" only, never renamed. They are dead
keys: under either name, `invoices.start-number` and `deactivate-guard-percent` too, they stop the start ("remove the
line"). Any other `erp.navpospages.*` line of the file (pages, packet size, timeouts, invoices) is renamed the same way.

**A Happyness store** (a store of the network, no ERP; its 2.3 form was `configs/happyness-from-scratch/store-1.properties`, removed in 3.7.0, in git's history):

```properties
# remove
spring.profiles.active=store
node.type=STORE
erp.dynamicsnav.enabled=false
```

Outside the file: remove a `-Dspring.profiles.active` (or any old line) from `CATALINA_OPTS` or the Tomcat service's Java
options, and a `SPRING_PROFILES_ACTIVE` environment variable, if the server has one. Then start: a line left over stops
the start, and the message names every old line of that start at once (`OutsideFileUpgradeTest` holds the message of
each of the three files above).

## Upgrade from 2.2.2 to 2.3.0: the catalogue state table

On a head office whose catalogue comes from the ERP (Happyness), the state table of the catalogue engine is renamed
`navpospages_state` to `erp_catalogue_state`, its primary key `pk_navpospages_state` to `pk_erp_catalogue_state`, every
row kept (the barcode cursor, the last item run, the items waiting for their barcodes). The application does it at its
first start (`JdbcCatalogueState`, one INFO line `... state table navpospages_state renamed erp_catalogue_state with its
primary key, <n> rows kept`); `core/src/main/resources/db/2.3.0/update.sql` does the same first, guarded so that it
runs once. When both tables exist the start is refused, naming both, and the script ends with an error without writing
APP_VERSION: keep the one with the head office's `barcodes.cursor` row, drop the other. A store, and a head office without that connector, have no such table: nothing happens there.

## Upgrade from 2.3.0 to 3.1.0: close the open tickets first

**Before deploying 3.1.0 on a store, pay or cancel every pending ticket and every table ticket** (decision of
2026-10-12). From 3.1.0 a free piece of a "buy N get M" promotion is free only when it is scanned, and a cart line holds
all its pieces, the free ones included (`docs/modules/promotion.md`, "Free pieces only when scanned"). A ticket left open
across the upgrade comes back in the new till with the lines of before: its lines hold the paid pieces only, and a
cross-product free item comes back as a separate line at 100%, not as a free piece of its item's line.

Then, as for every 3.1.0 store: run `core/src/main/resources/db/3.1.0/update.sql` (with sqlcmd `-f 65001`) and deploy
the WAR and the front together. A POS still running the front of before (cached) against 3.1.0 still adds the free
pieces on top, counted by the new rule from the pieces it sends (buy 2 get 1: 3 pieces scanned give 1 more, 2 give
none), and the stock stays right: the payment payload did not change (`quantity` = paid, `freeQuantity` = free). Reload
the till's page after the upgrade.

## Upgrade from 3.2.0 to 3.4.0: two scripts, in order

A database at 3.2.0 (a store or a head office) is brought to 3.4.0 by the two scripts, one after the other, each
followed by its version check, before the 3.4.0 WAR (`AppVersionGuard` refuses to start while `APP_VERSION` differs
from the WAR's version):

1. `core/src/main/resources/db/3.3.0/update.sql` (sqlcmd `-f 65001`; in SSMS open it as UTF-8). Then check:
   `SELECT version FROM APP_VERSION` gives `3.3.0`. Read the PRINT lines: "Warranties exist: add warranty.enabled=true
   to this store's file." and "Store orders exist: add storeorders.enabled=true to this store's file." name the lines
   to add to the store's outside file (both pages are off by default from 3.3.0).
2. `core/src/main/resources/db/3.4.0/update.sql`, the same way. Then check: `SELECT version FROM APP_VERSION` gives
   `3.4.0`.
3. Deploy the 3.4.0 WAR of the installation's type, and the 3.4.0 front.

Each script stops, changing nothing, when the database is not at the version before it (3.3.0's needs 3.2.0 or 3.3.0,
3.4.0's needs 3.3.0 or 3.4.0), and each may run again. An older database first runs the scripts of the versions in
between, in order. A **new installation** (an empty database) runs no script: its tables are created at the first
start, which also writes `APP_VERSION` (3.4.0). The Communication module (`communication.enabled`) and the event log
(`eventlog.enabled`, a store only) stay off unless the outside file says `true`.

## Upgrade from 3.4.0 to 3.5.0: the script before the WAR

A database at 3.4.0 (a store or a head office) runs `core/src/main/resources/db/3.5.0/update.sql` (sqlcmd `-f 65001`;
in SSMS open it as UTF-8), then `SELECT version FROM APP_VERSION` gives `3.5.0`; then the 3.5.0 WAR of the
installation's type and the 3.5.0 front. Run it before the first start of the 3.5.0 WAR: on the pass from 3.4.0 it
carries a store's ticket settings of before (Company Information's ticket fields, the two loyalty rows of General setup)
into its ticket templates, so the store prints the same tickets. It stops, changing nothing, while `APP_VERSION` is not
3.4.0 or 3.5.0, and may run again (the release notes only). A database at 3.2.0 runs db/3.3.0, db/3.4.0, then db/3.5.0,
each followed by its version check. A new installation runs no script. What the customer sees and the head office's
switch: `CHANGELOG.md`, 3.5.0, "Before deployment".

## Upgrade from 3.5.0 to 3.6.0: the script before the WAR, the head office before its stores

A database at 3.5.0 (a store or a head office) runs `core/src/main/resources/db/3.6.0/update.sql`, **the only script of
3.6.0** (sqlcmd `-I -f 65001`: the script makes filtered indexes, and a session without `QUOTED_IDENTIFIER` then can no
longer write those tables; in SSMS open it as UTF-8), then `SELECT version FROM APP_VERSION` gives `3.6.0`; then the
3.6.0 WAR of the installation's type and the 3.6.0 front, together. Run it **before the first start** of the 3.6.0 WAR
(`AppVersionGuard` refuses to start before): on the pass from 3.5.0 it gives every role of a store the two new till
rights, so nobody is asked a badge to remove a line or empty the cart. It prints what it did (the payment methods set
to give points, the members given their first conversion's date, the till rights, Réception transfert's objects on a
store, the ticket settings of 3.5.0 dropped). It stops, changing nothing, while `APP_VERSION` is not 3.5.0 or 3.6.0,
and may run again (it adds only what is missing and writes the release notes again; never a till right a store took
away). A database at 3.4.0 runs db/3.5.0, then db/3.6.0, each followed by its version check. A new installation runs
no script: the first start creates the tables, the objects no entity declares and `APP_VERSION`.

At a head office the script builds the history indexes (conventions step 5, H1: about 20 s at 3 million tickets): run
it with the head office stopped. A store whose cashiers pick the ticket's customer (EMTOP) adds
`pos.customer-selection.enabled=true` to its outside file before the start (the "Clients" button is off by default from
3.6.0). In a network, **the head office is upgraded to 3.6.0 before its stores**:

- a 3.6.0 store sends the convention card on its ticket and return copies (conventions step 6, U1). A 3.5.0 head
  office accepts the copy but drops the fields it does not know, and the store marks the copy as sent: that ticket
  reaches the head office without its card, and is sent again only if it changes later. Nothing backfills it, so the
  head office would never count that card's use in the network's limits;
- the reverse order is safe: a 3.6.0 head office accepts a 3.5.0 store's copies (the new columns stay empty) and
  answers a reserved promotion as removed to a store that does not report 3.6.0 (step 6, D4).

Then upgrade the stores. What changes for each installation: `CHANGELOG.md`, 3.6.0, "Before deployment".

## Upgrade from 3.6.0 to 3.7.0: the script, the head office first, everyone signs in again

A database at 3.6.0 (a store or a head office) runs `core/src/main/resources/db/3.7.0/update.sql`, the only script of
3.7.0, then the 3.7.0 WAR of the installation's type and the 3.7.0 front, together. **The head office before its
stores**: a 3.7.0 store sends each line's seller in its ticket and return copies, which a 3.6.0 head office ignores (the
names would be lost). The sellers stay off until `seller.enabled=true` is written in the store's outside file.

**Every user signs out and signs in again after the upgrade.** The screen reads a user's rights when they sign in and
keeps them until they sign out. The new rights of 3.7.0 (`read:admin-sellers`, `write:admin-sellers`,
`read:admin-report-sellers`, given to ADMIN at the first start with the module on) are not seen by a session opened
before: without a new sign-in, the Sellers menu (Utilisateurs › Vendeurs) and the report (Rapports › Vendeurs) stay
hidden, and their pages send back to the home page. The same after giving a role one of these rights later on. What
changes for each installation: `CHANGELOG.md`, 3.7.0, "Before deployment".

## Upgrade from 3.11.0 to 3.12.0: the steps in order

An older database first runs the scripts of the versions in between, in order (the delivery's `db/` has them from 3.4.0 on; the table of "Upgrade from 3.12.0 to 3.13.0" below), each followed by its version check. A new installation runs no script.

**Before the day**
1. Tell the customer: everybody signs in again once; `admin` and `responsible` may be asked to choose a password (they keep it safe);
   some prices change (below).
2. The outside files: **nothing to add for an ordinary customer**. `signin.factory-passwords` is in none of them. The lines that show a
   new function, only where it was decided (**3.14.0 shows the last four without a line**, see its section below):

   | Function | Headoffice | Each store that follows |
   |---|---|---|
   | Discounts per item | `itemdiscount.enabled=true` | nothing |
   | New promotion offers | `promotion.new-offers.enabled=true` where the promotions are managed | the same line on a store that manages its own promotions |
   | Payment methods | `paymentmethod.enabled=true` | `ownership.payment-methods=HEAD_OFFICE` |
   | Settings of the stores | `storesettings.enabled=true` | nothing |
   | Sellers | `seller.enabled=true` (**a headoffice file that already has it now shows the page**) | `ownership.sellers=HEAD_OFFICE` |

**The day: the headoffice first, then every store, the store closed**
3. Put the tickets in progress on hold, count or close the sessions as usual. A cart in progress is lost.
4. Stop the application, back up the database.
5. **The script before the WAR**: `db/3.12.0/update.sql` (sqlcmd `-I -f 65001 -b`; in SSMS open it as UTF-8), the same on a store and on a
   headoffice. It stops, changing nothing, while `APP_VERSION` is not 3.11.0 or 3.12.0; it may run again. Then
   `SELECT version FROM APP_VERSION` gives `3.12.0`. A database that already received an early 3.12.0 runs it again.
6. The 3.12.0 WAR of the installation's type and the 3.12.0 front, together, then start.
7. **Every POS page reloaded (F5)**, a sign-in, one sale on each POS. A page of 3.11.0 is refused ("Rechargez la page").
8. At the headoffice, sign out and in again to see the menus of a function just switched on.

The headoffice before its stores: a store of 3.11.0 works with a headoffice of 3.12.0, but receives neither the discounts per item nor the
new promotion offers. For ZEN's items it matters too: the section `zen-first-choice` corrects the descriptions on both sides, and a
headoffice sends its catalogue to its franchise stores.

**The prices that change with no setting touched** (tell the cashiers)

| What | Example | Before | From 3.12.0 | Detail |
|---|---|---|---|---|
| Two ticket promotions of one priority | 200, 10 % and 30 off | 180 | 170 | `modules/promotion.md`, "The best price between promotions" |
| Two promotions of one level and priority on an item | 100, 10 % and 30 off | 90 | 70 | the same |
| "2+1" and 10 %, one level and priority | 3 at 100 | 270 | 200 | the same |
| **Up**: a line with its own or the ERP's discount in an offer that comes before the promotion it had | 5 at 100, own 5 %, "4+1" on the item, 30 % on the famille | 350 | 400 | the same |
| A ticket promotion in % with the fiscal stamp | goods 100, stamp 1, 10 % | 90.900 | 91.000 | the stamp is no longer reduced, nor counted in the minimum amount |
| "Buy A, get B", several pieces of B with their own discount | 3 at 100, a member at -20 %, one free | 200 | 160 | below |
| **Up**: "buy A, get B", B on two lines | 1 A, B at 100 on two lines, one at -50 % | 100 | 150 | the offer was given twice |
| "N+M" against the member's or the convention's price | 149.800 + 119.900 + 54.900, members -30 % | 269.700 | 227.220 | below |
| One item on several lines | "2+1", lines of 2 and 1 at 100 | 300 | 200 | below |
| **Up**, the same | the same with an ERP discount of 40 % | 180 | 200 | below |
| The return of a ticket with a ticket discount of an amount | goods 200, stamp 1, 30 off | 170.149 | 170.000 | the stamp is no longer given back in part |

The first cases need two promotions in force at once with the same priority: a customer who runs one promotion at a time sees none of them.

## The licence of each machine (3.13.0)

A licence works on the one physical machine whose ID it has (`modules/licensing.md`): one per PC or server where ZS Retail is installed, not one per customer. A store and a headoffice on the
same machine have the same ID: the same file, uploaded in each.

**When a new one is needed**
- A new installation.
- **The update of an installation from any version before 3.13.0**: the ID is made another way, the licence in place is refused ("Ancien format"), even with years left.
  **With 3.13.1 it goes on until 2027-02-28**, or its own end when that comes first (read it: some end on 2027-01-01). Every machine needs its new licence before that day.
- Another PC, another motherboard, or another system disk on a PC whose Licence page says that the disk is used.
- Not for the updates after 3.13.0: the ID does not change any more.

**When to upload it**
- *An update*: just after the first start of 3.13.0, **the store still closed**. The new ID is shown by 3.13.0 only, so the licence cannot be made before: plan the update when who makes the
  licences can answer at once. Until the upload the POS does not sell and the stores' exchanges with a headoffice in this state wait (402 `no valid license`); nothing is lost.
- *A new installation*: the day it is installed, not the day it opens. On PCs installed from one disk image too: one ID and one licence each.

**How**: the administrator signs in, menu of the user > Licence > "Copier" beside "ID d'installation de cette machine", sends the ID. The file comes back
(`license-<company>-<start of the ID>.json`), upload it on the same page. Another message than "Valide" says why.

- *The page says that the hardware is not read yet*: wait a minute, open it again. If it stays, the log has the reason on the lines "Machine ID"; a licence already valid works meanwhile.
- *"Autre machine" on a PC that had its licence the day before*: Windows may have answered badly at its start. The application reads the hardware again every minute by
  itself: wait two minutes and press F5, no restart. If it stays, the hardware has changed (motherboard, BIOS, or the system disk where it is used): a new licence.
- *"Clé de vérification absente"*: the WAR was built without the licence's public key; the licence is not at fault. Install a WAR built on the PC of the deliveries
  (the build now refuses to make a WAR without the key).
- *"Ce PC ne donne ni UUID..."*: no licence can be made for that PC. Another PC, or the manufacturer's tool that writes the serials in its BIOS.
- *No ID at all, and a licence is needed now* (3.13.1, until 2027-02-28): the log has a line "Old machine ID" with 64 characters; send them, the licence is made with `--old`
  and uploaded on the same page, which goes on saying that the hardware is not read.
- *Before giving ZS Retail a virtual machine*: its host must give each copy its own UUID.

## Upgrade from 3.12.0 to 3.13.0: the steps in order

A new installation runs no script. No line to add in the outside file, no price that changes. **Every machine needs a new licence, and
everybody signs in again once.** One line shows a
new function, at a headoffice only, where it was decided: `companyinfo.enabled=true`, the company information of the stores
(ParaFendri's headoffice file has it; `modules/store-company-info.md`; nothing in the stores; set the values once every store is updated: an older one does not receive them).
What the version brings: `CHANGELOG.md`, 3.13.0, "What 3.13.0 brings, by topic".

**The headoffice first, then every store, the store closed**
1. In a store: put the tickets in progress on hold, count or close the sessions as usual. A cart in progress is lost.
2. Stop the application, then **back up the database**. No backup, no script.
3. **The script before the WAR**: `db/3.13.0/update.sql`, the same on a store and on a headoffice (in SSMS open it as UTF-8):
   ```
   sqlcmd -S <server> -U <login> -d <database> -I -f 65001 -b -i update.sql
   ```
   It ends with "3.13.0: APP_VERSION is 3.13.0." and `SELECT version FROM APP_VERSION` gives `3.13.0`. It stops, changing nothing, while
   `APP_VERSION` is not 3.12.0 or 3.13.0. It may run again. Without it the 3.13.0 WAR refuses to start.
4. The 3.13.0 WAR of the installation's type and the 3.13.0 front, together, then start.
5. **The new licence, now**: the application is stopped until it is uploaded ("The licence of each machine", below). Sign in as the administrator, copy the ID
   of the Licence page, have the licence made, upload it: the page says "Valide".
6. **F5 on every POS**, then a sign-in and one sale on each. Nothing refuses a page of 3.12.0 this time: it goes on selling with the screens
   of before, so nobody sees that a POS was forgotten.
7. At the headoffice, F5 too, then the page "Magasins": every store updated is seen again, with its version.

Why the headoffice first: a store of 3.13.0 sends the name of each line's promotion with its tickets. A headoffice of 3.12.0 does not keep it, and
the tickets received meanwhile show the promotion's code only. A store of 3.12.0 works with a headoffice of 3.13.0. Switch on
"Regrouper les variantes dans l'écran de caisse" from the headoffice only once the stores are updated: a store of 3.12.0 does not know this setting
and refuses it.

## Upgrade from 3.13.0 to 3.13.1 (the licences of before, the printed badges, two fields for Business Central)

Why and what: `CHANGELOG.md`, 3.13.1; `modules/licensing.md`, "The old format". In any order between the headoffice and its stores.

**At ZEN, install this build only after `promotionNo` and `conventionNo` are in the header of `salesOrders` and `salesReturnOrders`** of the Business Central the
stores send to (read its `$metadata`). The same holds for ParaFendri's production Business Central. Without the two fields it refuses each ticket that has a
promotion on the whole ticket or a convention, and the returns of such tickets: they stay in the store and are sent again at each run. EMTOP: nothing to check.
1. Stop the application, back up the database.
2. **The script before the WAR**: `db/3.13.1/update.sql`, the same command as above. It ends with "3.13.1: APP_VERSION is 3.13.1.".
3. The 3.13.1 WAR of the installation's type and the 3.13.1 front (two texts about the badges; the front of 3.13.0 works too). Start.
4. The Licence page: "Valide" with an end on 2027-02-28 at the latest for a licence of before; a licence of version 2 as it was.

**ParaFendri's B2C store** (a build of 3.13.1 later than the delivery of 2026-12-31): `erp.parafendri.b2c-payment-classes` takes the codes of its payment methods
Aramex and Glovo, as written in Moyens de paiement, comma separated.
- **Fill it only once Business Central has `partnerOrderNo` and `creditSale` in the header of `salesOrders` and in the payments of `posClosings`** (its `$metadata`).
  Without them it refuses each ticket paid by Aramex or Glovo, and the **whole closing** of a session that has one: they stay in the store and are sent again at each run.
- Fill it between two sessions, once the tickets and the closings of before are sent: else a closing marks payments whose tickets went without the two fields.
- "Send to the ERP" is on for the two payment methods (Moyens de paiement): off, their payments are not in the closing at all.
- After the start, read the codes in the line "ERP connector parafendri": a mistyped one is not an
  error, its tickets just go without the two fields.
- **Leave `ENABLE_PAYMENT_METHOD_CHANGE` off in this store** (Configuration générale, "Autoriser le changement du mode de paiement"; off by default): changed after
  the ticket went, the payment method is right in the closing only, the order in Business Central keeps the B2C mark and the number of before.

**An installation at 3.11.0 or 3.12.0 goes straight to 3.13.1**: the scripts of the table below in order, then only the 3.13.1 WAR and the 3.13.1 front. The steps of
"Upgrade from 3.12.0 to 3.13.0" above apply, but step 5: a licence of before still valid stays.

## Upgrade from 3.13.1 to 3.14.0 (in progress: the ERP jobs of the stores)

1. **The script before the WAR**: `db/3.14.0/update.sql`, on the headoffice and on each store. A database that received it before the version
   is closed runs it again (it may run again): the headoffice's tables of the ERP jobs came with a later step.
2. **On a new store database every ERP export is off, also for EMTOP and Happyness.** Before 3.14.0 the exports of the returns and of the
   sessions were on at the first start; now all the jobs are off. After each installation, and after a store's database is made again, turn on
   by hand the exports the customer uses (tickets, returns, sessions) and check their schedule: until then nothing reaches the ERP. A
   database that exists keeps its jobs as they are.
3. The ERP jobs of the stores, from the headoffice: hidden by default. `storejobs.enabled=true` in the headoffice's outside file shows them
   (ERP › "Tâches ERP des magasins"; who is signed in signs in again to have the right); nothing in the stores, which must be at 3.14.0. No customer's file has the line yet. Turning on an
   export from there sends every document waiting in the store: read the number before confirming (`modules/store-jobs.md`).
4. **Four functions are shown without a line in the outside file.** Nothing to add; read this before the update:

   | Function | Shown now at | The line that hides it |
   |---|---|---|
   | Payment methods of the stores | the headoffice | `paymentmethod.enabled=false` |
   | Settings of the stores | the headoffice | `storesettings.enabled=false` |
   | Sellers of the stores | the headoffice | `seller.enabled=false` |
   | New promotion offers | the headoffice and every store | `promotion.new-offers.enabled=false` |

   - **Removing a line no longer hides a function: `false` does.** A file that already says `false` keeps it hidden. A file that says `true`
     changes nothing.
   - **The ones who see the pages**: at the headoffice, the role ADMIN receives the rights at the start; who is signed in signs in again. Give them to
     the other roles on the Roles page.
   - **Nothing leaves for a store** before somebody validates a list (payment methods, sellers) or saves a value ("Réglages des magasins") at the
     headoffice. **A list validated before is sent again**: a headoffice where the line was removed or `false` after a validation sends its list again,
     from the first start with the function shown, to the stores whose file still says `HEAD_OFFICE`; a setting saved before, to every store that did
     not receive it. To avoid it, write `false` before the update.
   - **A store never follows by itself.** The lines to write in the outside file of a store that must follow, then a restart:

     ```properties
     # The payment methods of the headoffice
     ownership.payment-methods=HEAD_OFFICE
     # The sellers of the headoffice: the two lines
     seller.enabled=true
     ownership.sellers=HEAD_OFFICE
     ```

     Both need the link (`headoffice.url`, `headoffice.api-key`). Without them the store decides itself, and without `seller.enabled=true` it has no
     sellers at its till. The order to follow: "The payment methods managed from the head office" and "The sellers managed from the headoffice" below.
     The settings of the stores need no line: **every store from 3.12.0 receives a value saved there.**
   - **New promotions**: an amount is now taken **"Une fois par ligne"** unless "Par pièce" is chosen. ParaFendri had "Par pièce" at the start: tell who makes
     its promotions. The promotions that exist do not change. A store older than 3.12.0 does not receive the new kinds; the page names it before the save.
   - Still hidden without their line: `user.enabled`, `companyinfo.enabled`, `storejobs.enabled`, `itemdiscount.enabled`, `convention.enabled`.
5. **A code of a payment method changed at the headoffice**: the conventions keep the old code beside the new one while a store manages its own payment
   methods. Nothing to add by hand any more.

### From an older version: the scripts to run

Read `SELECT version FROM APP_VERSION` first, never the version one remembers. Then run each script of the row, **in this order, none left out**
(`db/<version>/update.sql`), with the version check after each one. **3.9.1 is a version of its own, between 3.9.0 and 3.10.0.**

| The database is at | Scripts to run, in this order |
|---|---|
| 3.6.0 | 3.7.0, 3.8.0, 3.9.0, 3.9.1, 3.10.0, 3.11.0, 3.12.0, 3.13.0, 3.13.1 |
| 3.7.0 | 3.8.0, 3.9.0, 3.9.1, 3.10.0, 3.11.0, 3.12.0, 3.13.0, 3.13.1 |
| 3.8.0 | 3.9.0, 3.9.1, 3.10.0, 3.11.0, 3.12.0, 3.13.0, 3.13.1 |
| 3.9.0 | 3.9.1, 3.10.0, 3.11.0, 3.12.0, 3.13.0, 3.13.1 |
| 3.9.1 | 3.10.0, 3.11.0, 3.12.0, 3.13.0, 3.13.1 |
| 3.10.0 | 3.11.0, 3.12.0, 3.13.0, 3.13.1 |
| 3.11.0 | 3.12.0, 3.13.0, 3.13.1 |
| 3.12.0 | 3.13.0, 3.13.1 |
| 3.13.0 | 3.13.1 |
| 3.13.0, before 2026-12-29 or before the users of the stores from the headoffice | 3.13.0 again, then 3.13.1, **before the WAR** (the French release notes completed; the tables of the company information of the stores at a headoffice; the tables and the columns of the users of the stores) |

- One backup before the first script, the application stopped until the last one. Only the 3.13.1 WAR and the 3.13.1 front are installed, not those
  of the versions in between.
- A script refuses a database that is not at the version before its own: it stops and changes nothing. Do not go on with the next one.
- **A database that received a script before its version was closed runs that script again first**, while `APP_VERSION` is still that
  version: the next script does not see what is missing, and afterwards the older one is refused. Two known cases: ZEN's package 3.7.0 of
  2026-12-09 (run 3.7.0 again, then 3.8.0...), and any database with an early 3.12.0 (run 3.12.0 again, then 3.13.0).
- Read "Before deployment" in `CHANGELOG.md` for **each version passed**, not 3.13.1's only: that is where the lines of the outside file and
  what the users notice are. From before 3.12.0, "Upgrade from 3.11.0 to 3.12.0" above applies too: everybody signs in again, some prices change,
  and a POS page not reloaded is refused.

## Rollback from 2.3.0 to 2.2.2

2.2.2 is the single WAR (`zsretailws.war`) and reads the outside file of 2.2.2. Stop Tomcat, then:
1. **Put back the copy of the 2.2.2 outside file** kept before the upgrade. The new file cannot serve: 2.2.2 does not
   read `erp.connector` nor `erp.emtop.*` / `erp.happyness.*`, and without `spring.profiles.active` it runs as a store.
2. On the head office with the ERP catalogue, **rename the table back before starting 2.2.2** (otherwise 2.2.2 creates an
   empty `navpospages_state`: its barcode run waits for an items run, then reads every barcode page of the ERP again):

   ```sql
   IF OBJECT_ID(N'erp_catalogue_state', N'U') IS NOT NULL AND OBJECT_ID(N'navpospages_state', N'U') IS NULL
   BEGIN
       BEGIN TRANSACTION;
       EXEC sp_rename N'erp_catalogue_state', N'navpospages_state';
       IF OBJECT_ID(N'pk_erp_catalogue_state', N'PK') IS NOT NULL
           EXEC sp_rename N'pk_erp_catalogue_state', N'pk_navpospages_state', N'OBJECT';
       COMMIT TRANSACTION;
   END
   ```
3. Set the version back: `UPDATE APP_VERSION SET version = '2.2.2'` (`db/2.3.0/update.sql` changed nothing else
   but its own notes and the table above). Deploy the 2.2.2 WAR as `zsretailws`, start.

## A head office database restored from a backup: the discounts per item (3.12.0)

Each store remembers the number of the last change it received, and the restored head office counts again from an older number. Three
things go wrong without these steps:

- **the prices go back at the stores' first heartbeat.** The backup has X at 20 %, X went to 40 % after it: every store takes back
  20 %, before anyone could give the 40 % again;
- a discount given after the backup stays at the stores, and the head office no longer knows it;
- a change made after the restore may never arrive.

So **the stores must not reach the head office until the changes made after the backup have been given again**. The steps are for the
discounts per item only; the other data sent to the stores have the same problem (`roadmap/open-points.md`, "A head office database
restored from a backup").

**The POS may stay open, and no application is stopped at the stores.** With step 1 done in its order, the prices do not move; at step 5
a discount the head office no longer has stops, and a cart open with it is priced again by itself.

1. **Head office**, in this order:
   1. Stop the application and restore the database.
   2. **Before starting it**, close the stores: the head office refuses an inactive store.

      ```sql
      UPDATE ho_store SET active = 0, updated_by = 'RESTORE' WHERE active = 1;
      SELECT COUNT(*) AS still_open FROM ho_store WHERE active = 1; -- must be 0
      ```

      The stores go on selling as without a network, and send their tickets afterwards. What needs the head office's answer is refused
      meanwhile (the tickets and vouchers of another store, the points of a store set to "online only").
   3. Start it and give again the changes made after the backup, in the same order (the same Excel files; the page's history ends at
      the backup). Look at a few items. Then no import until step 5 is done.
   4. Open the stores that step 1.2 closed, and only those:

      ```sql
      UPDATE ho_store SET active = 1, updated_by = NULL WHERE active = 0 AND updated_by = 'RESTORE';
      ```
2. **Head office**: how many discounts the stores must have. **Count on the day of step 5**: a discount that ended yesterday no longer
   counts. Note the number:

   ```sql
   SELECT COUNT(*) FROM item_discount d WHERE d.start_date > CAST(GETDATE() AS date) OR ((d.end_date IS NULL OR d.end_date >= CAST(GETDATE() AS date)) AND NOT EXISTS (SELECT 1 FROM item_discount o WHERE o.code = d.code AND o.start_date > d.start_date AND o.start_date <= CAST(GETDATE() AS date)));
   ```
3. **Each store**, after a backup of its database: its discounts are marked, still applied, and all are asked again:

   ```sql
   BEGIN TRANSACTION;
   UPDATE item_discount SET origin = 'LOCAL';
   DELETE FROM hol_down_cursor WHERE domain = 'ITEM_DISCOUNTS';
   COMMIT TRANSACTION;
   ```
4. **Wait for the next heartbeat** (3 minutes; about 1 minute more for 20,000 discounts). Every discount the head office has is
   received again and loses its mark.
5. **Each store**: the ones still marked are those the head office no longer has. They are deleted only when the store has the number
   of step 2, counted the same way and the same day. Write it in the first line:

   ```sql
   DECLARE @expected int = -1; -- the number of step 2, counted today
   SET XACT_ABORT ON;
   BEGIN TRANSACTION;
   -- The table locked until the end, as when the store receives discounts: a sale waits a moment, it is not refused
   DECLARE @lock bigint = (SELECT MAX(id) FROM item_discount WITH (TABLOCKX));
   DECLARE @received int = (SELECT COUNT(*) FROM item_discount d WHERE d.origin = 'HEAD_OFFICE' AND (d.start_date > CAST(GETDATE() AS date) OR ((d.end_date IS NULL OR d.end_date >= CAST(GETDATE() AS date)) AND NOT EXISTS (SELECT 1 FROM item_discount o WHERE o.code = d.code AND o.start_date > d.start_date AND o.start_date <= CAST(GETDATE() AS date)))));
   IF @received = @expected
       DELETE FROM item_discount WHERE origin = 'LOCAL';
   COMMIT TRANSACTION;
   SELECT CASE WHEN @received = @expected THEN 'Done' ELSE 'Nothing deleted' END AS result, @received AS received;
   ```

   "Nothing deleted": check that step 2 was counted today, wait for one more heartbeat and run it again. Still so: the store does not
   reach the head office (page "Lien avec le headoffice"), or a page was being received during step 3 (do step 3 again). Nothing is lost
   meanwhile: every discount still applies.

**A store closed or offline that day** does steps 3 to 5 when it is back, with step 2 counted again that day.

Tested on H2: `ItemDiscountsRoundTripTest`, the methods `restored...`, run these statements; on SQL Server they were only parsed.

## The sellers managed from the headoffice (3.12.0, ZEN)

Shown at the headoffice without a line since 3.14.0 (`seller.enabled=false` hides it); `docs/modules/sellers.md`, "Sellers from the headoffice". In `configs/customers` only ParaFendri's two files have the lines (3.13.0).

1. **The headoffice**: `db/3.12.0/update.sql` (again on a database already at 3.12.0), the WAR, `seller.enabled=true` in its outside file (before 3.14.0), a
   restart. Users already signed in sign out and in again to see the menu.
2. **The stores that follow**: the script (again), the WAR, `seller.enabled=true` and `ownership.sellers=HEAD_OFFICE` in the outside file, a restart. Their page only
   consults from now on; their sellers stay and sell. Nothing else changes yet.
3. **Create the sellers at the headoffice**, with the same code and the same name as in their store: they are taken over with their history.
   The page then says, for each store, who will be taken over, created, switched off, who has another name, and a list that will be refused.
4. **Print the new cards** and give them out: the old card of a seller taken over is not read any more once the list is received.
5. **Validate the list.** The stores have it within 3 minutes.

To go back: `LOCAL` (or no line) and a restart; the store keeps the sellers it has and edits them.

## The users and the roles of the stores managed from the headoffice (3.13.0)

Hidden by default; `docs/modules/store-users.md`, "To switch it on": `user.enabled=true` at the headoffice, `ownership.users=HEAD_OFFICE` in each
store that follows. Of `configs/customers`, only `parafendri-headoffice.properties` has its line (the page is shown there); no store file has
`ownership.users` yet, so every store keeps its own users. A database already at 3.13.0 runs `db/3.13.0/update.sql` again before the WAR.

Before the validation, read the preview of each store: **its roles take the rights of the headoffice**, and an administrator other than `admin` who
is taken over gets the role of the list. After it, allow the new users on the POS machines, in each store. A user of the store who is not in the list
stays active.

To go back: `LOCAL` (or no line) and a restart; the store keeps its users, their passwords and its roles, and edits them.

## The payment methods managed from the head office (3.12.0, ZEN)

Only for a network that wants it. The head office shows the page without a line since 3.14.0 (`paymentmethod.enabled=false` hides it; before, it
needed `paymentmethod.enabled=true`) and sends nothing before the list is validated. `ownership.payment-methods=HEAD_OFFICE` in its file makes a
store follow; a store without it changes nothing. In `configs/customers` only ParaFendri's store has it (3.13.0). Follow this order; do not write
the line on every store at once.

1. **Prepare the head office** (script and WAR; before 3.14.0, `paymentmethod.enabled=true` in its outside file) and restart it. **Users
   already signed in must sign out and in again to see the new menu.** In Paramètres › Modes de paiement: create or correct every
   method, its code, its accepted tickets and its settings (cash limit, validity of a return voucher...).
2. **Compare the codes with Business Central.** Each code must be written exactly as Business Central knows it: the closing's export
   sends it. **Compare also each store's cash, card and cheque codes with the head office's list, before the store is
   connected**: a store keeps its fixed methods and takes the head office's codes, so its next closing sends the head office's code
   to the ERP. Another code at a store: make the head office's code the one the ERP knows for every store, or prepare the ERP for
   the new code first. Look also at the methods the page says the stores will switch off: the codes used in the tickets already received that the
   list does not have, and (3.14.0) the methods switched off here but used in the stores. Correct a code, add a method or switch it on, or decide
   that the stores switch it off.
3. **Validate the list** at the head office. Nothing leaves before that.
4. **Connect one store, before it opens** (no session open, 3.12.0): write `ownership.payment-methods=HEAD_OFFICE` in its outside
   file and restart it. Within a few minutes the head office's page "Stores" says "received". "Refused" gives the reason: correct it
   at the head office, the store tries again by itself. "Error" is a technical error of the store's database, with a short reason:
   the store tries again every 3 minutes and its log has the stack trace once. The head office's page "Modes de paiement" then
   lists, for this store, each fixed method whose code was replaced (old code, new code), and the store's "Journal des
   événements" has one event "Modes de paiement reçus du headoffice" with everything the list replaced.
5. **Check one closing and its export**: a sale with each usual method, the closing, then the lines received by Business Central: the
   same codes as in step 2.
6. **Then the other stores**, each before it opens.

To go back: write `LOCAL` (or remove the line) and restart. The store keeps the methods it has and decides again. A method the head
office's list did not have was switched off, with its accepted tickets as they were: switch it on again on the store's page.

To know:

- **The conventions and a code that changes.** When the head office changes the code of a method, its conventions follow
  at once and reach the stores by their own copies; a store's own row keeps its old code until that store **accepts** the list:
  a few minutes, longer when it refuses the list or is in error. Meanwhile a convention received there may name a code the store
  does not have yet, and does not accept that method at this store. Not corrected in 3.12.0: change a code while the stores are
  closed, and correct a refusal first.
- **Once the list is validated, a method added at the head office is never deleted**, only switched off (the stores may have it).
  **A wrong code is corrected on the method itself** (3.14.0), before the validation or after it: each store finds its own method by the old
  code and gives it the new one, its payments, its accepted tickets and its conventions follow. A wrong **behaviour** after the validation: switch the
  method off and create another one with another code.
- **Before changing the code of an added method, every store that follows must be at 3.14.0.** An older one does not know old codes: it creates a second
  method and switches the first one off. The confirmation names these stores.
- **A store that keeps its own payment methods but receives the head office's conventions** keeps the old code. 3.14.0: a convention that names
  the method keeps both codes by itself (the confirmation names these stores), unless the old code becomes another method's. A code changed before
  3.14.0: add the old one to the convention by hand.
- **ParaFendri's B2C store**: `erp.parafendri.b2c-payment-classes` names the codes of its methods Aramex and Glovo. Nothing changes this line by
  itself. When the headoffice changes one of these codes, change the line in the store's file and restart the store **the same day, before it
  sells**. Otherwise its B2C tickets leave for Business Central without `creditSale` and `partnerOrderNo`, and no error says it.
- **A backup of the head office from before a code change**, put back: see "Known limit" in `docs/modules/payment-methods-head-office.md`
  before it is connected to its stores again.
- **`paymentmethod.enabled=false` at the head office while stores still follow** (before 3.14.0, the line removed too): they keep their methods and sell; their page is read
  only and says why. Write `LOCAL` in each of them to let it decide again.
- **A store older than 3.12.0** ignores the list. A store of 3.12.0 that decides itself tells nothing of its codes: the page of
  the head office knows a store's codes only once it follows.

## The new promotions of 3.12.0: the script first, the stores older than 3.12.0

The progressive promotion, the fixed amount per piece and the linked offers (`docs/modules/promotion.md`).

- **The script before the WAR**, on a store and on a headoffice: the sections `promotion-progressive`, `promotion-per-piece`
  and `promotion-linked` of `db/3.12.0/update.sql` add columns to `promotion` that every read of a promotion names, and the
  table `promotion_part`. A database already at 3.12.0 runs the script again (it can be run twice).
- **The new till right `till:return-with-gift`** (a return of a line of a ticket whose gift is not returned): the section
  `return-with-gift-right` gives it to the roles ADMIN and RESPONSIBLE of a store, the first time only; a cashier asks a
  responsible's badge. A store that wants its cashiers to do it alone gives the right on the Roles page. A right taken away
  there stays away, whatever runs again. Other roles that hold `till:make-return`: give it to them on the Roles page.
- **A store older than 3.12.0 never receives one of these promotions from its headoffice**: it could not read a progressive
  promotion nor a linked offer, and it would take an amount per piece once for the line. Its code goes to it as removed; the page of the
  promotion's stores names the stores that do not receive it; the store gets it by itself at its first heartbeat after its
  upgrade. Upgrade the headoffice first, as always.
- **Until 3.13.1 they are hidden without `promotion.new-offers.enabled=true`** in the outside file, on a headoffice and on a store alike. **From 3.14.0
  they are shown without a line, and `promotion.new-offers.enabled=false` hides them**, on the installation that manages the promotions. Off, a promotion of these kinds cannot
  be created nor changed there (400 `PROMOTION_NEW_OFFERS_OFF`), only deactivated or deleted. The line changes no price: the POS
  applies the ones that exist, and a store takes the ones of its headoffice, whatever its own line says. The right
  `till:return-with-gift` is given all the same.
- **Nothing of today moves** with them: a fixed amount without "per piece" is taken once for the line, as before.

## "Buy A, get B": the other pieces of B keep their own discount (3.12.0)

For every customer who uses "buy A, get B" today. Nothing to run, nothing to set: tell the cashiers. The amounts only go down.

One discount per piece, the rule of the linked offers: the pieces given are free or at the offer's discount, **the other pieces of the
same line keep the best price they have** (the item's or the ERP's discount, a promotion, the member's or the convention's price).
Before, an offer at a percentage or an amount was the line's only discount, and a line with a free piece was at the public price.

Only the tickets where the line of B has **several pieces and a discount of its own** move. B at 100, before this change and after:

| The line of B | Given | Before | After |
|---|---|---|---|
| 3 pieces, a member (or a convention) at -20 % | one free | 200 | 160 |
| 2 pieces, a member at -40 % | one free | 100 | 60 |
| 3 pieces at their own 20 % | one at -50 % | 240 | 210 |
| 3 pieces at their own 20 % | two at -50 % | 200 | 180 |
| 3 pieces at their own 5 % | one at -50 % | 250 | 240 |
| 2 pieces at their own 20 % | one at -50 % | 150 | 130 |
| 2 pieces at the ERP's 15 % | one at -50 % | 150 | 135 |
| 2 pieces at 11.900, a convention at -20 % (the recorded answers) | one at -50 % | 17.850 | 15.470 |

- The same pieces on several lines of one piece already paid the "after" amounts: one line and several now pay the same.
- On 11,248 drawn cart prices recorded before and after, 209 moved, every one down. In 7 of them another line pays more, for less in all:
  its promotion ("buy N, get M free") is left for a cheaper way for the whole ticket.
- A ticket promotion comes after: on a lower total, a minimum amount may no longer be reached, as with any discount on a line.
- No query more for a cart nor for a scan. The popup of a line's promotions may read a few more, with a member or a card and a free piece.

## "Buy N, get M free" against the member's or the convention's price (3.12.0)

For every customer who uses "buy N, get M free" ("N+M") with promotions for loyalty members or for a convention. Nothing to run,
nothing to set: tell the cashiers. The amounts only go down, and only on a ticket with a member or a convention card.

Before, a line that an "N+M" took kept it, whatever the member's or the convention's price gave. Now the line leaves the "N+M" for
that price when the ticket then pays less; at the same total the "N+M" stays.

| The ticket | Before | From 3.12.0 |
|---|---|---|
| 5 at 30 and 1 at 50, "3+1", the convention at -45 % from 2 pieces | 170 | 110: every line at the convention's price |
| 149.800 + 119.900 + 54.900, "2+1", the members at -30 % | 269.700 | 227.220 |
| the same, the members at -10 % | 269.700 | 269.700: the free piece is worth more |
| 1 at 20 and 2 at 100, "2+1", the members at -40 % on the second article | 200 | 140 |
| 3 at 25, "1+1", the members at -40 %, an ERP discount of 40 % or less | 50 | 45 |
| 3 at 25, "1+1", the members at -40 %, an ERP discount of 50 % | 50 | 37.500: once out of the "1+1", the line has its best price |
| 3 at 25, "1+1", an ERP discount alone, whatever its percentage | 50 | 50 |

- The free piece disappears from such a ticket: every piece is at the reduced price, for less in all.
- A convention with a monthly limit: its price takes no line out of an "N+M" when the card has not enough left for it.

## One item on several lines of a ticket: its pieces counted together (3.12.0)

For every customer who uses "buy N, get M free" ("N+M") or a promotion "from N pieces" today. Nothing to run, nothing to set:
tell the cashiers.

Before 3.12.0 a ticket that held **one item only, on two lines or more** (an item sold by two sellers, a bulk line beside a
whole one) priced each line alone: the pieces of the two lines were not counted together. With a second item on the ticket they
were. From 3.12.0 they are counted together in both cases: such a ticket is priced exactly as the same lines on a ticket that
holds another item too.

| The ticket: one item at 100, nothing else | Before | From 3.12.0 | |
|---|---|---|---|
| "2+1", lines of 2 and 1 pieces | 300 | 200 | less: the third piece is free |
| "2+1", lines of 1, 1 and 1 piece | 300 | 200 | less |
| "2+1", lines of 2 and 2 pieces | 400 | 300 | less: one free piece |
| "from 3 pieces, 10 %", lines of 2 and 1 pieces | 300 | 270 | less |
| "2+1" and an ERP discount of 40 % on the item, lines of 2 and 1 pieces | 180 | 200 | **more**: the group is complete, the free piece replaces the ERP discount |
| an item at 60: 5 % from 4 pieces on the item, 30 % on every item, lines of 1 and 3 pieces | 168 | 228 | **more**: the 4 pieces reach the item's own promotion, which comes before the 30 % |
| "3+1" on the item, 40 % on every item, lines of 2 and 2 pieces | 240 | 300 | **more**: the same, with a free piece |
| "3+1" at priority 1, "1+1" at priority 0, both on the item, lines of 2 and 2 pieces | 200 | 300 | **more**: the higher priority is reached |
| "from 3 pieces, 10 %" on the item, 30 off once for the line on every item, lines of 2 and 1 pieces | 240 | 270 | **more**: the amount was taken on each line |
| "from 4 pieces, 10 %" on the item, 40 off once for the line on every item, the item's own 20 %, lines of 1 and 3 pieces | 300 | 320 | **more**: the item's promotion is reached, the line has the better of it and its own discount, no more the 40 off |
| one line, whatever its quantity | | | the same |
| the same lines with another item on the ticket | | | the same |

- **Less** in most cases: the pieces that complete a group or reach the quantity together.
- **More** for one reason only: the lines reach together an "N+M" or a "from N pieces" that one of them did not reach alone, and that
  **comes before** what this line had: on the item before on its famille or on every item; at the same level, the higher priority; an
  "N+M" before an ERP discount. No order changed: it is the price of the same pieces **on one line**, before 3.12.0 too, never more. A
  customer who does not want it gives the smaller promotion the wider target or the lower priority, or takes the item out of it.
- **Checked** on 96,000 prices of 24,000 drawn tickets, before these changes and after (promotions of every kind, a member, a card): the
  only tickets that pay more hold one item on several lines. Every other one that moved pays less: a member's or a convention's
  price against an "N+M", or a "buy A, get B" (the two sections above). 4,000 tickets of one item on 2 or 3 lines: 873 pay less, 286
  more, each for the reason above, none more than one line of all its pieces (`PromotionOneItemLinesTest`).
- The amounts that the best price between promotions moved, also in 3.12.0 (10 % and 30 off at one priority on a ticket of 200: 170, no more
  180), have their tables in `docs/modules/promotion.md`, "The best price between promotions".
- The till's price of one line (`POST /price-calculate` with the cart): the line asked is the first line of its item with the
  quantity asked, and the item's other lines are counted. Before, it stood for every line of its item and could show the free
  pieces of its twin line until the cart pass corrected it.

## Database

Each application creates and checks only its own tables: a new store database has no head office table (`ho_*`), a new
head office database no store-only table (`hol_*`, inventory counts, payment changes...); an existing database keeps the
tables it has. The start-up column check (`DecimalColumnsCheck`) reads core's columns and its application's only. The
update scripts of the released versions (`core/src/main/resources/db/`) are unchanged: they already skip a table a
database does not have.
