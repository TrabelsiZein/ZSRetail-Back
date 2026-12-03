# Conventions — 3.6.0 design and steps

Agreed with Zein on 2026-11-27 (`release/3.6.0`). An organisation (a ministry, a company) signs a convention with the
retailer and gets cards; a member who shows a card gets a benefit at the till. This file is the design and the order of
the steps; when a part is built, what it did goes to the module doc (`docs/modules/conventions.md`) and to both
CHANGELOGs. **The decisions below are the reference**: where an older plan says otherwise, they win.

## The rules that frame everything

- **The benefit is not in this module.** It is an existing promotion with one more condition, "reserved to convention
  X" (step 2). No second pricing engine, no copy of the promotion code.
- **A convention line on a ticket keeps `discount_source = PROMOTION` and its `promotion_id`**, as today. No new discount
  source. The convention and the card are kept on the ticket (later step: the sales header, and a nullable convention
  reference on the sales line).
- **Nothing about conventions is sent to any ERP.**
- **Zero impact when the module is off**, and zero change for EMTOP, Happyness, ParaFendri and ZEN when no card is on a
  ticket.
- **Nothing is deleted once used**: a convention is suspended, a card is blocked. No usage table: the usage is read
  from the tickets.

## What 3.6.0 contains, and what it does not

**In 3.6.0**: conventions with **cards** (made, imported, added by hand, blocked, exported for the printer), a
promotion reserved to a convention (its benefit), the card at the till with the limits (per day, per month, amount per
month), the returns giving a use back, the Relevé (store and head office, with its Excel file), the head office's
overruns page (with its Excel file), the convention in the tickets histories and the return details, and a head office
owning the conventions of the stores that take its promotions.

**Not in 3.6.0**:
- **"Sans carte" (`NO_CARD`, part C7) is not built and is switched off.** The admin offers cards only, and the back
  end refuses a convention saved "without a card" (`CONVENTION_NO_CARD_UNAVAILABLE`). The enum value and its code
  stay for a later version; a convention already `NO_CARD` keeps it and may change to cards.
- **"Achetez N, obtenez M gratuit" is not available with a convention**: a promotion of that kind (or "buy A, get B")
  cannot be reserved to a convention (`CONVENTION_PROMOTION_KIND`).
- **No credit sale to the organisation**: the member pays the ticket at the till like any customer; nothing is
  invoiced to the organisation or left to pay on its account.
- **Bons d'achat are a separate topic**, not part of this module (a voucher used at the till is a payment, as
  today).

## Decisions (2026-11-27)

1. **Switch** `convention.enabled`, default `false`, on a store and on a head office. A blank value or a missing line is
   `false`. A wrong value: one WARN and the module stays off, never a startup stop (as `communication.enabled`). Off =
   no API bean = 404.
2. **Owner: the conventions follow the promotions.** A store that owns its promotions owns its conventions. A store
   whose promotions are owned by the head office (`ownership.promotions=HEAD_OFFICE`): the module is hidden there until
   step 6 (no menu; the writes answer 409). The read-only pages come with step 6.
3. **The event log is store-only**: the head office's changes are not in it in step 1. Accepted.
4. **Recognition, a setting per convention**: `CARDS` (the default for a new convention) or `NO_CARD`.
   - `CARDS`: cards generated, imported, or one card added by hand (a lost card replaced).
   - `NO_CARD`: the cashier picks the convention and types the member's number, kept on the ticket; the limits count
     per (convention, member number). **Not in 3.6.0** (2026-12-03): C7 is not built, `NO_CARD` is switched off
     (`CONVENTION_NO_CARD_UNAVAILABLE`).
5. **No holder identity rule.** No `holder_identity` column, no `HolderIdentity` enum, no NOT_ASKED / OPTIONAL /
   REQUIRED, no refusal of a card without a name; the import never refuses a line for a missing name. The card alone
   gives the benefit. The holder's name, phone and employee number stay on the card as optional information, never
   checked anywhere.
6. **Card numbers**: A-Z, 0-9 and `-`, at most 40 characters, trimmed and upper-cased in code (SQL Server's collation
   ignores case, the tests' H2 does not). Unique in the whole installation, not per convention.
   - Generated: prefix (default the convention code) + `-` + 5 digits (`MIN-00001`). Prefix and padding are fixed once
     the convention has a card. At most 5,000 per generation. No check digit.
   - Generation, import and the card added by hand refuse a number equal to an existing item code, item barcode or
     loyalty card number (the till's scan must never hesitate).
   - Step 3, C1 (2026-11-28): and any number of the loyalty cards' range, `LYL-...` (a prefix making such numbers is
     refused too): every loyalty card number is made there by the server, so no convention card may take one.
7. **Import (Excel)**: the good lines are kept; the refused lines are answered with their reason. Columns: number,
   then optional holder name, phone, employee number.
8. **Export (Excel, for the card printer)**: writes one event. `exported_at` on the card, and the option "only the
   cards never exported". Columns: card number, convention code, convention name, organisation, holder name, employee
   number.
9. **Delete**: only a convention with no card. A card is never deleted in step 1, only blocked.
10. **A convention has a name** (its own label) **and an organisation** (text, required).
11. **Two rights**: `read:admin-conventions` and `write:admin-conventions`, the same keys on both applications (as
    `read:admin-communication`; no `admin-headoffice-` twin key).
12. **Limits** (for the later steps, written now), counted per card (per member number with `NO_CARD`):
    - max uses per day, max uses per month, max amount per month; empty = no limit.
    - **Corrected 2026-11-28 (step 3):** "max amount per month" = the amount paid on the **convention lines only**
      (`sales_line.convention_id`), after the ticket discount, of the validated tickets that carry the card, minus the
      returns, each given back to the month of its original sale. Public lines never count. Held tickets do not count.
    - **One use** = a validated ticket with at least one convention line (a ticket carrying the card with public lines
      only is not a use). ~~A return never gives a use back.~~
    - **Decided 2026-11-29 (Zein, before L1), replacing the above where they differ:**
      - the amount counted is the part given at the **convention price** (g × C after the ticket discount; g = 1 until
        L2's cap), VAT included; the loyalty points, vouchers and meal tickets count as paid (they are payments);
      - a ticket discount **reserved** to the convention also makes the ticket a use, and its goods count like
        convention lines;
      - the parts of one split table count as **one** use (S1, decision 4);
      - a card with no limit still gets its figures stored;
      - **option B**: the return that closes a ticket's last counted line gives its use back; a partial return gives
        nothing back;
      - the day and the month: the calendar day and month of `completedDate`, the server's clock; a return goes back to
        the month of the original sale.
    - **Step 3: the limits are counted in the store database.** The network count (the head office owns the
      conventions, the limits hold for the network: the store asks the head office when it answers, otherwise it uses
      its own count; a sale is never blocked because the head office is unreachable; the overruns go to a report) comes
      with step 6.
13. **"Buy N, get M free" is not offered with conventions**: the form does not offer it and the back end refuses it.
    Built only if a customer asks.
14. **The convention line keeps the PROMOTION discount source**; the convention and the card are kept on the ticket.
    Nothing new goes to any ERP.
15. **The holder's phone never appears in event values.**
16. **Kept for their steps**:
    - a promotion reserved to a convention is never sent to a store older than 3.6.0 (it ignores the unknown field and
      would give the benefit to everyone) and never applies where the module is off (off = not eligible);
    - `BLOCK_RETURN_FOR_PROMOTION` against convention lines (step 4);
    - the sales copy and the head office's ticket tables carry the convention code and the card number, never ids
      (step 6).

## Step 1 — the conventions and their cards (admin only)

Back end first, then the front. Each part is testable alone and has its commit.

### B1 — the switch (done 2026-11-27)

- `NodeOwnership.CONVENTION_KEY`, `isConventionSet` (the `communication.enabled` rule: blank or missing false, a wrong
  value one WARN and off), read in `resolve`.
- `Installation.CONVENTION` (store and head office), `ApplicationModeService.isConventionEnabled`, the startup summary
  "conventions on".
- `GET /config` `conventionEnabled` (`AppConfigDTO`, last field).
- `convention.enabled=false` in core's `application.properties` (both applications read it), the commented line in
  `docs/config/reference-store.properties` and `reference-headoffice.properties` (configs/machine-model.properties until 2026-11-30).
- `db/3.6.0/update.sql`: the version step only (refuses a database not at 3.5.0 or 3.6.0; a second run is harmless).
- Tests: `ConventionKeyTest`, `AppConfigAPITest`, the configuration keys record ("keys 124"). No bean depends on the
  switch yet: the installation beans record is unchanged.

### B2 — the tables (core, both applications; done 2026-11-27)

`core.convention`: the entities `Convention`, `ConventionCard`, the enums `ConventionStatus`, `ConventionRecognition`,
`ConventionCardStatus` (the origin is `RecordOrigin`), the repositories `ConventionRepository` (`findByCode`) and
`ConventionCardRepository` (`findByCardNumber`); the later parts add their queries.

Delivered by `db/3.6.0/update.sql`, run by hand before the first start of the code: the statements Hibernate itself
writes for SQL Server, word for word (`ConventionTableTest` generates them and finds each one in the script), each guarded
by name (`IF OBJECT_ID`, `sys.indexes`), the same script on a store and a head office; it passes on a database already
at 3.6.0. `ddl-auto=update` stays: run the script first. Every text column is nvarchar (JDBC sends nvarchar: a varchar
index would be scanned; the till's card lookup must seek), but for `_BaseEntity`'s audit columns `created_by` /
`updated_by` (varchar(255), as in every table). The defaults (`df_*`) only serve a row inserted by hand: the application
writes every column. Run 2026-11-27 on `pos_headoffice`, `pos_store_b`, `pos_franchise_customer` (twice each); a start of
store B afterwards changed nothing on the two tables (columns, types, lengths, nullability, defaults, constraints,
indexes and their dates the same before and after).

`convention` (`Convention`, `_BaseEntity`; `active` written true and never read, `status` is the truth):

| Column | What |
|---|---|
| `code` nvarchar(30), not null | A-Z, 0-9, `-`; fixed once created (the copies down go by code, step 6). Unique `uk_convention_code` |
| `name` nvarchar(150), not null | The convention's own label |
| `organisation` nvarchar(150), not null | The organisation that signed |
| `start_date` date not null, `end_date` date null | End on or after the start; empty = no end |
| `status` nvarchar(20) not null, default `ACTIVE` | `ACTIVE` / `SUSPENDED`. "Expired" and "not started" are worked out from the dates, never stored |
| `recognition` nvarchar(20) not null, default `CARDS` | `CARDS` / `NO_CARD` |
| `max_uses_per_day`, `max_uses_per_month` int null; `max_amount_per_month` float null | Empty = no limit, otherwise above 0 (float as the sales amounts; Hibernate writes `double precision`, SQL Server's `float(53)`) |
| `card_prefix` nvarchar(30) null | Empty = the code; fixed once a card exists |
| `card_digits` int not null, default 5 | The digits after the prefix and `-` of a generated number; fixed once a card exists |
| `last_card_seq` bigint not null, default 0 | The generation counter, taken under a row lock in the generation's transaction; a number already used anywhere is skipped. Never read from the highest card number (imported numbers and two admins at once would break it) |
| `origin` nvarchar(20) not null, default `LOCAL` | `RecordOrigin` (HEAD_OFFICE: a copy received, step 6); never read from a request |

`convention_card` (`ConventionCard`):

| Column | What |
|---|---|
| `card_number` nvarchar(40), not null | Unique `uk_convention_card_number` (the whole installation; also the till's lookup later). Fixed once created |
| `convention_id` bigint not null | `fk_convention_card_convention` |
| `status` nvarchar(20) not null, default `ACTIVE` | `ACTIVE` / `BLOCKED` |
| `holder_name` nvarchar(150), `holder_phone` nvarchar(30), `holder_employee_no` nvarchar(50), null | Optional information, never checked |
| `exported_at` datetime2 null | The first export; "only the cards never exported" |

Index `ix_convention_card_convention` (`convention_id`, `status`): the list's active / blocked counts in one GROUP BY,
the Cards tab's paging and filter. No index on the holder columns (the search runs inside one convention).

What step 6 needs is already there: the code and the card number unique and fixed (the cards go down as their own
records, the record code their number, at most 100 characters as `ho_down_change.record_code`; a convention of 5,000
cards is never one record), `origin` on the convention only (a card follows its convention), `updated_at`, no delete
of anything used.

Tests: `ConventionTableTest`: the script holds Hibernate's six statements (the two tables, the two unique keys, the
index, the foreign key), every text column nvarchar and the names as decided; on H2 the defaults of a new row, the code
twice refused, a card number refused in a second convention, a card without its convention refused, Arabic kept.

### B3 — the conventions: API, service, rights, events (done 2026-11-28)

Built as below; what it does is in `docs/modules/conventions.md`. Where it differs from this plan: each row carries
`state` (ACTIVE / SUSPENDED / EXPIRED / UPCOMING, from the server's date: `Convention.stateOn`) and the list filters on
it (`state=`, Zein 2026-11-28, before B4; first built on the stored status); the rights' French names in `AdminLabels` come with F1 (the file is written by the front's
tool from the Roles page, a key added before would fail the front's check); card digits 4 to 9 (default 5);
`ApplicationModeService.isConventionManagedHere` (the module on, not a store whose promotions are the head office's)
answers both the 409 and ADMIN's rights; the API, the service and the events are the module's three beans
(`Installation.CONVENTION`).

- `ConventionAPI` (`core.convention.controller`, `@ConditionalOnInstallation(Installation.CONVENTION)`: off, no bean,
  404). Hand-written, not `_BaseController` (its `DELETE /{id}` and its PUT that writes any field skip the rules, the
  events and step 6's change hook): every write goes through `ConventionService`.
- `GET /conventions?state=ACTIVE|SUSPENDED|EXPIRED|UPCOMING|all&q=&page=&size=` (each row with its active / blocked
  card counts),
  `GET /conventions/{id}`, `POST /conventions`, `PUT /conventions/{id}`, `PUT /conventions/{id}/status`,
  `DELETE /conventions/{id}` (only without a card).
- Every read needs `read:admin-conventions`, every change `write:admin-conventions` (403 otherwise). Refusals: 400
  `{error, code, params}` (`ConventionException`, the front's `serverErrors.<code>`), 404 for a row not found, 409 on a
  store whose promotions are the head office's.
- `ZZDataInitializer.CONVENTION_ADMIN_PERMISSIONS`, given to ADMIN where the module is on and the page exists (a store
  that owns its promotions, a head office), new database and every start; `AdminLabels` names the two rights.
- Events (subject `CONVENTION`, Notable): `CONVENTION_CREATED`, `CONVENTION_UPDATED` (before → after),
  `CONVENTION_SUSPENDED`, `CONVENTION_REACTIVATED`, `CONVENTION_DELETED`.
- Tests: `ConventionServiceTest` (the code rule and its uniqueness, the code fixed, the dates, the limits, suspend /
  reactivate, delete only without a card), `ConventionAPITest` (403 per right, 400 codes, 404, 409), the events, the
  roles (`ZZDataInitializerRolesTest`), the installation beans record (a "convention on" environment).

### B4 — the cards (done 2026-11-28)

Built as below; what it does is in `docs/modules/conventions.md`, "The cards". Where it differs from this plan: the
calls on several cards name their convention (`PUT /conventions/{id}/cards/status`, `PUT
/conventions/{id}/cards/{cardId}/holder`: a card of another convention is refused); cards are taken by a suspended or
upcoming convention, not an expired one (Zein's point 4); a generation skips (and counts) a number already used, a card
by hand is refused; block / unblock at most 500 cards per call, the unchanged left alone without an event; a number
taken during a generation answers 409 `CONVENTION_CARDS_BUSY`; the run's event has the subject `CONVENTION` (the
convention's history shows its runs), the card events `CONVENTION_CARD`; `ConventionCards` is the module's fourth bean.

- `GET /conventions/{id}/cards?status=&q=&exported=&page=&size=` (q: number, holder name, employee number),
  `POST /conventions/{id}/cards/generate {count}`, `POST /conventions/{id}/cards {number, holder...}` (one by hand),
  `PUT /conventions/{id}/cards/status {ids, status}`, `PUT /conventions/{id}/cards/{cardId}/holder`. Generation and
  one by hand only with `CARDS`, not expired.
- Events (Notable): `CONVENTION_CARDS_GENERATED` (subject `CONVENTION`, one per run, the amount column a count:
  `AMOUNT_IS_COUNT`); subject `CONVENTION_CARD`: `CONVENTION_CARD_ADDED`, `CONVENTION_CARD_BLOCKED` / `CONVENTION_CARD_UNBLOCKED` (one per card: a
  card's history), `CONVENTION_CARD_HOLDER_CHANGED` (name and employee number before → after; never the phone).
- Tests: `ConventionCardsTest` (the format, the prefix and padding fixed, the counter, a number taken skipped, an item
  code / barcode / loyalty card number refused, 5,000 at most, two generations at once, block / unblock only what
  changes, the holder free).

### B5 — Excel import and export (done 2026-11-28)

Built as below; what it does is in `docs/modules/conventions.md`, "Import" and "Export". Where it differs from this
plan: the export is `POST /conventions/{id}/cards/export {status, onlyNeverExported}` with the **write** right (it
stamps `exported_at` and gives the file that becomes cards; a GET must not change data); its status option, ACTIVE by
default; `GET /conventions/cards/template?lang=fr|en` (read), the empty file to start from; the import's limits
(5,000 lines, 2 MB), its whole-file refusals and its header found by name (French or English, any order);
`ConventionCardImport` is the module's fifth bean (`ConventionCardExcel` reads and writes the files, no bean).

- `POST /conventions/{id}/cards/import` (multipart, .xlsx): `{lines, accepted, refused: [{row, number, reason, ...}]}`;
  the good lines kept. Refusals: empty, bad characters, too long, changed by Excel (a number cell over 15 digits), twice
  in the file, a holder field too long, existing in any convention, equal to an item code / barcode / loyalty card
  number. Only with `CARDS`, not expired.
- `POST /conventions/{id}/cards/export`: the columns of decision 8; sets `exported_at` where empty (the first export
  kept).
- Events: `CONVENTION_CARDS_IMPORTED` (accepted count; refused count and the file's name in the details),
  `CONVENTION_CARDS_EXPORTED` (the count), subject `CONVENTION`, `AMOUNT_IS_COUNT`.
- POI is in core. Tests: `ConventionCardExcelTest` (the files read and written), `ConventionCardImportTest` (an .xlsx
  built in the test; the export read back), `ConventionAPITest`. The module doc complete for the back end of step 1.

### F1 — the switch, the menus, the list (done 2026-11-28)

Built as below; what it does is in `docs/modules/conventions.md`, "The front". Where it differs from this plan: two
getters, `conventionEnabled` (the module on, a store or a head office) and `conventionShown` (on, and not a store whose
promotions are the head office's: the back end's `isConventionManagedHere`), the menus, routes and Roles pages read
`conventionShown`; the state ACTIVE (in force today) is "En vigueur" in the filter and the badge (Zein, 2026-11-28:
"Active" is the stored status's word only, on the convention's page in F2); the state filter
and the search sit above the table (not in the folded filter panel), so the filter in force is always seen; the calls
in `libs/conventions.js` from F1 (the list); no "Nouvelle convention" button and no link on the rows (F2).

- `store/app-config`: `conventionEnabled` (state, mutation, commit, the catch fallback), a getter that is true on a
  store and on a head office; hidden on a store whose promotions are the head office's (`ownerOf('PROMOTIONS')`).
- `navigation/store-mode-routes.js` (`CONVENTION_ROUTES`, `CONVENTION_PERMISSIONS`, `hiddenStoreRoutes`), the guard in
  `router/index.js`, the twins in `router/headoffice-routes.js` (`twinOf`, a `beforeEnter` as `byCommunication`).
- Menu "Conventions" after "Promotions" (`navigation/vertical/index.js`, `navigation/headoffice/index.js` and its
  `linkShown`), `search-and-bookmark-data.js`; the Roles pages (`RoleManagement.vue`, `HeadOfficeRoles.vue`).
- `views/admin/conventions/ConventionsList.vue` on `AdminListPage` (the gradient banner): code, name, organisation,
  dates, the state (`state`: active, suspended, expired, upcoming), cards active / blocked; the radio filter on the
  state (`GET /conventions?state=`: En vigueur / Suspendues / Expirées / À venir / Toutes) and a search.
- fr / en / ar; `store-menu-check`, `headoffice-menu-check`, `admin-labels-check` (the two rights on the Roles pages,
  then `--write`: `AdminLabels.java` gets their names, a back end commit with F1).

### F2 — the convention page and "Informations" (done 2026-11-28)

Built as below; what it does is in `docs/modules/conventions.md`, "The front". Where it differs from this plan: the
tabs' list holds only "Informations" (no tab listed and not shown: F3 adds "Cartes", hidden with `NO_CARD`, one
entry); the banner also carries the state badge (a new `AdminPageHeader` slot, `title-badges`) and the save button;
the form's rules in `libs/convention-form.js` (no import, `tools/conventions-check.mjs` runs them); a consult right
alone opens the same page read only, and `/new` sends it back to the list. With F2, Zein: the list's state filter and
search on one row, and the browser's typed-values list off on every list page's searches (`AdminListPage`).

- `ConventionPage.vue`, a full page (`/admin/conventions/:id` and `/new`), never a popup. The `AdminPageHeader` banner
  carries the back button and Suspendre / Réactiver / Supprimer; no back link between the banner and the first card.
- One card with `b-tabs` (as `CommunicationPage`). The tabs come from one list (`TABS`: informations, cartes hidden
  with `NO_CARD`, then promotions (step 2) and relevé (later), listed but not rendered yet); the tab is kept in the
  address (`?tab=cards`), so a later step adds one component and one entry.
- `ConventionInfoTab.vue`: sections in two columns (identity, period and status, recognition, limits).

### F3 — "Cartes" (done 2026-11-28)

Built as below; what it does is in `docs/modules/conventions.md`, "The front". Where it differs from this plan: the
generation is a small window inside `ConventionCardsTab.vue` (one field: no component of its own); the window shows
the first and last numbers from two new read-only fields of every convention, `lastCardSeq` and `nextCardNumber` (the
back end lacked them: core `ConventionService.view`, no schema change); the figures (active, blocked, never exported)
above the list, a click filters it; the selection of up to 500 cards kept across the pages; an expired convention
keeps the tab with "Générer" and "Ajouter" off and one sentence; the tab's title carries the count.

- `ConventionCardsTab.vue`: the table paged by the server, filters (status, never exported) and the search; several
  cards selected → Bloquer / Débloquer; the holder in a small modal (three fields); "Ajouter une carte";
  `ConventionGenerateModal.vue` (the count, the first and last numbers shown).

### F4 — import, export, the Journal (done 2026-11-28; step 1 complete)

Built as below; what it does is in `docs/modules/conventions.md`, "The front". Where it differs from this plan: the
import is a panel on the Cartes tab with its result on the page (`ConventionCardsImport.vue`, not a modal: the
refused lines can be thousands), copied or downloaded as a .csv; the export offers active / all (not blocked alone);
the template in French on an Arabic screen; no `libs/conventions.js` of its own for the files (the calls joined it);
the checks in `tools/conventions-check.mjs` (every reason, file code, event code, subject read from the Java).

- `ConventionImportModal.vue` (the file, then the accepted count and the refused lines with their reasons, each
  reason code in the three languages; the template from `GET /conventions/cards/template?lang=`), the export (a POST
  answered by a file: `libs/download.js` or an axios blob; the options "only the cards never exported" and the status;
  `X-Cards-Count` gives the count, 0 shown as "no new card").
- The Journal's names of the new codes (`admin.eventLog.codes`), `libs/conventions.js` and `tools/conventions-check.mjs`,
  CHANGELOG.

## Step 3 — the till (agreed 2026-11-28)

Step 2 (the promotion's condition, the engine, the sale check) is built: `docs/modules/conventions.md`. Step 3 puts the
card on the till's ticket. The card flow first (C1-C6; C7 is not built in 3.6.0), the limits second (L1-L5), each part testable alone, little code
changed, no refactor.

### Decisions of step 3

1. **One door for the card**: no scan shortcut on the items screen, no new button. One button where loyalty or the
   convention module is on: loyalty only, "Fidélité" as today; convention only, "Convention"; both, "Carte client";
   neither, no button.
   - "Carte client": one field (Enter, so a scanner works); an exact convention card first (one indexed query), then
     the loyalty search as today.
2. **Loyalty and convention on one ticket**: the convention gives the discount, loyalty still earns its points.
3. **A card accepted**: the window closes by itself; a badge (the convention's name and the card number partly hidden)
   on a second row under the cart's header, beside the loyalty member, the name cut by an ellipsis, the "x" always
   visible; the "x" removes the card (prices back to public); the lines re-price by themselves with the promotion
   marker of today. The removal is allowed until the first payment and locked after; also locked on a held table
   ticket that already has a part paid apart (split).
   - **A card refused** (unknown, blocked, convention suspended / not started / ended): the window stays open with one
     clear sentence, the ticket does not change.
4. **The card is kept in the till's pos store** beside `appliedCodes`, cleared with them (a reload loses the cart
   anyway).
5. **Held ticket**: the card stays with it and comes back on recall, checked again; no longer valid: the card is
   removed, the prices go public, one message, never an error.
6. **Convention without a card** (`NO_CARD`): in the same window, a short list (only those conventions, in force) and a
   required member number; the badge shows the member number; the list is hidden when no such convention exists.
7. **Returns**: the convention line keeps the PROMOTION source, `BLOCK_RETURN_FOR_PROMOTION` unchanged; allowed, the
   line is returned at the price paid (as today: `ReturnHeaderService` refunds the original line's paid share).
8. **Limits** (decision 12 as corrected above), the second part:
   - uses reached: no convention price, and the reason;
   - amount partly left: the member gets what is left, the rest at the public price. **The cap is proportional**, in
     the cart pass: R left this month, C the reserved lines' total at the convention price; C > R: each reserved line
     keeps the share R / C of its convention discount (= R of goods at the convention price, the rest public, without
     splitting a line), rounded to 3 decimals, the last line taking the remainder;
   - the save counts again **under a lock** (the card's row, `UPDLOCK`; with `NO_CARD` an application lock on the
     convention and the member number) and answers **409** when the till's price no longer holds (another till used
     the card meanwhile): the till re-prices. **Never a silent change of the total**;
   - counted in the store database (decision 12); a filtered index on `sales_header` for the counts, in Part 2.
9. **The convention on the printed ticket and in the ticket history**; an event log line when a card is set or
   removed (the convention's code and the card partly hidden, never the phone).

### Part 1 — the card flow

- **C1 (back end)**: `GET /conventions/till-card?number=` (store only, any logged-in user, `ConventionResolver`): the
  convention's code and name, the card's id and its masked number, or the refusal's code and its sentence. The held
  tickets' list (`pending-sales`, and `table-tickets`, recalled the same way) gains the card number, the convention code
  and name. The guard against a convention card equal to a loyalty card: **decided 2026-11-28 (Zein), the range
  `LYL-...` is kept for the loyalty cards** on the convention side (a prefix making such numbers, a card by hand, an
  imported line refused with their reason), not a refusal at the enrolment: the server numbers every loyalty card by
  itself (nobody types one, editing never changes it), so a refusal there would block the enrolment at that number
  for good. The three sentences of the admin pages in fr / en / ar (a locale-only front change). Tests, no change to
  prices, no till change.
- **C2 (front)**: the button (the four cases), the window's card mode (field, Enter, the refusal sentence), the card in
  the pos store, the badge with its "x". No pricing yet.
- **C3 (front)**: the card in every price call (`callPriceCalculate`, the cart pass, the promo code, `free-pieces.js`),
  the re-price on set and on removal, Payment's own price calls and its saves (`process-sale`, `complete-pending`,
  `save-pending`, `update-pending`), the lock after the first payment.
- **C4 (front)**: the held ticket (saved with the card; on recall put back and checked again through C1), the split
  lock. The split itself sends nothing: the server uses the held ticket's card (step 2, B3).
- **C5 (back end + front)**: the sale's answer carries the convention's name and the masked card; an element
  "Convention" in the ticket's INFO block (on by default); the ticket history's detail.
- **C6 (back end + front)**: the events `CONVENTION_CARD_SET` / `CONVENTION_CARD_REMOVED` from the till (`FROM_TILL`),
  and `CONVENTION_CARD_REFUSED` (a number that is a card, refused, with its reason; an unknown number not logged).
  Done 2026-11-29: all three Notable (the rule of the till's gestures that change the price), the card masked only,
  the server masking any whole number in them (`docs/modules/event-log.md`, "The convention card's events").
- **C7 (back end + front)**: `NO_CARD`: `sales_header.convention_member_number`, the convention and member number in
  the price and sale requests, their resolution and sale check, the till's list of the `NO_CARD` conventions in force,
  the window's list and member number.
  **Not built in 3.6.0** (Zein, 2026-12-03): `NO_CARD` is switched off for now (step 5, "Without a card" switched
  off, below); the mode is kept for a later version.

### The split's ticket discount (decided 2026-11-29, its own part after C4)

Found in the step 3 regression pass: a split pays its lines without the ticket discount (the part paid apart and the
ticket left both stored with `discountAmount` 0; the rest gets it back from the cart pass on Payment), a bug, not a
rule. Zein's decision: (1) each part gets the ticket discount in proportion to its share of the lines; (2) the part
stores it like a sale (discount, source PROMOTION, promotion), so the sale check covers a reserved ticket promotion;
(3) the rest is recomputed as today (the minimum-amount case noted); (4) **the parts of one split table count as one
use** for the limits (decision 12, L1-L3). Built as its own part after C4 is tested, with its own tests; C4 does not
touch the split pricing. Details: `docs/roadmap/open-points.md`, "Split bill of a table ticket".

**Built as S1 (2026-11-29)** with the **marginal share** (Zein's choice over the proportional one, which gave a fixed
amount twice and missed a millime per part): the part's discount = the cart pass on the table before it leaves minus
the cart pass on what stays; the parts and the rest add up exactly to the table paid at once, for every offer. Module
doc, "The split's ticket discount (S1)".

### Part 2 — the limits (after the card flow works)

The limits are **step 3, part 2** (L1-L5), not step 4: step 4 below is the returns (`BLOCK_RETURN_FOR_PROMOTION`, the
amount given back), already decided in step 3 (decision 7, L5). A prompt that says "step 4, the limits" means this part.

- **L1 (back end)**: the counts, read-only (uses per day and per month, amount per month minus the returns given back
  to the original month), and the filtered index script; tests and a timing on store B.
  **Built 2026-11-29**, with what the counts read written at the completing saves (`sales_line.convention_amount`,
  `sales_header.convention_use`, `ConventionUsage`) and option B in the returns: module doc, "The limits: what a ticket
  counts (L1)". The counts are two queries (the card's tickets of the month on the filtered index, then their lines by
  id), never a join that may scan the lines: the first shape, one join, scanned `sales_line` on store B.
- **L2 (back end)**: the cart pass applies them: uses reached, public prices and the reason; amount partly left, the
  proportional cap, said in the answer. **Built 2026-11-29** (A = 1: a reserved ticket discount blended T1 + g (T2 -
  T1); the answers carry each counted line's `conventionAmount` for B = 1): module doc, "The limits: the price calls
  (L2)".
- **L3, decided 2026-11-29 (B = 1, "trust and bound")**: the till sends each line's `conventionAmount` and the R it was
  priced with; under the card lock the server recounts R' and answers 409 when a uses limit is now reached or the sum
  of the sent amounts is above R'; each sent amount must be between 0 and its line's TTC, else refused; otherwise the
  sent amounts are stored. **Built 2026-11-29** (`ConventionSaleLimit`): the lock and the recount right after the sale
  check, before anything is written (inserted first, two saves could deadlock under read committed with locks); an
  amount outside 0..TTC or on a line that does not count answered 400, the limits 409; no amount sent, the save's own
  (L1) checked; module doc, "The limits: the save's recount (L3)".
- **L3 (back end)**: the save counts again under the lock, 409 when it differs.
- **L4 (front)**: the reason and cap messages, the cap applied on ItemSelection and Payment, the re-price on 409.
- **L5** (done 2026-12-01): returns, tests only (the amount given back; the use given back by a full return, option B: its code is in L1), and three front fixes: module doc, "The limits and the returns (L5...)".

## The later steps (to be detailed when they start)

- Step 2: the promotion's condition "reserved to convention X" (decisions 13, 16). Built.
- Step 3: the till (above).
- Step 4: returns (`BLOCK_RETURN_FOR_PROMOTION`, the amount given back): decided in step 3 (decision 7, L5). Not the
  limits: they are step 3, part 2.
- The "Relevé" tab: the usage read from the tickets (step 5, agreed 2026-12-03: its own section below); it also gets the page of the head office's overruns, its
  second call for the tickets behind a row (R1, below), and (Zein, 2026-12-02, after F2) the convention card shown on
  the head office's tickets history and returns history (the copies carry it since U1: `convention_code`,
  `convention_card_number`, `convention_use`, `convention_amount`).
- Step 6: the head office owns the conventions where it owns the promotions: below.

## Step 5 — the Relevé, the overruns page, the exports (agreed 2026-12-03)

Agreed with Zein in two halves (the read-only plan of 2026-12-02, then its decisions); built on `release/3.6.0`, one
part per prompt, back end first.

### The decisions

1. **The figures**: a counted line = `convention_amount` not null, never the fiscal stamp; public = quantity x unit price
   TTC; paid = line TTC x the ticket's factor (`ConventionUsage.ticketFactor`; points, vouchers, meal tickets are
   payments); discount = public - paid; all net of the returns. The limits' own figure (`convention_amount`) stays for
   the overruns page only (a capped line: paid 90, the limits' 40).
2. **The copies**: two head office columns, `convention_public_amount` and `convention_paid_amount` on `ho_ticket` and
   `ho_return`, computed by the store when it builds the copy (`ConventionFigures`), `NON_NULL` (other copies keep their
   JSON and hash). No column at the store, no table, no backfill.
3. **Tickets** = the limits' uses (`convention_use = 1`, net of full returns); a ticket returned in full is still listed
   behind its row, marked "rendu".
4. **By store** (head office): a return counts at the store that made it (R1's rule).
5. **Indexes**: at the store `ix_sales_header_convention` (`convention_id`, `completed_date`) filtered; R1's date-led
   indexes rebuilt with the two new columns in INCLUDE and filtered on `convention_code` (C7).
6. **H1**: the missing parent-id and history-date indexes (`ho_ticket_line`, `ho_return_line`, `ho_ticket_payment`,
   `ho_ticket`, `ho_return`), its own part right after B2.
7. **Overruns**: a sibling link "Dépassements" right after "Conventions"; the red count in the `@core` horizontal menu
   only if the change is small, otherwise on the Conventions page (said before F2).
8. **Excel** of the Relevé with a second sheet "Tickets" (the by-card view), at most 20,000.
9. **The store's history** like the head office's: a "Convention" filter on the tickets history and the line in both
   return details, hidden with the module off.
10. **The period**: at most 366 days.

Also agreed: the card masked in the head office's ticket detail, whole on the Relevé and the overruns pages; one tickets
call, `/conventions/{id}/statement/tickets`, used by the overruns page too (no `/overruns/tickets`); one sentence on the
page that a past period can still change (a later return goes back to its sale's period); the store's Relevé summed and
paged in Java, the head office's paged in SQL with measured plans; the millime per ticket at the store so both sides
agree; the rows carry an optional `memberNumber`, unused in 3.6.0 (C7 not built).

### The parts

B1 (the store's back end), B2 (the copies' two figures, the head office columns, the date-led indexes rebuilt), H1 (the
head office's missing indexes), B3 (the head office's Relevé: by card, by store, in SQL), B4 (the exports' calls), B5
(the head office's history: the detail and the filter), then F1 (the Relevé tab), F2 (the overruns page), F3 (the Excel
files), F4 (the histories).

### Built

- **B1** (2026-12-03): the figures in one place (`ConventionFigures`, store), the store's Relevé (`ConventionStatement`,
  behind the core interface `ConventionStatementSource`), `GET /conventions/{id}/statement` and `/statement/tickets` on
  `ConventionAPI` (the read right; no source: 404), the period (`ConventionStatementPeriod`), the index
  `ix_sales_header_convention`. What it does: `docs/modules/conventions.md`, "The Relevé (step 5)". Where it differs
  from the plan: the two calls joined `ConventionAPI` (a bean already behind the switch: the installation beans record
  unchanged) and the store's source is a plain bean (as `ConventionUsage`); a return's figures are its share by quantity
  of the sold line's public and paid values (the paid value already carries the ticket's factor), so the store never
  reads the return's own refund rule; each document rounded once, a return as the difference of the cumulative amounts
  (a ticket returned in full nets exactly 0).
- **B2** (2026-12-03): the copies carry the Relevé's two figures (`conventionPublicAmount`, `conventionPaidAmount`;
  a ticket's as sold, only with a benefit; a return's what it took back, fixed once made), computed by the store with
  `ConventionFigures`; the head office keeps them on `ho_ticket` and `ho_return` (received and received again); R1's
  date-led indexes rebuilt with them in INCLUDE, filtered on `convention_code`, guarded on the definition; R1's queries
  say `convention_code is not null` (the same rows). What it does: `docs/modules/conventions.md`, "The copies' figures
  (part B2)". Where it differs from the plan: the figures ride on `SalesCopyMapper.CardNames` (`withFigures`); a card
  ticket without a benefit gets no figure (U1's JSON kept). B1's open point closed the same day: the 3.6.0 script run on
  `pos_store_d` (the store with the latest data), `ix_sales_header_convention` there, the Relevé's query seeks it.
  Live: the head office's sums equal stores D's and E's Relevé to the millime.
- **H1** (2026-12-03): the head office's history indexes, read from the real queries (`HoTicketRepository.search` and
  `countLines` / `countPayments`, `HoReturnRepository.search`, the details' lines and payments, a copy received again
  loading its old lines and payments, the dashboard's day): `ix_ho_ticket_line_ticket` (`ticket_id`),
  `ix_ho_ticket_payment_ticket` (`ticket_id`), `ix_ho_return_line_return` (`return_id`), `ix_ho_ticket_sales_date`
  (`sales_date`) INCLUDE (`store_id`, `status`, `session_number`, `sales_number`), `ix_ho_return_return_date`
  (`return_date`) INCLUDE (`store_id`, `status`, `session_number`, `return_number`). The entities' `@Index`, the script's
  guarded statements (the key column alone, no filter, the included columns: rebuilt when different, nothing on a
  second run) and the same in `HoHistoryIndexes` at the start (Hibernate cannot say INCLUDE). Where it differs from the
  plan: the date indexes are led by the date, not the store (the history's `(:storeId = 0 or store_id = :storeId)`
  cannot seek a store-led index; a store-led one would be used by none of the queries), and they include the filter
  columns so the count reads the index alone; nothing on the session queries (`salesBySession`, not in H1's list).
  `salesDate` and `returnDate` gained `@Column(name = ...)` (the same column): an `@Index` names a column by its
  logical name, which for a field without a name is the field's (`salesDate`), and Hibernate refuses `sales_date`.
  Measured in a scratch database at ZEN's size (3.1M tickets, 9.3M lines, 3.4M payments, 62k returns; created and
  dropped): every query of the list goes from a clustered scan to a seek (tickets page 106,541 reads / 3.7 s → 40 / 1 ms;
  a page's line counts 185,697 → 30; a ticket's lines 186,069 → 12; the dashboard's day 106,949 → 26,132); the
  five made in 9.9 s (about 20 s on one CPU), a second run 90 ms. Open: the histories open without a date, so their count
  reads the whole network's range of the index each time (0.67 s at ZEN's size, 1.3 s before); a default period or no
  `lower(number) like '%'` when the number is empty would end it (B5 / F4 to decide). Next: B3.
- **B3** (2026-12-03): the head office's Relevé (`HoConventionStatement`, headoffice, behind the module): the same two
  calls and DTOs as the store, read in SQL from the copies' B2 figures with R1's sum, of the stores taking the head
  office's promotions (none: an empty page). `view=card|store` (by store: a return at the store that made it; the
  totals of the two views equal), `store=<id>`, the search (card or holder; store code or name), paged in SQL with the
  totals over every page; the tickets behind a row by card, by store or both (the overruns page's call), paged (50, at
  most 200), with the store and `limitAmount` (= R1's sum, tested); an older store's copies count their use and add 0
  (`ticketsWithoutFigures`, `figuresMissing`). At a store `view=store` and `store=` are refused (400
  `CONVENTION_STATEMENT_HEAD_OFFICE_ONLY`). What it does: `docs/modules/conventions.md`, "The Relevé at the head office
  (part B3)". Where it differs from the plan: the head office's tickets call is paged (the store's stays whole); the
  rows and tickets carry the store; a return in another store cannot happen today (written in the module document,
  with how the two views would show it). Measured at ZEN's size: every call seeks B2's or U1's indexes, a month 336 +
  39 pages, 15-270 ms; 366 days 2.3 s. Live on D and E: equal to each store's own to the millime, per card, per ticket
  and in total; the two views' totals equal. The live check found a 500 that H2 hid (SQL Server names no expression;
  every column now named, tested). Next: B4.
- **B4** (2026-12-03): the Excel files, back end. `GET /conventions/{id}/statement/export` (store and head office: sheet
  1 the view asked with the page's total row, sheet 2 "Tickets" one row per ticket with its returns, "rendu" and net;
  a header block with the period, store, search, export date and the "a past period can still change" sentence) and
  `GET /admin/headoffice/conventions/overruns/export` (R1's rows, each store's share in one text column). 20,000 rows
  per sheet, a line at the top when cut; amounts as numbers to the millime, dates as dates, card numbers as text;
  `lang=fr|en|ar` (unknown: French; Arabic right to left), the labels in one class `ExportLabels`, the workbook helpers
  in `ExcelSheets` (core `utils`, for the other exports later). The same rights as the pages; written to the response
  as made; a cut download logged with the file, convention, filters and user. What it does: `docs/modules/conventions.md`,
  "The Relevé's Excel file (part B4)". Where it differs from the plan: the head office's tickets come from one streamed
  query that joins their returns (a second query while a stream is open would make the driver buffer it); sheet 1 is
  capped like sheet 2 and its total always comes from the totals query; the Tickets sheet is in the by-store file too.
  Measured: 20,000 rows + 20,000 tickets written in 0.75-1.4 s, 1.7 MB; the head office's SQL at ZEN's size, a month
  0.4-0.5 s, 366 days (first 20,000) 1.6 s. The Arabic file checked in Excel (two alignment / label fixes). Next: B5.
- **F1 + F3** (2026-12-03, front, done together before the ZEN showing): the "Relevé" tab of the convention's page, at a
  store (by card) and at a head office (by card or by store, one store or all): the period (current month by default,
  "Ce mois" / "Mois précédent", the 366-day rule checked on screen first), the search, the rows net of the returns with
  the totals call's total row and pages, the line on past periods, an empty state; a row opens its tickets in a wide
  window ("Rendu", "Sans montants", the returns, the nets; by 50 at a head office); the Excel button (the filters and view
  on screen, `lang` the screen's; busy while it comes; a refusal shown, nothing saved). What it does:
  `docs/modules/conventions.md`, "The Relevé tab and its Excel button (parts F1 and F3, front)". Where it differs from
  the plan: the view by store and the store filter only at a head office (a store refuses them; its rows are its own
  sales); the tab on NO_CARD conventions too; the head office's store list is the stores taking its promotions. Not
  checked on screen yet (no instance running): the screen tests come next. B5, F2 and F4 still to do.
- **F2** (2026-12-03, front `f21c6b0`): the head office's "Dépassements" page, in Catalogue just after "Conventions"
  (`read:admin-conventions`, hidden with the module off, absent at a store): the current month at once, the convention,
  store and search filters, the explaining sentence, the rows (limit, value, counted, excess, each store's share), an
  empty month named; a row opens its tickets in the Relevé's window, made one shared component
  (`ConventionTicketsWindow.vue`) for the tab and the page, with the limit's figure for an amount limit; the Excel button
  through the same download helper. What it does: `docs/modules/conventions.md`, "The overruns page and its Excel button
  (part F2, front)". Where it differs from the plan: **the count is on the Conventions list** (a warning line with a
  link, at a head office, when above 0), not on the menu entry: the `@core` horizontal menu's links have no badge, so it
  would not have been a small change. Not checked on screen yet. B5 and F4 still to do.
- **B5 + F4** (2026-12-03, done together; step 5 complete): the convention in the tickets histories of both
  applications. Head office: `GET /admin/headoffice/tickets?conventionCode=` (its own query, `searchByConvention`),
  `/convention-options`, the convention's code, name and masked card on the ticket and return details
  (`HoHistoryConventions`). Store: `conventionId` on `/sales-header/history` and its export, `/history/conventions`,
  the original ticket's convention on the return details. The front: the "Convention" filter on both tickets
  histories, the line on the two ticket details and the two return details, hidden with the module off. What it does:
  `docs/modules/conventions.md`, "The convention in the histories (parts B5 and F4)". Where it differs from the plan:
  the head office filters by code (the copies carry no id), its choices are its own conventions (a store's own code
  shows the code, no name); the choices come from two light calls answered with the history's access, not
  `read:admin-conventions`; the filter is on the tickets only (a return's convention is its ticket's); the store's
  C5 ticket line is now hidden with the module off too. **The plan checked against H1**: H1's indexes alone made a
  convention filter scan (a code without tickets 9,528,383 reads / 10.5 s at ZEN's size; `SANTE`'s page 644, its count
  31,634), so B5 adds `ix_ho_ticket_convention_history` (`convention_code`, `sales_date`) INCLUDE H1's four, filtered on
  `convention_code` (the 3.6.0 script, guarded on its definition, and `ConventionScriptObjects`): the absent code 3
  reads, the page 34, the whole count 1,592 / 108 ms, a month and a store 37; the list without a convention unchanged
  (41); 24.8 MB, 1 s. Measured in a scratch database at ZEN's size (created and dropped). H1's open point (the count
  without a date, 0.67 s) is left as it is: not part of B5.
- **"Without a card" switched off** (Zein, 2026-12-03: C7 is not built in 3.6.0). The form offers cards only (create
  and edit, store and head office; a saved `NO_CARD` shows its choice greyed with a hint); the back end refuses a
  creation or a change to `NO_CARD` with `CONVENTION_NO_CARD_UNAVAILABLE` (field `recognition`; fr / en / ar), a
  convention already `NO_CARD` keeps it and may change to cards. Nothing deleted (enum, rules, screens stay for C7).
  The tests that made such conventions now persist them directly (`ConventionTestBed.createNoCard`). Found on the dev
  databases: one, `BANQUE-BT` "Employés BT" on `pos_store_b` (id 2, local), left as it is.
- **Closing pass** (2026-12-03): French plurals (0 and 1 singular, the Relevé total "1 carte"), a toast when an Excel
  download starts, and the three Excel files read by a script for D2-SANTE, December 2026, fr and ar (the head office's
  Relevé, store D's, the overruns): every figure equal to the screens (head office 15 cards, 21 uses, 2,106.300 /
  421.260 / 1,685.040; store D 13, 16, 1,499.400 / 299.880 / 1,199.520, equal to the head office's STORE-D row; the
  two overruns). Fixed: the store line no longer in a store's file, the overruns columns in the page's words. The
  scope of 3.6.0 written at the top of this file and of the module document.

## Step 6 — the head office (agreed 2026-12-01)

Needed for ZEN (34 own stores) by 2027-01-01. Agreed with Zein on 2026-12-01 in two halves (the read-only plan, then
its decisions); the parts are built in this order on `release/3.6.0`, each testable alone, back end first.

### The design

**Down.** Where the head office owns the promotions it owns the conventions too: the pages work at the head office, a
store whose promotions are the head office's shows them read only (a store that owns its promotions keeps its own
conventions exactly as today). Conventions and cards are copied to the stores like the promotions, a convention and its
cards to **every** store (the store choice stays on the promotion). The step 2 refusal of a reserved promotion at a head
office is lifted: the promotion goes down with its convention.

**Up.** No new channel: the ticket copy sent to the head office carries the convention, the card and each line's
counted amount; returns too. No usage table at the head office: the usage is read from the ticket copies.

**Network limits.** When the card is set at the till, the store asks the head office for the card's usage in the
**other** stores (uses today, this month, amount this month), then adds its own count from its own tickets. A short
timeout; no answer = own count only; a sale is never blocked or slowed by the connection. The rules of step 3 hold (the
calendar day and month of the payment; option B; the amount given back to the month of the sale; a limit reached =
public prices and a reason code, never an error). A convention without a limit asks the head office nothing. The
overruns (a card over its limit across the network) are listed by an API of the head office. A switch per store, set on
the head office's Stores page, off by default: on, when the head office did not answer, a convention **with** limits
gives public prices and a reason code, and the sale goes through.

### The decisions (2026-12-01)

1. **Domain `CONVENTIONS`** of the copies down, with no ownership line (as `TICKET_TEMPLATES`): the conventions follow
   `ownership.promotions`. It comes **before `PROMOTIONS`** in `DataDomain` (a store pulls its domains in that order).
   Records `CONV:<code>` (`ConventionCopyDTO`) and `CARD:<number>` (`ConventionCardCopyDTO`: number, convention code,
   status, holder name, employee number; **never the phone, never `exported_at`**), every store; a card is never one
   record with its convention (5,000 cards). Generate, import and block / unblock record their cards in **one** bulk
   `recordChanges` (one update of the domain's sequence), never one `recordChange` per card (about 100 ms each with the
   sequence row held).
2. **A head office whose module is off still provides the domain** (empty): a store never meets a 404 at each pull.
3. **A store whose module is off but whose promotions are the head office's still takes the conventions**: the data
   stays in sync; the engine ignores reserved promotions while the module is off.
4. **A reserved promotion waits for its convention**: missing at the store, the promotion is `WAITING` ("not in this
   store: convention X") and inactive, retried every cycle (the existing mechanism of a missing item). The domain order
   gives the speed, `WAITING` the guarantee.
5. **Older stores**: a reserved promotion is answered as removed to a store whose `ho_store.app_version` is older than
   3.6.0 or unknown (it would ignore the field and give the benefit to everyone); when a store's reported version reaches
   3.6.0, its reserved promotions are recorded again for it.
6. **A store's own conventions when the head office takes over**: suspended at the first pull, kept with their cards; a
   code or card number clash is a plain `ERROR` on the received record, retried. Taking over an unused local card: later.
7. **Blocked card**: the store pulls `CONVENTIONS` after each ONLINE heartbeat (about 3 minutes, as the ticket
   templates), and the live answer carries the card's status at the head office. **The stricter status wins**: a card
   blocked at the head office is refused at once; the live answer never unblocks a card the store holds blocked and never
   writes the store's copy (the pull does).
8. **The ticket copy up**: ticket `conventionCode`, `conventionCardNumber`, `conventionUse`, `conventionAmount` (the
   lines' sum: the head office counts without reading lines), `conventionMemberNumber` with C7; line `conventionCode`,
   `conventionAmount` (**not null = the line counts**: with a reserved ticket discount every goods line counts with no
   convention of its own); return `conventionCardNumber`, `conventionCode`, `originalCompletedDate`, `conventionAmount`;
   return line `conventionAmount` (its share of the original line's stored amount, unrounded). The use given back
   (option B) travels with the ticket sent again (`ConventionUsage.returned` saves it: its `updated_at` moves). No
   backfill: no network ticket with a card exists before this step.
9. **Lag**: the head office reads copies the sales push brings (30 minutes by default). A completed sale that uses a
   limited convention asks for an **early sales push**: a new non-blocking `LinkJobScheduler.runSoon`, called after the
   commit, **35 s ahead** (the push skips documents changed less than 30 s ago), at most once a minute; it never slows or
   fails the sale (`runNow` blocks up to 30 s: not from a sale).
10. **The live question**: `GET /ho/conventions/usage?convention=&card=&day=` (`member=` after C7), the store's own day;
    the other stores only, and only stores whose reported `owner_promotions` is `HEAD_OFFICE`; matched on the convention
    code and the card number. Asked only by `GET /conventions/till-card` (card set, recall, the card window); never in a
    cart pass nor at the save; no new ask within 30 s; skipped while the link is not ONLINE; timeouts 1 s connect, 2 s
    read; the figures kept in memory per card for the store's day (no age limit inside the day: the save's recount uses
    the figures the price was made with). The one seam: `ConventionUsage.of` (the cart pass, `till-card`, the promo
    code, the save's recount under the lock).
11. **The switch** `convention_requires_online` (`ho_store`), sent last in the heartbeat answer, kept at the store in
    `hol_link_right` (it holds after a restart and while the head office is unreachable; an answer without it keeps the
    saved value). On, with limits and no answer kept for the card: limit code `HEAD_OFFICE_UNREACHABLE`, public prices,
    the sale goes through; ~~the save stays consistent (409, the till prices again)~~ (S1, Zein 2026-12-02: a ticket
    priced with the convention keeps its price at the save, whose recount uses the kept figures as in N2; the switch
    is judged at the card window and the price calls only). `redeemRequiresOnline` and
    `enrolRequiresOnline` move to `hol_link_right` too, as a separate last part.
12. **One network per head office** (Zein: at ZEN the franchise stores have their own head office): each head office
    has its own conventions, cards and counts; nothing crosses between two head offices. A store that does not send its
    sales up is simply not counted.
13. **Overruns**: `GET /admin/headoffice/conventions/overruns?month=yyyy-MM&conventionId=&storeId=&search=&page=&size=`
    (rows `{month, conventionCode, conventionName, cardNumber | memberNumber, limit USES_PER_DAY (one row per day over) |
    USES_PER_MONTH | AMOUNT_PER_MONTH, day, max, actual, over, stores: [{code, name, uses, amount}]}`) and
    `/overruns/count?month=`; computed from the copies (nothing stored), judged by today's limits (each row says the
    limit), stores whose `owner_promotions` is `HEAD_OFFICE` only; the API checks `read:admin-conventions` itself. The
    page comes with step 5 (the Relevé).
14. **`NO_CARD`**: the question is designed for (convention code, member number); not built (C7 is not in 3.6.0).
15. **A convention deleted at the head office** (only possible without card and promotion): the store deletes it when
    unused there, otherwise suspends it.
16. **The event log** (store only): the copies received write no event, nor the new switch (as the loyalty switches);
    the local conventions suspended at the takeover give one exchange log row. The till's `CONVENTION_LIMIT_REACHED`
    gains the reason `HEAD_OFFICE_UNREACHABLE`; a card refused by the head office is `CONVENTION_CARD_REFUSED` with
    `CARD_BLOCKED`. No new code.
17. **Rights**: no new key. On a store whose promotions are the head office's, ADMIN gets `read:admin-conventions` only.
18. **No new configuration key**: the timeouts, the 30 s and the 35 s are constants; only the comments of
    `convention.enabled` in the two reference files change (set it on the head office and on each store).
19. **Branch**: `release/3.6.0` (step 6 completes 3.6.0's design: its script, decision 16, ZEN's go-live). A 3.6.0
    release before step 6 ends is cut at a part boundary, never inside D4 (it lifts the head office's refusal together
    with the older-store rule).

### The parts

| Part | What | Main files | Tests |
|---|---|---|---|
| **D1** | The domain `CONVENTIONS`; the head office's copies and changes (core hook), bulk for the cards; backfill; the domain provided with the module off | `DataDomain`, `ConventionCopyDTO`, `ConventionCardCopyDTO`, `ConventionHeadOfficeHooks`, `ConventionService`, `ConventionCards`, `ConventionCardImport`, `HoConventionService` | `HoConventionServiceTest`, `CopiesDownFeedTest` (5,000 cards), `ConventionsDomainTest`, the installation beans record |
| **D2** | The store's `ConventionDownHandler` (promotions from the head office): a page in one transaction, a card waits for its convention, the local conventions suspended, clashes `ERROR`, a removed convention deleted or suspended | `ConventionDownHandler`, `ConventionCardRepository` | `ConventionDownHandlerTest`, `CopiesDownPullerTest` |
| **D3** | `CONVENTIONS` pulled after each ONLINE heartbeat | `HeartbeatJob` | `HeartbeatJobTest` |
| **D4** | Reserved promotions go down (decisions 4, 5) | `PromotionCopyDTO`, `PromotionConventionRule`, `HoPromotionService`, `StoreService.recordContact`, `PromotionDownHandler` | the four tests + `ConventionsRoundTripTest` |
| **U1** | The ticket and return copies (decision 8); the head office's columns and indexes (`db/3.6.0/update.sql`, nvarchar, guarded) | the copy DTOs, `SalesCopyMapper`, `HoTicket*`, `HoReturn*`, `SalesCopyReceiver` | mapper, receiver, round trip, script test |
| **U2** | The early push (decision 9) | `LinkJobScheduler`, `ConventionEarlyPush`, the completing saves | `LinkJobSchedulerTest`, the sale saved when the scheduler fails |
| **N1** | The head office's live answer (decision 10) | `HeadOfficeConventionAPI`, `HoConventionUsageService` | service (H2), the `/ho/**` chain |
| **N2** | The store's question, its figures, the seam (decision 10, the stricter status) | `HeadOfficeClient`, `ConventionNetworkCounts`, `ConventionUsage`, `ConventionTillAPI` | client, counts, price and save tests; no bean = the same JSON |
| **S1** | The switch (decision 11) | `Store`, `StoreService`, `HeadOfficeHeartbeatAnswerDTO`, `HeartbeatJob`, `hol_link_right`, `ConventionLimitDTO` | heartbeat API, `HeartbeatJobTest`, a restart |
| **R1** | The overruns API (decision 13) | `HoConventionOverrunService`, `HoConventionReportAPI` | service test |
| **A1** | The right on a store whose promotions are the head office's | `ZZDataInitializer` | `ZZDataInitializerRolesTest` |
| **F1** | The store's read-only pages (as the Promotions page's `promotionsFromHeadOffice`) | app-config, routes, guard, list, page, tabs, Roles | `conventions-check.mjs`, `store-menu-check` |
| **F2** | Head office: "Réservée à" and the Promotions tab; the Stores page switch; "Conventions" on Jobs and Données échangées | `PromotionsManagement.vue`, `ConventionPage.vue`, the Stores and holink pages | `headoffice-menu-check`, `conventions-check.mjs` |
| **F3** | The till: `HEAD_OFFICE_UNREACHABLE` | `convention-limit.js`, locales | `conventions-check.mjs` |
| **L1** | The loyalty switches to `hol_link_right` (last, separate) | `HeadOfficeLinkStatus`, `StoreLoyaltyHooks`, `StoreLoyaltyNetwork`, `HeartbeatJob` | `SharedLoyaltyRoundTripTest`, a restart |

**Before deployment** (CHANGELOG, as the parts land): `convention.enabled=true` on the head office and on each store;
a store's own conventions suspended at its first pull; the head office upgraded before its stores (U1: an older head office drops the card from the copies), the stores upgraded to 3.6.0 before relying on reserved
promotions; sqlcmd `-I` also for `ho_ticket` and `ho_return` at a head office (U1); the switch off by default; with L1
the two loyalty switches hold across a restart.

**Regression**: a store with no head office has none of the new beans (all need `headoffice.url`, most also the
promotions from the head office), the ownership code loops `ownershipDomains()` only (the configuration keys and
installation beans proofs), `ConventionUsage.of` keeps its figures without the new bean (`ConventionLimitsPriceTest`'s
same JSON). A store that owns its conventions (store B) pulls nothing new and asks nothing; its copies up carry its
local codes, which the head office never counts (`owner_promotions`).

**Local tests**: store B stays untouched (the store that owns its conventions, linked to the dev head office 888).
Two fresh store databases, store D and store E, `ownership.promotions=HEAD_OFFICE`, are created when the first live test
needs them (Zein's go: databases and starts). Made: store D (559, `pos_store_d`, D2) and store E (561, `pos_store_e`,
N1; 560 is the demo store), both licensed with `license-local.json`, devenv `store-d` and `store-e`.

### Built

- **D1** (2026-12-01): as in the table; what it does is in `docs/modules/conventions.md`, "Step 6: the head office".
- **D2** (2026-12-01): as in the table (the local conventions suspended here, decision 6); what it does is in
  `docs/modules/conventions.md`, "The store receives them (part D2)". Where it differs from the plan: the handler asks
  500 codes per page (`DownHandler.pageSize`, a new default method: 100 for the other domains), so 5,000 cards come in
  one cycle of 10 pages; the new tracking rows are inserted in JDBC batches too (`DownRecordLog.insertNew`); the cycle's
  retry skips only what applied (a card waiting on an earlier page is retried in the same cycle); a `CARD:` code
  answered as removed (never sent today) blocks the card. Live on SQL Server (2026-12-01, the dev head office 888 and
  the new store D 559, `pos_store_d`): 5,000 cards generated and recorded at the head office in 0.7 s; at store D, 10
  pages of 500 in 12.1 s (0.4 s to 2.3 s a page), the last 2 records 5 s later; no phone, no `exported_at`; a card
  blocked, the convention edited and an unused convention deleted arrived in one pull of 0.2 s.
- **Found while building D2** (to decide, not part of D2):
  - **A new 3.6.0 installation lacked `ix_sales_header_convention_card`** (and `ix_promotion_convention`,
    `fk_promotion_convention`): a new database runs no script and no entity declares them. Fixed with D3:
    `ConventionScriptObjects` (below).
  - **The tracking reads and nvarchar** (corrected with D3, measured on store D, `hol_down_record` 5,014 rows, SET
    STATISTICS IO): D2's guess was wrong. A page's read of its 500 codes (`DownRecordLog.rowsOf`) scans the table
    either way (36 logical reads with nvarchar or varchar values: the optimizer's choice for 500 values), and so does the
    retry's read by domain and status (28 either way): the column type does not explain the pages slowing from 0.4 s to
    2.3 s, whose cause is not measured. What the type does cost: **a read of one code**
    (`findByDomainAndRecordCode`: `track` without the page's rows, `remove`) is a scan with nvarchar (36 reads, growing
    with the table) and a seek with varchar (2 reads). Promotions, loyalty (one read per member), supply and every
    removal read that way; the catalogue and the conventions read a page at once. Proposal (not built, Zein's call):
    - (A, recommended) the one-code read as a native query that casts its value to the column's type
      (`record_code = cast(:code as varchar(100))`, as `HoDownSequenceRepository` casts its domain): no schema change,
      nothing changes in any customer's data, a query plan only;
    - (B) `domain` and `record_code` made nvarchar (the script drops and rebuilds `uk_hol_down_record`, rewrites the
      table at the upgrade, the entity declares nvarchar): every read seeks, at the price of a table rebuilt in every
      store at its upgrade;
    - (C) the driver's `sendStringParametersAsUnicode=false`: refused (the nvarchar columns' Arabic text would be sent
      as varchar).
    The gain on the catalogue is small (its page read is one scan either way; only its removals and its ERROR rows read
    one code); the gain is on loyalty (a first pull of N members: N scans of a table holding the catalogue's rows too),
    promotions, supply and every removal. **Option A built with D4** (Zein, 2026-12-02): `DownRecordRepository`'s
    one-code read is the native `ONE_RECORD`, domain and code cast to varchar; checked on store D with the driver's
    nvarchar parameters: an Index Seek of `uk_hol_down_record` on both columns, 2 logical reads (36 before). No schema
    change. **Left as a note, cause unknown**: D2's pages slowing from 0.4 s to 2.3 s over 5,000 cards (not the tracking
    read); not chased.
  - **No "Run now" without a licence**: `POST /admin/holink/jobs/{code}/run` answers 402 on a store without a valid
    licence (`LicenseFilter`); store D has none. Its pulls in the D2 live check came from restarts (the job runs 25 s
    after a start). Without a licence a store answers 402 to everything but `/login`, `/config`, `/company-info`,
    `/license`, `/admin/license` and the event batch: no sale, no price call, no admin page; the link's jobs
    (heartbeat, pushes, pulls) run (they call the head office, whose licence is checked there). The licence of this
    PC is `LicenseGenerator/license-local.json` ("ZS Retail Dev", installation id 039495CA…, store D's machine id,
    valid until 2027-01-01): one upload makes store D licensed; nothing to generate. `license.json` is another
    machine's (6DCFF512…). **Uploaded on 2026-12-02** (Zein's go): store D VALID, its API answers 200 (402 before).
- **D3** (2026-12-01): as in the table. `CopiesDownPuller` gains a lock: a cycle waits for a one-domain pull in
  progress, a one-domain pull is skipped while a pull runs (every pull is on the ho-link thread today: the lock keeps
  it true whatever calls it). With it, `ConventionScriptObjects` (core, every start, store and head office): the three
  objects of `db/3.6.0/update.sql` no entity declares, made when missing with the script's statements (checked live:
  store D, a new installation, got them at its start; store B, upgraded by the script, unchanged). Live (SQL Server,
  head office 888, store D 559, heartbeat every 180 s): a card blocked at the head office was blocked at store D 162 s
  later, unblocked 164 s later, without a restart (the next heartbeat; the pull itself 117 ms, the heartbeat run with
  it 209 ms); store B on the new build pulls nothing, its 8 conventions untouched. The head office stopped for 6
  minutes: store D wrote one line and one exchange row when the link went OFFLINE, nothing at the next failed
  heartbeat, no pull tried; started again, the first heartbeat ONLINE pulled by itself (a card blocked meanwhile
  reached store D 125 s after the change).
- **D4** (2026-12-02): as in the table (decisions 4 and 5). What it does: `docs/modules/promotion.md`, "Promotions
  reserved to a convention at a head office (D4)", and `docs/modules/conventions.md`, "The reserved promotions go down
  (part D4)". Where it differs from the plan: `PromotionCopyDTO.of` refuses a reserved promotion without its
  convention's code (it would travel as public), and the code is absent from a public promotion's JSON (its copy is
  the JSON of before); the rule's head office argument is gone with the refusal (`CONVENTION_PROMOTION_HEAD_OFFICE`;
  its three sentences in the front's locales go with F2); the version crossing is seen in `StoreService.recordContact`
  (one read of the stored version per heartbeat). Live (head office 888, store D): two reserved promotions arrived,
  linked by code, the new convention applied before its promotion in one cycle; POS prices: a valid card 20 % and
  15 %, no card nothing, a blocked card refused; store B nothing.
- **U1** (2026-12-02): as in the table (decision 8). What it does: `docs/modules/conventions.md`, "The copies up (part
  U1)". Where it differs from the plan: the ticket line carries `conventionAmount` only, no `conventionCode` (a counted
  line's convention is always the ticket's card's); `conventionMemberNumber` waits for C7. The indexes N1 will read:
  `ix_ho_ticket_convention_card` (`convention_card_number`, `convention_code`, `completed_date`) INCLUDE (`status`,
  `convention_use`, `convention_amount`, `store_id`) and `ix_ho_return_convention_card` (`convention_card_number`,
  `convention_code`, `original_completed_date`) INCLUDE (`status`, `convention_amount`, `store_id`), both filtered on the
  copies with a card, in the script and in `ConventionScriptObjects`. Compatibility: an older store's copies accepted
  with the columns null; a 3.6.0 store to an older head office: the fields ignored (every copy DTO ignores unknown
  fields since task 2.2), the copy accepted; a ticket sent before U1 and sent again gets the new values on its row (the
  receiver replaces the content), but it is sent again only when it changes (no backfill). Live (head office 888, store
  D, store B): the three sales and two returns arrived with their card, use, sums and line amounts; a ticket sent with
  use 1 then returned in full was sent again and its row became use 0; the sale without a card has every new column
  null; store B's local card arrived (kept, never counted: `owner_promotions` `LOCAL`); the N1-shaped counts seek both
  indexes (2 logical reads).
- **Checks after U1** (Zein, 2026-12-02): card `D2-SANTE-00011` counts 1 use and 95.2 this month at store D (its
  till-card answer) and at the head office (380.8 of tickets less 285.6 of returns, 1 use): they agree (the report's
  "190.4" was a mistake of the report, not of the data). The ticket's `conventionAmount` now travels unrounded, as the
  returns' (a line may hold the till's amount as sent); **N1 must sum in decimal** (`BigDecimal.valueOf` of each value,
  cut at 9 decimals, half up to the millime): summed as doubles, a half-millime tie can be a millime low
  (`ConventionCopyAmountsTest`, module doc "The same millime on both sides"). The deployment order: the head office
  before its stores (`docs/deploy-note.md`).
- **U2** (2026-12-02): as in the table (decision 9). What it does: `docs/modules/conventions.md`, "The early push (part
  U2)". Where it differs from the plan or the prompt: the save calls `ConventionEarlyPush` where it stamps the
  ticket's use (one place for the three completing saves) and only a ticket with a convention benefit asks (a card
  without a benefit counts nothing); the convention's limits are read after the commit (a read inside the sale's
  transaction could mark it rollback-only on a failure); nothing is asked while the link is not ONLINE; the early run is
  an ordinary run of `SALES_PUSH` (recorded, its retries), after which the job's next run counts from its end, as after
  "Run now". A second sale inside the minute: `EarlyRunPlan` keeps one pending run and plans the next for the ask it is
  too early for; the longest wait is under 95 s (35 s + 60 s). Returns: no early push (agreed).
- **N1** (2026-12-02): as in the table (decision 10, head office side). What it does: `docs/modules/conventions.md`,
  "The network's usage question (part N1, head office)". `GET /ho/conventions/usage?convention=&card=&day=` answers
  `ConventionUsageAnswerDTO` (core: N2's client reads it): found or not found (`CONVENTION`, `CARD`, a 200 answer), the
  other stores' uses today, this month and amount this month, the card's and the convention's status. **The store's
  day**, as decided: the copies' dates are each store's clock and the store counts its own with its own; the head
  office's date could put a question near midnight or the month's end in another day or month. The amount through
  `Quantities.roundExactSum` (core: the rule written after U1). Where it differs from the plan: none in substance; the
  status and store filters ride on the indexes' included columns (store ids as a list: no join); the stores' list is
  read at each question (a scan of `ho_store`, 2 pages). Live: store E made (port 561: 560 is the demo store), the
  questions as store D, E and B (module doc's table); every read a seek, 2 logical reads; one question 15 ms (median
  of 20 over HTTP).
- **N2** (2026-12-02): as in the table (decision 10, store side). What it does: `docs/modules/conventions.md`, "The
  network's counts at the store (part N2)". Only `GET /conventions/till-card` asks (connect 1 s, read 2 s), only at a
  store whose promotions are the head office's (`ConventionNetworkCounts`), for a convention with a limit, while the
  link is ONLINE, with the store's day; kept per card per day, no new question within 30 s (an answer or a failure);
  `ConventionUsage.of` adds the kept figures to the own exact count (`Quantities.roundExactSum`) for the card window,
  the price calls, the promo-code check and the save's recount, none of which calls the head office. Zein's decisions
  before coding (2026-12-02): no answer keeps the day's last received figures and statuses, marked "not answered now,
  last answer at HH:mm:ss" (own count only when nothing came that day); a failure is kept 30 s too; the stricter status
  (card `BLOCKED`, convention `SUSPENDED`) applies from the kept answer too (a reuse, a failure), a new answer replaces
  it, never written to the store's copy. Where it differs from the plan: the till's limit gains `network`
  (`ConventionNetworkDTO`: answered, note, the other stores' figures, statuses; no front change); "not found" is an
  answer without figures (own count only), its statuses kept. Live: the module doc's table (store E refuses a card at
  its limit at store D, sees the amount left, keeps the limit and the block with the head office stopped; one question
  for two windows; nothing asked for a convention without a limit or at store B). S1 reads `answered`.
- **S1** (2026-12-02): as in the table (decision 11). What it does: `docs/modules/conventions.md`, "The 'online only'
  switch (part S1)". `ho_store.convention_requires_online` (off by default, the store PUT beside the loyalty switches,
  `db/3.6.0` guarded), last in the heartbeat answer, saved at the store in `hol_link_right` (`CONVENTION_REQUIRES_ONLINE`,
  `ConventionRequiresOnline`); on, a convention with a limit needs the last question of the day on the card answered
  and the link ONLINE (`ConventionNetworkCounts.unreachable`), else `HEAD_OFFICE_UNREACHABLE` (public prices, the card
  kept, never an error) at the card window and every price call after it. Where it differs from the plan: the save
  does not refuse (decision 11 corrected, Zein's view); the answer's age in the day is not judged (price calls never
  ask); a limit reached keeps its own code first; a "not found" answer counts as an answer. Nothing at the store's
  script (`hol_link_right` exists since the head office plan's step 6). The loyalty switches stay for L1.
- **R1** (2026-12-02): as in the table (decision 13). What it does: `docs/modules/conventions.md`, "The overruns (part
  R1, head office)". `GET /admin/headoffice/conventions/overruns` and `/overruns/count` (`HoConventionReportAPI`, module
  on, the right checked in the API; `HoConventionOverrunService`): one row per card, per limit, per period (the day,
  the month), `conventionId`, `holderName`, `max`, `actual`, `over`, `stores` (each store's part of the real figure; a
  return at the store that made it, a part may be negative). Zein's decisions before coding (2026-12-02): the amounts
  in SQL, paging in SQL, the two date-led filtered indexes (`ix_ho_ticket_convention_date`, `ix_ho_return_convention_date`,
  `db/3.6.0` guarded and `ConventionScriptObjects`), the tickets behind a row a second call with step 5. The decimal
  rule proved on SQL Server (SQL Server rounds a float into a decimal; A2's 69.287; 20,000 random months: 0 differences).
  Where it differs from the plan: each amount cast to 18 places, summed, then 9, then the millime (not 9 places each: a
  constructed edge split 9 places from Java, never 18); the month's uses are the sum of the day groups (grouped by
  card, SQL Server scanned U1's card-led index); the count has no filter (the list's total has them); `size` at most
  100. N1 still seeks its own two indexes.
- **The tickets behind an overrun row (planned with step 5's page, not built)**: `GET
  /admin/headoffice/conventions/overruns/tickets?conventionCode=&cardNumber=&limit=&day=yyyy-MM-dd|month=yyyy-MM` (the
  row's own fields; `day` for `USES_PER_DAY`, `month` otherwise), `read:admin-conventions`, same stores and rules as the
  row: `{tickets: [{storeId, storeCode, storeName, salesNumber, completedDate, status, conventionUse, conventionAmount,
  returns: [{returnNumber, returnDate, storeCode, conventionAmount}]}], returnsElsewhere: [...]}`, the tickets of the
  period by completed date, each with its returns (a return made at another store listed under its ticket; a return
  whose ticket is not in the period, none by construction). Read on U1's card-led indexes (one card, one period).
- **A1** (2026-12-02): as in the table (decision 17). `ZZDataInitializer.CONVENTION_READ_PERMISSIONS`: a store whose
  promotions are the head office's, module on, ADMIN gets `read:admin-conventions` only (new database and every start;
  nothing removed). The rights of every step 6 call, checked and tested: `docs/modules/conventions.md`, "The rights"
  (the table). New tests: `ZZDataInitializerRolesTest` (the read-only case), `StoreApiKeyFilterTest
  .conventionCallsNeedTheStoreKey`, `HoPromotionRightsTest`. Found, not changed: the head office's store PUT (the
  loyalty switches and S1's) and its promotions API check no right at the API, a logged-in user is enough (the routes'
  rights are the front's), as most of the API. F1 needs no new answer (`GET /config`: `conventionEnabled`,
  `ownership.PROMOTIONS`). No native query touched.
- **F1** (2026-12-02, front `bcd4546` + `b764468`): as in the table, and one gap found before coding (Zein: include
  it): the till's card button, the recall's card and the reserved promo code's sentence read `conventionShown` (the
  pages' "made here" rule) and were hidden at a store whose conventions are the head office's since D4; now the module
  alone (`tillConventionsOn`), its own commit first. Then `conventionsFromHeadOffice`, the pages read-only there (the
  Promotions page's note, `canWrite` false), the Roles page's read key only, the Promotions page's "Réservée à" shown
  read-only. Each reader of `conventionShown`: the till's three → `conventionEnabled`; the store's routes, guard and
  menu → `conventionEnabled` (`conventionPagesShown`); the Roles page → `conventionPermissionsShown`; the Promotions
  field → `conventionShown` or `conventionsFromHeadOffice`; the head office's menu and guard → unchanged (equal at a
  head office). What it does: `docs/modules/conventions.md`, "A store whose conventions are the head office's, in the
  front (part F1)". Corrected with F2 (front `80c2831`): a reserved promotion clicked in the Promotions tab did not open
  at such a store (the read-only form stopped the page); now its read-only view.
- **F2** (2026-12-02, front `80c2831` F1 fix, `4ff4ef2` head office, `b34a59c` labels): as in the table, with Zein's
  corrections before coding: nothing on the Jobs page (no convention job: the conventions travel in COPIES_DOWN and the
  pull after the heartbeat); the switch in the store form's first section next to "Le siège gère les modèles de
  tickets" (not inside the loyalty section, hidden for a store owning its loyalty); the labels on the store's "Données
  échangées" (no head office page lists the domains), `CUSTOMERS` included so that no domain stays raw. The
  `CONVENTION_PROMOTION_HEAD_OFFICE` sentences removed. What it does: `docs/modules/conventions.md`, "The head office,
  in the front (part F2)".
- **F3** (2026-12-02, front `eb3321d`): as in the table (decisions 11, 16). `HEAD_OFFICE_UNREACHABLE` is a reason of its
  own in `libs/convention-limit.js`: its sentence, a blue pill with a wifi-off icon, no figure in the card window, the
  event's reason; every place of the till says it. Where it differs from the plan: a recalled held or table ticket's
  card keeps the card window's limit (`recheckHeldCard`), said at once on the items screen; a reserved promo code
  refused for a limit now says the limit's sentence (the L2 codes showed raw before, found with F3). What it does:
  `docs/modules/conventions.md`, "The till's reason when the head office does not answer (part F3)". Zein: at a store
  not "online only" the till stays silent when the head office does not answer. **Only if a customer asks**: a small
  grey line in the card window ("Siège injoignable : plafonds comptés avec les chiffres du magasin"), shown when no
  answer came that day; never a toast nor a pill state.
- **L1** (2026-12-02): as in the table (decision 11), Zein's reading corrected before coding: a store-side save, no
  head office change, no script, no front. `LoyaltySwitches` (every linked store) saves `redeemRequiresOnline` and
  `enrolRequiresOnline` in `hol_link_right` at each heartbeat answer (both directions, S1's rule); `HeadOfficeLinkStatus`
  answers them from the saved rows for every reader (`StoreLoyaltyHooks`, `StoreLoyaltyNetwork`, `HeadOfficeLinkAPI`).
  `canEditMembers` and `canAdjustPoints` stay in memory. Unlinked: the rows stay unread; another head office: its
  first answer overwrites them. What it does: `docs/modules/head-office.md`, "The two switches at the store".
