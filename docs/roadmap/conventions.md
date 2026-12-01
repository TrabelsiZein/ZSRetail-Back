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
     per (convention, member number).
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
card on the till's ticket. The card flow first (C1-C7), the limits second (L1-L5), each part testable alone, little code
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
- The "Relevé" tab: the usage read from the tickets.
- Step 6: the head office owns the conventions where it owns the promotions (copies down, the stores' read-only pages,
  the network's limits, decision 16's sales copy).
