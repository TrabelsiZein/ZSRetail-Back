# Changelog — ZSRetail-Back

One section per product version, newest first. Every commit that changes behaviour, a DB script or a config key adds
its line here, under the version of its branch. The screens are in `ZSRetail-Front/CHANGELOG.md`. The French notes shown
in the application (`APP_RELEASE_NOTES`) are written in `db/<version>/update.sql` from this file when a version is closed.

## 3.14.0 — in progress (branch `release/3.14.0`, opened from `release/3.13.1` (c797ca56) on 2026-12-31)

The ERP jobs of the stores managed from the headoffice, and the Excel files of the headoffice's lists.

### Features
- **The headoffice sees and changes the ERP jobs of its stores** (`docs/modules/store-jobs.md`; its API, and the page "Tâches ERP des magasins"). Hidden without
  `storejobs.enabled=true`. For each store: its jobs, the last run and its result, the documents waiting, the memory. A job is turned on or off, or planned,
  for one store or for all those that have it: an hour of the day with a gap between the stores (10 minutes), an hourly job spread over the 60 minutes. The
  last order can be sent again, and the jobs of another store copied, never its exports. **An export is turned on only once confirmed**, with the stores and
  the number of documents that will leave. One line of history per action. Two rights: `read:` and `write:admin-headoffice-store-jobs`.
  Every change can be asked as a preview (`preview: true`: nothing is sent), and is refused when the stores are not the ones shown any more.
  An export turned on whose schedule does not come in the next 24 hours: the preview and the confirmation give the date (`notBefore`).
- **The headoffice runs one ERP job of one store now** (`POST /admin/headoffice/store-jobs/{job}/run`, the write right; `docs/modules/store-jobs.md`, "Run
  now"). Only a job that is on, in a store that is online; an export once confirmed with its documents. The store runs it once, in a thread of its
  own (the link goes on), and tells at once that it runs, then its result and the documents still waiting. Not received within 15 minutes of the
  headoffice's clock: expired. The store stopped during it: interrupted, never run again by itself. One line of history.
- **The Excel files of the headoffice's lists** (`docs/modules/list-exports.md`): tickets and returns, each with or without its lines, the network's vouchers
  with their uses, the sessions. Every row of the page's filters, the store first. At most 50,000 rows in a file: above it no file, 409
  `EXPORT_TOO_MANY_ROWS` with the number found. The right is the page's, checked by the address itself and by its line in `api-rights.txt`.
- **"Tickets avec lignes" in a store** (`GET /sales-header/history/lines/export`): one row per item line, the same limit. The unit cost is in the answer only with
  `read:admin-margins`. The file of before does not change.
- **The code of a payment method added at the headoffice can be corrected, even after the list was validated** (`docs/modules/payment-methods-head-office.md`, "The old
  codes"): `TICKET_RESTAURANT`, `CHEQUE_CADEAU` and every method added by hand. The headoffice keeps the old codes and sends them with the list; each store
  finds its own method by them and gives it the new code: its payments, its accepted tickets and its conventions follow, whatever it missed while offline.
  Once the list is validated an old code is never given to another method (400 `OLD_CODE`, with the name of the method that had it). `CODE_LOCKED` is gone;
  the behaviour stays locked. The confirmation names the stores older than 3.14.0 and, when a convention follows, those that keep their own methods.
  At the headoffice an old code is still this method: the missing codes, the uses, the details of a session (one line), the convention form.
- **Four functions are on without a configuration line** (`docs/deploy-note.md`, "Upgrade from 3.13.1 to 3.14.0"): at a headoffice only, `paymentmethod.enabled`,
  `storesettings.enabled` and `seller.enabled` (the payment methods, the settings and the sellers of the stores); everywhere, `promotion.new-offers.enabled`.
  `false` hides them; a wrong value too, with its WARN. Removing a line hides nothing any more. ADMIN receives the rights at the start. Nothing is sent to a store
  before a list is validated or a value saved, and a store never follows by itself: its `seller.enabled` stays off, its two `ownership` lines `LOCAL`.
- **A convention keeps the old code of a payment method beside the new one** when the headoffice changes it, while an active store manages its own payment methods, for
  the fixed methods and the added ones: the method stays accepted there. Never an old code that is now another method's (two codes exchanged, a code taken later):
  the convention then names the method that had it. `ownStores` of the confirmation is information only; it names every active store with its own methods.

### Enhancements
- **Before the validation the headoffice is also told the methods switched off in its list and used in the stores** (`switchedOff` of `.../payment-methods/state`), with their payments.
- **A new headoffice has `TICKET_RESTAURANT` and `CHEQUE_CADEAU`** like a new store: switched off, with the usual issuers. An existing database gets nothing.
- **A change of an ERP job is in the events**: turned on or off, or its schedule changed, before and after (`ERP_JOB_CHANGED`, "Tâche ERP modifiée",
  Notable), one event for each value that really changes. Never the runs. Needs `eventlog.enabled`, as every event.
- **A store tells its ERP jobs to its headoffice and applies the changes sent from there** (`docs/modules/store-jobs.md`; nothing is told
  while the headoffice does not ask). On or off, schedule, last run, with the heartbeat and only when something changed; the documents
  waiting for each export every time. A change from the headoffice is the store's own locked change, its event says "par le headoffice"; one that
  cannot be applied is refused with its reason; the same one twice changes nothing. The store's page still changes a job: the last change wins.
- The heartbeat has the memory of the store's Tomcat (used and maximum, MB), to be shown on the Stores page.
- **The ERP jobs page shows only the jobs the store's connector does** (`docs/modules/erp-sync.md`): "Import des prix et des remises" and "Prix et remises
  supprimés dans l'ERP" are read by EMTOP's connector alone. Elsewhere they are neither shown nor run, nor told to the headoffice. The connector says it
  (abilities `SALES_PRICES_AND_DISCOUNTS` and `DELETION_LOG`), no fixed list.
- A read may have its line in `api-rights.txt`: `ApiRightsGuard` then guards it as the others (`docs/modules/api-rights.md`). Every other read passes as before.

### Fixes
- **A change of an ERP job made while it runs is kept.** The scheduler and "Run now" wrote the whole job read before the run at its end: a job turned
  off, or planned again, during its run came back as it was.
- **A job turned off while the jobs before it run does not run any more in the same pass**: each job is read again just before its turn.
- A job that is off has no next run any more after a "Run now".
- **An ERP job never runs twice at the same time**, in a store and in a headoffice: "Run now" during the run of the schedule (or the reverse) could send the same
  documents to the ERP twice. The schedule waits for its next pass; "Run now" answers 409 `JOB_RUNNING`.
- **A new store database starts no export by itself**: the exports of the returns and of the sessions were on at the first start (EMTOP, Happyness).
  Every job is off now; an administrator turns each one on. The databases that exist keep theirs.
- **A new store database plans the export of the tickets every hour**, as the two other exports: it was once a year, on 1 January, so turning it on
  sent nothing. Still off. The databases that exist keep their schedule.

- **A setting of a function a store does not have is no refusal any more** (`SELLER_MODE` sent to a store without sellers): a list of its own, `absent`, in
  `GET /admin/headoffice/store-settings/stores`; not counted, and the store's state does not look at it.

### DB script
- `db/3.14.0/update.sql`: the version check (3.13.1 / 3.14.0), the `release-notes` section and `APP_VERSION` 3.14.0.
  Section `erp-waiting`: the filtered index `ix_sales_header_erp_waiting` (the tickets waiting for the ERP).
  Section `ho-store-jobs`, a headoffice only: the tables `ho_store_job_order`, `ho_store_job_report` and `ho_store_job_change`.
  Section `payment-method-old-codes`: the column `payment_method.old_codes`, on a store and on a headoffice (the same table), empty.
  One script for the whole version: a step that needs the database adds its section there, never a file beside it.

### Config
- `storejobs.enabled` (headoffice, false by default): the ERP jobs of the stores.
- **On when absent or blank**: `paymentmethod.enabled`, `storesettings.enabled`, `seller.enabled` (a headoffice only) and `promotion.new-offers.enabled` (a
  headoffice and a store); `false` hides. The files inside the WARs say `true`, except a store's `seller.enabled`, `false` as before.

### Build
- Version 3.14.0 in every pom; the configuration keys record (`configuration-keys.txt`) says `app.version=3.14.0`.

## 3.13.1 — in progress (branch `release/3.13.1`, opened from tag `v3.13.0` on 2026-12-31)

A hotfix of the licence for ZEN, the badges ParaFendri had already printed, and two header fields for the Business Central of ParaFendri and ZEN. The front 3.13.1 changes two texts only (what a badge code may be): the
front of 3.13.0 works too. A licence of version 2 (ParaFendri) works exactly as in 3.13.0.

### Before deployment (a database at 3.13.0)
An older database: the table of scripts of `docs/deploy-note.md` (from 3.11.0: 3.12.0, 3.13.0, 3.13.1), and "Before deployment" of each version passed.
1. **A backup, then the script before the WAR** on each installation: `db/3.13.1/update.sql` (sqlcmd `-I -f 65001 -b`; in SSMS open it as UTF-8). It stops, changing
   nothing, while `APP_VERSION` is not 3.13.0 or 3.13.1. It may run again. It changes no table: the release note and the version only.
2. The 3.13.1 WAR of the installation's type, with the front of 3.13.1. No configuration key.
3. **A machine that has its licence of before needs no new one until 2027-02-28**, unless that licence ends sooner: **read its end first**. Licences ending on
   2027-01-01 were made: such a machine stops on 2027-01-02 and needs another file (`LicenseGenerator --old`, or version 2).
4. **Every machine needs its licence of version 2 before 2027-02-28**: the day after, the old ones are refused and the application stops.

5. **ParaFendri and ZEN stores: only after `promotionNo` and `conventionNo` are in the header of `salesOrders` and `salesReturnOrders`** in their Business
   Central. Without them it refuses the tickets that have a promotion on the whole ticket or a convention, and their returns.

### Enhancements
- **A badge code is taken as it is printed**: 1 to 50 characters, accents and spaces inside included. Refused: an empty code, more than 50 characters,
  the letters the column cannot keep (Arabic would be saved as `????`), another user's badge. Before: 6 to 50 characters, no accent, no space. The users of a
  store and the users of the stores at the headoffice alike (`BadgeService.validateBadgeCode`). The code `BADGE_CODE_FORMAT` stays, `min` is 1.
- **The spaces around a code** are removed when it is given and at every scan, the no-break space too (`BadgeService.trimmed`).
- **Headoffice: two badges the database of a store takes for one** (`AB²` and `AB2`, `œ` and `oe`) are refused (`BADGE_CODE_TAKEN`), as those that differ by the
  case only: the store would have refused its whole list of users.

- **ParaFendri and ZEN: the promotion and the convention of a ticket go to Business Central**, in the header of `salesOrders` and `salesReturnOrders`:
  `promotionNo` (the promotion on the whole ticket) and `conventionNo`. A return: those of its original ticket. None: the field is not in the body. The lines keep
  their own `promotionNo`. A return of another store's ticket has no header `promotionNo` (not known here). No key, no table. EMTOP sends what it sent.
- **A promotion or convention code longer than 20 characters is left out** of what the two connectors send, on the lines too (`promotionNo` is `""`): Business
  Central takes 20. The ticket is sent, with one warning per run naming the code (`CODE_MAX` in `ParafendriMapper` and in `ZenMapper`).

- **The code of a promotion and of a convention has 20 characters at most**, what Business Central keeps: a longer one is refused when a promotion or a
  convention is created and when a promotion's code changes, in the store and at the headoffice (`PROMOTION_CODE_TOO_LONG`, `CONVENTION_TOO_LONG` with max 20). One
  that already has a longer code still works, and is edited and saved as long as its code stays. A store never refuses the headoffice's for it. No table changed.

- **ParaFendri's B2C store: a ticket paid by Aramex or Glovo goes to Business Central marked B2C, with the N° titre of that payment**: `creditSale` (true) and
  `partnerOrderNo` in the header of `salesOrders`, and on each such payment of the closing (`posClosings`), beside its `titleNo`. Only with
  `erp.parafendri.b2c-payment-classes`; empty, the bodies are those of before. Two such payments on a ticket: the first recorded in the header, each its own in the
  closing. A N° titre missing or longer than 35 characters is left out of `partnerOrderNo`, the ticket or the closing still sent, with a warning. Returns:
  unchanged. **Not in the delivery of 3.13.1 built on 2026-12-31.**

### Fixes
- **A licence of the old format (without `version`) is taken until 2027-02-28 included**, in place and at the upload: `LicenseFile.OLD_FORMAT_END`, one constant,
  no key. It is compared with the ID of before (`OldMachineId`: the rules of 3.11.0), never with the hardware's: it works also where Windows gives no hardware
  value (`NOT_READ`, `UNUSABLE`), as on ZEN's headoffice server. Its end is its own or 2027-02-28, the earlier: status, days left, date of the Licence
  page. The old ID not read: a licence in place goes on, an upload is refused (`LICENSE_MACHINE_NOT_READ`). After that day: `OLD_FORMAT`, stopped.
- **Without a valid licence, one INFO line in the log gives the whole old ID** ("Old machine ID"), from the start on: a licence can be made for a machine without a hardware ID.
- **LicenseGenerator**: a fourth argument `--old` makes the old format, its end cut to 2027-02-28. Without it nothing changes.

### Config
- `erp.parafendri.b2c-payment-classes` (a ParaFendri store, empty by default): the codes of the B2C payment methods, comma separated. The startup line of the
  connector names them. To fill only once Business Central has the two fields, in `salesOrders` and in the payments of `posClosings`.

### DB script
- `db/3.13.1/update.sql`: the version check, the release notes, the version. A database already at 3.13.1 runs it again only to show the note of the badges.

## 3.13.0 — closed 2026-12-27, completed 2026-12-29 (branch `release/3.13.0`, tag `v3.13.0`, opened from tag `v3.12.0` on 2026-12-26)

### What 3.13.0 brings, by topic
Asked by ZEN:
1. **One tile per article in the POS screen**, its sizes and colours in a window. Off until "Regrouper les variantes dans l'écran de
   caisse" is switched on (Configuration générale, Comportement POS); a headoffice can switch it on for its stores.
2. **The choice of a variant (first, second) is never shown** in the POS, on the tickets, on the labels and in the store orders. It stays on the item card.

Badges and users:

3. **A badge code may contain signs** (& ! % # $...), 6 to 50 characters, no space. ParaFendri's printed badges need it.
4. **A badge scanned on the "Mot de passe" side** of "Gestion", of the window that takes the drawer and of the login page is read as a badge.
5. **A user who has an open session** is switched off only after a question that names the session and its POS machine.

Screens:

6. **The details of a ticket, a return, an invoice and a session** in one design, in the stores and at the headoffice.
7. **The sellers of the headoffice**: the state of each seller in each store. After one change only that seller waits.

Languages:

8. **Arabic**: the amounts, the dates and the rows read in the right direction. The texts still in English are in the three languages, and
   a date is written the same way on every PC.

Corrections:

9. **The server does not answer**: the page says it, no longer "Licence requise" nor "mot de passe invalide".
10. **The ticket details of the headoffice**: each line has its seller and the name of its promotion.
11. **The ERP jobs page** writes the real schedule of each job.

From the headoffice, hidden by default:

12. **The company information of the stores**: name, logo, matricule fiscal, bank... set once for every store. Hidden without
    `companyinfo.enabled=true` at the headoffice.
13. **The users and the roles of the stores**, sent to each store that follows. Hidden without `user.enabled=true` at the headoffice.

Licence:

14. **A licence works on one physical machine.** Its ID is made of the hardware (UUID and motherboard), no longer of values copied with a disk: PCs
   installed from one image each need their own. Every machine needs a new licence at the update.

### Before deployment (a database at 3.12.0)
In order and in detail: `docs/deploy-note.md`, "Upgrade from 3.12.0 to 3.13.0". An older database: the table of scripts of the same document.
1. **A backup**, then **the script before the WAR** on each installation: `db/3.13.0/update.sql` (sqlcmd `-I -f 65001 -b`; in SSMS open it as UTF-8), then
   the 3.13.0 WAR of the installation's type and the 3.13.0 front, together. It stops, changing nothing, while `APP_VERSION` is not 3.12.0
   or 3.13.0. It may run any number of times.
2. **The headoffice first, then every store.** A headoffice of 3.12.0 does not keep the promotion names a 3.13.0 store sends.
3. **Every POS page reloaded (F5)** after the update of its store: a page of 3.12.0 still sells, with the screens of before.
4. **A new licence for each machine, during the update**: the ones of before are refused and the application stays stopped until the new one is
   uploaded. The ID it is made with is shown by the Licence page of 3.13.0 only: have who makes the licences at hand. `docs/deploy-note.md`, "The licence of each machine".
5. **Everybody signs in again once.**
6. **Nothing else to do**: no configuration key to add (`companyinfo.enabled=true` at a headoffice only to show the new page; no line for a
   customer who does not want the users from the headoffice), no price that changes. **A database that already received the 3.13.0 script
   runs it again before the new WAR.**

The steps in detail:

### Features
- **The users and the roles of the stores managed from the headoffice.** Switch: `user.enabled=true` at the headoffice and
  `ownership.users=HEAD_OFFICE` in each store that follows; missing: nothing changes. The headoffice creates the users (login, name, role, badge, stores)
  and the roles, sees per store what the list will do, validates it once, and then every change reaches the stores within a heartbeat. The same login and
  the same name: taken over with their history and their password. Another name, or a badge somebody has: not applied, shown. A user of the store
  absent from the list stays active. Switched off with an open session: once it is closed. `admin` and the role ADMIN are never touched.
  The headoffice gives a first password, to be changed at the first sign-in or not; the chosen one never leaves its store, only a hash travels.
  `/admin/headoffice/store-users`, `GET /user-account/head-office-state`, events `USERS_RECEIVED` and `USERS_REFUSED`. `docs/modules/store-users.md`.
  After its review (2026-12-29), before any store received it:
  - **Switched off sooner.** The headoffice chooses "à la fermeture de sa session" or "tout de suite" (`PUT /{id}/active` `{now}`,
    `ho_user.off_now`, the list's `offNow`); the store's administrator switches off a user of the headoffice who waits for their closing,
    with the question `USER_HAS_OPEN_SESSION`. In both the session stays open, as for a store's own user.
  - **An inactive account taken over** is active again with the headoffice's first password and without the badge it had ("réactivé" in the preview).
  - **Roles**: 400 `STORE_ROLE_EMPTY` without a right; once the list is validated, 409 `STORE_ROLE_LOSES_RIGHTS` `{rights, users, stores, till}`
    until `confirmed: true`.
  - **"Liste retenue"**: a list that would switch off every active user of the headoffice a store has (two or more) is held there, nothing
    applied; state `HELD` on both sides, event `USERS_HELD`, `POST /user-account/head-office-state/confirm` for the store's
    administrator; a later list that keeps one releases it.
  - **The number of a first password is its time**: a headoffice restored from a backup gives no old password again, the next one is applied.
    A user whose `active` is empty is inactive everywhere, as at the sign-in.
  - Built before security work was left out of this version, and kept: the list answers `hasBadge`, the code only in `GET /{id}` with the
    write right; the first password follows a store's rule (`PASSWORD_SHORT`, `PASSWORD_IS_LOGIN`); the mark of a badge a store tells is
    keyed with the SHA-256 of its key; the page's error log has no stack trace; **an account with the role `ADMIN` is changed by an
    administrator only, in every installation** (403 `ADMIN_ACCOUNT_ADMIN_ONLY`). Left: `docs/roadmap/open-points.md`.
- **The variants grouped by article in the POS screen** (ZEN), setting `POS_GROUP_VARIANTS`, off by default, a store only, also sent by the
  headoffice (37 settings). `articles=true` on the POS item lists and the search: one tile per ERP item number, grouped by the back end, never cut;
  `GET /item/pos/variants?article=`: the variants for sale of one. Without the parameter the answers are those of before.
  `GET /config`: `posGroupVariants`. `docs/modules/pos-variants.md`, with the times measured.
- **Company information sent to the stores, back end** (`docs/modules/store-company-info.md`): the company name, logo, matricule fiscal, website,
  country, bank, account, RIB and invoice footer note of the stores may be set once at the headoffice, each on its own, and are sent to every
  store within a heartbeat. No lock: the last change wins, "send again". The address, the phone and the e-mail stay the store's. API
  `/admin/headoffice/store-company-info`, rights `read:` and `write:admin-headoffice-store-company-info`, event `COMPANY_INFO_RECEIVED` in the
  store's journal. The logo travels once per change, never in a heartbeat.
- **The three rules of the drawer sent with the settings of the stores** ("Le tiroir-caisse appartient", "Passation de caisse", the count at the
  passation; 40 settings). A store applies them in the right order and never while a session is open: the value waits, is tried again
  at each heartbeat and is applied once no session is open; the headoffice shows `SESSION_OPEN` in `waiting`. The drawer to the POS machine
  is refused by a store without a registered, active one (`CASH_DRAWER_OWNER_NO_POS_MACHINE`). `docs/modules/store-settings.md`.
- `PUT /company-info` takes `fields`, the names changed by the user: only these are written. A page opened before no longer puts old values
  back. Without `fields`: as before.

### Enhancements
- **The histories of the headoffice are filtered by the server** (users and roles of the stores, sellers, payment methods): `GET .../history`
  takes `from` and `to` (YYYY-MM-DD, both days included), `action`, `by` (who did it), `text` (a part of the code or of the name, any case;
  for the payment methods also the ticket's or the setting's code) and, for the users, `kind` (`USER` or `ROLE`), with `page` and `size` as
  before (at most 200). The answer gains `people`: everybody who appears in the whole history, for the page's choice. One class for the three,
  `ChangeFilter` (headoffice); an unknown action or kind gives no row, a day that cannot be read is no filter. No new table, no script, no key.
  `docs/modules/store-users.md`, `sellers.md`, `payment-methods-head-office.md`.
- **The choice of a variant (ZEN) is never shown, first or second**: the connector builds the description with the size and the colour only
  ("Taille 39 / Marron", before "Taille 39 / Marron / 2e choix"; 3.12.0 left out the first choice only). `choice_code` and
  `choice_description` stay on the item, with the column and the filter of the item cards. The lines of the store orders added from now
  on have no choice in their text either. `docs/modules/erp-sync.md`.
- **The sellers of the headoffice: which ones a store still waits for**, `waiting` in `GET /admin/headoffice/sellers/stores`: after one change only
  that seller waits, a replaced card included. The headoffice remembers the cards of the last list each store has, in the JSON it already keeps: no new
  column, no change in what the stores send. `docs/modules/sellers.md`.
- **A user who has an open session is not switched off without a word** (store): `PUT /user-account/{id}` answers 409 `USER_HAS_OPEN_SESSION` with the
  session, its opening and its POS machine, until it is sent again with `openSessionConfirmed: true`. The event says that a session was open, and which
  one. `docs/modules/sign-in.md`.
- **A badge code takes every visible ASCII character** (0x21 to 0x7E, no space), 6 to 50 characters: before, letters, digits and hyphens only, so a
  printed badge as `AB12&c!D34` could not be given to a user. One user per code, as before; the codes stored before stay valid, and a
  user whose code is outside the rule can be edited. Refusals coded: `BADGE_CODE_FORMAT` (`min`, `max`) and `BADGE_CODE_TAKEN` (`username`).
  `docs/modules/badge-permissions.md`, "The badge is a credential".
- **The licence works on one physical machine.** The ID of a machine is made of its hardware: the UUID of the PC and the serial of its motherboard; the serial of the system
  disk in the place of one that proves nothing ("To be filled by O.E.M.", all 0). Before, two values of Windows, the same on every PC cloned from one disk. A
  read that fails is tried again and never makes another ID; meanwhile a valid licence goes on. The licence file has a version (2), signed;
  **the ones of before are refused** (`OLD_FORMAT`). New statuses `OTHER_MACHINE`, `OLD_FORMAT`, `BAD_SIGNATURE`, `MACHINE_UNUSABLE` (before, all "expired"); the refusals of
  an upload are coded (`LICENSE_...`), an expired file is refused too. The signed file counts, no longer the columns of `license_record`: a date changed in the
  database changes nothing. `GET /license/status`: `machineState`, `machineSources`, `machineDiskSerial`. The key of the sign-ins follows the ID: a new one at the first
  start, everybody signs in again once. `LicenseGenerator`: same arguments, a file named after the company and the machine, never written over. `docs/modules/licensing.md`.
  After its review (2026-12-29): **an ID that is not the one of the licence in place is read again every minute**, and the licence is valid again by itself, without a
  restart, when Windows had answered badly at its start (a really different machine stays refused); the start waits 60 seconds in all for Windows, never more; a
  system disk Windows cannot name (mirror, dynamic disk) counts as a disk that proves nothing, the one good value alone is the ID; more factory values in the lists
  (`11111111-2222-...`, `00112233-4455-...`, one byte repeated, "Type2 - Board Serial Number", "Unknow"), before any licence is given; **the packaging of the two WARs
  fails without `license/public_key.pem`**, and a WAR without it has its own status `KEY_MISSING`, never "signature"; the upload is one transaction; the signature is
  checked with a JSON mapper of `LicenseFile`'s own; `LicenseGenerator` keeps a local register (`licences-given.tsv`, not in git) and warns, without refusing, of an ID
  already given to another company.
- **The badge scan history is read by `POST /badge/scan-history`**, no longer by GET: the code searched is in the body `{badgeCode}`, never in an
  address. Same right, same filters.

### Fixes
- **A refused sign-in says why by a word**: `POST /login` answers 403 with `reason` beside `code` and the English `msg`, `WRONG_CREDENTIALS`
  (a wrong login, a wrong password, an inactive account: one answer, it never says which of the two) or `HEAD_OFFICE_CASHIER`. The login
  page showed the English sentence under a French title; it now says it in the screen's language. `docs/modules/sign-in.md`.
- **Docs: the landing page of a role without the home page's right** (front only, `docs/frontend.md`): one rule, `read:home` asked by the
  store's home page, no redirect loop. No change in the back end: ADMIN and RESPONSIBLE hold `read:home` since their creation.
- **The store's home page no longer shows the day's amounts to everybody**: `GET /admin/dashboard/today` follows the rule of "Voir montants
  session" (`SessionAmounts.dayHidden`), as Caisse en direct. Without the right, while a session of the day is not finally closed, the sales
  and returns amounts are sent null with `amountsHidden: true`; the numbers of tickets and returns stay. With the right nothing changes, and
  the headoffice home page does not change. `docs/modules/cash-sessions.md`, "Amounts hidden".
- **RFID: the refusals about the POS machine of a request have a code and their values** (unknown address, inactive machine, machine
  without a reader, inactive reader; `RfidException`, `{"error", "reason", "code", "params"}`, and `code`, `params` in
  `GET /rfid/my-machine`), so the front shows them in French, English and Arabic; the English message stays. The page "Postes de caisse"
  showed "The POS machine 'X' has no RFID reader." on a French screen. `docs/modules/rfid.md`, "Refusals with a code".
- **The POS search by article asks SQL Server for 1 MB of memory, no more 66.7 MB** (it used 1): on a server short of memory it waited
  seconds for them. The articles and the items without a number are asked in two statements; same articles, same order, same speed, no
  hint, so every version of SQL Server takes it. `docs/modules/pos-variants.md`, "Memory of the search".
- **The ticket details of the headoffice**: each line has its seller and the name of its promotion, as in the store (only the promotion's code
  before). The seller was already received (3.7.0); the name is sent by a 3.13.0 store and kept in `ho_ticket_line.promotion_name`. Tickets
  received before, and those of an older store, show the code as before.

### DB script
- `db/3.13.0/update.sql`, section `users-from-headoffice`: at the headoffice seven tables (`ho_role`, `ho_role_right`, `ho_user`, `ho_user_store`,
  `ho_user_list`, `ho_user_change`, `ho_user_report`) and `ho_store.owner_users`; everywhere five columns of `user_account` and `app_role.head_office_key`, empty.
  After the review: `ho_user.off_now`, and `ho_user.password_number` and `user_account.head_office_password` as `bigint`; a database that ran
  the section before gets them by guarded statements (run the script again).
- `db/3.13.0/update.sql`, section `zen-choice`: the choice taken out of `item.variant_description`, where it ends with the item's own
  `choice_description`, on a store and on a headoffice.
- `db/3.13.0/update.sql`, section `ho-line-promotion-name`: the column `ho_ticket_line.promotion_name` (headoffice only).
- `db/3.13.0/update.sql`, section `pos-variants`: the index `ix_item_pos_article` on `item (name, nav_item_no)`, for that search.
- `db/3.13.0/update.sql`, section `ho-company-info`: the tables `ho_company_info` and `ho_company_info_report` (headoffice only). Run the script again on
  a headoffice already at 3.13.0.
- `db/3.13.0/update.sql`, section `release-notes` (French, written again at each run), completed at the final merge: the company information
  of the stores, the three rules of the drawer with the settings of the stores, the users and the roles with their two ways to switch off
  and the list held, the licence (a new one for each machine), the home page's amounts, the landing page, the RFID messages.
- `db/3.13.0/update.sql`: the version check (3.12.0 / 3.13.0), a `release-notes` section and `APP_VERSION` 3.13.0.
  One script for the whole version: a step that needs the database adds its section there, never a file beside it.

### Config
- `user.enabled` (headoffice, false) and `ownership.users` (store, `LOCAL`), both in the reference files.
  `configs/customers/parafendri-headoffice.properties` has `user.enabled=true` (the page is shown); ParaFendri's store file has no
  `ownership.users` line: its stores keep their own users until it is added. The records of the installations follow
  (`configuration-keys.txt`: the key at ParaFendri's headoffice; `installation-beans.txt`: its four classes of `headoffice.storeuser`, 87 to 91).
- `companyinfo.enabled` of a headoffice, off by default (`GET /config` `storeCompanyInfoEnabled`): without it no page, no right, no address, nothing
  sent. No line in a store.
- `configs/customers/parafendri-store.properties`: promotions, loyalty, payment methods and sellers from the headoffice, RFID, warranties,
  communication and the choice of the customer in the POS off, the headoffice's address in its Tomcat form (`/zsretailws`).
  `parafendri-headoffice.properties`: the payment methods, the sellers, the settings and the company information of the stores
  (`companyinfo.enabled=true`), the new promotion offers on. `docs/deploy-note.md` has the
  upgrade from 3.12.0 and the scripts to run from each version since 3.6.0.

### Build
- Version 3.13.0 in every pom; the configuration keys record (`configuration-keys.txt`) says `app.version=3.13.0`.

## 3.12.0 — closed 2026-12-26 (branch `release/3.12.0`, tag `v3.12.0`, opened from tag `v3.11.0` on 2026-12-22)

### What 3.12.0 brings, by topic
Asked by ZEN:
1. **A discount percentage per item.** Imported from Excel at the headoffice (a percentage or a new price, from a day, to another or
   permanent) with a preview, its history and its cancellation, and sent to the stores. Shown on the item card and in the lists.
   Hidden without `itemdiscount.enabled=true` at the headoffice.
2. **The best price between promotions.** At the same level and priority, the customer pays the lowest amount; the order of the
   scans no longer changes the total. The priority is still first.
3. **New promotion offers**: the progressive promotion (2nd piece at 10 %, 3rd at 30 %...), an amount per piece, an advantage on a group
   of articles (N of A; A + B; a ticket that reaches an amount). **Hidden without `promotion.new-offers.enabled=true`.**
4. **Managed from the headoffice**, three functions, each hidden by default: the payment methods, the General setup of the stores
   (36 settings), the sellers and their cards.
5. **Speed with a large catalogue**: the POS search, the items list, the creation of a store.
6. **The first choice is no longer written in the description** of a variant.

Security:

7. **The sign-in.** Each installation has its own key; a sign-in ends after 10 hours without activity; a user switched off or whose
   password changed is refused at once. `admin` and `responsible` replace the password given at the installation.
8. **The rights of the API.** Every address that changes something has its right in one list. The default only writes in the log.

Corrections:

9. **The POS and the payment page**: "Paiement" and the payment wait for the last calculation; a held ticket keeps its promo codes; a
   manual ticket discount in % follows the total; the fiscal stamp changed while a ticket is open; a page too old cannot save.
10. **The return of a ticket with a ticket discount** gives back what the goods were paid, without a part of the fiscal stamp.
11. **The credit of an exchange** is no longer a false shortage at the closing.
12. **The promotions report** counts the free pieces, and its turnover no longer has the fiscal stamp.

### Before deployment (a database at 3.11.0)
In order, in detail and with the prices that change: `docs/deploy-note.md`, "Upgrade from 3.11.0 to 3.12.0".
1. **The script before the WAR**, on each installation: `db/3.12.0/update.sql` (sqlcmd `-I -f 65001`; in SSMS open it as UTF-8), then the 3.12.0 WAR of
   the installation's type and the 3.12.0 front, together. It stops, changing nothing, while `APP_VERSION` is not 3.11.0 or
   3.12.0. **A database that already received an early 3.12.0 must run it again before the new WAR.** It may run any number of times.
2. **The headoffice first, then every store.** A store still on 3.11.0 does not receive the discounts per item nor the new
   promotion offers and sells without them; updated, it receives them at its first heartbeat.
3. **In a store, the store closed**: a cart in progress is lost; a held ticket is kept. Then **every POS page reloaded (F5)** before the
   first sale: a page of 3.11.0 cannot save a ticket any more.
4. **Everybody signs in again once**, and `admin` and `responsible` may have to choose a password: tell the customer before.
5. **Some prices change with no setting touched**, most of them down, a few up: tell the cashiers.
6. **No line to add for an ordinary customer.** Everything new is hidden or off until its line is written. Never
   `signin.factory-passwords=true` at a customer's.

### Carried to the next version
Detail: `docs/roadmap/open-points.md` (branch `release/3.13.0`).
- A table's bill split right after a quantity was changed pays the quantity saved before: to correct before any customer uses tables.
- "Failed to load report." in English only on four reports; "Licence requise, Non activée" shown when the server does not answer.
- A line whose pieces are all free goes to the ERP with a second line of quantity 0: to check with Business Central.
- A headoffice database restored from a backup: the stores do not follow by themselves.

The steps in detail:

### Features
- **Linked offers, back end** (topic 4b): "for N pieces of A, one piece of B free or at a percentage", A and B each a list of
  articles, ERP item numbers, familles, sous-familles, sections, catégories or divisions. A new kind of promotion (scope
  `LINKED`, type `LINKED_OFFER`, its articles in `parts`, `giftLabel`), public only.
  Given once the cart is priced: one piece of B per N of A, repeated; a piece is never both bought and given (A and B the same
  group, N = 2, -50 %: 60 + 40 + 30 pay 115, 6 pieces at 60 pay 300); the gift is the cheapest piece of B (60 + 40 of A, 80 + 50
  of B at -50 %: 205), never on a line an "N+M", a progressive promotion or a "buy A, get B" has; a discount typed by hand on
  the cheapest piece: no gift, and the answer says it; a piece whose own price is lower keeps it and the offer is used. A free
  gift takes no discount away from the other pieces of its line (3 at 100, a member at -20 %, one free: 160, on one line or on
  several), nor does a gift at a percentage (3 at 100 with 20 %, one at -50 %: 80 + 80 + 50 = 210, a member's or a
  convention's price too: the line then counts for the card's limit and keeps the convention at the save). The
  cart's answer says the gift on its line (`giftQuantity`, `giftPercentage`) and what each offer did (`linkedOffers`). The
  sale save prices such a ticket again (409 `PROMOTION_SALE_PRICE_CHANGED`), a table's bill with one is paid at once. Refused
  at the save: 400 `PROMOTION_LINKED_PART`, `PROMOTION_LINKED_BENEFIT`, `PROMOTION_LINKED_NOT_ALLOWED`. A store below 3.12.0
  never receives one from its headoffice. Nothing moves without one: the recorder is byte for byte the same, no query added to
  a cart (`docs/modules/promotion.md`, "Linked offers").
- **"A + B gives C free", back end** (topic 5): a linked offer with a second list to buy (parts `BUY_2`): one piece of A and
  one piece of B, two different pieces, give one piece of C, free, once per ticket. 100 + 80 + 30 pay 180, with another piece of
  C at 10: 210, without B: 130; a polo at 40 (in A and in C) + trousers at 80 pay 120, and still 120 with a belt at 30 (C); the
  ticket's promotion after it (10 %: 162). The gift as for every linked offer: the cheapest piece that leaves A and B
  complete, never on a held line, lost to a typed discount on it. Free only (400 `PROMOTION_LINKED_BENEFIT` otherwise).
- **"The ticket reaches an amount, one piece of B free or at a percentage", back end** (topic 4a): a linked offer without
  articles to buy, with a `minimumAmount`, once per ticket. The amount is the server's sum of what the lines pay without the
  piece given nor the stamp, before the ticket's promotion. For 200: 120 + 90 + B 30 pay 210; 120 + 60 + B 30 pay 210 without
  gift; 175 + B 30 + B 20 pay 205. After every other linked offer, and each offer given keeps its amount on the final ticket.
  What is missing is told (`linkedOffers[].missingAmount`), as in the promotions of an article (`AMOUNT_NOT_REACHED`). A line with
  a typed discount counts for what it pays: the till sends `manualDiscountAmount` with `manualDiscount` on the cart's line. The
  form's example knows it (`docs/modules/promotion.md`, "Linked offers"). No DB script.
- **For the screens of the linked offers**: `linkedOffers[].keptOwnPriceItemId` and `keptOwnPriceItemName` (the article that kept
  its own price); `secondCondition: true` on the row of an offer "A + B gives C" in "the promotions of an item"; the ids and names of
  articles, and the names of ERP numbers, by list, `POST /item/names`, read only, a logged user; `missingAmount` on the row
  `AMOUNT_NOT_REACHED` of a store's promotions of an item, which now price a ticket of one line with these offers, as the cart does; the event log names a linked offer "Avantage sur d'autres articles" (`docs/modules/promotion.md`).
- **The new promotions in the lists and the reports, back end**: the promotions list has a filter `kind` (`PROGRESSIVE`,
  `LINKED`); a linked offer is found by the filter "by article" and by "the promotions of an item" (`linkedParts`: the parts that
  name it); `GET /admin/headoffice/store-options` says the stores too old for these kinds (`promotionKindsIgnored`), before the
  first save; the form's example knows a linked offer (`kind` `LINKED`, the price and the part of each piece); the event log
  names a progressive promotion and a linked offer in words, their steps and their articles too; the promotions report says
  their kind (`promotionKind`). No amount moves (`docs/modules/promotion.md`).
- **A return without the gift: a new till right** (`RETURN_WITH_GIFT`, `till:return-with-gift`): on a ticket that holds the
  gift of a linked offer, the return or the exchange of any other line asks it while a gift is not returned (403
  `TILL_RIGHT_REQUIRED`, the badge's grant as `giftGrant`). ADMIN and RESPONSIBLE, not the cashier
  (`docs/modules/badge-permissions.md`, "A return without the gift").
- **A fixed amount per piece, back end** (topic 4c): a promotion's fixed amount is taken once for the line, as before, or, with
  `discountPerPiece`, on each paid piece of the line: 3 x 20 with 5 off pay 45 per piece, 55 once for the line. A quantity not
  whole in proportion, never more than the line pays. Compared in money as any fixed amount: against an ERP discount, between
  equal promotions, with the remise supplémentaire (15 then 20 % of 45: 24), for the members and a convention, "from N pieces".
  The answer stays one amount for the line (`discountAmount`), with `discountAmountPerPiece` for the screen. Kept by the save
  on a fixed amount only; refused on the whole ticket and with an article given (400 `PROMOTION_PER_PIECE_KIND`, `kind` `CART`
  or `CROSS_PRODUCT`); locked once used. The sale save prices such a ticket again and refuses a larger discount (409
  `PROMOTION_SALE_PRICE_CHANGED`). A store below 3.12.0 never receives one from its headoffice (`storesTooOld`). Nothing moves
  without it: the recorder is byte for byte the same, no query added to a cart pass (`docs/modules/promotion.md`, "A fixed
  amount per piece").
- **The progressive promotion, back end** (topic 3, B): a percentage per piece by the piece's number, "2:10;3:30;4:40" (the 2nd
  piece at 10 %, the 3rd at 30 %, the 4th at 40 %), then a new cycle or the last percentage kept. The pieces are counted over all
  the lines of the target, the cheapest pieces get the highest percentages, each line gets one amount: 100 / 80 / 60 / 50 pay 244,
  4 x 100 pay 320, a fifth piece at 40 pays 293 (a new cycle) or 268 (the last % kept). A new kind of promotion
  (`PROGRESSIVE_DISCOUNT`, a quantity promotion), public only (refused for members, a convention, with a remise supplémentaire,
  on the ticket, with an article given); every piece from the 2nd to the last one has its step, 0 allowed
  (`PROMOTION_STEPS`, `PROMOTION_STEPS_KIND`). It follows the rules of the best price: a line leaves it for its item's own
  discount, the ERP's, an equal promotion, the member's or the convention's price when the cart then pays less. The sale save
  prices such a ticket again and refuses a larger discount (409 `PROMOTION_SALE_PRICE_CHANGED`); a table's bill with one is paid
  at once (409 `PROMOTION_SALE_SPLIT`). A store below 3.12.0 never receives one from its head office (`storesTooOld`). The
  return, a held ticket, the receipt, the reports and the ERP export take the line as one with a fixed amount. Nothing moves
  without such a promotion (the recorder: every answer and every query count the same), no query added, the worst cart built
  120 ms (`docs/modules/promotion.md`, "The progressive promotion").
- **A discount percentage per item (ZEN), step B1**: the table `item_discount` (an ERP item number or an item code, a percentage
  with 8 decimals, its dates) and the price calculation. It works with `pos.pricing.enable-sales-price-group` off, as a discount read
  from the ERP: the better one between it and a promotion, a tie keeps the item's
  (`docs/modules/pricing.md`, "A discount per item").
- **The discounts per item at the head office (ZEN), step B2**: imported from Excel (a percentage or a new price with VAT, by ERP
  item number, item code or barcode; add or replace; from a day, to another or permanent), with a preview, its complete result in
  Excel and a confirmation; set or removed for one item; the history of the changes, per change and per item. The item's price is
  never changed. API `/admin/headoffice/item-discounts`, right `write:admin-item-discounts`.
- **The discounts per item in the stores (ZEN), step B3**: copied down to every store whose promotions are the head office's, in force
  and planned, within a heartbeat (3 minutes): a planned one starts by itself, the head office reachable or not. A discount waits for
  its item: a new variant of an ERP number has it at once. The store only reads them. A customer without such discounts, or an older
  head office: no request (`docs/modules/head-office.md`, "The discounts per item in the stores").
- A discount per item lowered or removed while a cart is open: the sale, the hold, the held ticket or the exchange is refused with 409
  `ITEM_DISCOUNT_CHANGED` and the lines concerned, for the till to price the cart again; no right is asked any more. With
  `pos.pricing.enable-sales-price-group` on, as before. Each refusal is one event of the store's log, `ITEM_DISCOUNT_CHANGED`
  (Notable): the items with the old and the new percentage.
- `GET /admin/headoffice/item-discounts/stores-without`: the active stores that will not receive the discounts, and why.
- **Who has the latest discounts per item (ZEN)**: a store's heartbeat says the last change it has, the head office keeps it with its date;
  `GET /admin/headoffice/item-discounts/stores` for the Stores page (received since when, waiting, too old, decides itself). Nothing is
  said nor read where there are no such discounts. **DB**: section `item-discount-stores` of `db/3.12.0/update.sql`, two columns on
  `ho_store`: run the script again on a head office that already has 3.12.0; a store gets nothing.
- **The discounts per item on the store's screens (ZEN)**, read only: `GET /item-catalogue` gives each line its discount and takes the
  filter `discount` (WITH, PLANNED, WITHOUT; the Excel export too), `GET /item-catalogue/filters` says `withItemDiscounts` only where the
  store received some, `GET /item-catalogue/discounts/{itemId}` gives the card's tab. A store has no call that writes one. Without any, the
  same statements and answers as before.
- The history of the discounts per item names the item of a change made by hand (`code`: one item number, or one item code). A cancellation
  says how many variants of an item number keep a discount of their own (`variantsKept`, in the answer for one number, on each line of a
  whole change): they were never touched, only the text said "all the variants".
- The head office's Items list and card: the discount in force and the planned one, the filter `discount`. The card says for each
  variant whether its planned ones are its item number's (`plannedFromItemNumber`).
- The switch `itemdiscount.enabled` of a head office, off by default; `GET /config` `itemDiscountEnabled`. Off: the management of the
  discounts per item is hidden and its API answers 404; the discounts there go on applying and being sent to the stores (one WARN at
  the start). ADMIN gets `write:admin-item-discounts` only when it is on.
- A change of the discounts per item can be cancelled: a planned one of one code (`DELETE /item/planned`), or a whole change of the
  history, started or not (`POST /changes/{id}/cancel`), each with its preview. Every code gets back exactly what it had just before:
  the end date of the percentage before, the own rows of the variants, the planned ones a REPLACE had deleted. Refused with the codes
  when one was changed again since; all or nothing (`docs/modules/pricing.md`, "The cancellation"). Its answer counts the codes
  that have a previous percentage again (`codesBack`) and the ones that have none (`codesNone`).
- "Buy N, get M free" against such a discount: the lowest total for the customer, no longer always the offer. Only the lines that
  gain leave the offer ("2 + 1", X at 100 with 10 % x 3 and Y at 20 with 50 %: 210, Y at its percentage and one X free; not 280):
  every way they may leave is tried, as many as the size of the cart allows in the time. The order of the
  lines changes no total, a "buy A, get B" in the same cart included. The hint "one more piece is free" is sent only when that piece
  would be free. The offer still always wins over an ERP discount. A line leaves the offer for its own discount, never for a wider promotion
  (`docs/modules/promotion.md`, "A free promotion against a discount per item").
- **"Buy A, get B" takes no discount away from the other pieces of B's line**, one rule with the linked offers. A free gift, 3 pieces at 100,
  a member at -20 %: 160 (200 before); one piece at -50 %, 3 pieces with their own 20 %: 210 (240 before). A member's or a
  convention's price counts too; the convention's line stays under the convention at the save. Amounts only go down, only where B's
  line has several pieces and a discount of its own; the list: `docs/deploy-note.md`.
- "Buy A, get B at a percentage or an amount" when B has such a discount: the one that gives more money on B's line, a tie keeps the
  item's, never both on one piece. The back end decides: B's price is in `lineResults`, 0 piece in `entitledByItemId`; a till of 3.11.0 is right
  with it. When the item's wins, a member's or a convention's price may reach the line. An ERP discount is compared the same way.
- An item in clearance: its discount percentage is off the public price, the customer gets the better of the two prices, never both.
- `POST /price-calculate/explain`: `itemDiscount`, the item's own discount in force, its dates, whether it is the line's.
- **The best price between promotions (ZEN), step 1: the ticket promotion.** Between equal priorities the lowest amount to pay, no longer
  any percentage before any amount: 200 with 10 % and 30 off is 170. The fiscal stamp is no longer in its percentage nor in its
  minimum amount: goods 100, stamp 1, 10 %: 91.000, not 90.900. The till sends the same total as before, an older one is right too
  (`docs/modules/promotion.md`, "The best price between promotions").
- **The best price between promotions (ZEN), step 2: a fixed order.** The order of the lines never changes the total any more, nor the
  order the promotions are read in. A free piece goes to the cheapest piece VAT included (it was before VAT), then to the smallest item id: "1+1"
  with 107 and 119 pays 119 in both orders. Between two promotions alike, the smallest id.
- **The best price between promotions (ZEN), step 3: percentages, amounts and "Remise supplémentaire".** At the same level and priority, the
  line pays the lowest amount, from the scan on, no longer any percentage before any amount: at 100 with 10 % and 30 off, 1 piece
  is 70 and 4 pieces are 360; 40 % then 50 % is taken over 50 %. The priority is still first.
- **The best price between promotions (ZEN), step 4: "buy N, get M free" against the others.** At the same level and priority the cart
  pays the lowest total, line by line: 3 at 100 with "2+1" and 10 % is 200, no longer 270; "1+1" and 30 % on 100 + 100 + 20 is 114. A
  line may leave the offer for its item's own discount or for an equal promotion, never for a wider one nor a lower priority: 5 at 100
  with "4+1" on the item, its own 5 % and 30 % on the famille is 400. A piece paid for the offer has no other discount.
- **The best price between promotions (ZEN), step 5: "buy A, get B".** Decided by the back end against all of B's prices: its own
  discount, its promotion, the member's and the convention's price, a "buy N, get M free" (never both on one line). B at 100 with 25 % and
  the offer -50 %: 50. One offer per item B: the highest priority, then the lowest amount. B on two lines gets the offer once, no longer
  twice. The answer of the cart pass holds it in `lineResults`; `crossProductAdjustments` is for the messages, 0 piece to apply
  (`docs/modules/promotion.md`, "The best price between promotions").
- **The best price between promotions (ZEN), step 6: checked on drawn carts** against a calculator written apart from the engine. No query
  more for an offer the cart does not use; 60 lines and 12 offers under 300 ms. Nothing changes in the prices.
- **The best price between promotions (ZEN): no fixed limit of 200 ways any more.** Lines that share no promotion are worked out apart
  and the ways tried follow the size of the cart (12,000 for 5 lines, 1,000 for 60). Of 750 carts with many equal promotions, 24 paid
  up to 200 TND too much, none now. A line that leaves a "buy N, get M free" is counted right for the next promotion: before, some
  pieces were forgotten in rare carts. Faster too (`docs/modules/promotion.md`, "How many ways a cart tries").
- **The best price between promotions: a line at an ERP price or discount follows the same rules.** The choice between promotions was
  apart for these lines (an equal percentage first, never out of an offer). Now the level, the priority, then the lowest amount: 2 X
  and 1 Y at an ERP price of 100, "2+1" on both and 10 % on Y: 200, no longer 290. As before: the ERP discount against a percentage or
  an amount, the better of the two; free pieces win over it. Against a "buy A, get B" at a discount it is now compared as the item's own
  discount: B at 100 with the ERP's 20 % and the offer -50 % is 50, no longer 80.
- **The promo codes typed are sent with the ticket** (`appliedCodes`: the sale, the hold, the held ticket saved again or paid, the
  exchange's sale, the split bill): a code that no line carries counts in the check of the member prices, so a right price is no longer
  refused with `MEMBER_SALE_PRICE_CHANGED`. The engine checks each code itself. A table's ticket discount with a code is now shared
  when the table is paid in parts. A till that sends none: as before (`docs/modules/promotion.md`, "The check at the save (B4)").
- **The free pieces of a "buy A, get B" are saved under the offer**, on a B line that has a promotion of its own too (`freePromotionId`
  on the sale's lines, the price answer's own): they were under B's promotion in the promotions report. The paid pieces keep theirs.
  A till not updated: as before.
- **The best price between promotions (ZEN): a line with a discount typed by hand.** The till says it (`manualDiscount` on each line of
  `POST /price-calculate` and `/price-calculate/cart`, optional): the line gets no promotion, no free piece and no offer, is not counted in a
  "buy N, get M free", still counts as A in a "buy A, get B"; the free piece goes to another line. Left out: as before. The right to
  give a manual discount is checked at the sale as before, whatever this field says.

- **The best price between promotions (ZEN): large carts.** One "buy N, get M free" and items with their own discount, 13 lines and more: the
  lines that complete a group of N + M pieces are worked out together. 23 lines, "2+2": 2,316, not 2,450. No more time.
- **`crossProductAdjustments` of the cart pass holds its two messages only**: `promotionId`, `promotionName`, `promotionCode`,
  `benefitType`, `getItemId`, `getItemName`, `inCart` (new), `freeQuantityAvailable`. The pieces and amounts per item, at 0 since step 5, are
  gone: what an article pays is in `lineResults`.
- **A POS page too old cannot save a ticket any more** (`PosPageGuard`: the sale, the hold, a held ticket saved again or paid, the split
  bill, the exchange). The page says its number in the header `X-Pos-Page-Number`, apart from the version; without it, or below the
  minimum (`PosPageNumber.MINIMUM`, 1), 409 `POS_PAGE_OLD`, nothing written; equal or higher, it passes. The text is in French, English
  and Arabic at once: the page of before 3.12.0 shows it as it is. No query. `GET /config` says the minimum (`posPageMinimum`, null on a
  head office). **Raised by hand, only when an older page would give wrong prices or save wrong data**: a correction of the front alone or
  of the back end alone blocks nobody (`docs/deploy-note.md`, "The page number").
- **A calculation that fails and blocks the payment is in the back end's log** (level ERROR), so that support finds the cart: the error, the user,
  the POS's address, the cart's id (the event log's), the held ticket, the total, the promo codes and every line. Failed in the back end: with
  its trace. Never arrived (no network, no answer in time, an error of the page): said by the page, as soon as the network is back
  (`POST /price-calculate/failed`, any logged user, nothing saved, no query). Search "Payment blocked at the POS".

- **The sellers managed from the headoffice (ZEN), back end**, hidden by default: the headoffice creates the sellers, chooses their stores (every
  store, or one or several) and makes their cards (`VND-900001` and after). Nothing leaves before the list is validated; then each store has its
  own whole list within a heartbeat. Same code and same name: taken over with his history and a new card; same code, another name: not
  applied, shown at the headoffice; absent from the list: inactive, never deleted. A list that leaves a store without an active seller while
  one is mandatory is refused there. The store only consults (409 `SELLER_HEAD_OFFICE_DECIDES`); offline it keeps its last list; back to
  `LOCAL` it keeps it and edits it. API `/admin/headoffice/sellers` and `GET /sellers/head-office-state`, rights
  `read:admin-headoffice-sellers` and `write:admin-headoffice-sellers`, events `SELLERS_RECEIVED` and
  `SELLERS_REFUSED`, a history at the headoffice (`GET /history`: who changed what). The same name:
  capitals, accents and extra spaces apart. A store back to `LOCAL` never makes a card from `VND-900001` on.
  A card number given once is never given again, in a store and at the headoffice (new card, seller deleted or taken over): the last one is
  kept in the existing `number_counter` and `ho_number_sequence`, series `VND`, no script; past `VND-900000` a store refuses
  (409 `SELLER_NO_CARD_LEFT`;
  `docs/modules/sellers.md`, "Sellers from the headoffice"). A store without the line is unchanged.

### Enhancements
- **The first choice is no longer written in the variant description (ZEN)**: "Taille STD / Gris" instead of "Taille STD / Gris /
  Premier choix", at the till, on the tickets and in the lists. Recognised by its code and its description together, any case and
  spaces: 001 "Premier choix" (own stores), 01 "1er Choix" (franchise), built in the connector, no configuration key. Any other
  choice stays written; the choice's code and description stay on the item (the "Choix" column and filter). A reprint of an old
  ticket shows the new text. EMTOP, Happyness and ParaFendri do not change (`docs/modules/erp-sync.md`).
- **One item on several lines of a ticket: its pieces are counted together** (topic 3, step 0; Zein, 2026-12-25). As soon as a
  cart has two lines, the pieces are counted over all of them, even when they are the same item (two sellers, a bulk line): "buy
  N, get M free", "from N pieces" and the progressive promotion. Before, a cart that held one item only priced each of its lines
  alone (rule 6a of 3.1.0). **Amounts that move**, only on a ticket of one item on two lines or more: "2+1" on lines of 2 and 1
  pieces at 100 pays 200 (300 before), "from 3 pieces, 10 %" 270 (300), the progressive promotion 2:10, 3:30, 4:40 on 2 + 2
  pieces 320 (380). Some go **up**, for one reason: the lines reach together a promotion that comes before the one each had (on
  the item before on every item, a higher priority, an "N+M" before an ERP discount): "2+1" on an item with an ERP discount of 40 %
  pays 200 (180 before), 5 % from 4 pieces on an item at 60 with 30 % on everything, lines of 1 and 3 pieces, 228 (168); as one
  line of all the pieces does, never more. Such a cart is priced as the same lines in a cart with another item. The price call of a line whose item is on another
  line too keeps that other line (it stood for both before): the line asked is the first of its item with the quantity asked. A
  cart of one line: nothing moves; without a promotion counted by pieces: the same answers and the same queries
  (`PromotionOneItemLinesTest`; `docs/deploy-note.md`, "One item on several lines of a ticket").
- **Linked offers, the order of the lines with a typed discount**: the cheapest piece is chosen by what the customer pays for it, the
  typed discount in it, then by a rule that never reads the place in the cart (A at 30, "3 of A, one A free", 2 pieces with 4 typed
  off and 2 without: 116 in any order, no gift, the article named; 86 in one order before). A piece of a dearer article that its typed
  discount makes the cheapest now keeps the gift from the others (80 with 40 typed and 50: no gift). The till sends
  `manualDiscountAmount`, as for the offers by amount.
- **The member's or the convention's price takes a line out of an "N+M" also when its ERP discount is as good**: 3 at 25, "1+1", the
  members' 40 %, the ERP's 40 %: 45 (50 before), 37.500 with the ERP at 50 %. Only a ticket with a member or a card, only less; the
  ERP discount alone changes nothing (50) (`docs/modules/promotion.md`).
- **A return of a part of a line that holds a gift at a percentage asks `RETURN_WITH_GIFT`** (3 x 60, one at -50 %, pay 150: 2 given
  back left the customer the reduced piece); the whole line does not. The same for an exchange and for a ticket of another store
  (`docs/modules/badge-permissions.md`).
- **"headoffice" in every French text**, instead of the word used until now: the events of the journal, the messages, the names of the
  rights in the events, the release note of 3.12.0, the exchange guide. No key, table or configuration line is renamed; the old
  events and the release notes of older versions keep their text. `HeadOfficeWordGuardTest` keeps the old word out.
- **The POS search is faster with a large catalogue**: 0.1 to 0.6 s of one processor for ZEN's 172,641 items (1.7 s before, spread
  over all of them: 3 s when the server was busy or short of memory). The same items in the same order. The scan is unchanged.
  Nothing is kept in memory: prices and discounts are read as before (`docs/backend.md`, "Speed with a large catalogue").
- The quick test before the search's LIKE (POS search, items list) is sent only for varchar columns under French_CI_AS or
  SQL_Latin1_General_CP1_CI_AS, where it was checked never to refuse an item the LIKE finds (every ZS Retail database today). On an
  nvarchar column it refused "Crème" for "creme": there, and under another collation, the LIKE alone is sent, the same items at
  the speed of before. The columns are read once per table (`SearchPrefilterColumns`).
- **The items list is faster with a large catalogue** (the head office's Items page, a store's Articles page and its Excel export): with
  ZEN's 172,641 items a page in 0.3 to 0.7 s (1.1 to 2.8 s before, over 8 s when the server was short of memory), the filter choices in
  0.3 s (0.5 s). The same lines in the same order; faster for a small catalogue too (`docs/modules/head-office.md`, "Fiches items").
- **A store with a large catalogue is created at once** (a head office whose items come from the ERP only; its point de stock changed too):
  the 345,281 records of ZEN's catalogue are prepared in the background, in blocks of 1,000 items (2 min 26 s in the request before, the
  other stores waiting). It goes on by itself after a restart, no record twice. Until the end the store receives nothing of the
  catalogue, never a part of it; `GET /admin/headoffice/stores` gives `cataloguePreparation`. 1,000 items or fewer: in the request, as
  before. The changes of many codes (this, a data import, the images) are written 4 times faster (`docs/modules/head-office.md`, "A
  store's catalogue prepared in the background").
- `GET /item-barcode` alone, every barcode in one answer (over a minute with ZEN's 172,641), is refused with 400: `/item-barcode/list`
  gives them by pages. No screen called it.
- The condition "soldés seulement / non soldés" of a promotion: soldé is now any discount before a promotion: the clearance price as
  before, a discount per item, or an ERP discount with `pos.pricing.enable-sales-price-group` on.

- A discount amount sent with an ERP's or an item's discount (SALES_PRICE, SALES_DISCOUNT) may not be more than that percentage of the
  line, nor a held ticket's percentage come back with a larger amount: refused, as an amount without its right. The tills never send
  one.
- The Excel file of the discounts per item: a formula never calculated (a file made by a program, never opened in Excel) is refused as
  "no value"; it was read as 0 and removed the discount. A 0 typed still removes it. The result in Excel says what to do with it, as
  the screen does.
- The Excel file of the discounts per item: a hidden first sheet is skipped, the first one the user sees is read.
- The event `ITEM_DISCOUNT_CHANGED` is named "Remise changée pendant la vente", as on the screen.
- The check of a ticket's discounts prices each line once, no longer twice (40 discounted lines: 40 calculations, not 80).
- `docs/deploy-note.md`: what to do for the discounts per item after a head office database is restored from a backup (the stores closed
  until the changes made after it have been given again, else their prices go back), and the Windows time zone of the servers and POS.
- The Excel file of the discounts per item is read as a stream and refused at line 20,001: a small file with 600,000 rows no longer
  takes 1.3 GB of the server's memory; a file made to block the server is refused at once.
- The cart pass is faster with several "buy A, get B", a member and a convention card: their choices are counted in the limit of the work
  (the worst drawn cart of 40 lines: 58 ms, 387 before). No log line at DEBUG per price tried any more.
- **The member's or the convention's price against a "buy N, get M free"** (topic 3, A2): a line a public "buy N, get M free" takes
  now leaves it for the price of a promotion for members or of the ticket's convention **when the cart then pays less** (goods for
  324.600 in a "2+1": 269.700 before, 227.220 with the members' 30 %); a tie keeps the public offer. Only a ticket with a loyalty
  member or a convention card may change, and it only pays less: on 2,000 drawn worlds, 320 of 8,436 such carts pay less, none
  more, and every answer without a member and a card is the same, queries included
  (`docs/roadmap/progressive-promotion-a2-amounts.md`). A cart too large for every way to be tried is settled as before too, and
  the lower total kept. No new query for a cart without them; the worst cart 101 ms (132 before on the same cart)
  (`docs/modules/promotion.md`, "The member's or the convention's price against a buy N, get M free").
- **The members' and a convention's promotions read once, no rule changed** (topic 3, A1): a ticket with a loyalty member or a
  convention card read one count, then its promotions level by level; it now reads them in that one query
  (`PromotionRepository.findActiveForMembers`, `findActiveReservedTo`) and matches them to the items in memory. No amount moves
  (the recorder: every answer of 2,000 drawn worlds the same), never more queries and fewer on a quarter of the carts with a member
  or a card; a cart without them reads exactly what it read (`docs/modules/promotion.md`, "The members' and a convention's
  promotions read once").
- **The promotion engine in several files, no rule changed** (topic 3, step 1): `PromotionCalculationService` (3,669 lines) is now the
  class the store calls and eight parts beside it (`PromotionReads`, `PromotionLevels`, `PromotionFreeOffers`, `PromotionCrossOffers`,
  `PromotionLinePrice`, `PromotionExplanation`, `PromoCodeCheck`, `PromotionRules`), every method moved as it was. Proven by a new
  tool of the store tests, `PromotionDrawnAnswersRecorder`: every answer of the engine on the two recorded data sets and 2,000 drawn
  worlds, with the count of each query, is the same byte for byte before and after; the time is the same
  (`docs/modules/promotion.md`, "The engine's files"; what comes next: `docs/roadmap/progressive-promotion.md`).

### Fixes
- **Security, the sign-in (step 1 of the rights of the API, `docs/modules/sign-in.md`)**: the key that signs the sign-ins was one word in the
  source, the same for every customer. Each installation now makes its own at its first start and keeps it in its database (`sign_in_key`); no
  log and no address gives it. **Everybody signs in again once after the update.**
  - A user switched off or deleted, or whose password was changed, is refused at the next action (401 with a code and a text); before, their
    sign-in went on for five months.
  - A sign-in lasts `signin.hours` without activity (10 hours; it was five months, 16 hours by badge) and is renewed while the user works (header
    `X-Sign-In-Token`). The head office offline changes nothing. A database that does not answer is 503 `SIGN_IN_NOT_CHECKED`, never a sign-out.
- **Security, the right of each address (step 3, `docs/modules/api-rights.md`)**: every address that is not a read has its line in one list
  (`api-rights.txt`): the right of the page that uses it, open and why, or closed. One guard reads it before the controllers, without any query
  more. **`apirights.mode=LOG`, the default, refuses nothing**: the log says who did what without its right, one line per user and address per day.
  `REFUSE` (403 `RIGHT_MISSING`) is ready and tested, not switched on. No new right, no role changed. A new address without its line fails
  `ApiRightsListTest`.
- **Security, the factory accounts (`docs/modules/sign-in.md`, "The factory passwords")**: a new store has the user `admin` alone, as a headoffice
  (no `responsible` nor `cashier` any more, no badge code in the log). `admin` and `responsible` still on the password given at the installation
  choose their own at their next sign-in with it: `POST /login` answers 403 `PASSWORD_CHANGE_REQUIRED` without a sign-in, `POST /login/password`
  replaces it; "Gestion" and the drawer refuse it too. `cashier` is not stopped: `GET /user-account` says who still has one
  (`factoryPassword`). No user takes one of these passwords any more. No existing user is changed. By badge: nothing changes.
- **Security, the images (step 2)**: `POST` and `DELETE /item-image/{type}/{id}` needed no sign-in at all; they need one and the right of the Articles,
  Familles or Sous-familles page. An unknown type is refused (400) before a folder is made. The reading stays open.
  `/company-info` is open without a sign-in for the reading only.
- **Security, the addresses nothing called are closed (step 2)**: the generic writes and reads of the tickets, their lines, the payments, the
  returns, the vouchers, the purchases, the sessions (and `POST /cashier-session/{id}/close`), the sales prices and discounts;
  `GET /findByField`, `/{id}/exists` and `/count` everywhere; the single ones listed in `docs/modules/sign-in.md`. Any signed-in user could
  use them. `_BaseController` opens no address any more, `_CrudController` does.
- **Security, General setup**: `PUT`, `POST` and `DELETE /general-setup` need the right of the page (`read:admin-general-setup`; a
  head office: `read:admin-headoffice-general-setup`), else 403. Before, any logged user, a cashier included, could change a
  setting. The reads stay open (the till). ADMIN gets the right at every start (`docs/modules/general-setup.md`).
- **Security, "set as default"**: `PUT /location/{id}/set-default` (the default location, the store's code at its head office) needs
  `read:admin-locations`, `PUT /customer/{id}/set-default` needs `write:admin-customers`, else 403. Before, any logged user, a cashier
  included. ADMIN gets both at every start.
- **The fiscal stamp changed while a cart is open at the till**: the ticket had the old stamp in its total and the new one in its lines
  (10.100 paid, lines 10.600). The sale, the payment of a held ticket and the ticket promotions now take the stamp the till says it
  counted, `taxStampAmount` (0 without one); the new one counts from the next ticket. Only an amount really in force is taken: the
  present one, or one that a change replaced in the last 24 hours (the settings' change log); for any other the server uses its own. A
  till that does not send it works as before.
- **A store created with a large catalogue is really prepared** (found on the screen test of 3.12.0): the hook after the save called Spring's
  own `resume()`, which does nothing, so the preparation never started; the same when the point of a store changed. The thread now also
  looks every minute for a store that waits, and a Java error is said in the log and on the Stores page like any failure, then tried
  again. Measured on ZEN's 172,640 items: saved in 0.2 s, prepared in about 40 s.
- **A return of a ticket with a ticket discount of an amount gives back what the goods were paid**, no longer a part of the fiscal stamp's
  share: goods 200, stamp 1, "30 off", paid 171: 170.000, not 170.149, in one return or in several. A ticket promotion in % sold before
  3.12.0, taken off the stamp too (180.900 paid): 179.900, not 180.000, and the return says 10.05 %. A ticket of 3.12.0 in % and a ticket
  without a ticket discount: as before. One place (`ReturnHeaderService.ticketFactor`) for the return, the exchange, a ticket of another
  store and the warranty ticket; `GET /return-header/ticket-details` sends it (`refundFactor`) to the return screen.
- **A held ticket, a table's ticket included, keeps the promo codes typed** (`sales_header.applied_codes`, in the answers of the held
  tickets and of the tables): before, they were lost and the ticket taken back was dearer (89.910 held, 99.900 taken back). They are
  applied again with the rules of that moment; those that won nothing are kept too. Cleared at the payment
  (`docs/modules/pending-tickets.md`).
- **Promotions report: the free pieces are counted**, at their value VAT included, under their promotion: a "buy A, get B free" was
  missing and a "2+1" showed 0.000. A ticket promotion's turnover no longer has the fiscal stamp in it (999, not 1,000). Read from the
  tickets already saved: nothing to run again.
  - A line whose pieces are all free under another offer no longer counts a ticket for its own promotion, which gave nothing. No amount
    changes.
- The hint "one more piece is free" is on the same line whatever the order of the cart (it was on the cart's last line, and could show or
  not with the order). No price changes.
- The refusal of an older POS page is short, "Rechargez la page (F5), puis scannez à nouveau.", in the three languages: a page of 3.11.0
  shows it for 3 seconds only, too short for the text of before.
- **An item's own discount raised or started while a cart is open** (15 % then 30 %): the sale, the hold, the held ticket or the exchange
  is refused as for a lowered one (409 `ITEM_DISCOUNT_CHANGED`, `raised: true` on the line), no longer sold at the old price without a
  word. A typed discount and the lines of a "buy N, get M free" are not concerned (`docs/modules/pricing.md`).
- **The credit of an exchange is no longer a false shortage** (since 3.7.0; found on the screen test: three exchanges, 209.700). It was
  expected like a paper voucher and nobody can count it. The payments marked `exchangeCredit` leave the expected amount and the difference:
  session details, Sessions list and its filter, "Écarts de caisse", CONTRÔLE of the tickets X and Z, system amounts shown at the count, and
  the sessions of the headoffice (the copies already received too). They stay shown as an information. A paper voucher does not change.
  `GET /cashier-session/current/methods-not-counted`: "Bon de Retour" is not asked at the closing of a session with only exchange credits.
  Nothing sent to the ERP changes, no session is rewritten: those already closed show the right difference
  (`docs/modules/cash-sessions.md`, "The credit of an exchange").

### Config
- `ownership.sellers` (`LOCAL` by default; a store: `HEAD_OFFICE`), and `seller.enabled=true` now shows the sellers of the stores on a
  headoffice (it did nothing there but a WARN): a headoffice file that already has the line gets the page.
- `signin.reset-admin=<value>` (store and head office, absent by default): a forgotten password of `admin`. At the next start the user has the
  installation's password again, is active, and chooses a new one at the sign-in; each value works once; said in the log and the Journal.
- `signin.factory-passwords` (store and head office, false by default): true keeps the passwords given at the installation, on a developer's machine
  only. Nothing to add to a customer's outside file.
- `apirights.mode` (store and head office, LOG by default, or REFUSE): the rights of the API. Nothing to add to an outside file.
- `signin.hours` (store and head office, 10 by default, 5 to 744): the hours without activity after which a user signs in again. Nothing to add to
  an outside file.
- `promotion.new-offers.enabled` (a store and a headoffice, `false` by default): the progressive promotion, the linked offers and the
  amount per piece may be created and changed. Off, their save is refused (400 `PROMOTION_NEW_OFFERS_OFF`, `kind`), but the one that
  only deactivates them; their deletion is accepted. `GET /config` `promotionNewOffers`. Never read by a price, a sale, a return nor by a
  store that receives them from its headoffice (`docs/modules/promotion.md`, "The switch of the new offers").
- `itemdiscount.enabled` (head office only, `false` by default): `true` in `configs/customers/zen-own-headoffice.properties`. **A head
  office that uses the discounts per item adds the line to its outside file.** A store does not need it.

### DB script
- Section `zen-first-choice`: the first choice taken out of `item.variant_description`, by the connector's rule, on a store and on
  a headoffice, **the headoffice first**. **A database already at 3.12.0 runs the script again with this WAR**: without it the next
  full import writes every item again. Can be run again; nothing for a customer without variants.
- Section `admin-reset`, the table `admin_reset` (store and head office): the values of `signin.reset-admin` already used. A database that already
  has 3.12.0: run the script again, or let the application make the table at its start.
- Section `sign-in-key`, the table `sign_in_key` (store and head office). The application writes its one row itself. A database that already has
  3.12.0: run the script again.
- Section `promotion-linked`: the table `promotion_part` (the articles of a linked offer: to buy, the gift) and the column
  `promotion.gift_label`, empty for every promotion of before. On a store and on a headoffice, before the WAR.
- Section `return-with-gift-right`: `till:return-with-gift` for the roles ADMIN and RESPONSIBLE of a store, the first time
  only (kept in the database's extended property `zsretail.return-with-gift-right`): a right taken away stays away.
- Section `promotion-per-piece`: the column `promotion.discount_per_piece`, empty for every promotion of before (once for the
  line), on a store and on a head office. **A database already at 3.12.0 runs the script again before the back end** (a read of
  a promotion names the column).
- Section `promotion-progressive`: the columns `promotion.progressive_steps` and `promotion.progressive_after_last`, empty for
  every promotion of before, on a store and on a head office. **A database already at 3.12.0 runs the script again before the
  back end** (a read of a promotion names the two columns).
- `db/3.12.0/update.sql`, section `headoffice-word`: the name saved with a ticket template received from the head office (shown on the
  page "Modèles de tickets") becomes "headoffice". Can be run again.
- Section `sellers-from-headoffice`: on a headoffice the tables `ho_seller`, `ho_seller_store`, `ho_seller_list`, `ho_seller_change`,
  `ho_seller_report`, created empty, and the column `ho_store.owner_sellers`; on a store the column `seller.head_office_key`. **A database already at 3.12.0 runs the
  script again**, a store and a headoffice.
- Section `item-speed`, three indexes on `item` for the POS search and the items list (`ix_item_pos_name`, `ix_item_pos_place`,
  `ix_item_lines`): 1.5 s to create and 34 MB with 172,641 items. **A database already at 3.12.0 runs the script again**, a store
  and a head office; without them everything works, more slowly.
- Section `catalogue-preparation`: the table `ho_catalogue_preparation`, on a head office only, created empty. **A head office already at
  3.12.0 runs the script again** before this WAR; a store gets nothing from this section.
- Section `item-discount`: the table `item_discount`, created empty, on a store and on a head office. No price changes until it
  holds a row. On a head office also the history of its changes, `ho_item_discount_change`, `ho_item_discount_change_line` and
  `ho_item_discount_change_row` (what a cancellation gives back): **a head office database already at 3.12.0 runs the script again**.
  A change written before that cannot be cancelled.
- `db/3.12.0/update.sql`: the version check (3.11.0 / 3.12.0), the French `release-notes` and `APP_VERSION` 3.12.0.
  One script for the whole version: a step that needs the database adds its section there, never a file beside it.
- Section `held-ticket-codes`: the column `sales_header.applied_codes` (a store; nothing at a head office without the table). **A
  database already at 3.12.0 runs the script again before the back end.** A ticket held before has no code.

### Build
- Version 3.12.0 in every pom; the configuration keys record (`configuration-keys.txt`) says `app.version=3.12.0`.

### Payment methods managed from the head office (ZEN)

The design and the order to follow: `docs/modules/payment-methods-head-office.md`. A store without the setting: nothing changes.
- **Step B1**: `PaymentMethodAPI`, `AcceptedTicketAPI` and their rules moved from the store to core, for the head office to use the
  same ones. What only the application knows (is a method used?) is behind `PaymentMethodUses`: a store counts its payments, a head
  office looks at the tickets it received. The till's `GET /payment-method/{id}/tickets/check` stays the store's
  (`ScannedTicketCheckAPI`). Same addresses, same answers.
- **Step B2, config**: new key `ownership.payment-methods` = `LOCAL` (missing or empty too: the store decides, as today) or
  `HEAD_OFFICE` (a linked store only). With `HEAD_OFFICE` the store refuses every change of a method, of its settings and of its
  accepted tickets (409 `HEAD_OFFICE_DECIDES`), and General setup refuses the four settings of the cards (400
  `PAYMENT_METHODS_HEAD_OFFICE`). No customer's file has it.
- **Step B3**: a head office changes its payment methods through the same API. Its own rules: the cash and the return voucher are
  never switched off (`ALWAYS_ACTIVE`); a method without a fixed type keeps its code and its behaviour (`CODE_LOCKED`,
  `BEHAVIOUR_LOCKED`); a method used by a ticket received is never deleted (`IN_USE`); the code of a fixed method changes with
  `?confirmCodeChange=true` only (409 `CODE_CHANGE_UNCONFIRMED`, with the number of conventions), and the conventions that name
  it follow in the same transaction (`conventionsChanged` in the answer). New rights of a head office's ADMIN, given at the start:
  `read:admin-headoffice-payment-methods`, `write:admin-payment-methods`.
- **Step B4, DB script**: the list for the stores, one record with every method, its accepted tickets and the four settings (copies
  down `PAYMENT_METHODS`). Nothing leaves before a user validates it once (`POST /admin/headoffice/payment-methods/validate`; table
  `ho_payment_method_list`). `GET .../state`: validated or not, and the codes found in the tickets received that the list does not
  have, with their payments and last date. Each change makes a new version, told in the heartbeat answer
  (`paymentMethodsVersion`) only to a store that asks for the payment methods. An older store ignores it.
- **Step B5**: the store receives the list at the heartbeat, when its version is another one, and once after each start. It applies
  all of it or nothing: the same method gets its new code, a method not in the list is switched off, never deleted, nor any
  accepted ticket, the four settings and the conventions follow. A conflict refuses the whole list with its reason
  and the store keeps its own (`CODE_OTHER_TYPE`, `BEHAVIOUR_USED`, `REQUIRED_METHOD`...). `GET /payment-method/head-office-state`
  tells the store's page. A scanned ticket is read by an active line before one switched off.
- **Step B6, DB script**: each store's state for the Stores page (`GET /admin/headoffice/payment-methods/stores`): received, waiting,
  refused with the reason, the list not validated, the store decides itself, version too old. Told in the store's heartbeat, saved
  in the same update as before (four columns of `ho_store`).
- **Step B7, DB script**: the history of the head office's payment methods, who, when, before and after, for the methods, their
  accepted tickets, the four settings and the validation (`GET /admin/headoffice/payment-methods/history`, table
  `ho_payment_method_change`).
- **Before the first validation** the code and the behaviour of a method without a fixed type can be corrected (`CODE_LOCKED` and
  `BEHAVIOUR_LOCKED` only once the list was validated): no store received anything yet. The head office's rules are now checked
  inside the transaction of the change, so a validation at the same moment is before or after it.
- On a store that follows the head office, `POST` and `DELETE /general-setup` refuse the four settings of the cards as the `PUT`
  does (400 `PAYMENT_METHODS_HEAD_OFFICE`). Another installation: nothing changes.
- **After the review, General setup and the four settings of the cards** (`PLAFOND_ESPECE`,
  `AUTO_ADD_CASH_PAYMENT_ON_PAYMENT_PAGE`, `ENABLE_CASH_DISCREPANCY_CHECK`, `RETURN_VOUCHER_VALIDITY_DAYS`):
  - on **every installation** their value is stored without the spaces around it (`"true "` read as false at the closing, `"60 "` as
    30 days for a return voucher). A store that follows its head office could keep such a value by a hand-made `PUT`;
  - at a **head office**, `POST` and `DELETE /general-setup` refuse these four rows (400 `PAYMENT_METHODS_SETTING_ROW`): they changed
    a setting with no new version, no line of history and no right checked. The `PUT` and the method's card stay the way;
  - at a head office a setting saved by General setup takes the list's lock before it writes the row, as a save of a method does: the
    two could wait for each other (a deadlock on SQL Server).
- **After the review, no deletion once the list was validated**: at a head office a method without a fixed type is only switched
  off (409 `DELETE_LOCKED`). Deleting it and creating it again with the same code and another behaviour went round `CODE_LOCKED` and
  `BEHAVIOUR_LOCKED`; a store that had sold with it then refused that list and every later one. Before the first validation it is
  deleted as before; a store that decides itself: nothing changes.
- **After the review, the final closing** (`POST /cashier-session/verify`, every store): a line whose code is no longer a payment
  method (renamed or deleted while the window was open) is refused, 400 `FINAL_CLOSING_METHOD_UNKNOWN` with the code, before
  anything changes: the window is opened again. It was saved without a method, so as cash, and the cash's own line under an old
  code counted as 0 for the "Retrait du tiroir". A line without an amount is not looked at, as before.
- **After the review, the way out of `BEHAVIOUR_USED`**: a store no longer refuses the list for a method that the head office
  switched off, whatever its behaviour there. The store's row keeps its own behaviour and is switched off. Now that the head
  office never deletes a method its stores may know, "switch it off and create another code" puts a refusing store right from the
  head office alone.
- **After the review, a technical error at the store** (a deadlock, a timeout, a constraint while it writes the list): the head
  office's Stores page and the store's page say `ERROR` with a short reason (`TECHNICAL_ERROR`, its kind and one line of text)
  instead of "waiting"; the store's log has one ERROR line while the error stays the same, not one per heartbeat. The store still
  tries again at each heartbeat and the error goes away at the next list applied. A list whose transaction failed at the commit
  is no longer reported as received.
- **After the review, the trace of a list at the store**: a list of the head office that changes something leaves one event
  `PAYMENT_METHODS_RECEIVED` (Alert) in the "Journal des événements" and one INFO line in the log, with what it replaced, before
  and after: codes, names, methods switched off, send to the ERP, loyalty points, order, behaviour, the accepted tickets (counts),
  the four settings, the conventions that follow. Nothing when the list changes nothing.
- **After the review, DB script: which store changes which code.** A store keeps its fixed methods (cash, card, cheque...) and takes
  the head office's codes, the ones it then sends to the ERP at each closing. A store that follows now tells the codes of its
  fixed methods in its heartbeat (`paymentMethods.codes`); the head office keeps them with the code each had before
  (`ho_store.payment_method_codes`, new column) and `GET /admin/headoffice/payment-methods/state` gives `storeCodes` (store,
  method, the store's code, the head office's code, `WILL_CHANGE` or `CHANGED`) and `storesNotTelling`, before the validation
  and after it. A store that decides itself sends nothing more.
- **After the review, DB script**: the section `ho-payment-methods` ends with a `PRINT` (what it added on a head office, nothing on a
  store). The 3.12.0 release notes get their first two lines (French): the payment methods managed from the head office, and what
  to compare before a store is connected (its cash, card and cheque codes with the head office's list: the store sends the head
  office's codes to the ERP at each closing). `docs/deploy-note.md`: the same comparison in step 2, the error state and the trace
  in step 4, and three things to know (the conventions while a code changes, no deletion after the validation, what a store tells).
- Docs: the screens after the review (`docs/modules/payment-methods-head-office.md`, "The screens" and "Where the code is").
- **After the screen test, a store never deletes an accepted ticket**: a method the head office's list does not have is switched off and
  its accepted tickets stay exactly as they are; under a method of the list, a ticket the list does not have is switched off. They were
  deleted when no sale had used them. The event and the log line speak only of written and switched off tickets. A store that is
  `LOCAL` again finds its tickets, edits its methods and switches them on again, a method the head office had made an amount included
  (`BEHAVIOUR_LOCKED` looks at the accepted tickets of a scanned-tickets method only). A barcode is read by a ticket of an active
  method before one kept under a method switched off.
- **Config: the new line `paymentmethod.enabled`** of a head office, off by default (missing, blank or `false`; another value: one WARN), as
  `itemdiscount.enabled`. Off: no page, no menu nor search entry, no column on the Stores page, no right given, `/payment-method` and
  `/admin/headoffice/payment-methods` answer 404, no list is announced nor sent. `GET /config` `paymentMethodEnabled`. **To give the function
  to a customer, two lines**: `paymentmethod.enabled=true` at the head office and `ownership.payment-methods=HEAD_OFFICE` at each store that
  follows; users already signed in must sign out and in again to see the new menu.
- A store that follows while the head office has it off keeps its methods and sells; `GET /payment-method/head-office-state` says
  `HEAD_OFFICE_OFF` (the heartbeat's answer has the new field `paymentMethodsOff`, for such a store only), one WARN in its log.
- **Config, ZEN**: `ownership.payment-methods=HEAD_OFFICE` removed from `configs/customers/zen-own-store.properties` and
  `zen-store.properties`; the new line is in neither of its head office files. ZEN does not receive this function until it is decided.
- **Settings sent to the stores (ZEN), back end** (`docs/modules/store-settings.md`): 36 settings of the stores' General setup may be set at the
  head office. The one changed is sent alone, to every store, within a heartbeat; nothing is locked, the last change wins; a store
  that was offline gets the latest values, a new store all of them. API `/admin/headoffice/store-settings` (list, change, send again,
  the stores with what is different or refused and why), rights `read:` and `write:admin-headoffice-store-settings`. A store writes them
  as its own page does: checks, change log (source `HEAD_OFFICE`), one event "changé par le headoffice".
- **Config: `storesettings.enabled`** of a head office, off by default. Off: no page (`GET /config` `storeSettingsEnabled`), no right,
  404, nothing told nor sent. A store has no line. No customer's file has it.
- A store keeps the last value received of each of these settings: `GET /general-setup/head-office-values`, for its General setup page.
- `SELLER_MODE` = `MANDATORY` is refused by a store without an active seller (400 `SELLER_MODE_NO_ACTIVE_SELLER`), on its General setup
  page and from the head office, whose page says why.
- The heartbeat no longer fails when the head office cannot read one of the versions it tells (settings of the stores, payment methods,
  discounts per item, uses of the vouchers): logged, not told this time, the store stays connected and keeps what it has.
- **DB**: section `ho-store-settings` of `db/3.12.0/update.sql`, the tables `ho_store_setting` and `ho_store_setting_report`: run the script again
  on a head office that already has 3.12.0; a store gets nothing.

## 3.11.0 — closed 2026-12-22 (branch `release/3.11.0`, tag `v3.11.0`, opened from tag `v3.10.0` on 2026-12-21)

### What 3.11.0 brings, by topic
The six points of ZEN of 2026-12-21:
1. **Cash counted by notes and coins.** A store may count its cash by notes and coins at the cashier's closing, at the passation
   and at the clôture; the application adds them up and keeps the detail, shown in the session's details. "Saisie des espèces" in
   General setup, on "Total" by default, with the store's own list of notes and coins.
2. **Other payment methods shown at the count.** A payment method, never the cash, may show its system amount at the closing and,
   for information, at the passation. What the cashier changes is written in the event log.
3. **Loyalty card numbers made by the application only.** A setting of the programme: no card number is typed any more.
4. **Loyalty points used by amount.** The cashier types the amount to take off, the points are worked out. When the programme
   allows 100 %, a ticket may be paid with points only.
5. **The promotions of an item.** On the item card (store and head office) and at the till: the promotions in force and to come and,
   at a store, the one applied and why the others are not.
6. **Filters of the promotions list.** Type, state, period, target, for whom, soldé, promo code, store and item.

Promotions:

7. **"Remise supplémentaire".** An extra percentage with its own dates, on the price after the promotion (100 at 50 % then 20 %: 40).
   Shown at the till, on the receipt, in the tickets history and in the promotions report.
8. **The promotion form by cards.** Five offers with an example each, a sentence that says what is given, and "Exemple à la caisse"
   worked out by the server. Existing promotions open in their card and are saved as before.

Corrections:

9. **Held tickets.** A line with a discount, with free pieces, or in a "buy N, get M" without a free piece, keeps the till's discount
   and the right total before VAT once held, paid or paid in parts, as a direct sale. The amount paid was always right.
10. **The till's cart and "Paiement".** An article scanned, removed or changed while a price is awaited is never lost; "Paiement"
    waits for what is on its way, at most 10 seconds, then says so.
11. **A fixed amount against the ERP discount.** The two are compared on the total of the line, so on several pieces the better one
    for the customer is kept.
12. **Texts and small corrections.** The words of the promotions list, the tickets history (in fr, en and ar) and the promotions
    report; the clôture of an empty drawer; the type filter of the promotions list; "Générer un code" on a promotion already used;
    the check and the return of the loyalty points.

### Before deployment (a database at 3.10.0)
1. **The script before the WAR**, on each installation (the head office and every store): `db/3.11.0/update.sql` (sqlcmd
   `-I -f 65001`; in SSMS open it as UTF-8), then the 3.11.0 WAR of the installation's type and the 3.11.0 front, together, and
   reload the till's pages. It stops, changing nothing, while `APP_VERSION` is not 3.10.0 or 3.11.0. **A database that already
   received an early 3.11.0 must run it again before the new WAR**: it may lack the last sections. It may run any number of
   times.
2. **The head office first, then every store.** "Remise supplémentaire" needs the store on 3.11.0: an older store receives the
   promotion without it and sells at the promotion's own discount; the promotion form names these stores. A store older than
   3.11.0 also ignores "Automatique uniquement" and keeps accepting typed card numbers. A store that reaches 3.11.0 receives both
   without a new save.
3. **A change takes up to 30 minutes to reach a store**, or at once with "Exécuter" on the job "Copies depuis le siège" (page "Lien
   siège" of the store).
4. **No new configuration key, no new right.** The new settings are off until someone turns them on: "Saisie des espèces" (General
   setup, per store), "Numéro de carte" (loyalty programme), "Afficher le montant système au comptage" (payment method).
5. **What changes with no setting touched**: loyalty points are typed as an amount at the payment; the promotion form is drawn by
   cards; a fixed amount may leave its place to the ERP discount on several pieces. Tell the cashiers about the first one.
6. **Tickets already stored are not corrected** (the total before VAT of held lines). A ticket still on hold takes the right total
   when it is saved again or paid.

### Carried to the next version
Detail: `docs/roadmap/open-points.md` (branch `release/3.12.0`).
- Not tested on screen in 3.11.0: the ERP discount against a promotion; a convention card with "Remise supplémentaire"; the
  passation and the clôture with notes and coins. Each is covered by automatic tests.
- Between two ZS Retail promotions of the same level and priority, a percentage is always chosen before a fixed amount, without
  comparing the money.

The steps in detail:

### Features
- **Cash counted by notes and coins** (ZEN; `docs/modules/cash-count.md`), back end, steps B1 to B4. A store setting
  `CASH_COUNT_INPUT`, "Saisie des espèces": `TOTAL` (the default: nothing changes) or `NOTES_AND_COINS`. The store's list of notes
  and coins (`GET` and `PUT /cash-denominations`, lines switched off, never deleted; event `CASH_DENOMINATIONS_CHANGED`), written
  by the application when empty. `GET /config`: `cashCountInput` and `cashDenominations`. `POST /cashier-session/close` and
  `/verify` take an optional `cashCountDetail`, which must add up to the cash counted, to the millime, and is kept beside it;
  without it, or with `TOTAL`, both are as before. Step B3: the same at the change of cashier (`/cashier-session/drawer/take` and
  `/leave`), kept with its line; no rule of the passation changes. Step B4: `GET /cashier-session/{id}/details` tells the detail of the closing
  and of the clôture (`cashCountDetail`) and of each passation counted, hidden with the amounts ("Voir montants session").
- **A ticket paid with loyalty points only** (ZEN; `docs/modules/loyalty.md`). When the programme allows 100 % and no fiscal
  stamp is left to pay, `POST /sales-header/process-sale` and `/complete-pending/{id}` accept an empty list of payments; any
  other sale without a payment stays refused. When the ticket is not a whole number of points, one last point is accepted and
  the deduction stops at the ticket's amount (12.990 at 50 millimes a point: 260 points).
- **Loyalty card numbers automatic** (ZEN; `docs/modules/loyalty.md`). A loyalty programme may say that the card numbers are made
  by the application only (`cardNumberAutomatic`, off by default, changed at any time, kept by a new programme): a member created
  with a typed number is refused, 400 `LOYALTY_CARD_AUTOMATIC`. The Excel import and the members a store sends keep their
  numbers. The setting is copied to the stores, sent again to a store that reaches 3.11.0.
- **Filters of the promotions list** (`docs/modules/promotion.md`, "The filters of the list"). `GET /promotion/paginated` takes, each
  optional and in the query: a period (`from`, `to`), the `type`, the target level (`scope`), the soldé condition (`clearance`),
  the promo code (`requiresCode`), the store at a head office (`storeId`, the promotions for every store included) and an item
  (`itemId`, or `navItemNo` for every variant: every promotion that reaches it, by any level). The query of the promotions that
  reach an item is `PromotionsOfItem`, for the next topic. Also `state`: `CURRENT` (active and valid today), `UPCOMING` (active,
  starts after today), `ENDED` (end date passed), `DISABLED` (switched off).
- **Other payment methods shown at the count** (ZEN; `docs/modules/cash-sessions.md`, "System amounts shown at the count"). A
  payment method may show its system amount at the count (`showSystemAmountAtCount`, off by default, per store; never on cash:
  400 `CASH_ALWAYS_BLIND`). `GET /cashier-session/current/system-amounts`: the caller's own open session, the ticked methods only
  (a scanned-tickets method: its number of tickets and face total), no "Voir montants session" asked. The cashier's closing
  writes one event `SESSION_AMOUNTS_CHANGED` listing each shown amount the cashier changed (system → declared; not sent: 0);
  nothing else of the closing, the passation, the tickets X / Z, the head office or the ERP changes.
- **The promotions of an item** (ZEN, point 5; `docs/modules/promotion.md`, "The promotions of an item"), back end. At a store,
  `POST /price-calculate/explain` (the body of the price call: the cart, the codes, the member, the card; the item in the cart
  or not) and `GET /price-calculate/explain/{itemId}` (the item card: a plain ticket): every promotion in force or to come that
  reaches the item, the one applied (always the price call's own winner, its answer included), the reason of each other one
  (`NOT_STARTED`, `RESERVED_TO_MEMBERS`, `MORE_PRECISE_TARGET`, `LOWER_PRIORITY`, `ERP_DISCOUNT_BETTER`...) and the price after
  promotion. At a head office, `GET /admin/headoffice/promotions/of-item` (`itemId` or `navItemNo`): the promotions in force
  or to come that reach it, their conditions and their stores, without "applied". Read on request only.
- **"Remise supplémentaire" on a promotion** (ZEN; `docs/modules/promotion.md`, "Remise supplémentaire"), back end, step B1: an
  optional extra percentage with its own dates (`extraDiscountPercentage`, `extraStartDate`, `extraEndDate`), taken on the price
  after the promotion. Its save rule (`PROMOTION_EXTRA_PERCENTAGE`, `_KIND`, `_DATES`), never locked by a sale, its line in the
  event log. Step B2: the price call and the cart pass give the total as the
  line's one discount (50 % then 20 %: 60 %; a fixed amount: one amount for the line, on its paid pieces only) and
  `promotionExtraPercentage` when an extra is taken. The choice of the promotion does not change; the ERP discount, member and
  convention prices are compared on the total. Step B3: the till sends `promotionExtraPercentage` back on each line of a sale, a
  held ticket or an exchange; the line keeps it with what it took (`promotionExtraAmount`) when the two parts add up to its
  discount, else nothing and a WARN in the log. Never applied again, never a refusal; a split payment copies them. Step B4: the
  two values in a ticket's detail (a store and a head office) and in the ticket's copy to the head office (only when set: the
  copies of before keep their hash); `totalExtraDiscount` in the promotions report, the other totals unchanged;
  `extraDiscountPercentage`, `extraStartDate`, `extraEndDate` on each row of the promotions of an item. Step B5: a head office
  sends the extra with the promotion (the copy of any other promotion is unchanged: nothing is sent again). A store older than
  3.11.0 receives the promotion without it and gets it by itself after its upgrade; `promotionExtraIgnored` on each store and
  `storesWithoutExtra` in a promotion's targets name those stores.
- **The example of the promotion form** (ZEN; `docs/modules/promotion.md`, "The example of the form"), back end.
  `POST /promotion/example`, on a store and on a head office: what the offer being typed gives on a few carts, at sample prices, as
  codes and numbers. It saves nothing and reads no table; a draft not finished answers no row. Its amounts are the engine's own
  formulas, now in core (`PromotionOffer`): the prices at the till do not change.

### Fixes
- The limit of the loyalty points used on a ticket is checked against the ticket's own lines, no longer against the total the
  till sends: too many points are refused.
- The promotions list: a type chosen with a search found almost nothing (both went into the search text); the type is now a
  filter of its own (the page must send `type`). The pages keep their order when promotions share a priority and a creation time.
- The return of a ticket paid with points only gives the points back and makes no return voucher of 0.000; the reduction sent
  to the ERP is never above 100 %; the event of the sale says it was paid with points.
- A ticket held, updated, then paid keeps on each line the discount the till applied (its percentage or amount, its source), as
  a direct sale: an article with an ERP discount took the ERP's percentage beside a total made with the promotion's. Its total
  before VAT follows the same discount. The ERP's percentage is worked out only on a line sent without its total.
- A line with a discount on a held ticket keeps the right total before VAT, the direct sale's: the discount, VAT included, was
  taken off a total before VAT (2 x 11.90 at 10 % off: 17.62 instead of 18), and a held line's free pieces were counted. The wrong
  figure stayed once the ticket was paid, and on the parts of a table paid in parts; invoices, returns, the sales and sellers
  reports and the tickets' Excel export read it, and the ERP the percentage worked out from it for a fixed amount. The VAT, the
  total VAT included and the amount paid were right and do not change. The tickets already stored are not corrected; a ticket still
  on hold takes the right total when it is saved again or paid whole.
- A line with free pieces on a held ticket, of an article that also has an ERP discount, no longer takes the ERP's percentage: as a
  direct sale, none is stored (3 bought and 1 free at 11.90, ERP 10 %: 30 before VAT, it was 27 and 10 % once paid), on a ticket paid
  whole and on a table paid in parts. The ERP received that 10 %, never given. The amount paid does not change.
- A line of a "buy N, get M" without a free piece on it, on a held ticket, of an article that also has an ERP discount, no longer
  takes the ERP's percentage: as a direct sale, none is stored (3 at 11.90, ERP 10 %: 30 before VAT, it was 27 and 10 %). A line
  with the ERP discount given at the till keeps it. The amount paid does not change.
- A promotion of a fixed amount against an ERP discount: the two are compared in money on the line, no longer as a percentage of
  one piece. The amount is taken once for the line, so on several pieces the ERP discount may be the better one (article at 100, ERP
  20 %, 30 off, 2 pieces: 160, it was 170; one piece: 70, as before). A tie keeps the ERP discount; the choice is made again
  when the quantity changes. A percentage does not change.

### DB script
- `db/3.11.0/update.sql`: the version check (3.10.0 / 3.11.0; a database without `APP_VERSION` is stopped too), the French
  `release-notes` and `APP_VERSION` 3.11.0.
  Section `cash-count`: the tables `cash_denomination` and `cash_count_detail`, on a store only.
  Section `loyalty-card-automatic`: `loyalty_program.card_number_automatic`, on a store and a head office.
  Section `payment-method-system-amount`: `payment_method.show_system_amount_at_count`, wherever the table exists.
  Section `promotion-extra`: `promotion.extra_discount_percentage`, `extra_start_date`, `extra_end_date`, and
  `sales_line.promotion_extra_percentage`, `promotion_extra_amount`, on a store and a head office; the same two on
  `ho_ticket_line`, a head office. A database already at 3.11.0 needs the script again.
  One script for the whole version: a step that needs the database adds its section there, never a file beside it.

### Build
- Version 3.11.0 in every pom; the configuration keys record (`configuration-keys.txt`) says `app.version=3.11.0`.

## 3.10.0 — closed 2026-12-20 (branch `release/3.10.0`, tag `v3.10.0`, opened from tag `v3.9.1` on 2026-12-19)

### What 3.10.0 brings, by topic
1. **Promotions for loyalty members.** A promotion may be kept for the loyalty members, all of them or some levels. The till
   gives the customer the best of the public, the member and the convention price, one discount per line, marks "Prix membre",
   and prices the ticket again when the member is added, taken off or changes level. The server checks each member price at the
   payment, the hold and the exchange. A level may be renamed without losing its promotions.
2. **Promotions on several targets.** One promotion may name several catégories, familles, sous-familles or sections (one level
   per promotion); their pieces count together.
3. **Promotions on a division.** "Division" is a new target, below the catégorie, where the items carry one.
4. **Promotions and soldé articles.** A promotion may be for all the articles, the soldés only, or the others only.
5. **The items of a promotion from Excel.** Up to 2,000 lines (ERP item number, item code or barcode); each refused line says
   why. With 2,000 items the till, the promotions list and the copy to the stores stay fast.
6. **Use of loyalty points suspended between two dates** (the soldes). On these days points cannot be used, they are still
   earned, and a return gives them back. Same dates for all the stores of a head office's programme.
7. **"Ouvrir le magasin" on the Stores page** (head office). A store may have its address; a button opens it in a new tab.
8. **The sale ticket: two switches** in "Modèles de tickets", "Afficher la TVA" (on) and "Afficher le prix HT" (off).
9. **Corrections.** The HT and the VAT of a ticket whose total is changed on the payment page; a promo code that no longer
   applies leaves the ticket with a message and its own event; who does not hold the drawer is told why ("Passation de
   caisse", a 500 since 3.9.0); "Activer" on an inactive promotion.

### Before deployment (a database at 3.9.1)
1. **The script before the WAR**, on each installation (the head office and every store): `db/3.10.0/update.sql` (sqlcmd
   `-I -f 65001`; in SSMS open it as UTF-8), then the 3.10.0 WAR of the installation's type and the 3.10.0 front, together, and
   reload the till's pages. It stops, changing nothing, while `APP_VERSION` is not 3.9.1 or 3.10.0. **A database that already
   received an early 3.10.0 must run it again before the new WAR**: it may lack the last sections. It may run any number of
   times.
2. **The head office first, then every store.** Promotions on several targets, on a division, with a soldé condition or for
   loyalty members, and the points suspension, need **every store on 3.10.0**. The head office sends these promotions only to
   the stores on 3.10.0 or later (those for members also need the store's loyalty to be the head office's and switched on). An
   older store does not know the suspension dates: **it keeps accepting points**. A store that reaches 3.10.0 receives the
   promotions and the dates without a new save.
3. **A change takes up to 30 minutes to reach a store.** A promotion or a suspension saved at the head office arrives at the
   store's next copy (every 30 minutes by default), or at once with "Exécuter" on the job "Copies depuis le siège" (page "Lien
   siège" of the store). A payment page already open reads the dates when it is opened again; the server refuses meanwhile.
4. **Nothing changes for a customer who sets nothing**: no new configuration key, no new right, existing promotions, programmes
   and tickets as before. "Afficher la TVA" turned off removes a legal mention: check with the accountant first.

### Carried to the next version
Detail: `docs/roadmap/open-points.md`, "Screen tests carried from 3.10.0".
- Not tested on screen in 3.10.0: the points suspension at store B (tested at the head office and store D); the locked form with
  "Importer (Excel)" (a promotion already used in a sale); the ERP item numbers of an Excel import, on an installation whose
  items have variants.
- Still open from before: the 58 mm scan test of a `VOU-<store code>-yyyyMM-NNNNNN` voucher barcode (since 3.7.0); the slip of
  "Ouvrir le tiroir" on a real receipt printer (3.9.0); no screen test result recorded for the topics of 3.9.1 (the switch
  "Tickets en attente", the reason and number of a prélèvement, the two rights of a return's type).

The steps in detail:

### Features
- Promotions for loyalty members, B1: each level of a loyalty programme has a fixed key (`loyalty_program_level.level_key`),
  created once, kept when the level is renamed or its starting points change, copied from the head office to the stores;
  the head office sends the programme again to a store whose version reaches 3.10.0. No reclassification, nothing on the
  screens, the member still holds its level by name. `docs/modules/loyalty.md`, "The level's fixed key".
- Promotions for loyalty members, B2: a promotion may be for the loyalty members (`memberOnly`), all or some levels
  (`memberLevelKeys`), never also for a convention nor a free-piece or "buy A, get B" one; the two fields locked once used.
  Until the engine's member run (B3) such a promotion applies to nobody: left out of the prices, the cart and the promo
  codes (`RESERVED_TO_MEMBERS`), and a head office sends it to no store (B5). Nothing changes for the promotions of before.
  `docs/modules/promotion.md`, "For loyalty members".
- Promotions for loyalty members, B3: the price, cart and promo code calls take the ticket's `loyaltyMemberId`; the server
  reads the member and its level itself. A member run beside the public and the convention's: the best price for the
  customer, one discount per line, on an equal price public, then member, then convention; a convention's limit reached
  falls back to the better of public and member. A level deleted or the levels off match nobody. The members' promo codes:
  `RESERVED_TO_MEMBERS` without an active member, `RESERVED_TO_MEMBER_LEVELS` for another level. Without a member, or without
  an active promotion for members, every answer is the one of before. The till sends its member since F2 (below).
  `docs/modules/promotion.md`, "For loyalty members". Tests: `PromotionMemberRunsTest`, `PromotionEngineConventionGoldenTest`.
- Promotions for loyalty members, B4: at the sale, the hold, a held ticket saved again, its payment and an exchange, the
  server prices a ticket with a member price again, with the member saved on it, and refuses (409, nothing written) a price
  its member may not have (`MEMBER_SALE_NOT_QUALIFIED`, a ticket without a member too) or a discount larger than its own
  (`MEMBER_SALE_PRICE_CHANGED`). A table with a member price is not paid in parts (`MEMBER_SALE_SPLIT`). New event
  "Prix membre retiré du ticket" (`MEMBER_PRICE_REMOVED`) when the member no longer qualifies. Tickets without a member price
  are saved as before. `docs/modules/promotion.md`, "For loyalty members". Test: `MemberSaleCheckTest`.
- Promotions for loyalty members, B5: a head office sends them to its stores, the copy with `memberOnly` and
  `memberLevelKeys` (absent from every other promotion's copy, which is the one of before). Only to a store of 3.10.0 or
  later whose loyalty is the head office's and switched on; to any other it goes as removed. The heartbeat now says whether
  the store's loyalty is on (`loyaltyEnabled`); the one that makes a store qualify, or stop, sends these promotions again for
  it, or removes them, without a save. `docs/modules/promotion.md`, "For loyalty members". Tests:
  `HoPromotionServiceTest.membersToTheStoresThatUseThem`, `membersFollowTheHeartbeat`, `PromotionDownHandlerTest.forMembers`.
- Promotions for loyalty members, F2 (the till, see the front's changelog): the price and cart answers say when the price, or
  the ticket discount, is a member one (`memberPrice`), and a held ticket when its ticket discount was (`memberOffer`); both
  absent otherwise. `docs/modules/promotion.md`, "At the till (F2)". Tests: `PromotionMemberRunsTest`,
  `HeldTicketMemberAnswerTest`.
- Event log: `PROMO_CODE_DROPPED` ("Code promo retiré automatiquement", Notable), sent by the till when it takes off itself a
  promo code that no longer applies; `PROMO_CODE_REMOVED` stays the cashier's gesture. `docs/modules/event-log.md`. Test:
  `TillEventBatchTest`.
- Promotions for loyalty members, F3 (the pages, see the front's changelog): the promotions' list filter
  (`GET /promotion/paginated?convention=`) takes `members`; `members` and `public` also filter where the Conventions module is
  off (ignored before). `docs/modules/promotion.md`, "The form, the list and the programme page (F3)". Test:
  `PromotionConventionFilterTest.membersWithoutConventions`.
- Ticket templates, the sale ticket only: two options of its layout, `showVat` (true: "Afficher la TVA") and `showPriceHt`
  (false: "Afficher le prix HT"), saved, checked, in the event log (TVA, Prix HT) and in the head office's copy. No DB script:
  a template without them reads as their defaults, today's ticket; a store before 3.10.0 drops them and prints as it did.
  `docs/modules/ticket-templates.md`, "The sale ticket's two switches". Tests: `TicketTemplateServiceTest`,
  `TicketTemplatesRoundTripTest`.
- Promotions on several targets of the same level (ZEN), the back end: several familles, sous-familles, sections or catégories
  on one promotion (`targets`, table `promotion_target`), their pieces counted together, the cascade unchanged. One target is
  stored, copied and priced as before. Refused: two levels on one promotion (`PROMOTION_TARGETS_MIXED`), an unknown target
  (`PROMOTION_TARGET_UNKNOWN`). The list is locked once the promotion is used in a sale; a new code of a famille, sous-famille,
  catégorie or section is followed by the targets, and a famille or sous-famille that is a target is not deleted.
  `docs/modules/promotion.md`, "Several targets of the same level". Tests: `PromotionTargetsTest`,
  `PromotionSeveralTargetsTest`, `PromotionTargetsScriptTest`.
- Promotion form, the items of a group from Excel (ZEN), the back end: `GET /promotion/group-items/template` and
  `POST /promotion/group-items/import`, read only: ERP item number (all its variants), item code or barcode, 2,000 lines at
  most, each refused line with its reason; nothing saved. A group of more than 2,100 items can be saved (its items read in
  parts). No DB script, no key. `docs/modules/promotion.md`, "Items from Excel". Tests: `PromotionItemsImportTest`,
  `PromotionGroupItemsTest.largeGroup`.
- Promotions on a division (ZEN), the back end: the scope `DIVISION`, one or several divisions, just below the catégorie and
  above "all items"; the codes only, kept in `promotion_target`. `GET /item/divisions`: the codes the items carry, empty where
  none has one. Refused without a division (`PROMOTION_DIVISION_REQUIRED`). Nothing changes for items without a division.
  `docs/modules/promotion.md`, "Division scope". Tests: `PromotionTargetsTest`, `PromotionSeveralTargetsTest`.
- Promotions, the soldé condition (ZEN), the back end: a promotion for the soldé articles only, or for the others only
  (`clearanceCondition`: `ALL`, `CLEARANCE_ONLY`, `NOT_CLEARANCE`), each line by its own article; soldé as the till strikes the
  public price through. Nothing, or `ALL`, is the promotion of before. Not on a ticket discount (`PROMOTION_CLEARANCE_CART`),
  locked once used. `docs/modules/promotion.md`, "Soldé condition". Tests: `PromotionClearanceConditionTest`,
  `PromotionTargetsTest`.
- Promotions on several targets, on a division or with a soldé condition, the copy to the stores (ZEN): `targetCodes` and
  `clearanceCondition`, absent from every other promotion's copy, which is the one of before. Only to a store of 3.10.0 or
  later; to an older one as removed. The heartbeat of a store that reaches 3.10.0 sends them, without a save. A code changed at
  the head office sends its promotions again. `docs/modules/promotion.md`, "Several targets, division and soldé condition at
  the stores". Tests: `HoPromotionServiceTest`, `PromotionDownHandlerTest.severalTargets`.
- The target lookup of the promotion form, `GET /item/lookup`, scope ITEM: the optional filters `category`, `family`,
  `subFamily`, `section`, `division` (codes; the catégorie is the item's own, else its famille's), with the search or
  alone; a page holds up to 100 lines (50 before). Without a filter the answer is the one of before.
  `docs/modules/promotion.md`, "Target lookup". Test: `ItemLookupQueryTest.filters`.
- Suspension of the use of loyalty points (ZEN, the soldes), the back end: two optional days on the loyalty programme, both
  included (`redemptionSuspendedFrom`, `redemptionSuspendedTo`); on these days a sale, a held ticket or an exchange that uses
  points is refused (400 `LOYALTY_REDEMPTION_SUSPENDED`). Points are still earned, and given back by a return. Copied to the
  stores; a store before 3.10.0 ignores the dates, and gets them when it reaches 3.10.0. The programme's event carries them.
  Empty: nothing changes. No key. `docs/modules/loyalty.md`, "Suspension of the use of points". Tests:
  `LoyaltySuspensionTest`, `LoyaltySuspensionScriptTest`, `SaleLoyaltySuspensionTest`, `HoLoyaltySuspensionTest`,
  `SharedLoyaltySuspensionTest`.
- Head office, a store's address (ZEN): the optional field `webAddress` of `POST` and `PUT /admin/headoffice/stores`, typed by
  the administrator, for the Stores page's button "Ouvrir le magasin": a link, nothing is called, sent to the store or signed
  in. Trimmed, a blank clears it; 400 when it is not an http or https address. Same rights as the store's other fields.
  `docs/modules/head-office.md`, "Open a store". Tests: `StoreServiceTest.webAddress`, `webAddressColumn`.

### Enhancements
- The price at the till with a promotion on a large group of items (ZEN, 2,000 items): the engine reads the item's own groups
  and no longer loads the whole group, for the price, the pieces counted across the lines and "buy A, get B". On a cart of 10
  lines: 155 to 287 ms before, 36 to 44 ms now, as without the promotion. Same prices. `docs/modules/promotion.md`, "Items from
  Excel". Test: `PromotionGroupNotLoadedTest`.
- The copy of a promotion on a large group of items to a store (ZEN, 2,000 items): its items are read 200 at a time, no longer
  one by one: 6 s before, 2 s now, for a copy stopped at 15 s. `docs/modules/promotion.md`, "Items from Excel". Test:
  `PromotionDownHandlerTest.largeGroup`.
- The promotions list (`GET /promotion/paginated`) sends how many items a group holds (`groupCount`) in place of its items and
  ERP item numbers: 39 KB in place of 2 MB with one group of 2,000 items. The whole promotion is `GET /promotion/{id}`.
  `docs/modules/promotion.md`, "Items from Excel". Test: `PromotionListTest`.

### Fixes
- "Passation de caisse" (since 3.9.0): who does not hold the drawer and sells, holds or cancels a ticket, returns or moves
  cash from a POS machine whose session is open got a 500 in place of the reason (`DRAWER_TAKEN_OVER`, `DRAWER_WAITING`). The
  request was refused all the same. The reason is said again: who holds the drawer, or that nobody does. Test:
  `DrawerTakingTest.refusedBeforeTheRequestHasItsDatabaseSession`.

### DB script
- `db/3.10.0/update.sql`: the version check (3.9.1 / 3.10.0), the `loyalty-level-key` section (the column, the key of the
  levels of before), the `promotion-members` section (`promotion.member_only`, `member_level_keys`), the `promotion-targets`
  section (the table `promotion_target`, empty), the `promotion-clearance` section (`promotion.clearance_condition`, null), the
  `ho-loyalty-enabled` section (`ho_store.loyalty_enabled`, on a head office), the
  `ho-store-address` section (`ho_store.web_address`, on a head office), the `loyalty-suspension` section
  (`loyalty_program.redemption_suspended_from`, `redemption_suspended_to`, null), the French `release-notes` and `APP_VERSION` 3.10.0.
  One script for the whole version: a step that needs the database adds its section there, never a file beside it.

### Build
- Version 3.10.0 in every pom; the configuration keys record (`configuration-keys.txt`) says `app.version=3.10.0`.

## 3.9.1 — closed 2026-12-19 (branch `release/3.9.1`, tag `v3.9.1`, opened from `release/3.9.0` at e464db65 on 2026-12-19)

Topics: a store may turn the pending tickets off; the reason and the authorisation number of a prélèvement; separate till rights
for a cash refund and a return voucher.

### Before deployment (a database at 3.9.0)
- Run `db/3.9.1/update.sql` (a customer at 3.8.0: `db/3.9.0/update.sql` first). Nothing changes for an existing customer: the
  pending tickets stay on until General setup turns them off, and the roles that make returns hold the two new rights.

### Features
- The General setup switch "Tickets en attente" (`PENDING_TICKETS_ENABLED`, "Caisse et clôture", a store only, created `true` at
  the start). Off: `POST /sales-header/save-pending` and `/update-pending/{id}` are refused (409 `PENDING_TICKETS_OFF`), a ticket
  already on hold is still paid or cancelled. With table management it is not turned off (400
  `PENDING_TICKETS_NEEDED_BY_TABLES`) and always reads as on. `GET /config` sends `pendingTicketsEnabled`.
  `docs/modules/pending-tickets.md`. Tests: `PendingTicketsTest`.

- A prélèvement recorded at the till may need a reason and an authorisation number: `WITHDRAWAL_NOTE_REQUIRED` ("Motif
  obligatoire pour un prélèvement", `false`) and `WITHDRAWAL_AUTHORISATION_NUMBER` ("N° d'autorisation pour un prélèvement",
  `NOT_ASKED`, `OPTIONAL`, `MANDATORY`), "Caisse et clôture", a store only, created at the start: nothing changes for an existing
  customer. `POST /cash-movement` takes `authorisationNumber` (50 characters, a trace, ignored where it is not asked); 400
  `CASH_MOVEMENT_WITHDRAWAL_NOTE_REQUIRED`, `CASH_MOVEMENT_AUTHORISATION_REQUIRED`, `CASH_MOVEMENT_AUTHORISATION_TOO_LONG`,
  `WITHDRAWAL_AUTHORISATION_NUMBER_INVALID`. The number is in the slip, the session's details, the Journal's day and its Excel (a
  column only when a movement has one) and the event's text. The dépense, the apport and the withdrawal of the clôture do not
  change. `GET /config` sends `withdrawalNoteRequired` and `withdrawalAuthorisationNumber`. `docs/modules/cash-sessions.md`.

- Two till rights split from "Effectuer un retour" (ZEN): `CASH_REFUND` ("Rembourser en espèces", `till:cash-refund`) and
  `ISSUE_RETURN_VOUCHER` ("Émettre un bon de retour", `till:issue-return-voucher`), needed on top of `MAKE_RETURN` for a return
  in cash or as a voucher, checked by `process-return`, and by `/exchange` when its rest is kept as a voucher; an exchange that
  gives nothing back needs `MAKE_RETURN` only. The role's, else a badge: a new `typeGrant` in the request, or the badge that
  already authorised this return (one scan for one return); else 403 `TILL_RIGHT_REQUIRED` naming the right. Every role holding
  `till:make-return` gets the two: nothing changes for an existing customer. `docs/modules/badge-permissions.md`, "A return's
  type". Tests: `TillRightsGuardTest`, `TillRightsEndToEndTest`, `ExchangeServiceTest`, `ReturnTypeRightsScriptTest`.
- The exchange's French guide: the rights, and the exchange of another store's ticket (it still said it was not possible).

### Fixes
- A ticket put on hold loses its loyalty member no more: `save-pending` and `update-pending` store `loyaltyMemberId`
  (`sales_header.loyalty_member_id`, already there: no script), `pending-sales` and `table-tickets` answer `loyaltyMember`. No
  point moves before the payment; a member taken off at the till is off the ticket. `docs/modules/loyalty.md`, "The member
  stays on its ticket". Tests: `HeldTicketMemberTest`, `HeldTicketMemberAnswerTest`.

### Enhancements
- `DRAWER_LEAVE_CART_NOT_EMPTY` ("Quitter la caisse" with lines in the cart): its text no longer says to put the sale on hold,
  which the store may not allow.

### DB script
- `db/3.9.1/update.sql`: the version check (3.9.0 / 3.9.1), the `withdrawal-authorisation` section
  (`cash_movement.authorisation_number`, a store only), the `return-type-rights` section (the two new till rights to the roles
  holding `till:make-return`, once), the `release-notes` section and `APP_VERSION` 3.9.1.

### Build
- Version 3.9.1 in every pom; the configuration keys record (`configuration-keys.txt`) says `app.version=3.9.1`.

## 3.9.0 — closed 2026-12-19 (branch `release/3.9.0`, tag `v3.9.0`, opened from tag `v3.8.0` on 2026-12-16)

Topic: "passation de caisse" (one session per POS machine, several cashiers one after the other), optional.
Steps 1 to 4a built (`docs/modules/cashier-change.md`): the screens that credit a sale to a cashier read the ticket's own
user; the setting, off by default; the table of the changes; a session may have no cashier; the responsible opens
the session of a POS machine. Step 4a built: the drawer taken, changed and left at the till. Step 4b built: the user of a
held ticket, the badge at the login page, the sessions total, the exchange covered by the POS machine rule. Step 5 built:
the passations shown. Also in this version: the button "Ouvrir le tiroir".

### Features
- The General setup choice "Passation de caisse" (`CASHIER_CHANGE`, a store only, created `OFF` at the start): `OFF` or
  `WITHOUT_COUNT`; "with count" is not offered until its step is built. Turned on only when the drawer belongs to the POS
  machine, not changed while a session is open, and `CASH_DRAWER_OWNER` does not go back to the cashier while it is on
  (400 `CASHIER_CHANGE_NEEDS_POS_MACHINE`, `CASHIER_CHANGE_SESSIONS_OPEN`, `CASHIER_CHANGE_INVALID`,
  `CASH_DRAWER_OWNER_CASHIER_CHANGE_ON`). Tests: `CashierChangeSettingTest`,
  `ZZDataInitializerCashierChangeTest`.
- "Passation de caisse", step 3, only while the setting is on: a user with the new right `write:open-machine-session`
  ("Ouvrir la session d'un poste": ADMIN and RESPONSIBLE) opens the session of a POS machine given by its id
  (`GET /cashier-session/open-machine/proposal`, `POST /cashier-session/open-machine`); it has no cashier, and one line
  `OPEN` of `cashier_change` keeps the opener. At the till, `POST /cashier-session/open` is refused without the right
  (409 `SESSION_OPENED_BY_RESPONSIBLE`); with it the opener holds the drawer at once. New codes `CASHIER_CHANGE_OFF`,
  `POS_MACHINE_IN_USE_WAITING`, `POS_MACHINE_OPEN_SESSION_WAITING`. `GET /cashier-session/current/pos-machine` sends
  `opening`, `GET /cashier-session/live` `cashierChange` and `openedByName`. Tests: `MachineSessionOpeningTest`.
- "Passation de caisse", step 4a, only while the setting is on: `POST /cashier-session/drawer/take` (by badge or by login and
  password, the checks and the block of "Gestion"; the holder expected is sent, the second of two cashiers is refused
  `DRAWER_CHANGED`; the drawer of another POS machine is released; a login token valid 16 hours),
  `POST /cashier-session/drawer/leave` (refused with lines in the cart), `GET /cashier-session/drawer/block`. A sale, a held
  ticket, a return, an exchange or a cash movement from a user who does not hold the drawer is refused (409
  `DRAWER_WAITING`, `DRAWER_TAKEN_OVER`, `DRAWER_NO_SESSION`), and only its holder closes the session. One line of
  `cashier_change` per change. `opening` sends `sessionId`, `cashierId` and `mine`, `GET /cashier-session/live`
  `holderSince` and `lastCashierName`. Tests: `DrawerTakingTest`.
- "Passation de caisse", step 6, parts B1 and B2 (back end; the screens come later): the General setup choice
  `CASHIER_CHANGE_COUNT` (a store only: `NEVER`, the default, `OPTIONAL`, `MANDATORY`; not changed while a session is open,
  400 `CASHIER_CHANGE_COUNT_INVALID`, `CASHIER_CHANGE_COUNT_SESSIONS_OPEN`). The cashier who gives up the drawer counts its
  cash, blind: `countedCash` in `POST /cashier-session/drawer/take` and `/leave`, kept on the line of `cashier_change`
  (`COUNTED` with the session's expected cash, `SKIPPED`, `MISSING`); 409 `DRAWER_COUNT_REQUIRED`, `DRAWER_COUNT_INVALID`.
  Events `DRAWER_COUNTED`, `DRAWER_COUNTED_WITH_DIFFERENCE` (Alert), `DRAWER_COUNT_SKIPPED`. `WITH_COUNT`, never offered, is
  gone from `CashierChangeMode`. Tests: `DrawerTakingTest`, `CashierChangeSettingTest`, `CashierChangeTableTest`.
- "Passation de caisse", step 6, parts B5 and B6 (back end): the difference per cashier in the session's details, on the
  tickets X / Z, in Écarts de caisse and its Excel file (sheet "Écarts par caissier"): `differenceParts`, only for a session
  with a count and with "Voir montants session" until the clôture; the count of each passation in the details; the last count
  on Caisse en direct (`lastCountAt`). "Par caissier" reads the parts. No total changes. The Cashier filter of the Sessions
  list and of Écarts de caisse finds every session the cashier held. "À surveiller" counts each ticket, return, discount, cash
  movement and refused scan for its own user, no more for the session's last cashier. Tests: `HolderDifferencesTest`.
- "Passation de caisse", step 6, part B4 (back end): a session's cash difference split between its cashiers
  (`HolderDifferences`, computed, never stored): each count's own part, one shared part for a stretch without a count, what the
  responsible finds after the closing apart; a payment method changed after a count corrects that count's part. A session
  with a count is closed on the closing cashier's own part (the warning, the right, `SESSION_CLOSED_WITH_DIFFERENCE`, its text
  with the session's total); without a count nothing changes. Tests: `HolderDifferencesTest`, `DrawerTakingTest`.
- "Passation de caisse", step 6, part B3 (back end), only while the count is asked: a drawer released uncounted
  (`MISSING`), or taken in the absence of its cashier (`holderAbsent`, or a screen that is not theirs), is counted by the next
  cashier once identified: 409 `DRAWER_COUNT_DUE` (cashier, skippable), then the take with `countedCash` or, in `OPTIONAL`,
  `countSkipped`; the difference is the cashier's before. Not when the same cashier comes back. Event `DRAWER_COUNTED_BY_NEXT`.
  `POST /login/badge` then signs in without the drawer and answers `countDue`. Tests: `DrawerTakingTest`.
- "Passation de caisse", step 6, for the count at the till: `opening` of `GET /cashier-session/current/pos-machine` sends
  `count` (`NEVER`, `OPTIONAL`, `MANDATORY`; nothing while the change of cashier is off); the button "Ouvrir le tiroir" has a
  third place, `CASHIER_CHANGE`, "passation de caisse" in its event, for the cashier who holds the open session. Tests:
  `DrawerTakingTest`, `DrawerOpeningTest`.
- "Ouvrir le tiroir" in the count due by the next cashier: `POST /cashier-session/drawer/opening`, the identification of the take
  (its checks, its block), accepted only when a count is due from them (409 `DRAWER_COUNT_NOT_DUE`); the event
  `CASH_DRAWER_OPENED` in their name, "pour compter à la place de X"; the drawer does not change hands. Tests:
  `DrawerTakingTest`.
- "Passation de caisse", step 5, only for a session several cashiers held (`SessionCashiers`; no field sent otherwise):
  `sessionCashiers` in the session's details (the changes, the tickets, returns and amounts per cashier), on the tickets X / Z
  and on the declared closing ticket (there the amounts only with "Voir montants session"); `cashierNames` and
  `lastCashierName` on the sessions list; `sharedCashiers` and `sharedClosingDifferences` on "Écarts de caisse", its Excel
  file too; at the head office, `salesByCashier` in a session's details, from the copies as they are. Tests:
  `SessionCashiersTest`, `SessionReportServiceTest`, `ScannedTicketsClosingTest`, `CashDifferencesTest`,
  `ConsolidatedSalesServiceTest`.
- The button "Ouvrir le tiroir" (`docs/modules/drawer-opening.md`), off by default: the General setup switch
  `DRAWER_OPEN_BUTTON` (a store only; needs the event log, 400 `DRAWER_BUTTON_NEEDS_EVENT_LOG`), `drawerOpenButtonEnabled` in
  `GET /config`, `POST /cashier-session/{id}/drawer-opening`: the event `CASH_DRAWER_OPENED` (Notable) first, then what the
  slip prints; refused when the event cannot be written (`EventLog.record`). Tests: `DrawerOpeningTest`, `EventLogTest`.
- "Passation de caisse", step 4b, only while the setting is on: a cashier signs in with their badge, `POST /login/badge`
  (public, only from an active POS machine, for a role with the cashier interface that the POS machine accepts; the coded
  refusals of "Gestion", its own block of five minutes after five, never 401, a token of 16 hours) and `GET /login/badge`;
  `badgeSignInEnabled` in `GET /config`. Events `LOGIN_OK`, `LOGIN_REFUSED`, `LOGIN_REFUSED_REPEATED`. Tests:
  `DrawerTakingTest`, `AppConfigAPITest`.
- "Passation de caisse", one scan, only while the setting is on: `POST /login/badge` also takes the drawer when the session
  of the POS machine waits for a cashier, and answers it in `drawer` (null: held by somebody, no session open, or somebody
  was quicker; the sign-in is given all the same). Tests: `DrawerTakingTest`.
- "Passation de caisse", step 4b, only while the setting is on: a held ticket becomes the one of who pays it or cancels it;
  `SALE_VALIDATED` and `PENDING_DELETED` say who had put it on hold when it is another user. Tests: `HeldTicketUserTest`,
  `TillEventsTest`.
- The events `DRAWER_TAKEN`, `CASHIER_CHANGED`, `DRAWER_LEFT`, `DRAWER_RELEASED`, `DRAWER_TAKE_REFUSED` (Notable) and
  `DRAWER_TAKE_BLOCKED` (Alert); a late till event of a former cashier of the session is no longer flagged.
- The General setup amount "Montant fixe d'ouverture" (`FIXED_OPENING_AMOUNT`, a store only, empty): proposed at an opening
  when the last clôture left nothing in the drawer, only while "passation de caisse" is on (400
  `FIXED_OPENING_AMOUNT_INVALID`).
- The event `SESSION_OPENED_FOR_MACHINE` (Notable): the opener, the POS machine, the amount and the gap.
- The store's table `cashier_change`, append-only (`CashierChange`, `CashierChangeRepository`): written by the openings since step 3.
  Tests: `CashierChangeTableTest`.

### Enhancements
- The cashier's count is blind on the server too, whatever the settings: the ticket X of their open session
  (`GET /cashier-session/{id}/report-ticket`) and the amounts expected and missing of `CASH_DISCREPANCY`
  (`POST /cashier-session/close`) only with "Voir montants session". Tests: `SessionAmountsTest`, `DrawerTakingTest`.
- `GET /report/sessions` answers `{rows, totalSessions}` (was the rows alone): the sessions counted once each, for the total
  line. Tests: `SalesReportCashierTest`.
- The cashier of a sale is the ticket's own user (`sales_header.created_by_user`), no longer its session's cashier, in
  three places: the Journal's lines (`DayJournalService`: tickets, cancelled tickets and returns, the print and the Excel
  too), the sales report per cashier (`SalesReportService`) and the Cashier filter of the tickets history and its Excel
  export (`SalesHeaderService.ticketsHistorySpec`). A document without a user stays with its session's cashier. With one
  cashier per session the results are the same as in 3.8.0; only a part of a table split and paid by another cashier than
  the session's now counts for the one who made it. The payloads are unchanged. Tests: `DayJournalServiceTest`,
  `SalesReportCashierTest` (new), `TicketsHistoryExportTest`.
- The sessions report per cashier (`SalesReportService.getSessionReport`) credits the tickets and amounts to the ticket's
  own user too, its session's cashier only when the ticket has none; its sessions are those the user sold in. Same
  results with one cashier per session. Tests: `SalesReportCashierTest`.
- The écart d'ouverture belongs to the user who opened the session (the `OPEN` line; none: its cashier, as before): the
  Journal, "Écarts de caisse" (its lines, its summary per cashier, its Cashier filter, its Excel) and a session's details.
  Same results while "passation de caisse" is off.
- A session may have no cashier (`CashierSession.cashier` nullable, store and head office): a drawer that waits. Hibernate now reads the cashier with a left join, so such a session, its tickets and its POS
  machine are never silently missing; `CashierSessionRepository.findByCashierAndStatus` and `findByCashier` are written
  out, a missing user no longer reads as "sessions without a cashier". Tests: `SessionWithoutCashierTest`.

### Fixes
- A session's details (and its clôture form): a payment method counted without any payment in the session, e.g. the cash of a
  drawer that sold nothing in cash, showed its code (`CLIENT_ESPECES`) instead of its name; since 1.7.0. Tests:
  `ScannedTicketsClosingTest`.
- An exchange (`POST /exchange`) is refused from another PC than the POS machine of the session, 409 `OTHER_POS_MACHINE`, like a
  sale, in every store whose drawer belongs to the POS machine (`PosMachineSellingGuard`; until now only the till hid it).
  Tests: `PosMachineSellingGuardTest`.
- Session numbers: two POS machines opened at the same instant could get the same number, and the second opening failed on
  the unique index. The openings of a store now go one after the other and take the next number not used yet, whatever
  the settings. Tests: `DrawerTakingTest`.

### DB script
- `db/3.9.0/update.sql`: the version check (3.8.0 / 3.9.0), the `release-notes` section (one line for the reports), the section
  `cashier-change` (the store's table `cashier_change`, its index and its six links; step 6 adds
  `count_state`, `counted_by_id` and `counted_for_id` to a table created before), the section
  `session-without-cashier` (`cashier_session.cashier_id` accepts NULL, store and head office), the section
  `opening-float-source` (`cashier_session_opening_float.source_session_id` accepts NULL: the fixed amount), the section
  `open-machine-session-right` (the right given once to ADMIN and RESPONSIBLE of a store) and `APP_VERSION` 3.9.0.
  One script for the whole version: a step that needs the database adds its section there, never a file beside it.

### Build
- Version 3.9.0 in every pom; the configuration keys record (`configuration-keys.txt`) says `app.version=3.9.0`.

## 3.8.0 — released 2026-12-14 (branch `release/3.8.0`, tag `v3.8.0`, opened from tag `v3.7.0` on 2026-12-14)

Topic: loyalty member levels ("niveaux de fidélité", `docs/modules/loyalty.md`, "Levels (3.8.0)"): the programme's
settings (the switch, the list of levels, the validity in months), the level on the member (and its last purchase), the
head office and the copy down, the members import, the night run and "Reclassifier maintenant" (the new right
`write:admin-loyalty-levels-run`, "Niveaux fidélité (reclassifier maintenant)"), the members page (the column, the
filter, the count per level), the level on the POS (the member search, the cart's chip, the attached member's panel)
and on the payment screen. Steps B1 to B5 (back end) and F1 to F3 (front) built; screen-tested on 2026-12-14 (8 tests
passed, the head office with stores B and D); the topic is closed. Not in this version: the level on the receipt. The
screens: `../ZSRetail-Front/CHANGELOG.md`, 3.8.0.

### Before deployment (a customer at 3.7.0)
1. **The script before the WAR**, on each installation (every store and the head office):
   `core/src/main/resources/db/3.8.0/update.sql` (sqlcmd `-I -f 65001`; in SSMS open it as UTF-8), then
   `SELECT version FROM APP_VERSION` gives `3.8.0`; then the 3.8.0 WAR of the installation's type and the 3.8.0 front,
   together, and reload the till's pages. It is **the only script of 3.8.0**; it stops, changing nothing, while
   `APP_VERSION` is not 3.7.0 or 3.8.0, and may run again. Its columns are nullable with no backfill; its one index
   (`ix_loyalty_member_level_name`) is built on `loyalty_member`.
2. **The head office before its stores**: a 3.8.0 store under an older head office keeps its own level and last
   purchase (the member copies carry none); an older store reads a 3.8.0 head office's copies as before.
3. **Every user signs out and signs in again** after the upgrade: the new right `write:admin-loyalty-levels-run`
   ("Niveaux fidélité (reclassifier maintenant)", given to ADMIN at the start) is read at sign-in, so a session opened
   before has no "Reclassifier maintenant".
4. **A customer who touches nothing sees no change**: the levels are off by default (programme page, section
   "Niveaux"); off, the members page, the POS and the payment screen look as in 3.7.0 and the points are unchanged.
5. **At a store whose loyalty the head office holds**, the points of a sale are immediate, but the level shown after it
   comes with the member's copy at the store's next pull from the head office (`headoffice.pull.interval-seconds`,
   1,800 s by default), with a validity of more than 0 months.
6. **Carried to the next version**: the 58 mm scan test of a `VOU-<store code>-yyyyMM-NNNNNN` voucher barcode
   (`docs/roadmap/exchange.md`, part 3c), still open.

### Features
- Loyalty member levels, B1: the programme's switch `levelsEnabled` (off by default), `levelValidityMonths` (0 by
  default) and its levels (a name, the points a level starts at), saved and read back sorted in `/loyalty/programs`,
  `GET /loyalty/config`, the event log's description and the programme copied down to the stores (a change of the levels
  alone included). Checked only with the switch on (1 to 10 levels, names unique, one level at 0...), 400
  `{error, code, params}` with the codes `LOYALTY_LEVEL*`; never locked by the programme's transactions; read-only at a
  store whose loyalty the head office owns. Settings only: no member has a level yet, points unchanged.
- Loyalty member levels, B2: the member's level (`levelName`) and last purchase (`lastPurchaseAt`), in
  `LoyaltyMemberDTO`. With the levels on, set after each balance change of `LoyaltyService` (earn, redeem, return,
  adjustment) by `LoyaltyLevels.afterBalanceChange`: validity 0 the level of the balance, up or down; validity more than
  0 up only; a member without a level or with a level no longer in the list gets the level of its balance. At a store
  whose loyalty the head office owns: validity 0 recomputed from the store's balance, otherwise never changed there. A
  new member gets the level at 0. The last purchase is set by earning and redeeming only. Levels off: nothing changes.
- Loyalty member levels, B3: the head office keeps the level while it applies the stores' movements (the rules of B2,
  its active programme's levels) and the last purchase from the movements' store dates (`EARNED`, `REDEEMED`, the
  latest kept: they may arrive out of order); a member enrolled at a store gets the level at 0 there, a merged card's
  survivor is recomputed as after an increase. The member's copy down carries `levelName` and `lastPurchaseAt`; the
  store writes them (validity 0: the level of the balance it shows, its own movements included; the last purchase,
  the later of its own and the head office's) and keeps its own when the copy has none (an older head office). Level
  names are now matched to the list ignoring case. Levels off: nothing changes.
- Loyalty member levels, B4: the members import (head office) gives each member the level for its opening balance,
  in the member's own insert, with the levels of the active programme read once at the start of the run; no last
  purchase; levels off or no active programme: as before. The members reach the stores with their level.
- Loyalty member levels, B5: the night run of the levels (`LoyaltyLevelsRun`), where the loyalty is kept (a head
  office, a store with its own loyalty): validity more than 0, no purchase for N months (or none) gives the level of
  the balance, up or down; no level or a name not in the list gives the level of the balance in both modes. A change
  of the levels (switch on, list, validity) or a new programme with levels on asks for a reclassification of every
  member at the next run. Chunks of 2,000, only the members whose level changes, only `level_name`; at the head office
  the changed members copied down. "Run now": `POST /loyalty/levels/run` (right `write:admin-loyalty-levels-run`,
  given to ADMIN), `GET /loyalty/levels/run` (the state and the last result). Event `LOYALTY_LEVELS_UPDATED` for a
  run that changed at least one member.
- Loyalty member levels, F3: `GET /loyalty/members` filters the cards' state in the query (`status=active` /
  `inactive`), with the search, the consent and the level: the total and the pages right (the page filtered the rows
  it had read). Release notes: the POS sentence in the IMPROVE line, a FIX line for this filter.
- Loyalty member levels, F2: `GET /loyalty/members` filters by level (`level=<name>`, `noLevel=true`) and answers
  `levels` and `levelCounts` (the members per level, one GROUP BY), only while the active programme's levels are on
  (off: the answer of 3.7.0).
- Loyalty member levels, F1 (front): the event log names the right `write:admin-loyalty-levels-run` as the Roles page
  does ("Niveaux fidélité (reclassifier maintenant)", `AdminLabels.java` written by the front's tool); the programme
  page in `docs/modules/loyalty.md`.
### DB script
- `db/3.8.0/update.sql`: the version check (3.7.0 / 3.8.0), an empty `release-notes` section and `APP_VERSION` 3.8.0.
  One script for the whole version: a step that needs the database adds its section there, never a file beside it.
- Section `loyalty-levels` (B1): `loyalty_program.levels_enabled` bit, `level_validity_months` int (nullable, no
  backfill) and the table `loyalty_program_level` with its foreign key, in Hibernate's form (`LoyaltyLevelsScriptTest`);
  the release notes' first line (NEW, the levels).
- Section `loyalty-levels` (B2): `loyalty_member.level_name` nvarchar(50) and `last_purchase_at` datetime2 (nullable,
  no backfill), in Hibernate's form (`LoyaltyLevelsScriptTest`).
- Section `loyalty-levels` (B5): `loyalty_program.levels_reclass_requested_at` datetime2 (nullable, no backfill), in
  Hibernate's form. The release notes rewritten: three NEW lines (the levels, the validity and the night run, the
  reclassification and the head office).
- Section `loyalty-levels` (F2): the index `ix_loyalty_member_level_name` on `loyalty_member (level_name)` (the members
  page's count per level and its filter), in Hibernate's form; the release notes' fourth line (IMPROVE, the members page).
- The close (2026-12-14): the header as released; the release notes, 7 lines: the five of the steps plus two NEW lines,
  the new right and signing in again, and the level at a store whose loyalty the head office holds (updated at the
  store's next pull, the points immediate). Parsed by SQL Server (`SET PARSEONLY ON`), not run on any database.

### Config
- `loyalty.levels.night-hour` (core, both applications; optional): the hour of the levels' night run, 0 to 23; absent
  or empty 2 (02:00); another value stops the start. In both reference files.

### Build
- Version 3.8.0 in every pom; the configuration keys record (`configuration-keys.txt`) says `app.version=3.8.0`.

## 3.7.0 — released 2026-12-14 (branch `release/3.7.0`, tag `v3.7.0`, opened from tag `v3.6.0` on 2026-12-06)

Topics: sellers ("conseillers de vente", `docs/modules/sellers.md`): a seller on each ticket line, set at the till, and
the report per seller; loyalty members (`docs/modules/loyalty.md`): indexes, Arabic names, the search by a whole card,
a typed card number, the members import of the head office; the exchange (`docs/roadmap/exchange.md`): at the till,
between stores, and the return vouchers of other stores; ZEN own stores (`docs/modules/erp-sync.md`, steps Z1 to Z10,
one reference point de stock); the ERP barcodes import's one row; the fixes of the test rounds. The screens:
`../ZSRetail-Front/CHANGELOG.md`, 3.7.0.

### Before deployment (a customer at 3.6.0)
1. **The script before the WAR**, on each installation (every store and the head office):
   `core/src/main/resources/db/3.7.0/update.sql` (sqlcmd `-I -f 65001`; in SSMS open it as UTF-8), then
   `SELECT version FROM APP_VERSION` gives `3.7.0`; then the 3.7.0 WAR of the installation's type and the 3.7.0 front,
   together, and reload the till's pages. It is **the only script of 3.7.0** (one section per step). It stops, changing
   nothing, while `APP_VERSION` is not 3.6.0 or 3.7.0 (an older database runs the scripts of the versions in between
   first, in order, `docs/deploy-note.md`); it may run again (it adds only what is missing and writes the release
   notes again). It prints what it did. A new installation (an empty database) runs no script.
2. **A head office with a long history runs the script stopped**: section `arabic-names` changes three name columns
   of `ho_ticket` from `varchar` to `nvarchar` (every row is rewritten; not measured at ZEN's size, 3.1M tickets) and
   `ho-returned-lines` builds two indexes on `ho_ticket` and `ho_return`; a store builds `ix_sales_line_seller`,
   `ix_payment_reference` and `ix_return_line_original_sales_line`. On SQL Server Standard or Express these block the
   tables' writes while they run.
3. **In a network, the head office first** (`docs/deploy-note.md`, "Upgrade from 3.6.0 to 3.7.0"): a 3.6.0 head office
   ignores the sellers of the copies (the names would be lost), and answers `EXISTS` to a typed loyalty card another
   store already holds (loyalty members step 2a). The reverse is safe: a 3.6.0 store ignores the new switches of the
   heartbeat answer.
4. **Every user signs out and signs in again** after the upgrade (and after turning the sellers on): the rights are
   read at sign-in, so a session opened before shows neither the Sellers menu nor the report.
5. **A customer who touches nothing sees no other change of behaviour.** Every new module is off until its line or
   setting: `seller.enabled=true` in the store's outside file (then `SELLER_MODE` in General setup, and the sellers
   created before the till uses them); General setup "Autoriser l'échange" (`EXCHANGE_ENABLED`, false; the script adds
   the row, and `RETURN_VOUCHER_ENABLED` true, the returns of before); on the head office's Stores page, per store,
   "Participe aux échanges inter-magasins" and "Accepte les bons des autres magasins" (off). The members import is a
   head office page for a user with `write:admin-loyalty-import` (ADMIN).
6. **What changes for everybody:** running a data import needs `write:admin-data-import` (ADMIN gets it at the start;
   another role that ran imports gets it on the Roles page), the preview `read:admin-data-import`; an empty
   `MAX_DAYS_FOR_RETURN` is no limit; the till hides its Returns button when no return mode is on; a voucher partly
   used prints a voucher for the rest; the POS member search shows at most 50 members.
7. **ZEN own stores and ParaFendri stores**: this version needs the Business Central extension with the page
   `storeStockLevels` (ZEN 1.0.0.4; ParaFendri: to be confirmed by Sayf). Without it the stock popup ("stock in all
   locations") shows the "ERP refused" error. ZEN's head office of the own stores: one stock point with the reference
   code, assigned to the 34 stores (`docs/modules/erp-sync.md`, "ZEN own stores: one reference point de stock").
8. **Carried to 3.8.0**: the 58 mm scan test of a `VOU-<store code>-yyyyMM-NNNNNN` voucher barcode
   (`docs/roadmap/exchange.md`, part 3c): print one on 58 mm paper and scan it at a till before a store uses the
   vouchers between stores on 58 mm paper.

### Features
- Sellers, B1: the switch `seller.enabled` (a store only; absent, blank or false: off; another value, or true on a head
  office: off with one WARN, never a stop), `GET /config` `sellerEnabled` and `sellerMode`, the General setup row
  `SELLER_MODE` (OPTIONAL / MANDATORY, seeded OPTIONAL on a store with the module on), the rights
  `read:admin-sellers` / `write:admin-sellers` given to ADMIN there.
- Sellers, B2: the store's table `seller` (code unique, name, card `VND-...` unique, active; no login).
- Sellers, B3: the Sellers page's API `/sellers` (list, one, create, change, active, new card, delete; the till's
  `GET /sellers/till`), the card `VND-000001...` made by the server (skipping a number an item, a barcode, a loyalty
  card, a convention card or a badge already holds), a used seller's code fixed and never deleted (decision 7), the
  events `SELLER_*` (subject `SELLER`), `sales_line.seller_id` (the generic sales-line API never writes it), the
  convention side refusing `VND-` (`CONVENTION_PREFIX_SELLER_RANGE`, kind and reason `SELLER_RANGE`).
- Sellers, B4: `sellerId` on each line of a sale, a held ticket saved, changed and paid (its free line takes the same,
  the split payment copies the held line's); an id no seller has: 400 `SELLER_UNKNOWN` (an inactive seller passes);
  `SELLER_MODE` MANDATORY: a payment with a line without a seller is refused, 409 `SELLER_REQUIRED` with the lines'
  positions, the tax stamp line excepted, a hold never refused; the module off, the id is ignored.
- Sellers, B5: the lines read back carry `sellerId`, `sellerCode`, `sellerName` (absent without a seller): the sale's
  and the held ticket's answers, the held tickets, the table tickets, the split part, a ticket's details, the return
  screen's lines and a return's details (its sold line's seller, decision 5). One query per ticket, none without a
  seller; the names are read with the module off too (a ticket sold while it was on).
- Sellers, B6 (decision 8): the head office copies of the tickets and returns carry each line's `sellerCode` and
  `sellerName` (a return line its sold line's), stored in `ho_ticket_line` / `ho_return_line`; a line without a
  seller writes no key, so the copies and their hashes of before are unchanged (nothing sent again).
- Sellers, F1 (front): `AdminLabels` regenerated from the screens: `SELLER_MODE` is "Caisse et clôture › Vendeur sur
  chaque ligne" (its place on the General setup page), `read:admin-sellers` and `write:admin-sellers` named. The
  screens F1 to F5: `docs/modules/sellers.md`, "For the screens".
- Sellers, B7: the report per seller `GET /sellers/report` (period, optional seller): per seller the tickets, quantity,
  sales HT / TTC (the sales report's amounts: `SalesReportService.LINE_KEPT` shared, so the total row is the sales
  report's total), average basket, the returns of the period on the seller of the sold line (at what was given back)
  and the net; a "Sans vendeur" row and the store's total; a ticket with two sellers counts once for each. Its right
  `read:admin-report-sellers` (given to ADMIN where the module is on, named in `AdminLabels`), the refusal
  `SELLER_REPORT_PERIOD`. The tickets' Excel export carries each line's `sellerCode` and `sellerName`.
- ZEN own stores, step Z1 (`docs/modules/erp-sync.md`, "ZEN own stores"): the connector `zen` also runs on a ZEN own
  store, a store whose catalogue, customers and supply come from the ERP (as a ParaFendri store); any other installation
  but the franchise head office still stops the start, with a message naming both. Its abilities gain
  `WHOLE_TICKET_EXPORT`, `TRANSFER_RECEPTION` and `LOCATION_STOCK` (nothing changes on the franchise head office or
  its stores). The franchise head office's beans (catalogue source and settings, supply invoices and their check) exist
  on it only. No call to Business Central yet: Z2 to Z10 follow, a ZEN own store is not to be installed before.
- ZEN own stores, steps Z2 and Z3 (`docs/modules/erp-sync.md`, "ZEN own stores, steps Z2 and Z3"): every read of a ZEN
  own store, GET only, as a ParaFendri store: the locations (the admin picks the store's own), the store's one customer
  (`customerNo` of its row of `locations`, then `customers`; the default customer set by hand), and the catalogue of
  IMPORT_CATALOGUE: the four levels of `itemCategories`, the `stockPoints` rows of the store's location mapped as on the
  franchise head office (codes `itemNo~variantCode`, prices before VAT, VAT, blocked flags, a row of the old page
  refused), from the checkpoint by `lastModifiedDateTime ge`, and `barCodes` with the variant (from the checkpoint,
  plus those of the run's items). A row in clearance sells at its clearance price, the public price struck through at
  the till, as on a franchise store (`ErpItemDTO.publicPrice`, written to `item.clearance` / `item.public_price` by the
  store's import only when a ZEN own store's read gives it). The franchise head office reads as before (its fetches
  answer none; `ZenStoreReads` exists on the own store only). No item images on a ZEN own store yet. Still no write to
  Business Central.
- ZEN own stores, steps Z4 and Z5 (`docs/modules/erp-sync.md`, "ZEN own stores, steps Z4 and Z5"): a ZEN own store
  sends its tickets and asks their invoices, as a ParaFendri store. A ticket: looked up by `ticketNo` first (found: not
  posted again, the "different amount" rule applies), then one POST `salesOrders` with its lines, each code cut at its
  first `~` into `itemNo` and `variantCode` (none for the tax stamp), `pricesIncludingVAT` false, prices without VAT.
  An invoice: looked up in `salesInvoices` by `orderNo` first; the order's `billToName` / `vatRegistrationNo` set by
  PATCH while not shipped; then POST `shipAndInvoice`; no answer in time: looked up again; a PDF Business Central could
  not make (`pdfError`): invoiced without its PDF, said in the message. The connector's guard allows these three writes
  on an own store only; the startup line names them. The franchise head office is unchanged.
- ZEN own stores, steps Z6 and Z7 (`docs/modules/erp-sync.md`, "ZEN own stores, steps Z6 and Z7"): a ZEN own store
  sends its returns and its sessions' closings, as a ParaFendri store. A return: looked up by its ticketNo (the store's
  code, "-", the return number) first, then one POST `salesReturnOrders` with its lines and `originalTicketNo`, each
  code cut into `itemNo` and `variantCode`, `pricesIncludingVAT` false, no `returnReasonCode`; Double answered: kept,
  warned. A closing: looked up by store and number first, then one POST `posClosings` with its payments (all or
  nothing; BC's "déjà reçue" a success), the cash refunds in `cashedReturnCount` / `cashedReturnAmount`, each payment's
  class the payment method's code. The guard allows these two POSTs on an own store only; the startup line names them.
  The franchise head office is unchanged.
- ZEN own stores, steps Z8 and Z9 (`docs/modules/erp-sync.md`, "ZEN own stores, steps Z8 and Z9"): a ZEN own store
  reads an item's stock in every location live (`locationstock.enabled`), `stockLevels` filtered on `itemNo` and
  `variantCode` cut from the item code (no `~`: `itemNo` only), and receives its transfers
  (`transferreception.enabled`): `transferOrders` of its location with their lines, each line's `qtyToReceive` set by
  PATCH on its own id, POST `receiveTransfer` (120 s), as a ParaFendri store; the local count and scans unchanged, each
  line matched by NAV item number and variant. The guard allows the PATCH of a transfer line and the POST
  `receiveTransfer` on an own store only; the startup line names them. The franchise head office is unchanged.
- Exchange, part 1a (`docs/roadmap/exchange.md`): the return modes of a store. Two General setup rows on a store,
  `RETURN_VOUCHER_ENABLED` (default true; the row absent: true, every store before) and `EXCHANGE_ENABLED` (default
  false; the row absent: false; the exchange itself comes with parts 1b and 1c), read with `ENABLE_SIMPLE_RETURN` in one
  place (`core.returns.ReturnSettings`). `GET /config` `returnModes` `{cashRefund, voucher, exchange}` (null on a head
  office): the till hides its Returns button when none is on. A voucher return with the voucher off is refused
  (`Return voucher is not enabled`); a cash return stays ruled by `ENABLE_SIMPLE_RETURN`; a ticket paid with scanned
  tickets with the voucher off is refused when it is looked up and by the return (`Ticket paid with scanned tickets: no
  cash refund, and the return voucher is not enabled`); with the voucher on its 3.2.0 refusal of cash is unchanged.
  `MAX_DAYS_FOR_RETURN` empty (or spaces) is no limit, without the error line of before. `GET
  /return-header/ticket-details` gains `isReturnVoucherEnabled`, `isExchangeEnabled`, `paidByScannedTickets`. With the
  defaults nothing changes; nothing added on a sale. `AdminLabels` regenerated from the screens (the two rows; "Autoriser
  le remboursement en espèces" for `ENABLE_SIMPLE_RETURN`).
- Exchange, part 1b (`docs/roadmap/exchange.md`): the back end of the exchange, a store only. `POST /exchange`
  (`ExchangeAPI`, `ExchangeService`) takes the goods given back (`returnRequest`, as process-return) and the new
  ticket (`saleRequest`, as process-sale, its payments the customer's for the difference only) and does both in one
  transaction: the return by `ReturnHeaderService.processReturnForExchange` (always a voucher return, its voucher the
  credit, made even with `RETURN_VOUCHER_ENABLED` off and for a ticket paid with scanned tickets; no `RETURN_DONE`),
  then the ticket by `SalesHeaderService.processExchangeSale`, paid with that voucher for min(credit, total) plus the
  customer's payments. The rest of a bigger credit stays on the voucher when it is allowed; else the request needs
  `forfeitConfirmed` (409 `EXCHANGE_FORFEIT_NOT_CONFIRMED` with the amount, nothing saved) and the rest is kept as
  `return_voucher.forfeited_amount`, the voucher closed. Never money back: customer payments with a credit that covers
  the ticket are refused (400 `EXCHANGE_PAYMENT_NOT_NEEDED`). Other refusals: 409 `EXCHANGE_NOT_ENABLED`, 400
  `EXCHANGE_RETURN_REQUIRED`, `EXCHANGE_NO_NEW_ITEM`, 409 `EXCHANGE_VOUCHER_METHOD_MISSING` (no method of type
  `RETURN_VOUCHER`; its being shown at the till does not matter); the return's and the sale's own refusals as their
  endpoints answer them. The return and the ticket name each other (`exchange_sales_header_id`,
  `exchange_return_id`); the return keeps its type `RETURN_VOUCHER`, so the ERP export, the closing and the tickets
  X / Z read it as any voucher return (proved on NAV and Business Central). The voucher's payment is marked
  `payment.exchange_credit` and always earns loyalty points (`LoyaltyService.pointsPaymentShare`); the new ticket takes
  the member of the ticket given back. New event `EXCHANGE_DONE` (Notable): the ticket, the return, the new ticket, the
  credit, the total, the difference paid, the rest. The payments' export of an exchange ticket starts after the commit.
  The right is the return's (`MAKE_RETURN`, badge fallback). `GET /return-header/ticket-details`: a ticket paid with
  scanned tickets, the voucher off, is let through while the exchange is on. The answers of process-sale and
  process-return are built by one method each (`saleAnswer`, `returnAnswer`), reused by `/exchange`, unchanged.
  `ReturnVoucherService.getRemainingAmount` less the amount given up (none before). `AdminLabels`: the label of
  `ERP_SYNC_ITEMS_REFERENCE` dropped (a read-only row the connector writes, never changed from a screen: no setting
  event names it), so `tools/admin-labels-check.mjs` passes again. Nothing changes on a normal sale or return.
- Exchange, part 1c (`docs/roadmap/exchange.md`): the new ticket of an exchange takes the original ticket's customer
  (the default customer when it had none), forced by the server like the loyalty member; the request's `customerId`
  is not read, also with the customer selection off. A convention's accepted payment methods judge only the customer's
  payments for the difference: the exchange's credit passes. `GET /return-header/ticket-details`: the ticket summary
  gains `loyaltyMember` (id, card number, names, points) for the till. A normal sale unchanged. The front of the
  exchange: `../ZSRetail-Front/CHANGELOG.md`.
- Exchange, part 1d (`docs/roadmap/exchange.md`): an exchange's new ticket answers `exchange` (the original ticket,
  the return, its lines, the credit, the credit used, the rest: `NONE` / `KEPT_AS_VOUCHER` with the voucher /
  `FORFEITED` with the amount given up) in process-sale's shape: `POST /exchange`, the receipt, the history's detail
  and reprint (`ExchangeTicketInfo`; another ticket: nothing, no query). Lists: `GET /sales-header/history` gains
  `exchangeReturnId` / `exchangeReturnNumber`, `GET /return-header/history` and `/{id}/details` gain
  `exchangeSalesHeaderId` / `exchangeSalesNumber` and the voucher's `forfeitedAmount` (only on an exchange's
  documents). The change of payment method refuses the exchange's credit row and a change to a return voucher on an
  exchange ticket: 409 `EXCHANGE_CREDIT_PAYMENT_LOCKED`, nothing written. Tickets X / Z (session and store): the
  returns block gains `exchangeCount` / `exchangeAmount` ("dont échanges", already counted under the voucher: the
  figures unchanged). Day journal: `exchange: true` on an exchange's return and new ticket (absent otherwise). Session
  details: `exchangesCount`, `exchangesAmount`. Head office copies: the ticket carries `exchangeReturnNumber`, the
  return `exchangeSalesNumber` and `voucherForfeitedAmount` (NON_NULL: another copy's JSON and hash as before; an
  older head office ignores them, every copy DTO has `ignoreUnknown`), kept in `ho_ticket` / `ho_return` and
  shown in the head office's tickets and returns (`ConsolidatedSalesService`).
- Exchange step 2, part 2a (`docs/roadmap/exchange.md`): the switch "Participe aux échanges inter-magasins" of a
  store's row on the head office Stores page (`ho_store.foreign_returns`, `Store.foreignReturns`: false on create
  unless sent, kept by a `PUT` without it, null read as false), sent with each heartbeat answer
  (`HeadOfficeHeartbeatAnswerDTO.foreignReturns`; an older store ignores it) and saved at the store in
  `hol_link_right` (code `FOREIGN_RETURNS`, `ForeignReturns`, every store linked to a head office; never received:
  off; an answer without it keeps the saved value). `GET /config` gains `foreignReturnsEnabled` (false without the
  bean). Part 2a carries the switch only: nothing changes at the till until parts 2c and 2d.
- Exchange step 2, part 2b (`docs/roadmap/exchange.md`): the head office's two live calls of the exchanges between
  stores, under `/ho/**` (the store's key). `GET /ho/tickets/{number}`: the ticket copy with this number whatever its
  store, its lines with what every store already returned and what is left, whether it has a convention card or a
  loyalty card; refused with a code each: `FOREIGN_RETURNS_OFF` (403, the asking store), `FOREIGN_TICKET_UNKNOWN` (404),
  `FOREIGN_TICKET_AMBIGUOUS` (409, never one picked), `FOREIGN_TICKET_STORE_OFF` (403). `POST /ho/returns/live`: one
  return copy, the ticket's row locked, the quantities counted again, saved by the push's upsert (a repeat or the later
  push only updates it); 409 `FOREIGN_RETURN_OVER` / `FOREIGN_RETURN_LINE_UNKNOWN`, 400 `FOREIGN_RETURN_INVALID`. The
  returned quantity is computed from the return copies (no table); an old return without line numbers is matched by its
  item code. The copies: a return line carries `originalLineNo` (its place in the ticket's copy) only from a store
  taking part, a return `originalStoreCode` only on another store's ticket (both absent otherwise: the copies and hashes
  of before); the head office keeps them when a later copy comes without them.
- Exchange step 2, part 2c (`docs/roadmap/exchange.md`): a store taking part in the exchanges between stores gives
  back, in an exchange only, a ticket of another store. ticket-details asks the head office (call 1) when the ticket is
  not this store's and the switch is on (read at each lookup; off: the 400 of before, no call): the same answer plus
  `foreign: {storeCode, storeName}`, its lines by `lineNo`, an item unknown here not returnable, the exchange only.
  POST /exchange reads the ticket again, makes the return in a new `ForeignReturnService` (`doProcessReturn` not
  changed: items by code, the store's return period on the ticket's date, the amounts as for a ticket of this store),
  keeps a snapshot of the ticket and its lines on the return, and asks the head office to check and save it (call 2)
  as the last step before the commit: not answered or refused, everything rolls back. Refused: a ticket with a
  convention card or a loyalty card (until 2e), process-return of such a ticket (`FOREIGN_EXCHANGE_ONLY`). The
  readers of the original ticket use the snapshot (copies, journal, receipt, ERP export: the number as text, the
  customer when this store has it, else the default one). RFID tags and the sellers of the return lines left out.
- Exchange step 2, part 2d (`docs/roadmap/exchange.md`): the selling store protects its own tickets. Switch on, every
  return or exchange of the store's own ticket asks the head office (call 2, the push's own copy) as its last step
  before the commit: over what the other stores left (`FOREIGN_RETURN_OVER`, the stores named in `params.stores`)
  everything rolls back; offline, too slow (the convention question's 1 s / 2 s, no new key) or any other refusal, the
  return goes on, its copy leaves with the scheduled push, and one event `RETURN_NOT_CHECKED` (Alert) says so. The
  lookup of an own ticket asks the head office once: each line's `returnedElsewhere`, its remaining quantity and
  amount less the other stores' share, a line taken back entirely elsewhere listed as not returnable; no answer, the
  local figures. process-return answers a coded refusal `{error, code, params}` (it was a 500). Head office: the
  ticket's lines say which store returned how much (`returnedBy`), a number printed by several stores is the asking
  store's own ticket. Switch off or no sales push (`OwnReturnGuard`, `SALES_TO_HEAD_OFFICE`): no call, no query.
- Exchange step 2, part 2e (`docs/roadmap/exchange.md`): the loyalty of a ticket of another store. A store whose
  loyalty is the head office's now exchanges a ticket sold with a loyalty card (a convention card ticket stays
  refused): call 1 answers the card, the points earned and redeemed, the deduction, the earn base, the programme, the
  lines that earned none and what the earlier returns of the ticket took in every store (the return copies' points,
  else the head office's movements); the store takes back only the rest with the selling store's rules
  (`LoyaltyService.applyForeignReturn`, the same private rules as `applyReturn`) on its member of the card, the credit
  refunds only the money paid on a ticket paid partly with points, the converted points go back, and the new ticket
  is the member's. Loyalty local in the store: `FOREIGN_LOYALTY_TICKET` as before; new refusals
  `FOREIGN_LOYALTY_MEMBER_UNKNOWN` (the card not among the network's members here yet) and
  `FOREIGN_LOYALTY_BASE_UNKNOWN` (a ticket with points but no earn base: sold before 3.6.0). The selling store's own
  return of a card ticket asks the head office once for the other stores' points and counts them (a tier's fall is
  never removed twice); no answer: its own figures, no second wait for call 2. Copies: `loyaltyEarnBase` on the
  ticket, `loyaltyEligible` (false) on its lines, the return's `loyaltyPointsReversed` and `loyaltyPointsGivenBack`,
  each sent only when set. The rows go up with LOYALTY_PUSH; no new job, key or bean.
- Exchange, fixes after the screen test: new event `FOREIGN_RETURN_REFUSED` (Alert): each refused attempt between
  stores (a `FOREIGN_*` refusal: already returned in another store, head office not answering or refusing, a store not
  taking part, ambiguous number, convention ticket, loyalty refusals, unknown item, exchange only), the gesture, the
  ticket and the reason, written at once; never for a number no store has. `TillEvents.foreignReturnRefused`, from
  `ExchangeAPI` and `ReturnHeaderAPI` (ticket-details, process-return).
- Exchange step 3, part 3a (`docs/roadmap/exchange.md`, "Step 3 — vouchers of other stores"): the switch "Accepte les
  bons des autres magasins" of a store's row on the head office Stores page (`ho_store.foreign_vouchers`,
  `Store.foreignVouchers`: false on create unless sent, kept by a `PUT` without it, null read as false), sent with
  each heartbeat answer (`HeadOfficeHeartbeatAnswerDTO.foreignVouchers`; an older store ignores it) and saved at the
  store in `hol_link_right` (code `FOREIGN_VOUCHERS`, `ForeignVouchers`, every store linked to a head office; never
  received: off; an answer without it keeps the saved value). `GET /config` gains `foreignVouchersEnabled` (false
  without the bean). Independent of step 2's switch. Opens nothing by itself; part 3b numbers the vouchers with it.
- Exchange step 3, part 3b: while the store takes part in the vouchers between stores, a new return voucher is numbered
  `VOU-<store code>-<yyyyMM>-<NNNNNN>` (e.g. `VOU-STORE-B-202612-000001`; the store code is `DEFAULT_LOCATION`):
  unique in the network, never a number of before. The counter of the store and the month is the row `VOU` of the new
  table `number_counter` (`VoucherNumbers`), updated in the return's transaction: two returns at the same time both
  succeed with the next numbers, a return rolled back gives its number back, a new month starts again at 1. Switch
  off, or a store code that cannot go in a barcode (WARN line): today's number, unchanged. Existing vouchers keep their
  numbers; return numbers (`RET-`) unchanged.
- Exchange step 3, part 3c (`docs/roadmap/exchange.md`, "Part 3c"): the head office registry of the stores' return
  vouchers (`ho_voucher`) and of the uses held through it (`ho_voucher_use`, HOLD / CONFIRMED / RELEASED). Filled from
  the return copies (`HoVoucherRegistry`, in the copy's transaction; `ReturnCopyDTO.voucherUsedAmount`, sent only
  while the store takes part, every other copy unchanged; a voucher use then moves its return's `updated_at` so the
  push sends it again), a one-time snapshot of the store's open vouchers when its switch turns on (`VoucherSnapshot`,
  after the heartbeat, until acknowledged), and an early sales push after a new voucher or a use (`VoucherEarlyPush`,
  after the commit, never slowing or failing the return). New store endpoints at the head office: `GET
  /ho/vouchers/{number}`, `POST /ho/vouchers/{number}/hold` (row lock, repeatable, never above the rest), `POST
  /ho/vouchers/{number}/release`, `POST /ho/vouchers/snapshot`, with coded refusals (unknown, not arrived, ambiguous,
  issuing store off or offline, expired, used up, over). No store calls them yet: the POS machines behave as today.
- Exchange step 3, parts 3d + 3e (`docs/roadmap/exchange.md`, "Parts 3d + 3e"): while the vouchers switch is on, a
  store takes a voucher of another store and protects its own (`NetworkVouchers`). Validate asks the head office (the
  rest, the issuing store; for its own voucher the smaller rest). A sale's voucher payments are held at the head office
  as the last step of the sale (direct sale, exchange ticket before its call 2, parked ticket completed), one hold per
  voucher, released after a rollback (best effort); the exchange's own credit voucher is never sent. Another store's
  voucher: never debited locally, refused with the head office's code or `FOREIGN_VOUCHER_HEAD_OFFICE_OFFLINE`; its own:
  refused when ambiguous (an old number open in two stores), used up, over or expired, else lenient when the head
  office does not answer or does not know it yet (local balance, event `VOUCHER_NOT_CHECKED`, Alert). New
  `payment.voucher_store_code` and `return_voucher.checked_used_amount`; the copies and the snapshot report only the
  uses not held at the head office (used − checked: decision 1); a head office snapshot never closes a voucher other
  stores hold or confirmed (decision 2). Switch off: today's code, no head office call.
- Exchange step 3, part 3f (`docs/roadmap/exchange.md`, "Part 3f"): the payment copy gains `voucherNumber` and
  `voucherStoreCode`, only when set (every other copy unchanged). The head office confirms a sale's hold from its
  ticket copy (safe to repeat; a checked payment without a live hold is recorded confirmed, WARN) and releases the
  hold of a lost answer (the payment without its store: the store reports that use itself). A use confirmed in
  another store is copied down to the issuing store alone (new domain `VOUCHER_USES`, the existing copies-down job),
  which raises the voucher's used and checked amounts together and keeps where it was used (`return_voucher_use`);
  the heartbeat's `voucherUsesVersion` keeps a store whose switch was turned off pulling until nothing waits. Holds
  never confirmed: `GET /admin/headoffice/voucher-holds/unconfirmed` (after
  `headoffice.voucher-hold-unconfirmed-after-hours`, nothing released automatically) and the release by hand `POST
  .../{id}/release` (new right `write:admin-headoffice-voucher-holds`, given to ADMIN; event `VOUCHER_HOLD_RELEASED`;
  `released_by`). A store taking part without a sales push is refused another store's voucher
  (`FOREIGN_VOUCHER_NO_SALES_PUSH`), its own stay lenient; the Stores rows carry `foreignVouchersWithoutSalesPush`.
- Exchange step 3, parts 3g + 3h (`docs/roadmap/exchange.md`, "Parts 3g + 3h"): the answers of process-sale,
  complete-pending and the exchange gain `vouchers` (only when the ticket was paid with one: number, amount, store,
  foreign, rest, initial amount, expiry; `SaleVouchers`), for the payment row's store and the "reste" slip printed after
  a partial use (own vouchers too, every store); `/sales-header/{id}/details` carries them without the rests. The
  return detail's voucher lists its uses (`returnVoucher.uses`: this store's tickets and the uses copied down;
  `VoucherUsesList`). Head office: `GET /admin/headoffice/vouchers` (`HoNetworkVouchers`: the registry with each
  voucher's rest and uses, filters store / status / number, the tiles' summary), new right
  `read:admin-headoffice-vouchers` given to ADMIN, which the unconfirmed list now needs too (was the Stores page's). The
  day journal shows a voucher of another store as its own entry « <method> (STORE) ». Events
  `FOREIGN_VOUCHER_USED` (Notable) and `FOREIGN_VOUCHER_REFUSED` (Alert, never for an unknown number).
- Exchange step 3, after the screen test (`docs/roadmap/exchange.md`, "Step 3, fixes after the screen test"): an
  over-used voucher is shown and flagged. Head office `GET /admin/headoffice/vouchers`: `rest` below 0 when over-used
  (no longer capped at 0), `overUsedAmount`, `displayStatus` (OPEN, USED_UP, OVER_USED, CLOSED; the stored `status`
  unchanged), the status filter on `displayStatus`, the tile `overUsedVouchers`, `openVouchers` counting the vouchers
  with something left; a WARN line when a return copy or a snapshot takes a voucher below 0. Store: the Alert
  `VOUCHER_OVER_USED` when a use copied down takes the voucher above its amount; the return detail's
  `returnVoucher.overUsedAmount` and `notChecked` on its own tickets paid without the head office's check (when the
  voucher was used elsewhere); the Retours list's `usedElsewhereCount` / `usedElsewhereAmount`.

### Enhancements
- Loyalty members, step 1 (before the members import; `docs/modules/loyalty.md`, "Members: indexes, names, search,
  numbering (3.7.0)"): the search finds a whole card number first (`findByCardNumber`, the unique index): the POS search
  answers that active member alone, the Members page that member (active or not). `GET /loyalty/member/search` now
  answers an object `{members, truncated, exactCard, limit}` (before: a list): at most 50 members
  (`LoyaltyService.SEARCH_LIMIT`), oldest first, the active ones filtered in the query, `truncated` when more match.
- Loyalty members, step 1: the next card number (`LYL-`, `LYL-HO-`, `LYL-<store>-`) by one SQL `MAX` over the prefix
  (`LoyaltyMemberRepository.findMaxCardSequence(pattern, prefixLength)`, an index seek) instead of loading every card
  of the prefix; the same numbers as before (checked read-only on the dev databases). The head office's start
  (`HoLoyaltyService.currentTargets`) reads the card numbers only (`findAllCardNumbers`), not every member.
- Loyalty members, step 1: `LoyaltyMember.firstName` / `lastName` `@Nationalized` (an Arabic name was saved as `?`);
  indexes on `loyalty_member.phone` and `loyalty_transaction.loyalty_member_id` declared on the entities.
- Loyalty members, step 1 clean-up: the other columns a member's name reaches `@Nationalized` (an Arabic name was
  saved as `?`): `HoTicket.customerName`, `cashierName`, `loyaltyMemberName`; the store's `DownRecord.recordName`,
  `reason`, `info`, `LoyaltyMemberCopy.lastError`, `LinkExchange.error`.
- Loyalty members, step 2a (`docs/modules/loyalty.md`, "A card number typed in the member form"): `POST
  /loyalty/member` takes an optional `cardNumber` (empty: made as before), stored as typed, trimmed, checked by
  `LoyaltyCardCheck` (one check for the form and the import to come): 50 characters, no blank or control character,
  not `LYL-...` nor `VND-...`, not already a member's card (any case, inactive too), a merged card, a convention card,
  an item code, a barcode or a user's badge; each refusal its code `LOYALTY_CARD_*` and `field: "cardNumber"`. The card
  never changes: an update carrying another one is refused, 409 `LOYALTY_CARD_IMMUTABLE`.
- Loyalty members, step 2a, shared loyalty: the head office accepts a known card only from the store that created it
  (before: `EXISTS` for any store, two people could share one card); other senders, a card the head office made
  included, get it rejected `LOYALTY_CARD_TAKEN` (`LoyaltyMemberResultDTO.code`), a typed card runs the whole check
  there too. A store creates a typed card at the head office first, at enrol: a refusal is shown at once, the head
  office unreachable gives 503 `LOYALTY_CARD_NEEDS_HEAD_OFFICE` (an empty card still works offline). **Deploy the head
  office before its stores.**
- Loyalty members, step 2b (`docs/modules/loyalty.md`, "Members import"): the members import of the head office, back
  end only (`core.loyaltyimport`, the API `/loyalty/import` for the front's tab to come). The file ZEN fills (sheet
  `Adhérents`, the nine columns a contract, streamed: built for 200,000 lines; at most 100 MB and 500,000 lines); each
  line a refusal (a mandatory field) or warnings (an optional field left empty), with its row and reason in fr / en /
  ar; the shared `LoyaltyCardCheck` on the whole list, the phones unique (refused, never merged), a card of a former
  import `LOYALTY_IMPORT_ALREADY_IMPORTED`; chunks of 2,000 in JDBC batches, `created_by` `IMPORT:<run>`, one opening
  `ADJUSTED` row "Solde d'ouverture" per balance, one copies-down record per chunk; the run's function required when
  an active one exists; dry run; one import at a time; the run's record and lines, the report file; the uploaded file
  deleted at the run's end, a run left running marked `INTERRUPTED` at the start. The right `write:admin-loyalty-import`
  (ADMIN at the head office), the event `LOYALTY_MEMBERS_IMPORTED`.
- ZEN own stores, step Z10 (Réception transfert): each line of a reception carries its local item's
  `variantDescription` (`TransferReceptionLineDTO`), so the page can tell two variants of one item apart; null for an
  item without variants and for a line without a local item (nothing changes for them).
- ERP barcodes import: one row per import in the ERP communications log (`IMPORT_ITEM_BARCODES`), WARNING when a
  barcode was left out, else SUCCESS, its real start and end, the counts (read, saved, new, updated, skipped: item not
  in this store, skipped: empty barcode) as JSON in its response and, on a WARNING, in its message; no more one WARNING
  row per barcode left out (a first ZEN own store run wrote about 172,000). The barcodes left out are only in the
  application log, one WARN line per window of 1,000 rows. The other imports unchanged.
- ZEN own stores, one reference point de stock (BC extension 1.0.0.4): a store's catalogue reads the `stockPoints`
  rows of its reference, `stockPointLocationCode` of its own row of `locations` (blank, the store not in `locations`, or
  an older extension refusing the field: its own code, as before). A new reference reads every item and every barcode
  once (the checkpoints ignored for that run) and is remembered in the General Setup row `ERP_SYNC_ITEMS_REFERENCE`
  only once the barcodes are read (empty: the store's own code). Items the new reference does not carry stay as they
  are. The run's summary and log name the reference. erp-api: `ErpStoreLocation.lastItemsReference()` /
  `saveLastItemsReference()`, default methods (EMTOP, ParaFendri, the franchise side unchanged). Tickets, returns,
  closings, transfers and the customer keep the store's own code.
- Stock in all locations (ZEN own stores and ParaFendri): read from the page `storeStockLevels` (stock per store, the
  stores marked "magasin ZS Retail" only; depots no longer listed), no longer `stockLevels`, same filter; no fallback, a
  BC without the page is refused ("ERP refused"). No change in core or in the front.

### Fixes
- Exchange step 3, after the screen test: a store learns the other stores' uses of its vouchers at its next heartbeat
  (an ONLINE answer whose `voucherUsesVersion` is above its cursor pulls `VOUCHER_USES` at once, `HeartbeatJob`), not
  only at the copies down (`headoffice.pull.interval-seconds`, 30 minutes by default): its offline leniency used a stale
  balance, and a voucher used 22.610 at store B was taken whole at its own store while the head office was down. Nothing
  on the sale path; no fetch without an announced change.
- Return detail: the voucher's uses read by an index (`ix_payment_reference`), the number sent as varchar
  (`PaymentRepository.findVoucherUses`); it read the whole payment table.
- Store Retours list (`GET /return-header/history`, F8): the page is read in one query (`ReturnHistoryRows`: the fields
  the list shows, left joins on the ticket, the user, the session and its cashier, the voucher and its customer; one
  count; one query for the page's exchange ticket numbers) instead of each return loaded with its links one by one
  (8 rows about 1.7 s at store D, 10 rows about 4 s at store B). Same answer, filters, paging and sort. The type and
  voucher-status filters work: they were compared as strings with the enum columns and the list answered 500 whenever
  one was chosen; the page's voucher statuses read PENDING, USED (= COMPLETED) and EXPIRED (PENDING past its expiry
  date), an unknown value matches nothing.
- Loyalty push (exchange 2e): a movement of a return whose ticket is not in this store's database (no sale linked)
  goes up with the ticket's number (the return's `original_sales_number`), so the head office never takes its
  give-back for a manual adjustment refused without the store's adjust right (`LoyaltyMovementCopyRepository`).
- Réception transfert (ZEN, ParaFendri): the store's location not chosen yet (General setup `DEFAULT_LOCATION`) is no
  longer answered "the ERP could not be reached" (503 `ERP_UNREACHABLE`) but 409 `ERP_LOCATION_NOT_SET` (`detail`: the
  connector's text), on the list, the opening, the validation and the verification; nothing is read. The connectors
  throw `ErpStoreLocationMissingException` (erp-api, a kind of `ErpSyncWarningException`). A real connection failure
  is unchanged.
- ZEN connector (Business Central 28, own-stores head office and own stores): the barcodes of some items are asked by
  `itemNo eq 'A' or itemNo eq 'B'` (`ZenRestClient.barcodesOfItemsFilter`), no longer by
  `(itemNo eq 'A' and variantCode eq '001') or ...`, which Business Central refuses (HTTP 501 "The OData filter
  expression is not supported"): SYNC_CATALOGUE failed in its barcodes part. The head office keeps the codes asked (a
  row of another variant left out, `variant not asked`); a store imports each row on its own variant or leaves it out.
- ERP operations: a warning (`ErpSyncWarningException`: nothing done, nothing wrong) is one WARN line of
  `ErpSynchronizationManager` without a stack trace ("ERP pull operation X not done: ..."); before, an ERROR line with
  the whole stack trace. Any other failure stays an ERROR line with its stack trace.
- ERP catalogue job (`IMPORT_CATALOGUE`): with no ERP item in the installation yet, the barcodes part reads nothing,
  leaves the checkpoint `ERP_SYNC_LAST_ITEM_BARCODE` where it is and writes one WARNING row "Barcodes not read: no item
  in this store yet". Before, a company-wide read (ZEN own stores, ParaFendri) left every barcode out and moved the
  checkpoint past them, so the items imported later never got their barcodes.
- Data import (`DataImportAPI`): `/admin/import/preview` and `/execute` checked no permission (any logged user, a
  cashier included, could run an import). The preview now needs `read:admin-data-import`, the import
  `write:admin-data-import` (403 naming the right); a head office's page key `read:admin-headoffice-data-import` opens
  both there (its Roles page has no write key; no new right). The ERP's 403 stays first, the closed types' 409 after the
  right. Both store keys join `API_CHECKED_ADMIN_PERMISSIONS`: a store's ADMIN gets them at each start (a database of
  before included); every dev database's ADMIN already held them, no other role did. `DataImportApiAccessTest`.
- Loyalty members, step 2c (`docs/modules/head-office.md`, "Copies down"): a store's first pull of a large domain
  (the 198,000 imported members) failed at the head office with `transaction timeout expired` (HTTP 500), then waited
  30 minutes. Two queries of each page cost more as the domain grew. (1) The page of changes (`HoDownChangeRepository.CHANGED`)
  grouped by code and sorted by the last number: SQL Server read and sorted every change left after the cursor at each
  page (158,988 rows, 205 ms for a page of 100), a store's whole pull costing the square of its changes; now the rows
  in the order of `ix_ho_down_change_pull`, no grouping (26 reads, 4 ms for 100; 33 reads, 3 ms for 1,000, whatever
  is left), the feed keeping a code once per page. (2) The page's members (`LoyaltyMemberRepository.findByCardNumberIn`)
  sent the cards as nvarchar against the varchar column: one range per card and a filter re-converting every card
  (1,000 cards: 1.3 s, compiled in 0.4 s); now native, each card cast to varchar(50) and joined as a table of values
  (`LoyaltyMemberCardQueries`; 1,000 cards: 16 ms, compiled in 0.3 s once, lists padded to 8 sizes). On this PC the
  SQL Server process was being paged out every minute that morning: the slow queries met a stalled server and passed 15 s.
- Loyalty members, step 2c, the store: a pull of copies down answered with an HTTP status of 500 or more (the head
  office failed on its side) is retried in 10 s, up to 3 times, as a timeout already was (`CopiesDownJob.transientFailure`,
  `HeadOfficeClient.isServerError`); before, the store waited for the job's frequency (30 minutes). A 4xx or a refusal
  is not retried (the same call gets the same answer).
- Sellers, report (screen test): the rows always add up to the total row. Each row was rounded on its own and the
  total from the unrounded sum, so a ticket discount's thousandths could part them (a 5% discount on 12.308: rows
  499.475, total 499.474). The total keeps the sales report's rounding; each row gets its share of it to the
  thousandth (the rest to the largest remainders, before a seller is picked out); `SellerReportTest.rounding`.
- Cart promotion of half a millime (exchange screen test, a normal sale too): the cart pass rounds its discount once to
  the millime (half up, `Quantities.roundAmount`) and its final total from it. 5 % of 113.050 was sent raw (5.6525):
  the till showed 5.652 / 107.397 while the ticket saved 5.653 / 107.398, a discount and a total that did not add up
  to the lines. Now 5.653 and 107.397 everywhere (with the front's change).

### Build
- `devenv/db-update.ps1` (dev only): runs the whole script of the pom's version (`db/<version>/update.sql`) on every
  local database whose APP_VERSION is that version, or on the databases named (`-Databases`, `-List` to see them);
  never `pos_db_prod`, no backup, the password read from the head office's machine file. The dev databases had been
  marked 3.7.0 by the script's first sections and missed the later ones (a start adds columns, never a type or a
  nullability). Run on the nine local 3.7.0 databases on 2026-12-13: all sections now there.
- `xml-apis` excluded from `poi-ooxml` in `core/pom.xml` (it came through batik-all 1.13 → batik-dom): a duplicate of
  the JDK's `java.xml` packages (`javax.xml.parsers`, `org.xml.sax`, `org.w3c.dom`), it broke the Eclipse build of
  `LoyaltyImportFile` ("package accessible from more than one module"). No runtime change: the JDK's module always
  wins on Java 9+; `xml-apis-ext` (SVG/SMIL interfaces, used by batik) stays.

### Config
- `seller.enabled` (store, default false; the store type file says false): `docs/config/reference-store.properties`,
  and in `reference-headoffice.properties` as ignored there.
- `headoffice.voucher-issuer-offline-after-seconds` (head office, default 360, exchange part 3c): beyond it without a
  heartbeat, a store's vouchers are refused in the other stores. In `docs/config/reference-headoffice.properties`.
- The two reference files rewritten short: one comment line per key, every switch `true` where the type accepts it,
  the others commented with their reason. `configs/customers/parafendri-store.properties` brought to 3.7.0 (jobs on,
  head office link, every store module but store orders and tables); new `parafendri-headoffice.properties`.
- `configs/happyness-from-scratch/` removed (the Happyness franchise first set up on this PC, 2026-10-04; in git's
  history). The tests that pin the files of `configs/` follow the files as they are now: the two proof records written
  again (that folder's configurations gone; the stray key U+FEFF `#` of 03dc6685's record gone, "keys 128"),
  `MachineFileTest.deployFolder` (ParaFendri's head office in, that folder's out), `RfidKeyTest.everyFileOff` and
  `TransferReceptionKeyTest.files` (ParaFendri's store says true), `ErpAbilitiesTest.existingFiles` (two ParaFendri files).
- `erp.zen.*` on a store (step Z1): `reference-store.properties` gains the ZEN own store's block (address, company or
  company id, credentials, `default-vat`, the two timeouts; the API path and the page names stay the connector's
  defaults); `erp.zen.connect-timeout-seconds` / `read-timeout-seconds` written blank are their default (a blank line
  stopped the start, the head office's too). New `configs/customers/zen-own-store.properties`; the two proof records
  gain its configuration only.
- ZEN own stores, step Z10: new `configs/customers/zen-own-headoffice.properties`, the head office of ZEN's own stores
  (a second ZEN head office beside the franchise one, unchanged): catalogue from Business Central (connector zen, GET
  only), promotions and loyalty its own, the stores' tickets received, `headoffice.supply.source=NONE`, no stock, no
  store orders, as ParaFendri's head office (the same beans). Configuration only, no code; started on a new database
  (2026-12-08). The two proof records gain its configuration only; `zen-own-store.properties` names it.
- `headoffice.voucher-hold-unconfirmed-after-hours` (head office, default 24; exchange step 3, part 3f): the hours
  after which a voucher hold never confirmed is listed. In `docs/config/reference-headoffice.properties`.

### DB script
- No script for `ERP_SYNC_ITEMS_REFERENCE`: created empty at start on an installation with an ERP, as the ERP
  checkpoints (`ZZDataInitializer`).
- `db/3.7.0/update.sql`: the version check (3.6.0 / 3.7.0) and `APP_VERSION` 3.7.0. One script for the whole version:
  a step that needs the database adds its section there, never a file beside it.
- Section `seller-table` (B2): `create table seller` in Hibernate's form with `uk_seller_code` and
  `uk_seller_card_number`, on a store database only (guarded by `quick_quantity`); prints the sellers' count.
- Section `sales-line-seller` (B3): `sales_line.seller_id bigint` (no foreign key) and `ix_sales_line_seller`, on
  every database (Hibernate adds it on both applications).
- Section `ho-line-seller` (B6): `seller_code nvarchar(20)` and `seller_name nvarchar(100)` on `ho_ticket_line` and
  `ho_return_line`, guarded by those tables (a head office database).
- Section `loyalty-members` (loyalty members step 1): `ix_loyalty_member_phone` and `ix_loyalty_transaction_member`
  (Hibernate's form, each guarded by its name), `loyalty_member.first_name` / `last_name` from `varchar` to
  `nvarchar(100)` keeping their nullability (a name longer than 100: left, a WARNING printed); on every database.
- Section `arabic-names` (loyalty members step 1 clean-up): from `varchar` to `nvarchar` of the same length, keeping
  their nullability, each guarded by its table and type: `ho_ticket.customer_name`, `cashier_name`,
  `loyalty_member_name` (255), `hol_down_record.record_name` (255), `reason`, `info` (1000),
  `hol_loyalty_member_copy.last_error`, `hol_exchange_log.error` (1000); prints how many are still `varchar`. The whole
  script run twice on `pos_headoffice` and `pos_store_b`: the second run changes nothing.
- Section `loyalty-import` (loyalty members step 2b): `loyalty_import_run` and `loyalty_import_line` in Hibernate's
  form, each created when absent, and `ix_loyalty_import_line_run (run_id, excel_row)`; on every database; prints the
  runs' count. Run twice on `pos_headoffice` and `pos_store_b`.
- Section `return-settings` (exchange part 1a): `RETURN_VOUCHER_ENABLED` = true and `EXCHANGE_ENABLED` = false inserted
  in `general_setup` when absent, on a store database only (guarded by `quick_quantity`); a row there keeps its value;
  the same rows the application seeds at its start (`ZZDataInitializer`, a store only). Prints both values. Not yet run
  on a dev database (SQL Server was stopped); its text is checked by `ReturnSettingsTest.script`.
- Section `exchange-columns` (exchange part 1b): four nullable columns, null on every row of before:
  `sales_header.exchange_return_id bigint`, `return_header.exchange_sales_header_id bigint`, `payment.exchange_credit
  bit`, `return_voucher.forfeited_amount double precision`; no foreign key, no index; on every database (Hibernate adds
  them on both applications), each guarded by its table and column. In Hibernate's form (`ExchangeColumnsTest`). Not
  yet run on a dev database.
- Section `ho-exchange` (exchange part 1d): on a head office database only (guarded by its tables), three nullable
  columns, null on every copy of before: `ho_ticket.exchange_return_number varchar(50)`,
  `ho_return.exchange_sales_number varchar(50)`, `ho_return.voucher_forfeited_amount double precision`. In
  Hibernate's form (`HoExchangeColumnsTest`).
- Section `ho-foreign-returns` (exchange step 2, part 2a): `ho_store.foreign_returns bit`, nullable (null: off),
  on a head office database only (guarded by its table). In Hibernate's form (`HoExchangeColumnsTest`).
- Section `ho-returned-lines` (exchange step 2, part 2b): `ho_return_line.original_line_no int` and
  `ho_return.original_store_code varchar(50)` (nullable), `ix_ho_ticket_sales_number` and
  `ix_ho_return_original_sales_number` (each guarded by its name); on a head office database only. In Hibernate's
  form (`HoExchangeColumnsTest`). The two indexes read every ticket and return once: outside the opening hours on a
  large head office.
- Section `store-foreign-returns` (exchange step 2, part 2c): `return_header.original_sales_header_id` and
  `return_line.original_sales_line_id` nullable (foreign keys kept; `ix_return_line_original_sales_line` dropped and
  made again), ten nullable snapshot columns: `return_header` `original_store_code varchar(50)`,
  `original_store_name`, `original_sales_number`, `original_customer_code`, `original_loyalty_card`
  (`varchar(255)`), `original_sales_date datetime2`; `return_line` `original_line_no int`,
  `original_discount_percentage double precision`, `original_promotion_code varchar(100)`, `original_vat_percent
  int`. In Hibernate's form (`ExchangeColumnsTest`). Run on the dev stores B and D.
- Section `ho-loyalty-returns` (exchange step 2, part 2e): on a head office only, four nullable columns, nothing
  written: `ho_ticket.loyalty_earn_base double precision`, `ho_ticket_line.loyalty_eligible bit`,
  `ho_return.loyalty_points_reversed int`, `ho_return.loyalty_points_given_back int`. In Hibernate's form
  (`HoExchangeColumnsTest`).
- Section `ho-foreign-vouchers` (exchange step 3, part 3a): `ho_store.foreign_vouchers bit`, nullable (null: off),
  on a head office database only (guarded by its table). In Hibernate's form (`HoExchangeColumnsTest`).
- Section `number-counter` (exchange step 3, part 3b): the store table `number_counter` (`id`, `code varchar(20)`
  unique, `counter_month varchar(6)`, `last_value bigint`) and its row `VOU` (month empty, 0), on a store database
  only (guarded by `quick_quantity`). In Hibernate's form (`NumberCounterTableTest`). Run on the local 3.7.0
  databases with `devenv/db-update.ps1`.
- Section `ho-vouchers` (exchange step 3, part 3c): the head office tables `ho_voucher` and `ho_voucher_use` (unique
  keys, indexes, named foreign keys), on a head office database only (guarded by `ho_store`), in Hibernate's form
  (`HoVoucherTablesTest`); then the vouchers of the return copies already at the head office loaded once (source
  `LOADED`, used unknown, CLOSED when the return is cancelled or its rest given up). Run on the local 3.7.0 databases.
- Section `voucher-checks` (exchange step 3, parts 3d + 3e): `payment.voucher_store_code varchar(50)` and
  `return_voucher.checked_used_amount double precision`, nullable, on a store database only (guarded by each table). In
  Hibernate's form (`VoucherCheckColumnsTest`). Run on the local 3.7.0 databases.
- Section `voucher-uses` (exchange step 3, part 3f): store table `return_voucher_use` (where `quick_quantity` is;
  unique (voucher, store, sale), foreign key to `return_voucher`) and head office column
  `ho_voucher_use.released_by varchar(100)` (where `ho_voucher_use` is). In Hibernate's form (`VoucherUsesTablesTest`,
  `HoVoucherUseReleasedByTest`). Run on the local 3.7.0 databases.
- Section `payment-reference` (exchange step 3, after the screen test): index `ix_payment_reference` on
  `payment (payment_reference)`, on every database that has `payment`, in Hibernate's form (`PaymentReferenceIndexTest`;
  `@Index` on `Payment`). Run on the local 3.7.0 databases with `devenv/db-update.ps1`. Release notes: the over-used
  vouchers line.
- Section `release-notes`: the French note of 3.7.0 (the sellers; B7 adds the report and the export's seller; the
  loyalty search improvements), written again at each run. Since step 2a: the deployment order of a network, the head
  office before its stores (an older head office does not refuse a typed loyalty card another store holds, and drops
  the sellers of a 3.7.0 store's tickets). Step 2d: the members import (the head office's Data import page).
  The close (2026-12-14): the header as released; 22 lines, adding ZEN own stores, the stock popup's stores only, the
  transfer line's size and colour, the ERP barcodes import's one row, the list pages' one scrollbar and five fixes
  (location not set, the first catalogue import's barcodes, ZEN's barcodes filter, a large members' first pull, the
  cart promotion's half millime). Parsed by SQL Server (`SET PARSEONLY ON`), not run. No column of 3.6.0 to drop.

## 3.6.0 — released 2026-12-06 (branch `release/3.6.0`, tag `v3.6.0`, opened from tag `v3.5.0` on 2026-11-27)

Topics: conventions (an organisation's members and their cards), `docs/roadmap/conventions.md`; promotions
"Dupliquer"; ParaFendri returns, closings and invoice now (`feature/parafendri-returns`); Réception transfert and stock
in all locations (ParaFendri); the till's "Clients" button optional; the till rights "Supprimer une ligne" and "Vider
le panier", loyalty rules A to D (ZEN); "Gestion" from a POS machine; the dates in the screen's language; the fixes of
the test rounds. The screens: `../ZSRetail-Front/CHANGELOG.md`, 3.6.0.

**What 3.6.0 contains and what it does not** (`docs/modules/conventions.md`, "What 3.6.0 contains, and what it does
not"). In: conventions with cards, the promotion reserved to a convention, the card and the limits at the till, the
returns, the Relevé and the overruns (with their Excel files), the convention in the histories, a head office owning
the conventions. **Not in 3.6.0**: the "without a card" recognition (`NO_CARD`, C7) is not built and is switched off
in the admin (the back end refuses it with `CONVENTION_NO_CARD_UNAVAILABLE`); "buy N get M free" is not available with
a convention (`CONVENTION_PROMOTION_KIND`); there is no credit sale to the organisation (the member pays the ticket);
bons d'achat are a separate topic, not part of this module.

### Before deployment (a customer at 3.5.0)
1. **The script before the WAR**, on each installation (every store and the head office): `core/src/main/resources/db/3.6.0/update.sql`
   (sqlcmd `-I -f 65001`; in SSMS open it as UTF-8), then `SELECT version FROM APP_VERSION` gives `3.6.0`; then the
   3.6.0 WAR of the installation's type and the 3.6.0 front, together, and reload the till's pages. It is **the only
   script of 3.6.0**: the six scripts of the development (`transfer-reception.sql`, `till-line-rights.sql`, the four
   `loyalty-*.sql`) are its sections now. Run it **before the first start** of the 3.6.0 WAR: `AppVersionGuard` refuses
   to start before, and the two till rights are given to every role only on the pass from 3.5.0. It stops, changing
   nothing, while `APP_VERSION` is not 3.5.0 or 3.6.0 (a database older than 3.5.0 runs the scripts of the versions in
   between first, in order, `docs/deploy-note.md`); it may run again (it adds only what is missing and writes the
   release notes again). It prints what it did. A new installation (an empty database) runs no script.
2. **In a network, the head office first** (`docs/deploy-note.md`, "Upgrade from 3.5.0 to 3.6.0"): a 3.6.0 store sends
   the convention card on its ticket and return copies; a 3.5.0 head office would drop it, the copy marked sent, and
   that card's use would never be counted in the network's limits. The reverse is safe. **A head office with a long
   history runs the script stopped**: it builds the history indexes on `ho_ticket`, `ho_ticket_line`, `ho_ticket_payment`,
   `ho_return`, `ho_return_line` (about 20 s at ZEN's size, 3.1M tickets; seconds at Happyness's), and on SQL Server
   Standard or Express an index build blocks the table's writes.
3. **sqlcmd needs `-I` on `sales_header` from 3.6.0** (and at a head office on `ho_ticket` and `ho_return`; at a store
   with Réception transfert on `transfer_reception`): the script makes filtered indexes on them, and SQL Server then
   refuses every INSERT, UPDATE or DELETE from a session with `QUOTED_IDENTIFIER` OFF (error 1934), as sqlcmd starts.
   The application (JDBC) and SSMS have it ON: nothing changes for them. A fix by hand with sqlcmd passes `-I`.
4. **The till's "Clients" button is off by default.** Without `pos.customer-selection.enabled=true` in the store's
   outside file every sale is the default customer's (General setup "Code client passager") and a sale with another
   customer is refused. **EMTOP adds the line** (its files in `configs/` have it); a store whose cashiers never pick a
   customer sees no change but the button gone.
5. **A customer who touches nothing sees no other change of behaviour.** Every new module is off until its line or
   setting: `convention.enabled` (conventions; on the head office and on each store whose `ownership.promotions` is
   `HEAD_OFFICE` to use the head office's), `transferreception.enabled` and `locationstock.enabled` (ParaFendri stores
   only), General setup "Gestion depuis la caisse" for cashiers (`POS_MANAGEMENT_FOR_CASHIERS`, off; the badge mode
   `POS_MANAGEMENT_BADGE` is on). The loyalty programme earns as before until a switch of rules A, B or D is changed on
   the programme page, and every payment method gives points until one is switched off (the script sets them all to
   yes). The two till rights are given to every role by the script: nobody is asked a badge to remove a line or empty
   the cart until the store restricts a role on the Roles page; **then cancelling a pending ticket needs "Vider le
   panier" too** (a cashier without it is asked a badge).
6. **What changes for everybody:** a return can no longer be deleted (405); a session closed with nothing counted is
   checked as cash 0; the cart is emptied at a logout; a refused or expired token answers 401 and the front goes to
   the login page; EMTOP's returns now send `Line_Discount_Percent` for a line sold with a fixed-amount discount (one
   rule for every connector, decided 2026-11-30); the dates are dd/mm/yyyy in the screen's language everywhere.
7. **Conventions of a head office**: such a store takes the head office's conventions and cards and suspends its own at
   its first pull (kept, with their cards); a code or card number equal to one of its own is an `ERROR` on the received
   record ("Données échangées"). A promotion reserved to a convention reaches only a store reporting 3.6.0 or later.
   The "online only" switch (`ho_store.convention_requires_online`) is off for every store: set it per store on the
   head office's Stores page only where a convention with limits must never be given without the head office's answer.
8. **The ticket settings 3.5.0 kept are dropped.** The script drops the five `company_information` columns of the old
   ticket and deletes the `general_setup` rows `TICKET_RENDERER`, `TICKET_SHOW_LOYALTY_BALANCE` and
   `TICKET_SHOW_LOYALTY_EARNED` (read by nothing since 3.5.0, their values carried into the ticket templates then),
   but for a row the General setup change log names (it keeps its history, hidden as since 3.5.0). A ticket prints
   the same. A database coming from 3.4.0 runs db/3.5.0 (the carry) before db/3.6.0.
9. **An installation that ran a 3.6.0 WAR before this release** (the dev and test databases): run this script again
   before the 3.6.0 WAR; it adds what it lacks, but gives no till right (the database is already at 3.6.0: a role
   without the two rights gets them on the Roles page).

### Features
- Conventions, step 1, part B1: the switch `convention.enabled` (`NodeOwnership.isConventionSet`,
  `Installation.CONVENTION`, `ApplicationModeService.isConventionEnabled`), a store and a head office alike; the startup
  summary says "conventions on"; `GET /config` `conventionEnabled` (last field). Nothing else reads it yet.
- Conventions, step 1, part B2: the entities `Convention` (code, name, organisation, dates, status, recognition `CARDS`
  / `NO_CARD`, the three limits, card prefix and digits, the generation counter, origin) and `ConventionCard` (number,
  convention, status, the optional holder name / phone / employee number, `exported_at`), their enums and repositories
  (`core.convention`). No service, no API yet.
- Conventions, step 1, part B3: `/conventions` (`ConventionAPI`, `ConventionService`, `ConventionEvents`, only with
  `convention.enabled=true`: otherwise 404), a store and a head office alike: the list (status, search, pages; each row
  with its active / blocked cards and its state of today, active / suspended / expired / upcoming, worked out on the
  server), one convention, create, edit (the whole form; the code fixed), suspend / reactivate, delete (only without a
  card). The rules and their refusal codes (`ConventionException`, `serverErrors.<code>`): `docs/modules/conventions.md`.
  Rights `read:admin-conventions` / `write:admin-conventions` (403 `CONVENTION_FORBIDDEN`), given to ADMIN where the
  conventions are managed (a head office, a store that owns its promotions); a store whose promotions are the head
  office's answers 409 to every change. Events (a store's event log): `CONVENTION_CREATED`, `CONVENTION_UPDATED`,
  `CONVENTION_SUSPENDED`, `CONVENTION_REACTIVATED`, `CONVENTION_DELETED` (subject `CONVENTION`). No page yet (F1).
- Conventions: the list filters on the state of today (`GET /conventions?state=ACTIVE|SUSPENDED|EXPIRED|UPCOMING|all`;
  ACTIVE = in force today), the same rule as each row's `state`; an unknown state answers `CONVENTION_STATE_UNKNOWN`.
- Conventions, step 1, part B4: the cards (`ConventionCards`), same rights, 404 and 409: the list of a convention's
  cards (status, never exported, search in number / holder name / employee number), the generation of 1 to 5,000
  cards (prefix + `-` + the digits of the counter `last_card_seq`, read under the convention's row lock; a number
  already a card, an item code, an item barcode or a loyalty card number is skipped and counted; all or nothing;
  JDBC batches: 5,000 in half a second), one card by hand (such a number refused), block / unblock up to 500 cards in
  one call (the unchanged left alone), the holder's name / phone / employee number (free). Only a convention with
  recognition `CARDS`, not expired. A card is never deleted. Events: `CONVENTION_CARDS_GENERATED` (the count as amount),
  `CONVENTION_CARD_ADDED`, `CONVENTION_CARD_BLOCKED` / `UNBLOCKED` (one per card changed),
  `CONVENTION_CARD_HOLDER_CHANGED` (the phone never written). Refusal codes: `docs/modules/conventions.md`.
- Conventions, step 1, part B5 (the back end of step 1 complete): Excel. `GET /conventions/cards/template?lang=fr|en`
  (read): the empty import file, its four columns as text. `POST /conventions/{id}/cards/import` (multipart, write):
  one .xlsx for one convention (`CARDS`, not expired), its header found by name in French or English, the good lines
  kept and the refused ones answered with their row, the number read and a reason (empty, characters, too long, a
  number cell changed by Excel, twice in the file, a holder field too long, a card of any convention, an item code, an
  item barcode, a loyalty card); a file refused whole when empty, over 2 MB, not an .xlsx, without its header or over
  5,000 lines; 5,000 lines in 2 s. `POST /conventions/{id}/cards/export {status, onlyNeverExported}` (write: it stamps
  `exported_at`, the first export, and gives the file that becomes cards): the file for the card printer (number,
  convention code, name, organisation, holder name, employee number; never the phone), the active cards by default.
  Events `CONVENTION_CARDS_IMPORTED` and `CONVENTION_CARDS_EXPORTED`, the count as amount. The module doc
  `docs/modules/conventions.md` complete for the back end.
- Conventions, step 1, part F3 (the front's cards): every convention of the API (list, one, create, edit, status)
  carries `lastCardSeq` and `nextCardNumber` (the number the counter gives next: the prefix in effect, the digits;
  null without cards), read only, for the generation window's first and last numbers. No schema change.
- Conventions, step 1, part F1 (the front's list page): `AdminLabels` names the two rights as the Roles page does
  ("Conventions (consulter)", "Conventions (créer, modifier, gérer les cartes)"), written by the front's
  `tools/admin-labels-check.mjs --write`: the events of a role's rights name them.
- Conventions, step 2, part B1 ("Réservée à", `docs/modules/promotion.md`): a promotion may be reserved to one
  convention (`Promotion.conventionId`; `conventionCode` read only in its JSON). `PromotionConventionRule` (a bean on
  every installation) checks it at each save: an unknown convention (`CONVENTION_PROMOTION_UNKNOWN`), a "buy N, get M
  free" or a "buy A, get B" promotion (`CONVENTION_PROMOTION_KIND`), a head office (`CONVENTION_PROMOTION_HEAD_OFFICE`,
  `PUT /promotion/{id}` and the create with stores) are refused with 400 `{error, code, params}`; module off, the value
  sent is ignored and the stored one kept; once the promotion is used in a sale `conventionId` is locked (409). A
  suspended, upcoming or expired convention stores nothing special. `GET /promotion/convention-choices?promotionId=`
  (the promotion API's rights, 404 while the module is off): the conventions in force or to come, plus the promotion's
  own whatever its state. A convention with promotions reserved to it is not deleted (`CONVENTION_HAS_PROMOTIONS`).
  The head office never sends a reserved promotion down (`HoPromotionService.load` skips it: its code goes as
  removed). Event log: `PROMOTION_SAVED` has "Réservée à: <code>" only for a reserved promotion. **The engine does not
  read it yet** (part B2), nor the sale (B3).
- Conventions, step 2, part F1 (the back end's share, read only): `GET /promotion/paginated` takes
  `convention=public|reserved|<convention id>` (the Promotions page's "Réservation" filter, the convention page's
  Promotions tab), with `search` and `active`; ignored while `convention.enabled` is off; another value answers 400
  `CONVENTION_PROMOTION_FILTER` (`value`). `PromotionConventionFilterTest`.
- Conventions, step 2, part B2 (the engine, `docs/modules/promotion.md`, "The engine: two runs"): `POST /price-calculate`
  and `POST /price-calculate/cart` take `conventionCardNumber`. `ConventionResolver` turns it into the convention or a
  refusal (`CARD_UNKNOWN`, `CARD_BLOCKED`, `CONVENTION_SUSPENDED`, `CONVENTION_NOT_STARTED`, `CONVENTION_EXPIRED`); the
  module off: ignored, no query. Run 1, for every ticket: the public promotions, exactly as before (a reserved promotion
  never reaches a ticket without a valid card). Run 2, with a resolved convention that has an active reserved
  promotion: its reserved promotions only, each with all its conditions. The lines of a public free promotion and of a
  public cross-product benefit keep run 1 and are not counted in run 2; per line and for the ticket discount, run 2
  wins only when strictly bigger in money (`LineDiscounts`, the sale save's formula). The answers: `conventionId` /
  `conventionCode` per line from run 2, `convention` or `conventionRefusal` at the top, every field only when set: a
  call without a card answers the JSON of before (`PromotionEngineGoldenTest`, recorded before the change).
  `GET /price-calculate/promo-code/{code}?conventionCardNumber=`: a reserved promotion's code without its convention's
  card answers `valid: false`, `RESERVED_TO_CONVENTION`. No sale check yet (B3); the till sends no card yet.
- Conventions, step 2, part B3 (the sale check, `docs/modules/conventions.md`, "The sale check"): `ConventionSaleCheck`
  runs at every save of a ticket (the sale, the held ticket saved, updated and paid, right after the till rights; the
  split payment against the held ticket's card), at the server's date, nothing written on a refusal. A line or the
  ticket discount carrying a promotion reserved to a convention needs a card of that convention valid now; a card on
  the ticket must be valid even when nothing is reserved. 409 `{error, code, params}`: `CONVENTION_SALE_CARD_REQUIRED`,
  `CONVENTION_SALE_CARD_UNKNOWN`, `CONVENTION_SALE_CARD_BLOCKED`, `CONVENTION_SALE_NOT_IN_FORCE`,
  `CONVENTION_SALE_WRONG_CONVENTION`. With the module off a card sent is ignored (no query) and a reserved promotion is
  refused. `ProcessSaleRequestDTO.conventionCardNumber`; the ticket keeps the card and its convention, a line the
  convention of its promotion; the split payment copies them. A ticket without a card and without a promotion costs no
  query. `SalesHeaderService` computes a decimal line's discount with `LineDiscounts.money` (one formula; a sale without
  a card stored exactly as before: `SaleSaveGoldenTest`).
- Conventions, step 3 (the till), part C1 (`docs/modules/conventions.md`, "The till"): `GET /conventions/till-card?number=`
  (`ConventionTillAPI`, a store with `convention.enabled=true`, any logged-in user): the card read as the price calls
  and the sale check read it; 200 `{accepted: true, cardId, cardNumber, maskedNumber, conventionId, conventionCode,
  conventionName}`, or 200 `{accepted: false, code, error, params}` with the price answers' refusal codes
  (`CARD_UNKNOWN`, `CARD_BLOCKED`, `CONVENTION_SUSPENDED`, `CONVENTION_NOT_STARTED`, `CONVENTION_EXPIRED`); 400
  `CONVENTION_CARD_NUMBER_REQUIRED` without a number. The held tickets (`pending-sales`, `table-tickets`) gain
  `conventionCardNumber`, `conventionCode`, `conventionName` on a ticket held with a card (one query for the list, none
  without a card or with the module off). The loyalty cards' range `LYL-...` is kept from the convention cards: a
  prefix making such numbers (`CONVENTION_PREFIX_RESERVED`, the form and the generation), a card by hand
  (`CONVENTION_CARD_NUMBER_RESERVED`, `kind` `LOYALTY_RANGE`), an imported line (`LOYALTY_RANGE`). No price changes.
  The step 3 decisions and the corrected decision 12 (the amount per month counts the convention lines only; one use =
  a validated ticket with a convention line; counted in the store database until step 6): `docs/roadmap/conventions.md`.
- Conventions, step 3, part C4: `table-tickets` gives `splitPartsPaid` on a table ticket held with a card (its parts
  already paid apart, `SalesHeaderService.splitPartsPaid`, counted in its session on `ix_sales_header_session_status`;
  none for a ticket without a card): the till locks that card. `SalesHeaderService.SPLIT_FROM` names the split note.
- S1, the split's ticket discount (a bug found in the step 3 regression pass; rule chosen by Zein 2026-11-29): a part
  of a table paid apart gets the marginal share of the ticket discount, the cart pass on the table before it leaves
  minus the cart pass on what stays, with the table's customer and card (`SplitTicketDiscount`); stored as a sale
  (`discountAmount`, `discountSource` PROMOTION, the promotion, its percentage when exactly the offer's, HT and VAT
  from what is paid, the convention and card of a reserved offer, which `ConventionSaleCheck.checkSplit` judges as a
  sale's). The rest is priced as before when paid; the parts and the rest add up to the table paid at once. `POST
  /sales-header/split-preview/{id}` {selectedLineIds} answers {linesTotal, discount, total, tableDiscount,
  promotionName}; `split-and-pay` refuses (409) a part with a share whose total differs from it. A table without a
  ticket discount: split exactly as before.
- Conventions, step 3, part C5: the answers a receipt and the history print from (`process-sale`, `complete-pending`,
  `split-and-pay`, `GET /sales-header/{id}/details`) carry `conventionName` and `conventionCardMasked` for a ticket
  sold with a card (`ConventionResolver.ticketCard`, never the whole number; nothing and no query without a card). The
  sale template's element `INFO.CONVENTION` ("Convention", on by default) in `TicketBlocks` and `TicketBlockLabels`.
- Conventions, step 3, part C6: the event log's codes `CONVENTION_CARD_SET`, `CONVENTION_CARD_REMOVED` and
  `CONVENTION_CARD_REFUSED` (Notable, subject the cart), sent by the till (`FROM_TILL`); `TillEventBatch` masks any
  whole convention card number in their texts before storing (one card query per group holding one). The till-card
  refusal's line in `backend.log` shows the card masked.
- Conventions, step 3, part 2 (the limits), L1: what a ticket with a card counts, written at the completing saves
  (`processCompleteSale`, `completePendingSale`, `splitAndPay`; a held ticket writes nothing), limits or not
  (`ConventionUsage`, a store bean): `sales_line.convention_amount`, the line's TTC after the ticket discount (its
  percentage, else its amount over the goods; the loyalty points, vouchers and meal tickets are payments and do not
  change it), on a line priced by a reserved promotion, or on every goods line when the ticket discount is reserved;
  `sales_header.convention_use`, true on a ticket with such a benefit, false on a later part of the same split table
  (the parts of one table count as one use), null without a benefit. `ConventionUsage.of(cardId, now)`: the card's
  uses of the calendar day and month and its amount of the month (by `completedDate`, the server's clock), the
  returns giving their share back to the month of the original sale; read only, nothing applies it yet (L2). Option B
  (replaces decision 12's "never"): the return that closes a ticket's last counted line gives its use back
  (`convention_use` false; a split table's once all its parts are returned); a partial return gives nothing back. A
  ticket without a card runs none of it and makes no query more.
- Conventions, step 3, part 2, L2: the price calls apply a card's **configured** limits (a convention without a limit,
  and a card without an active reserved promotion today: nothing counted, the answers of before). A limit reached
  (uses of the day, of the month, nothing left of the amount): public prices on every price call, the card kept on
  the ticket, `conventionLimit {code USES_PER_DAY_REACHED | USES_PER_MONTH_REACHED | AMOUNT_PER_MONTH_REACHED, the
  maxima, the counts, remaining}` in the answer (`ConventionLimitDTO`); a reserved promo code then `{valid: false,
  reason: <code>}`; `GET /conventions/till-card` gains `limit`. Within the limits, the cart pass gives each counted
  line its `conventionAmount` (TTC after the ticket discount). Less left (R) than the convention gives (C): the cart
  pass caps with g = R / C, each convention line's discount D1 + g (D2 - D1) in money, a reserved ticket discount
  T1 + g (T2 - T1), the lines' amounts adding up to R, `conventionLimit.code AMOUNT_CAPPED` and `share` g. The save
  does not check them yet (L3).
- Conventions, step 3, part 2, L3: the completing saves (`processCompleteSale`, `completePendingSale`, `splitAndPay`)
  recount a card whose convention has a configured limit, on a ticket with a convention benefit only
  (`ConventionSaleLimit`), before anything is written: the card's row locked until the save commits
  (`ConventionCardRepository.lockById`, `with (updlock, holdlock, rowlock)`), the card counted again; 409
  `CONVENTION_SALE_LIMIT_USES_PER_DAY` / `_USES_PER_MONTH` when the ticket would be a use and the limit is now
  reached, `CONVENTION_SALE_LIMIT_AMOUNT` when its lines count more than is left now (one millime of tolerance), with
  `max`, `used`, `remaining`, `remainingWhenPriced`, `amount`; nothing written. A return since the price is never a
  refusal. `ProcessSaleRequestDTO` gains `conventionRemaining` and each line's `conventionAmount` (the till's, L4):
  each between 0 and its line's TTC and on a counted line, else 400 `CONVENTION_SALE_AMOUNT_INVALID`; stored as sent;
  none sent, the save's own (L1) checked and stored. A held ticket's saves, a card without a limit, no card: as L1, no
  lock. `ConventionSaleRefusal.badRequest` (400); the sale endpoints answer the refusal's own status. Broken on
  purpose: the lock removed (the two saves at once both pass), the sum bound ignored, the per-line bound ignored, a
  split part taking a second use: each caught.
- Conventions, step 3, part 2, L4b: the event code `CONVENTION_LIMIT_REACHED` (subject the cart, Notable, "Plafond de
  convention atteint à la caisse"), sent by the till (`EventCode.FROM_TILL`, 23 codes), its reason in `newValue`
  (`USES_PER_DAY`, `USES_PER_MONTH`, `AMOUNT_PER_MONTH`, `AMOUNT_CAPPED`, `AT_SAVE`); a whole card number in it masked
  as in the card events (`TillEventBatch.CARD_EVENTS`). The till's side: `ZSRetail-Front/CHANGELOG.md`.
- Conventions, step 3, part 2, L5 (the returns: tests, no code change): `ConventionReturnTest` (store, H2, the real
  JPQL, option B as `processReturn` calls it, the save's real recount under the card's lock): the full and the partial
  return, two partials closing the last line, public lines left, a capped line giving back its stored amount, a third of
  a line (the millime rounded on the month only), a reserved ticket discount, a return the next month (the original
  month's counts change, not today's), a split table, no card / no benefit / no limit, a new sale priced and saved after
  a use or an amount came back. A card whose convention has no limit still gives its use back (L1 stamps it limits or
  not). Module doc: "The limits and the returns (L5 ...)"; the front's three fixes: `ZSRetail-Front/CHANGELOG.md`.
- A return is never deleted: `DELETE /return-header/{id}` (the generic one of `_BaseController`, any logged user)
  answers 405 "A return is never deleted" and deletes nothing (`ReturnHeaderAPI`, `ReturnDeleteClosedTest`). The return
  API's other generic endpoints unchanged.
- ParaFendri returns (branch `feature/parafendri-returns`, API v1.1 § 4.4): with a connector posting tickets whole
  (`WHOLE_TICKET_EXPORT`), `EXPORT_RETURNS` posts each return whole, one POST `salesReturnOrders` with its lines
  (`ErpConnector.pushReturn`, `ErpSynchronizationManager.pushReturn` logged as `EXPORT_RETURN`), all or nothing: the
  ERP's number as `erpNo`, the return and its lines `TOTALLY_SYNCHED` at once. `ticketNo` in BC = the store's code,
  "-", the return number (`PV-GREMDA-RET-202611-000001`: each store counts its own returns), at most 30 characters (else
  not sent, the failure says why); the store's number unchanged. Looked up first by that `ticketNo`: found, its number
  kept and nothing posted. Business Central answering `Double`: kept
  synchronized with that number, one WARNING row naming it. `ticketAmount` the return's TTC; `originalTicketNo` the
  sale's number; `promotionNo` the original line's promotion (`ErpReturnLineDTO.promotionCode`); no
  `returnReasonCode` yet. The connector's write guard lets a POST to `salesReturnOrders` through. `EXPORT_RETURNS`
  stays seeded disabled for ParaFendri. EMTOP's returns unchanged. No live POST yet (the page answers a GET on the test BC since 2026-11-30).
- ParaFendri tickets and returns, the amounts (API v1.2 § 4.2; EMTOP unchanged): a ticket's `ticketAmount` is now its
  TTC, stamp included (`totalAmount`; the HT `subtotal` before); the ticket-wide reduction (discount % or amount, cart
  promotion, loyalty points) goes as `invoiceDiscountPercent` = (discount + points) ÷ the goods' TTC without the stamp
  × 100, `discountPercent` the same %, `invoiceDiscountAmount` no longer sent (was 0), so BC's `amountIncludingVAT` is
  our total. A return: `invoiceDiscountPercent` = `discountPercent` = (1 − refund ÷ returned lines' TTC) × 100. The
  stamp's line is flagged (`ErpTicketLineDTO.taxStamp`); without `TAX_STAMP_ERP_ITEM_CODE` one warning per run, the
  ticket still sent. BC must have "Allow Invoice Disc." off on the stamp's item.
- ParaFendri closings with their payments (API v1.2 § 5; EMTOP unchanged): `EXPORT_SESSIONS` posts a TERMINATED
  session and its payments in ONE POST `posClosings` (`ErpConnector.pushClosing`, logged as `EXPORT_SESSION`), all or
  nothing: one line per payment with its ticket, the method's code as `paymentClass`, the point de vente's customer,
  title number / due date / drawer when stored; cash = received minus change; return vouchers, methods not sent to the
  ERP, pending, cancelled and split-bill tickets left out, and a line of 0 or less (one warning naming the ticket).
  `closingAmount` = the payments sent, `cashedReturnCount` / `Amount` = the cash refunds (`SIMPLE_RETURN`), in one
  method (`SessionExportService.closingAmounts`). Looked up by `locationCode` + `fenceNo` first; BC's 400 "déjà reçue"
  = success. Success: `erpNo`, `TOTALLY_SYNCHED`, payments synced; failure: nothing changed. The write guard lets a POST
  to `posClosings` through. `EXPORT_SESSIONS` stays seeded disabled. No live POST yet.
- ParaFendri "invoice now", back end (step 3 part 1): `POST /sales-header/{id}/invoice-now` prepares the ticket's
  invoice (a second click replaces the matricule and name while there is no invoice number) and sends it at once with
  the `EXPORT_TICKETS` job's code and short timeouts (5 s connect / 30 s answer): `INVOICED`, `ALREADY_INVOICED`,
  `QUEUED` (ERP not reached, the job does it later), `UNCERTAIN` (no answer after sending, one WARN naming the ticket),
  `REFUSED` (BC's text); 409 `BUSY` while the job sends it, 409 `NOT_SUPPORTED` for any other connector (EMTOP and
  no-ERP unchanged), 403 without `read:prepare-invoice` (checked on this call only, given to ADMIN). The whole-ticket
  branch of the job now sends each ticket under a lock shared with the click and in its own transaction.
- ParaFendri invoice PDF, back end (step 3 part 2): `GET /sales-header/{id}/erp-invoice-pdf` answers the ERP's invoice
  inline, named after its number; a missing file is asked again from BC (short timeouts) and written. 503 when BC is
  not reachable ("invoice exists, PDF not available now"), 502 refused or another number, 404 without an ERP invoice,
  409 for another connector, 403 without `read:prepare-invoice`.
- ParaFendri step 3 part 3 (for the front): `GET /config` `erpInvoiceNow` (last field; true on a store whose connector
  invoices at once); `GET /sales-header/{id}/details` also gives `invoiceNumber`, `invoiceCustomerName` and
  `localInvoice` (a local invoice exists).
- ParaFendri invoice fields (step 3 part 4a): a ticket prepared for an invoice is posted to `salesOrders` with
  `billToName` (the invoice name) and `vatRegistrationNo` (the matricule, at most 20 characters, else not sent); any
  other ticket without them. BC's order cannot be changed: an invoice is asked (`shipAndInvoice`) only when the order
  carries the matricule and name asked (read first; else refused, "this ticket is already in the ERP: the invoice name
  and matricule cannot be sent yet", by the job and by invoice now); invoice now answers 409 `ALREADY_IN_ERP` and saves
  nothing for a ticket already in the ERP without them, 400 for a matricule over 20. The "shipAndInvoice has no fiscal
  fields" warning is gone.
- ParaFendri order changed before its invoice (step 3 part 4b; `salesOrders` now Updatable): an order in BC without the
  invoice name / matricule asked is changed first (PATCH `salesOrders(<id>)` with If-Match its etag), read again, then
  invoiced; already carrying them: invoiced at once. BC refusing the change: REFUSED with its text, no invoice; no
  connection, no answer or 412: QUEUED (the job does it again). Job and invoice now alike (lock and short timeouts as
  before). Part 4a's 409 `ALREADY_IN_ERP` and its local check removed. The write guard allows that one PATCH.
- The till's "Clients" button optional: the store switch `pos.customer-selection.enabled`
  (`NodeOwnership.isPosCustomerSelectionSet`, `ApplicationModeService.isPosCustomerSelectionEnabled`, `GET /config`
  `posCustomerSelectionEnabled`, last field), off by default. Off, every ticket of the till ends with the default customer
  (General setup `PASSENGER_CUSTOMER`): a sale, a held ticket saved or updated, its payment or a split payment that ends
  with another customer (the request's, else the one the held ticket holds) is refused, 409 `{error}` "Le choix du
  client est désactivé sur ce magasin…", before anything is written; a ticket held with a customer before the switch
  takes the default one the till sends. The price calls (`/price-calculate`, `/cart-calculate`) ignore the customer
  they name and price for the default one. On: as before (`docs/modules/customers.md`).
- Conventions, step 6 (the head office), part D1: the copies down domain `CONVENTIONS` (`DataDomain`, before
  `PROMOTIONS`, no ownership line: the ownership code, `GET /config` and the heartbeat's report are unchanged). A head
  office serves its conventions and cards to every store (`HoConventionService`, the module on or off): `CONV:<code>`
  (`ConventionCopyDTO`) and `CARD:<number>` (`ConventionCardCopyDTO`: number, convention code, status, holder name,
  employee number; never the phone, never `exported_at`). Each change is recorded in its transaction through
  `ConventionHeadOfficeHooks` (core; none on a store): a convention created, edited (only when its copy changed),
  suspended, reactivated or deleted; the cards of a generation, an import, a block / unblock (the cards changed only)
  in one bulk record, a holder's name or employee number. The startup backfill gives a row to the conventions, then the
  cards, that exist. No store pulls the domain yet (part D2). The plan: `docs/roadmap/conventions.md`, "Step 6".
- Conventions, step 6, part D2: a store whose promotions are the head office's receives its conventions and cards
  (`ConventionDownHandler`, the module on or off; a store that owns its promotions has none and pulls nothing new). A
  convention by code (origin `HEAD_OFFICE`, its card counter never touched), a card by number (status, holder name,
  employee number; never the phone nor `exported_at`); a card before its convention waits (retried, not an error); a
  code or number of a local one: `ERROR` on that record, the local row untouched; the local conventions still active
  suspended before each pull; a convention removed at the head office deleted when nothing here uses it, otherwise
  suspended; no event. 500 codes per page for this domain (`DownHandler.pageSize`, the others 100), a page in one
  transaction, the new cards and tracking rows in JDBC batches (`DownRecordLog.insertNew`); a page refused, applied
  record by record. Live: 5,000 cards to a new store in 12.1 s. The `convention.enabled` comments of the two reference
  files say it. Dev: the devenv instance `store-d` (port 559, `pos_store_d`, `configs/dev/store-d.properties`).
- Conventions, step 6, part D3: each heartbeat answered ONLINE pulls `CONVENTIONS` (that domain only, where the store
  has its handler), so a card blocked at the head office reaches the store within the heartbeat's rhythm (3 min by
  default), not the copies down's (30). Never two pulls at once (a lock in `CopiesDownPuller`: the cycle waits, a
  one-domain pull is skipped); a failed pull is one WARN line, never the heartbeat's result. Live: a block and an
  unblock reached store D 162 s and 164 s after the change.
- Conventions, step 6, part D4: a head office saves a promotion reserved to a convention with the store's rules
  (`CONVENTION_PROMOTION_HEAD_OFFICE` no longer answered); its copy carries `conventionCode` (never an id; absent from a
  public promotion's JSON, which is the copy of before), sent only to a store whose reported version is 3.6.0 or later
  (older or unknown: answered as removed; recorded again when a heartbeat's version reaches 3.6.0). The store links it
  by code to the head office's convention it holds, `WAITING` while it is missing (never saved as public); a store with
  the module off holds it and gives it to nobody. Live: store D priced a valid card at the reserved 20 %, no card and
  a blocked card at the public price.
- Conventions, step 6, part U1: the ticket and return copies sent to the head office carry the convention card by code
  and number (never an id) and what they count: ticket `conventionCode`, `conventionCardNumber`, `conventionUse`,
  `conventionAmount` (the lines' sum, unrounded: N1 rounds once), line `conventionAmount`; return `conventionCode`, `conventionCardNumber`,
  `originalCompletedDate`, `conventionAmount`, line `conventionAmount` (the original line's share, unrounded). Only in
  the JSON when set: a document without a card is the same JSON and copy hash as before. The head office keeps them on
  its copies (new columns); an older store's copies are accepted with them empty; an older head office ignores them.
  The use a full return gives back travels with the ticket sent again. Live: store D's card sales and returns arrived
  with their sums and line amounts, a ticket returned after its push was sent again with its use given back.
- Conventions, step 6, part U2: a sale counting toward a convention with a limit asks for an early sales push after
  its commit, at a store whose promotions are the head office's and whose link is ONLINE: the ticket reaches the head
  office about 35 s later, not at the next push (30 minutes by default). At most one early run a minute; a sale
  inside that minute gets the next one (the longest wait under 95 s). Never inside the sale's transaction, never
  slowing or failing it (`LinkJobScheduler.runSoon` only plans the run on ho-link-1). No card, no limit, a return, a
  store owning its promotions (store B): nothing new. No key, right or event code. Live: a card sale at the head office
  after 36 s; two sales 20 s apart after 35 s and 75 s; the head office stopped: the sale done in 0.5 s, the early run
  failing quietly (INFO lines), the ticket sent by the next push.
- Conventions, step 6, part N1 (a head office): `GET /ho/conventions/usage?convention=&card=&day=` answers a store, by
  its key, a card's use in the network's other stores: uses today, uses this month, amount this month, from the ticket
  and return copies of the stores whose promotions are the head office's (never the asking store, never a store owning
  its own), on the store's day; the card's and the convention's status at the head office; an unknown convention or
  card is a 200 "not found" answer. Read only; the amount added in decimal, rounded once to the millime. Nothing asks
  it yet (N2). Live: store D and the new store E see each other's use of `D2-SANTE-00011`; every read an Index Seek
  (2 logical reads); one question 15 ms. Dev: the devenv instance `store-e` (port 561, `pos_store_e`,
  `configs/dev/store-e.properties`).
- Conventions, step 6, part N2 (a store whose promotions are the head office's): a convention's limits count the whole
  network. When the till sets a card (`GET /conventions/till-card`) of a convention with a limit, the store asks the
  head office for the card's use in the other stores (connect 1 s, read 2 s; not again for 30 s; only while the link
  is ONLINE) and keeps the figures for the day; the card window, the price calls, the promo-code check and the save's
  recount add them to the store's own exact count (the save never calls the head office). No answer: the day's last
  figures kept and marked "not answered now, last answer at HH:mm:ss", or the own count alone when nothing came that
  day; the sale is never blocked. A card blocked or a convention suspended at the head office is refused at the till
  even when the store's copy says active (the copy is not written: the pull does it). The limit in the till's answer
  gains `network` (answered, note, the other stores' figures). A store owning its conventions (store B) asks nothing.
  No key, right or event code.
- Conventions, step 6, part S1: the "online only" switch of the conventions, per store at the head office
  (`conventionRequiresOnline` on the store, beside the loyalty switches; off by default), sent with each heartbeat
  answer and saved at the store in `hol_link_right` (it holds after a restart and while the head office is
  unreachable; a head office that does not send it leaves the saved value). On, a convention with at least one limit
  gives its price only with a current answer of the head office on the card (the last question answered, and the link
  ONLINE): otherwise public prices and the limit code `HEAD_OFFICE_UNREACHABLE` (card window, price calls, promo-code
  check), never an error, the sale goes through. A limit reached keeps its own code first. A ticket priced with the
  convention before the head office stopped keeps its price at the save (its recount on the kept figures). A
  convention without a limit and a store owning its conventions are not affected. No key, right or event code; the
  till's sentence for the code comes with F3.
- Loyalty owned by the head office (step 6 screen tests): the messages that reach the till now carry a code beside
  their text, so the till says them in its language: `GET /loyalty/member/{id}/fresh` adds `messageCode` (and
  `messageParams`) to its reason (`LOYALTY_NOT_FRESH_UNREACHABLE`, `_UNKNOWN`, `_UNEXPECTED` {status}, `_NOT_SAVED`,
  `LOYALTY_NOT_IN_REGISTER`); the enrol refused without the head office's answer (503) adds `code`
  `LOYALTY_ENROL_NEEDS_HEAD_OFFICE`; the phone already taken (409) adds `code` `LOYALTY_PHONE_TAKEN` (or `_INACTIVE`) and
  `params` {cardNumber, firstName, lastName}. The texts are unchanged (an older till shows them as before).
- Conventions, step 6, part L1 (a store linked to a head office): the two loyalty switches set per store on the head
  office's Stores page, "spending points needs the head office" (`redeemRequiresOnline`) and "enrolling needs the head
  office" (`enrolRequiresOnline`), are now saved at the store (`hol_link_right`, `REDEEM_REQUIRES_ONLINE`,
  `ENROL_REQUIRES_ONLINE`) at each heartbeat answer: they hold after a restart and while the head office is
  unreachable (before, a store restarted during an outage spent and enrolled offline until the head office answered).
  Each answer overwrites them, in both directions. Nothing changes at the head office (its columns, the Stores page,
  the answer); no script.
- Conventions, step 6, part R1 (a head office): `GET /admin/headoffice/conventions/overruns?month=&conventionId=&storeId=
  &search=&page=&size=` lists the cards whose use in the network went over a limit of their convention (uses per day,
  uses per month, amount per month), one row per card, limit and period, with the limit, the real figure, the excess
  and each store's part; `/overruns/count?month=` counts them. Read only, computed from the ticket and return copies of
  the stores whose promotions are the head office's (N1's rules), judged with today's limits, the amounts added in
  decimal in SQL (proved against the stores' rule on SQL Server), sorted and paged in the query. The right
  `read:admin-conventions`; 404 with the module off. No front yet (the page comes with step 5).
- Conventions, step 6, part A1: at a store whose promotions (and so conventions) are the head office's, with
  `convention.enabled=true`, the Administrateur role gets `read:admin-conventions` (a new database, and at the next
  start of an existing one), never the write key: the coming read-only Conventions pages. Nothing is removed from a
  role.
- Conventions, step 5, part B1 (a store): the Relevé of a convention, read from the store's own tickets (no usage
  table). `GET /conventions/{id}/statement?from=&to=&q=&page=&size=`: one row per card that bought in the period (the
  current month by default, two days both included, at most 366), with its uses (the limits' `convention_use = 1`: a
  full return gives it back), public price, amount paid and discount, net of the returns (a return goes back to the
  period of its sale, whatever its date), and the totals; `GET /conventions/{id}/statement/tickets?card=&from=&to=`:
  the tickets of one card with their cashier, use, returns, "returned in full" and net. The figures cover the counted
  lines (a convention amount; never the fiscal stamp): public = quantity x unit price TTC, paid = line TTC x the
  ticket's factor (points, vouchers and meal tickets are payments), discount = public - paid; each ticket and each
  return rounded to the millime (a line capped at the month's amount counts whole: paid 90, not the limits' 40). The
  right `read:admin-conventions`, also on a store whose conventions are the head office's (its own sales); 404 with
  the module off, and at a head office until part B3 (`CONVENTION_STATEMENT_UNAVAILABLE`). No front yet (F1).
- Conventions, step 5, part B2: the ticket and return copies of a card carry the Relevé's figures
  (`conventionPublicAmount`, `conventionPaidAmount`, to the millime), computed by the store with the Relevé's own rule:
  a ticket's as sold (only with a benefit), a return's what it took back (fixed once made, so its copy hash stays; a
  full return nets the ticket to 0). The head office keeps them on its ticket and return copies, set when a copy is
  received and received again; an older store sends none (the columns stay empty, no error). Every other copy keeps its
  JSON and hash. The overruns (R1) give the same results; their month queries now say `convention_code is not null`
  to use the rebuilt indexes. No new configuration key.
- Conventions, step 5, part B3: the head office answers the Relevé (`GET /conventions/{id}/statement` and
  `/statement/tickets`, the store's DTOs), read from the copies' figures of the stores that take its promotions (none:
  an empty page, not an error). Two views: by card (the card whole, the holder, uses, public, paid, discount) and by
  store (`view=store`: a return counts at the store that made it); an optional store filter (`store=<id>`); the search
  on the card or the holder, by store on the store's code or name; paged in SQL, the totals over every row kept. The
  tickets behind a row, by card, by store or both (the overruns page will use it), paged (50, at most 200), with the
  store, cashier, use, returns, "rendu", net and the limits' figure (`limitAmount`, equal to the overruns' sum). The
  copies of an older store count their use and add 0 (`ticketsWithoutFigures`, `figuresMissing`). Same period rules as
  the store (current month, at most 366 days). At a store `view=store` and `store=` are refused (400
  `CONVENTION_STATEMENT_HEAD_OFFICE_ONLY`); an unknown view: 400 `CONVENTION_STATEMENT_VIEW_INVALID`. No new
  configuration key, no script.
- Conventions, step 5, part B4: the Excel files. `GET /conventions/{id}/statement/export` (store and head office, the
  page's filters: period, view, store, search) gives the Relevé: sheet 1 the view with the page's total row (equal to
  the page to the millime), sheet 2 "Tickets" one row per ticket (card, holder, store at the head office, date, number,
  cashier, use, public, discount, paid, returns, returned amounts, "rendu", net), and a header block (convention,
  period, store, search, export date, "a past period can still change"). At the head office,
  `GET /admin/headoffice/conventions/overruns/export` gives the overruns of the page's filters (limit, counted figure,
  overrun, each store's share). At most 20,000 rows per sheet, with a line at the top when cut; amounts as numbers
  with 3 decimals, dates as dates, card numbers as text. `lang=fr|en|ar` (missing or unknown: French; Arabic sheets
  right to left). The same rights as the pages; no file with the module off. The file is written to the response as
  it is made; a download cut midway is logged with the file, convention, filters and user. No new configuration key,
  no script.
- Conventions, step 5, part B5: the convention in the tickets histories. At the head office `GET
  /admin/headoffice/tickets` takes `conventionCode` (the copies carry the code), and the ticket and return details
  give `conventionCode`, `conventionName` (the head office's convention of that code; a store's own: none) and
  `conventionCardMasked` ("•••" and the last digits, as the store); `GET /admin/headoffice/convention-options` lists
  the code and name of each (`HoHistoryConventions`). At a store `GET /sales-header/history` and `/history/export`
  take `conventionId` (`SalesHeaderService.ofConvention`), `GET /sales-header/history/conventions` lists the choices,
  and the return details (`/return-header/{id}/details`) give the original ticket's convention and masked card.
  The choices answer with the history's access (not `read:admin-conventions`); with the module off they are empty,
  the filter and the details' fields absent. The head office's filter reads its own index (DB script): at ZEN's size
  a page in 34 reads, a convention's whole count in 1,592 (on H1's indexes alone, a code without tickets read 9.5M
  pages, 10.5 s). The list without a convention is unchanged.
- Conventions: "without a card" switched off in this release (C7 is not built). A convention created with
  recognition `NO_CARD`, or changed to it, is refused (400 `CONVENTION_NO_CARD_UNAVAILABLE`, field `recognition`),
  at a store and at the head office. A convention already `NO_CARD` keeps it (its other changes are saved) and may
  change to cards. The enum value and the code stay. Dev: one such convention, `BANQUE-BT` on `pos_store_b`.
- Conventions, accepted payment methods (ZEN, `docs/modules/conventions.md`, "Accepted payment methods"): a convention
  may list the payment methods its tickets are paid with (`acceptedPaymentMethodCodes`, by code: the copies down
  carry it; empty = every method, every convention of before). With a card of such a convention every payment line of
  the sale must be a listed method, a mixed payment included: the sale (`/process-sale`), the held ticket paid
  (`/complete-pending/{id}`) and the split payment of a held table ticket refuse, nothing written, 409
  `CONVENTION_SALE_PAYMENT_METHOD` (`conventionCode`, `conventionName`, `paymentMethodCode`, `paymentMethodName`;
  `ConventionPaymentMethodCheck`). A ticket without a card is never touched; loyalty points are always accepted (no
  payment line). Codes compared trimmed, case ignored. `GET /conventions/till-card` gives the card
  `acceptedPaymentMethodCodes`; `GET /conventions/payment-method-choices` (read) the form's choices: the active
  methods, and at a head office the codes of the stores' ticket payments not among them (latest name; a walk of
  seeks on `ix_ho_ticket_payment_method`, at most 500). The list joins `CONVENTION_UPDATED`'s description. Not
  judged: the admin's correction `/{id}/change-payment-method` (behind `ENABLE_PAYMENT_METHOD_CHANGE`, off by
  default).
- **Stock in all locations** (branch `feature/location-stock`, back end): `GET /location-stock/{itemId}` answers one
  item's stock in every location of the ERP, read live, never stored: the location's code, its name from the store's
  location table (null when unknown), the ERP's quantity, the store's own location (`DEFAULT_LOCATION`) marked and
  first, then the others by code. A logged user, no right of its own. Refusals `{error, code, params}`: 404
  `LOCATION_STOCK_OFF` / `ITEM_NOT_FOUND`, 409 `LOCATION_STOCK_PACK` / `LOCATION_STOCK_NO_ITEM_NO`, 503
  `LOCATION_STOCK_ERP_UNREACHABLE`, 502 `LOCATION_STOCK_ERP_REFUSED`. erp-api: `ErpAbility.LOCATION_STOCK`,
  `ErpConnector.fetchLocationStock` (default: not supported), `ErpLocationStockDTO`, `ErpCallFailure`. ParaFendri reads
  its page `stockLevels` (`$filter=itemNo eq 'X'`, GET only) with the short timeouts. The communications log gets
  `READ_LOCATION_STOCK` rows on a failure only. Other connectors unchanged. `docs/modules/location-stock.md`.

- Réception transfert (branch `feature/transfer-reception`, `docs/modules/transfer-reception.md`): a store whose
  supply is the ERP's (ParaFendri, BC 28) receives the transfers BC shipped to it. `/transfer-receptions`: the
  transfers in transit read from BC, a reception opened on one (its lines in transit copied at 0 with their local item),
  counted **by scan only** (+1 per scan on the item's first line not full, one conditional UPDATE: never above what is
  in transit; a line can be reset to 0; no endpoint takes a quantity; a scan or a reset answers with its one line
  and the totals only, `TransferReceptionCountDTO`), cancelled (kept, nothing sent), validated and
  verified, and the paged history (status, from, to; no BC call). The validation takes the reception (TO_VERIFY) first,
  reads the transfer again (409 `TRANSFER_CHANGED` when BC differs, the lines brought to BC's), keeps each line's
  `quantityReceived`, sets the posting date to the store's date of today, PATCHes every BC line's `qtyToReceive` to
  the count (0 on every line not counted), then POSTs `receiveTransfer`: `VALIDATED` with BC's receipt number; BC's
  refusal or no connection: back to `IN_PROGRESS` with BC's text; no answer: stays `TO_VERIFY` until verified by
  reading BC (received as counted or gone: `VALIDATED`, `verified_by_reading`; nothing received: `IN_PROGRESS`;
  otherwise stays with the lines that differ); the reason in `last_error` and its code in `last_error_code`
  (`ERP_REFUSED` with BC's own message, `ERP_UNREACHABLE`, `TO_VERIFY`, `NOT_RECEIVED`, `RECEIVED_DIFFERENTLY`...)
  for the page to translate. Every BC call in the communications log (`READ_TRANSFERS`,
  `RECEIVE_TRANSFER`). Refusals `{error, code, params}` with codes (`BARCODE_UNKNOWN`, `ITEM_NOT_ON_TRANSFER`,
  `LINE_FULL`, `UNIT_NOT_SCANNABLE`, ...). Rights `read:admin-transfer-receptions` /
  `write:admin-transfer-receptions`: ADMIN at every start, RESPONSIBLE once (General Setup row
  `TRANSFER_RECEPTION_RIGHTS_GIVEN`). Lines of an item absent here, in another unit or not whole stay at 0 (no BC
  barcode lookup). Known side effect: after a validation stopped once its PATCHes were made, then a cancel, BC keeps
  the quantities to receive the store set. The ERP plug gains `ErpAbility.TRANSFER_RECEPTION` and four connector
  methods; ParaFendri implements them (`transferOrders`, the lines' PATCH, `receiveTransfer` with a 120 s timeout).

- Loyalty rule D, "minimum balance for the first conversion" (ZEN, `docs/modules/loyalty.md`, "Minimum balance for the
  first conversion"): `loyalty_program.first_conversion_min_balance` (null or 0 = off, every programme of before;
  never locked by the programme's transactions) and `loyalty_member.first_conversion_at` (set by the first conversion,
  never cleared, a full return included). A member who has never converted cannot convert while the balance is below
  it: 400 `{error, code: LOYALTY_FIRST_CONVERSION_BALANCE, params: {minBalance, balance}}` from the two completing sale
  endpoints, nothing written; once converted only the minimum of before applies. With loyalty owned by the head office
  the head office sets the date from the stores' `REDEEMED` movements and copies it down with the member (the store
  keeps the earliest of the two); the programme's value is copied down too. Rules A, B and C come in later steps.
- Loyalty step 3, the amount a ticket's points were earned on (`docs/modules/loyalty.md`, "The amount the points were
  earned on"): `sales_header.loyalty_earn_base`, written by `LoyaltyService.earnPoints` at the sale (both completion
  paths) for a ticket with a member: the total less the fiscal stamp. A return removes points on it
  (`pointsRemovedAfterReturn`); a ticket without one (before 3.6.0) keeps the total less the stamp. No change of
  behaviour: the points of a sale and of every return are those of before (`LoyaltyEarnBaseTest`). The base rules A, B
  and C will reduce; not on the ticket copies (the head office never recomputes points).
- Loyalty rule C, "payment methods that give points" (ZEN, `docs/modules/loyalty.md`, "Payment methods that give
  points"): `payment_method.gives_loyalty_points` (null = yes; yes for the seeded methods and those an admin creates,
  changed on any method, the return voucher and the scanned tickets included). The sale earns on the goods money × the
  share paid with methods that give points, from the ticket's saved payments ((theirs − the change when cash gives
  points) / (all − the change)); the tier is chosen on that amount; a ticket paid only with methods that give none
  earns 0 (no EARNED row). Returns remove points on the stored base (step 3). A payment's method changed after the sale
  does not recalculate the points. Every method on: the points of before.
- Loyalty rules A and B, "lines that earn points" (ZEN, `docs/modules/loyalty.md`, "Lines that earn points"): two
  programme switches, `loyalty_program.promotion_lines_earn_points` and `clearance_lines_earn_points` (null = yes,
  never locked, copied to the stores). Decided on the server from the saved lines (`LoyaltyEligibility`): rule A off,
  a PROMOTION or SALES_DISCOUNT line, a MANUAL line with a discount and a convention line earn nothing (SALES_PRICE
  earns), and a ticket discount makes the whole ticket earn 0; rule B off, a clearance item sold below its public price
  earns nothing. Such lines get `sales_line.loyalty_eligible` = 0. The base is (total − stamp) × the share of the goods
  that earn × rule C's share; the tier is chosen on it; a flat programme counts the stamp in the same share. Returns
  remove points by the share returned of the lines that earned (a non-eligible line removes none); converted points
  given back unchanged. Both switches on, and every ticket of before: the points and returns of before.
- Conventions, accepted payment methods: the admin's "change payment method" on a saved ticket
  (`POST /sales-header/{id}/change-payment-method`, `ENABLE_PAYMENT_METHOD_CHANGE`) now refuses a method the ticket's
  convention does not accept: 409 `{error, code: CONVENTION_SALE_PAYMENT_METHOD, params}`, before anything is written
  (it was the convention module's open point). A ticket without convention, or a convention with an empty list, changes
  as before (`ConventionPaymentMethodChangeTest`).

- Two till rights (ZEN, `docs/modules/badge-permissions.md`, "Removing a line, emptying the cart"): `REMOVE_LINE`
  (`till:remove-line`, "Supprimer une ligne") and `EMPTY_CART` (`till:empty-cart`, "Vider le panier") join
  `BadgePermission` and `GET /config` `tillActions` (eight actions). Not checked on a request (the cart is the
  browser's): as the customer list, the pass on the role's right is `POST /badge/pass` (403 `TILL_RIGHT_REQUIRED` when
  the role lost it), a badge's is its scan; `TILL_RIGHT_USED` / `TILL_RIGHT_REFUSED` name them in French
  (`AccessEvents.actionLabel`). Every role of a new store database holds both (`ZZDataInitializer.CART_PERMISSIONS`),
  ADMIN of every store gets them at each start, a database of before from the 3.6.0 script (section `till-line-rights`).
- "Gestion" from a POS machine, step B1 (`docs/modules/pos-management-access.md`, the decisions in
  `docs/roadmap/pos-management-access.md`): three General setup rows created at the start of a store, never on a head
  office (`ZZDataInitializer`, constants and reading in `core.posaccess.PosManagementSettings`):
  `POS_MANAGEMENT_FOR_CASHIERS` (BOOLEAN, default `false`: the till's "Gestion" button also for a cashier),
  `POS_MANAGEMENT_BADGE` (BOOLEAN, default `true`: a badge alone opens the access) and `POS_MANAGEMENT_IDLE_MINUTES`
  (NUMBER, default `5`: the minutes before a visit gives the POS back). `GET /config` gains `posManagement`
  `{forCashiers, badge, idleMinutes}` (last field; `null` on a head office). No script: the rows are created by the
  start. Nothing reads them on a screen yet (the General setup fields and the till's button come with the front's
  steps): with the defaults an existing store changes nothing.
- "Gestion" from a POS machine, step B2: the store's `POST /pos-access`, password mode (`store.posaccess`), called with
  the token of the POS machine's user (the host), body `{mode: "PASSWORD", username?, password}`. The server decides:
  the host's own password is the "Retour à l'administration" of before (`sameUser: true`, a login's token,
  `ADMIN_RETURN_VERIFIED`); another user who is not a cashier gets a **visit** (`sameUser: false`, his rights, a visit
  token and `visit {host, via, expiresAt, idleMinutes}`). The visit token (`core.security.JwtTokens`, which now also
  signs the login's, unchanged) has the visitor as subject, the claims `visit`, `host`, `via` and four hours of life.
  Refusals are coded `{error, code, params}`, 400 or 403, never 401: `POS_MANAGEMENT_OFF_FOR_CASHIERS` (a cashier's POS
  while `POS_MANAGEMENT_FOR_CASHIERS` is off, before anything is checked), `POS_ACCESS_MODE_INVALID`,
  `POS_ACCESS_PASSWORD_REQUIRED`, `POS_ACCESS_WRONG_CREDENTIALS` (unknown login and wrong password, one answer),
  and only after the right password `POS_ACCESS_ACCOUNT_INACTIVE`, `POS_ACCESS_CASHIER_ROLE`, `POS_ACCESS_NO_ROLE`;
  `POS_ACCESS_HOST_UNKNOWN`. A wrong password and a deactivated account are a `LOGIN_REFUSED` "(retour à
  l'administration)"; a visit that starts writes no event yet (step B4). No screen calls the endpoint yet: the till
  works as before. Open points noted in `docs/roadmap/open-points.md`: a badge visit's sensitive changes (B5, not
  built), `POST /cashier-session/{id}/close` without a right, a token after its user is deactivated.
- "Gestion" from a POS machine, step B3: the badge mode of `POST /pos-access`, body `{mode: "BADGE", badgeCode}`, and
  the block after five refusals. The badge's owner enters as a login and its password would: a badge that is nobody's,
  revoked or past its date is refused (`POS_ACCESS_BADGE_UNKNOWN`, `POS_ACCESS_BADGE_REVOKED`,
  `POS_ACCESS_BADGE_EXPIRED`), then a deactivated owner, then a cashier role (said only once the badge is valid). The
  host's own badge answers `sameUser: true` with **no token**: he keeps the one he holds. `POS_MANAGEMENT_BADGE` off: a
  badge body is refused 403 `POS_ACCESS_BADGE_NOT_ACCEPTED`, not looked up; `POS_ACCESS_BADGE_REQUIRED` (400) without a
  code. The block (`PosAccessTries`, in memory, per address, password and badge tries together): every refusal once a
  password or a badge was tested is counted, the 5th in a row blocks the address 5 minutes (it keeps its code, with
  `blocked: true` and `minutes`), the calls during the block are 429 `POS_ACCESS_BLOCKED` with `minutes` and look
  nothing up; an access given or 15 minutes without a refusal end the count. Each counted refusal and each block is a
  WARN line of the server log (never the password, the login typed or the badge's code); their events come with step
  B4.
- "Gestion" from a POS machine, step B4: the events and `POST /pos-access/end` (`store.posaccess.PosAccessEvents`).
  A visit that starts is `POS_VISIT_STARTED` (Notable: the visitor, by password or by badge, the POS machine's user and
  his open session); its end is `POS_VISIT_ENDED` (Step), written by the new `POST /pos-access/end`, called with the
  visit's token, body `{reason: MANUAL | IDLE | EXPIRED | REOPENED}`, 204 (a token that is not a visit's: 400
  `POS_ACCESS_NOT_A_VISIT`); the visit token gains the claim `since` and `JwtTokens.visitOf` reads a visit back. Each
  refusal of `/pos-access` is `POS_ACCESS_REFUSED` (Notable) in place of the `LOGIN_REFUSED` of B2: it names the user
  whose login or badge it is, never a login that is nobody's, a password or a badge's code; the refusals of one run
  from one address are one line of the Journal. The 5th refusal and each call refused during the block are
  `POS_ACCESS_BLOCKED` (Alert, the run's count as the amount). The POS machine's own user's return, by password or by
  badge, stays `ADMIN_RETURN_VERIFIED`, **relabelled "Accès à la gestion"** (was "Retour à l'administration"; the old
  popup's event too). The server keeps no list of visits: a visit token is accepted until its four hours after
  `/end` (`docs/roadmap/open-points.md`). On the Journal page the new name shows in the sentence and in the Excel
  file; the action's name itself comes from the front's locale files, which still say "Retour à l'administration"
  until the front's step (the four new codes show the server's French label meanwhile). The back end of the topic is
  complete but B5 (not built).
- "Gestion" from a POS machine, step F6: the event labels of the three settings (`AdminLabels`, written from the front's
  General setup page by `admin-labels-check.mjs --write`): "Caisse et clôture › Bouton « Gestion » sur la caisse d'un
  caissier", "… › Entrer dans « Gestion » avec un badge", "… › Retour automatique à la caisse après (minutes)". The
  user's guide in French: `docs/modules/pos-management-access-guide.md`. The topic is closed
  (`docs/roadmap/pos-management-access.md`, "The topic, closed", "To test in Chrome").

### Enhancements
- Réception transfert, "Reçu en partie": `GET /transfer-receptions/transfers` gives each transfer `validatedReceptions`,
  the number of its receptions validated at this store (a transfer BC still lists after a partial receipt). One query
  for the whole list on `transfer_reception` (by transfer number, at most 1,000 numbers a statement), no BC call, no
  call per row. No script, no configuration key.
- Conventions, closing pass: the Excel files checked against the screens (D2-SANTE, December 2026, fr and ar: the
  head office's Relevé 15 cards / 21 uses / 2,106.300 / 421.260 / 1,685.040, store D's 13 / 16 / 1,499.400 / 299.880 /
  1,199.520, the two overruns: every figure equal). Two wording fixes found there: a store's Relevé file no longer
  writes the line "Magasin : Tous les magasins" (it holds that store's sales only; the head office's file keeps it),
  and the overruns file's columns take the page's words ("Autorisé", "Part des magasins"; en "Allowed", "Over by",
  "Stores' share"; ar likewise) instead of "Plafond" / "Part de chaque magasin". No figure, rule or data changed.
- Head office, the tickets and returns histories (conventions step 5, part H1): their pages, counts, details and the
  dashboard's day read indexes instead of whole tables; a copy received again finds its old lines and payments the
  same way. At ZEN's size the tickets page goes from 3.7 s to 1 ms, a ticket's lines from 186k pages read to 12. No
  result changes.
- Prepare-invoice: the matricule limit the connector declares applies there too (`InvoiceNowService.fiscalRegistrationMax`:
  a connector making the tickets' invoices, `WHOLE_TICKET_EXPORT`, takes `ErpTicketDTO.INVOICE_FISCAL_REGISTRATION_MAX`,
  20): a longer value is refused (400) with invoice-now's message instead of being stored and refused later by the
  ticket export. EMTOP and no ERP declare none: unchanged (`PrepareInvoiceLimitTest`).
- Invoice now: the answer gains `pdfAvailable` (with an invoice number: its PDF is here, `ErpInvoicePdfFiles.has`), so
  the screen opens the PDF only when there is one. ParaFendri: "sales order X was not found in Business Central" now
  says "(already invoiced there, or deleted)" instead of "not invoiced" (an invoiced order leaves BC's orders).
- ERP communications log, every connector: **one row per HTTP call** (lookups, reads, POST, PATCH, re-read, the
  invoice and its PDF) with its method, url, HTTP status and duration, the bodies as text cut at 64 KiB (a binary body
  described, `<N bytes, type>`). The interceptor `ErpCallRecorder` (erp-api, now on spring-web) is on every connector's
  RestTemplates; `ErpSynchronizationManager` and `ErpSyncJobRunner` write the calls; the last row of an operation
  carries its outcome and message. An operation without a call keeps its one row of before. The admin list API gives
  `httpMethod` / `httpStatus` (`docs/modules/erp-sync.md`, "The communications log, one row per HTTP call").

### Fixes (ParaFendri, 3.6.0 branch `feature/parafendri-returns`)
- Invoice now / the job: when BC made the invoice but its PDF could not be written here, the invoice number is kept and
  the answer is `INVOICED` (it was `QUEUED`, the invoice asked again at every run); the PDF is fetched again when opened.
- "Already in the ERP with a different amount" (part 1, back end; `docs/modules/erp-sync.md`): a ticket, a return or a
  closing found already in the ERP (never posted again, as before) is compared with ours by one rule of core
  (`ErpAmountConflict`): the ERP's amount, given by the connector (`ErpOperationResult.alreadyInErp`: ParaFendri's
  `amountIncludingVAT`, a closing's `receiptsAmount` and `receiptCount`), against our total (a closing: the sum and the
  number of the payment lines sent). More than 10 millimes apart, or another count: the communications log row is a
  WARNING with both amounts (was SUCCESS), written once; the document stays TOTALLY_SYNCHED with the ERP's amount in
  `erp_conflict_amount`. A ticket in conflict is never invoiced: the job asks no invoice, "invoice now" answers
  `ERP_CONFLICT` with `erpAmount` / `ourAmount`, prepare-invoice refuses it. `erpConflictAmount` in the tickets, returns
  and sessions answers for the screens (part 2). EMTOP and ZEN, and a matching amount: as before.
- Part 2's figure for a session: `SessionDashboardDTO.erpOurAmount` (the Sessions list and the session window), our
  receipts, the sum of the payment lines the closing sends (`SessionExportService.closingPaymentsSum`, the figure the
  rule compared), read only for a session with `erpConflictAmount` set.

### Fixes
- A refused token answers 401 (test round 2 of 2026-12-05): `JWTAuthorizationFilter` answers a token it cannot verify
  (expired, bad signature, not a JWT; a login's or a "Gestion" visit's) with 401, and `SecurityConfig.NO_TOKEN` answers
  a protected path called without a token with 401; before, 403 in both cases (the filter's with an empty body), the
  status of a signed-in user without the right, which stays 403, as the login's refusal and `/pos-access`'s coded
  refusals. The `/ho/**` chain is unchanged. `TokenRefusalTest`; `JwtTokensTest`: an ended visit token is 401
  (`docs/modules/pos-management-access.md`, "A refused token: 401").
- Payment method change of a saved ticket (Chrome test round of 2026-12-05, point 7: 16 s on a session of 148 sales,
  about 25 s on the screen): `SalesHeaderService.changePaymentMethod` calls `SessionExportService.rebuildPaymentRowsForTicket`
  instead of the full rebuild sale by sale. The session's export rows are computed in memory in one pass
  (`PaymentRowsPlan`, the full rebuild's rules) from three reads; only a payment class whose rows differ is written
  again (in practice the ticket's classes; the cash class is one line per customer, a session total). Same rule: a
  session with a synchronised header is refused. `SessionExportTicketRebuildTest` compares the rows with the full
  rebuild's, row by row (`docs/modules/erp-sync.md`, "The session's payment rows and a payment method change").
- General setup `TILL_GRANT_MAX_MINUTES`, the description of a new database's row: "A value that is not a positive number
  counts as 240." (was "Not a positive number: 240."; an existing row keeps its text).
- "Gestion" from a POS machine, the block (Chrome test round of 2026-12-05, points 4 and 5): the block's refusals
  (the 5th refusal and each 429 `POS_ACCESS_BLOCKED`) also give `seconds`, the exact time left
  (`PosAccessTries.Run.secondsLeft`), so the popup shows one end for the whole block (it added the minutes rounded up
  to "now" at each try: "10:22", then "5 min, 10:23"). New `GET /pos-access/block` `{blocked, seconds, minutes}` for
  the calling address, read only (nothing counted, no event): the popup says the block as soon as it opens. The rule
  is unchanged: 5 refusals in a row block the address 5 minutes; calls during the block are not counted and do not
  make it longer. `PosAccessTriesTest`, `PosAccessBadgeTest.theBlock`, `PosAccessAPITest.theBlockRead`.
- Session closing with nothing counted (follow-ups of 2026-12-05; `docs/modules/cash-sessions.md`, "Nothing
  counted"): `POST /cashier-session/close` with no counted row and no `actualCash` skipped the cash difference check
  and closed any session. It is now cash counted 0, checked as any count (same right, popup and log). The till allows
  closing with every amount at 0 after a confirmation and sends the cash row at 0. `CashMovementTest.nothingCounted`.
- Copies down job message: `CONVENTIONS: nothing new (conventions also arrive with each heartbeat)` instead of
  `CONVENTIONS: nothing new`, which read as "the change did not arrive" (wording only). `CopiesDownJobMessageTest`.
- Till, the cart at a user change (front; `docs/modules/event-log.md`, "The cart at a user change"): emptied at every
  logout and at a different user's sign-in after an expired session; `CART_LEFT_AT_LOGOUT` now says "vidé". Not on a
  reload, the till's password check nor the "Gestion" visit.
- Till rights, a pending ticket cancelled (screen tests of 2026-12-04; `docs/modules/badge-permissions.md`, "A pending
  ticket cancelled"): a cashier without `EMPTY_CART` could park a cart, then cancel the pending ticket with no badge.
  `POST /sales-header/cancel-pending/{id}` now needs `EMPTY_CART` on the server (`TillRightsGuard.checkPendingCancel`):
  the role's right (a `ROLE` row of `badge_scan_log`), else the grant of a badge scan in the optional body
  `{tillGrant}` (a `BADGE` row, `TILL_RIGHT_USED`, the grant used for "PENDING CANCEL <number>"), else 403
  `TILL_RIGHT_REQUIRED` (`TILL_RIGHT_REFUSED`) and the ticket stays pending. `POST /badge/scan` accepts
  `forRequest: true` for `EMPTY_CART` (with an open session): the scan gives a grant and its pass is logged by the
  request, as for an action checked on its request; a plain `EMPTY_CART` scan is unchanged. A client that sends no
  grant (an older front) is refused when the role lacks the right. Tests: `PendingCancelRightTest`,
  `PendingCancelAPITest`, `BadgeServiceInactiveOwnerTest.scanLoggedByItsRequest`.
- Badge scan history: `GET /badge/scan-history` (and `/badge/{code}/scan-history`) answers newest first (`timestamp`,
  then `id`, descending). No order was asked before: the page sorted the 10 rows it received, so its first page showed
  old rows while newer ones existed. `BadgeScanLogOrderTest`.
- Conventions: a new 3.6.0 installation (an empty database: no script runs) now gets the three objects of
  `db/3.6.0/update.sql` no entity declares, `ix_sales_header_convention_card` (the counts of a card),
  `ix_promotion_convention` and `fk_promotion_convention`: made at the start when missing, with the script's
  statements (`ConventionScriptObjects`, a store and a head office; nothing happens on a database that has them; a
  failure is one WARN line). Found on store D (step 6, D2).
- Copies down at the store: the read of one tracked record (`hol_down_record`, by domain and code: a record tracked
  without its page's rows, a removal) is a native query casting its values to the columns' varchar: an index seek (2
  logical reads on store D) instead of a scan growing with the table (36 there). Loyalty members, promotions, supply
  and every removal read that way. No schema change.
- Return export: `ErpReturnDTO.originalSalesNumber` is filled whatever the original sale's customer (it was left
  empty for a sale without a customer); EMTOP does not send it.
- Return export (EMTOP and ParaFendri): a return line's discount % is its original sales line's as the ticket sent it,
  the stored % or, without one, derived from the line total vs price × quantity (`TicketExportService.lineDiscountPercent`,
  one rule for both). Before, a line sold with a fixed-amount discount (no stored %) was returned with no %.
  **EMTOP: its returns now also send `Line_Discount_Percent` for a line sold with a fixed-amount discount** (decided
  2026-11-30: one rule for every connector).
- Event log: a change lists a detail of before that the after no longer has as "<detail> : <before> → —"
  (`AdminEvents.changes`): a promotion's "Réservée à" taken off is written. Before, such a detail was left out (and a
  change of only that detail wrote no event). The details that are always present are unchanged.
- Conventions (C6b): a sale refused for its card (`CONVENTION_SALE_CARD_UNKNOWN`, `_CARD_BLOCKED`, `_NOT_IN_FORCE`)
  and a card refused by `GET /conventions/till-card` name the card partly hidden ("•••0003") in their sentence and
  `params.cardNumber`; the whole number is no longer in these answers nor in `backend.log`.
- A sale or a held ticket while the default customer is missing: a clear refusal, 409 `{error}`, naming General setup
  › Comportement POS › Code client passager (`PASSENGER_CUSTOMER` row missing, blank, or no customer with its code).
  Before: a `NoSuchElementException` (500) for a missing row, "Deafult customer not found" otherwise.

### Build
- Lombok 1.18.36 set in the parent pom (`lombok.version`, over Spring Boot 2.3.9's 1.18.18, which does not compile on
  JDK 21): no `-Dlombok.version` flag any more, `devenv/build.ps1` no longer passes it.

### Config
- `transferreception.enabled` (store only, Réception transfert): `false` in the store type file; absent or blank is
  `false`; another value than `true` / `false` stops the start, and so does `true` on a head office, on a store whose
  supply is not the ERP's, or with a connector without `ErpAbility.TRANSFER_RECEPTION` (today only parafendri has it).
  In `docs/config/reference-store.properties`; the configuration keys record "keys 126".
- `convention.enabled`: `false` in core's `application.properties`; absent or blank is `false`; another value than
  `true` / `false` is one WARN and the module off, never a refused start. The commented line in
  `configs/machine-model.properties`; the configuration keys record "keys 124".
- `pos.customer-selection.enabled` (store only): `false` in the store type file; absent or blank is `false`; another
  value than `true` / `false` stops the start, and so does `true` on a head office (as `warranty.enabled`). `true` in the
  EMTOP files (`configs/customers/erp-prod.properties`, `configs/dev/store-a.properties`, `store-a-erp.properties`,
  `store-test-nav.properties`); in `docs/config/reference-store.properties`; the configuration keys record "keys 125".
- `locationstock.enabled` (store only, stock in all locations): `false` in the store type file; absent or blank is
  `false`; another value than `true` / `false` stops the start, and so do `true` on a head office and `true` without a
  connector that has `LOCATION_STOCK` (today `parafendri`). `GET /config` gains `locationStockEnabled`. No file of
  `configs/` turns it on; in `docs/config/reference-store.properties`; the configuration keys record "keys 127" (beside
  `transferreception.enabled`).
- **Reference outside files**: `docs/config/reference-store.properties` and `docs/config/reference-headoffice.properties`
  hold every configuration key of each type (database, server and logs, owners, head office link, each ERP connector,
  modules, communication), each with what it does, its values, its default and who needs it; mandatory keys active with
  CHANGE_ME, optional ones commented with their default. They **replace `configs/machine-model.properties`** (deleted;
  README, `configs/README.txt`, `docs/deployment-modes.md`, `docs/deploy-note.md`, the module docs and the startup
  message of a missing outside file point to them). `ReferenceConfigFilesTest` (network-tests) fails on a key the code
  reads that a file lacks, on a key a file has that no code reads, and on a key of the wrong type. No behaviour change.

### DB script
- `db/3.6.0/update.sql`: the version check (3.5.0 / 3.6.0) and `APP_VERSION` 3.6.0.
- Closing (2026-12-06): **one script**. The six scripts of the development are folded into `update.sql` as its
  sections (`-- >>> section <name>` ... `-- <<< section <name>`; the tests that read them, `LoyaltyScriptsColumnsTest`,
  `TillLineRightsScriptTest`, `TransferReceptionTableTest`, read their section) and deleted. The till rights only on
  the pass from 3.5.0 (a second run never gives back a right a store took away; the separate script did). The session
  options of a filtered index set at the top, `NOCOUNT` on, each data step printing what it did. Section
  `ticket-settings-dropped`: the `company_information` columns `receipt_print_address`, `receipt_show_thank_you`,
  `receipt_thank_you_text`, `receipt_show_software_label`, `receipt_footer_text` dropped (a default on one dropped
  first) and the `general_setup` rows `TICKET_RENDERER`, `TICKET_SHOW_LOYALTY_BALANCE`, `TICKET_SHOW_LOYALTY_EARNED`
  deleted, each guarded; a row `general_setup_change_log` names is kept (its foreign key, `general_setup_id` not null,
  refused the delete of the first version on `pos_franchise_customer`, whose `TICKET_RENDERER` had 11 changes; the
  tag `v3.6.0` moved to the fix the same day, nobody had 3.6.0; `TicketSettingsDroppedScriptTest`) (3.5.0's "next release"; `invoice_footer_note` stays). The French release notes of 3.6.0, 27
  lines, written again on each run.
- Till rights: section `till-line-rights` (`db/3.6.0/till-line-rights.sql` during the development; a store only: a database where a role already holds a `till:` right,
  never `ho_store` absent, which a store made before the two WARs, EMTOP's among them, has empty; APP_VERSION 3.5.0 or
  3.6.0, not changed): `till:remove-line` and `till:empty-cart` inserted into `app_role_permission` for every role that
  lacks them, the count printed (`TillLineRightsScriptTest`). No other data changed. Run on the local dev stores B, D
  and E on 2026-12-04.
- Réception transfert: section `transfer-reception` (`db/3.6.0/transfer-reception.sql` during the development; a store only: a database where a role holds a `till:`
  right, as `till-line-rights.sql`; first guarded by `ho_store` absent, which skipped a store made before the two WARs,
  EMTOP's among them, whose `ho_store` is empty; APP_VERSION 3.5.0 or 3.6.0, not changed; it prints what it created,
  or that everything was there): the tables `transfer_reception` and `transfer_reception_line` in Hibernate's form
  (`TransferReceptionTableTest`), nvarchar text columns (`transfer_reception.last_error_code` among them),
  `ix_transfer_reception_created`,
  `ux_transfer_reception_line`, `ix_transfer_reception_line_item`, `fk_transfer_reception_line_reception`, the
  filtered unique index `ux_transfer_reception_open` (`transfer_to_code`, `transfer_no`) WHERE status IN
  (IN_PROGRESS, TO_VERIFY), the defaults `df_transfer_reception_status` and `df_transfer_reception_line_qty_counted`.
  Each object guarded, re-runnable, no data written. Run on the local dev stores B, D and E on 2026-12-04 (B and E:
  all nine objects; D, whose tables a start had made: the filtered index and the two defaults).
- Loyalty rule D: section `loyalty-first-conversion` (a separate script during the development; a store and a head office; APP_VERSION 3.5.0 or 3.6.0, not
  changed): `loyalty_program.first_conversion_min_balance int` and `loyalty_member.first_conversion_at datetime2`,
  nullable, in Hibernate's form (`LoyaltyScriptsColumnsTest`), each guarded; then the members without a date
  get the date of their first `REDEEMED` row (only those: a second run changes nothing). Not run on any database yet.
- Loyalty step 3: section `loyalty-earn-base` (a separate script during the development; a store and a head office; APP_VERSION 3.5.0 or 3.6.0, not changed):
  `sales_header.loyalty_earn_base double precision`, nullable, in Hibernate's form (`LoyaltyScriptsColumnsTest`),
  guarded; no data (null: a ticket of before, its returns as before). Not run on any database yet.
- Loyalty rule C: section `loyalty-payment-methods` (a separate script during the development; a store and a head office; APP_VERSION 3.5.0 or 3.6.0, not
  changed): `payment_method.gives_loyalty_points bit`, nullable, in Hibernate's form (`LoyaltyScriptsColumnsTest`),
  guarded; then yes (1) for every method without a value (a second run never undoes a "no").
- Loyalty rules A and B: section `loyalty-eligible-lines` (a separate script during the development; a store and a head office; APP_VERSION 3.5.0 or 3.6.0,
  not changed): `loyalty_program.promotion_lines_earn_points bit`, `clearance_lines_earn_points bit`,
  `sales_line.loyalty_eligible bit`, nullable, in Hibernate's form (`LoyaltyScriptsColumnsTest`), guarded; no data.
- Conventions, step 1, part B2: the tables `convention` and `convention_card` (core: a store and a head office), in
  Hibernate's form (`ConventionTableTest`), every text column nvarchar; `uk_convention_code`, `uk_convention_card_number`
  (the number unique over all conventions), `fk_convention_card_convention`, `ix_convention_card_convention`
  (`convention_id`, `status`); defaults `df_*` for a row inserted by hand. Each statement guarded: a second run, and a
  database already at 3.6.0, are fine. Run it **before** the first start of this code (otherwise `ddl-auto=update`
  creates the tables in its own form). No data written.
- Conventions, step 2, part B1: the column `promotion.convention_id` (`bigint`, nullable: null is everybody), in
  Hibernate's form (`PromotionConventionColumnTest`), its index `ix_promotion_convention` and its foreign key
  `fk_promotion_convention` to `convention`, guarded (a GO between the column and its index). **A database already at
  3.6.0 (store B, the dev head office) runs the 3.6.0 script again before the new WAR**: it adds only what it lacks. A
  start before the script adds the column through `ddl-auto=update` (the same column); the script then adds the index
  and the foreign key. No data written.
- Conventions, step 2, part B3: `sales_header.convention_id`, `sales_header.convention_card_id`,
  `sales_line.convention_id` (`bigint`, nullable, no default, no backfill, no foreign key, no index), in Hibernate's form
  (`SaleConventionColumnsTest`), each guarded. Run the 3.6.0 script again on a database already at 3.6.0 before the
  new WAR.
- Conventions, step 3, part 2, L1: `sales_header.convention_use` (`bit`) and `sales_line.convention_amount` (`float`),
  nullable, no default, no backfill, in Hibernate's form (`SaleConventionColumnsTest`); `ix_return_line_original_sales_line`
  (`return_line.original_sales_line_id`, Hibernate's index of `ReturnLine`, created only when no index of `return_line`
  starts with that column); the filtered index `ix_sales_header_convention_card` (`convention_card_id`,
  `completed_date`) INCLUDE (`status`, `convention_use`) WHERE `convention_card_id IS NOT NULL` (the script's own,
  through EXEC; a ticket without a card is not in it). Each guarded; run **before the first start** of this code, and
  again on a database already at 3.6.0. See "Before deployment" for sqlcmd's `-I`. Run on `pos_store_b` 2026-11-29
  (twice).
- ERP communications log: `erp_communication.http_method` (`varchar(16)`) and `http_status` (`int`), nullable, in
  Hibernate's form; `url` widened from `varchar(512)` to `varchar(2048)` (Hibernate never widens it). Each guarded; run
  again on a database already at 3.6.0.
- Conventions, step 6, part U1 (a head office): `ho_ticket.convention_code` (`nvarchar(30)`), `convention_card_number`
  (`nvarchar(40)`), `convention_use` (`bit`), `convention_amount` (`float`); `ho_ticket_line.convention_amount`;
  `ho_return.convention_code`, `convention_card_number`, `original_completed_date` (`datetime2`), `convention_amount`;
  `ho_return_line.convention_amount`. Nullable, no default, no backfill, in Hibernate's form (`HoConventionColumnsTest`),
  each guarded by its table and column (an older store database's empty `ho_` tables get them too, unused). The
  filtered indexes of a card's counts (part N1), the script's own and `ConventionScriptObjects`' on a new head office:
  `ix_ho_ticket_convention_card` (`convention_card_number`, `convention_code`, `completed_date`) INCLUDE (`status`,
  `convention_use`, `convention_amount`, `store_id`) and `ix_ho_return_convention_card` (`convention_card_number`,
  `convention_code`, `original_completed_date`) INCLUDE (`status`, `convention_amount`, `store_id`), WHERE
  `convention_card_number IS NOT NULL`. Run on `pos_headoffice` 2026-12-02 (twice, `sqlcmd -I`).
- Conventions, step 6, part S1 (a head office): `ho_store.convention_requires_online` (`bit`, nullable, no default, no
  backfill: null is off), in Hibernate's form (`Store`), guarded by its table and column. Nothing at a store: the
  value is a row of `hol_link_right` (code `CONVENTION_REQUIRES_ONLINE`) written when received.
- Conventions, step 6, part R1 (a head office): the filtered indexes `ix_ho_ticket_convention_date` (`completed_date`)
  INCLUDE (`convention_card_number`, `convention_code`, `status`, `convention_use`, `convention_amount`, `store_id`) and
  `ix_ho_return_convention_date` (`original_completed_date`) INCLUDE (`convention_card_number`, `convention_code`,
  `status`, `convention_amount`, `store_id`), WHERE `convention_card_number IS NOT NULL` (a month of every card for the
  overruns), the script's own through EXEC and `ConventionScriptObjects`' on a new head office; guarded by the table,
  the U1 column and the name. Run on `pos_headoffice` 2026-12-02 (twice, `sqlcmd -I`).
- Conventions, step 5, part B1 (a store): the filtered index `ix_sales_header_convention` (`convention_id`,
  `completed_date`) INCLUDE (`convention_card_id`, `status`, `convention_use`) WHERE `convention_id IS NOT NULL` (a
  convention's tickets of a period, the Relevé; C7's tickets without a card will be in it too), the script's own
  through EXEC and `ConventionScriptObjects`' on a new installation; guarded by the table and the name.
  `sqlcmd -I` as for L1's index. Run on `pos_store_d` 2026-12-03.
- Conventions, step 5, part B2 (a head office): `convention_public_amount` and `convention_paid_amount`
  (`double precision`, nullable, no default, no backfill) on `ho_ticket` and `ho_return`, in Hibernate's form, each
  guarded by its table and column. R1's `ix_ho_ticket_convention_date` and `ix_ho_return_convention_date` rebuilt with
  the two in INCLUDE and `WHERE convention_code IS NOT NULL`, guarded on that definition (dropped and made again when
  it differs, nothing on a second run), the same statements in `ConventionScriptObjects`. Run on `pos_headoffice`
  2026-12-03 (twice, `sqlcmd -I`). The stores' card documents of before B2 get the figures when sent again (dev:
  marked PENDING by SQL).
- Conventions, step 5, part H1 (a head office): the history indexes `ix_ho_ticket_line_ticket` (`ticket_id`),
  `ix_ho_ticket_payment_ticket` (`ticket_id`), `ix_ho_return_line_return` (`return_id`), `ix_ho_ticket_sales_date`
  (`sales_date`) INCLUDE (`store_id`, `status`, `session_number`, `sales_number`) and `ix_ho_return_return_date`
  (`return_date`) INCLUDE (`store_id`, `status`, `session_number`, `return_number`); each guarded by its table, its key
  column and its definition (dropped and made again when it differs, nothing on a second run); the same statements in
  `HoHistoryIndexes` at the start, the five in the entities' `@Index`. About 20 s at ZEN's size (3.1M tickets, 9.3M
  lines). Run on `pos_headoffice` 2026-12-03 (twice, `sqlcmd -I`).
- Conventions, step 5, part B5 (a head office): `ix_ho_ticket_convention_history` on `ho_ticket` (`convention_code`,
  `sales_date`) INCLUDE (`store_id`, `status`, `session_number`, `sales_number`) `WHERE convention_code IS NOT NULL`
  (the history's convention filter), guarded by its table and its definition (dropped and made again when it
  differs, nothing on a second run); the same statement in `ConventionScriptObjects`. 24.8 MB and 1 s at ZEN's
  size. Run 2026-12-03 (`sqlcmd -I`) on every local 3.6.0 database: `pos_headoffice`, `pos_store_b`, `pos_store_d`,
  `pos_store_e`, `pos_franchise_customer`, `parafendri_ho`, `parafendri_gremda`.
- Conventions, accepted payment methods (ZEN): `convention_payment_method` (`convention_id`, `payment_method_code`
  `nvarchar(255)`, primary key on both, `fk_convention_payment_method_convention` to `convention`), store and head
  office, guarded, in Hibernate's form (`ConventionTableTest`). A head office: `ix_ho_ticket_payment_method` on
  `ho_ticket_payment` (`payment_method_code`), guarded by its table, its column and its name (also in
  `HoTicketPayment`'s `@Index`): the form's choices seek the distinct codes on it.
- "Already in the ERP with a different amount": `erp_conflict_amount` (`float`, nullable, no default, no backfill) on
  `sales_header`, `return_header` and `cashier_session`, in Hibernate's form (`ErpConflictColumnsTest`); each guarded.

## 3.5.0 — released 2026-11-27 (branch `release/3.5.0`, tag `v3.5.0`, opened from `release/3.4.0` on 2026-11-26)

Topic: ticket templates ("Modèles de tickets"), `docs/roadmap/ticket-templates.md`; every step done
(`docs/modules/ticket-templates.md`). The screens: `../ZSRetail-Front/CHANGELOG.md`, 3.5.0.

### Before deployment (a customer at 3.4.0)
1. **The script before the WAR**, on each installation (every store and the head office): `core/src/main/resources/db/3.5.0/update.sql`
   (sqlcmd `-f 65001`; in SSMS open it as UTF-8), then `SELECT version FROM APP_VERSION` gives `3.5.0`; then the
   3.5.0 WAR of the installation's type and the 3.5.0 front, together (the 3.4.0 front does not print with the 3.5.0
   WAR's templates), and reload the till's pages. Run it **before the first start** of the 3.5.0 WAR: `AppVersionGuard`
   refuses to start before, the script creates `ticket_template` and `pos_machine.paper_width` in their own form, and
   it carries the ticket settings only on the pass from 3.4.0. It stops, changing nothing, while `APP_VERSION` is not
   3.4.0 or 3.5.0 (a database older than 3.4.0 runs the scripts of the versions in between first, in order,
   `docs/deploy-note.md`); it may run again (a second run only writes the release notes again). A new installation
   (an empty database) runs no script.
2. **A customer who touches nothing prints the same tickets.** The script carried each store's ticket settings of
   before into its templates (a row only for a document whose settings differ from the built-in ones). What changes on
   paper is only the fixes: every ticket black on white (no coloured number bands), the dates of the tickets X / Z and
   the cash slips as dd/mm/yyyy hh:mm, the warranty ticket's real VAT, the return voucher's reprint with "DUPLICATA" and
   its cashier, the tombola slip only when the tombola is on. On screen: the page "Modèles de tickets" (user menu, after
   "Informations société"), given to ADMIN at the first start (other roles: `read:admin-ticket-templates` and
   `write:admin-ticket-templates` on the Roles page); the POS machines' "Largeur du papier" (empty = the template's).
3. **What moved to "Modèles de tickets".** From Company Information, the section "Ticket de vente": the address on the
   ticket, the thank-you line and its text, the "ZS Retail" label, the ticket footer text. From General setup, the
   loyalty rows of the ticket (`TICKET_SHOW_LOYALTY_BALANCE`, `TICKET_SHOW_LOYALTY_EARNED`). Their values were carried;
   the five columns and the two rows stay in the database one release, hidden and read by nothing, then are dropped.
   The invoice footer note stays in Company Information, for the A4 invoices only: a store that printed it on its
   tickets (no ticket footer text) got it as its ticket footer text, and changing it afterwards no longer changes the
   tickets. `TOMBOLA_ENABLED` stays in General setup (it decides whether the tombola runs).
4. **`warranty.enabled`** (off by default since 3.3.0): off, "Modèles de tickets" does not list the warranty ticket and
   its API answers 404. A store that sells warranties already has `warranty.enabled=true` in its outside file (3.3.0's
   script named it): check it is there. A warranty template carried or saved stays and comes back with the line. No new
   key in 3.5.0; a blank `rfid.enabled`, `warranty.enabled`, `eventlog.enabled` or `storeorders.enabled` now reads as
   `false` (it stopped the start).
5. **"Le siège gère les modèles de tickets"**, the head office's switch per store (the Stores page): off for every store
   after the upgrade, so each store keeps its own templates until someone turns it on. Turn it on for a store only once
   the store runs 3.5.0 (a 3.4.0 store ignores it). On, the store receives the head office's templates at its next
   heartbeat (3 minutes): its own are copied aside (`ticket_template_saved`) and replaced, and its page becomes read
   only; while the head office does not answer, its own keep printing. Off, the templates received stay as the store's
   own, editable. The head office edits them on its page "Modèles de tickets" (Settings menu, ADMIN).

### Features
- Ticket templates, step 1: the store setting `TICKET_RENDERER` (General Setup, "Caisse et clôture", `OLD` / `NEW`,
  `OLD` by default: the print code of before, untouched), created at start-up on a store, sent by `GET /config` as
  `ticketRenderer` (`NEW` in any case, else `OLD`; null on a head office). Its label in the event log (`AdminLabels`).
  `docs/modules/general-setup.md`, "Ticket printing".
- Ticket templates, step 2 (`docs/modules/ticket-templates.md`): the templates of the documents (core:
  `TicketTemplate`, `TicketBlocks` the block catalogue with its locks, `TicketTemplateService`), the sale ticket's only
  for now. `GET /ticket-templates` (any logged user), `PUT` / `DELETE /ticket-templates/{type}` (save, reset; the right
  `write:admin-ticket-templates`), store only (`TicketTemplateAPI`). A save is checked: a locked block switched off, the
  line's VAT off without "TVA par taux", an unknown code, a width other than 58 / 80, an unknown size are refused with
  their code. No row = the default, today's ticket, its linked switches read from Company Information and General setup
  as the old code reads them (never changed).
- The rights `read:admin-ticket-templates` and `write:admin-ticket-templates` (store), given to ADMIN on a new store
  and at every start of a store; their labels in `AdminLabels`.
- Event log: `TICKET_TEMPLATE_SAVED` and `TICKET_TEMPLATE_RESET` (Notable, subject `TICKET_TEMPLATE`), the values
  before → after, with the French names of the page (`TicketBlockLabels`).
- The VAT by rate of a ticket in the sale responses (`vatLines`: `process-sale`, `complete-pending`, `split-and-pay`,
  `details`), the tickets X / Z's spread; a difference of a millime per line with the till's VAT goes to the largest
  rate (`SessionReportService.ticketVatLines`).
- POS machines: the printer's paper width (`paperWidth`, 58 / 80 / empty = the template's), checked
  (`POS_MACHINE_PAPER_WIDTH`), sent by `GET /pos-machine/my-machine`.
- Ticket templates, step 2b part 1 (format 2): the template's layout (paper width, text size, spacing AIRY / NORMAL /
  COMPACT, 0 to 6 blank lines before the cut, separators LINE / DASHES / NONE) and element options (the logo's width,
  maximum height and position, the store name's and the TOTAL's size, the item name wrapped or cut) in the catalogue
  (`TicketBlocks.Option`), checked on save (`TICKET_TEMPLATE_OPTION`, `TICKET_TEMPLATE_UNKNOWN_OPTION`); new item
  elements: item code, its barcode's number (off), the promotion's name in the discount row (on). Every default is
  today's ticket. A format 1 layout (`compact`) reads as COMPACT. The event log describes the layout and the options.
- Ticket templates, step 2b part 2: the template owns everything the sale ticket prints. New section TOP_TEXT (its
  text: 3 lines, empty); texts of the thank-you (2 lines) and of the footer (6 lines), 48 characters a line, null =
  Company Information's as today, checked on save (`TICKET_TEMPLATE_TEXT`); the contact in four elements (WEBSITE,
  EMAIL, PHONE, FAX); the customer code's option `passenger` SHOW / HIDE (`GET /ticket-templates` sends
  `passengerCode`); the tombola section's switch linked to `TOMBOLA_ENABLED` (no lock: a saved template decides). The
  old settings are never changed; the old printing keeps reading them. Docs: `docs/modules/ticket-templates.md`.
- Ticket templates, step 3 part 1: the return voucher (`RETURN_VOUCHER`) and the cash refund slip (`CASH_REFUND`) have
  their template: one row each, the same layout and options as the sale ticket, their own blocks in `TicketBlocks`
  (the voucher: its number badge, original ticket, validity date, payments, barcode, its message and its validity
  reminder; the refund: its number badge, original ticket, its message), their locked blocks refused off by the save
  (the voucher's number, original ticket, date, validity date, barcode; the refund's number, original ticket, date;
  both the store name, the lines, their VAT, Total TVA, the amount, MF; DUPLICATA on the voucher). `TicketBlockLabels`:
  the documents and blocks named as the page names them ("Titre du document" for every document's title).
- Ticket templates, step 3 part 2: the warranty ticket (`WARRANTY`) and the tombola slip (`TOMBOLA_SLIP`) have their
  template. The warranty: the same layout and options as the other customer tickets, its own blocks (its number badge,
  the warranty's number, the sale's ticket, the item, its start and end dates, the date; the sold line with the item
  code, the unit price and the line's VAT rate off; Total TVA and "Article sous garantie"; its barcode; its message and
  its end date reminder), locked: the store's name, DUPLICATA, the warranty's number, ticket, item, dates, the item line,
  MF. The tombola slip: one section `SLIP` (locked; on its own ticket, title, the sale's number and the member's name
  locked, barcode, phone), no layout (a layout key refused: `TICKET_TEMPLATE_UNKNOWN_OPTION`). The return voucher's
  "Remise totale" off by default (today's voucher never printed it). `TicketBlockLabels`: the new blocks, and a block's
  name on one document when it prints something else there (`fr(type, code)`: "Numéro de bon", "Montant du bon",
  "Numéro de retour", "Remboursé en espèces", "N° de garantie", "Article sous garantie"); the event log uses it, and
  describes a template without layout without its layout lines. The description of `TICKET_RENDERER` (a new database)
  names no list of documents.
- Ticket templates, step 4: the internal tickets have their template: `SESSION_REPORT` (the session ticket X and Z),
  `STORE_REPORT` (the store ticket X and Z), `CLOSING_DECLARED`, `CASH_MOVEMENT_SLIP`, `CLOSING_WITHDRAWAL_SLIP`, all
  available (`TicketDocumentType.isInternal`, `internal: true` in `GET /ticket-templates`). A layout only
  (`TicketBlocks.INTERNAL_LAYOUT`: paper 58 / 80, size, spacing, `hideZeroRows` false), no blocks: a save that sends
  some is refused (`TICKET_TEMPLATE_NO_BLOCKS`), blank lines and separators are unknown options. The event log names
  them (`TicketBlockLabels`) and says "Lignes à zéro masquées / imprimées". Tests: `TicketTemplateInternalAPITest`,
  `TicketTemplateServiceTest`.

- Ticket templates, step 5 (back end): a head office manages the ticket templates of the stores whose switch "Le siège
  gère les modèles de tickets" is on (`ho_store.manages_ticket_templates`, the Stores page, per store, off by default;
  not an `ownership.<x>` line), sent with the heartbeat (`ticketTemplatesManaged`). A new domain of the copies down only,
  `DataDomain.TICKET_TEMPLATES` (no property key; the ownership code loops over `DataDomain.ownershipDomains()`). Head
  office: `TicketTemplateAPI` moved to core, the built-in defaults there, "Garantie" always listed, a save or a reset
  sent to every store (`TicketTemplateDownProvider`, a null text sent as the built-in one), ADMIN given the two rights.
  Store: the switch saved in `hol_link_right` (`TicketTemplatesManaged`); off → on the store's own templates copied to
  `ticket_template_saved` and replaced, on → off the templates received kept and editable, an event each
  (`TICKET_TEMPLATES_MANAGED_ON` / `_OFF`); `TicketTemplateDownHandler` applies the copies (origin `HEAD_OFFICE`) while
  managed; a save or a reset answers 403 `TICKET_TEMPLATE_MANAGED`, `GET /ticket-templates` says `managedByHeadOffice`;
  a save always sets the origin LOCAL. The copies down puller and its job are on every linked store (`DownHandler.active()`
  skips the templates while not managed); still no bean without a head office.
- Ticket templates, step 5 (front's part): the head office's ADMIN receives `read:admin-headoffice-ticket-templates` (the
  page "Modèles de tickets" of its Settings menu, `HEAD_OFFICE_ADMIN_PERMISSIONS`) and the store's
  `write:admin-ticket-templates` (the API's save and reset, on both installations) in place of the store's two rights.
  `TicketTemplatesRoundTripTest` (network-tests): the head office saves, the store receives it and its page gives it to
  the till; a reset, the built-in default; switch off, the rows kept and editable; on again, the store's own put aside
  and replaced.

- Ticket templates, step 6 part 1 (`docs/roadmap/ticket-templates.md`, "Step 6"): the new printing is the only one.
  `GET /config` sends `ticketRenderer` `NEW` on every store whatever `TICKET_RENDERER` says (null on a head office).
  `TicketBlocks`: no element linked to an old setting any more (the address off; the thank-you line, the ZS Retail
  label, the loyalty earned and balance rows on; the tombola section on, `TOMBOLA_ENABLED` alone decides); a null text
  is the built-in one; `TicketTemplateService.linkedValues()` the built-in values (Company Information's ticket fields
  and `TICKET_SHOW_LOYALTY_*` read by no template any more); a row read back keeps a text longer than the limits (one
  carried at the upgrade prints in full; only a save checks them). The old settings stay (one release, as source data).
  Tests: `TicketTemplateServiceTest#carriedRows` (the upgrade script's own JSON, captured from `pos_store_b`, read back
  complete), the defaults, the head office's, `AppConfigAPITest#ticketRenderer`.

- Ticket templates, step 6 part 2: the renderer switch removed (`ticketRenderer` from `GET /config` and `AppConfigDTO`,
  `TICKET_RENDERER` no longer created). `TICKET_SHOW_LOYALTY_BALANCE` / `_EARNED` no longer created, out of `AdminLabels`
  and of the sale's answers (`showLoyalty*`, `SalesHeaderAPI`); the five Company Information ticket fields out of the
  entity, the DTO and the service (the columns stay); `TicketBlocks` without its linked machinery (`LINK_*`, an element's
  and a section's `linked`), `TicketTemplateService` without `linkedValues` (the page's `linked` gone). The three
  retired General setup rows hidden: not in `GET /general-setup`, null by code (`GeneralSetupService.RETIRED_CODES`,
  `GeneralSetupRetiredCodesTest`). Journal: `TICKET_TEMPLATES_MANAGED_OFF` says the store's own templates print when it
  has some, no longer "les modèles par défaut s'impriment" (`TicketTemplatesManagedTest`). `CompanyInformationTicketTest`
  removed (its fields gone).

### Fixes
- Loyalty member search (`GET /loyalty/member/search`, the POS popup): the full name finds the member, first name then last
  name or the reverse ("Test Tombola", "Tombola Test"), the spaces typed between the words as one; the rules of before
  kept (2 characters at least, active members only, the card number, a name, the phone). `LoyaltyMemberSearchQueryTest`
  (the JPQL over H2). `SalesHeaderAPI`: its unused `generalSetupRepository` removed (with the two tests' injections).
- Ticket templates step 5: a store linked to a head office did not start ("No default constructor found" for
  `TicketTemplatesManaged`: two constructors, none `@Autowired`, Spring looked for a default one). The constructor
  Spring uses is now marked. `BeanConstructorsGuardTest` (network-tests): every component of every project has a
  constructor Spring can choose (its own `AutowiredAnnotationBeanPostProcessor` rule), so such a class fails the suite.
- Ticket templates step 5, found at the screen test: the switch "Le siège gère les modèles de tickets" reached the
  store with the heartbeat (3 min) but the templates only with the copies down (30 min by default), and turning it on
  deleted the store's own templates at once, so the store printed the built-in default meanwhile; a later save or reset
  at the head office waited up to 30 minutes too. Now, while managed, each ONLINE heartbeat pulls `TICKET_TEMPLATES`
  (`HeartbeatJob`, `CopiesDownPuller.runDomain`; the other domains keep their rhythm), and off → on only marks the
  replacement waiting (`hol_link_right` code `TICKET_TEMPLATES_REPLACE`): the store's own are copied aside and deleted,
  with the event, when a page of the head office is in hand (`TicketTemplatesManaged.replaceIfWaiting`); the head
  office unreachable, they keep printing. Store side only. Tests: `TicketTemplatesManagedTest`,
  `TicketTemplateDownHandlerTest`, `HeartbeatJobTest`, `CopiesDownPullerTest`, `TicketTemplatesRoundTripTest` (the
  switch on pulls in the same heartbeat; the pull not delivered keeps the store's own).
- Warranties off (`warranty.enabled` not true): the warranty ticket's template too. `GET /ticket-templates` leaves the
  document `WARRANTY` out; `PUT` and `DELETE /ticket-templates/WARRANTY` answer 404 `{"error"}` as `/warranty`
  (`WarrantyAPI.OFF_MESSAGE`). A saved warranty template stays in `ticket_template` and comes back with the line.
- Warranties: `GET /warranty`, `GET /warranty/{id}` and `POST /warranty` send `ticketDiscountFactor` (not stored): the
  share of the sold line paid after the sale's ticket discount, the returns screen's rule
  (`WarrantyService.ticketDiscountFactor`: the ticket's %, a ticket amount as the ticket's total over its lines' TTC, a
  ticket paid partly with points its discount only, `loyaltyHeaderFactor`); null without a ticket discount. The
  warranty ticket's "Remise ticket" (`TicketBlocks.WARRANTY` TOTALS gains `TICKET_DISCOUNT`, on, printed only when
  there is one).
- Returns: `GET /return-header` (the list) and `GET /return-header/{id}/details` send the return's cashier
  (`createdByUser`: id, username, full name; the user who made the return, else its session's cashier, else null), so
  the voucher's reprint prints it: the returns stored it, the endpoints did not send it (the old reprint printed
  "Caissier : System", the new one no row).

### Config
- `rfid.enabled`, `warranty.enabled`, `eventlog.enabled`: a blank value (the line with nothing after the `=`) is
  `false`, as a missing line; it stopped the startup. `true` and `false` (trimmed, any case) unchanged; any other value
  still stops the startup with its message (`NodeOwnership.moduleSwitch`).
- `storeorders.enabled`: the same rule (`moduleSwitch`): blank = `false` (on a store, alone or linked, and on a head
  office), as a missing line; it stopped the startup. `true` still only on a store whose goods come from its head office;
  any other value still stops the startup.

### DB script
- Version closed: the French notes of 3.5.0 in `APP_RELEASE_NOTES` (`db/3.5.0/update.sql`, 13 lines: the 11 of step 6
  part 2, the closing ticket setting read again and the loyalty search by full name), written again on each run; the
  script's header and its step 1 comment as released (`TICKET_RENDERER` retired). Run three times on `pos_store_b` at
  the close: at 3.3.0 refused, nothing changed; at 3.4.0 the carry (the documents without a row) and 3.5.0; again, the
  notes only.
- Step 6 part 2, `db/3.5.0/update.sql`: the French `APP_RELEASE_NOTES` of 3.5.0 (written again on each run). Nothing
  dropped: the `company_information` ticket columns and the three `general_setup` rows go with the next release.
- Step 6 part 1, `db/3.5.0/update.sql`: the carry of a store's ticket settings into `ticket_template` (Company
  Information `receipt_print_address`, `receipt_show_thank_you`, `receipt_thank_you_text`, `receipt_show_software_label`,
  `receipt_footer_text`, else `invoice_footer_note` on one line; General setup `TICKET_SHOW_LOYALTY_EARNED` /
  `_BALANCE`): a row (origin LOCAL, `upgrade 3.5.0`, partial `blocks`, no layout) only for SALE / RETURN_VOUCHER /
  CASH_REFUND / WARRANTY whose values differ from the built-in ones; a store database only (`quick_quantity` or no
  `ho_store`), only while `APP_VERSION` is 3.4.0, never over a row; `UPDATE APP_VERSION` moved to the end of the script.
  Nothing dropped (the columns and the three General setup rows go with the next release).
- Step 5: `ho_store.manages_ticket_templates` (head office, bit, nullable: every store keeps its own templates) and the
  table `ticket_template_saved` (store: the store's own templates kept aside when its head office starts managing them,
  written, never read), each guarded.
- `db/3.5.0/update.sql`: the version check and `APP_VERSION` 3.5.0; `TICKET_RENDERER` named in a comment only (the row
  is created at start-up, as every General Setup setting).
- Step 2: the table `ticket_template` (store and head office; unique `document_type`) and the column
  `pos_machine.paper_width` (store, nullable), each guarded; no data written.
- Step 2b: `ticket_template` in format 2: `layout` (JSON) in place of `paper_width`, `font_size`, `compact`,
  `hide_zero_rows`; `format_version` default 2. A database that ran the draft of step 2 is converted in place (its rows'
  layout built from the old columns, then the columns dropped); guarded, it may run again.

## 3.4.0 — released 2026-11-26 (branch `release/3.4.0`, tag `v3.4.0`, opened from `release/3.3.0` on 2026-11-23)

### Before deployment
- A database at 3.3.0: `db/3.4.0/update.sql`, then the 3.4.0 WAR (`AppVersionGuard`). The script stops, changing
  nothing, while APP_VERSION is not 3.3.0 or 3.4.0; it may run again. Same script on a store and a head office.

### Features
- Event log ("Journal des événements"), step 1 (`docs/modules/event-log.md`): the switch, the tables, the catalogue
  of events and the helper `EventLog`. Nothing calls it yet except the start (`EVENTLOG_STARTED`, Notable since step
  2, at each start with the module on). Off, the application behaves as 3.3.0.
- Event log, step 2: the server's till events, one call at the end of each gesture (`TillEvents`): `SALE_VALIDATED`
  (a sale, a pending ticket completed, the part of a table ticket paid apart), `PENDING_SAVED` (saved, saved again),
  `PENDING_DELETED`, `PAYMENT_CHANGED`, `RETURN_DONE`, `CASH_MOVEMENT`, `SESSION_OPENED` and `SESSION_OPENING_GAP`,
  `SESSION_CLOSED` or `SESSION_CLOSED_WITH_DIFFERENCE` (whatever `ENABLE_CASH_DISCREPANCY_CHECK` says), `SESSION_VERIFIED`.
  Each has a French text for a store manager. The user, the badge's owner (the grants `TillRightsGuard` used in the
  request), the session and the POS machine are filled by themselves (`StoreEventContext`). Nothing changes for the
  gestures; off, nothing is made.
- Event log, step 3: the badge and the logins (`AccessEvents`, core). `LOGIN_OK`; `LOGIN_REFUSED`, naming the user
  only when the login typed is an existing user's, else "Identifiant inconnu" and the address (the text typed is never
  written); `LOGOUT` through the new `POST /logout` (204, writes only the event); `TILL_RIGHT_USED` for a badge pass
  (never a pass on the role's own right); `TILL_RIGHT_REFUSED` for a refused scan, a request refused 403
  `TILL_RIGHT_REQUIRED` (sale, pending, return, close, cash movement) and a refused `POST /badge/pass`, the details
  saying which case and why. `SESSION_OPENED_PREVIOUS_UNVERIFIED` (Notable): a session opened while its drawer's
  previous one is not verified. A badge's code is never written; `badge_scan_log` is written as before.
- Event log, step 4: `POST /event-log/batch` (a store), the till's events in groups (`TillEventBatch`). Only the codes
  the till may send (`EventCode.FROM_TILL`: the cart, the discount gestures, a pending ticket taken back, the reprints,
  the tickets X / Z and the session tickets, `EVENTLOG_EVENTS_DROPPED`); any other, a money event above all, is refused
  and answered so the till drops it. A UUID sent again is answered as stored. The user (by id or login), the session
  and the machine the till says are kept; what the server cannot confirm (another user's session, an unknown user,
  session or machine, an unreadable till time) is marked in the new column `doubt` and in the details, never refused.
  The sender, the address and the server's clock are the server's. One counter update per importance reserves the
  group's numbers, one JDBC batch inserts it. 404 when off, 400 above 100 events, 503 when not stored.
- Event log, step 5: two codes the till may send, `CART_LEFT_AT_LOGOUT` and `CART_LOST_ON_RELOAD` (both Notable); the
  gestures themselves are the front's (`ZSRetail-Front` CHANGELOG).
- Event log, step 5b: `PROMO_CODE_ADDED`, `PROMO_CODE_REMOVED` and `CART_CUSTOMER_CHANGED` (Notable), codes the till may
  send.
- Event log, fixes after the test round: the till's "Retour à l'administration" password check (login request marked
  `login-purpose: TILL_ADMIN_RETURN`, allowed in the CORS headers) writes `ADMIN_RETURN_VERIFIED` (Step), never a
  `LOGIN_OK`; its wrong password is a `LOGIN_REFUSED` that says so, still counted. `SESSION_OPENED` says what the drawer's
  last clôture left (no gap event, the 3.2.0 écart unchanged). A refused login has no session. `EVENTLOG_STARTED` in
  French.
- Event log, step 6: the Journal page's API (`store.eventlog.EventLogPageAPI`, the right `read:admin-event-log`,
  given to ADMIN of every store): `GET /event-log` (the filters, 50 lines a page on the server, newest first by the
  event's own time, the runs of refused logins as one line, the counters), `/excel` (20,000 events at most),
  `/catalogue`, `/missing` (the numbers missing per importance). 404 when the module is off. Amounts to 3 decimals.
  The badge's owner kept on its use and on a refused known badge (`badge_owner_*`).
- Event log, step 7: the badge scans of before copied into the Journal (`update.sql` step 5); `GET /event-log` gains
  `sessionIds` and `newValues` (the "À surveiller" links), `/catalogue` the roles' names; a count kept in the amount
  column (`LOGIN_REFUSED_REPEATED`, `EVENTLOG_EVENTS_DROPPED`) is sent as `count`, never as an amount (page and Excel);
  `CashDifferencesDTO.WatchRow.sessionIds`.
- Event log, step 9: a setting and a right named as the screen names them, the key beside (`AdminLabels`, written
  from the front by `tools/admin-labels-check.mjs --write`); a switch says oui / non.
- Event log, step 9: `ROLE_RENAMED` (Notable, a role's name changed: the events keep it as text); `INVENTORY_DELETED` is Notable (only a draft can be deleted).
- Event log, step 9: the administrator's gestures (`AdminEvents`, one call where each happens, only when a value really
  changed, never a password, a badge code or a secret setting's value): users (created, fields, role, active, password,
  deleted), badges, roles' rights, General setup (`SETTING_CHANGED`), sales prices and discounts, a local item's price
  (`ITEM_PRICE_CHANGED`, new), own prices, promotions, stock and CMP adjusted, inventories, purchases, BL receptions,
  imports (one event a run), payment methods (`PAYMENT_METHOD_SAVED` / `_DELETED`, new), loyalty points adjusted by hand
  (`LOYALTY_POINTS_ADJUSTED`, Alert, new) and programs (`LOYALTY_PROGRAM_SAVED` / `_DELETED`, new).
- Event log, step 8: the settings (`EventLogSettings`: the level, three durations, the night cleanup; checked, each
  change an `EVENTLOG_SETTINGS_CHANGED` Alert with before / after); level Notable: no Step written, none in
  `eventLogTillCodes`, a queued one refused `BELOW_LEVEL`, no hole in the numbers; the cleanup (`GET` / `POST
  /event-log/cleanup`, `delete:admin-event-log` given to ADMIN, the night job at 03:30 when on): never the last 30 days,
  a run of first numbers recorded in `cleaned_to` (never shown as missing), 500 rows a statement, one `EVENTLOG_CLEANUP`
  Alert (the button) or `EVENTLOG_CLEANUP_NIGHTLY` Notable (the night job); the cleanups and the settings' changes never deleted. `GET /event-log` `firstEventAt`; one filter "Badge de"
  (the authoriser or the badge's owner; `authorisedById` is the same filter).

### Enhancements
- Event log: `LOGIN_REFUSED` is Notable; from the 5th refused login in a row on one login or from one address (a run
  ends at a successful login or after 15 minutes without a refusal), `LOGIN_REFUSED_REPEATED` (Alert).
- `GET /config` `eventLogTillCodes`: the codes the till may send and their importance (empty when the event log is off).
- `LicenseFilter` lets `/event-log/batch` and `/logout` pass with the licence expired, as `/login`.
- Event log: a request from a PC that is no registered POS machine (the back office) has no POS machine on its event,
  its address kept (was the session's till).
- Spring's default `LogoutFilter` is off (it answered `/logout` with a redirect; nothing used it): `/logout` is now
  `POST /logout`.
- `POST /sales-header/process-sale`, `save-pending`, `update-pending/{id}`, `complete-pending/{id}`: optional `cartId`
  (the cart's UUID, sent by the till from event log step 5), kept on the events only.
- Event log: `EVENTLOG_STARTED` is Notable, not an Alert (a store restarts every morning).

### Fixes
- Event log settings: a refused value is a coded refusal (`EVENTLOG_LEVEL_INVALID`, `EVENTLOG_DURATION_INVALID`,
  `EVENTLOG_SWITCH_INVALID`, the value and the maximum), so General setup says it in the screen's language.
- `backend.log` no longer writes the login typed at a refused login (it may be a password typed in the wrong field): one
  WARN with the kind of refusal and the address; only a server failure keeps its stack trace. "User not found" no longer
  names the login.
- Users: the badge code and its expiry date typed in the add popup are saved (`POST /user-account` dropped them: only an
  edit or "Générer" gave a badge). Checked as an edit checks them (`UserAccountAPI.badgeRefusal`: 6 to 50 letters,
  digits or hyphens, a code no other user holds); a bad code or an unreadable date is refused with its message, the user
  not created.

### DB script
- `db/3.4.0/update.sql` 1-2: `event_log` (one row per event, never updated; unique `event_uuid`; indexes by date,
  subject, session, user, importance + number) and `event_log_sequence` (the last number of each importance, rows 10,
  20 and 30 seeded at 0). Every database.
- `db/3.4.0/update.sql` 3: `event_log.install_id` (the browser that made a till event) and `event_log.doubt`, index
  `ix_event_log_install` (install_id, machine_sequence_no). Every database; a database where the script ran before
  runs it again (each statement guarded).
- `db/3.4.0/update.sql` step 4 (event log step 6): `event_log.occurred_at` (filled for the rows of before),
  `badge_owner_id` / `_login` / `_name` (the uses of before from `authorised_by`), `group_key`;
  `ix_event_log_occurred` (occurred_at, importance); `ix_event_log_user` moved to (user_id, occurred_at). Re-runnable.
- `db/3.4.0/update.sql` step 5 (event log step 7): each badge scan of `badge_scan_log` (a badge used, a refused scan;
  not a role pass) copied once into `event_log` as today's event, imported, without a number (`event_uuid`
  `badge-scan-<id>`; a scan that has its event is not copied). Re-runnable: a second run copies nothing.
- `db/3.4.0/update.sql` step 6 (event log step 8): `event_log_sequence.cleaned_to` (0). Re-runnable.
- Version closed: the French notes of 3.4.0 in `APP_RELEASE_NOTES` (`db/3.4.0/update.sql`, 4 lines) and of 3.3.0
  (`db/3.3.0/update.sql`, 5 lines), written again on each run. No screen reads them yet (a "Nouveautés" screen is an
  idea for later, `docs/roadmap/open-points.md`).

### Config
- General setup (a store, created at the start): `EVENTLOG_STORE_FROM` (STEP), `EVENTLOG_KEEP_STEP_MONTHS` (3),
  `EVENTLOG_KEEP_NOTABLE_MONTHS` (24), `EVENTLOG_KEEP_ALERT_MONTHS` (24), `EVENTLOG_AUTO_CLEANUP` (false).
- `eventlog.enabled` (a store only): `false` by default and in the store type file, strictly true/false. Absent is
  false; `true` on a head office stops the start. `GET /config` `eventLogEnabled`; startup summary "event log on".
  Commented in `configs/machine-model.properties`; the configuration keys record (keys 123).

## 3.3.0 — released 2026-11-23 (branch `release/3.3.0`, opened from `release/3.2.0` on 2026-11-20)

### Before deployment
- A database at 3.2.0: `db/3.3.0/update.sql`, then the 3.3.0 WAR (`AppVersionGuard`). The script stops, changing
  nothing, while APP_VERSION is not 3.2.0 or 3.3.0; it may run again. Same script on a store and a head office.
- The Warranties page is off by default: a store that registers warranties needs `warranty.enabled=true` in its
  file (the script prints "Warranties exist: add warranty.enabled=true to this store's file." when its `warranty`
  table has rows). An installation already at 3.3.0 needs no script for this change: the new WARs and front suffice.
- "Commandes centrale" is off by default: a store that orders from its head office needs `storeorders.enabled=true` in
  its file (the script prints "Store orders exist: add storeorders.enabled=true to this store's file." when its
  `hol_order` table has rows); its head office keeps `headoffice.storeorders.post`. No script is needed for this either.

### Features
- Communication module, step 1 (`docs/modules/communication.md`): the switch and the two tables, nothing else (no job,
  no endpoint, no screen, nothing sent). Off, the application behaves as 3.2.0.
- Communication module, step 2: with the module on, the store finds its events by query (nothing added to the selling
  services or `LoyaltyService`) and writes `comm_event` rows, left `PENDING`: `TICKET_VALIDATED` for each ticket
  completed with a loyalty member, `MEMBER_CREATED` for each member enrolled at this store, both only after the
  activation instant (the first start with the module on). Its own scheduler (one thread, `comm-1`, a cycle every 60 s).
  Proof on the PC (2026-11-20, `pos_franchise_customer`): see `docs/modules/communication.md`.
- Communication module, step 3: where the store sends (module on, loyalty not the head office's), each PENDING event
  becomes one message per active rule of its type whose channel is on (address read from the member, text from the
  template, never sent more than the rule's lifetime after the event), and the sender hands them to the provider
  `test`, which sends nothing and answers accepted. Two French SMS templates and their rules are written at the start,
  inactive. On a store whose loyalty is the head office's the events stay PENDING.
- Communication module, step 4: the Communication page's API (`/communication/...`, only where the store sends; every
  read needs `read:admin-communication`, every change `write:admin-communication`, given to ADMIN at each start there):
  the messages (filters status, channel, dates, card / address / ticket number; one message with its event; "send
  again" for a FAILED or EXPIRED one), the events left out, four counters, the rules (change, on / off) and the
  templates (create, change, on / off, a preview with the SMS parts, the fields). Refusals coded (`COMM_*`, shown in fr,
  ar, en). Nothing is deleted: a rule or a template is switched off. `GET /config` gains `communication` {enabled,
  sendsHere, channels}.
- Communication module, step 5: the loyalty member's consent to receive messages (yes / no, no by default; the date
  and the author of its last change), a member field with the module on or off (`MessageConsent`). It travels with the
  shared loyalty: up at enrolment, down with the copies, through the head office edit; a missing value (an older store
  or head office) changes nothing; a merge by phone keeps a yes of the new enrolment (with its date, when newer than the
  card's last change) and never lets a no remove a yes. The processor skips a member without consent ("no consent"),
  the sender reads it again just before sending (SKIPPED when withdrawn, or the member gone), "send again" is refused
  (`COMM_RESEND_NO_CONSENT`). `GET /loyalty/members?consent=yes|no` and `consentCount`. Rules created from the page
  (`POST /communication/rules`; one rule per event + channel + template, `COMM_RULE_DUPLICATE`).
- Communication module, step 6, the head office shape: a store whose loyalty is the head office's pushes its events up
  (link job `COMMUNICATION_PUSH`, every 60 s; the event's status is its queue: PROCESSED taken, ERROR refused, SKIPPED
  ended after 720 h; a head office with the module off or without the endpoint pauses the push 1 h, quietly; "Run now"
  on the Jobs page lifts the pause: `LinkJob.runNow()`, by default `run()`). The head
  office stores them once (`POST /ho/communication/events`, origin the store, nothing older than its activation is
  messaged) and makes and sends the messages: a member not arrived yet waits, an alias card's welcome is dropped and its
  tickets go to the surviving member, a member created at the head office gets the head office's welcome. Its
  Communication page (route `admin-headoffice-communication`) shows the store and filters by it.
- Communication module, step 7, the campaigns (where the messages are made: a store alone, a store that owns its
  loyalty, a head office): one template sent once to every active member with the consent and an address for the
  channel, one message per address (`CampaignAudience`, the same query for the window's count and the messages; a head
  office's merged cards never). Launched RUNNING (`POST /communication/campaigns`; refused: a sale's fields, a template
  off, the channel off, nobody to receive it; the same template the same day only with `confirmSameDay`, 409 else),
  the messages made in the background by batches (`CAMPAIGN_MESSAGES`, dedup key per campaign and address, a restart
  goes on after the last batch), DONE when none waits, cancelled while running (its waiting messages SKIPPED). Its own
  lifetime, 24 h by default, set at the launch. The new field `{pointsBalance}`; the example template `PROMO_SMS_FR`
  written inactive at the start.
- Communication module, step 8a, the email channel for real (`docs/modules/communication.md`, "Step 8a"): the
  provider `smtp` (javax.mail, its own session per message with connect / read / write timeouts, plain text in UTF-8,
  the template's subject, the sender's address and name). An address that is not an email: FAILED at once, no retry; a
  temporary failure (no connection, timeout, 4xx, a refused login) waits 1, 5, 15, 60 min; a 5xx or a refused address:
  FAILED at once with the server's reason. Email on with `smtp` and no host or sender: one WARN, the channel off, never
  a refused start. The Message-ID on the sender's domain (never this computer's name). The email examples of the
  welcome and the thanks, with their rules, written inactive at the start. SMS and WhatsApp stay on the provider `test`.
- Communication, step 8a: the test-recipient mode (one optional line per kind of address: every message of that kind
  goes to it, the row keeps the member's address and `redirected_to` the test one); `GET /communication/channels` (each
  channel on / off and why, its provider's settings without any password, its sender, its test recipient, its last
  result; Company information empty and what stands in) and `POST /communication/channels/{channel}/test` {address} (a
  fixed short text sent now, kept as a message of type TEST, tried once; `COMM_TEST_ADDRESS`).
- Communication, step 8a: the right `write:admin-communication-campaigns` launches and cancels a campaign (403 without
  it, even with the write right), given to ADMIN at each start where the page exists, store and head office.
- Communication, step 8a part 2: the New campaign window gives the sending time from the channel's recent real rate
  ("about N per hour, about X for this campaign", the messages already waiting first; none without a recent send or on
  the provider test); longer than the lifetime, a warning and a proposed lifetime taken in one click, never a refusal.
  The Canaux tab shows a channel's pause (since when, why, the next try) and its recent rate; the Messages tab a banner
  per channel paused.
- Communication, step 8b: SMS through an HTTP gateway (`communication.sms.provider=http`), plugged in by filling lines,
  no code: the address, GET or POST, the fields in the address, a form or JSON (a template for any shape), the headers,
  the key or login, the phone's format, the timeouts, how to read the answer; placeholders {phone} {text} {sender}
  {messageId} {unicode} {key} {username} {password} {basic}; two worked examples in core's application.properties. The
  Canaux tab shows its host only, the key "set" / "not set"; "Envoyer un test" sends a test SMS.
- Communication, step 8c: WhatsApp through Meta's WhatsApp Cloud API (`communication.whatsapp.provider=meta`), always a
  template message: the template's name at Meta, its language, our {fields} in the order of their first appearance as
  Meta's values (numbered, or named first_name for {firstName}); the phone with + and the country code. A template gains
  its language and value format at Meta; a WhatsApp template without its name at Meta is refused by a rule and by the
  campaign window. Meta's answers sorted by its error code: the token, the account, the sender, payment, throughput or
  Meta unavailable pause the channel; a recipient who cannot receive fails that message only (two codes tried again
  later); a template refused stops its campaign (new status STOPPED, its waiting messages SKIPPED with the reason) and
  marks the template and its rules, never pausing the channel; no answer follows the uncertain rule. SENT means accepted
  by Meta (Meta's message id kept); no webhook. The Canaux tab shows the provider's settings; "Envoyer un test" for
  WhatsApp sends a chosen template with sample values. The welcome and thanks WhatsApp examples, with their rules,
  written inactive at the start.

### Enhancements
- Communication, step 4: a message sent again keeps its history in `last_error` ("resent ... by ...; before: ..."), and
  a message SENT keeps the `last_error` of its earlier attempts (step 3 cleared it).
- Communication, step 7: the sender sends the automatic messages (welcome, thanks) first in each cycle, the campaigns'
  in the time left; before sending it also leaves out a member made inactive or whose address changed since the message
  was made (step 5 read the consent only). The empty-field guard of every message: the company's name empty takes the
  store's, the store's empty takes the company's, both empty the licence holder's; a field still empty, no message (the
  reason names it); the previews show such a field as typed. An email's subject is filled like its text.
- Communication, step 8a, no double send: the sender saves SENDING before the provider is called; a message found
  SENDING at the start (the application stopped meanwhile) becomes FAILED "interrupted while it was being sent", never
  sent again by itself ("Renvoyer" sends it). The message's detail gives its author (`createdBy`). A member's email
  that is not one: the event's reason says so (`email '<x>' is not valid`), no longer `no email address`.
- Communication, step 8a part 2: a channel's problem pauses the channel, not its messages (the provider contract's
  `CHANNEL_PROBLEM`; for smtp: no server, a connect timeout, TLS, the login refused, the sender refused, 421 on a new
  connection, a quota x.4.5). One try per cycle, then waits of 1, 5, 15 and every 60 min; the messages keep their
  attempts and wait until their own expiry; a message or a test accepted lifts the pause; a restart keeps it. Before, a
  refused login was tried by every message (5 attempts each, then FAILED).
- Communication, step 8a part 2: one SMTP connection per cycle (5,000 emails to the local test server in 1.2 s, 8.7 s
  before); a connection lost before the server accepted stays a plain temporary failure. The server's name is checked
  against its TLS certificate; the EHLO name is the sender's domain, no longer this computer's name.
- Communication, step 8b, every channel: a message that left with no answer back (a read timeout once an SMS request
  was written, no answer after an email's final ".") is FAILED "no answer from the provider, check before sending it
  again" and the channel pauses: never sent again by itself (before: tried again, so possibly twice). The SMS gateway's
  answers: key refused, unreachable, a connect timeout, 5xx, 429 (its Retry-After), a wrong address (404 / 405 / 415),
  a redirect, a refusal naming `channel-error-texts`: the channel pauses; a number refused or another 4xx, a 200 with an
  error inside: that SMS FAILED with the gateway's words. A channel set to a provider that does not send it (smtp for
  SMS, http for email) is off with a WARN.
- Communication, step 8b: while messages are due on a channel not paused, or a campaign is still being made, the next
  cycle starts after 5 s instead of communication.cycle-seconds; the New campaign window's estimate follows (about 3
  times the rate of before).
- Communication, step 8c: an SMS gateway that refuses doubles on {messageId} can have a "no answer" tried again
  (`communication.sms.http.retry-no-answer`) instead of FAILED; the email's answer after its final "." is waited about
  60 s (servers check the mail first), the connection's own timeout unchanged; a provider's asked wait (Retry-After)
  never pauses a channel longer than 60 min (24 h before). The message's detail gives a WhatsApp message's template at
  Meta and its values (`providerParams`).
- Communication, step 8d, Meta's error codes: 131049 (Meta limits marketing messages for this person) is FAILED at once
  with "try again after 24 h" (before: tried again after 1 to 60 min, which only used the attempts); 131030 (a number
  not in the allowed list of Meta's test number) FAILED at once with what to do; 132005 (the text too long once filled
  with this member's values) fails that message only, no longer stopping the campaign nor marking the template; 131066
  (Meta's code from February 2027) FAILED at once. 131056 is still tried again later.
- Communication, step 8e: one message never blocks a channel: a message that meets a channel problem waits behind the
  next try (its attempts unused) so another message checks the channel; met again after other messages passed, it is
  FAILED at once ("refused twice by the provider while other messages passed: check its text and values"), no pause.
  WhatsApp values cleaned before sending (tab and line break to a space, more than 4 spaces to one); a value empty once
  cleaned is never sent to Meta (FAILED with the field's name).
- Communication, step 8e: a message is taken for sending in one statement (SENDING only if still PENDING) and an event
  is read with its row locked: two back ends on one database never send one message or process one event twice.
- Communication, step 8e: nothing of an off time is ever sent: when the module starts on after a start with it off (or
  for the first time), the events start from that moment (one line of comm_state written at a start with the module
  off); a back end stopped and started again with the module on keeps catching up.
- Communication, step 8e: a store whose loyalty is the head office's no longer reads, checks nor logs its channel lines
  (one WARN names those written); no messaging line stops a back end any more: communication.enabled, cycle-seconds,
  an unknown provider name and phone-country-code not valid are a WARN and the module or channel off, 60 s, 216.
- Communication, step 8e: no default provider: a channel switched on with no provider line is off with a WARN; test
  works only when written (a WARN at the start, a notice on the Canaux tab and in the New campaign window).
- Communication, step 8e: a proxy's 502, 504 or 524 with no error of the provider inside follows the no-answer rule
  (never sent again by itself); the provider's own error inside still wins.
- Communication, step 8e: a running campaign whose channel is switched off ends STOPPED with "channel <x> off" (its
  waiting messages SKIPPED), no longer DONE; a message of a stopped or cancelled campaign is never left waiting (SKIPPED
  with the campaign's reason, its expiry read first), and sending it again by hand is refused
  (COMM_RESEND_CAMPAIGN_ENDED): the fast 5 s cycle runs only while a message can leave now.
- Communication, step 8e: one WARN per refused template until it clears (not one per sale); a pause going on with a
  provider's wait of less than a minute logs at INFO, not a WARN every cycle. The 403 of the Communication API carries
  a code (COMM_FORBIDDEN). Removed: GET /communication/rules/{id} and /templates/{id} (never called).
- The Warranties page is optional, off by default (`warranty.enabled`, a store only; `docs/modules/warranties.md`):
  off, every `/warranty` endpoint answers 404 {error} and `GET /config` `warrantyEnabled` is false (the frontend shows
  no menu entry, tile, search entry or Roles line); the `warranty` table and its rows stay. On: as 3.2.0. The startup
  summary says "warranties on". The ADMIN and RESPONSIBLE roles keep their warranty permissions.
- "Commandes centrale" (the store's orders to its head office) is optional, off by default (`storeorders.enabled`, a
  store whose goods come from its head office; `docs/modules/store-orders.md`): off, every `/store-order` endpoint answers
  404 {error} and `GET /config` `storeOrdersEnabled` is false; the tables, the orders and the statuses coming down from
  the head office stay. On: as 3.2.0. The startup summary says "store orders on".
- Store orders: a head office that answers 404 on `/ho/orders` (it takes no store orders: `headoffice.storeorders.post`
  not set there) is now a 409 `{error, code: HEAD_OFFICE_NO_STORE_ORDERS}` naming that line, on the variants and on the
  send (it was a 503 "cannot be reached ... (HTTP 404)"); the order stays a draft.

### Removed
- The page Vendor balance (store and head office), back end: `GET /purchase-header/vendor-balance`,
  `VendorBalanceSummaryDTO`, `PurchaseHeaderRepository.getVendorBalanceSummary`, `PurchaseHeaderService`'s method; the
  permissions `read:vendor-balance` (ADMIN and RESPONSIBLE of a new store, `AppRoleAPI`'s list) and
  `read:admin-headoffice-vendor-balance` (head office ADMIN) are no longer given. ZS Retail handles no payments or
  finance. Vendors, purchases (their paid amount included) and purchase invoices are unchanged. A role row left with one
  of them is harmless (nothing reads it, the Roles page neither shows nor counts it); `update.sql` deletes it.

### Fixes
- Communication, step 8d: the default WhatsApp API version is v26.0, the newest on Meta's versions page; step 8c had
  v27.0, a version Meta has not published.
- A new 3.3.0 database got no `loyalty_member` table: `message_consent`'s definition said `bit default 0 not null` and
  Hibernate adds `not null` to a column not nullable, so SQL Server refused the CREATE TABLE (`not null not null`, a WARN
  only) and the links of `loyalty_member`, `loyalty_transaction` and `sales_header` to it. The definition is now `bit
  default 0` (still not null). A database upgraded by `update.sql` was not touched. New guard
  `ColumnDefinitionsGuardTest`: no column definition of an entity says `not null` where Hibernate adds it.

### DB script
- `db/3.3.0/update.sql`: the tables `comm_event` (what happened) and `comm_message` (what to send), every text column
  nvarchar, with their unique dedup keys and queue indexes; APP_VERSION 3.3.0. Step 2: the table `comm_state` (the
  activation instant, the finders' cursors) and the index `ix_comm_event_source`; run the script again on a database
  that ran its step 1 version. Step 3: the tables `comm_template` and `comm_rule`. Step 5: `loyalty_member` gains
  `message_consent` (bit, not null, default 0: every existing member without consent), `message_consent_at`,
  `message_consent_by`, on a store and on a head office alike. Step 7: the table `comm_campaign` and
  `comm_message.campaign_id` with the index `ix_comm_message_campaign`; run the script again on a database that ran an
  earlier version of it. Step 8a: `comm_message.redirected_to` (nvarchar(255), the test-recipient mode). Step 8a part
  2: the table `comm_channel_state` (a channel's pause and measured speed, one row per channel). Step 8b:
  `comm_message.send_ref` (varchar(40), our reference given to the provider as {messageId}). Step 8c:
  `comm_template.provider_language`, `provider_parameter_format`, `provider_problem`, `provider_problem_at`;
  `comm_campaign.provider_template`, `stop_reason`; `comm_message.provider_params` (nvarchar(max)), all nullable.
  13) the permissions `read:vendor-balance` and `read:admin-headoffice-vendor-balance` deleted from
  `app_role_permission` (every database); 14) a store whose `warranty` table has rows prints "Warranties exist: add
  warranty.enabled=true to this store's file." (nothing changed). Both may run again.
  15) a store whose `hol_order` table has rows prints "Store orders exist: add storeorders.enabled=true to this store's
  file." (nothing changed; may run again).

### Config
- `communication.enabled` (store and head office): `true` turns the module on; absent, empty or `false` (core's
  `application.properties`): off; any other value stops the start. No customer file names it.
- `communication.cycle-seconds` (step 2): seconds between two cycles, absent or empty 60, a whole number of at least
  1 (anything else stops the start). Written in core's `application.properties` since step 3.
- Step 3: `communication.whatsapp.enabled`, `communication.sms.enabled`, `communication.email.enabled` (absent or
  empty false, never a refused start), `communication.<channel>.provider` (absent or empty `test`; an unknown name stops
  the start), `communication.phone-country-code` (absent or empty 216). No customer file names them.
- Step 8a, all optional with their default in core's `application.properties`: `communication.email.smtp.host` (empty),
  `communication.email.smtp.port` (587), `communication.email.smtp.security` (starttls; none, starttls, ssl),
  `communication.email.smtp.username` (empty), `communication.email.smtp.password` (empty; only in the outside file),
  `communication.email.smtp.timeout-seconds` (15), `communication.email.from-address` (empty),
  `communication.email.from-name` (empty), `communication.test-recipient.phone` (empty),
  `communication.test-recipient.email` (empty); `communication.email.provider` accepts `smtp`. A value not valid is a
  WARN and its channel off, never a refused start. No customer file names them.
- Step 8b, all optional with their default in core's `application.properties`: `communication.sms.http.url` (empty),
  `.method` (GET), `.body` (query), `.json-template` (empty), `.key` (empty; only in the outside file), `.username`
  (empty), `.password` (empty; only in the outside file), `.sender` (empty), `.phone-format` (with-plus),
  `.unicode-values` (true,false), `.connect-timeout-seconds` (10), `.read-timeout-seconds` (30), `.accepted-status`
  (200-299), `.accepted-field`, `.accepted-value`, `.accepted-text`, `.id-field`, `.id-regex`, `.error-field`,
  `.channel-error-texts` (all empty); one line per field and per header (`communication.sms.http.field.<name>`,
  `.header.<Name>`, no default); `communication.sms.provider` accepts `http`. No customer file names them.
- Step 8e: `communication.<channel>.provider` has no default any more (empty in core's `application.properties`; it
  was `test`): write `smtp`, `http`, `meta` or `test`. A wrong value of `communication.enabled`, `cycle-seconds`, a
  provider or `phone-country-code` no longer stops the start. A store whose loyalty is the head office's reads only
  `communication.enabled` and `cycle-seconds`.
- Step 8c, all optional with their default in core's `application.properties`: `communication.sms.http.retry-no-answer`
  (false); `communication.whatsapp.meta.url` (https://graph.facebook.com), `.api-version` (v26.0), `.phone-number-id`
  (empty), `.token` (empty; only in the outside file), `.token-header` (Authorization), `.token-prefix` (Bearer),
  `.connect-timeout-seconds` (10), `.read-timeout-seconds` (30), `.channel-codes`, `.retry-codes`, `.message-codes`,
  `.template-codes` (empty: Meta error codes added to a family); `communication.whatsapp.provider` accepts `meta`. No
  customer file names them.
- `warranty.enabled` (a store only): `true` keeps the Warranties page; absent or `false` (the store type file says
  `false`): off. Any other value stops the start, and `true` on a head office too (as `rfid.enabled`). Written `true`
  in the dev, rehearsal and happyness-from-scratch store files (and the local ones); commented in
  `configs/machine-model.properties`. No customer file names it.
- `storeorders.enabled` (a store whose goods come from its head office): `true` keeps "Commandes centrale"; absent or
  `false` (the store type file says `false`): off. Any other value stops the start, and `true` on any other installation
  (a head office included) too. Written `true` in `configs/customers/zen-store.properties` (and the local ZEN store);
  commented in `configs/machine-model.properties`. The Happyness and dev stores have no line.

## 3.2.0 — in progress (branch `release/3.2.0`)

### Before deployment
- A database at 3.1.2: `db/3.2.0/update.sql`, then the 3.2.0 WAR (`AppVersionGuard`). The script stops, changing
  nothing, while APP_VERSION is not 3.1.2 or 3.2.0; it may run again.
- After it, Ticket Restaurant and Chèque Cadeau have no type (the admin page shows "-") and keep their code, name,
  active switch, order, N° titre and its length; the four settings `PAYMENT_METHOD_*_TITLE_NUMBER_LENGTH` are gone
  (each length is on its method). `payment_method` has a filtered index: a statement typed by hand in `sqlcmd` on that
  table needs `sqlcmd -I` (SSMS and the application have the options on).
- Back to 3.1.2 on a converted database (dev databases shared with 3.1.2 fixes): 3.1.2 refuses to start while
  APP_VERSION says 3.2.0 (`AppVersionGuard`, as for any version). With APP_VERSION set back to 3.1.2 by hand it starts
  and sells (tried on a throwaway database): Hibernate fails, quietly, to put back its unique constraint on
  `payment_method.type` (two NULLs); the till and the server no longer check the length of the N° titre of Ticket
  Restaurant and Chèque Cadeau (3.1.2 reads it by type); 3.1.2 recreates the four settings at 7, so a cheque or traite
  length other than 7 is 7 for 3.1.2. Started again, 3.2.0 puts back what it needs (the constraint dropped again, the
  settings deleted); a method without a length then takes the 7 of the recreated setting (a length set is kept).
- Head office and stores: a session copy from a store before 3.2.0 (or sent before this version) holds no scanned-tickets
  values; when it declared a scanned-tickets method, the head office shows "—" for its differences. No session is sent
  again for them: the store sends a session again only when it changes (a CLOSED session verified after the upgrade
  arrives with them). No production session has scanned tickets before 3.2.0.
- Table management: a customer that had `TABLE_MANAGEMENT_ENABLED` true in General setup adds
  `pos.table-management.enabled=true` and its `pos.table-management.table-count` to its installation file (the script
  prints a warning for such a database; none of the current customers, pos_franchise_customer had false / 10).
- The Journal's own right (`read:day-journal`): run `db/3.2.0/update.sql` (step 20) before the 3.2.0 WAR starts, else
  the roles of before get 403 on the Journal until it runs (it gives the right to every role holding
  `read:admin-sessions-history`).
- The roles' writes (Fixes, "`/app-roles`"): ADMIN of a store gets `write:admin-roles` and `delete:admin-roles` at its
  first start if it lacks them; a custom role that creates, changes or deletes roles needs them ticked on the Roles page
  (its `read:admin-roles` alone now only reads the page).

### Features
- "Caisse en direct" (`docs/modules/cash-sessions.md`, "Caisse en direct"): `GET /cashier-session/live` (`store.livecash`),
  read only, 403 without `read:admin-sessions-history`, no amount without "Voir montants session". The day (open
  sessions, the Journal's tickets and sales of today, the cash expected in the open drawers); each active POS machine
  with its open sessions and its latest session when fermée and not clôturée (whatever its date), then each open session
  without one; per open session its cashier, times, opening, tickets, sales, last ticket, cash movements, expected cash and
  "À surveiller" (`CashWatch.perSession`). Grouped queries only, 20 reads per call whatever the number of sessions.
  Nothing stored, no script. Tests: `LiveCashTest` (5).

### Enhancements
- The expected cash of a drawer is one computation, `CashierSessionService.expectedCash` (the closing, the ticket X, the
  session details, Caisse en direct), its sums read in SQL (`ExpectedCashRepository`, `SqlExpectedCashSums`: three
  grouped queries) instead of every ticket and then its payments, one query each; same rules, same result (checked
  against the stored `real_cash` of `pos_franchise_customer`: 45 of 45). Tests: `store.support.InMemoryExpectedCash` in the
  four classes that build the service by hand.
- `/cashier-session` closed further (`docs/modules/cash-sessions.md`, "Amounts hidden and the Journal's right"): the eight
  generic endpoints of `_BaseController` (GET `/`, `/{id}`, `/findByField`, `/{id}/exists`, `/count`, POST, PUT, DELETE)
  answer 403 to anyone and touch nothing (they sent `realCash` and the counts to any logged user and could create,
  change or delete a session; nothing called them). `/history` and `/{id}/details` answer 403 without
  `read:admin-sessions-history` (the till never calls them). Écarts de caisse: without "Voir montants session" the écart
  d'ouverture of an OPENED or CLOSED session is not sent, not summed (`openingGapHidden`, `hiddenOpeningGaps`, "******"
  in the Excel and a line in its summary) and no reason to list the session, as the hidden fermeture difference. Tests:
  `CashierSessionEndpointsTest` (3, MockMvc), `CashDifferencesTest.openingGapHidden`.
- Session amounts on the server and the Journal's own right (`docs/modules/cash-sessions.md`, "Amounts hidden and the
  Journal's right"). Without "Voir montants session" (`read:view-session-amounts`, one rule `SessionAmounts`, also
  used by Écarts de caisse), a session OPENED or CLOSED is sent without the amounts that enter or reveal its expected
  cash: the Sessions list (opening cash, the cashier's count, total sales, returns, differences, écart d'ouverture; an
  amount filter then finds only TERMINATED sessions), the session details (also the amounts per method, cash movements,
  opening float; tickets, returns and payment documents sent empty) and the session ticket X / Z (403, except to the
  session's own cashier: the till's ticket Z at the fermeture). Counts stay, TERMINATED sessions are unchanged, a user
  with the right gets the same answers (`amountsHidden` only sent when true). Before, the front masked part of it and
  the server sent everything. The Journal (`/store-days`, `/day-journal`, their Excel, `/store-report-ticket/x` and
  `/z`) needs `read:day-journal` ("Voir le Journal"), 403 without it, never masked; seeded on ADMIN and RESPONSIBLE,
  listed on the Roles page beside the Sessions' right. Tests: `SessionAmountsTest` (8), `DayJournalRightScriptTest` (2),
  one assertion more in `ZZDataInitializerRolesTest`.
- Écarts de caisse, step C: `watch` / `watchTotal` in `GET /cash-differences` and the Excel's sheet "À surveiller":
  per cashier of the period's sessions (the switch has no effect), tickets, cancelled tickets, returns, discounts and
  their MANUAL part, dépenses, prélèvements, refused authorisations, each from the Journal's / X / Z's definition,
  grouped queries. Without `read:view-session-amounts` the returns, dépenses and prélèvements amounts of a session not
  clôturée are hidden (counts kept). "Par caissier" lists every cashier of the period. Nothing stored, no DB script.
- Écarts de caisse: `showPending` on `GET /cash-differences` and `/excel` (default false): a session only waiting for
  its clôture is no longer listed (a store without clôture saw every session); with another reason it stays, with its
  remark. Without `read:view-session-amounts` a hidden fermeture difference is no reason then. The counts of waiting
  sessions and every sum stay the period's (`docs/modules/cash-sessions.md`, "Cash differences").
- The differences, step B (`docs/modules/cash-sessions.md`, "Cash differences"): `GET /cash-differences` and
  `/cash-differences/excel` (store only, `store.cashdifference`), every session of a period (default the current month;
  POS machine, cashier) with a fermeture or clôture difference, an écart d'ouverture, an opening without the previous
  session clôturée or still waiting for its clôture, paged newest first, and the summary of the whole period per
  cashier (signed totals and the shortages alone). Read only, nothing stored. The right `read:admin-sessions-history`
  checked by the endpoint (403); without `read:view-session-amounts` the fermeture's difference of a session not
  clôturée is not sent nor summed. The numbers come from `SessionFiguresService`, now also the Sessions list's
  (`/cashier-session/history`): one query per kind for the page's sessions instead of 5 to 6 per session; the list's
  numbers do not change (tests: the loader equals the session details, with scanned tickets and cash movements).
- Vocabulary of the two session steps (labels only, `docs/modules/cash-sessions.md`, "Vocabulary"): the cashier
  closes the session ("Fermer" / "Fermée", CLOSED), the responsible does the final closing ("Clôturer" / "Clôturée",
  TERMINATED; English "Final closing" / "Finally closed"). The server's English texts of `PREVIOUS_SESSION_NOT_VERIFIED`,
  `CLOSING_WITHDRAWAL_REQUIRED`, the "closed before its final closing" and "finally closed" refusals; the Journal Excel's
  statuses "Ouverte / Fermée / Clôturée" and the column "Fermeture" of the store ticket sheet; the description of the
  setting `VERIFY_PREVIOUS_SESSION_BEFORE_OPENING` for a new database (an existing row keeps its text: the initializer
  only inserts). No key, enum, database value, permission key or endpoint changes.
- The differences, step A (`docs/modules/cash-sessions.md`, "The previous session not verified"): the previous
  session of the drawer (the opening proposal's rule) closed and not verified. Store setting
  `VERIFY_PREVIOUS_SESSION_BEFORE_OPENING` (off): on, `openSession` refuses with 409 `PREVIOUS_SESSION_NOT_VERIFIED`
  (session, posMachine), after the POS machine's rules; off, nothing refused. Either way the new session keeps the fact
  (`cashier_session_opening_unverified`); `GET /cashier-session/opening-proposal` answers `unverifiedPrevious` and
  `verifyPreviousRequired`; the session's details `openingUnverified`. Tests: `DrawerHandoverTest` (+4).
- The opening amount (`docs/modules/cash-sessions.md`, "The drawer from one session to the next"): the verification
  of a closed session requires `drawerWithdrawal {choice: ALL | NONE | AMOUNT, amount}` ("Retrait du tiroir", 400
  `CLOSING_WITHDRAWAL_*` without or out of range, the session unchanged), on the cash the responsible counted; kept in
  `cashier_session_closing_withdrawal` with a slip number when something was taken; outside the expected cash. The next
  opening on the same drawer (the POS machine or the cashier, by `CASH_DRAWER_OWNER`) gets the amount left of the most
  recent closed session only, when verified with something left: `GET /cashier-session/opening-proposal`, then
  `cashier_session_opening_float` (the float, its source, the écart d'ouverture). Session details, tickets X / Z (session
  and store), the Journal's day (type `PRELEVEMENT_CLOTURE`, not in the in / out totals; `openingFloats`, its Excel) and
  the sessions list (`openingGap`) show them. Tests: `DrawerHandoverTest` (8).
- Payment methods, step 1 (model and conversion; `docs/backend.md`, "Payment methods 3.2.0"):
  `PaymentMethod.type` nullable, one row per type kept by the filtered unique index `ux_payment_method_type` (not a JPA
  constraint any more); `PaymentMethodType` without `TICKET_RESTAURANT` and `CHEQUE_CADEAU` (8 values); new
  `PaymentMethod.behaviour` (`PaymentMethodBehaviour`: `AMOUNT`, every method; `SCANNED_TICKETS` comes with step 3) and
  `PaymentMethod.titleNumberLength`, which the sale and the payment change check instead of the setting of the type
  (`SalesHeaderService.validateAdditionalPaymentFields`; null or 0: any length). `PaymentMethodsUpgrade` runs at each
  start, before any JPA read of the table, the same six statements as the script. A new database is seeded with the
  eight fixed methods only (no Ticket Restaurant or Chèque Cadeau), Client Chèque and Client Traite with the length 7 of
  before; the seed still runs on an empty table only, so a converted row is never recreated or retyped. Tests:
  `PaymentMethodsUpgradeTest`, `ZZDataInitializerPaymentMethodsTest`, `SalesTitleNumberLengthTest`; the statements run
  on a throwaway database (a 3.1.2 one with both rows and payments on them, a second run, a new one, a 3.1.2 start in
  between).
- Payment methods, step 2 (the admin adds and edits methods; `docs/backend.md`, "Payment methods 3.2.0, step 2"):
  POST / PUT / DELETE `/payment-method` need `write:admin-payment-methods` (403), the reads stay open. A created method
  has no type and the behaviour `AMOUNT`; an update never changes the type or the behaviour, and the switches only on a
  method without type (the N° titre length on every method); the code is unique; refusals answer 400 (deletion 409) with
  `{error, reason}`. A fixed method, or one used by a payment, a payment change or a session count, is not deleted
  (switched off). New `PaymentMethod.askTitleNumber`: the N° titre off / optional / required; its length checked on a
  N° titre given, optional or required, and kept by a payment change. Tests: `PaymentMethodServiceTest`,
  `PaymentMethodAPITest`, `SessionExportMethodWithoutTypeTest`, a method without type in the X/Z, journal and head
  office consolidation tests.
- Payment methods, step 3 (accepted tickets and the barcode parser; `docs/backend.md`, "Payment methods 3.2.0, step 3"):
  entity `AcceptedTicket` (table `accepted_ticket`): issuer, ticket code (the barcode's prefix), deduction %, validity
  in months after the printed year, barcode layout (`BarcodeLayout`), active; only under a method of behaviour
  `SCANNED_TICKETS`; two overlapping codes of one barcode length refused (any method, active or not).
  `TicketBarcodeParser` reads a barcode at a date: issuer, face value, year, serial, valid until, value counted, and a
  status (`OK`, `NOT_DIGITS`, `UNKNOWN_TICKET`, `WRONG_LENGTH`, `OTHER_METHOD`, `LINE_INACTIVE`, `EXPIRED`).
  `/payment-method/{id}/tickets`: list, add, edit, delete, `common?kind=MEAL|GIFT` (the common issuers, inactive),
  `test?barcode=` (nothing stored); `/payment-method/ticket-counts`. The behaviour is chosen when a method is created and
  changes only without type, payment or line; a method with lines is not deleted. A scanned-tickets method cannot pay
  yet (sale, split bill, payment change refused until step 5). New store: two inactive scanned-tickets methods (Ticket
  Restaurant, Chèque Cadeau) with the twelve common issuers, inactive; an existing database gets nothing.
- Payment methods, step 7 (`docs/modules/cash-sessions.md`, "Scanned tickets taken"): the scanned tickets taken,
  read-only: `GET /scanned-tickets` (filters: period, issuer, payment method, cashier; a barcode, whole or its last
  digits, leaves the period out; server paging; the totals of the filtered result), `/scanned-tickets/export` (every
  row, 20,000 at most), `/scanned-tickets/issuers`. New permission `read:admin-scanned-tickets` (403 without it): in
  ADMIN's set, given to ADMIN at every start of a store, RESPONSIBLE on a new database. The split bill's payment gaps are
  confirmed and stay open (`docs/roadmap/open-points.md`). Tests: `ScannedTicketsHistoryServiceTest`,
  `ZZDataInitializerRolesTest`.
- Payment methods, step 6 polish: `GET /cashier-session/current/payment-methods` (the open session's methods, switched
  off ones included, no amount) for the closing window's rows; the head office shows a scanned-tickets row (known by
  its own method's code) with the declared face total and tickets and no difference (sending the expected values is
  for later). Tests: `ScannedTicketsClosingTest`, `ConsolidatedSalesServiceTest`.
- Payment methods, step 6 (`docs/modules/cash-sessions.md`, "Scanned tickets"): a scanned-tickets method is declared at
  closing as a number of tickets and a face total, in the existing count row (quantity = tickets, amount = line total
  = face total; `CashierSessionService.countLineTotal`; no new column), at the cashier's closing and the responsible's
  verification (`count` beside `amount`). Expected = the session's tickets (`ScannedTicketsSummary`,
  `ScannedTicketPaymentRepository.findByCashierSession`). The session's details give the face total, the net and the
  numbers of tickets; the tickets X / Z (session and store) check the method on its face total and number of tickets
  (`ControlLine.scanned`, `expectedCount`, `countedCount`, `countDifference`) and add a block per method
  (`scannedTickets`: tickets, face total, deduction, excess kept, net, per issuer); PAIEMENTS unchanged (the net). The
  declared closing ticket gives the number of tickets (`PaymentMethodAmount.ticketsCount`). The cash check at closing
  still compares the cash only. Tests: `ScannedTicketsClosingTest`.
- Payment methods, step 5 (the till's scan card is the front's; `docs/backend.md`, "Payment methods 3.2.0, step 5"): a
  card on a terminal (Client TPE) asks its slip number, optional (the N° titre, `askTitleNumber`): the seed sets it on a
  new database, `PaymentMethodsUpgrade` (a tenth statement) and `db/3.2.0/update.sql` (step 9) on an existing one, only
  where `ask_title_number` is empty (a fixed method's switches are not the admin's). Tests: `PaymentMethodsUpgradeTest`,
  `ZZDataInitializerPaymentMethodsTest`.
- Payment methods, step 4 (the sale path of scanned tickets; `docs/backend.md`, "Payment methods 3.2.0, step 4"): a sale
  paid with a scanned-tickets method: the till sends the barcodes, the server reads and counts each ticket (counted = face
  value - deduction, applied = what is left to pay at most, the excess kept by the store, tickets before cash, no change
  from tickets): one payment per ticket (title number = the barcode) and a `ScannedTicketPayment` with the copies of the
  sale. Refused, with the whole sale and a French message naming the barcode: unknown, another method, switched off, wrong
  length, not digits, expired, twice in the sale, used by another sale (its number and date), nothing left to pay; two
  tills at once: the database decides. `GET /payment-method/{id}/tickets/check` (the till's check, ALREADY_USED with the
  sale, session and cashier). Split bill and payment change refuse scanned tickets. A line that paid sales is not deleted.
  A return of a ticket paid with scanned tickets is refused in cash (return voucher only). Tests:
  `ScannedTicketSaleTest`, the NAV simulation of 12.000 paid with two Servimax tickets.
- Payment methods, step 3b (`docs/backend.md`, "Payment methods 3.2.0, step 3b"): the cash and return voucher settings
  shown on their method's card (`GET / PUT /payment-method/{id}/settings`, the payment methods' right, the values still in
  `general_setup`). `PaymentMethod.sendToErp` replaces `ERP_SKIP_CHEQUE_PAYMENTS` in the payment export (never the return
  voucher). A refusal carries its details (the ticket overlapped). `GET /payment-method/{id}/behaviour-locked`;
  `ticket-counts` gives total and active. Tests: `SessionExportNavSimulationTest` (NAV sync simulated: an added method
  sent and not sent, a class refused then retried, cheque and voucher, payment changes), `DynamicsNavPaymentLineTest`.
- Head office sessions, scanned tickets: the session copy gains one optional field, `scannedTickets`
  (`SessionScannedCopyDTO`: per scanned-tickets method of the session, `paymentMethodCode`, `ticketCount`,
  `faceTotal`, `netTotal`, the values of the store's session details; a method declared at the closing without a
  ticket: zeros). The head office stores them (`HoSessionScanned`, table `ho_session_scanned`, replaced with the
  session) and applies the store's rule: its sessions list adds face - net to the system side, its details check a
  scanned-tickets row face against face and tickets against tickets (the net beside). A copy without the field (a store
  before 3.2.0, or a session sent before) that declared a scanned-tickets method shows "—" (no difference) in the list
  and the details, never a figure. Tests: `SalesCopyMapperTest.sessionScannedTickets`, `ConsolidatedSalesServiceTest`
  (`scannedTicketsChecked`, `scannedTicketsDeclaredNoDifference`).
- Sessions dashboard removed (`SessionDashboard.vue`, in no menu; `/admin/sessions` and `/responsible/sessions` open the
  Sessions page): `GET /cashier-session/dashboard` and `CashierSessionService.getSessionDashboard` removed (it read
  every session of the store, several queries each). Its permissions `read:admin-sessions`, `read:responsible-sessions`
  and `write:responsible-sessions` (no endpoint, route or menu checked them) are removed: from the roles of a new
  database (`ZZDataInitializer`), from the Roles page's list (`AppRoleAPI`) and from the existing roles (DB script, step
  12); a start never gives them back. The Sessions page and its verification form keep `read:admin-sessions-history`
  and `read:verify-session`. Test: `ZZDataInitializerRolesTest.sessionsDashboardPermissionsGone`.
- POS machines, step 1 of 5 (`docs/modules/pos-machines.md`): the POS machine (table `pos_machine`, 3.1.0) exists on
  every store, with or without RFID. `PosMachine`, `PosMachineRepository`, `PosMachineService`, `PosMachineAPI` moved
  from `store.rfid` to `store.posmachine` and lost `@ConditionalOnInstallation(Installation.RFID)`; new
  `PosMachineException` (INVALID 400, NOT_FOUND 404, the same `{error, reason}` body and messages as before) and
  `PosMachineAddresses` (the address rules; `RfidAddresses` keeps them for RFID with its own exception). The machine's
  reader stays RFID's: the service takes the RFID reader repository when it exists (RFID on: as in 3.1.0); without RFID
  a reader sent is ignored, a new machine has none and a machine saved again keeps the one it has. New
  `GET /pos-machine/my-machine` (any logged user, every store): the address seen and the machine recorded there
  (`MyPosMachine`); `/rfid/my-machine` and every RFID endpoint unchanged. The page's permission keeps its key
  `read:admin-rfid-pos-machines`: it leaves `RFID_ADMIN_PERMISSIONS` for `POS_MACHINES_ADMIN_PERMISSIONS`, in ADMIN's
  set of a new store and given to ADMIN at every start of a store (an RFID store's ADMIN has it already: nothing saved),
  never on a head office; `AppRoleAPI` lists it apart from RFID. Head office untouched; selling unchanged. Tests:
  `PosMachineServiceTest`, `PosMachineAPITest` (with and without RFID, my-machine), `PosMachineAddressesTest`,
  `RfidBeansTest.posMachinesWithoutRfid`, `ZZDataInitializerRolesTest.posMachinesPageGivenToAdmin`;
  `installation-beans.txt`: `PosMachineAPI` and `PosMachineService` no longer decided (`decided 110`, `store, RFID on | 12`).
- POS machines, step 2, part A (`docs/modules/pos-machines.md`, "The session's POS machine"): a session keeps the POS
  machine registered at the address of its opening request (`openSession(cashier, openingCash, remoteAddress)`; none
  from a PC not registered; active or not, it is information), in the store table `cashier_session_pos_machine`
  (`SessionPosMachine`, the session's id as key, the link to the machine; `SessionPosMachineService`): core's
  `CashierSession`, the head office and the session copies unchanged. The sales and returns get it through their
  session; nothing added on them. Shown by `GET /cashier-session/history` (`posMachineName`, filter `posMachineId`),
  `/{id}/details` (`session.posMachineName`), `/{id}/report-ticket` (`posMachineName`), the store ticket's
  `sessions[].posMachineName`, `GET /sales-header/history` (`posMachineName`, filter `posMachineId`, also on
  `/history/export`) and `GET /return-header/history` (`posMachineName`); the names of a page in one query, the filter a
  subquery on the link table. A POS machine with sessions cannot be deleted (400 `POS_MACHINE_HAS_SESSIONS`,
  "deactivate it"). Every refusal of the POS machines page gains `code` and `params` (`PosMachineException`), which the
  front shows in the language of the screen; the English `error` stays. Tests: `CashierSessionPosMachineTest`,
  `PosMachineServiceTest.codes` / `.deleteWithSessions`, `PosMachineAPITest.deleteWithSessions`.
- POS machines, step 2, part B (`docs/modules/pos-machines.md`, "The drawer belongs to"): one store choice,
  `CASH_DRAWER_OWNER` (below). `CASHIER` (the default) refuses nothing, as before. `POS_MACHINE`, fixed rules: a session
  opens only from a registered, active POS machine (409 `POS_MACHINE_NOT_REGISTERED` with the address the server sees,
  `POS_MACHINE_INACTIVE`), one open session per machine (409 `POS_MACHINE_IN_USE` naming the cashier); selling, putting
  on hold and returns only from the session's machine, its current address (409 `OTHER_POS_MACHINE` with the machine's
  name), checked by one store `HandlerInterceptor`, `PosMachineSellingGuard`, on `/sales-header/**` and
  `/return-header/**` before the controller: the sale and return code is not touched; every write endpoint of the two
  controllers is classed restricted or not (`PosMachineSellingGuardTest` fails on one not classed); closing and verifying
  are never restricted (`CashierSessionAPI`, outside the guard); the choice does not change while a session is open
  (`CashDrawerSettingCheck`, 400 `CASH_DRAWER_OWNER_SESSIONS_OPEN`) and a machine with an open session is not deactivated
  (400 `POS_MACHINE_OPEN_SESSION`). New `GET /cashier-session/current/pos-machine` (`TillPosMachine`: the drawer, the
  address, the session's machine, blocked) for the till. Core: `PUT /general-setup/{id}` answers a refusal that carries a
  code (`core.exception.CodedRefusal`) with `{error, code, params}`; other refusals unchanged. A reverse proxy is not
  supported with `POS_MACHINE`. Tests: `PosMachineSellingGuardTest`, `CashDrawerSettingCheckTest`,
  `GeneralSetupCodedRefusalTest`, `CashierSessionPosMachineTest` (rules 1, 2, the till's question),
  `PosMachineServiceTest.deactivateWithOpenSession`.
- POS machines, step 3 (`docs/modules/pos-machines.md`, "The day per POS machine"): with `CASH_DRAWER_OWNER` =
  `POS_MACHINE` the store ticket X / Z (`GET /cashier-session/store-report-ticket/x`, `/z`) carries `posMachines`: the
  sessions grouped per POS machine (by name, the sessions without one last, `posMachineId` null), each group with the
  ticket's blocks over its sessions (sales, returns, net, payments, float, control, scanned tickets), added up from the
  session tickets already built (no query per group); the store's blocks are unchanged. With `CASHIER` the field is
  absent and the answer is the one of before. Both endpoints take `posMachineId`: the same ticket over that machine's
  sessions, `posMachineId` / `posMachineName` in its header (404 for an unknown machine or one without a session that
  day). The day's Excel (`GET /cashier-session/day-journal/excel`) gains a sheet "Postes de caisse" with the same
  subtotals (the X on today, the Z on another day, as the page; `StoreReportService.dayTicketByMachine`); the journal
  sheet is unchanged. Nothing at the head office, on the sale receipt, in the amounts or the closing. Tests:
  `StoreReportServiceTest` (CASHIER unchanged, the groups and their subtotals adding up to the store, the X and Z of one
  machine, the 404s, the Excel sheet).
- POS machines, step 4 (`docs/modules/pos-machines.md`, "The users of a POS machine"): each machine has "Tous les
  utilisateurs" (default, every existing machine) or "Seulement" with its users (`PosMachine.usersRestricted`,
  `allowedUserIds`, table `pos_machine_user`). With `CASH_DRAWER_OWNER` = `POS_MACHINE`, a session opens on a
  "Seulement" machine only for a listed, active user: 409 `POS_MACHINE_USER_NOT_ALLOWED` (name), checked after rule 1 and
  before rule 2, at the opening only (a user removed keeps the open session; closing and verifying unrestricted; the admin
  too). A machine whose listed users all left opens for nobody. With `CASHIER` the list is information only. Saving:
  "Seulement" with no active user is refused (400 `POS_MACHINE_USERS_REQUIRED`, name); a list sent keeps only existing,
  active users; a field not sent keeps the machine's value, so no save (a rename included) turns "Seulement" into "Tous";
  "Tous" keeps no list. No foreign key to `user_account` (core deletes a user and knows no store table). Tests:
  `CashierSessionPosMachineTest` (+7).
- POS machines, step 5, cash movements (`docs/modules/cash-sessions.md`, "Cash movements"): `POST /cash-movement`
  (`store.cashmovement`) records PRELEVEMENT / DEPENSE (note required) / APPORT on the logged user's own open session
  (amount above 0 to the millime; never edited or deleted; numbered `<session>-Mnn`; who did it and who authorised it).
  The sixth till action `CASH_MOVEMENT` (`till:cash-movement`, checked on the request by
  `TillRightsGuard.checkCashMovement`: the role or a badge grant, logged as the others); with the drawer of the POS
  machine, refused from another PC as a sale (`PosMachineSellingGuard`, 409). The expected cash
  (`calculateRealCash`) adds the apports and subtracts the prélèvements and the dépenses; the sessions list's
  differences and the head office's follow. Session ticket X / Z, store ticket X / Z (store, one POS machine, groups):
  the block `cashMovements` (absent without any). The Journal's day: the movements by their own time and their totals
  (`DayJournalDTO.cashMovements`), never journal lines; a day with only a movement has a journal; its Excel a sheet
  "Mouvements de caisse", "Postes de caisse" columns Apports / Prélèvements / Dépenses. Session details:
  `cashMovements`. Head office: the session copy's optional `cashMovements {inTotal, outTotal}`
  (`SessionCashMovementsCopyDTO`, `ho_session.cash_movements_in/out`); a copy without it counts none. Nothing to the
  ERP (the session export sends the payments only). Rights: ADMIN and RESPONSIBLE of a new store (never POS_USER),
  ADMIN at each start; `BadgePermission.STEP_C` keeps the step C seed and its migration at the five. Tests:
  `CashMovementTest` (10) and one each in `DayJournalServiceTest`, `SalesCopyMapperTest`,
  `ConsolidatedSalesServiceTest`, `ZZDataInitializerRolesTest`; `PosMachineSellingGuardTest` classes the endpoint.

### Fixes
- `/app-roles`: POST, PUT and DELETE checked no right, so any logged user (a cashier's token) created, changed or deleted
  a role and could give their own role every permission. POST and PUT now need `write:admin-roles`, DELETE
  `delete:admin-roles`, on a head office `read:admin-headoffice-roles` (its page's one key), else 403 (`AppRoleAPI`,
  the `UserAccountAPI` style); the reads stay open. ADMIN of a store gets the two keys at each start when missing
  (`ZZDataInitializer.API_CHECKED_ADMIN_PERMISSIONS`); no script. Test: `AppRoleApiAccessTest`.
- The opening amount, after the browser test: the store ticket's "Laissé dans le tiroir" is what is in the drawers at
  the end (each drawer's last answer; it added every session up); the Journal's écarts d'ouverture keep only the
  non-zero ones; `/{id}/details` gives the list's differences (the cash movements were missing) and its `openingGap`
  (used by no screen, print or head office copy). Tests in `DrawerHandoverTest` (+3) and `CashMovementTest` (+1).
- Sessions list (store and head office): "Diff." and "Diff. Resp" rounded to the millime (they were rounded to 2
  decimals, so a 0.005 difference read 0.01); `Quantities.roundAmount`. The OTHER_POS_MACHINE message names the cash
  movements too ("selling, putting a sale on hold, returns and cash movements").
- `POST /cashier-session/close` with a body without `cashCountLines` (the old `{"actualCash": 50, "notes": "..."}`, or
  the till's `{notes}` when its closing window has no row) answered 500 "no transaction is in progress" since 1.8.0: that
  path called the closing from inside `CashierSessionService`, outside its transaction, and the closing's row lock needs
  one. One path now: every body builds the same request (counted lines when sent, `actualCash`, notes, badge grant,
  confirmed difference) for `closeSessionWithCashCount`; the old `closeSession(id, actualCash, notes)` is removed. The
  till's body is read as before. Test: `CloseSessionBodyTest` (the body `{notes}`, the old body, the till's body, every
  closing method transactional).
- Sessions list: "Diff." and "Diff. Resp" of a session with scanned tickets compared the declared face total with the
  net sales (a right count showed deduction + excess, e.g. +3.80): the system side now adds the tickets' face - net
  (`CashierSessionService.scannedFaceGap`), as the details do. Test: `ScannedTicketsClosingTest`. The head office: see
  Enhancements, "Head office sessions, scanned tickets".
- Sale note "Payment via N method(s)": the till no longer saves it (an English text on every sale, 0 methods counted for
  scanned tickets). Older sales keep it in the database; the sale details (store, head office, the invoice's ticket
  window) and the Excel "Notes" column show it empty (front `sale-note.js`). No person types a sale's note (the till's
  automatic texts only; the server's "Split from ..." is kept). A parked sale paid without a note no longer keeps its
  automatic "Pending sale - customer will return" (`SalesHeaderService.completePendingSale`; the till's "Payment via"
  covered it before). Test: `SaleDecimalQuantityTest.parkedTicketNote`.
- Languages: the product has French, English and Arabic only; German and Portuguese removed in 3.2.0 (front files; the
  back end had none). Docs updated.
- A ticket paid only with a method not sent to the ERP (a cheque with `ERP_SKIP_CHEQUE_PAYMENTS`, step 3b a method switched
  off), whose payment was then changed in Tickets history to a method that is sent, never reached the ERP: the rebuild
  made rows only for the tickets that had some. It now makes those of the changed ticket too (never of a split ticket).
- Startup order: `ZZDataInitializer` (`@DependsOn`) and `JdbcCatalogueState` (it asks for the guard first) run after
  `AppVersionGuard`. Before, on a
  head office, `HeadOfficeErpJobs` could create the initializer first, so a database of another version was written
  (this version: payment methods converted, settings deleted) before the guard refused the start. Proved on a store
  database at 3.1.2 (refused, untouched but for Hibernate's new nullable columns); `StartupOrderTest`.

### DB script
- `db/3.2.0/update.sql` step 20, every database: `read:day-journal` given to every role that holds
  `read:admin-sessions-history`, where missing (a second run adds nothing). Run twice on `pos_franchise_customer`
  (2026-11-16): ADMIN and RESPONSIBLE got it, then 0 rows.
- `db/3.2.0/update.sql` step 19, every database: five indexes on foreign keys the Journal, the tickets X / Z and the
  page Écarts de caisse join on, created only when missing: `ix_sales_line_sales_header`, `ix_payment_sales_header`,
  `ix_return_line_return_header`, `ix_return_header_session`, `ix_session_cash_count_session` (a store's table). The
  entities declare them too (Hibernate creates them on a new database). Syntax-checked; run twice on
  pos_franchise_customer (2026-11-16).
- `db/3.2.0/update.sql` step 18, a store: `cashier_session_opening_unverified` (PK the session,
  `fk_cashier_session_opening_unverified_session`, `_previous`). Not yet syntax-checked: SQL Server was stopped.
- `db/3.2.0/update.sql` step 17, a store: `cashier_session_closing_withdrawal` (PK the session,
  `fk_cashier_session_closing_withdrawal_session`, `_done_by`, index on `done_at`) and `cashier_session_opening_float`
  (PK the session, `fk_cashier_session_opening_float_session`, `_source`). Parsed with `SET PARSEONLY ON`, not run.
- `db/3.2.0/update.sql` (version 3.2.0): the unique constraint on `payment_method.type` dropped (name read), the column
  nullable, the filtered unique index `ux_payment_method_type`, the columns `behaviour` and `title_number_length`, then
  in one transaction the four lengths copied to their methods, Ticket Restaurant and Chèque Cadeau without type
  (behaviour `AMOUNT`), `behaviour` filled, the four settings deleted; step 2: the column `ask_title_number` (bit,
  nullable); step 3: the table `accepted_ticket` (in Hibernate's form, its foreign key named
  `fk_accepted_ticket_payment_method` as in the entity); APP_VERSION 3.1.2 -> 3.2.0. The script sets QUOTED_IDENTIFIER
  and the other options itself: plain sqlcmd (no `-I`) runs it (done so on pos_franchise_customer, 2026-11-12, again for
  each step). It accepts a database already at 3.2.0, so one script brings a 3.1.2 database and a 3.2.0 test database
  alike. Step 3b: the column `send_to_erp` and its conversion (the return voucher off, the cheque off when
  `ERP_SKIP_CHEQUE_PAYMENTS` was true, the others on), then the setting deleted (checked on a scratch database with the
  setting true, false and absent, twice each). Step 4: the table `scanned_ticket_payment` (a store: it has `quick_quantity`;
  in Hibernate's form, constraints named as in the entity) and the filtered unique index `ux_scanned_ticket_live_barcode`
  (`live_barcode IS NOT NULL`, also created at each start); the race of two tills proved on a scratch database (the second
  insert waits for the first, then fails on the index). Step 10: the two table management settings deleted
  (`TABLE_MANAGEMENT_ENABLED`, `TABLE_MANAGEMENT_TABLE_COUNT`, store and head office; a PRINT when it was on), also at
  each start (`PaymentMethodsUpgrade.TABLE_MANAGEMENT_SETTINGS`). Step 11, a head office (it has `ho_session`): the
  table `ho_session_scanned` (in Hibernate's form, its foreign key `fk_ho_session_scanned_session` as in the entity);
  Hibernate creates it too at the first start. Step 12, store and head office: the rows of `read:admin-sessions`,
  `read:responsible-sessions` and `write:responsible-sessions` deleted from `app_role_permission` (every role; safe to
  run twice). Step 13, a store (it has `quick_quantity`): `rfid_reader` and `pos_machine` created when missing, as
  `db/3.1.0` made them, then the index `ix_pos_machine_reader` where missing. `db/3.1.0` created them only where
  `ho_store` was missing, but a store database of the single WAR era has an empty `ho_store` (`pos_db_prod`, the
  Happyness stores, `pos_franchise_customer`): there the tables came from Hibernate at a start, without the index.
  Step 14, a store (it has `quick_quantity` and `pos_machine`): the table `cashier_session_pos_machine` (the POS machine
  of each session; in Hibernate's form, its foreign keys named as in the entity) and its index
  `ix_cashier_session_pos_machine_machine`, when missing; Hibernate creates the table at a start too (without the index).
  No data changed. Step 15, a store (`quick_quantity` and `pos_machine`): `pos_machine.users_restricted` (bit NOT NULL,
  default 0, "Tous les utilisateurs" for every existing machine; when Hibernate added it first, nullable, its empty rows
  are set to 0, then the default and NOT NULL) and the table `pos_machine_user` (`pos_machine_id`, `user_account_id`,
  primary key on both, `fk_pos_machine_user_machine` to `pos_machine`, no foreign key to `user_account`). Separate
  batches; parsed with `SET PARSEONLY ON`, not run. Step 16 (POS machines step 5): a store, the table `cash_movement`
  (Hibernate's form: `uk_cash_movement_number`, `fk_cash_movement_session`, `fk_cash_movement_done_by`,
  `fk_cash_movement_authorised_by`, indexes `ix_cash_movement_session`, `ix_cash_movement_moved_at`) and
  `till:cash-movement` given to the roles ADMIN and RESPONSIBLE where missing (a role removed from it gets it back only
  if the script runs again); a head office, `ho_session.cash_movements_in` and `cash_movements_out` (float, nullable).
  Parsed with `SET PARSEONLY ON`, not run.
- `db/3.2.0/update.sql`, release notes: the first 3.2.0 note (IMPROVE), the reorganised store menu (the settings pages
  in the user menu at the top right; Paramètres, Siège and ERP redistributed into Utilisateurs, Achats, Synchronisation).
  Rewritten on each run after the existing `DELETE`; the other notes are still written when the version is closed.

### Config
- `VERIFY_PREVIOUS_SESSION_BEFORE_OPENING` (BOOLEAN, store only, created off at the start): the differences, step A.
- Table management leaves General setup (`docs/modules/table-management.md`): the properties
  `pos.table-management.enabled` (absent: false) and `pos.table-management.table-count` (absent or not a positive number:
  10), read by `AppConfigAPI` into the same `/config` fields; the store type file states the defaults, an installation
  file needs no line. `TABLE_MANAGEMENT_ENABLED` and `TABLE_MANAGEMENT_TABLE_COUNT` no longer created, deleted by the
  script and at startup (they showed on every General setup, a head office's too). Tests: `AppConfigAPITest`,
  `PaymentMethodsUpgradeTest`, `HeadOfficeStockKeyTest`; `configuration-keys.txt` gains the two keys (keys 68).
- General setup: `ERP_SKIP_CHEQUE_PAYMENTS` removed (no longer created, converted to `send_to_erp` and deleted).
- General setup: `PAYMENT_METHOD_CLIENT_CHEQUE_TITLE_NUMBER_LENGTH`, `PAYMENT_METHOD_TICKET_RESTAURANT_TITLE_NUMBER_LENGTH`,
  `PAYMENT_METHOD_CHEQUE_CADEAU_TITLE_NUMBER_LENGTH`, `PAYMENT_METHOD_CLIENT_TRAITE_TITLE_NUMBER_LENGTH` removed (no
  longer created, deleted by the script and at startup).
- General setup, a store only: `CASH_DRAWER_OWNER` (SELECT `CASHIER,POS_MACHINE`, `CASHIER`), created at start-up
  (`ZZDataInitializer`, the store block); "Le tiroir-caisse appartient", POS machines step 2 B. Not changed while a
  session is open.
- Product version 3.2.0 (every pom; `app.version` follows it).

## 3.1.2 — in progress (branch `release/3.1.2`)

### Before deployment
- Visual check, running: the per-point block of the item card ("À ce point", Stock points tab, a point's own name and
  family when they differ) on a Happyness-type head office (catalogue from the ERP, points de stock whose rows differ).
- Visual check, running: the clearance range of Item cards (the point's price range, the normal price struck, "N
  soldés") on a ZEN-type head office.
- The job `IMPORT_CATALOGUE` tested on an ERP store test instance before any ERP-store deployment.
- A database at 3.1.1: `db/3.1.2/sales-line-unit-cost.sql`, `db/3.1.2/item-cost-history.sql` and
  `db/3.1.2/bulk-sale.sql`, then `db/3.1.2/update.sql`, before the 3.1.2 WAR (`AppVersionGuard`).

### Features
- Bulk sale ("vente en vrac"), step 1 (`docs/modules/bulk-sale.md`; the till's popup is step 2): `Item.soldInBulk`
  ("vendu en vrac", null = false, never read from JSON: the full `PUT /item/{id}` keeps it) set by the new
  `PUT /item/{id}/bulk-flag` `{"soldInBulk": true}`, built as `package-flag` (every mode, an ERP catalogue included)
  but each store's own decision: a head office item of a store fed by its head office takes it too (no catalogue
  guard). The item copy carries `soldInBulk` (true or false): the store writes it only on an item the copy creates,
  never on an item it has, and never counts it in "unchanged", so no pull rewrites the catalogue or undoes the store's
  choice.
  The head office item card gives `soldInBulk` per variant. The store's quick quantities: entity `QuickQuantity`
  (label, quantity with 3 decimals, optional linked container item, active, display order) and `/quick-quantity`, the
  generic CRUD (400 with the reason for no label, a quantity not above 0, a 4th decimal, an unknown item); an item used
  as a linked item is not deleted (409, `QuickQuantityItemDeletionCheck`). No connector reads the flag; every item
  stays null, so EMTOP, ZEN and ParaFendri behave as before (`ItemAPICatalogueGuardTest`, `CatalogueCopyBulkFlagTest`,
  `QuickQuantityServiceTest`).
- Bulk sale, step 2 (the till, front end): checked that the four sale paths (sale, park, update, complete parked) take
  two lines of one item as two lines, never merged, the stock taking both (`SaleDecimalQuantityTest`
  `twoLinesOfOneItemSold`, `twoLinesOfOneItemParkedUpdatedCompleted`); no server change.
- Initial cost of the items without a CMP: the item import's cost column (`costPrice`) now also gives an existing item
  without a CMP its starting one (a cost above 0, an `EXCEL_IMPORT` history row, old cost null); an item with a CMP
  keeps it, the cell ignored and counted in `ImportResultDTO.costsIgnored`; the CMP read as stored, the row locked.
  A file without the column imports as before (`DataImportCostTest`). `GET /item-catalogue?withoutCost=true`: the
  items without a CMP, services, discount items and packs left out, only with `withCost` (ignored otherwise,
  `StoreItemCatalogueCostTest`). "Ajuster le CMP" from no CMP was already allowed (history row old cost null, tested).
- Statistics, the margin: `GET /admin/analytics/summary` adds `margin`, `marginRate` (the Journal's margin %, one
  decimal; absent with a line without cost or an HT of 0) and `linesWithoutCost`, the Journal's gains over the period's
  days (`StoreDaysService.periodGains`, the rule of the month total), so the margin is the sum of the Journal's days.
  Only where the store keeps its own stock and for `read:admin-margins` (`AnalyticsAPI.withMargins`), else absent and
  the lines not read; absent too for a period without costed line. The other fields unchanged (`JournalMarginsTest`).
- Stock value at a date: `GET /report/stock?date=yyyy-MM-dd` (optional) gives the stock report at the end of a past
  day, same grouping (item, family, sub-family), columns and order: qty(D) = the stock now minus the movements after D
  (one grouped query), CMP(D) = the new cost of the item's last cost change up to D, else the old cost of its first
  change after D, else its CMP now (counted in `itemsAtCurrentCmp`); value = qty(D) x CMP(D). Four queries whatever
  the number of items. 400 for a date after today, and for a past date where the installation keeps no stock of its
  own. No date or today: the report of before. Every active item listed, a stock of 0 included
  (`docs/modules/reporting.md`, "Stock report").
- Stock report rebuilt (back end, step 1 of 2; the page next): one Java path for now and a past date (now one query,
  was two; a past date four, as before; same rows, labels and order). `GET /report/stock` adds the groupings `CATEGORY`
  and `SECTION` (the name of the category / section row, else the code, else "No Category" / "No Section"), the
  optional filters `search` (code or name contains, case ignored), `familyId`, `subFamilyId`, `categoryCode`,
  `sectionCode` and `status` (a list of `OK`, `LOW`, `OUT`, `NEGATIVE`, `WITHOUT_COST`, any of them, on the item's own
  status at the date before the grouping; 400 for another value), and per row `stockValueTtc`, `sellingValue` (qty x
  `Item.unitPrice`, HT, today's price even at a past date), `sellingValueTtc`, `itemsWithoutPrice`, and on an item row
  `costPrice` (the CMP the value used), `costPriceTtc`, `unitPrice`, `unitPriceTtc`. VAT: the item's `defaultVAT`, none
  0 as at the till; values computed per item, the row rounded to 3 decimals. **`belowMinStock=true` now means the
  statuses `LOW`, `OUT`, `NEGATIVE` of each item**: an item at 0 with no minimum is listed (it was not), and a family
  row sums only its items below the minimum (it compared its summed qty with its summed minimum)
  (`docs/modules/reporting.md`, "Stock report").
- Stock report rows: `itemCount`, `itemsLow` and `itemsOut` (`OUT` or `NEGATIVE`) on every row, the items the filters
  kept counted by their own status at the date (an item row: 1 and its own); `familyName` and `subFamilyName` on an item
  row. Read in the same loop, no new query (for the page's items column and totals in every grouping).
- Stock movements report rebuilt (back end): `GET /report/stock-movements` adds the groupings `SUBFAMILY`, `CATEGORY`
  and `SECTION`, the optional filters `search`, `familyId`, `subFamilyId`, `categoryCode`, `sectionCode` (the stock
  report's) and `types` (a list, any of them; `movementType` still read), and per row `itemCount`, and on an item row
  `itemCode` and `familyName` (its label is now the name, was "code - name"). Days `yyyy-MM-dd` and months `yyyy-MM`
  zero-padded, in time order (were "2026-3-5"). `COST_ADJUSTMENT` ("Ajuster le CMP", quantity 0) is no longer counted
  as a movement. 400 for an unknown type and for `dateFrom` after `dateTo`. One query (`docs/modules/reporting.md`,
  "Stock movements report").
- Stock card of an item: `GET /report/stock-movements/item/{itemId}?dateFrom&dateTo`, its stock at the start and the end
  of the period (counted back from the stock now), the period's entries and exits, and its movements in time order with
  the stock after each one (at most 2,000, the latest), each with its document number as printed (ticket, return,
  purchase, BL, inventory count), its note and who made it (the session's cashier for a sale, whose movement says
  "System"). 404 for an unknown item. The movements report's rows carry `itemId` (an item row) and `groupKey` (a group
  row: the family's or sub-family's id, the category's or section's code, the type, the day, the month); families and
  sub-families are grouped by id, a sub-family row carries its family's name.
- Cost history of the items: table `item_cost_history`, one row per change of an item's CMP (date, old and new cost,
  source, document type and number, the entry's quantity and unit cost, the user's name), written in the transaction of
  the change: a local purchase (`LOCAL_PURCHASE`), an ERP invoice received (`INVOICE_RECEPTION`), a BL with its head
  office invoice (`SUPPLY_INVOICE`), "Ajuster le CMP" (`MANUAL`), a new item of the Excel import (`EXCEL_IMPORT`) and
  `POST /item` with a cost (`ITEM_CREATION`); none when the cost does not change, none on a sale, nothing where the
  installation keeps no stock of its own (`CostHistoryService`). The entry's CMP update locks the item's row first
  and reads the old cost as stored (`ItemRepository.lockForCostChange`, `findCostPriceById`). `GET
  /item/{id}/cost-history?size` (20, at most 100), newest first, for the item card: 403 without
  `write:admin-item-cost` or `read:admin-margins`, and where the installation keeps no stock of its own.
- Head office that supplies no store: `headoffice.supply.source=NONE` beside `HEAD_OFFICE` and `ERP` (unchanged). No
  supply bean: BLs, supply prices, supply invoices, what the stores owe, the ERP invoices, `/ho/supply/**` and the
  network stock (new question `HEAD_OFFICE_SUPPLIES_STORES`); every price list refused on a head office whose
  catalogue comes from the ERP. `GET /config` `supplySource` `NONE`. A store with `ownership.supply=HEAD_OFFICE` is
  refused at its heartbeat, 409 `{"error"}` with the reason; the store (also changed) shows it as `REFUSED` with that
  text in its Communications log (`docs/modules/head-office.md`, "Head office that supplies no store").
- ERP connector `parafendri`, head office catalogue: a ParaFendri head office whose catalogue comes from the ERP
  (`ownership.catalogue=ERP`, its points de stock the six points de vente) runs the catalogue engine, job
  `SYNC_CATALOGUE`: `ParafendriCatalogueSource` (the tree, `stockPoints` per point from its checkpoint, `barCodes` by a
  cursor on `lastModifiedDateTime` in epoch milliseconds, ZEN's contract, and by item), the ability
  `HEAD_OFFICE_STOCK_POINTS`. The engine's 7 beans in core now also need the installation
  `HEAD_OFFICE_ERP_CATALOGUE_ONLY` (as the 4 of the head office already did), so a ParaFendri store keeps its job
  `IMPORT_CATALOGUE` and starts as before.
- ERP connector `parafendri`: the locations (`fetchLocations`, every location of the company, code and name, none
  marked as the default) and the point de vente's customer (`fetchCustomers`, one row only: the account of
  `DEFAULT_LOCATION`, its `customerNo` from `stockPoints`, then `customers?$filter=number eq`, the page read whole if
  `number` is not filterable; blocked as inactive), both read whole each run. Install: `IMPORT_LOCATIONS`, the default
  location on the Emplacements page, `IMPORT_CUSTOMERS`, `PASSENGER_CUSTOMER` = the customer number (e.g. 4110001).
- ERP connector `parafendri`, step 7: the invoice of a ticket prepared for one, asked from Business Central
  (`shipAndInvoice`, POST `{ orderNo }`, looked up first by `orderNo` so never twice): its number kept on the ticket
  (`invoiceNumber`), its PDF written to `<app.upload.dir>/erp-invoices/<invoiceNo>.pdf`, the ticket `TOTALLY_SYNCHED`;
  a failure leaves it `PARTIALLY_SYNCHED`, asked again next run. New `ErpConnector.requestInvoice` / `ErpInvoiceResult`
  (covered by `WHOLE_TICKET_EXPORT`), new communications operation `REQUEST_INVOICE`. The fiscal registration and name
  cannot be sent yet (no field in `shipAndInvoice`): in the message, one warning per run. A ticket with its `erpNo` is
  never posted again (before, a ticket prepared for an invoice after its post would have been posted a second time).
  EMTOP and `prepareInvoice` unchanged.
- ERP connector `parafendri`, step 0 (ParaFendri's Business Central 28 on-prem, its custom API
  `api/sat/zsretail/v1.0`, a store on the ERP as EMTOP's): project `connectors/parafendri`, accepted as
  `erp.connector=parafendri`, no ability; the settings, the startup check, an NTLM GET-only client whose login goes to
  the host of `base-url` only, and the connection test `ParafendriRestClient.checkCompany()` (the companies of the API,
  `company-id` among them). Every `ErpConnector` method a stub: no job yet (`docs/modules/erp-sync.md`).
- ERP connector `parafendri`, step 6: the tickets posted to Business Central as sales orders, header and lines in one
  POST (`salesOrders`, deep insert), looked up first by `ticketNo` so never twice (Business Central does not filter
  `ticketNo` today: posted anyway, one warning per export run in the log and the communications log). New
  `ErpAbility.WHOLE_TICKET_EXPORT`: with it `TicketExportService` sends each ticket whole (all or nothing); every
  other connector unchanged. `ErpOperationResult.addWarning` (written once per run). With such a connector
  `EXPORT_RETURNS` and `EXPORT_SESSIONS` are seeded disabled. The mapping, to confirm with ParaFendri's BC contact, in
  `docs/modules/erp-sync.md`.
- ERP connector `parafendri`, step 4: the barcodes (`fetchItemBarcodes`, `barCodes`, company-wide): every row on a
  first run, then from the checkpoint `ERP_SYNC_LAST_ITEM_BARCODE` plus the barcodes of the items the same run's items
  part got, so that an item added to a point de vente later gets its barcode; the row's GUID as the barcode's ERP id (a
  changed barcode replaces the old one); blank barcode or item left out with their reason in the communications log.
- ERP connector `parafendri`, step 3: the items (`fetchItems`, `stockPoints` of the store's `DEFAULT_LOCATION`, from the
  checkpoint `ERP_SYNC_LAST_ITEM`): the price before VAT as received (never rounded), the VAT, the unit, inactive when
  blocked or without a price, the four links checked against the tree, left-out rows with their reason in the
  communications log. `ErpItemDTO.unitOfMeasure` (erp-api, optional): the import writes `item.unit_of_measure` only when
  the ERP gives one (emtop and zen give none: unchanged).
- ERP connector `parafendri`, step 2: the tree `itemCategories` for the job `IMPORT_CATALOGUE` (`fetchItemCategories`,
  `fetchItemFamilies`, `fetchItemSubFamilies`, `fetchItemSections` by `indentation` 0 to 3, `ParafendriMapper` as ZEN's):
  an orphan famille kept without its catégorie (noted), an orphan sous-famille or section, a deeper row and a blank code
  left out with their reason, shown in the communications log; no ability.
- ERP connector `parafendri`, step 1: the company's locations (`readLocations()`, `checkLocation(code)`), and a
  connection check after the start (`ParafendriConnectionCheck`, its own thread): the company and the store's General
  Setup `DEFAULT_LOCATION` checked in Business Central, one INFO line, or one WARNING naming the problem; it never stops
  or delays the start.
- Tickets history, Excel export: `GET /sales-header/history/export` with the list's filters (no page): every ticket,
  newest first, at most 20,000 (`truncated`, `totalTickets`), each with its cashier, session, customer, loyalty card,
  totals, line count and quantity and its payments by method (`paymentMethods`: the methods in display order), and
  their lines (item, family, quantity, prices, discount, VAT, totals; the unit cost only with `read:admin-margins`).
  One query for the tickets, the lines and payments by blocks of 1,000 (`TicketsHistoryExport`); the list's filters
  moved into `SalesHeaderService.ticketsHistorySpec`, the list unchanged (`TicketsHistoryExportTest`).
- Store Articles, Excel export: `GET /item-catalogue/export` with the list's filters and sort (no page): the items of the
  lines the list shows, one row each (a NAV item's variants of the status), at most 60,000 (`truncated`): codes,
  variant, name, barcode, levels, prices before / with VAT, clearance price, stock and minimum (own stock), CMP (the
  list's cost right), maximum discount, unit, origin, status. One query (`ItemCatalogueQuery.items`, the list's joins
  and WHERE, line conditions on window values; 0.22 s for 21,907 ZEN variants); `StoreItemCatalogueAPI.criteria`
  shared by the list and the export (`ItemCatalogueExportQueryTest`).

### Enhancements
- Cost history: the reason typed in "Ajuster le CMP" is kept on its row (`item_cost_history.note`, varchar(500), cut
  there; null for the other sources) and sent with `GET /item/{id}/cost-history`.
- Stock report: items without cost are no longer valued at 0. An item without CMP and with a stock other than 0 has
  `stockValue` null (was 0) and `itemsWithoutCost` 1; a family or sub-family row counts its items without cost
  (`itemsWithoutCost`), its value the sum of the others as before. Today's queries are unchanged, one more query finds
  the items without cost. The same rule at a past date.
- Item cards list (head office), with a point de stock chosen: `GET /admin/headoffice/item-catalogue` takes
  `stockPointStatus` `ACTIVE` (default, the list as before) | `INACTIVE` | `ALL`, the row at that point, and
  `priceMin` / `priceMax` filter the point's row selling price with VAT (the clearance price when it applies) instead
  of the item's own price; without a point nothing changes (`HoItemCatalogueQuery.stockPoint`, head office only; core's
  query and the store's Articles page unchanged). Step 1 of retiring "Items by point de stock".
- Item cards (head office), step 2: with a point chosen, each list line's `priceMin` / `priceMax` are its rows'
  selling prices there with VAT (`pointPrice`, the price sort by them), with `clearanceVariants` and the normal range
  `normalPriceMin` / `normalPriceMax`; core's `ItemCatalogueQuery.Criteria` gains `linePrice` / `linePriceJoin` (unset:
  the SQL is unchanged). The card's point rows carry the row's own name, description, family and sub-family (codes and
  names) and `differences` / `differs` against the item's.
- ERP catalogue import, every connector: the barcodes are imported by windows of 1,000 rows, their items and existing
  barcodes read in four queries per window, written by JDBC batches of 100, the session emptied after each window
  (before: three queries per row, each flushing the whole packet; 13,165 ParaFendri barcodes ran more than 27 minutes).
  Same rules and warnings. New log line `ERP item barcodes import: N rows handed, ...`.
- ERP jobs: the job type `EXPORT_CUSTOMERS` is removed (never implemented: it only logged "not yet implemented"), with
  its operation `EXPORT_CUSTOMER`, `ErpConnector.pushCustomer` (and its five stubs) and
  `ErpSynchronizationManager.pushCustomer`. The rows of that type and operation are deleted at startup
  (`ErpSyncJobTypesUpgrade`, before any read of the tables) and by `db/3.1.2/update.sql`. `IMPORT_CUSTOMERS` unchanged.
- Item costs, the weighted average cost (docs/modules/head-office.md, "Item costs (CMP)"): `Item.costPrice` is the CMP
  of an installation that keeps its own stock (no-op where the ERP keeps it and on a head office with
  `headoffice.stock.enabled=false`), no longer the last net cost; `lastDirectCost` / `lastDirectNetCost` unchanged.
  `ItemRepository.applyEntryCost` (one native row update, `DECIMAL(19,5)`, 3 decimals) through
  `StockService.applyEntryCost`, after the stock of every entry that carries a cost: a local purchase (per line, the
  net price), an ERP invoice received (per item, its paid lines together; a free line's quantity outside the entry, a
  line received at 0 leaves it), a BL and its head office invoice (the invoice stamps the BL lines' costs; applied at
  the invoice for a BL received, else at the reception; a BL saved after its invoice takes them from it). `updateCost`
  renamed `updateLastCosts`, without `costPrice`. `PURCHASE_RECEPTION` and `DELIVERY_IN` movements carry the net unit
  cost (null on a BL received before its invoice). `PUT /item/{id}` keeps the stored CMP; `POST /item/{id}/adjust-cost`
  `{costPrice, reason}` ("Ajuster le CMP") with a `COST_ADJUSTMENT` movement (quantity 0, `CMP <old> → <new> :
  <reason>`, the user), 403 without `write:admin-item-cost` (checked by the API, listed by `GET /app-roles/permissions`,
  given to ADMIN at every start wherever the stock is kept). The Excel import writes the cost of new items only.
- Unit cost frozen on the ticket line, so the margin of a past day never moves with the CMP: `sales_line.unit_cost`
  (`SalesLine.unitCost`, net, 3 decimals) takes the item's CMP, half up, when its ticket is completed (a sale, a held
  ticket paid, a split bill paid), the free line of a FREE_QUANTITY promotion included; null on a held ticket, for the
  tax stamp and for an item without CMP; the same in every configuration (where the ERP keeps the stock the item's
  cost is copied as it is). A pack's components are lines of their own (the till splits the pack), each with its own
  CMP. `return_line.unit_cost` takes its sales line's cost, null included. Written on the insert only
  (`updatable = false`: a later save, the generic `PUT /sales-line/{id}` included, never changes it) and never in
  JSON (`@JsonIgnore`): `GET /sales-header/{id}/details` sends `lineCosts` (line id to cost) only to a role with the new
  right `read:admin-margins` (checked by the API, listed by `GET /app-roles/permissions`, given to ADMIN at every start
  wherever the stock is kept, with `write:admin-item-cost`). Stock movements unchanged (selling prices). The lines
  written before 3.1.2 stay without cost (no estimate).
- Unit cost on the ticket line: an item that carries no cost by nature, a service or a discount item
  (`ItemType.carriesNoCost`), freezes 0 on its sale and return lines, never null ("unknown"); a product and a pack keep
  the rule (the CMP, or null without one), the tax stamp stays null (`SaleUnitCostTest`, `ReturnRefundLoyaltyTest`).
- Journal, the gains (docs/modules/cash-sessions.md, "Journal", "Gains"): `GET /cashier-session/store-days` (each day),
  `/day-journal` (each ticket and return, and the day's totals) and their .xlsx carry `cost`, `margin`,
  `marginPercent` and `linesWithoutCost`, from the unit costs frozen on the lines (`JournalCosts`): the HT of the
  Journal (ticket discount, cart promotions and loyalty points in it) over the costed lines minus their cost, a return
  negative, the stamp left out, a service or a discount item at 0; all null without a costed line; margin % only when
  no line is without cost; a day (and the month total of the .xlsx) counts the lines without cost of all its tickets and
  returns, those without any costed line included. Only where the store keeps its own stock and for `read:admin-margins`
  (`CashierSessionAPI.withMargins`), else not computed and absent. The day list reads the month's lines by one
  projection per kind (`findCostLinesOfFinishedBetween`, `findCostLinesOfReturnsBetween`); the day journal from the
  lines it reads. Nothing existing changes (`JournalMarginsTest`, `JournalCostLinesQueryTest`).
- Store Articles page, the list on every store (docs/admin-pages.md, "Articles"): `GET /item-catalogue` gives each line
  what the old flat list showed (`ItemCatalogueService.storeDetails`, one read for the page, `ItemCatalogueQuery.details`):
  a single item's `origin`, `ownPrice` and the head office's price with VAT (`headOfficePrice`), its price before VAT and
  VAT (`unitPrice`, `vatPercent`), its public price with VAT when it is in clearance below it (`publicPrice`), its
  `minStockLevel` and the ERP's `maximumAuthorizedDiscount`; and, with `withCost` in the answer, the line's weighted
  average cost before VAT (`costMin` / `costMax`, a NAV item's range) only where the store keeps its own stock and for a
  role with `write:admin-item-cost` or `read:admin-margins` (checked by the API). Every new field is left out of the
  JSON when null (the head office's list answers as before). New sort `stock` (the line's stock, none read as 0), on
  the store's and the head office's list (`ItemCatalogueStoreDetailsTest`, `StoreItemCatalogueCostTest`).
- Store item card (docs/admin-pages.md, "Articles"): `GET /item/{id}/stock-movements?size` (20 by default, at most 100),
  an item's last stock movements newest first (`ItemStockMovementDTO`: date, type, direction, quantity, unit price
  before VAT, reference, notes, user); the unit prices and the CMP adjustments only for a role with
  `write:admin-item-cost` or `read:admin-margins`, checked by the API (`ItemStockMovementsTest`).
- Till item tiles, images given by address (ZEN): an item without `Item.imageUrl` is sent with its main URL image of
  `item_image` (its first URL row, the main one first: ZEN's `frontImg`) in `imageUrl`, a full address, on the six POS
  reads of `ItemAPI` (`/item/by-sub-family/{id}`, `/item/pos/by-section/{id}`, `/pos/without-section/{id}`,
  `/pos/without-sub-family/{id}`, `/pos/without-family`, `/pos/search`). An uploaded file stays first; `POS_SHOW_IMAGES`
  false: no image, `item_image` not read; without `item_image` rows nothing changes. Every item whose `imageUrl` the
  answer changes is detached first, so the change is never saved (images off included). One rule with the store order
  catalogue: `core.service.ItemMainImages` (`ItemMainImagesTest`).

### Fixes
- **Security: `/user-account` is behind the permissions of the Users pages.** It checked none: on the running application a
  cashier read every badge code (`GET /user-account`, then a till right from `POST /badge/scan`), generated the
  administrator's badge and read it, and set the administrator's password and logged in with it. Now reads need
  `read:admin-users`, creating, editing, switching off and the badge actions `write:admin-users`, deleting
  `delete:admin-users`, else 403; on a head office `read:admin-headoffice-users`, its page's one key, opens them too.
  `/cashiers` (names, for the history filters) and `/current` (one's own account) stay open to any logged user, and so does
  `POST /badge/scan`: the till needs it with a real badge. No screen lets a normal user change his own password here.
- **Security: the badge code no longer travels in an entity.** Like the password hash below, `UserAccount.badgeCode` is read
  from JSON only and left out of `toString`; the Users pages read it through `UserAccountDTO`
  (`UserAccountApiAccessTest`, `UserAccountSecretsJsonTest`).
- **Security: `GET /user-account/current` no longer answers one's own badge code.** Open to any logged user, it carried the
  caller's code, which no screen reads there (`UserAccountDTO.ownAccount`). The answers behind `read:admin-users` keep the
  code: the Users page shows it, and sends it back on a save (`UserAccountApiAccessTest`).
- **Security: `PUT /company-info` needs the page's permission:** `write:admin-company-information` on a store,
  `read:admin-headoffice-company-information` on a head office, else 403 (`CompanyInformationApiAccessTest`). Any logged user
  could save, and an anonymous call answered 500. The `GET` stays public. A responsible no longer fills in the company name.
- The keys the API now checks reach the ADMIN of an older store database at its start (`API_CHECKED_ADMIN_PERMISSIONS`), so
  no administrator is locked out. Only ADMIN: no other role changes.
- **Security: the password hash no longer reaches the browser.** `UserAccount.password` was written in every answer that
  serves an entity embedding its user: `POST /cashier-session/open`, `GET /cashier-session/current` and the list
  `GET /cashier-session` (open to any logged user) answered with `cashier.password`, a bcrypt hash, and so did tickets,
  returns, payments, purchases and invoices. It is now read from JSON only (`@JsonProperty(access = WRITE_ONLY)`) and left
  out of `toString`; the front never read it, and no relation to a user cascades, so an entity sent back without it
  changes no password (`UserAccountSecretsJsonTest`).
- Journal gains: a day's (and a month's) cost and margin are the sum of its tickets' and returns' figures rounded to
  the millime as shown, not the rounding of the unrounded sums (could differ by a millime, 28.782 vs 28.781); the day
  list and the day journal share the rule (`JournalCosts.day`, `JournalMarginsTest.daySumsTheRowsAsShown`).
- Stock movements, two gaps (for the stock value at a date): the item import (Excel) writes the movement of the stock
  it sets, in the row's transaction (a row in error leaves nothing): a new item's `OPENING_STOCK` (note "Import
  Excel", created by `Import`), an existing item's difference as `ADJUSTMENT_IN` / `ADJUSTMENT_OUT` (note "Import
  Excel"), nothing when it does not change or without a stock column. `POST /item` with a stock writes its
  `OPENING_STOCK` (note "Création de l'article", the user) with the item (`ItemService.create`). Before, both set the
  stock with no movement. Nothing when the supply is the ERP's.
- Store linked to a head office after its database was created (ParaFendri Gremda): its ADMIN role now gets
  `read:admin-holink-status` (the "Head office" menu: Jobs, Communications, Data exchanged) at the next start; before,
  only a role created with `headoffice.url` already set had it, so the menu stayed hidden. Nothing is removed.
- ERP connector `parafendri`, step 6: `amountIncludingVAT` is no longer sent on `salesOrders`, header nor lines
  (read-only in Business Central: the live POST answered HTTP 400 "Control 'amountIncludingVAT' is read-only"); BC
  computes it, the header's is read back from the answer and shown in the log message next to our total TTC.
- Split bill of a table ticket (`POST /sales-header/split-and-pay/{id}`, `SalesHeaderService.splitAndPay`): the lines
  paid apart never left the stock and wrote no SALE movement (the rest, paid later, did): they now go out with their
  movements as every completed sale (`decrementStockForSalesLines`), and keep their discount source and promotion,
  which the copy dropped (docs/modules/table-management.md, `SplitBillStockTest`).
- Local purchase with the same item on two lines: the second line saved the item it had loaded (its last costs), which
  put back the stock of before the first line's increment, so the first line's quantity was lost. The last costs are
  now a bulk update and the item is never saved (`PurchaseHeaderServiceCostTest`, the mechanism in
  `EntryCostQueryTest`).
- Head office invoice at the store: the last costs were written by saving the whole item, which could put back a stock
  read before a sale made at the same time; now a bulk update (`SupplyInvoiceWriter`).

### Removed
- Head office page "Items by point de stock", back end: `GET /admin/headoffice/stock-points/items` and `/items/{rowId}`,
  `HoStockPointItemsService`, `StockPointItemDTO`, the queries `findRows` / `findRowsSearched`; the rest of the Stock
  points API stays. The permission `read:admin-headoffice-stock-point-items` is no longer given to ADMIN (checked first
  on the ZEN, Happyness and ParaFendri test head offices: only ADMIN had it, with the Items permission); a role row
  that has it stays, unread. Item cards' point filter replaces the page. `GET /config` gains `headOfficeStockPoints`
  (the head office keeps points de stock: catalogue only from the ERP and a connector with `HEAD_OFFICE_STOCK_POINTS`).

### DB script (`db/3.1.2/sales-line-unit-cost.sql`, `db/3.1.2/item-cost-history.sql` and `db/3.1.2/bulk-sale.sql`, then `db/3.1.2/update.sql`, store and head office, on a database at 3.1.1)
- `bulk-sale.sql`: column `item.sold_in_bulk` bit NULL (store and head office) and, on a store only (no `ho_store`),
  table `quick_quantity` (`label` varchar(100), `quantity` numeric(18,3), `linked_item_id` FK `item`, `display_order`,
  the base columns), each created when missing (a start creates them too); no data changed. `update.sql` stops while
  the column, or on a store the table, is missing.
- `item-cost-history.sql`: column `item_cost_history.note` varchar(500) NULL, in the table and added when missing (a
  database that ran the script before it; a start adds it too).
- `item-cost-history.sql`: table `item_cost_history` (no foreign key to `item`) and its index `ix_item_cost_history_item`
  `(item_id, changed_at)`, each created when missing (a start creates them too); empty at the start. `update.sql` stops
  while the table is missing.
- `update.sql`: index `ix_stock_movement_created` on `stock_movement (created_at) INCLUDE (item_id, direction,
  quantity)` (re-runnable, store and head office): the movements after a day, summed for the stock value at a date,
  read through it instead of a scan of every movement.
- `sales-line-unit-cost.sql`: columns `sales_line.unit_cost` and `return_line.unit_cost` DECIMAL(19,3) NULL, each added
  when missing (a start adds them too); no data changed, the lines of before stay NULL. `update.sql` stops while they
  are missing.
- `update.sql`: the rows of the removed job type deleted, `erp_sync_job` of type `EXPORT_CUSTOMERS` and
  `erp_communication` of operation `EXPORT_CUSTOMER` (each table guarded; re-runnable; the same statements at startup).
- `update.sql`: `APP_VERSION` 3.1.1 → 3.1.2 (it stops while APP_VERSION is not 3.1.1 or 3.1.2, and while
  `sales-line-unit-cost.sql` has not run); notes written when the version is closed. `db/3.1.1/` is unchanged, as
  released: the `EXPORT_CUSTOMERS` deletion and the unit cost columns, first put there by the branches, live in 3.1.2.
- `update.sql`: index `ix_stock_movement_item` on `stock_movement (item_id, id)` (re-runnable, store and head office):
  an item's last movements (the item card) read through it instead of a scan of every movement.

### Config
- `headoffice.supply.source=NONE` (head office): accepted only with `headoffice.stock.enabled=false` and without
  `headoffice.storeorders.post`, else the startup stops naming both keys.
- `erp.connector=parafendri` and its keys `erp.parafendri.base-url`, `company-id` (a GUID), `domain`, `username`,
  `password` (required but domain), `connect-timeout-seconds` (30), `read-timeout-seconds` (600). New file
  `configs/customers/parafendri-store.properties` (placeholders, `erp.sync.enabled=false`).
- `configs/customers/zen-headoffice.properties`: `headoffice.supply.source=ERP` (was `HEAD_OFFICE`, kept until the live
  test), as the real installation runs it; the records of `ConfigurationKeysProofTest` and `InstallationBeansProofTest`
  follow (that line only).

## 3.1.1 — released 2026-10-29 (branch `release/3.1.1`)

### Features
- Till's right rail (catalogue hidden): `GET /cashier-session/current/ticket-count` `{"ticketCount": n}`, the tickets of
  the current user's open session (completed, refunded since included; 0 without a session), a count and never an
  amount (the closing count stays blind; `CashierSessionService.countSessionTickets`, `SessionTicketCountTest`).
  `GET /loyalty/config` sends the active program's `earningTiers` (sorted), so the till shows the points a ticket will
  earn with the sale's rule (`LoyaltyEarningTiersTest`).
- POS screen, catalogue visible by default: a store General Setup row `POS_CATALOGUE_VISIBLE` (BOOLEAN, `false`, POS
  behaviour, created at start-up on a store only), sent by `GET /config` as `posCatalogueVisible` (last key; `false`
  when off or absent). How the till opens when it has no choice of its own (`docs/modules/general-setup.md`).
- Store Articles page, grouped by NAV item: `GET /item-catalogue` and `GET /item-catalogue/filters` on a store, the head
  office's item catalogue list read at the store (one line per NAV item number, else per item; price range, variants
  count, stock, the classification filters, the price with VAT). The query moved to core (`ItemCatalogueQuery`,
  `ItemCatalogueService`, `ItemCatalogueLineDTO`, `ItemCatalogueFiltersDTO`); the head office keeps its point de stock
  filter and count in `HoItemCatalogueQuery` (an item condition of the criteria) and its endpoint unchanged. With a
  search each line gives `matchedItemIds` (its items found: NAV number, item code, name or a barcode), on both.
- Orders to the head office ("Commandes centrale"), step 1, the store's back end (docs/modules/store-orders.md), on a
  store whose goods come from its head office only (elsewhere the URLs answer 404): `hol_order` / `hol_order_line`, one
  draft at a time numbered `<store code>-<year>-<6 digits>` at its creation, one line per variant (the same item again
  replaces its quantity, 0 removes it), only active ERP items; `GET /store-order/catalogue` (the NAV items grouped
  read, filters search / barcode / catégorie / famille / sous-famille / section, sort by number or name, the first
  variant's price and image), `GET /store-order/variants` (the variants with NAV's live stock at the store's location,
  asked to the head office: 503 without it, no partial answer), the draft (`GET`, `POST /draft/lines`, `DELETE
  /draft/lines/{itemId}`, `PUT /draft/note`), `POST /store-order/{id}/send` (synchronous `POST /ho/orders`, the row
  locked meanwhile: accepted SENT; refused 409, not answered 503, nothing saved), `POST /store-order/{id}/cancel` (a
  draft only), `GET /store-order` (status, date range) and `GET /store-order/{id}`. What the head office does with an
  order comes down with the SUPPLY copies (record `ORD:<number>`, kind `STORE_ORDER`: SENT, POSTED with the NAV
  number, ERROR with the reason). The head office side is step 2.
- Item images: `item_image` (any number per item, `FILE` or `URL`, sort order, main), entity and `GET /item/{id}/images`
  (store and head office), read only; `item.imageUrl` stays the main image everywhere.
- Permissions `read:admin-store-orders`, `write:admin-store-orders` ("Commandes centrale"), listed by
  `GET /app-roles/permissions`, given to ADMIN at every start of a store whose goods come from the head office.
- Orders to the head office, step 2, the head office's back end (docs/modules/store-orders.md), only with
  `headoffice.storeorders.post` (MANUAL or ERP; absent: no bean, 404): `POST /ho/orders` takes a store's order once per
  store and number (the same number again: accepted, the order already here), refused with `accepted: false` and the
  reason without the store's ERP customer number, for another location, without lines or with a quantity not above 0;
  `GET /ho/orders/variant-stock?navItemNo=` (the connector, the store's code as the location; 503 without it);
  `ho_store_order` statuses SENT, POSTED, ERROR, REJECTED. ERP mode: the job `POST_STORE_ORDERS` (ERP jobs page, seeded
  disabled, every 5 minutes) posts the orders SENT and ERROR as sales orders (external document number = the order's,
  the store's location and ERP customer number), success POSTED with NAV's number, failure ERROR retried at each run (no
  limit), one communications log row per posting. Admin `admin/headoffice/store-orders`: list (store, status, dates,
  sort), one order, "mark posted" (MANUAL), "reject" (both: REJECTED, never posted), "retry now" (ERP). Every change the
  store sees records `ORD:<number>` for that store (REJECTED goes down as ERROR with its message).
- erp-api: `ErpConnector.fetchVariantStock` and `postSalesOrder` (defaults: not supported), `ErpAbility.STORE_ORDERS`,
  `ErpStoreOrderPosting`. EMTOP and Happyness unchanged.
- connector-zen (replaced by ZEN's real pages, below): the store orders on the contract sent to ZEN (`ZenStoreOrders`, the
  fields in `ZenOrderFields`): `GET
  variantStock?itemNo=&locationCode=`; the lookup `GET salesOrders?$filter=externalDocumentNo eq '..'` first (an order
  found is reused; a lookup that fails posts nothing), then `POST salesOrders` → `orderNo`. The RestTemplate still
  refuses every method but GET, except a POST to the sales orders page.
- Orders to the head office, step 4 (the head office's screens): `GET /config` gives `storeOrdersPost`, `ERP` or `MANUAL`
  on a head office with `headoffice.storeorders.post`, null otherwise and on every store; permissions
  `read:admin-headoffice-store-orders` and `write:admin-headoffice-store-orders`, given to ADMIN at every start only on
  such a head office (`ZZDataInitializer.HEAD_OFFICE_STORE_ORDER_PERMISSIONS`).
- Store orders, ZEN's real page `commandesVente` (docs/modules/store-orders.md): the lookup `GET
  commandesVente?$filter=referenceZS eq '..'&$expand=lignesCommande` (required); none found: one POST with the
  lines nested (`referenceZS` = the order number, `commandeZS` true, `client`, `dateCommande`;
  `lignesCommande` `article`, `codeVariante`, `mode` when set, `quantiteDemandee`), and when NAV answers a 4xx refusing
  the nested lines, the header then one POST per line on `commandesVente(id)/lignesCommande`; an order found reused, the
  lines it lacks posted. NAV's answer kept (`ErpSalesOrderResult`, the return of `ErpConnector.postSalesOrder`):
  `numero` as the ERP number, its `message` on `ho_store_order.nav_message`, per line `quantite` and `message` on
  `ho_store_order_line.nav_accepted_qty` and `nav_line_message`, sent down with `ORD:` (`navMessage`, `lines`) and
  written on `hol_order` / `hol_order_line`; both order views give them. The communications log message names the path
  taken. The page names are constants of `ZenOrderFields`. Sample
  `connectors/zen/src/test/resources/zen/commandesVente.json`.
- Item images from ZEN's products API (docs/modules/erp-sync.md, "Item images"): the job `SYNC_CATALOGUE` has a last
  part `images`, after the barcodes (`ItemImagesEngine`; skipped when the connector reads none: EMTOP and Happyness
  unchanged). Every run asks the NAV item numbers of the items the items part changed (calls of 100); a full run asks
  every NAV item number, at most once per 24 h (the checkpoint `images.since`, no setting), which also catches a
  picture replaced on ZEN's side. Every variant of a NAV item gets `frontImg` (main, sort 0) and `detailsImg` (sort 1)
  as `item_image` URL rows, an empty answer removes them, FILE rows untouched. A failure is a WARNING of the run, never
  an ERROR. erp-api: `ErpCatalogueSource.readsItemImages`, `itemImages`, `ErpItemImagesDTO`. connector-zen:
  `ZenProductsClient` (`{"skus": [..]}` only, never `updatedAt`, which ZEN answers with the whole catalogue; answer
  under `data`), its own RestTemplate (no NAV login, only a POST to that address), header `X-Api-Key`.
- The item copies down carry the item's URL images (`CatalogueItemCopyDTO.images`: url, main, sort); the store replaces
  its URL rows with them (its FILE rows kept; absent: kept). The store order catalogue's tile takes the first variant's
  main URL image when no variant has an `image_url`.
- Store orders, status DELIVERED: on a head office that reads the ERP's invoices (`headoffice.supply.source=ERP`) and
  takes store orders, an invoice saved by the import whose `orderNo` is a POSTED order's `nav_order_no` makes it
  DELIVERED (`invoice_no` = the invoice number, `delivered_at` = its posting date) in the invoice's own transaction,
  for the store whose ERP customer number is the invoice's; the run counts `ordersDelivered`. The `ORD:` copy carries
  `invoiceNo` and `deliveredAt` and the store writes DELIVERED. erp-api: `ErpSupplyInvoiceDTO.orderNo` (null for the
  connectors that give none: Happyness and EMTOP unchanged); connector-zen: `orderNo` of `salesInvoices`. Store:
  `GET /admin/deliveries/by-number?number=` (a received document by its number, 404 when not here).
- Store orders, colis (ZEN's série): an order holds colis of an ERP item apart from its lines (`hol_order_colis` /
  `ho_store_order_colis`, one row per item: nb_colis, contenance, colis_possibles, NAV's colis accepted and message;
  `total_colis` on both orders, `total_qty` the pieces of the lines only). Store `POST /store-order/draft/colis` (0
  removes; above the colis possibles 409, checked again at the send) and `DELETE /store-order/draft/colis?navItemNo=`;
  `draftColis` in the variants answer; an order of colis alone is sent and taken. The head office posts each as a colis
  line (erp-api `ErpSalesOrderDTO.Line.nbColis`; answer `ErpSalesOrderResult.Line.colis` / `acceptedColis`), keeps
  NAV's answer on the colis row and sends it down (`StoreOrderStatusCopyDTO.colis`). connector-zen: a colis line
  `{article, mode: "colis", nbColis}` (pieces lines keep `erp.zen.order.mode`, vrac), NAV's `colisAcceptes` read on
  colis lines, a colis line missing until NAV has one of the item; details gain "Types de série" (`qteSerieType`).
- Store orders, colis per colour row (NAV refused an item-level colis line: "Le n° article et le code variante sont
  obligatoires sur les lignes"; ZEN's série is per variant): each colis row is of a variant, the first of its colour row
  (`variant_code`, `color_description` on `hol_order_colis` / `ho_store_order_colis`, one row per order, item and
  variant); `POST /store-order/draft/colis` takes `variantCode` (an active variant of the item, 400 otherwise), `DELETE`
  too; `draftColis` and the last order's `colis` by variant code; the head office refuses a colis without a variant;
  connector-zen sends `{article, codeVariante, mode: "colis", nbColis, quantiteDemandee}` (the pieces: nbColis × the
  row's contenance; NAV refused 0 with "La quantité demandée doit être positive"), a colis line missing until NAV has
  one of its variant. The store drops the first build's key `uk_hol_order_colis_item` at each start. A colis row of the first build (no
  variant) is left out of the window's colis (its null key broke the variants answer: the window read "head office
  unreachable") and stops the send with what to do (remove it, enter the colis on a colour row).
- Store orders, colis by item (ZEN's final rules; NAV took `{article, mode: "colis", nbColis}`, CV26000008): a colis is
  the whole article, one série of every colour, replacing the per-colour colis. One colis row per order and item,
  `colis_content` (Σ `qteSerieType`) and `colis_disponibles` (ZEN's `colisDisponibles`) kept on it, its composition
  (each variant's pieces per colis, size and colour) in `hol_order_colis_detail` / `ho_store_order_colis_detail`.
  `POST /store-order/draft/colis {navItemNo, nbColis, colisAvailable?, composition?}` (409 above the colis available,
  at the add and at the send), `DELETE ?navItemNo=`. Pieces of a variant whose `vracAutorise` is false are refused
  (409, at the add and at the send; `hol_order_line.vrac_allowed`). erp-api: `ErpVariantStockDTO` `qtyPerColis`,
  `vracAllowed`, `colisAvailable` (generic, optional); `ErpSalesOrderDTO.Line.colis(item, nbColis, pieces)`;
  `ErpSalesOrderResult.Line` `acceptedQty` and `colisNumber` of a colis line, carried down with the order's status
  (NAV's accepted colis, pieces, numéro colis, message). connector-zen: reads `qteSerieType`, `contenanceSerie`,
  `colisDisponibles`, `colisTheoriques`, `colisConformesSerie`, `colisConformesQte`, `vracAutorise`, `qteVrac`
  (details in that order), posts a colis line `{article, mode: "colis", nbColis}` (no variant, no quantity), reads
  `numeroColis`; the infoArticles sample is 43ZFCHD17 read live. The store drops `uk_hol_order_colis_variant` too at
  each start.
- Store orders, `GET /store-order/last?navItemNo=`: the last order of this store sent with a line of that ERP item (not
  a draft, not cancelled): number, status, date, and its quantity of each variant (the variants window's "Dernière
  commande"); 204 without one.
- Store orders, DELIVERED also when the invoice came first: the import keeps each invoice's `orderNo`
  (`ho_erp_invoice.order_no`); an order that becomes POSTED (the job, "retry now", "mark posted") looks up the invoices
  already imported under its ERP number (native, a seek) and is DELIVERED by the first of its store's customer in the
  same transaction.

### Enhancements
- ERP jobs, every customer: one job `IMPORT_CATALOGUE` ("catalogue import") replaces `IMPORT_ITEM_FAMILIES`,
  `IMPORT_ITEM_SUBFAMILIES`, `IMPORT_ITEMS` and `IMPORT_ITEM_BARCODES`. It runs, in this order, catégories, families,
  sub-families, sections, items, barcodes (`ImportCatalogueJob`), each part with today's read, import and checkpoint, and
  stops at the first failing part (the next run goes on). Barcodes now always come after their items: in one scheduler
  tick the barcodes job used to run before the items job, a new item's barcodes were skipped and their checkpoint moved
  past them. New `ErpConnector.fetchItemCategories` / `fetchItemSections` (default: none; emtop unchanged). The rows of
  the four jobs are converted at startup (`ErpSyncJobTypesUpgrade`, before any read of the table): the cron of
  `IMPORT_ITEMS`, enabled when any of the four was. EMTOP: one 12 h schedule instead of four (`docs/modules/erp-sync.md`).
- Store orders, the lists: a `search` parameter on `GET /store-order` and `GET admin/headoffice/store-orders`, in the
  order number, the ERP (head office) order number and the lines' item code, ERP item number and name (any case, the
  wildcards searched as characters; `ItemBarcodeService.containsPattern`).
- NAV items grouped read (`NavItemService.page`, `ItemRepository.NAV_ITEMS`): optional level filters (catégorie, the
  item's own else its famille's; famille; sous-famille; section), the NAV items of the barcodes matching the search, and
  a sort (number, or name then number, either way). The "NAV items" page sends none of them: same lines, same order.
- Head office copies down: several providers per domain (`CopiesDownFeed`), each answering its own codes: the SUPPLY
  domain carries the supply documents and the store orders' statuses together.
- Store orders, for the store's screens (step 3): a catalogue line gives `mainImageItemId` (the item of its image, read
  at `item-image/item/{id}`); a variant NAV gives no row for has `stock` null (unknown) instead of 0.
- Store orders, the variants' stock on ZEN's real page `infoArticles` (docs/modules/store-orders.md): the head office asks
  the connector with the store's code **and ERP customer number** (`ErpConnector.fetchVariantStock(itemNo, locationCode,
  customerNo)`); a store without an ERP customer number is refused before the ERP is asked, with the reception's reason
  (`/ho/orders/variant-stock` 409; the store relays a 409 with it instead of a 503). connector-zen reads `infoArticles?$filter=
  article eq '..' and client eq '..'` (no location): the quantity is `disponible`, never `stock`; null when a row has none
  (unknown, shown "—"). `VariantStockDTO` / `ErpVariantStockDTO` and the store's variants answer gain the optional
  `details` (ordered label → value; ZEN: Prix unitaire, Remise %, Prix net, Stock, Qté vrac, Vrac autorisé, Contenance
  série, Colis possibles, Calculé le) and `sizeOrder` (ZEN: `ordreTaille`); EMTOP and Happyness leave them empty. Test
  sample `connectors/zen/src/test/resources/zen/infoArticles.json` (ZEN's test NAV, 43ZBPND01 for 4110001).

- Store orders, quantity ≤ available (docs/modules/store-orders.md): `POST /store-order/draft/lines` takes an optional
  `availableQty` (the variants window: the quantity available shown on the cell, null for none) that the line keeps
  (`hol_order_line.available_qty`); a quantity above the availability sent, or else the line's (the cart), is refused
  with 409 and nothing saved; the send refuses a draft with any line above its availability (409). The lines answer
  `availableQty`.

### Fixes
- `GET /sales-header/pending-sales` sends each ticket's `discountSource` (MANUAL or PROMOTION): the till taking a held
  ticket back no longer shows its cart offer a second time as a "Remise" (front CHANGELOG).
- Copies down, head office: a store's pull of LOYALTY, PROMOTIONS or SUPPLY answered HTTP 500 (query timeout after
  15 s) while a catalogue writer was recording (seen during the first ZEN images run): the read of
  `ho_down_sequence` scanned the table (the driver's nvarchar against the varchar column) and waited on the locked
  CATALOGUE row. `HoDownSequenceRepository` reads and increments with native queries, the domain cast to varchar: a
  seek on the domain's own row.
- Copies down, head office: a data import or the item images run recorded its codes one by one (a JPA lookup that
  read every row of the domain per code, about 100 ms each), holding the CATALOGUE sequence row about 40 s per chunk of
  500: the stores' CATALOGUE pulls timed out meanwhile (HTTP 500), and the first images run took 31 minutes for 17,140
  codes. `CatalogueHeadOfficeHooks.afterImport` now records each chunk in bulk: `CopiesDownFeed.recordChanges` for every
  store reserves the numbers in one update and writes the every-store rows with `JdbcDownChangeBatch.writeEveryStore`
  (casts kept); the same rows and numbers as before.
- connector-zen, `commandesVente`: NAV refused every order ("Control 'numeroDocExterne' is read-only"). The order number
  now goes in `referenceZS` (ZEN's field for it) and the lookup filters on `referenceZS eq '..'`; `numeroDocExterne` is
  never sent, and the store code is no longer sent (no writable header field fits it; `client` names the store).
- connector-zen, `commandesVente`: when NAV answers the lookup with "Field 'referenceZS' is not filterable", the lookup
  is skipped and the order posted; the communications log message ends with "duplicate check skipped: referenceZS not
  filterable". Any other lookup error still stops the posting.
- connector-zen, `commandesVente`: every line sends `mode` `vrac` by default (`erp.zen.order.mode` overrides it, set
  empty leaves it out); NAV refused lines without it ("Le mode de la ligne … doit être colis ou vrac").
- Store orders lists: `GET admin/headoffice/store-orders` and the store's `GET /store-order` answered 500 ("Parameter
  value [1] did not match expected type [java.lang.Integer]"): the "every store / every status" flags are `long` and the
  statement compared them with an `int` literal; now `1L`, as the BL reception list. `HoStoreOrderPageQueryTest` and
  `StoreOrderPageQueryTest` run the real statements on H2 with and without each filter.

### DB script (`db/3.1.1/store-orders.sql`, then `db/3.1.1/update.sql`, store and head office)
- `store-orders.sql`: tables `hol_order` (unique `number`, index `ix_hol_order_status`, filtered unique index
  `ux_hol_order_draft`: one DRAFT) and `hol_order_line` (unique `order_id`, `item_id`; FK to `hol_order`) on a store
  only; `item_image` (index `ix_item_image_item`) on both. Re-runnable, no data changed. The filtered index is also made
  at each start when missing (`StoreOrderDraftIndex`: a new database runs no script).
- `update.sql`: the ERP jobs' rows `IMPORT_ITEM_FAMILIES`, `IMPORT_ITEM_SUBFAMILIES`, `IMPORT_ITEMS`,
  `IMPORT_ITEM_BARCODES` converted into one `IMPORT_CATALOGUE` (the cron of `IMPORT_ITEMS`, enabled when any of the four
  was, then the four deleted; one transaction, re-runnable; the same batch the application runs at startup).
- `update.sql`: `APP_VERSION` 3.1.1 (it stops while `store-orders.sql` has not run); notes written when the version is
  closed. The till's index `ix_sales_header_session_status` on `sales_header (cashier_session_id, status)` (re-runnable,
  store and head office): the session's ticket count and its pending tickets read through it instead of a scan of every
  sale.
- `store-orders.sql`: column `hol_order_line.available_qty` numeric(18,3) NULL (added when missing; a start adds it too).
- `store-orders.sql`: columns `hol_order.nav_message` varchar(500), `hol_order_line.nav_accepted_qty` numeric(18,3) and
  `nav_line_message` varchar(500) (store), `ho_store_order.nav_message`, `ho_store_order_line.nav_accepted_qty` and
  `nav_line_message` (head office), all NULL, each added when missing (a start adds them too).
- `store-orders.sql`: columns `invoice_no` varchar(30) and `delivered_at` date, NULL, on `hol_order` (store) and
  `ho_store_order` (head office), each added when missing (a start adds them too): the invoice of a DELIVERED order.
- `store-orders.sql`: tables `hol_order_colis` (store; unique order and item; FK to `hol_order`) and
  `ho_store_order_colis` (head office; FK to `ho_store_order`, index on the order), columns `hol_order.total_colis` and
  `ho_store_order.total_colis` int NULL, each when missing.
- `store-orders.sql`: columns `variant_code` varchar(50) and `color_description` varchar(255) NULL on `hol_order_colis`
  and `ho_store_order_colis` (in the tables and added to those of an earlier run); `uk_hol_order_colis_item` (order,
  item) dropped and `uk_hol_order_colis_variant` (order, item, variant) added, each when needed.
- `store-orders.sql`, colis by item: columns `colis_content`, `colis_disponibles` int, `nav_accepted_qty` numeric(18,3),
  `nav_numero_colis` varchar(50) NULL on `hol_order_colis` and `ho_store_order_colis` (`variant_code`,
  `color_description`, `contenance`, `colis_possibles` stay, unused); the per-colour rows merged into one per order and
  item (colis summed, colour cleared, no composition); `uk_hol_order_colis_variant` dropped, `uk_hol_order_colis_order_item`
  (order, item) added; tables `hol_order_colis_detail` and `ho_store_order_colis_detail` (FK to the colis row, index
  on it); `hol_order_line.vrac_allowed` bit NULL. Each when missing.
- `store-orders.sql`: column `ho_erp_invoice.order_no` varchar(50) NULL and index `ix_ho_erp_invoice_order` (head
  office), each added when missing: the sales order an ERP invoice names. The invoices read before keep none.
- `store-orders.sql`, step 2: tables `ho_store_order` (unique `store_id`, `number`; FK to `ho_store`; index
  `ix_ho_store_order_status`) and `ho_store_order_line` (FK to `ho_store_order`) on a head office only. Re-runnable, no
  data changed.

### Config
- `headoffice.storeorders.post` (head office, optional): `MANUAL` or `ERP` (needs a connector with
  `ErpAbility.STORE_ORDERS`: zen); absent, the head office takes no store order. Set to `ERP` in
  `configs/customers/zen-headoffice.properties`.
- `erp.zen.order.mode` (head office with the connector zen, optional): the `mode` of every line of a sales order on
  `commandesVente`; absent: `vrac` (NAV requires `colis` or `vrac`), set empty: the field is not sent. (The pages are no
  longer settings: `erp.zen.variantstock.path` and `erp.zen.salesorders.path`, added earlier in 3.1.1 for the mock, are
  gone; a line left in a file is ignored.)
- `erp.zen.products.url` and `erp.zen.products.api-key` (head office with the connector zen, optional, both or
  neither): ZEN's products API for the item images. Set in `configs/customers/zen-headoffice.properties` (the key
  `CHANGE_ME`: the real one in the installation's file only).

## 3.1.0 — 2026-10-27 (tag `v3.1.0`)

### Features
- RFID at the store (`rfid.enabled`, docs/modules/rfid.md): readers (Hopeland SDK, a fake reader for tests) and POS
  machines, one read at a time per reader, `GET /rfid/my-machine`; tags table, Tags and Tag assignment pages API, the tag
  button of a reception line; the till reads pieces into the cart (`POST /rfid/pos-read`), the tags go with the payment,
  the pending ticket and the return (`rfid_sale_tag`, `GET /rfid/ticket-tags`); a weak tag is below the reader's minimum
  signal; a pack holds no tag.
- Ticket X / ticket Z of a cashier session (`GET /cashier-session/{id}/report-ticket`) and of the store's day, every
  session (`GET /cashier-session/store-report-ticket/x` and `/z`); the cashier closing prints the ticket Z.
- Journal: the days of a month, a day's journal, Excel exports.
- Payment method "Retenue à la source" (type `RETENUE_SOURCE`), inactive by default.
- Item variants for ZEN (docs/variants-zen-analysis-2026-10-14.md): one item per ERP variant (code
  `itemNo~variantCode`) with its 14 variant fields; catégories and sections (the ERP's tree around families and
  sub-families); clearance and clearance price per point de stock row; an items run of changes only, with a checkpoint
  per point de stock; the head office copies carry catégories, sections and variant fields to the stores; ZEN's
  connector `connectors/zen` (`erp.connector=zen`, catalogue only, head office).
- NAV items page API (step 11a): `GET /nav-item`, `GET /nav-item/variants`, one line per NAV item number, the variant ×
  point de stock price grid at the head office, the stock only where the installation keeps its own.
- Catégories and Sections pages API (step 11b): `GET /item-category` (with the number of families),
  `GET /item-category/families?code`, `GET /item-section` (with the path catégorie › famille › sous-famille); GET only.
- Fiches items, head office page API (step 1, the list): `GET /admin/headoffice/item-catalogue?page&size&search&status`
  on every head office, one line per NAV item number, else one per item; search on NAV number, item code, name and
  barcode; GET only, the other item pages and APIs unchanged.
- Fiches items follows the customer's data: `GET /admin/headoffice/item-catalogue/filters` (flags hasVariants,
  hasFamilies, hasDivision, hasCategory, hasSection, stockPointCount, hasBarcodes and the filter choices); the list
  filters on family, sub-family, division, catégorie, section, point de stock, has variants and price with VAT, sorts by
  code (natural for the codes of digits only), name or family, and gives each line its price range with VAT.
- Fiches items, step 2, the item card: `GET /admin/headoffice/item-catalogue/card?navItemNo|itemId[&search]`, one
  answer with the header, every variant (active or not) with its active barcodes and point de stock rows, the points,
  and the item form's read-only details; the variant whose code or barcode equals the search is highlighted.
- Item cards, step 3: the list's `status=INACTIVE` (the lines without an active variant); the card gives each variant's
  `minStockLevel` and, in its details, `minStockLevel` and `lastDirectCost` (only where the head office keeps its
  stock). Headoffice project only.
- Promotions by catégorie and section (ZEN): scopes `CATEGORY` and `SECTION`, targets `promotion.item_category_id` /
  `item_section_id`. Matched at ticket time on the item's codes (catégorie: the item's own code, else its famille's);
  order item > group > section > sous-famille > famille > catégorie > all items, each new branch only for an item
  with the code (no change where the codes are empty: EMTOP, Happyness). Cross-product buy side too. Save: each new
  scope needs its target, other scopes keep neither; both locked once used. Head office copy by code
  (`itemCategoryCode`, `itemSectionCode`), missing = waiting as a famille; a store of an older build skips such a
  promotion (error). `GET /item-category` and `GET /item-section` entries carry the row `id`.
- Promotions on every variant of a NAV item, step 1 (ZEN): an ITEM promotion targets one item row (`item`) or one NAV
  item number (`navItemNo`: every item carrying it, also variants synced later), an ITEM_GROUP holds item rows and/or
  NAV item numbers (`groupNavItemNos`); `getNavItemNo` (benefit on any variant) is stored but refused for now.
  Matched at ticket time: item on its row > item on its NAV number > its groups (rows and NAV numbers one level,
  priority decides), read only for an item carrying a NAV item number (EMTOP, Happyness: the same reads and answers);
  cross-product buy side too. Save: an ITEM never holds both, a NAV number only on ITEM, NAV numbers only on
  ITEM_GROUP, trimmed; a quantity promotion on a NAV target or with a NAV benefit is refused (400) until the till counts
  the lines of a NAV item together (step 2); the three locked once used. The head office copy and the screens follow
  (steps 1b and 3).
- Promotions on every variant of a NAV item, step 1b: `GET /item/search` items carry `navItemNo` (null without one);
  `GET /nav-item/names?navItemNo=..&navItemNo=..` (read only): `{number: name}` of the NAV item numbers asked (at most
  200, a number no item carries left out), the names of the promotions' NAV targets.
- Promotions on every variant of a NAV item, step 4: `GET /item/lookup?scope&q&page&size` (read only), the target lookup
  of the promotion form: scope ITEM, one list of ERP item lines (every active variant of an ERP item number, its
  lowest id and its number of variants) and item lines, by name and ERP item number, each ERP item line right above
  its own variants; search on code, name, ERP
  item number and barcode; packs and inactive items left out; FAMILY, SUBFAMILY, CATEGORY, SECTION: their active
  rows, with the parent's name. Without ERP item numbers: item lines only, the same statement.
- Promotions on every variant of a NAV item, step 3: the head office copy carries `navItemNo`, `getNavItemNo` and
  `groupNavItemNos` (sorted); the store saves them as they are, never waiting for an item carrying them (a group is
  missing only with none of its rows and no NAV number), and logs one INFO line for a number no item of the store
  carries yet. A copy without them (null / empty) compares equal to an existing promotion: nothing rewritten (EMTOP,
  Happyness). A store of an older build ignores the fields.
- Promotions on every variant of a NAV item, step 2, counted across the cart lines (rule 6a): `POST /price-calculate`
  takes `cartLines` (the cart in order) and answers `acrossLines`; the cart pass (`customerId`) adds `lineResults`, every
  line priced with the cart around it (a cart of one item: its line priced alone). Quantity promotions on NAV targets
  and a NAV free item are accepted; a benefit on both an item and an ERP item number is refused; buy NAV = get NAV is
  a same-item promotion. Cross-product:
  `getNavItemNo`, `freeByItemId`, `entitledByItemId` (cheapest first). Promo code: `navItemNo`, `groupNavItemNos`,
  `getNavItemNo`. Without `cartLines`, or a cart of one line: priced exactly as before.
- Till levels catégorie and section, step 1, API only (ZEN; docs/modules/head-office.md, "Till levels"): read-only POS
  lists `GET /item-category/pos`, `GET /item-family/pos?category={code}` and `?withoutCategory=true`,
  `GET /item-section/pos?subFamily={id}`, `GET /item/pos/by-section/{id}`, the fall-throughs
  `GET /item/pos/without-section/{subFamilyId}` and `GET /item/pos/without-family?category={code}`; a section holds the
  items of its own sous-famille that carry its code. `GET /item/pos/search` adds `categories` and `sections` and a `path`
  on every hit, only where the installation has the level: without catégories and sections (EMTOP, Happyness) every
  new list is empty and the search answer is unchanged.
- Supply invoices of ZEN's NAV, step 9a (the read; docs/modules/head-office.md, "Invoices from the ERP, ZEN"): the
  connector `zen` reads ZEN's posted sales invoices (since moved to ZEN's franchise API, see Enhancements) as Happyness's invoices (by year
  prefix `FVE26` after the head office's highest number, the General Setup "Read ERP invoices after number" as the
  starting point), only the invoices of the stores' ERP customer numbers (every store that has one, active or not:
  erp-api `ErpInvoiceCustomers`, head office `HoErpInvoiceCustomers`; none: nothing read, a warning); item code
  `No~Variant_Code`; a cancelled invoice read past and left out, a corrective one read with a warning; the runs in
  the communications log. Ability `SUPPLY_INVOICES`: `headoffice.supply.source=ERP` is accepted with `zen` (the
  configs keep `HEAD_OFFICE` until the live test, step 9b).

### Enhancements
- Till authorisation, step B: `GET /config` serves `tillActions`, the registry of the five badge actions (`{code, key}`,
  `BadgePermission.key()` = the `till:*` role permission key of step C), empty on a head office; the frontend builds its
  badge lists, labels and filters from it.
- Promotions: a free piece only when scanned (buy N get M), repeated for each group of N + M pieces; the free pieces
  carry RFID tags; a return is whole per item.
- Stock adjustments accept decimal quantities when the store allows them; the till's search runs over the whole
  catalogue.
- `GET /config` gains `cashierClosingTicket`, `navItems`, `itemCategories`, `itemSections` (each read on each call).
- Session report: an undeclared payment method reads null.
- Till authorisation, step C: the till rights belong to the role, five permissions `till:consult-customer-list`,
  `till:make-return`, `till:apply-line-discount`, `till:apply-total-discount`, `till:close-session-with-discrepancy`
  (listed by `GET /app-roles/permissions`, sent with the login's `permissions` as the page permissions); a new store
  database gives the five to every role, a head office none. A badge is a credential only (code, expiry, revoked): it
  opens an action when its owner's role holds it, else `BADGE_NO_ACCESS`. The per-user badge list is no longer read or
  written (`badgePermissions` removed from the user DTO and `PUT /user-account/{id}`).
- Till authorisation, step C: on a store of before, at its first start, once (`TILL_RIGHTS_MIGRATED`), each role gets
  the rights every active user of the role passes today without a badge (an admin: the five; with
  `ALWAYS_SHOW_BADGE_SCAN_POPUP` on: nobody else; else his card's list with a valid badge, the close with a difference
  excepted); the role ADMIN gets the five; rights only added; the role × right matrix logged once. Nothing changes at
  the till on the day of the upgrade.
- Till authorisation, step C: every pass is logged in `badge_scan_log` with `granted_by`: a scan (BADGE) or a pass on
  the role's right (ROLE, no badge code, the owner is the logged user), the latter by `POST /badge/pass {action}` (403
  `TILL_RIGHT_REQUIRED` when the role does not hold it); `GET /badge/scan-history` filters `grantedBy` and its rows give
  it; the statistics count the scans only; a scan logs the scanning user's open session (the till's `sessionId` is no
  longer trusted).
- Till authorisation, step C: closing with a cash difference: the logged user whose role holds
  `till:close-session-with-discrepancy` confirms the difference (`discrepancyConfirmed`) whatever the role's name;
  anyone else brings a badge whose owner's role holds it (2.2.2: an admin by the role enum only, a badge by its list).
- Till authorisation, step D: the server checks the till rights on the requests that do the actions: each manual line
  discount and the manual header discount of `process-sale`, `save-pending`, `update-pending/{id}`,
  `complete-pending/{id}`, the return (`process-return`) and the close with a cash difference. The role's right passes
  (logged ROLE once per request); else the request carries the grant of a badge scan (`tillGrant`, per line, header,
  return, close), used once (logged BADGE with the badge's owner); else 403 `{error: TILL_RIGHT_REQUIRED, action,
  reason, lineIndex}` and nothing of the request is kept. A pending ticket keeps the discounts it held (not larger).
  Promotions, price lists and lines without a source need nothing; the split payment and the head office unchanged.
- Till authorisation, step D: `POST /badge/scan` gives a grant for the actions checked on their request (`grant: {token,
  action, badgeOwnerId, issuedAt, expiresAt}`): one action, the scanning user's open session, single use, good for
  `TILL_GRANT_MAX_MINUTES` (240); only its SHA-256 is stored. Such a scan's success is logged when the grant is used,
  no longer at the scan. `GET /config tillActions` gives `checkedOnRequest`. The close takes `tillGrant` instead of
  `badgeCode` and `badgePermission`.
- Step E: the enum `Role` is retired; a user's role is his AppRole and an administrator the user of the system role
  named ADMIN (`SystemRoles`; the ERP admin pages and the rule giving or removing the ADMIN role use it). The login,
  `UserAccountDTO`, `CreateUserRequestDTO` and `GET /user-account/cashiers` no longer carry `role`; `PUT
  /user-account/{id}` no longer reads it; creating a user needs `appRoleId`. Users of before without an AppRole get the
  role named as their enum value at the start (as before, now by JDBC).
- Till rights, discount sources: every discount of a sale or pending request needs the right (or a grant) unless the
  server verifies its source: PROMOTION with an existing active promotion, SALES_PRICE / SALES_DISCOUNT with the item's
  price list discount for the customer (not a larger percentage). A source missing, unknown or not verified counts as
  MANUAL (403 `NO_GRANT` without the right). `save-pending` and `update-pending/{id}` now store each line's and the
  header's discount source and promotion, so a recalled ticket keeps them; a ticket parked before counts as MANUAL and
  passes on the discounts it held.
- Item variants (step 11c): the return screen's ticket lookup and the return voucher lines give the item's
  `variantDescription` (`ReturnHeaderAPI`), so the till and the tickets show "name — variant" (null for the other
  customers: the name alone, as before). The sale lines already carried it through the item.
- Item variants (step 12a): ZEN's connector reads ZEN's real barcodes page `barCodes` (`itemNo`, `variantCode`,
  `barCode`, `lastModifiedDateTime`, `id`) instead of Happyness's `ItemBarCodePOS`; the barcode cursor is
  `lastModifiedDateTime` in epoch milliseconds (NAV's empty date: 1), a full page completed with every row of its last
  millisecond so that none is skipped and the run ends caught up; a barcode changed in NAV is read again.
- Item variants (ZEN), clearance at the till: a point de stock row with clearance true and a clearance price above 0
  sells at its clearance price (before VAT, the item's VAT); the head office sends it as the item's price to the stores
  of the point (`HoCatalogueService.pointCopy`, one rule `StockPointPrice`), with `clearance` and `publicPrice` for the
  till's display; a clearance change reaches the stores as any row change. The head office pages give
  `clearanceApplies` and `sellingPrice`. EMTOP and Happyness unchanged (no clearance).
- ERP items page at a store: `GET /nav-item/variants` gives each variant's `clearance`, `publicPrice` and `ownPrice` as
  the till has them (null at a head office and for the other customers), so the page strikes the public price as the
  till does.
- Item variants (ZEN): the connector builds the variant description from the size, colour and choice descriptions
  ("Taille Standard / VERT PISTACHE / 1er Choix", the blank ones left out) and no longer reads NAV's
  `variantDescription` (always the item description on ZEN's platform); a change of one of them changes the item. The
  item name stays NAV's item description.
- Fiches items card (`GET /admin/headoffice/item-catalogue/card`): `storeStocks`, the stock each active store last sent
  for the card's item codes (`ho_store_stock`, one query, by store code then item code), and `header.withStoreStocks`;
  empty where no store sends its stock. Parameters and the other fields unchanged.
- Fiches items list (`GET /admin/headoffice/item-catalogue`): `sort=variants` (the line's variant count) and
  `sort=price` (its smallest price with VAT, lines without a price last both ways), each then by code.
- Network stock (`GET /admin/headoffice/stock`): `stock=ALL|IN_STOCK|ZERO|BELOW_ZERO` on the columns shown (the head
  office's stock where it keeps one, and the stores shown; `belowZero=true` still means `BELOW_ZERO`), and the item
  filters `familyId`, `subFamilyId`, `divisionCode`, `categoryCode`, `sectionCode`; native SQL built with only the
  filters set (`HoNetworkStockQuery`).
- Network stock, step 2: `GET /admin/headoffice/stock` sorts on `code` (natural, the default), `name`, `headOffice`,
  `store-<id>` (items the store never sent last) and `total` (the active stores; with 2 stores shown or more), `dir`;
  rows give `itemId`, `navItemNo` and `totalStores`, the answer `withTotal`. `GET .../stock/own`: `stock`
  (IN_STOCK, ZERO, BELOW_ZERO on the row's quantity), `sort` (store, code, name, quantity, storeTime, receivedAt), `dir`;
  default order store code then item code (was store id).
- Classification column (every items page, catégorie › famille › sous-famille › section): the filter choices of
  `GET /admin/headoffice/item-catalogue/filters` give `parentCode` (a family's catégorie, a section's sub-family code)
  for the level filters' narrowing; the rows of `GET /admin/headoffice/stock-points/items` (and `/items/{rowId}`) the
  item's `categoryCode`, `categoryName`, `sectionCode`, `sectionName`; the barcode rows (`GET /item-barcode/list`,
  `/item-barcode/items-without-barcode`) the item's `categoryCode`, `sectionCode`. All nullable: null on a customer
  without catégories and sections (EMTOP, Happyness). No filter, sort or other answer changed.
- Supply invoices of ZEN, on ZEN's franchise API (its NAV team moved them): the connector `zen` reads
  `api/sat/franchise/v1.0/companies(<id>)/salesInvoices` (the zsretail API's company id) with the lines
  `salesInvoiceLines`, instead of NAV's OData V4 page `SalesInvoice`; the camelCase fields (`number`,
  `sellToCustomerNo`, `lineType`, ...); the totals from the header (`amount`, `amountIncludingVAT`, the VAT their
  difference), the lines checked against `amount`; no `$select` on the header, so `cancelled` and `corrective` are read
  once the page gives them (not yet: until then every invoice is read and sent); a `currencyCode` that is not blank
  gives a warning. Item code, line types, costs at the store and the head office flow unchanged.

### Fixes
- ERP jobs no longer stop for good on a NAV call that never answers (Emtop 1.12.1, 2026-10-22: Import Customers waited
  on NAV from 14:18 and no job ran by itself again, only "Run now"): the emtop connector's client has a connect timeout
  (30 s) and a read timeout (600 s of silence, not the length of a read), like the happyness and zen connectors.
- Promotions, group of items (Emtop 1.12.1: a group saved with one item): the back end no longer depends on what the
  screen sends. `groupItems` is read by distinct id (`{ id }`, `{ id, itemCode }` or a full item give the same group)
  and `PromotionService.save` loads those ids from the database; an unknown id or an item without an id is refused.
  `Item` equality is unchanged.
- Quantity promotions count the whole pieces of every cart line of their target (rule 6a, every customer, decided
  2026-10-23): a minimum quantity or a "buy N get M free" on a famille, sous-famille, section, catégorie, group, NAV
  item or all items read each line alone (2 shirts of one famille in two lines never reached "buy 2"); the cross-product
  buy side summed each line's floor (1 + 1 pieces never reached N = 2). Level by level (row, NAV item, group, section,
  sous-famille, famille, catégorie, all items), each level counting only the lines no earlier level took; free pieces
  cheapest first, then cart order; a free promotion giving a free piece takes every line it counts. A cart of one line
  is priced as before. Check EMTOP and Happyness quantity promotions on other scopes than ITEM before deploying.
- `Item` equality, root cause of the group saved with one item (Emtop 1.12.1): two items are equal when they have the
  same id (read through `getId()`, a Hibernate proxy equals its item), an item without an id only to itself, one hash
  for every item; Lombok's equality left the id out, so items with only an id were all equal. The other maps keyed by
  an item hold saved rows (invoice and purchase invoice lines grouped by item, head office supply prices): unchanged.
- Promotions page of a store (`POST /promotion`, `PUT /promotion/{id}`): a promotion refused by the save rules (a group
  without items, a catégorie or section promotion without its target, the NAV targets' rules) answers 400 with the
  reason, as the head office does; it answered 500.
- Fiches items list (`GET /admin/headoffice/item-catalogue`): failed on SQL Server ("duplicated sql alias []", the page
  showed no item): every column of its native queries now has its own alias.
- Badge scan history: the statistics count every row of the period, the passes on the role's right (ROLE) with the
  badge scans (BADGE), as the list shows them (the tiles said 19 for a list of 20).
- Batch 3 (test log 2026-10-17): a scan of a known barcode whose item is inactive answers 404 with `inactive: true`
  (the till says "Inactive item"), and an inactive item is never found by the scan (I-04); points removed on a return are
  rounded down as the points earned, the money returned at the sale's rate (24.657 TND returned removes 24, was 25), a
  tiered program still removing what the money kept loses to a lower tier (I-57); the head office ticket and return
  details, network stock and delivery note lines give the item's `variantDescription` when the head office item has one
  (I-24); the sales history list gives `loyaltyCardNumber` (I-54); `GET /promotion/paginated` takes `active`
  (true / false, none: all).
- Invoices (test log I-71): the invoice header's and lines' amounts (HT, VAT, discount, TTC) are stored to the millime,
  half up, on every save, as the tickets (I-07); the header is the sum of the rounded lines. Unit prices unchanged;
  invoices stored before are not corrected.
- Sales report (test log I-67 re-test): the report answered 500 in every grouping since the points fix (HQL
  `unexpected token: /`: Hibernate 5 takes a single term after `THEN`); the points share is in parentheses.
- Stock report: a negative stock has its own status `NEGATIVE` (was `OUT`, test log I-52). Statistics: a KPI delta is
  null, no comparison, when the previous period is 0 (was 0.00, test log I-51).
- Sales report (test log I-67): the loyalty points spent are taken off as the ticket discount, in every grouping, so the
  report adds up to the tickets' paid total; the points share is in the discount column.
- Invoice made from tickets (test log I-63): a ticket with a ticket discount, a cart promotion or points spent adds one
  "Remise ticket <number>" line (HT, VAT, TTC negative), so the invoice adds up to what was paid; the ticket's lines are
  unchanged and a ticket without a reduction gives the invoice of before.
- Head office BL sent with items without a supply price (test log I-35): the validation's answer lists them
  (`missingSupplyPrices`) and logs one WARN line; the BL is sent as before (their supply invoice, and so the store's cost,
  wait for a price).
- Reports grouped by family (test log I-66): the sales and purchase reports count the items without a family, under
  "—" (they were left out).
- Statistics (test log I-49, I-50): "Top 5 products" counts the items without a family (family "—"); the payment split's
  cash is net of the change given back, as the ticket Z (it counted the cash tendered).
- A return's total and a session's expected cash to the millime (test log I-07): `total_return_amount` and `real_cash`
  stored rounded half up; the closing cash check compares the rounded expected cash.
- Return vouchers to the millime (test log I-07): `voucher_amount` and the amount used are stored rounded half up, and a
  voucher payment debits the voucher with the payment's rounded amount (remaining and "fully used" read on the millimes),
  so the voucher and its payment carry the same value.
- Ticket amounts to the millime (test log I-07): a ticket's amounts, its lines' amounts and its payments are stored
  rounded to 3 decimals, half up, on every save (`roundAmounts` of `SalesHeader`, `SalesLine`, `Payment`; unit prices and
  percentages untouched); paid vs total is checked on the rounded values with the till's tolerance of 0.010 (a sale more
  short is refused, before nothing was checked) and the change is rounded paid − rounded total (no more 0.0002). Tickets
  stored before are not corrected; vouchers and the session's real cash are not covered.
- Ticket HT and VAT after a ticket-wide reduction (test log I-48): a ticket with a ticket discount, a cart promotion or
  loyalty points spent stores the HT and VAT of what was paid, spread over the VAT rates in proportion to the lines'
  TTC as the ticket X / Z spreads them (`SalesHeaderService.applyTicketReductionToTotals`), so HT + VAT + stamp = total
  on the receipt, the ticket and the head office copy (85.252 = 71.640 + 13.612, was 79.600 + 15.124). The lines keep
  their amounts before the reduction; a ticket without one keeps the till's values. The ERP ticket export takes its
  gross from the lines, so NAV receives the same discount % as before. Tickets stored before are not corrected.
- Users (`/user-account`, test log I-21): nobody changes the role of his own account, and only an administrator gives
  or removes the Administrateur role, on an edit or a new user; a refused change answers 403 with the reason in French
  (`RoleChangeRefusedException`). A responsible could make himself Administrateur.
- The closing cash check compares cash with cash.
- The return's ticket lookup refuses a ticket that is not completed.
- The RFID Tags page list on SQL Server (Msg 402); a pending ticket paid with its tags no longer breaks
  `uk_rfid_sale_tag_header_epc`.
- A FREE_QUANTITY discount in the session report.
- ZEN's barcodes (step 12a): the run no longer ends on "rows at or below the cursor". NAV keeps the dates in SQL
  datetime (1/300 s) and rounded the filter's cursor + 1 ms back to the cursor; the filters are now
  `lastModifiedDateTime gt <cursor>` and, to complete a full page, `eq <its last time>`.
- Head office link (store): after a "Run now" the job's next run comes from the end of that run, 5 s later when it has
  more to do (e.g. the catalogue copies down by cycles of 1,000), else its frequency; it stayed at the time the
  schedule had computed before (30 min for the copies), also when the page stopped waiting after 30 s.
- Speed with a large catalogue (ZEN's test head office, 21,903 items): the page "Items by point de stock" without a
  search no longer reads every item's barcodes (its query took minutes; the barcode search is only in the query of a
  search); the store reads the tracking rows of a page of copies down in one query, not one per record (each read
  scanned `hol_down_record`); a page of barcodes is read with its items in one query; a store's pull reads its changes
  in the new index alone (the domain cast to `varchar`). Same answers and rows as before.
- Speed of the copies down, barcode phase (store): each barcode received read the old `item.barcode` field twice, a
  scan of `item` each time (3–5 s per page of 100 on 21,904 items); now one read, on an index.

- Head office link (store), copies down: a slow head office no longer stops the catalogue catch-up for 30 min. The
  pull has its own read timeout (60 s, `headoffice.copies-down.read-timeout-seconds`; heartbeat and pushes keep
  10 s); a read timeout is `TIMEOUT` "head office answered too slowly (read timeout 60 s)", not OFFLINE; a run that
  failed on a timeout or an I/O error runs again 10 s later, up to 3 times ("retry in 10 s (1/3)"), the 4th back to
  the frequency with one WARN line; a failed pull is logged at WARN (was INFO).
- ERP catalogue, items step (speed): a packet of items reads its existing items in one query by ERP id and one by
  code, the families and sub-families once, instead of up to five SELECTs per row (each scanning `item`, which has no
  index on `erp_external_id`, and flushing the packet); the item and point de stock row updates go by JDBC batches of
  100 (that transaction only). One INFO line per items step (rows read, equal, new, changed, written, ms) and per
  packet. Unchanged rows were already never written (the engine compares every field).
- ERP catalogue run: a page read that fails on an I/O error or a timeout (e.g. a VPN drop) is read again once 5 s
  later, with one WARN line, for every connector; a second failure fails the step as before; cursors and
  checkpoints move only on a read that succeeds.
- Security (step S): the `/user` controller is removed (`UseAccountAPI`: generic CRUD on the raw `UserAccount`, password
  hash included, and `PUT /user/{id}/role`, which set the role enum without the I-21 check), and so are the unlogged
  badge lookups `GET /badge/by-badge/{code}`, `POST /badge/check-permission`, `GET /user-account/by-badge/{code}`,
  `GET` and `PUT /user-account/{id}/badge`; no caller in the front.
- Security (step S): the badge scan history reads (`/badge/scan-history`, `/badge/{code}/scan-history`,
  `/badge/scan-statistics`) answer 403 unless the role holds `read:admin-badge-scan-history` (any logged user read them),
  and give flat rows (`BadgeScanLogDTO`, the fields the page reads) instead of the entity, which carried both users'
  `UserAccount` (password hash, badge code): the "Scanned by" and "Badge owner" columns are filled again; no badge code
  in the rows nor in the statistics (`topBadges` removed), which give `failedScans` (the "Failed" card showed 0).
- Security (step S): the badge of a deactivated user is refused: at a scan `BADGE_OWNER_INACTIVE` (logged like the
  other refusals), at the close with a cash difference as an unknown badge. It opened every action before.
- Security (step S): badge codes are unique in the database (filtered index `ux_user_account_badge_code`, created by
  the script, or at the start of a new database by `UserBadgeCodeIndex`); a generated code takes its 4 digits from
  `SecureRandom` (was `java.util.Random`); a new database's responsible gets a generated badge code, logged once at the
  first start, instead of the fixed `RESP-BADGE-001` written in the source.
- connector-zen: stockPoints new fields — HT prices (unitPrice, clearancePriceExclVAT), vatPercent, the three blocked
  flags. `publicPrice` and `clearancePrice` are the prices with VAT and were read as the prices before VAT (a till sold
  19.50 × 1.19); they are now a check only (a pair that does not agree with the price before VAT × VAT is noted). VAT
  from `vatPercent` (absent: `erp.zen.default-vat`); `itemBlocked`, `variantBlocked` or `stockPointBlocked` true makes
  the row inactive, each noted; the guessed `active` and `vat` fields are gone. A row of the old page (`publicPrice`, no
  `unitPrice`) fails the read of its location, nothing applied. The engine compares a clearance price at 5 decimals.
  **Deploy**: on a head office that already read ZEN's rows, reset the points' checkpoints (`items.since:*` keys of
  `erp_catalogue_state`), else the rows NAV does not change again keep the price with VAT (docs/modules/erp-sync.md).
### DB script (`db/3.1.0/update.sql`, store and head office)
- RFID tables on a store: `rfid_reader` (with `min_signal`), `pos_machine`, `rfid_tag`, `rfid_sale_tag`.
- Payment method "Retenue à la source", inactive (kept as it is where EMTOP 1.12.1 has it).
- Promotions by catégorie and section: nullable `promotion.item_category_id` and `item_section_id`, their foreign keys
  (only when the column has none) and indexes, store and head office; re-runnable, no data changed.
- Promotions on every variant of a NAV item: nullable `promotion.nav_item_no` and `get_nav_item_no` (varchar(255), as
  `item.nav_item_no`), index `idx_promotion_nav_item_no`, table `promotion_group_nav_item` (`promotion_id`,
  `nav_item_no`, primary key both, foreign key to `promotion`) with index `idx_promo_group_nav_item_nav`; store and head
  office, re-runnable, no data changed.
- Item variants: 14 nullable columns of `item`, `item_family.category_code`, tables `item_category` and `item_section`,
  `ho_stock_point_item.clearance` and `clearance_price` (head office), index `ix_item_nav_item_no` (plain, not filtered).
- Item variants (ZEN): `item.variant_description` rebuilt from `size_description`, `color_description`,
  `choice_description` (" / ", the blank ones left out, null when none) for the items with a `nav_item_no`;
  re-runnable.
- Clearance at the till (ZEN): nullable `item.clearance` (bit) and `item.public_price` (float), store and head office
  (written on a store only, by the copies down); re-runnable, no data changed.
- Speed, the ERP import: indexes `ix_item_erp_external_id` (`item.erp_external_id`) and
  `ix_item_barcode_erp_external_id` (`item_barcode.erp_external_id`), store and head office; re-runnable.
- Speed: indexes `ix_item_barcode_item` (`item_barcode.item_id`) and `ix_item_barcode` (`item.barcode`), store and
  head office; on a head office
  `ix_ho_down_change_pull` (`domain`, `change_version`, `store_id`, `record_code`) replaces `ix_ho_down_change_version`.
  Re-runnable, no data changed.
- Security (step S): filtered unique index `ux_user_account_badge_code` (`user_account.badge_code`, not null), store
  and head office; skipped with a warning when two users already share a code; re-runnable, no data changed.
- Till authorisation, step C: `badge_scan_log.granted_by` (varchar(10), nullable; the rows of before set to `BADGE`)
  and `scanned_badge_code` nullable, store and head office, re-runnable (also at each start, `TillSchemaUpgrade`). The
  till rights are given to the roles by the first start, not by the script (it must read `ALWAYS_SHOW_BADGE_SCAN_POPUP`
  first). `user_account.badge_permissions` is kept, unused (deprecated, dropped in the next version).
- Till authorisation, step D: table `till_grant` on a store (the grants of the badge scans: token SHA-256, action,
  session, user who scanned, owner, badge code, issued, expires, consumed, by what); re-runnable, no data changed.
- Step E: `user_account.role` nullable (its type kept; also at each start, `TillSchemaUpgrade`), kept unused
  (deprecated, dropped in the next version); the users without an AppRole given the role of their enum's name. Store
  and head office, re-runnable.
- Discount sources of pending tickets: `sales_line` / `sales_header` `.discount_source` and `.promotion_id` made sure
  of (they exist already); nothing filled in, the pending tickets of before keep nulls. Re-runnable.
- ZEN's clearance price before VAT keeps 5 decimals: `ho_stock_point_item.clearance_price` `numeric(18,5)` (head
  office; a column made with 3 decimals widened, its values kept); re-runnable.
- `APP_VERSION` 3.1.0 and its notes.

### Config
- `rfid.enabled` (store, default false).
- `erp.connector=zen` and `erp.zen.*` (`base-url`, `company` or `company-id`, `domain`, `username`, `password`,
  `default-vat`, `packet-size`, `dry-run`, page names); deploy files `configs/customers/zen-headoffice.properties` and
  `zen-store.properties`.
- `erp.zen.default-vat`: the VAT of a stockPoints row without `vatPercent` (the page gives it since 2026-10-24).
- `erp.zen.page.barcodes` defaults to `barCodes` (step 12a; was `ItemBarCodePOS`).
- `erp.zen.invoices.*` (step 9, all optional): `page` (`salesInvoices`), `lines-expand` (`salesInvoiceLines`),
  `api-path` (`api/sat/franchise/v1.0`), `number-prefix` (`FVE`), `page-size` (50, 1 to 1000), `seller-name` (`ZEN`).
  The company as for the other pages (`company` or `company-id`: the invoices API is under the same `companies(<id>)`);
  `configs/customers/zen-headoffice.properties` names ZEN's company `ESP`.
- `headoffice.copies-down.read-timeout-seconds` (store, default 60): the read timeout of the pull of copies down.
- `erp.emtop.connect-timeout-seconds` (default 30) and `erp.emtop.read-timeout-seconds` (default 600): the emtop
  connector's NAV timeouts.
- General setup `CASHIER_CLOSING_TICKET` (`Z`, the default, or `DECLARED`).
- General setup `ALWAYS_SHOW_BADGE_SCAN_POPUP` removed (till authorisation, step C): no longer created; on a store its
  row is read once by the till rights migration, then deleted. `TILL_RIGHTS_MIGRATED` (read only): written once by that
  migration, with its date and the role × right matrix.
- General setup `TILL_GRANT_MAX_MINUTES` (store, default 240): the minutes a badge scan's grant stays good when no
  request used it (till authorisation, step D).

## 2.3.0 — 2026-10-11 (tag `v2.3.0`)

### Enhancements
- No functional change from 2.2.2: the store and the head office are two applications, each its WAR deployed as
  `zsretailws` (code cleanup, projects erp-api, connectors, core, store, headoffice, network-tests).

### DB script
- `APP_VERSION` 2.3.0 and its notes.

### Config
- The outside file names no type: remove `spring.profiles.active` and `node.type`; choose the ERP with
  `erp.connector`; rename `erp.dynamicsnav.*` to `erp.emtop.*` and `erp.navpospages.*` to `erp.happyness.*` (an old line
  stops the start, docs/deploy-note.md).

## 2.2.2 — 2026-10-10

### Features
- Returns with decimal quantities (when allowed), the amount the share of the line sold.
- Till: hide families and sub-families without an item to sell; a "Without sub-family" tile.
- Company information, "Sale ticket" block (address, footer text, thank-you line, "ZS Retail" mention).
- Store setting "Show amounts with 3 decimals on the POS screens".

### Enhancements
- An administrator is never asked for a badge at the till; at closing with a difference, the administrator sees the
  difference and confirms it.

### Fixes
- A fixed-amount promotion larger than the line no longer writes negative amounts; a decimal quantity typed when not
  allowed is refused with a message.

### DB script
- `return_line.quantity` and `ho_return_line.quantity` become DECIMAL(18,3); five nullable columns of the company
  information (the sale ticket's identity); `APP_VERSION` 2.2.2 (needs 2.2.1).

### Config
- General setup `POS_AMOUNTS_3_DECIMALS`, `POS_HIDE_EMPTY_FAMILIES` and `POS_HIDE_EMPTY_SUB_FAMILIES`, created at the
  first start, off.

## 2.2.1 — 2026-10-10

### Features
- Decimal quantities (up to 3 decimals) at the till, in the stock and its movements, the inventory count, the receptions
  and the head office's tickets, stock and ERP invoices.

### Enhancements
- The line amount of a decimal quantity is computed by the server (unit price with VAT × quantity, to the millime);
  pages show decimals untruncated; where decimals are not possible yet, a refusal names the item.

### Fixes
- Tax stamp: one rule for the till and the server.

### DB script
- The quantity columns (stock, sales lines, stock movements, head office copies, inventory counts, ERP invoices, BLs and
  receptions, purchase invoices) become DECIMAL(18,3), one transaction per column; `APP_VERSION` only when all are done.

### Config
- General setup `ALLOW_DECIMAL_QUANTITY`, created at the first start, off (off: as in 2.2.0).

## 2.2.0 — 2026-10-09

### Features
- Head office with the ERP catalogue: several points de stock (one ERP location each), read by the items job; each
  store receives only the items of its point, with their name, family and price there.

### Enhancements
- ERP invoices: a warning names the items not in the store's point de stock.

### DB script
- `ho_store.stock_point_id` and the last read columns of `ho_stock_point`; the tables `ho_stock_point` and
  `ho_stock_point_item` are created by Hibernate at the first start.

### Config
- `erp.navpospages.location-code`, `invoices.years` and `invoices.start-number` are no longer read (points created
  at the head office; the start number in General setup).

## 2.1.0 — 2026-10-08

### Features
- Head office: a new installation type that manages stores and never sells (stores, keys, their sales, returns and
  sessions); promotions and loyalty decided by the head office (one member register for the network); items and selling
  prices decided by the head office (base prices, price lists per store); supply by the head office (purchases, stock,
  BLs, reception at the store, the stock of every store); invoicing of deliveries to franchise stores; ERP invoices read
  from Business Central for a head office with the ERP catalogue.
- Inventory count imported from an Excel file.

### Enhancements
- A manual stock adjustment records its movement; editing an item no longer replaces its stock.

### DB script
- New nullable columns of existing tables; the `ho_*` (head office) and `hol_*` (store linked to one) tables are
  created by Hibernate at the first start; nothing dropped (the franchise columns stay, unused).

### Config
- One outside file per installation (database, port, log, ERP, head office address and key) and a preset (store, store
  ERP, head office, head office ERP, network store, network store ERP); the franchise profiles removed.

## 1.12.1 — 2026-10-12 (tag `v1.12.1`, hotfix of 1.12.0)

### Features
- Payment method "Retenue à la source" (`ENCAISS-RS-CLT`) for EMTOP.

## 1.12.0 — 2026-10-02

### Features
- Promotions: a new scope "All items", for an item no narrower promotion covers.
- Loyalty: earning tiers by ticket amount.

### Fixes
- Pending tickets earn and use loyalty points like a direct sale, with the tax stamp line and the loyalty block.
- Points conversion: the same ceiling at the till and on the server.
- Returns: only the points earned by the items returned are taken back, the points used are given back in proportion.

## Before 1.12.0

1.2.5 to 1.11.0: the changes are described in the release notes of each `db/<version>/update.sql`.
