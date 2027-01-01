# Conventions (3.6.0)

An organisation (a ministry, a bank, a company) signs a convention with the retailer; its members show a card (or give
their member number) at the till and get a benefit. The benefit itself is a promotion reserved to the convention (step
2); this module holds the conventions and their cards. The design, the decisions (the reference) and the order of the
steps: `docs/roadmap/conventions.md`. This file says what is built.

Built: the whole back end of step 1, parts B1 (the switch), B2 (the tables), B3 (the conventions' API, rights and
events), B4 (the cards: list, generation, one by hand, block / unblock, the holder), B5 (Excel: the template, the
import, the export for the card printer); the front's parts F1 (the switch, the menus, the Roles pages, the list) and
F2 (the convention's page, "Informations"), F3 (the "Cartes" tab) and F4 (import, export, the Journal's names): "The
front" below. Step 1 is complete. Step 2 (the promotion reserved to a convention): part B1 built (the column
`promotion.convention_id`, the save rules, the form's choices, the head office guards: "Promotions reserved to a
convention" below and `docs/modules/promotion.md`, "Réservée à"), part F1 built (the promotion form's field, the
list's badge and filter, the convention's Promotions tab), part B2 built (the engine's two runs with the card of a
price call), part B3 built (the sale check: "The sale check (step 2, part B3)" below).
The later steps (the till, the returns, the statement, the head office's ownership): the roadmap. Step 5 (the Relevé):
part B1 built, the store's back end ("The Relevé (step 5)" below).

## What 3.6.0 contains, and what it does not

**In 3.6.0**: conventions with **cards** (made, imported, added by hand, blocked, exported for the printer), a
promotion reserved to a convention (its benefit), the card at the till with the limits (per day, per month, amount per
month), the returns giving a use back, the Relevé (store and head office, with its Excel file), the head office's
overruns page (with its Excel file), the convention in the tickets histories and the return details, a head office
owning the conventions of the stores that take its promotions, and the payment methods a convention accepts (ZEN).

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

All the calls in one place:

| Call | Right | Part |
|---|---|---|
| `GET /conventions?state=&q=&page=&size=` | read | B3 |
| `GET /conventions/{id}` | read | B3 |
| `POST /conventions`, `PUT /conventions/{id}`, `PUT /conventions/{id}/status`, `DELETE /conventions/{id}` | write | B3 |
| `GET /conventions/{id}/cards?status=&q=&exported=&page=&size=` | read | B4 |
| `POST /conventions/{id}/cards/generate`, `POST /conventions/{id}/cards`, `PUT /conventions/{id}/cards/status`, `PUT /conventions/{id}/cards/{cardId}/holder` | write | B4 |
| `GET /conventions/cards/template?lang=fr\|en` | read | B5 |
| `POST /conventions/{id}/cards/import` (multipart `file`) | write | B5 |
| `POST /conventions/{id}/cards/export {status, onlyNeverExported}` | write | B5 |
| `GET /promotion/convention-choices?promotionId=`, `GET /promotion/paginated?convention=public\|reserved\|<id>` | the promotion API's | step 2, B1 / F1 |
| `GET /conventions/{id}/statement?from=&to=&q=&page=&size=`, `GET /conventions/{id}/statement/tickets?card=&from=&to=` | read | step 5, B1 |
| `GET /conventions/payment-method-choices` | read | accepted payment methods (ZEN) |

Five beans, only with `convention.enabled=true`: `ConventionAPI`, `ConventionService`, `ConventionCards`,
`ConventionCardImport`, `ConventionEvents` (`ConventionCardExcel` reads and writes the files: no bean).

## The switch: `convention.enabled` (part B1)

| Key | Values | Absent |
|---|---|---|
| `convention.enabled` | `true` \| `false`, trimmed, any case | `false` |

- A store and a head office alike. `false` in core's `application.properties`; the commented line in
  `docs/config/reference-store.properties` and `reference-headoffice.properties`.
- Blank is `false`. Any other value is one WARN at the start (`Conventions: convention.enabled='…' is neither true nor
  false: the conventions module is off`) and the module off: never a refused start (`NodeOwnership.isConventionSet`,
  as `communication.enabled`). Seen live on 2026-11-28 (a value `true,eventlog.enabled=true` given by mistake).
- `GET /config` field `conventionEnabled` (last); the startup summary says `conventions on`.
- **Off**: no bean of the module (`Installation.CONVENTION`: `ConventionAPI`, `ConventionService`, `ConventionCards`,
  `ConventionCardImport`, `ConventionEvents`),
  so every `/conventions` address answers 404. The tables and their rows stay.

## Who changes them (decision 2)

The conventions follow the promotions. `ApplicationModeService.isConventionManagedHere()`: the module on, and a head
office or a store that owns its promotions. On a store whose promotions are the head office's
(`ownership.promotions=HEAD_OFFICE`) the beans exist, the reads answer, and every change answers **409**
`CONVENTION_OWNED_BY_HEAD_OFFICE`; its ADMIN gets no Conventions right and the page is hidden there (F1) until step 6
brings the copies down and the read-only pages.

## The tables (part B2)

`convention` and `convention_card` (core: a store and a head office), delivered by `db/3.6.0/update.sql` in Hibernate's
exact form (`ConventionTableTest`). The columns, their rules and their indexes: `docs/roadmap/conventions.md`, "B2".
In short: `convention` (code unique, name, organisation, start / end dates, status `ACTIVE` / `SUSPENDED`, recognition
`CARDS` / `NO_CARD`, the three limits, card prefix and digits, the generation counter, origin); `convention_card`
(number unique in the whole installation, the convention, status `ACTIVE` / `BLOCKED`, the optional holder name / phone
/ employee number, `exported_at`). Every text column nvarchar; the amounts `float` as every amount of the application
(ticket totals, promotion amounts: `float(53)`, Java `Double`).

## The API (part B3)

`core.convention.controller.ConventionAPI`, hand-written (not `_BaseController`: its free PUT and its DELETE would skip
the rules and the events). Every change goes through `core.convention.service.ConventionService`.

| Call | Right | Answer |
|---|---|---|
| `GET /conventions?state=ACTIVE\|SUSPENDED\|EXPIRED\|UPCOMING\|all&q=&page=&size=` | `read:admin-conventions` | `{content, totalElements, totalPages, number, size}`, by code; `size` at most 100 (default 20) |
| `GET /conventions/{id}` | `read:admin-conventions` | the convention (the row below) |
| `POST /conventions` | `write:admin-conventions` | the convention created |
| `PUT /conventions/{id}` | `write:admin-conventions` | the whole form (an empty limit is no limit); the convention |
| `PUT /conventions/{id}/status` `{status: SUSPENDED\|ACTIVE}` | `write:admin-conventions` | the convention; the same status again changes nothing |
| `DELETE /conventions/{id}` | `write:admin-conventions` | `{id, code}`; only without a card |
| `GET /conventions/payment-method-choices` | `read:admin-conventions` | `[{code, name, source}]`: the accepted payment methods' choices ("Accepted payment methods", below) |

- The form: `code`, `name`, `organisation`, `startDate`, `endDate` (`yyyy-MM-dd`), `recognition`, `maxUsesPerDay`,
  `maxUsesPerMonth`, `maxAmountPerMonth`, `cardPrefix`, `cardDigits`, `acceptedPaymentMethodCodes` (3.6.0, ZEN: below). Anything else (`status`, `origin`,
  `lastCardSeq`...) is ignored: the status has its own call, the origin and the counter are never read from a request.
- `state` filters on the state of today (Zein, 2026-11-28: the front's radio filter): ACTIVE = in force today (the
  status ACTIVE and today within the dates), SUSPENDED, EXPIRED, UPCOMING, or all (empty, `all`); the same rule as
  the row's `state` (`ConventionService.inState`, a Specification, and `Convention.stateOn`). `q` is found in the code,
  the name or the organisation, any case, `%` and `_` as typed.
- A row: the stored values, plus `state` (`ACTIVE`, `SUSPENDED`, `EXPIRED`, `UPCOMING`), `cardsActive`,
  `cardsBlocked` (one GROUP BY over `ix_convention_card_convention` for the whole page), `cardSettingsFixed` (the
  convention has a card: recognition, prefix and digits locked), `lastCardSeq` and `nextCardNumber` (F3: the counter
  and the number it gives next, the prefix in effect and the digits, `MIN-SANTE-00027`; null with `NO_CARD`; a
  generation skips a number already used, its answer gives the real first), `createdAt` / `createdBy` / `updatedAt` /
  `updatedBy`.
- **The state is worked out on the server** (`Convention.stateOn`, the server's date): SUSPENDED as stored, else
  UPCOMING before the start, EXPIRED after the end, ACTIVE within them, both days included. One rule for the list, the
  page and, later, the till (a convention applies only in state ACTIVE); never the browser's clock, never stored.

### The rules

- **Code**: trimmed, upper-cased, A-Z, 0-9 and `-` only (`ConventionNumbers`, the card numbers' characters), at most 20 since
  3.13.1 (`Convention.NEW_CODE_LENGTH`, what Business Central keeps; 30 before: such a convention is edited as before, and received from the headoffice as it is),
  unique whatever its case; never changed after the creation (a PUT giving another code is refused; the same code in
  any case, or none, is fine).
- **Name and organisation**: required (blank is empty), trimmed, at most 150.
- **Dates**: a start date; the end empty or not before the start (one day: start = end).
- **Limits**: each empty (no limit) or above 0.
- **Recognition**: `CARDS` (default) or `NO_CARD`. **Card prefix**: empty (= the code) or A-Z, 0-9, `-`, at most 30.
  **Card digits**: 4 to 9, default 5 (prefix 30 + `-` + 9 = the 40 of a card number).
- **`NO_CARD` switched off in 3.6.0** (Zein's decision, 2026-12-03: C7, the till's member number without a card, is
  not built in this release). A creation with `NO_CARD`, or a change of a `CARDS` convention to it, is refused:
  `CONVENTION_NO_CARD_UNAVAILABLE` (field `recognition`), checked before the card settings' rule. A convention already
  `NO_CARD` keeps it (its other changes are saved) and may change to cards. Nothing is deleted: the enum value, the
  rules and the screens of `NO_CARD` stay, for C7 later. The form offers cards only (`recognitionChoices` in the
  front's `src/libs/convention-form.js`; a saved `NO_CARD` shows its choice greyed, with a hint). Dev, 2026-12-03:
  one such convention, `BANQUE-BT` "Employés BT" on `pos_store_b` (id 2, local), left as it is.
- **The loyalty cards' range** (step 3, C1): a `CARDS` convention whose prefix in effect would make numbers starting
  with `LYL-` (the prefix `LYL` or `LYL-...`, or the code `LYL` with no prefix) is refused,
  `CONVENTION_PREFIX_RESERVED`. The server numbers every loyalty card there by itself (`LYL-000001`, the network's
  `LYL-<store>-000001`, `LYL-HO-000001`; nobody types one, editing never changes it), so a convention card in that
  range could one day be the next loyalty card made, and a refusal at the enrolment would block it for good.
  Checked when the convention has no card (with cards the prefix is fixed; the generation checks again).
- **With a card** (active or blocked): recognition, prefix in effect (empty and the code are the same prefix) and digits
  can no longer change; the other fields can.
- **Delete**: only a convention without any card (decision 9) and without a promotion reserved to it (step 2, B1);
  otherwise suspend it.
- A save that changes nothing writes nothing (no event, `updated_by` kept).

### Refusals

`{error, code, params}` (`ConventionException`, a `CodedRefusal`: the front shows `serverErrors.<code>`).

| Status | Code | Params |
|---|---|---|
| 400 | `CONVENTION_CODE_REQUIRED` | |
| 400 | `CONVENTION_CODE_INVALID` | `code` |
| 400 | `CONVENTION_CODE_TAKEN` | `code` (also two creations at once: the unique key) |
| 400 | `CONVENTION_CODE_FIXED` | `code`, `asked` |
| 400 | `CONVENTION_NAME_REQUIRED`, `CONVENTION_ORGANISATION_REQUIRED`, `CONVENTION_START_REQUIRED` | |
| 400 | `CONVENTION_TOO_LONG` | `field` (`code`, `name`, `organisation`, `cardPrefix`), `max` |
| 400 | `CONVENTION_END_BEFORE_START` | `start`, `end` |
| 400 | `CONVENTION_LIMIT_INVALID` | `field` (`maxUsesPerDay`, `maxUsesPerMonth`, `maxAmountPerMonth`) |
| 400 | `CONVENTION_RECOGNITION_UNKNOWN`, `CONVENTION_STATUS_UNKNOWN` (`PUT …/status`), `CONVENTION_STATE_UNKNOWN` (the list) | `value` |
| 400 | `CONVENTION_PREFIX_INVALID` | `prefix` |
| 400 | `CONVENTION_PREFIX_RESERVED` (step 3, C1; also the generation) | `prefix` (the prefix in effect) |
| 400 | `CONVENTION_CARD_DIGITS` | `min`, `max` |
| 400 | `CONVENTION_NO_CARD_UNAVAILABLE` (3.6.0: `NO_CARD` chosen, not built; before the next) | `field` (`recognition`) |
| 400 | `CONVENTION_CARD_SETTINGS_FIXED` | `field` (`recognition`, `cardPrefix`, `cardDigits`), `code` |
| 400 | `CONVENTION_HAS_CARDS` | `code`, `cards` |
| 400 | `CONVENTION_HAS_PROMOTIONS` (step 2, B1; after the cards) | `code`, `promotions` (their count) |
| 403 | `CONVENTION_FORBIDDEN` | `permission` |
| 404 | `CONVENTION_NOT_FOUND` | `id` |
| 409 | `CONVENTION_OWNED_BY_HEAD_OFFICE` | |

A malformed body (a date that is not `yyyy-MM-dd`, a limit that is not a number) is Spring's own 400, without a code.

## The rights (decision 11)

`read:admin-conventions` (the reads) and `write:admin-conventions` (every change), the same keys on a store and a head
office. `ZZDataInitializer.CONVENTION_ADMIN_PERMISSIONS`: in ADMIN's set of a new database and given to ADMIN at every
start where `isConventionManagedHere()` (a database of before, the module turned on later); never another role (the
Roles page, F1). The labels of the Roles page and of `AdminLabels` come with F1: `AdminLabels.java` is written by the
front's `tools/admin-labels-check.mjs --write` from the Roles page, so a key added by hand before the page has it would
fail the front's check; until then an event names the key itself.

**Step 6, part A1 (decision 17)**: at a store whose promotions, and so conventions, are the head office's, with the
module on, ADMIN gets `read:admin-conventions` only (`ZZDataInitializer.CONVENTION_READ_PERMISSIONS`, a new database
and every start; a write key ticked by hand earlier stays, nothing is removed): the read-only pages of F1. Module off:
nothing. A new head office's ADMIN (module on): both keys, plus its head office pages; a new store owning its
promotions: both. Live after a restart: stores D and E read only, store B and the head office both.

Every call added or changed in step 6, who may call it and what is checked:

| Call | Who | Checked | Test |
|---|---|---|---|
| `/conventions/**` at the head office: reads (list, one, cards, template) | a user | `read:admin-conventions` (403 `CONVENTION_FORBIDDEN`) | `ConventionAPITest` (rights, B4 cards' rights) |
| `/conventions/**` at the head office: changes (create, edit, status, delete, cards, import, export) | a user | `write:admin-conventions` | `ConventionAPITest` |
| `/conventions/**` at a store whose conventions are the head office's | a user | the reads as above; every change 409 `CONVENTION_OWNED_BY_HEAD_OFFICE` (after the write key) | `ConventionAPITest.ownedByHeadOffice` |
| `GET /admin/headoffice/conventions/overruns`, `/overruns/count` (R1) | a user | `read:admin-conventions` | `HoConventionReportAPITest` |
| `PUT /admin/headoffice/stores/{id}` with `conventionRequiresOnline` (S1) | a user | no right at the API, as the loyalty switches beside it (`redeemRequiresOnline`, `enrolRequiresOnline`): a logged-in user; the Stores page's route right is the front's | `StoreServiceTest.conventionRequiresOnline` (the rule of the field) |
| `/admin/headoffice/promotions` with a reserved promotion (`conventionId`, D4) | a user | no convention right: the promotions API checks none of its own either | `HoPromotionRightsTest`, `HoPromotionServiceTest` (D4) |
| `GET /ho/conventions/usage` (N1) | a store | the store's key (`X-Store-Code`, `X-Store-Key`); a user's token never passes | `StoreApiKeyFilterTest.conventionCallsNeedTheStoreKey`, `HeadOfficeConventionAPITest` (the principal) |
| `GET /ho/down` domain `CONVENTIONS` (D1), `POST /ho/sales` with the card (U1), `POST /ho/heartbeat` with the switch (S1) | a store | the store's key | `StoreApiKeyFilterTest.conventionCallsNeedTheStoreKey` |
| `GET /conventions/till-card` at a store (C1, N2, S1) | any logged-in user (the cashier) | no right | `ConventionTillAPITest` |

F1 needs no new answer: `GET /config` gives `conventionEnabled` and `ownership.PROMOTIONS` (`HEAD_OFFICE`: the
conventions are the head office's), read by the front's getters `conventionEnabled` and `conventionShown`.

Live (2026-12-02): a head office user without `read:admin-conventions` (role `A1_NO_CONVENTIONS`): the overruns, the
count and `/conventions` answer 403 `CONVENTION_FORBIDDEN` (the admin: 200); a store E user with both keys (role
`A1_CONVENTIONS_WRITE`): `POST /conventions` 409 `CONVENTION_OWNED_BY_HEAD_OFFICE`, the list 200 (2 conventions); the
usage question with no header, an admin's token only, or a wrong key: 401.

## The cards (part B4)

`core.convention.service.ConventionCards`, on the same API, the same rights (the list: read; the rest: write), the same
404 and 409. A card is never deleted, only blocked; a blocked card can be unblocked.

| Call | Right | Answer |
|---|---|---|
| `GET /conventions/{id}/cards?status=ACTIVE\|BLOCKED\|all&q=&exported=&page=&size=` | read | a page by number; `q` in the number, the holder's name or employee number (never the phone); `exported` true / false (`exported_at`, B5) |
| `POST /conventions/{id}/cards/generate {count}` | write | `{conventionId, generated, skipped, skippedNumbers (the first 50), first, last, lastCardSeq}` |
| `POST /conventions/{id}/cards {number, holderName, holderPhone, holderEmployeeNo}` | write | the card |
| `PUT /conventions/{id}/cards/status {ids, status: BLOCKED\|ACTIVE}` | write | `{status, changed, unchanged}` |
| `PUT /conventions/{id}/cards/{cardId}/holder {holderName, holderPhone, holderEmployeeNo}` | write | the card |

A card: `id, cardNumber, status, holderName, holderPhone, holderEmployeeNo, exportedAt, createdAt, createdBy,
updatedAt, updatedBy`. The calls on several cards name their convention in the address (the roadmap's
`/conventions/cards/status` became `/conventions/{id}/cards/status`): a card of another convention is refused, 404
with its id, and nothing changes.

### Which conventions take cards

- Recognition `CARDS` only (decision 4): with `NO_CARD`, a generation and a card by hand answer `CONVENTION_NO_CARDS`.
- Not an expired one (its end before today): `CONVENTION_EXPIRED`. A suspended or upcoming one takes cards: the cards
  are prepared before the start, or during a suspension. Blocking, unblocking and the holder stay possible on any.

### The generation

- Number = the prefix in effect (`Convention.prefixInEffect`: the card prefix, else the code) + `-` + the counter on
  the convention's digits: `MIN-SANTE-00001`, `CLT-00001`. 1 to 5,000 per run (`CONVENTION_GENERATE_COUNT`).
- The counter `last_card_seq` is read under the convention's row lock (`ConventionRepository.lockById`,
  `PESSIMISTIC_WRITE`: SQL Server `updlock, holdlock, rowlock`) and written in the same transaction: two generations of
  one convention follow each other, never the same number.
- A number already used is **skipped** and counted (the counter goes past it): a card of any convention (a number
  typed by hand, another convention with the same prefix), an item code, an item barcode (`item.barcode` and
  `item_barcode.barcode`), a loyalty card number (`loyalty_member`; on a store whose loyalty is the head office's the
  copies are written there too). One query per table with `PREFIX-%`, whatever the count; those columns are varchar,
  read by a scan (cheap at a store's size, once per generation, never at the till).
- **All or nothing**: not enough numbers left on the digits (`CONVENTION_NUMBERS_EXHAUSTED`, with `left`) inserts
  nothing and keeps the counter. A number taken between the read and the insert (a rare race with a card by hand or
  another convention's generation) meets `uk_convention_card_number`: everything rolls back, 409
  `CONVENTION_CARDS_BUSY`, try again.
- Inserted in JDBC batches of 1,000 (`ConventionCardBatchInsert`, in the generation's transaction): 5,000 cards in
  0.5 s on store B (the HTTP call, measured 2026-11-28).

### One card by hand

The number typed: trimmed, upper-cased, A-Z, 0-9 and `-`, at most 40. Refused: empty, other characters, too long, a
card of any convention (`CONVENTION_CARD_NUMBER_TAKEN`, with its convention's code), a number the till already reads
(`CONVENTION_CARD_NUMBER_RESERVED`, `kind` `ITEM_CODE`, `ITEM_BARCODE` or `LOYALTY_CARD`; any case), or a number of
the loyalty cards' range, `LYL-...` (`kind` `LOYALTY_RANGE`, step 3, C1, before any query). The counter does
not move: a later generation skips that number. The holder's three fields may come with it.

### Block, unblock, the holder

- Block / unblock: 1 to 500 cards of the convention in one call (`CONVENTION_CARD_IDS`); the cards already in the asked
  status are left alone, without an event (`unchanged`); one event per card changed.
- The holder: name (150), phone (30), employee number (50), all optional, trimmed, blank is empty, never checked
  (decision 5). A save that changes nothing writes nothing.

## Refusals of the cards

| Status | Code | Params |
|---|---|---|
| 400 | `CONVENTION_NO_CARDS` | `code` |
| 400 | `CONVENTION_EXPIRED` | `code`, `end` |
| 400 | `CONVENTION_GENERATE_COUNT` | `min`, `max` |
| 400 | `CONVENTION_NUMBERS_EXHAUSTED` | `code`, `left`, `digits` |
| 400 | `CONVENTION_CARD_NUMBER_REQUIRED` | |
| 400 | `CONVENTION_CARD_NUMBER_INVALID` | `number` |
| 400 | `CONVENTION_CARD_NUMBER_TAKEN` | `number`, `convention` |
| 400 | `CONVENTION_CARD_NUMBER_RESERVED` | `number`, `kind` |
| 400 | `CONVENTION_TOO_LONG` | `field` (`cardNumber`, `holderName`, `holderPhone`, `holderEmployeeNo`), `max` |
| 400 | `CONVENTION_CARD_IDS` | `min`, `max` |
| 400 | `CONVENTION_CARD_STATUS_UNKNOWN` | `value` |
| 404 | `CONVENTION_CARD_NOT_FOUND` | `ids` |
| 409 | `CONVENTION_CARDS_BUSY` | `code` |

## Import (part B5, decision 7)

`POST /conventions/{id}/cards/import`, multipart `file` (write right). `ConventionCardImport` (the run) and
`ConventionCardExcel.read` (the file). Answer `{conventionId, lines, accepted, refused: [{row, number, reason, ...}]}`:
the good lines are kept, the refused ones answered in the file's order with their Excel row, the number as read and a
reason code. Only a convention with recognition `CARDS`, not expired (as the generation); 404, 409 as every change.
The convention's row is locked for the run (one import or generation at a time); the cards go in by JDBC batches; the
counter `last_card_seq` does not move (a later generation skips the numbers imported).

**The file.** One `.xlsx` for one convention, its first sheet. The first row with content is the header; its columns
are found by their name, in French or English, any case, accents or not, in any order, other columns ignored (an
export reads back):

| Column | Names recognised (after "lower case, no accents") | |
|---|---|---|
| card number | numéro de carte, numéro carte, n° de carte, no de carte, numéro, carte, card number, card no, card, number | required |
| holder name | titulaire, nom du titulaire, nom titulaire, nom, nom et prénom, holder, holder name, name, full name | optional |
| phone | téléphone, tél, mobile, gsm, phone, phone number | optional |
| employee number | matricule, numéro de matricule, employee number, employee no, employee id, staff number | optional |

`GET /conventions/cards/template?lang=fr|en` (read right) gives the empty file: the header "Numéro de carte,
Titulaire, Téléphone, Matricule" (English: "Card number, Holder name, Phone, Employee number"), the four columns
formatted as text, so a number typed keeps its leading zeros.

**The whole file refused** (400, `{error, code, params}`, no card, no event):

| Code | When |
|---|---|
| `CONVENTION_IMPORT_EMPTY` | no byte, no sheet, nothing, or the header only |
| `CONVENTION_IMPORT_TOO_BIG` (`maxKb`) | over 2 MB (5,000 lines of four columns are about 110 KB) |
| `CONVENTION_IMPORT_NOT_XLSX` | not an .xlsx: a .csv, an old .xls, another file renamed |
| `CONVENTION_IMPORT_NO_HEADER` (`expected`) | the first row has no card number column (a file without its header) |
| `CONVENTION_IMPORT_TOO_MANY_ROWS` (`max`) | over 5,000 lines (as a generation): split the file |

**The cells.** A text is trimmed (a non-breaking space as a space); a number cell is read as its plain digits (`12345`,
and `1.2345E4` typed as a number is `12345`; an EAN-13 stays whole); a formula gives its value; empty rows are
skipped. Excel keeps 15 significant digits: a number cell of 16 digits or more was already changed, its line is
refused (`NUMBER_CHANGED_BY_EXCEL`). A text cell holding `1.2345E4` is a text, refused for its characters. Arabic and
accented text is kept as typed.

**The reasons of a refused line** (`reason`, with its values):

| Reason | When |
|---|---|
| `NUMBER_EMPTY` | no number (a holder alone is not a card) |
| `NUMBER_CHANGED_BY_EXCEL` | a number cell over 15 digits |
| `NUMBER_TOO_LONG` (`max` 40) | over 40 characters |
| `NUMBER_INVALID` | other characters than A-Z, 0-9 and `-` (after trimming and upper-casing) |
| `DUPLICATE_IN_FILE` (`firstRow`) | the same number on an earlier line of the file (the first is kept) |
| `HOLDER_NAME_TOO_LONG`, `HOLDER_PHONE_TOO_LONG`, `HOLDER_EMPLOYEE_NO_TOO_LONG` (`max`) | over 150, 30, 50 characters |
| `CARD_TAKEN` (`convention`) | already a card, of this convention or another |
| `ITEM_CODE`, `ITEM_BARCODE`, `LOYALTY_CARD` | a number the till already reads: an item code, an item barcode (both columns), a loyalty card number (any case) |
| `LOYALTY_RANGE` | step 3, C1: a number starting with `LYL-`, kept for the loyalty cards (even with no such member yet) |

A line is never refused for a missing holder name (decision 5). The other numbers are read once per run, each column
whole, and looked up in memory: an `upper(x) in (1,000 values)` on those varchar columns compared every row with every
value (5,000 lines took 17.5 s on store B; 2.0 s since).

## Export (part B5, decision 8)

`POST /conventions/{id}/cards/export {status, onlyNeverExported}`, the file for the card printer. **The write right**:
the export stamps the cards and gives the file that becomes physical cards; a reader may see the cards on the screen,
not have them printed. A POST, not a GET: it changes the cards.

- `status`: `ACTIVE` (the default), `BLOCKED` or `all`; `onlyNeverExported`: only the cards without `exported_at`.
- One `.xlsx`, sheet "Cartes", by card number: **Numéro de carte, Code convention, Convention, Organisation,
  Titulaire, Matricule** (decision 8; never the phone), every cell text. The file is named
  `cartes-<code>-<yyyyMMdd-HHmm>.xlsx` (`Content-Disposition`), its card count in `X-Cards-Count` (exposed to the
  browser). No card: the header only, `X-Cards-Count: 0`.
- `exported_at` is stamped on the cards written where it was empty: it is the **first** export (a card exported again
  keeps its date), so "only the cards never exported" twice gives the new cards only, then nothing.
- Any convention (an expired one too: its cards may be printed again); 404, 409 as every change.

## The events (decision 3: a store's event log only)

`core.convention.service.ConventionEvents`, all Notable, written after the commit (none for a refusal). On a head
office the event log is off: nothing is written. A convention's events have the subject `CONVENTION` (the id; the code
as the label), a card's `CONVENTION_CARD` (the id; the number as the label).

| Code | Subject | When | Values |
|---|---|---|---|
| `CONVENTION_CREATED` | convention | created | the details list its values: "Convention MIN « … » créée : Nom … ; Organisation … ; Du … ; …" |
| `CONVENTION_UPDATED` | convention | a value changed | each field before → after: "Nom : A → B ; Utilisations max par jour : 1 → 2" |
| `CONVENTION_SUSPENDED` / `CONVENTION_REACTIVATED` | convention | the status changed | old / new value `ACTIVE` / `SUSPENDED` |
| `CONVENTION_DELETED` | convention | deleted (no card) | its values in the details |
| `CONVENTION_CARDS_GENERATED` | convention | one per run | the count in the amount column (`AMOUNT_IS_COUNT`): "20 cartes générées pour la convention MIN-SANTE : MIN-SANTE-00001 à MIN-SANTE-00020 (1 numéro sauté, déjà pris)." |
| `CONVENTION_CARD_ADDED` | card | one by hand | "Carte X ajoutée à la convention Y, titulaire …, matricule …" |
| `CONVENTION_CARD_BLOCKED` / `CONVENTION_CARD_UNBLOCKED` | card | one per card changed | old / new value `ACTIVE` / `BLOCKED` |
| `CONVENTION_CARD_HOLDER_CHANGED` | card | a holder field changed | "Titulaire : A → B ; Matricule : … ; Téléphone : modifié" |
| `CONVENTION_CARDS_IMPORTED` | convention | one per import run (a run that keeps nothing too; not a file refused whole) | the cards kept in the amount column: "12 cartes importées pour la convention MIN-SANTE depuis « min-sante-30.xlsx » (17 lignes refusées)." |
| `CONVENTION_CARDS_EXPORTED` | convention | one per export (an empty one too) | the cards written in the amount column: "5000 cartes exportées pour la convention CLINIQUE-TEST (cartes actives, jamais exportées)." |

The French names are the screen's (`ConventionEvents.describe`); the Journal names the codes, the subjects and the values in fr / en / ar (F4: `admin.eventLog.codes`, `subjects`, `values`). **The
holder's phone is never in an event** (decision 15): its change is written "Téléphone : modifié", without the value.
`CONVENTION_CARD_ADDED` is in the roadmap (a lost card replaced is worth its line) though not in the B4 brief.

## The front (`ZSRetail-Front`, parts F1 to F4)

- **The switch.** `GET /config` `conventionEnabled` into the app-config store (false when absent or when the call
  fails). Two getters: `appConfig/conventionEnabled` (the module on, a store or a head office) and
  `appConfig/conventionShown` (on, and `ownership.promotions` is not `HEAD_OFFICE`: the back end's
  `isConventionManagedHere`, from the ownership GET /config already gives). The pages, menus and Roles entries read
  `conventionShown`: a store whose promotions are the head office's shows nothing (its API answers 409 to every
  change, its ADMIN has no right), as decided for step 1.
- **The pages.** `admin-conventions` (`/admin/conventions`) on a store, `admin-headoffice-conventions`
  (`/headoffice/conventions`, `twinOf`, `meta.conventions`, guard `byConvention`) at the head office, the same
  component `views/admin/conventions/ConventionsList.vue`; both with the store's keys (`resource: 'admin-conventions'`,
  the API's). Elsewhere (`CONVENTION_ROUTES`, `navigation/store-mode-routes.js`) the route goes home and the search bar
  hides it. The menu entry "Conventions" is in Catalogue, just after Promotions, on both. F2: `admin-convention-new`
  (`/admin/conventions/new`) and `admin-convention` (`/admin/conventions/:id`), their head office twins
  (`/headoffice/conventions/new`, `/:id`), the same guard and keys, `ConventionPage.vue`; no menu entry.
- **The Roles pages.** The two rights under "Conventions" (store: `CONVENTION_PERMISSIONS`, its own group; head office:
  the Catalogue group, from the route's `writePermission`), named "Conventions (consulter)" and "Conventions (créer,
  modifier, gérer les cartes)" (fr / en / ar). `AdminLabels` (the event log's names of the rights) is written from the
  store's Roles page by `tools/admin-labels-check.mjs --write`.
- **The list.** `GET /conventions` through `libs/conventions.js` (`listConventions`, `skipErrorPopup`: a refusal shows
  in the page, `serverErrors.CONVENTION_*`; `CONVENTION_FORBIDDEN` names the right as the Roles page does,
  `libs/right-labels.js`, as `COMM_FORBIDDEN`). Columns: code, name, organisation, start, end ("Sans fin"), the state as a
  badge (the row's `state`, never worked out in the browser), recognition, active and blocked cards ("—" with
  `NO_CARD`). Above the table, always in view: the state filter (En vigueur by default, Suspendues, Expirées, À venir,
  Toutes) and the search (code, name, organisation, after 400 ms), on one row (the search below on a narrow screen);
  10 rows a page (the server's limit 100). The empty state says why (no convention, none in this state, none for the
  search) and offers every convention. F2: "Nouvelle convention" in the banner (write right), a row opens its page,
  the card counts grouped by thousands (5 000; 5,000 in English).
- **The convention's page (F2).** `ConventionPage.vue`, a full page. The banner (`AdminPageHeader`): the name, the
  code and the organisation, the state of today as a badge, "Retour à la liste" as its button; with the write right
  Suspendre / Réactiver (each confirmed in the app's dialog), Supprimer (only with no card; the server's
  `CONVENTION_HAS_CARDS` shown if it refuses) and Enregistrer (Créer la convention on `/new`). The tabs from one list
  (`libs/convention-form.js` `TABS`), the tab in the address (`?tab=info`): "Informations" only (F3 adds "Cartes",
  hidden with `NO_CARD`). `ConventionInfoTab.vue`, four sections in two columns: identity (the code required at the
  creation, then fixed), period and status (the end empty = "Sans fin"; the stored status "Active" / "Suspendue"
  beside the state), recognition (with cards / no card; the prefix, empty = the code, and the digits 4 to 9 with an
  example, MIN-SANTE-00001; disabled with one sentence once `cardSettingsFixed`), the limits (empty = no limit, said;
  counted per card; the amount in TND, 3 decimals; a warning, never blocking, when the uses per month are below the
  uses per day). The dates through `b-form-datepicker` in the screen's language (dd/MM/yyyy, as the list). The banner
  stays in view under the navbar while the form scrolls (large screens); no "Actualiser" on a new convention. The page checks the obvious (`formErrors`: the server's rules)
  once a field is left or a save tried; the server stays the judge: a refusal that names a field shows beside it
  (`fieldOfRefusal`), the others above the form. The consult right alone: the same page read only with a notice, no
  button (`/new` goes back to the list). Unsaved changes: leaving the page (a link, the back button, Actualiser) asks
  first in the app's dialog; closing or reloading the browser tab gets the browser's own question.
- **The cards (F3).** The tab "Cartes" (`ConventionCardsTab.vue`, `?tab=cards`), only on a saved convention with
  cards (`TABS`: the server's recognition), its title with the count (active and blocked). At the top the figures:
  active, blocked (the convention's counts) and never exported (`GET …/cards?exported=false&size=1`, its total); a
  click on one filters the list. The list by the server, 20 a page (10 to 100): number, status, holder, employee
  number, phone, exported (dd/MM/yyyy or "Jamais"); the status (all / active / blocked) and exported (all /
  exported / never) filters and the search (number, holder, employee number) on one row, no browser suggestions.
  With the write right: "Générer des cartes" (a small window, one field 1 to 5,000, the first and last numbers from
  `nextCardNumber` before confirming, "not enough numbers" when the digits run out; after it, how many with the first
  and last and the numbers skipped), "Ajouter une carte" (the number in capitals, 40 at most, and the holder's three
  optional fields; a number the till reads named by its kind), the holder of a card (three optional fields), block /
  unblock one card or a selection (1 to 500, kept across the pages, cleared by a filter), each confirmed with the
  count; the cards already in that status left as they are (said). An expired convention: "Générer" and "Ajouter"
  off with one sentence, the rest possible. The consult right: the tab read only, no checkbox nor action. After a
  change: the list and the figures read again, the page reads the convention again (the banner, the tab's count,
  the next number, the locked card settings); the list of conventions reads its counts at each visit.
- **Import and export (F4).** On the Cartes tab, with the write right. "Importer des cartes" opens a panel on the
  page (`ConventionCardsImport.vue`): the limits said (5,000 lines, 2 MB, .xlsx), the template in the screen's
  language (`GET …/cards/template?lang=`: French on an Arabic screen, the server makes French or English headers
  only, said beside the link), the file checked before it is sent (extension, size, empty) and its state while it is
  sent; then on the page: lines read, cards added, lines refused, and the refused lines (line, number read, the reason
  in words with what to correct, `admin.conventions.import.reasons`) scrolled in their frame, to copy (tabs) or
  download (a ";" .csv with a BOM, for Excel). A file refused whole (`CONVENTION_IMPORT_*`) says it in one sentence;
  an expired convention has no import (the tab's sentence). "Exporter les cartes" (a small window): active (default)
  or all, "only the cards never exported" on by default with the sentence that they then count as exported; the file
  saved only with a card (`X-Cards-Count`, its name from `Content-Disposition`), "nothing to export" otherwise; the
  figures and the list read again. The file requests read a refusal from the blob (`libs/conventions.js`).
- **The Journal (F4).** `admin.eventLog.codes.CONVENTION_*` (the 12 codes), `subjects.CONVENTION` /
  `CONVENTION_CARD`, `values.ACTIVE` / `SUSPENDED` / `BLOCKED`, fr / en / ar; the Journal's filters list them from
  the server's catalogue as every module's. The holder's phone is never in an event (the back end, decision 15).
- **Checks.** `tools/store-menu-check.mjs` (the page only with `conventionShown` and its right, after Promotions, the
  search bar; F2 the new routes guarded, in no menu), `tools/headoffice-menu-check.mjs` (the twins, their keys the
  API's, their guard, the menu's rule, its place; `/new` before `/:id`), `tools/admin-labels-check.mjs`,
  `tools/conventions-check.mjs` (F2: the form's checks, what is sent, the unsaved question, the example, the field of a
  refusal, the tabs, the routes, the counts; the labels in fr / en / ar and every refusal code of the convention).

## Promotions reserved to a convention (step 2, part B1)

The rules are in `docs/modules/promotion.md`, "Réservée à"; what touches this module:

- `PromotionConventionRule` (`core.convention.service`, a bean on every installation, the switch read at each call):
  the save rules of a promotion's `conventionId`, the codes shown, the form's choices. It is not one of the five beans
  above: the promotion API calls it whether the module is on or off (off: the stored value kept).
- Its refusals come from `ConventionException`, answered by the promotion API (`POST /promotion`, `PUT /promotion/{id}`)
  and by the head office's create with stores: 400 `CONVENTION_PROMOTION_UNKNOWN` (`id`), `CONVENTION_PROMOTION_KIND`
  (`kind`: `FREE_QUANTITY`, `CROSS_PRODUCT`); `CONVENTION_PROMOTION_HEAD_OFFICE` until step 6, part D4 (no longer
  answered: a head office saves a reserved promotion with the same rules).
- `GET /promotion/convention-choices?promotionId=`: the promotion API's rights, not this module's (a promotion editor
  without `read:admin-conventions` still chooses); 404 while the module is off.
- A suspended, upcoming or expired convention keeps its promotions and may be chosen for the promotion it already
  has; the choice list offers only the conventions in force or to come.
- `ConventionRepository` gains `countPromotions`, `findChoosable` and `findCodes`.

### The engine (step 2, part B2)

The till's price calls take the ticket's convention card (`conventionCardNumber`); the two runs, the kept lines, the
merge and the answers: `docs/modules/promotion.md`, "The engine: two runs". What touches this module:

- `ConventionResolver` (store, `store.service`): a card number → the convention, or a refusal: `CARD_UNKNOWN`,
  `CARD_BLOCKED`, `CONVENTION_SUSPENDED`, `CONVENTION_NOT_STARTED`, `CONVENTION_EXPIRED` (the state of today, as the
  list). The module off: nothing, no query. A blocked card or a convention not in force gives the public prices only.
- `ConventionCardRepository.findWithConventionByCardNumber`: the card and its convention in one query.
- The answers carry `convention {cardNumber, id, code, name}` or `conventionRefusal {code, cardNumber, conventionCode,
  conventionName, startDate | endDate}`; the till shows them from step 3 (it sends no card yet).
- The engine never reads a convention's limits (uses per day / month, amount per month) yet: the sale check (B3) and
  later steps.

### The sale check (step 2, part B3)

`ConventionSaleCheck` (store) runs at every save of a ticket, right after the till rights (`TillRightsGuard.checkSale`)
and before anything is written: the sale, the held ticket saved and updated, its payment
(`SalesHeaderService.processCompleteSale`, `savePendingSale`, `updatePendingSale`, `completePendingSale`), and the split
payment (`splitAndPay`: the lines paid against the held ticket's stored card, at the split). The date is the server's at
the save. The card comes from the request (`ProcessSaleRequestDTO.conventionCardNumber`), as the lines do: a held ticket
paid or saved again sends it again (it is stored on the held ticket for the till to put back, step 3).

| Case | Refusal (409, `{error, code, params}`; nothing written) |
|---|---|
| A line or the ticket discount carries a promotion reserved to a convention, no card on the ticket | `CONVENTION_SALE_CARD_REQUIRED` (`conventionCode`) |
| The card is no card | `CONVENTION_SALE_CARD_UNKNOWN` (`cardNumber`) |
| The card is blocked | `CONVENTION_SALE_CARD_BLOCKED` (`cardNumber`, `conventionCode`) |
| The card's convention is suspended, not started or ended at the save (a ticket held while in force, paid after: the cashier prices it again) | `CONVENTION_SALE_NOT_IN_FORCE` (`cardNumber`, `conventionCode`, `state` SUSPENDED / UPCOMING / EXPIRED, `startDate` or `endDate`) |
| A reserved promotion of another convention than the card's (also two conventions on one ticket) | `CONVENTION_SALE_WRONG_CONVENTION` (`conventionCode`, `cardConventionCode`) |
| A payment line's method not in the card's convention's accepted list (ZEN, "Accepted payment methods"; 409, `ConventionPaymentMethodCheck`) | `CONVENTION_SALE_PAYMENT_METHOD` (`conventionCode`, `conventionName`, `paymentMethodCode`, `paymentMethodName`) |

- A card on the ticket must be valid even when nothing on it is reserved (the cashier removes it otherwise).
- The card is read by `ConventionResolver.lookupCard` (trimmed, upper-cased), the price calls' own reading: they never
  disagree. With the module off a card sent is ignored (not checked, not stored, no query); a reserved promotion is
  then refused (`CONVENTION_SALE_CARD_REQUIRED`), so a promotion reserved before the module was turned off is never
  used without a card.
- **Stored** (columns of `db/3.6.0/update.sql`, nullable, no default, no backfill, no foreign key, no index: no query
  reads them yet): `sales_header.convention_id` and `convention_card_id` (the card's), `sales_line.convention_id` (its
  promotion's, written by the server from the promotion the save has loaded). The split payment copies the card and
  each line's convention. The copy of the sales to the head office and the ERP export are unchanged (they name their
  fields).
- **Cost**: a ticket without a card and without a promotion returns at once, before any database call. Otherwise the
  promotions are the save's own reads (`findById`: loaded already by the till rights guard in the same transaction,
  and read by the save right after), each distinct convention is checked once, and the card costs one indexed query
  with its convention; a convention's code is read only to word a refusal.
- **The till**: it sends no card yet (step 3); the sentences are `serverErrors.CONVENTION_SALE_*` in fr / en / ar.
- **One formula**: `SalesHeaderService.applyDecimalLineAmounts` uses `LineDiscounts.money`, the engine's
  (`SaleSaveGoldenTest`, recorded before the change: a sale without a card is stored exactly as before).
- The limits (uses per day and month, amount per month) are not checked yet: step 3, part 2 (L1 stores and counts what
  they read, "The limits" below; L2 and L3 apply them).

### The front (step 2, part F1)

- **The promotion form** (`views/admin/PromotionsManagement.vue`, its rules in `libs/promotion-convention.js`):
  "Réservée à" just under the kind picker, at the top of the form: "Tout le monde" (default) or "Une convention" and a
  select from `GET /promotion/convention-choices?promotionId=` (the edited promotion's id, so that its convention is
  listed whatever its state). Each choice reads "CODE — Name", and "(À venir)", "(Suspendue)", "(Expirée)" when not in
  force, with a warning under the field: the promotion gives nothing while the convention is not in force. A `NO_CARD`
  convention is listed like the others.
- **Shown only** with `conventionShown` (the module on, the conventions made here) and not at a head office
  (`conventionFieldShown`). Hidden or shown, the form sends back the convention it loaded (`conventionIdToSend`):
  `PUT /promotion/{id}` takes the whole promotion, and a field left out would make a reserved promotion public. The
  list's pause button sends the whole row back (the field with it).
- **Kinds**: "Achetez X obtenez Y gratuit" (`FREE_QUANTITY`) and a benefit on another product ("buy A, get B") cannot
  be reserved: "Une convention" is not offered for them, with one line saying why. A reserved promotion switched to
  such a kind says it in red, at the top and beside the benefit fields, and the save stays off until "Tout le monde" or
  another benefit is chosen. "Une convention" without one chosen also keeps the save off. Once the promotion is used in
  a sale, the field is locked like the form's other locked fields.
- **The list**: a badge with the convention's code on a reserved promotion (its title "Réservée à …") and a filter
  "Réservation: Toutes / Publiques / Réservées" beside the status filter (`GET /promotion/paginated?convention=public |
  reserved`). Nothing of it while the module is off (nor the filter's parameter sent).
- **The convention's page, tab "Promotions"** (`ConventionPromotionsTab.vue`, `?tab=promotions`, after Cartes; every
  saved convention, `NO_CARD` too; not at a head office: `TABS`): the Cartes tab's look. The figures (promotions,
  active, inactive: a click filters), the search, the list (code, name, type, benefit, validity, active), its pages,
  from `GET /promotion/paginated?convention=<id>`. A row opens its promotion's form on the Promotions page
  (`/admin/promotions?promotion=<id>&convention=<id>`); "Nouvelle promotion" opens a new one already reserved to the
  convention (`?promotion=new`), offered only for a convention in force or to come (the form's choices). Once the form
  is closed, saved or not, the page goes back to the convention's Promotions tab. A convention not in force says that
  its promotions give nothing until it is.
- **Refusals**: `serverErrors.CONVENTION_PROMOTION_UNKNOWN`, `_KIND`, `_HEAD_OFFICE`, `CONVENTION_HAS_PROMOTIONS` (the
  convention's delete: its banner shows the sentence), `CONVENTION_PROMOTION_FILTER`, in fr / en / ar. A coded refusal
  of the promotion form shows its sentence (`data.error`), no longer the raw answer.
- **The read call**: `GET /promotion/paginated` gains `convention=public|reserved|<convention id>`
  (`PromotionService.byConvention`, `PromotionConventionFilterTest`). It is read only and ignored while the module is
  off; another value answers 400 `CONVENTION_PROMOTION_FILTER` (`value`).
- **Checks**: `tools/conventions-check.mjs`, step 2 (when the field shows, the kinds against `PromotionConventionRule`,
  what is sent and what stops the save, the choices' text, the filter, the form's address from a convention's page, the
  tab's kind and value, the page's payload read from its source, the labels in fr / en / ar).

## The till (step 3)

The decisions and the parts (C1-C7, L1-L5): `docs/roadmap/conventions.md`, "Step 3 — the till".

### The card check and the held tickets (part C1, back end)

- **`GET /conventions/till-card?number=`** (`ConventionTillAPI`, store, `Installation.CONVENTION`: off, no bean, 404;
  any logged-in user, no right). The card read as the price calls and the sale check read it
  (`ConventionResolver.resolveCard`: trimmed, upper-cased, one query on `uk_convention_card_number`, the server's
  date), so the till's window never accepts a card the save would refuse that day. Nothing written, no event.
  - Accepted: 200 `{accepted: true, cardId, cardNumber, maskedNumber, conventionId, conventionCode, conventionName}`.
    `maskedNumber` (`ConventionNumbers.masked`): three bullets and the last 4 characters, `MIN-SANTE-00001` gives
    `•••0001` (half of a number shorter than 8).
  - Refused: a 200 answer, not an error: `{accepted: false, code, error, params}`, the codes of the price answers'
    `conventionRefusal`: `CARD_UNKNOWN` (`cardNumber`), `CARD_BLOCKED`, `CONVENTION_SUSPENDED` (`cardNumber`,
    `conventionCode`, `conventionName`), `CONVENTION_NOT_STARTED` (+ `startDate`), `CONVENTION_EXPIRED` (+ `endDate`).
    `error` is the English sentence; the till shows its own by the code (part C2).
  - No number (missing, blank): 400 `CONVENTION_CARD_NUMBER_REQUIRED`, no query.
  - Beside `ConventionAPI`'s `/conventions/{id}` (a store has both): the literal path wins.
- **The held tickets** (`GET /sales-header/pending-sales`, and `GET /sales-header/table-tickets`, the table tickets
  recalled the same way) gain, on a ticket held with a card (`sales_header.convention_card_id`),
  `conventionCardNumber`, `conventionCode`, `conventionName`, for the till to put the card back on recall (it checks
  the card again through `till-card`, part C4). `ConventionResolver.heldCards`: one query for the whole list
  (`ConventionCardRepository.findWithConventionByIdIn`, the primary key, the convention fetched with it); none when no
  listed ticket has a card, or with the module off (the card ignored, as by the price calls). The other fields are
  unchanged.
- **The loyalty cards' range** (`LYL-...`): refused for a convention's prefix, a card by hand and an imported line
  (above). A guard at the enrolment was weighed and left out: nobody types a loyalty number, so a refusal there would
  block the enrolment at that number for good.

### The till's card door (part C2, front)

`ZSRetail-Front`: `src/libs/convention-card.js` (pure rules, `tools/conventions-check.mjs`), `src/views/pos/ItemSelection.vue`,
the pos store's `conventionCard`. No pricing yet (C3): the card is shown and kept, never sent.

- **One button** on the items screen (`cardDoor`): loyalty alone, "Fidélité" exactly as before; the conventions alone,
  "Convention"; both, "Carte client"; neither, none. "The conventions" = `appConfig/conventionShown` (the module on and
  the store owning its promotions: a store whose promotions are the head office's has no reserved promotion until step
  6, a card would give nothing there).
- **The window** (the loyalty window, `#loyalty-modal`):
  - the conventions alone: one card field; Enter (a scanner sends it) or "Valider" asks `GET /conventions/till-card`.
    Accepted: the card kept, the window closes, a toast. Refused: the window stays open with the sentence of the code
    (`pos.convention.refusals.<code>`, fr / en / ar), the ticket unchanged. The call failing: `pos.convention.checkFailed`;
  - both: today's loyalty window and its one field (typing = the loyalty search as before; the create form stays).
    Enter = the convention card first; `CARD_UNKNOWN` goes on to the loyalty search at once; another refusal shows its
    sentence under the field;
  - loyalty alone: untouched (Enter does nothing, as before).
  - The ticket's card shown at the top of the window with its "x".
- **A loyalty member and a card on one ticket**: setting one never removes the other.
- **The pos store** (`src/store/pos/index.js`): `conventionCard` `{cardId, cardNumber, maskedNumber, conventionId,
  conventionCode, conventionName}` beside `appliedCodes`, cleared by `CLEAR_APPLIED_CODES` (a sale, a held ticket saved
  from Payment, the cart emptied, a split paid); `setConventionCard`, `clearConventionCard`. Also cleared when a held
  ticket is taken back (`retrievePendingTicket`) and when a table is opened (`TableSelection.vue`): never another
  ticket's card (C4 puts the held ticket's own back).
- **The badge row** (`.cart-card-row`, under `.cart-summary-header`), only with the conventions on and a loyalty member
  or a card: the loyalty pill (moved from the header there; without the conventions it stays in the header as
  before) and the card's pill: the convention's name cut by an ellipsis, the masked number, the "x" outside the
  ellipsis (`flex-shrink: 0`), the full name and number in its tooltip. Each pill at most 60 % of the row. The "x"
  removes the card from the store (C3 prices again).

### The card in the prices and the saves (part C3, front)

- **Every price call carries `conventionCardNumber`** (left out of the JSON without a card: a ticket without a card is
  asked exactly as before, `cardNumberToSend`): the items screen's `callPriceCalculate` (a scan, a tile, a quantity, the
  bulk popup), its cart pass (`refreshCartPromotion`, and the one before the payment page), the promo code
  (`GET /price-calculate/promo-code/{code}?conventionCardNumber=`: a code reserved to a convention is refused without
  its card, `pos.itemSelection.promoCode.reason.RESERVED_TO_CONVENTION` names it), `libs/free-pieces.js`
  (`repriceFreePieces`, a held ticket back in the cart; the held tickets' list runs one cart pass per ticket with its own
  card, given by C1), and the payment page's own calls (`refreshCartPromotion`, the promo code). `SplitBillModal` sends
  none: its price call only looks for free pieces, the split itself pays with the held ticket's stored card.
- **The saves carry it**: `process-sale`, `complete-pending`, `save-pending`, `update-pending` (Payment) and the table
  ticket saved on the way back to the tables (`update-pending`, `save-pending` on the items screen). The server checks
  it (`ConventionSaleCheck`).
- **Set or removed: every line priced again** (`recalculateCartWithNewCustomer(customerId, { keepManual: true })`,
  then the cart pass): a line with a manual discount keeps it (as the cart pass does); the customer change itself is
  unchanged. The convention's lines show the promotion's marker as any promotion.
- **The payment page**: the card's pill in the ticket row (name, masked number), its "x" while no payment is typed
  (`filledPaymentCards` empty: a blank payment card does not count), hidden after; the "x" there prices every line
  again (a manual discount and a cross-product's line left alone), the total, then the cart pass.
- **A price answer refusing the card** (`conventionRefusal`: blocked, or its convention suspended, not started, ended
  since it was set; the answer is priced without it), on either screen: the card dropped, one toast "Carte de
  convention retirée" with the refusal's sentence, every line priced again. Never an error; said once (the card is gone
  for the next answers; an answer about another card is ignored: `droppedCardRefusal`).
- **The window**: the field takes the focus on the window's `shown` (on `show` the first characters of a scan were
  lost); the "no member found" text is hidden while a card refusal is said; the "Carte client" placeholder shortened
  ("Carte, nom ou téléphone").
- **A scanner at the window's opening** (fix of 2026-11-29): the scan field keeps the focus until the window is shown
  (3.1.1, `onTillMouseDown`), and a scanner sends the whole card and its Enter in those 150-300 ms: the keys went to the
  scan field ("Code-barres introuvable", an empty window). From the click on the button (`openLoyaltyModal`) until
  `shown`, `onCardWindowKey` (document, keydown and keyup, capture) holds the characters, Backspace and Enter and keeps
  them from every other listener; on `shown` the text goes to the window's field and a held Enter runs there (the
  conventions alone: the card checked; both: the card first, then the loyalty search; loyalty alone: the search, as
  typed). Escape, Tab, arrows and shortcuts pass. Every door (the loyalty window had the same hole).
- **Tables**: opening a table (`TableSelection.vue`) clears the promo codes and the card before its lines are priced:
  neither follows the cashier from one table to the next (before 3.6.0 the codes did). A code applied to a table is
  not kept with its ticket (as before): the cashier types it again.
- Checked on store B (2026-11-29): B2-PEINT-01 and -02 public (5 % on 01, public ticket 5 %, 76.309 TND); with
  MIN-SANTE-00001 both lines at CONV-MS-PEINT's 10 % and the ticket at 8 % (68.972); the "x" back to 76.309; paid:
  STORE-B261129001 COMPLETED, `convention_id` 1, `convention_card_id` 2, both lines `convention_id` 1, promotion 4; the
  payment page's "x" hidden once the amount was typed; the card blocked meanwhile (admin API), a quantity raised: the
  card dropped, one toast, public prices, no console error (the card unblocked after).

### The held and table tickets' card (part C4)

- **Saved with the card** since C3 (`save-pending`, `update-pending`, the table saved on the way back to the grid).
- **Taken back** (a held ticket, `retrievePendingTicket`; a table reopened, `TableSelection.loadOccupiedTable`): the
  card of the `pending-sales` / `table-tickets` answer (C1) put back and checked again through `GET
  /conventions/till-card` (`recheckHeldCard`, `libs/convention-card.js`): still valid, the card as the server answers
  it and the prices as saved (the cart pass gives the ticket discount back); no longer valid (blocked, suspended, not
  in force), the card left off, one message "Carte de convention retirée" with the reason, every line priced again
  without it (a manual discount kept); never an error, the ticket is not lost. The check failing (network): the card
  back unchecked, the next price answer or the save judges it (C3). Lines priced by a reserved promotion and no card
  back (the conventions off since): priced again too. A table reopened from the grid hands the message and the
  price over to the items screen (`pos/conventionNotice`, read once at its mount).
- **The list of held tickets** shows the convention of a ticket held with a card (a green badge, its card in the
  tooltip).
- **The split lock**: `table-tickets` gives `splitPartsPaid` on a table ticket with a card (the parts already paid
  apart: COMPLETED tickets of its session noted "Split from <its number>", `SalesHeaderService.splitPartsPaid`, one
  count per such ticket, none for a ticket without a card). Above 0 the card is locked (`pos/conventionCardLocked`):
  no "x" on the items screen, in the window, nor on Payment, and the window refuses another card
  (`pos.convention.locked`). Cleared with the card.
- **A reserved promo code with the conventions off** (finding 3 of the regression pass): its own sentence,
  `RESERVED_TO_CONVENTION_OFF`, never "add a card".
- Checked on store B (2026-11-29, tables on): held with MIN-SANTE-00001 (STORE-B261129010, 68.972, card 2), the list
  showing "Personnel de santé publique", taken back: the card checked (`till-card`), the same prices, paid with the
  card; held with the card, MIN-SANTE suspended, taken back: the card left off, one message ("… est suspendue …"),
  76.309, the ticket kept and paid without the card (MIN-SANTE active again after); table 3 with the card left and
  reopened: the card back, 68.972, paid with it; table 4 with the card, the grey paint paid apart (21.420, "Split from
  STORE-B261129013"), reopened: locked, no "x" on the items screen, in the window or on Payment, MIN-SANTE-00002
  refused (`pos.convention.locked`), the rest paid with the card; a held ticket and table 5 without a card: no
  `till-card` call, no card field, 76.309 each, as before.

### The convention on the ticket and in the history (part C5)

- **The answers** a receipt or the history print from carry, for a ticket sold with a card, `conventionName` and
  `conventionCardMasked` (`ConventionNumbers.masked`, never the whole number): `process-sale`, `complete-pending`,
  `split-and-pay` (the part's receipt) and `GET /sales-header/{id}/details` (the history's detail and its reprint).
  `SalesHeaderAPI.putConvention` reads the card and its convention once (`ConventionResolver.ticketCard`, whatever
  the switch: a ticket keeps the convention it was sold with); a ticket without a card: no field, no query.
- **The printed ticket**: the sale template's element `INFO.CONVENTION` (back `TicketBlocks`, label "Convention" in
  `TicketBlockLabels`; front `SALE_SECTIONS`), on by default, after "Code client"; `sale-ticket.js` `info()` prints
  "Convention : <name> •••0001" when the sale has a convention and the element is on. A template saved before it
  has no such element: its default (on) applies. An admin switches it off on the templates page (where the store
  manages its templates; a store whose templates are the head office's: on the head office). The element's name in
  the page: fr "Convention", en "Convention", ar "الاتفاقية". **The ticket itself prints in French** (every label of
  the receipt is French, whatever the screen's language): "Convention :" as "Caissier :" and "Code client :".
- **The history** (`TicketsHistory.vue`): the detail shows "Convention : <name> (•••0001)" after the loyalty
  member (`admin.ticketsHistory.modal.convention`, fr / en / ar).
- Tests: `TicketConventionTest` (store: the detail's fields, never the whole number, nothing and no query without
  a card, the module off since the sale, the catalogue's element on by default after the customer code);
  `tools/ticket-render-check.mjs` (the 13 sale fixtures still the same; the line on by default, off on request, on
  for a template saved before C5, none without a convention).
- Checked on store B (2026-11-29): a sale with MIN-SANTE-00001 (STORE-B261129032) printed "Convention : Personnel de
  santé publique •••0001" after "Code client", its answer without the whole number; the history's detail and its
  duplicate the same; a sale without a card (STORE-B261129033): no line, no field; in Arabic the detail reads
  "الاتفاقية: …" and the templates page lists "الاتفاقية" after "رمز العميل", the receipt stays French. Not
  checked live: the element switched off (store B's templates are the head office's, read-only there; the render
  check covers it).

### The card's events in the event log (part C6)

- Three till events, all Notable, subject the cart (`EventCode`, `FROM_TILL`): `CONVENTION_CARD_SET` (a card accepted in
  the window; replacing another card, one event naming the previous one), `CONVENTION_CARD_REMOVED` (the "x" of the
  badge, of the window's card row, of the payment page's pill), `CONVENTION_CARD_REFUSED` (a number that is a card,
  refused: `CARD_BLOCKED`, `CONVENTION_SUSPENDED`, `CONVENTION_NOT_STARTED`, `CONVENTION_EXPIRED`, the code in the
  event). An unknown number, a held ticket taken back, the card dropped by a price answer or a recall check, the cart
  emptied or sold: no event. Names in the events page: fr / en / ar (`admin.eventLog.codes`).
- Only the convention's code and the card partly hidden; `TillEventBatch` masks any whole card number in them on the
  server. The till-card refusal's line in `backend.log` is masked too. Details: `docs/modules/event-log.md`, "The
  convention card's events".
- Checked on store B (2026-11-29): MIN-SANTE-00001 set (one SET), its "x" (one REMOVED), set again (one SET), the same
  card again (nothing), CLT-00001 over it (one SET, "à la place de la carte MIN-SANTE •••0001", no REMOVED),
  MIN-SANTE-00003 (one REFUSED, `CARD_BLOCKED`), an unknown number (nothing); the ticket held and taken back with its
  card (only `PENDING_SAVED` / `PENDING_TAKEN_BACK`), the payment page's pill "x" (one REMOVED); a sale without a
  card, a sale with one and a cart emptied with one (no card line, no REMOVED); no whole number in any row; the events
  page in French and Arabic (the three names, the action filter, the masked details).
- C6b (2026-11-29): a refused sale (`ConventionSaleCheck`: `CONVENTION_SALE_CARD_UNKNOWN`, `_CARD_BLOCKED`,
  `_NOT_IN_FORCE`) and a card refused in the window (`GET /conventions/till-card`) name the card partly hidden, in the
  `error` sentence and in `params.cardNumber`: never the whole number in these answers nor in `backend.log`
  (`SalesHeaderAPI`'s WARN prints the message). The till words them from the code, "La carte •••0003 …".
  Kept whole, on purpose: the accepted till-card answer's `cardNumber` and a held ticket's `conventionCardNumber` (the
  till sends the number again with its price and save calls), the price answers' `conventionRefusal.cardNumber` (the
  number the till itself sent, compared to tell its own card's refusal), and the admin pages (cards list, export).
- Left as it is (Zein, 2026-11-29; `roadmap/open-points.md`): `GET /conventions/till-card?number=…` carries the number
  in its address, which a Tomcat access log (`AccessLogValve`, on by default in `server.xml`) writes whole; move to
  POST if a customer asks.

### The screen pass of step 3 (C6c, front only)

- **A refused call's sentence, never its object** (`src/libs/error-text.js`, `errorText(err, fallback)`): a coded
  refusal's `error` (already in the screen's language), Spring's own answer's `message`, a text answer, else the page's
  fallback. Used by the till's toasts that passed `error.response.data` as it was: the sale and the held ticket on the
  payment page, the voucher check, a held ticket deleted, the session closed, the split, a table moved
  (`tools/error-text-check.mjs`). A refused sale now reads "La carte •••0003 de la convention MIN-SANTE est bloquée.
  Retirez-la du ticket." (was `Erreur { "error": …, "code": …, "params": … }`).
- **A ticket discount lives on the payment page only** (Zein, 2026-11-29, "drop it on Retour"): the payment page set
  its summary anew when opened, so a ticket discount given there was lost after Retour and back, while the items screen
  still showed its "Remise" row (and a held ticket taken back showed its own, lost the same way). Now the items screen
  takes off any ticket discount it finds (`ItemSelection.dropTicketDiscount`, one `CART_DISCOUNT` "→ aucune"), so its
  "Total" is the amount to pay, the payment page's "À payer" when it opens; "Panier vidé" and the kept cart amount read
  that Total (C6b). `tools/till-cart-check.mjs`.
- Checked on store B (2026-11-29, entered from the admin's POS button): a refused sale's toast (the sentence only); a
  10 % ticket discount (À payer 134,820), Retour (no Remise row, Total 149,800, `CART_DISCOUNT` "→ aucune"), Paiement
  again (À payer 149,800); B2-PUB-TICKET5 paused for it and switched back on (`PROMOTION_SAVED` both ways); a cart with
  no card and no promotion emptied: 149,800. The refusals in the Journal's data (`GET /event-log`): CLINIQUE-TEST
  suspended for it then reactivated (`CONVENTION_SUSPENDED` / `CONVENTION_REACTIVATED`), `CONVENTION_SUSPENDED`,
  `CONVENTION_EXPIRED` (POSTE), `CONVENTION_NOT_STARTED` (ESSAI-AVENIR), each with the masked card. A split part of
  table 3 with MIN-SANTE-00001 (store B started with `pos.table-management.enabled=true` for it, then again without):
  its receipt prints "Convention : Personnel de santé publique •••0001", the rest's too.
- Not checked: the till at 1024 px (the Chrome window could not be resized); the Journal page itself (leaving the POS
  mode asks the admin password, not typed: its data read through its API).
- Seen, left as they are: the split part's receipt has no date value, cashier, "Remise totale", total VAT or payments
  (the rest's receipt has them), and two receipt windows opened for one part.

### The split's ticket discount (S1)

A bug found in the step 3 regression pass (a part paid apart got no ticket discount, the rest got it again). Rule
chosen by Zein on 2026-11-29: the **marginal share**.

- `SplitTicketDiscount.of(table, its lines, the part's line ids)`: the cart pass on the whole table before the part
  leaves (D before) and on what stays (D after), each with the table's customer and its stored card (the card number
  from `ConventionResolver.lookupCardById` when the module is on), each taken **as the till charges it**: lines -
  round(lines - offer), not the offer rounded alone (they differ by a millime on a half millime: store B, 415.310 at
  5 %, the rest paid 394.545, a discount of 20.765, not 20.766); the part's share =
  D before - D after (0 or more). The rest is priced by the cart pass when it is paid, as before, and gets D after: the
  parts and the rest add up exactly to the table paid at once, for a percentage (the share is the offer's percentage
  of the part), a fixed amount (a part that leaves the rest above the minimum gets 0, the rest keeps the amount; the
  part that brings it below takes what the rest loses), a minimum amount, a convention's offer; never given twice,
  never lost.
- **Stored as a sale**: `discountAmount` the share, `discountSource` PROMOTION, the table offer's promotion,
  `discountPercentage` the offer's when the share is exactly that percentage of the part's lines (else null: a return
  uses the ratio paid / lines), `totalAmount` lines - share, HT and VAT from what is paid (I-48,
  `applyTicketReductionToTotals`). A reserved offer: `ConventionSaleCheck.checkSplit(original, lines, its convention)`
  judges it as a sale's ticket discount (no card: `CONVENTION_SALE_CARD_REQUIRED`), the part keeps the convention and
  the card.
- **The window** (`SplitBillModal.vue`) asks `POST /sales-header/split-preview/{id}` {selectedLineIds} at each
  selection (0.2 s pause) and shows the lines, "Remise du ticket" and what the part pays; it is confirmed only on a
  fresh answer and sends that total. `split-and-pay` computes the same and refuses (409, nothing written) a part with a
  share whose total is not the one sent (the offer changed meanwhile).
- **A table without a ticket discount**: no share, the part stored exactly as before (its totals as sent, no
  discount, no source): `SplitBillStockTest` and `SaleSaveGoldenTest` unchanged.
- Tests: `SplitTicketDiscountTest` (store, the real split save over `SaleFixture`, a scripted cart pass): a
  percentage, three parts with awkward amounts (no millime lost), no ticket discount, a fixed amount with a minimum in
  both orders, a manual line, a reserved offer with and without the card, a total changed, the preview = the save.
  Broken on purpose (the share proportional; the reserved offer not checked): `fixedWithMinimum` and
  `reservedTicketDiscount` fail.
- Checked on store B (2026-11-29, tables on, B2-PUB-TICKET5 5 %, MIN-SANTE 8 %):
  - table 1, the two paints, the grey one apart: the window "Articles 23.800, Remise du ticket -1.190, À payer
    22.610"; the part stored 1.190, 5 %, PROMOTION, promotion 16, HT 19.000 + VAT 3.610; the rest 53.699; 76.309 =
    the table at once;
  - table 2 with MIN-SANTE-00001: the part 21.420 - 1.714 = 19.706 (promotion 17, convention 1, card 2), the rest
    49.266 (card 2): 68.972;
  - table 3, B2-PUB-TICKET5 inactive for the test: no discount row, the part 23.800 with the HT and VAT sent (20.000 +
    3.800), no source, as before; the promotion active again after;
  - table 5, three parts (the paints and item 3801701010001): 22.610 + 53.698 + 394.545 = 470.853 = the table at once
    (the first build, rounding the offer alone, gave 470.854 on table 4: fixed, `halfMillimeTie`);
  - table 6, a manual 8 % on the grey paint: the part 21.896 - 1.095 = 20.801, the line kept MANUAL 8 %; the rest
    53.699; 74.500 = at once;
  - returns of two parts as vouchers: 22.610 (percentage 5 stored) and 53.698 (no percentage stored, the ratio
    paid): the price paid each time.
- **Open (finding 2, 2026-11-29)**: a split pays its lines at their line totals (`SplitBillModal.selectedTotal`) and
  `splitAndPay` stores the part, and what is left, with `discountAmount` 0: a ticket discount (the cart's offer, a
  convention's included) is not given to the part paid apart; the rest gets it again from the cart pass when paid on
  Payment. A bug, decided 2026-11-29 (proportional share, stored like a sale, one use per split table): its own part
  after C4, `docs/roadmap/conventions.md` and `open-points.md`. C4 does not change the split pricing.

## The limits (step 3, part 2)

The decisions: `docs/roadmap/conventions.md`, decision 12 as decided again on 2026-11-29, and "Step 3", decision 8.
L1 stores and counts; L2 applies the limits to the price calls; L3 recounts at the save under the card's lock; L4a
(the till's logic) and L4b (what the cashier sees) in the front; L5 (the returns, tests, three front fixes) below.

### The limits: what a ticket counts (L1)

`ConventionUsage` (store, `store.service`, a plain bean on every store: it does nothing without a card).

- **Written at the completing saves** (`processCompleteSale`, `completePendingSale`, `splitAndPay`), once the lines are
  saved and before the header's last save, for a ticket with a card (`convention_card_id`, set by the sale check:
  never with the module off), **limits or not** (a limit set in the middle of a month counts that month right; the
  Relevé tab will read the same figures). A held ticket (`savePendingSale`, `updatePendingSale`) writes nothing; a held
  ticket's lines are made again when it is paid.
  - **A benefit**: a line priced by a promotion reserved to the card's convention (`sales_line.convention_id`), or a
    ticket discount whose promotion is reserved (`discountSource` PROMOTION, the header's promotion reserved, a
    discount above 0: the sale check has matched its convention with the card). With a reserved ticket discount every
    goods line counts, its own price public or not.
  - **`sales_line.convention_amount`** (float, TTC): a counted line's TTC times the ticket's factor, rounded to the
    millime. The factor: `1 - discountPercentage / 100` when the header has a percentage (the returns' own rule), else
    `(goods - discountAmount) / goods` (goods: the ticket's lines TTC, the fiscal stamp left out), else 1. The loyalty
    points (`loyaltyDeductionAmount`), the return vouchers and the meal tickets are payments: they do not change it. The
    fiscal stamp and a line of 0 (a free line) never count; any other line of a ticket with a card: null. (L2's cap
    will keep its share g of it.)
  - **`sales_header.convention_use`** (bit): **true** on a ticket with a benefit; **false** on a benefit that is not a
    use (a later part of the same split table, and what is left of the table once a part holds it: the parts of one
    table count as one use, S1 decision 4; or a use given back by a full return); **null** without a benefit (no card,
    or a card with public lines only) and on every held ticket. The split table is told by its note: a part's
    `notes` "Split from <the table's number>", the table's own ticket by its `tableNumber`; one query
    (`existsByCashierSessionAndNotesAndConventionUse`) only for such a ticket with a benefit.
- **`ConventionUsage.of(cardId, now)`** (read only): `usesToday`, `usesThisMonth`, `amountThisMonth` (TTC, rounded to the
  millime). Only the card's sold tickets (`COMPLETED`, `REFUNDED`: never a held or cancelled one), by `completedDate`
  in now's calendar day and calendar month (the server's clock: a ticket parked at 23:50 and paid at 00:10 is a use of
  the new day). The uses: the tickets whose `convention_use` is true. The amount: their lines' `convention_amount`
  (the false ones' too: a later part of a split table pays its lines), less what the returns took back of each line
  (its share by quantity), **whatever the return's date**: a return gives its share back to the month of the original
  sale.
  - Two queries at most (one for a card without a ticket this month): `SalesHeaderRepository.conventionTickets` (id,
    use, date of the card's month tickets with a benefit, a seek on the filtered index alone), then
    `SalesLineRepository.conventionLines` by those ids (`sales_header_id IN (...)` on `ix_sales_line_sales_header`,
    1,000 ids a query at most), the returned quantity a subquery on `ix_return_line_original_sales_line`. Not one join:
    joined, SQL Server scanned `sales_line` on store B (1.5 to 2.7 ms there, growing with the whole table).
- **Option B, the use given back** (Zein, 2026-11-29; replaces decision 12's "never"): `ReturnHeaderService.processReturn`,
  once the return lines are saved, for an original ticket with a benefit (`convention_use` not null; any other ticket:
  nothing more runs, no query), calls `ConventionUsage.returned`: when every line with a convention amount is returned
  in full (this return included), `convention_use` becomes false (one UPDATE). A partial return gives nothing back (its
  amount comes back through the count). A split table's use comes back only when all its tickets with a benefit (the
  parts and what was left) are returned in full, whichever is returned last; the ticket holding it is then set to false.
- **The indexes** (`db/3.6.0/update.sql`): `ix_sales_header_convention_card` (`convention_card_id`, `completed_date`)
  INCLUDE (`status`, `convention_use`) WHERE `convention_card_id IS NOT NULL`: only the tickets with a card are in it,
  a ticket without one costs nothing more to write. It is the script's own (an entity cannot declare a filter;
  Hibernate never drops it). A filtered index needs `QUOTED_IDENTIFIER` ON for every write of `sales_header`: JDBC and
  SSMS have it, sqlcmd needs `-I` (CHANGELOG, "Before deployment"). `ix_return_line_original_sales_line` is declared on
  `ReturnLine` (Hibernate's form in the script, made only when no index of `return_line` starts with the column).
- Measured on store B (2026-11-29, `pos_store_b`, 236 tickets, 2,271 lines, 27 return lines; card 2, 61 tickets with
  it, none stamped yet): the tickets query a seek on `ix_sales_header_convention_card`, 2 logical reads, 0.2 to 0.4 ms
  from a JDBC client (median of 2,000); the lines of 20 of its tickets, 20 seeks on `ix_sales_line_sales_header` (141
  lines, 323 logical reads), 0.8 to 1.4 ms. The returns subquery scans `return_line` there (27 rows: the optimizer's
  choice on so few rows). Store B is small: the plans, not the times, are the evidence.

### The limits: the price calls (L2)

Decisions (Zein, 2026-11-29): a limit applies only if it is configured; a reserved ticket discount is capped like the
lines (A = 1); the save trusts the till's counted amounts within bounds (B = 1, L3).

- **The limits travel with the card**: `ConventionResolver.Resolution.limits` (`maxUsesPerDay`, `maxUsesPerMonth`,
  `maxAmountPerMonth`), read from the convention the card's query loads (no query more); null when none is configured.
- **Counted once per price call** (`PromotionCalculationService.conventionOf`): only for a resolved card whose
  convention has a configured limit **and** an active reserved promotion today; then `ConventionUsage.limitOf` (the two
  queries of L1). A card without a limit, a convention without a reserved promotion today, no card: nothing counted,
  the answers of before (`conventionLimit` and `conventionAmount` absent: `NON_NULL`).
- **A limit reached** (in this order: the uses of the day `>=` its max, of the month, nothing left of the amount):
  no run 2, so every line and the ticket discount are public, on every price call (the line's own call, the cart pass,
  Payment's calls); the card stays on the ticket (no `conventionRefusal`: the till would drop the card); the answer
  says it in `conventionLimit` (`ConventionLimitDTO`): `code` `USES_PER_DAY_REACHED` / `USES_PER_MONTH_REACHED` /
  `AMOUNT_PER_MONTH_REACHED`, the maxima, the counts (`usesToday`, `usesThisMonth`, `amountThisMonth`) and `remaining`
  (TTC; null without an amount limit). Nothing is counted on such a ticket: not a use.
  - A reserved promo code typed meanwhile: `{valid: false, reason: <the code>, conventionLimit}`.
  - `GET /conventions/till-card`: the accepted answer gains `limit` (the same object) for a convention with a limit;
    a reached limit is said there, the card still accepted.
- **Within the limits** (the cart pass): `conventionLimit` without a code, and each counted line's `conventionAmount`
  in `lineResults`: its paid TTC (its free pieces left out) times the ticket's factor (`1 - ticket discount / cart
  total`), rounded to the millime; the lines priced by a reserved promotion, or every line when the ticket discount is
  the reserved one. The till sends them back with the sale (L3, L4).
- **Less left than the convention gives** (the cart pass only; C, the counted lines' sum, above R, what is left): g =
  R / C;
  - each convention line's discount becomes **D1 + g (D2 - D1)** in money (`discountAmount`, no percentage; D1 its
    public answer's discount, D2 its convention one's; `acrossLines` true); the line keeps its reserved promotion and
    `conventionId` (the ticket is a use);
  - a reserved ticket discount becomes **T1 + g (T2 - T1)** (T1 the best public ticket discount on the same cart, 0
    without one; no percentage; `finalTotal` follows); it keeps its promotion and `conventionId`;
  - each counted line's `conventionAmount` = g times its value, rounded to the millime, the last line taking what is
    left (they add up to R exactly), never more than what the line pays;
  - `conventionLimit.code` `AMOUNT_CAPPED`, `share` g (6 decimals).
  - The line's own price call (a scan) is never capped: the line shows the convention price until the cart pass that
    follows (400 ms) caps it, as the cart pass already corrects the quantity promotions. A capped line's discount is
    an amount: the ERP export derives its percentage (`TicketExportService`, as for a fixed-amount promotion).
- **Until L4** (the till sends no amount yet): the save counts and checks L1's figures (a capped ticket's lines at their
  whole TTC), so a capped ticket is refused at its save by L3's amount check until the till sends its amounts.
- A split table's rest at a uses limit is priced public even when a part of it took the use (table management is used
  by no customer: left as it is).
- Tests: `ConventionLimitsPriceTest` (store, the engine over `PromotionEngineFixture`, the real resolver and `limitOf`
  over scripted counts): a card with no limit, every answer the same JSON as without `ConventionUsage` and no count; no
  card, no count; each reached code (public, the card kept); within the limits, the amounts, after a public ticket
  discount; the cap on percentage lines (D1 10 %, D2 30 %), on a fixed-amount line, on a reserved ticket discount (T1
  5 %, T2 10 %), the amounts adding up exactly (3.333 + 3.333 + 3.334), R = C not capped; the promo code; the card
  window. `PromotionConventionRunsTest` and the engine golden unchanged.

### The limits: the save's recount (L3)

Decision B = 1 ("trust and bound", Zein 2026-11-29): the server trusts the till's counted amounts as it trusts its
prices, within bounds, and recounts under a lock.

- **Where**: `ConventionSaleLimit` (store bean), called by `processCompleteSale` and `completePendingSale` right after
  `ConventionSaleCheck`, and by `splitAndPay` right after `checkSplit`: **before the save writes anything**. Not the
  held tickets' saves (`savePendingSale`, `updatePendingSale`): no lock, no count.
- **Only** for a card whose convention has a configured limit (`ConventionSaleCheck.Result.limits`, from the card's
  own query) and a ticket with a convention benefit (a line priced by a promotion reserved to the card's convention,
  or the ticket discount reserved: every line then counts; `Result.reservedPromotionIds`, `reservedTicketDiscount`,
  from the reads the sale check makes anyway). Anything else: L1 exactly (no card: no new code, no query; a card
  without a limit: no lock; amounts sent by the till ignored, the save's own stored).
- **The request**: each line's `conventionAmount` (the cart pass's) and `conventionRemaining` (the R it was priced
  with, told back only: never a reason to refuse). A line without an amount is counted by the save itself (L1: its TTC
  times the ticket's factor), so a till of before L4 is checked on the save's own figures.
- **The checks**, in this order:
  1. each sent amount on a line that counts, between 0 and the line's TTC (rounded to the millime): else **400**
     `CONVENTION_SALE_AMOUNT_INVALID` (`amount`, `lineTotal`, `reason` `OUT_OF_RANGE` / `NOT_COUNTED`), before the
     lock;
  2. the card's row locked (`ConventionCardRepository.lockById`, `PESSIMISTIC_WRITE`: SQL Server's `with (updlock,
     holdlock, rowlock)` on its primary key), held until the save's transaction ends; the card counted again
     (`ConventionUsage.of`, the server's clock);
  3. the ticket would be a use (not a later part of a split table, asked under the lock) and the uses of the day
     (or of the month) already at their max: **409** `CONVENTION_SALE_LIMIT_USES_PER_DAY` (`_USES_PER_MONTH`);
  4. what the lines count above what is left now (R') plus one millime: **409** `CONVENTION_SALE_LIMIT_AMOUNT`.
  - The 409's params: `max`, `used` (uses, or the amount this month), `remaining` (R' now; null without an amount
    limit), `remainingWhenPriced` (the till's R), `amount` (what the ticket counts, for `_AMOUNT`). Nothing is written.
    The till prices again and logs the event (`AT_SAVE`, L4); the server writes no event for it.
  - A return since the price only raises R': never a refusal. Only a price that no longer holds is.
- **Stored**: the sent amounts in `sales_line.convention_amount` (the lines without one: L1's), `convention_use` as L1.
- **Why the lock comes first**: store B and the customers' databases read committed with locks (no snapshot). A save
  that inserted its header before taking the card's lock would hold that row in `ix_sales_header_convention_card`
  while a second save, holding the lock, counts through it: a deadlock. Locked first, the second save waits on the
  card's row only, then counts the first one's committed ticket.
- **A split part** sends no amount (the split request has none): its lines are counted by the save (its share of the
  ticket discount); the first part with a benefit is the table's use, a later one is checked on the amount only.
- Tests: `ConventionSaleLimitSaveTest` (store, the real save over `SaleFixture` with the real sale check, the counts
  scripted, the card repository's calls recorded): no limit, no lock and the save's own amount; no card, no call; a
  held ticket saved, no lock; no benefit, no lock; within the limits, one lock and the sent amount stored; the uses of
  the day and of the month reached at the save; the amount above what is left (every param); the millime's tolerance;
  a return in between; amounts out of range and on a public line (400, before the lock); none sent (L1's checked); a
  held ticket paid refused then paid; a split table's later part. `ConventionSaleLimitLockTest` (store, H2, two
  sessions on two threads): two saves of one card at once, 60.000 each of 100.000: the second waits for the first's
  commit and is refused; exactly one passes. Broken on purpose: see the CHANGELOG's L3 line.

### The limits at the till: the logic (L4a, front)

`ZSRetail-Front`: `src/libs/convention-limit.js` (pure rules, `tools/conventions-check.mjs`), the pos store,
`ItemSelection.vue`, `Payment.vue`. Without a card nothing of it runs: the state stays empty, nothing is sent.

- **The pos store** keeps, while the ticket has a card, `conventionLimit` (the last price answer's or cart pass's) and
  `conventionRemaining` (the R the last cart pass priced with); each cart line its `conventionAmount` (from the cart
  pass; a line's own price call clears it, the pass that follows gives it back). All cleared with the card (a card set,
  changed or removed; the promo codes cleared: a sale, a held ticket saved, the cart emptied).
- **The sale** (`process-sale`, `complete-pending`) sends each line's `conventionAmount` and `conventionRemaining` as
  kept, never computed nor rounded; left out without a card or a value. A held ticket saved sends none.
- **The payment page applies its cart pass's lines** with a card (the cap and the amounts), then one pass more on the
  total they give (before L4a it took only the ticket discount: a price asked again there, the card's "x", a promo
  code, lost the cap). The cart pass before the payment page applies them too (a Pay within 400 ms of a scan).
- **A 409 `CONVENTION_SALE_LIMIT_*`**: not paid; the ticket, its summary and the payments typed kept; every line
  priced again (the cart pass, which caps it anew), the new amount to pay shown (the difference to
  collect), one warning "Le plafond de la carte a changé : les prix ont été recalculés". A 400
  `CONVENTION_SALE_AMOUNT_INVALID`: its sentence (`serverErrors`, `libs/error-text.js`), priced again once.
- **A capped table is not split** (`splitBlocked`: the split request carries no amount, the server would count the
  part's lines whole and refuse it or count it too high): one warning, the table paid at once. An uncapped table
  splits as before.
- The payment page's re-price after the card's "x" (and the 409's) kept the fiscal stamp out of the total: fixed.

### The limits at the till: what the cashier sees (L4b, front)

- **Toasts** (warning, once per ticket and per reason: `pos.conventionLimitSaid`, cleared with the ticket and the
  card), on either screen, from the price answers and the cart passes: the uses of the day reached ("Plafond atteint
  (2/2 utilisations aujourd'hui) : prix publics"), of the month, the month's amount reached ("Plafond mensuel atteint
  (300.000 TND) : prix publics"), capped ("Plafond mensuel : remise sur les 42.500 TND restants"). A card set from the
  window while a limit is already reached: said in the card's own toast (the `till-card` answer's `limit`). Money as
  the till writes it (`formatTunCurrency`). After a 409 its one warning only (the re-price's state said in the event,
  not in a second toast).
- **The pill** (items screen and payment page): amber when capped, grey when a limit is reached, with a small icon
  (`AlertTriangleIcon`, `SlashIcon`); never a figure in it (the sentence in its tooltip).
- **The card window's card row**: the figures of the limits configured ("Reste ce mois : 42.500 TND · aujourd'hui
  2/3 · ce mois 5/20") and the reached or capped sentence.
- **The event** `CONVENTION_LIMIT_REACHED` (Notable, subject the cart, sent by the till: `EventCode.FROM_TILL`, the
  card masked by `TillEventBatch` as the C6 card events), its reason in `newValue`: `USES_PER_DAY`, `USES_PER_MONTH`,
  `AMOUNT_PER_MONTH`, `AMOUNT_CAPPED`, `AT_SAVE` (the 409); once per ticket and per reason; the figures in its details
  (x/y, or what is left). Name in the events page fr / en / ar.
- **Retour**: the ticket discount taken off on the items screen (C6c) is said once, "Remise du ticket retirée : elle se
  donne sur la page de paiement".
- The promo code's add and remove on the payment page keep the fiscal stamp in the total (as the card's "x").

### The limits and the returns (L5, tests, three front fixes)

What a return gives back, as L1 built it (no code changed for it):

- **The use** (option B): given back by the return that closes the ticket's last counted line (every line with a
  `convention_amount` returned in full, in one return or over several); a partial return keeps it; public lines left
  unreturned do not matter; with a reserved ticket discount every goods line is counted, so every goods line must come
  back (the fiscal stamp is no goods line); a split table's use only once every part with a benefit is returned in full.
- **The amount**: each returned piece takes back its share of the line's **stored** `convention_amount` (a capped line
  gives back its capped amount, never its TTC), to the month of the original sale, whatever the return's date. The share
  is never rounded per return: only the month's total is rounded, once, to the millime, and the last piece always takes
  the line to 0 (1 of 3 pieces of a 10.000 line: 3.333, then 3.334, then 3.333; nothing lost or made).
- **A return the next month** (a 30 November sale returned on 1 December): November's uses and amount change; the
  return is no ticket of December, so today's and December's counts do not.
- **Nothing new runs** for a ticket without a card, or with a card but no benefit (`convention_use` null: no query). A
  card whose convention has **no limit** still gives its use back (L1 stamps the use limits or not): one UPDATE, no lock,
  no count; the price calls and the save count nothing for it.
- **After a return** that frees a use or an amount, the next price is the convention's again and the save's recount
  (L3, under the card's lock, the real counts) passes: a return only raises what is left.
- Checked on store B (2026-12-01): STORE-B261201002's returned line (1 of 1 piece) stores 11.513, the amount given back
  (its TTC 22.410); the ticket's `convention_use` stays 1 (its other line, 28.781, kept); STORE-B261201001, its one
  counted line returned in full, `convention_use` 0; MIN-SANTE's month 60.000 - 28.781 = 31.219 left.
- A return is never deleted (step 4 closing, 2026-12-01): `DELETE /return-header/{id}` answered **405**; since 3.12.0 it does not exist, nor
  the other generic endpoints of the returns (`ReturnDeleteClosedTest`, `sign-in.md`). A deleted return would have left its use
  given back, and its stock, money and points too. Returns are never cancelled otherwise (`processReturn` writes COMPLETED only).

The front, three fixes:

- **One limit toast per ticket and per reason, whatever the screen**: each limit toast carries a stable id per reason
  (`limitToastId`, vue-toastification keeps one toast per id: a second call replaces it instead of adding one), and the
  pos store keeps what was said when the same card is set again (`SET_CONVENTION_CARD`: only another card, or none,
  clears the list).
- **The card window's figures read again** each time it opens with a card on the ticket (`refreshCardWindowLimit`: one
  `GET /conventions/till-card`, its `limit`), for the window's figures only; the ticket's own state (capped or reached,
  the prices, what the sale sends) stays the last price answer's. A failure keeps the figures of before.
- **The events page**: the limit events' details write money as the other till events do ("reste 40,294": a comma, no
  unit; `limitEvent`). The details are stored once, in French, for every language, as every event's; the event's name
  is translated (fr / en / ar). Rows written before keep their text.

Tests: `ConventionReturnTest` (store, H2, the real JPQL, option B as `processReturn` calls it, the real
`ConventionSaleLimit.check` under the card's lock): the full return, the partial one, two partials closing the last
line, public lines left, the capped line's stored amount, the thirds and the millime, the reserved ticket discount, the
next month's return, the split table, no card / no benefit / no limit, a new sale priced and saved after a use and
after an amount came back (refused before the return). Broken on purpose (option B never giving the use back): 10 of
its 12 fail. Front: `tools/conventions-check.mjs` (L5 lines: the event's money, the toast id per reason, the screens'
ids, the store's same-card rule, the window's refresh).

## Step 6: the head office

The design, the decisions and the parts: `docs/roadmap/conventions.md`, "Step 6 — the head office". Where the head
office owns the promotions it owns the conventions; they reach its stores as copies down.

### The copies down of the conventions (part D1, head office side)

- **The domain `CONVENTIONS`** (`DataDomain`), a domain of the copies down only, as `TICKET_TEMPLATES`: no
  `ownership.<x>` line (the conventions follow `ownership.promotions`), not in `DataDomain.ownershipDomains()` (the
  lines read, the startup summary, `GET /config`, the heartbeat's report are unchanged), `ownerOf` answers `LOCAL`. It
  comes **before `PROMOTIONS`**: a store pulls its domains in `DataDomain` order (`CopiesDownPuller`), so a convention
  arrives before the promotions reserved to it. Every column holding a domain stores its name (`EnumType.STRING`:
  `ho_down_change`, `ho_down_sequence`, `hol_down_cursor`, `hol_down_record`), never its position.
- **The records**, every store (`StoreTargets.all()`): a convention and its cards go to every store, the store choice
  stays on the promotion.

| Record code | Copy (`core.link.dto`) | Fields |
|---|---|---|
| `CONV:<code>` | `ConventionCopyDTO` (`kind` `CONVENTION`) | `code`, `name`, `organisation`, `startDate`, `endDate` (ISO dates), `status`, `recognition`, `maxUsesPerDay`, `maxUsesPerMonth`, `maxAmountPerMonth`, `cardPrefix`, `cardDigits`. Not the generation counter, the origin, the audit columns, any id |
| `CARD:<number>` | `ConventionCardCopyDTO` (`kind` `CARD`) | `cardNumber`, `conventionCode`, `status`, `holderName`, `holderEmployeeNo`. **Never the holder's phone, never `exported_at`** |

- **`HoConventionService`** (head office, `@ConditionalOnInstallation(HEAD_OFFICE)`, **the module on or off**): the
  provider of the domain (`load`: the conventions by code with `ConventionRepository.findByCodeIn`, the cards in one
  query `ConventionCardRepository.copiesOf`, which reads no phone; any other code is answered as removed), and the hooks
  of the conventions' services. With the module off no service calls the hooks and the domain answers nothing new: a
  store whose module is on never meets a 404 at each pull.
- **The hooks** (`ConventionHeadOfficeHooks`, core; the services look them up at the call, none on a store and in the
  tests built by hand: everything there behaves as before), called in the change's transaction, after it is written:

| Change | Recorded |
|---|---|
| Convention created, suspended, reactivated, deleted (a deleted code is answered as removed) | `CONV:<code>` (`recordChange`) |
| Convention edited | `CONV:<code>` only when its copy changed (a save that changes nothing records nothing) |
| Cards generated (up to 5,000), imported (the accepted lines), one by hand | their `CARD:` codes in **one** `recordChanges` (one update of the domain's sequence) |
| Cards blocked / unblocked | the cards whose status changed only, in one `recordChanges`; the others nothing |
| The holder | when its name or employee number changed; the phone alone records nothing |
| The export (`exported_at` stamped) | nothing |

  Never one `recordChange` per card: each holds the domain's sequence row about 100 ms (3.1.1), 5,000 cards would
  hold it about 8 minutes.
- **The startup backfill** (`CopiesDownFeed.initialise`): every convention, then every card, each in creation order
  (`ConventionRepository.allCodes`, `ConventionCardRepository.allNumbers`), gets its row when it has none, in chunks of
  500 (one update of the sequence per chunk): the conventions get the lower numbers, so a store's first pull brings
  them first.
- Measured in the tests (H2, the change tables in memory): 5,000 cards generated and recorded in 0.36 s, pulled in 10
  pages of 500 in 0.26 s. On SQL Server: part D2's live check below.

### The store receives them (part D2)

`ConventionDownHandler` (store, `@ConditionalOnInstallation(PROMOTIONS_FROM_HEAD_OFFICE)`): only a store whose
promotions are the head office's (the conventions follow `ownership.promotions`), **the module on or off** (decision 3:
the data stays in sync; the engine ignores reserved promotions while the module is off). A store that owns its promotions
has no such bean: it never pulls nor applies `CONVENTIONS` (store B; the installation beans record).

| Record | At the store |
|---|---|
| `CONV:<code>` | The convention saved by code, `origin` `HEAD_OFFICE`, audit user `HEAD_OFFICE`; every field of the copy; the generation counter `last_card_seq` never touched (0 when created). The same copy again: nothing written |
| `CONV:<code>` of a local convention (`origin` `LOCAL` or null) | `ERROR` `code already used by a local convention of this store`; the local row untouched; retried every cycle |
| `CARD:<number>` | The card saved by number under its convention: status, holder name, employee number. **The phone and `exported_at` are never written** (a phone already there is left as it is). The same copy again: nothing written |
| `CARD:<number>` before its convention | `WAITING` `not in this store: convention <code>` (not an error), retried every cycle; a later page of the same cycle brings the convention: the cycle's retry applies it |
| `CARD:<number>` of a card of a local convention | `ERROR` `card number already used by a card of a local convention of this store`; the local card untouched |
| `CONV:<code>` removed (deleted at the head office: only possible without card or promotion) | Deleted when no card, promotion, ticket (`sales_header.convention_id`, the tickets of its cards) or line (`sales_line.convention_id`) of this store uses it; otherwise `SUSPENDED`. A local convention of that code: nothing |
| `CARD:<number>` removed (never sent today: a card is never deleted) | The head office's card `BLOCKED`, kept: it must not give a benefit the head office no longer knows |

- **Before each pull** (`deactivateLocal`, decision 6): the local conventions still `ACTIVE` are suspended, kept with
  their cards (the till then refuses their cards: `CONVENTION_SUSPENDED`); one exchange log row with how many, as for
  the promotions. Their writes already answer 409 on such a store (decision 2).
- **A page in bulk**: the handler asks **500 codes per page** (`DownHandler.pageSize`, the head office's most; the other
  domains keep 100): 5,000 cards in one cycle of 10 pages. A page is one transaction: its conventions, cards and
  tracking rows read in one query each (`findByCodeIn`, `findWithConventionByCardNumberIn`, `DownRecordLog.rowsOf`), the
  conventions first (a card of the page finds its convention), the new cards inserted in JDBC batches
  (`ConventionCardBatchInsert`'s statement, with the received status), the new tracking rows too
  (`DownRecordLog.insertNew`); a changed card or row is updated by JPA. A page the database refuses is applied again
  record by record, each in its own transaction (one bad record never stops the others).
- **No event** (decision 16): the copies received are not admin gestures.
- The retry skips only the records the cycle's pulls applied: a record `WAITING` on an earlier page is retried in the
  same cycle.

### After each heartbeat (part D3)

- **Each heartbeat answered ONLINE pulls `CONVENTIONS`** (`HeartbeatJob`, `CopiesDownPuller.runDomain`), that domain
  only, after the heartbeat's own call and record: a card blocked at the head office reaches the store within the
  heartbeat's rhythm (3 minutes by default), not the copies down's (30). A heartbeat not ONLINE pulls nothing. A store
  without the handler (it owns its promotions): `runDomain` finds none, no request, no query.
- **Never two pulls at once**: a lock in `CopiesDownPuller`; the cycle (the 30-minute job, its "Run now") waits for a
  one-domain pull in progress, a one-domain pull is skipped while a pull runs (the cycle brings the domain anyway).
  Every pull runs on the ho-link thread today, so they never meet; the lock keeps it true whatever calls the puller.
- **Never fails the heartbeat**: a pull that throws is one WARN line (`Head office link: the conventions not pulled
  (...)`); the heartbeat's state, result and exchange row are those of its own call. A pull not delivered is the
  puller's own exchange row, written once per failure episode.
- **An empty pull** (nothing new at the head office): at the store, one read of the local conventions still active
  (`deactivateLocal`), one of the cursor, the request, one read of the rows waiting or in error (`retry`); no write, no
  exchange row (the page is empty: no transaction). At the head office: the store's key (one read), the licence (one
  read), the domain's committed number and the changes after the cursor (two seeks, `ix_ho_down_change_pull`). Store
  D: 117 ms for a pull of one card, 209 ms for the heartbeat with it.
- **Live** (2026-12-01): a card blocked at the head office was blocked at store D 162 s later, unblocked 164 s later,
  without a restart (the next heartbeat). Store B (it owns its promotions), on the new build: nothing pulled. The head
  office stopped 6 minutes: one line and one exchange row at the change to OFFLINE, nothing more, no pull tried; back,
  the first ONLINE heartbeat pulled by itself.

### The reserved promotions go down (part D4)

The rules: `docs/modules/promotion.md`, "Promotions reserved to a convention at a head office (D4)". In short: the
head office saves "Réservée à" with the store's rules; the copy carries the convention's code (never an id), only to a
store reporting 3.6.0 or later (the version of its heartbeat, `ho_store.app_version`; older or unknown: answered as
removed; a store reaching 3.6.0 gets them recorded again); the store links it by code to the head office's convention
it holds, `WAITING` while it is missing (never public); a convention removed while a promotion uses it is suspended at
the store, never deleted; a store whose module is off holds them and gives them to nobody.

- **Live** (2026-12-02, head office 888, store D 559): `D4-SANTE-20` (20 %, every item) reserved to `D2-SANTE`, made by
  the head office's API for store D only: at store D after one pull, reserved to its `D2-SANTE` (origin `HEAD_OFFICE`),
  its stored copy with `conventionCode` and no id. A new convention `D4-NEW` (3 cards) and `D4-NEW-15` (15 %) made
  together: one cycle applied the convention (00:16:16.70), then the promotion (00:16:16.76). POS prices of a test
  item (100.000, made through store D's item API, its catalogue being its own): card `D2-SANTE-00011` 20 %
  (`D4-SANTE-20`, convention `D2-SANTE`); no card: no discount; blocked card `D2-SANTE-00007`: refused
  (`CARD_BLOCKED`), no discount; card `D4-NEW-00001` 15 % (`D4-NEW-15`). Store B (it owns its promotions): nothing.

### The copies up (part U1)

No new channel (decision 8): the ticket and return copies the sales push already sends (`TicketCopyDTO`,
`ReturnCopyDTO`, `SalesCopyMapper`) carry the convention card, by **code and number, never an id**, and what the
document counts toward the card's limits; the head office keeps them on its copies. Nothing is stored apart: the usage
will be read from these rows (N1).

| Copy | Field | What |
|---|---|---|
| ticket | `conventionCode`, `conventionCardNumber` | the card's convention and number (a ticket with a card, even without a benefit) |
| ticket | `conventionUse` | `sales_header.convention_use`: true the card's use, false a benefit that is not a use, null no benefit |
| ticket | `conventionAmount` | the lines' amounts summed, unrounded (the head office counts without the lines; a count rounds once) |
| ticket line | `conventionAmount` | `sales_line.convention_amount`: **not null = the line counts** |
| return | `conventionCode`, `conventionCardNumber` | the original ticket's card |
| return | `originalCompletedDate` | the original ticket's `completedDate`: its calendar month gets the amount back |
| return | `conventionAmount` | the lines' amounts summed, unrounded; null when no returned line counted |
| return line | `conventionAmount` | the original line's amount x the quantity returned / the quantity sold, unrounded (all of it: the whole amount) |

- **Without a card nothing changes**: every new field is in the JSON only when set (`NON_NULL`), so a ticket or return
  without a card is the same JSON and the same copy hash as before (`SalesCopyMapperTest.withoutConventionAsBefore`,
  the 2.2.0 ticket hash and a 3.5.0 return's JSON taken before the change). The ticket's line has no `conventionCode`
  (the plan had one): a counted line's convention is always the ticket's card's (the sale check matches them).
- **The names** are read by the store's document source (`JpaSalesDocumentSource.cardNames`): one query by the card's
  id, its convention fetched with it (`findWithConventionByIdIn`), only for a document with a card. A card is never
  deleted, nor a convention with cards: a card not found would be a damaged database, and the copy goes without the
  names rather than held back.
- **The use given back** (option B) travels with the ticket: `ConventionUsage.returned` saves the ticket (its
  `updated_at` moves), the push sends it again, its row's `convention_use` becomes 0.
- **The head office** (`HoSalesCopyMapper`, `SalesCopyReceiver` unchanged otherwise): `ho_ticket.convention_code`
  (`nvarchar(30)`), `convention_card_number` (`nvarchar(40)`), `convention_use` (`bit`), `convention_amount` (`float`);
  `ho_ticket_line.convention_amount`; `ho_return.convention_code`, `convention_card_number`, `original_completed_date`
  (`datetime2`), `convention_amount`; `ho_return_line.convention_amount`. nvarchar: the driver's parameters seek them. A
  copy received again replaces its row's content as before, so a ticket sent before U1 and sent again gets the new
  values. In the head office's own JSON only when set.
- **The indexes of a card's counts** (N1: uses of a day and of a month, amount of a month), filtered on the copies
  with a card, written by the script and by `ConventionScriptObjects` (a new head office):
  `ix_ho_ticket_convention_card` on `ho_ticket (convention_card_number, convention_code, completed_date) INCLUDE
  (status, convention_use, convention_amount, store_id)` and `ix_ho_return_convention_card` on `ho_return
  (convention_card_number, convention_code, original_completed_date) INCLUDE (status, convention_amount, store_id)`.
  The card first (the most selective), its convention (decision 10 matches both), then the date range; the included
  columns answer the counts and the other-stores filter without reading the tables.
- **Compatibility**: a store older than 3.6.0 sends none of the fields, its copies are accepted and the columns stay
  empty. A 3.6.0 store sending to an older head office: every copy DTO has ignored unknown fields since task 2.2
  (`@JsonIgnoreProperties(ignoreUnknown = true)`), the receiver checks only the fields of before: accepted, the fields
  dropped, the copy marked SENT with its hash; such a copy is sent again only when the document changes. No backfill.
- **A store that owns its promotions** (store B) sends its own conventions' codes and cards the same way: the head office
  keeps them but never counts them (N1 reads only the stores whose `owner_promotions` is `HEAD_OFFICE`).
- **The same millime on both sides** (checked after U1, `ConventionCopyAmountsTest`): the store counts a card's
  amount as its lines' amounts kept after their returns, summed, rounded once (`ConventionUsage`); the head office will
  count the tickets' `conventionAmount` minus the returns' `conventionAmount`. Both sums travel **unrounded** (a line
  may hold the till's amount as sent, L3; a rounded ticket sum could then be a millime off), the head office's columns
  are `float` (8 bytes, as the store's `sales_line.convention_amount`: no decimal scale, about 15 significant digits).
  **N1 sums in decimal**: each column value as the decimal it prints as (`BigDecimal.valueOf`), added exactly, cut at
  9 decimals, then half up to the millime. Summed as doubles, a half-millime tie can land a millime low: 384.925 for 4
  units with 3.28 back and 643.17408 for 1.686 all back keep 69.2865, which is 69.287 at the store and 69.286 from
  the doubles. In decimal, 500,000 random tickets (1 to 4 lines, whole and bulk quantities, millime and unrounded
  amounts, 1 to 3 returns) give the store's millime every time. 1 of 3 units: 95.2 x 2 / 3 = 63.467 on both sides.
- **Live** (2026-12-02, SQL Server; the script run twice on `pos_headoffice` with `sqlcmd -I`, the three instances on
  the new build; "Run now" of `SALES_PUSH`). Store D, card `D2-SANTE-00011` (`D4-SANTE-20`, 20 %, item 100.000 HT):
  sale 1 (95.2) returned in full, sale 2 (2 units, 190.4) returned by one, sale 3 without a card. At the head office:
  sale 1 `D2-SANTE` / `D2-SANTE-00011`, use 0 (given back), 95.2, its line 95.2; sale 2 use 1, 190.4, its line 190.4;
  the returns with the card, the original ticket's completed date and 95.2 (whole, and half of 190.4), their lines the
  same; sale 3 every new column null. A sale 4 sent with use 1, then returned in full: the next push sent the ticket
  again, the same row (id 1336) now use 0, beside its return. Store B (`owner_promotions` `LOCAL`), its own card
  `MIN-SANTE-00001` (`CONV-MS-PEINT`, 10 %): arrived as `MIN-SANTE` / `MIN-SANTE-00001`, use 1, 21.42, kept but never
  to be counted. An N1-shaped count with the driver's nvarchar parameters: an Index Seek of
  `ix_ho_ticket_convention_card` and of `ix_ho_return_convention_card` on the card, the code and the date range, 2
  logical reads each (a session with `QUOTED_IDENTIFIER` off, as sqlcmd without `-I`, scans: a filtered index needs it
  on; JDBC has it).

### The early push (part U2)

The head office reads a card's uses in the other stores from the copies the sales push brings (N1); the push runs
every 30 minutes by default. A sale that counts toward a limited convention asks for an **early push**, so the other
stores see it within about a minute and a half (decision 9).

- **Who asks**: `ConventionEarlyPush` (store, `holink.service`), a bean only on a store whose promotions are the head
  office's (`PROMOTIONS_FROM_HEAD_OFFICE`, a linked store): store B (owner `LOCAL`) and a store without a head office
  have none, and their saves do what they did. The completing saves call it where they stamp the ticket's use
  (`SalesHeaderService.stampConventionUse`: a sale, a held ticket paid, a part of a split table).
- **When**: only a ticket with a convention benefit (`sales_header.convention_use` set: a counted line or a reserved
  ticket discount) whose convention has at least one limit (uses per day, uses per month, amount per month). No card,
  a card without a benefit, a convention without a limit: nothing, as before. Returns ask nothing (a give-back that
  arrives late only makes the other stores' limit stricter for a while).
- **After the commit**: inside the save it only registers a `TransactionSynchronization` (no query, nothing written);
  `afterCommit` reads the convention by its key, checks the link is ONLINE (the last heartbeat: a head office known
  down is not called, the push's cycle sends the sale later), then calls `LinkJobScheduler.runSoon(SALES_PUSH, 35 s)`.
  A sale rolled back asks nothing. Everything is caught: nothing reaches the sale, which never waits for it.
- **`runSoon`** (non-blocking; it only plans): the run comes `ConventionEarlyPush.DELAY` after the commit, the push's
  settle delay (`SalesCopyFinder.SETTLE_DELAY`, 30 s: a document changed more recently is left for later) plus 5 s.
  The run is an ordinary run of `SALES_PUSH` on ho-link-1 (queued behind a run in progress, recorded on the Jobs page,
  its retries and its exchange row on a failure), and the job's next scheduled run comes from its end, as after "Run
  now". **At most one early run a minute** (`LinkJobScheduler.EARLY_RUN_SPACING`) and at most one pending
  (`EarlyRunPlan`): a sale ready by the pending run's time is covered by it; a sale ready after it is kept, and when
  the pending run starts the next one is planned at the later of that sale's ready time and the start plus 60 s. So a
  sale is never left to the 30-minute cycle.
- **The longest wait**: under 95 s from the commit (35 s plus 60 s), plus the push's own duration. It is reached by a
  sale committed just after another one's: its ready time is a moment after the pending run, which then cannot be
  followed for 60 s (`EarlyRunPlanTest.longestWait`: 94 s at one-second steps). A sale alone: 35 s. Two sales 20 s
  apart: the first at 35 s, the second at 95 s (75 s after it).
- No configuration key, right or event code.
- **Live** (2026-12-02, head office 888, store D 559, store B 555, no "Run now"; store D's push every 1,800 s): a sale
  without a card, nothing early (not at the head office 110 s later); a card sale (`D2-SANTE-00012`) at the head office
  36 s after its completion, by an early run (the cardless sale went with it: a push sends what is pending); two card
  sales 20 s apart: 35 s and 75 s (the second one minute after the first run); the head office stopped, a card sale
  answered in 0.5 s, its early run 35 s later failed quietly (two INFO lines, the run ERROR "not delivered, documents
  stay pending"), a card sale once the heartbeat had seen the head office down asked nothing; both arrived with the
  next regular push after the restart (10:56:48, 30 and 28 minutes after them). Store B, a sale with its local card:
  no early run, at the head office with its regular push (after 1,775 s).

### The network's usage question (part N1, head office)

A store asks the head office how much a card was used in the **other** stores; it adds its own count itself (N2).

- **The question**: `GET /ho/conventions/usage?convention=<code>&card=<number>&day=<yyyy-MM-dd>` (`HeadOfficeConventionAPI`,
  `HoConventionUsageService`), under `/ho/**`: the store's key authenticates it and the asking store is that
  principal, never a parameter. Read only. No `member=` (a member number in place of a card): C7 is not built in
  3.6.0 (`NO_CARD` switched off).
- **The answer** (`ConventionUsageAnswerDTO`, core): `found`; `notFound` `CONVENTION` (no such code) or `CARD` (the
  convention known, no such card in it); the code and number as read (trimmed, upper-cased); `day`; `usesToday`,
  `usesThisMonth`, `amountThisMonth`; `conventionStatus` (`ACTIVE`, `SUSPENDED`) and `cardStatus` (`ACTIVE`,
  `BLOCKED`) at the head office, for N2's "the stricter status wins". Not found is a 200 answer without figures; a
  missing parameter or a day that is not a date is 400 `{error}`. Fields only when set.
- **Whose clock: the store's.** The store sends its own day (decision 10): "today" is that calendar day, "this month"
  its calendar month. Each copy's `completed_date` is the selling store's clock, and the asking store counts its own
  tickets with its own clock; the head office's clock may differ (another machine, a minute off), and at midnight or at
  the month's end its date would put the question in another day or month than the store's own count. With the
  store's day both halves of the figure use the same day and month boundaries (`[day 00:00, next day 00:00)`,
  `[1st 00:00, next 1st 00:00)`, as `ConventionUsage.of`).
- **What counts** (as the store's own count, limits L1): the copies only (U1's columns), nothing stored; only the stores
  whose reported `owner_promotions` is `HEAD_OFFICE` (`StoreRepository.promotionsFromHeadOfficeIds`), never the asking
  store; tickets `COMPLETED` or `REFUNDED` of the card (its number **and** its convention code) completed in the month;
  a use while `convention_use` is 1 (a full return set it to 0); the amount: those tickets' `convention_amount` minus
  the `COMPLETED` returns' `convention_amount` whose `original_completed_date` is in the month (a return goes back to
  the month of its sale), added in decimal and rounded once (`Quantities.roundExactSum`: each value as the decimal it
  prints as, exact, cut at 9 decimals, half up to the millime), never below 0. No other store: zeros, no copy read.
- **Cost**: three small reads (the card with its convention by its number, `uk_convention_card_number`; the stores'
  ids) and two seeks: the tickets on `ix_ho_ticket_convention_card` (card number, code, the month's range), the
  returns on `ix_ho_return_convention_card`; the status and store filters are on included columns.
- No configuration key, right, event code or script.
- **Live** (2026-12-02, head office 888 with store D 559 and the new store E: port 561, `pos_store_e`, devenv
  `store-e`, `ownership.promotions=HEAD_OFFICE`, licensed with `license-local.json`, its D2-SANTE pulled with the 5,003
  cards; store B untouched), card `D2-SANTE-00011`, day 2026-12-02:

  | Asked by | Card | Answer |
  |---|---|---|
  | store D (before any store E sale) | `D2-SANTE-00011` | found, 0 today, 0 this month, 0.0 (store E had sold nothing) |
  | store E | `D2-SANTE-00011` | 1 today, 1 this month, 95.2: store D's (380.8 sold less 285.6 given back) |
  | store D, after one store E sale (95.2, its early push 36 s) | `D2-SANTE-00011` | 1, 1, 95.2: store E's only |
  | store E, the same moment | `D2-SANTE-00011` | 1, 1, 95.2: store D's only |
  | store B (owner `LOCAL`) | `D2-SANTE-00011` | 2, 2, 190.4: stores D and E, never itself |
  | store D, E or B | `MIN-SANTE-00001` (store B's own) | not found `CONVENTION`: unknown at the head office, its copies never counted |
  | store E | `D2-SANTE-00007` | found, 0, 0, 0.0, card `BLOCKED` |
  | store E | `D2-SANTE-99999` / `NOPE-00001` | not found `CARD` (convention `ACTIVE`) / not found `CONVENTION` |
  | store D, day 2026-11-30 / 2026-12-01 | `D2-SANTE-00011` | 0, 0, 0.0 / 0 today, 1 this month, 95.2 |
  | store D, day `02/12/2026` | | 400 `day is not a date (yyyy-MM-dd)` |

  On SQL Server with the driver's parameters (nvarchar codes, datetime2, the stores as bigint): an Index Seek of
  `ix_ho_ticket_convention_card` and of `ix_ho_return_convention_card`, 2 logical reads each; the card by
  `uk_convention_card_number`, 2 reads; the store list a scan of `ho_store` (2 pages). One question over HTTP: 13 to 47
  ms, median 15 ms (20 in a row; the first after a start 65 to 80 ms).

### The network's counts at the store (part N2)

The limits of a convention count the whole network: the store's own exact count plus the other stores' figures the
head office answers (N1).

- **Who asks, when**: only `GET /conventions/till-card` (the card set at the till), only at a store whose promotions are
  the head office's (`ConventionNetworkCounts`, `@ConditionalOnInstallation(PROMOTIONS_FROM_HEAD_OFFICE)`: store B has
  no bean and asks nothing), only for a convention with at least one limit, only while the link is `ONLINE` (the last
  heartbeat), with the store's day. The price calls, the promo-code check and the save's recount (L3) never call the
  head office: they read the kept figures through the one seam, `ConventionUsage.of`.
- **The question**: `HeadOfficeClient.conventionUsage(code, number, day)`, N1's `GET /ho/conventions/usage` with the
  store's key; its own transport: connect 1 s, read 2 s (`CONVENTION_CONNECT_TIMEOUT_MS`, `CONVENTION_READ_TIMEOUT_MS`).
- **Kept per card per day** (in memory): the other stores' uses today, this month, amount this month, the card's and
  the convention's status of the last answer, whether the last question was answered, the time of the last answer. A
  new day starts empty (yesterday's entries dropped). No new question for the same card within 30 s of the last one,
  answered or not (`REUSE`): a head office that stopped makes a card wait for the timeouts at most once every 30 s. Two
  tills asking for one card at once: one question.
- **The count**: `ConventionUsage.of` = the store's own exact count (its tickets, as L1) + the kept figures; uses added,
  amounts added in decimal (`Quantities.roundExactSum`). The store's own part never comes from the head office.
- **No answer** (timeout, error, refusal, the link not `ONLINE`): the day's last received figures and statuses are
  kept, marked `"not answered now, last answer at HH:mm:ss"` (Zein, 2026-12-02: a card at its limit elsewhere is not
  given the convention again because one question failed; other stores' uses only grow during a day); nothing received
  that day: the own count only (`"not answered now, no answer today"`). "Not found" (`CONVENTION`, `CARD`) is an answer
  without figures: own count only. The sale is never blocked, the cashier sees no error. S1 ("online only") will read
  `answered`.
- **The stricter status wins** (at the card window): the kept answer's card `BLOCKED` refuses the card
  (`CARD_BLOCKED`), else its convention `SUSPENDED` (`CONVENTION_SUSPENDED`), even when the store's copy says active;
  also from a reused or a not-answered entry (the last answer's statuses); a new answer replaces them. It never
  unblocks a card and never writes the store's copy: the pull after the heartbeat does (D3).
- **What the till receives**: the limit's counts are the network's; `limit.network` (`ConventionNetworkDTO`, only once
  the card window asked) says `answered`, `note`, `lastAnswerAt`, `notFound`, the other stores' three figures and the
  statuses. No front change: the till reads the limit as before.
- No configuration key, right, event code or script.
- **Live** (2026-12-02, head office 888, store D 559, store E 561, store B 555, all on the N2 build; convention
  D2-SANTE: 2 uses a day, 20 a month, 300.000 a month; store E's question log at DEBUG for the test):

  | Test | Result |
  |---|---|
  | 1. Card `00020` sold twice at store D (15:58:54), early push 15:59:29 | store E's card window: `USES_PER_DAY_REACHED`, today 2 (others 2, own 0); its price call: public price, the limit's reason; card `00030`: 20 % (`N1-SANTE-E`) |
  | 2. Card `00021`: 190.4 sold at store D | store E: within its limits, 109.6 left of 300 (others 190.4); store D: its own 190.4, others 0 |
  | 5. Two card windows for `00020` within 30 s | one question (one DEBUG line), the second answer 13 ms |
  | 6. `D4-NEW-00001` (no limit) at store E; `MIN-SANTE-00001` at store B | no question, no log line; store B: its own count, no `network` part |
  | 4. Card `00023` blocked at the head office 16:00:54.205 | store E's window at 16:00:54: refused `CARD_BLOCKED`; store E's copy read at 16:00:54.392: `ACTIVE` (the pull blocked it after the head office came back) |
  | Added: `00020` at its limit, the head office stopped (16:01:03), asked again 16:01:33 | still `USES_PER_DAY_REACHED`, `answered` false, "not answered now, last answer at 16:00:43"; `00023` still refused (kept status) |
  | 3. Head office stopped, card `00022` never asked today | own count only ("no answer today"); sale `STORE-E261202002` (95.2) done; then today 1, 204.8 left |

  Card window times: head office up, a question 22 to 30 ms (141 ms the first after a start), a reuse 13 ms; head
  office stopped with the link still `ONLINE`, the question refused at once (connection refused) 38 to 75 ms; the link
  `OFFLINE` (store E's heartbeat at 16:01:38), no question, 13 to 30 ms. A head office that accepts and never answers
  is left after 2 s (the read timeout, `HeadOfficeClientConventionTest`); then 30 s of reuse.

### The "online only" switch (part S1)

Per store, the head office decides whether a convention with limits may be used when the head office does not answer
(the idea of loyalty's `redeemRequiresOnline`).

- **Where it is set**: `ho_store.convention_requires_online` (`Store.conventionRequiresOnline`), beside the loyalty
  switches: off on create unless sent, kept by a `PUT /admin/headoffice/stores/{id}` without it, null read as off. Read
  by `GET /admin/headoffice/stores` and `/{id}`. The Stores page's switch: F2.
- **How it travels**: last field of the heartbeat answer (`HeadOfficeHeartbeatAnswerDTO.conventionRequiresOnline`) →
  `HeadOfficeCallResult` → `HeartbeatJob` → `ConventionRequiresOnline.received` (store, `PROMOTIONS_FROM_HEAD_OFFICE`).
- **Where the store keeps it**: `hol_link_right`, one row, code `CONVENTION_REQUIRES_ONLINE` (`granted`,
  `received_at`), written only when it changes (one INFO line), read once and then cached. It holds after a restart and
  while the head office is unreachable; never received: off; an answer without it (an older head office) keeps the
  saved value. An older store ignores the field. The loyalty switches stay in memory until L1.
- **Off** (default): N2 exactly.
- **On**: a convention with at least one limit needs a **current answer** of the head office on the card: the last
  question of the day answered (an answered question, or its 30 s reuse), and the link `ONLINE` now
  (`ConventionNetworkCounts.unreachable`). The age of the answer within the day is not judged: the price calls after
  the card window never ask, and a ticket takes minutes. Otherwise (any mark of N2, nothing kept for the card today, the
  link not `ONLINE`): the limit's code `HEAD_OFFICE_UNREACHABLE` (`ConventionUsage.limitOf`; `ConventionLimitDTO
  .reached()` is true): public prices, the card kept, never an error, the sale goes through at public prices. A limit
  reached keeps its own code first. Judged at the card window and at every price call after it (the per-item price,
  the cart pass, the promo-code check, whose reason is the code).
- **The save** (Zein's view, agreed): a ticket priced with the convention while the head office answered, the head
  office stopping before the payment, keeps its convention price: the save does not judge the switch, its recount
  (L3) uses the kept figures as in N2. The window is the time between the last price call and the payment; an item
  added after the link went `OFFLINE` is priced public by its cart pass. This replaces decision 11's "the save
  refuses (409)".
- Not affected: a convention without a limit (no limit, nothing asked); a store owning its conventions (no bean,
  store B). The till shows the public prices; its sentence for `HEAD_OFFICE_UNREACHABLE` comes with F3 (today the till
  knows no reason for the code: no pill, no toast).
- No configuration key, right or event code (decision 16: the switch writes no event).
- **Live** (2026-12-02, head office 888 with the script run twice, store E 561 and store D 559 on the S1 build;
  D2-SANTE's reserved promotion 20 % at both stores, D4-NEW's `S1-NEW-E` 15 % at store E; item 100.000 HT):

  | Test | Result |
  |---|---|
  | 1. Switch off, head office stopped, card `00026` | own count ("no answer today"), 20 % (N2) |
  | Switch set on for store E (PUT 16:44:23) | saved by store E's next heartbeat: `hol_link_right` `CONVENTION_REQUIRES_ONLINE` 1, 16:46:47 |
  | 2. On, head office up, card `00027` | answered, 20 %; card `00020`: `USES_PER_DAY_REACHED` first (its own code) |
  | 3. On, head office stopped (16:47:07), card `00028` | card window 200, accepted, `HEAD_OFFICE_UNREACHABLE` (72 ms); price public; sale `STORE-E261202003` at 119.0 with the card (200) |
  | 3. Card `00027` answered at 16:46:58 | 20 % while store E's link was still ONLINE; public (`HEAD_OFFICE_UNREACHABLE`) after its heartbeat saw OFFLINE (16:49:47) |
  | 5. On, head office stopped, `D4-NEW-00001` (no limit) | 15 %, no limit |
  | 6. Store D (off), the same moment, card `00029` | own count, 20 % |
  | 4. On, head office stopped, store E restarted | card window and price public, `HEAD_OFFICE_UNREACHABLE`; `D4-NEW` 15 %; sale `STORE-E261202004` (119.0) done |
  | The save: on, card `00030` priced 20 % (answered 16:53:41), head office stopped, then paid | `STORE-E261202005` 95.2 kept its convention price (200) |

  Then the switch set off again for store E (the dev default).

### The overruns (part R1, head office)

The cards whose use in the network went over a limit of their convention: two stores accepting a card in the same
minute, a store selling while the head office did not answer. Read only, nothing stored (decision 13).

- **The calls** (`HoConventionReportAPI`, `HoConventionOverrunService`; a head office with `convention.enabled=true`,
  off: no bean, 404 as the other convention calls; the right `read:admin-conventions` checked in the API, 403
  `CONVENTION_FORBIDDEN`):
  - `GET /admin/headoffice/conventions/overruns?month=yyyy-MM&conventionId=&storeId=&search=&page=&size=` →
    `{month, content, totalElements, totalPages, number, size}` (size 20 by default, at most 100); `month` the current
    month when absent, 400 `CONVENTION_OVERRUN_MONTH_INVALID` when not `yyyy-MM`; `storeId` the rows this store took part
    in (a counted ticket of it in the row's period; for the amount, a ticket or a return of it); `search` in the card
    number and the holder's name (contained, case ignored, `%` `_` `[` taken as text);
  - `GET /admin/headoffice/conventions/overruns/count?month=` → `{month, count}`: every row of the month, every
    convention and store (the same rule, no filter).
- **The row** (`ConventionOverrunDTO`), one per card, per limit, per period: the day for `USES_PER_DAY`, the month for
  `USES_PER_MONTH` and `AMOUNT_PER_MONTH`:

  ```json
  {"conventionId":1,"conventionCode":"D2-SANTE","conventionName":"Convention santé (test D2, modifiée)",
   "cardNumber":"D2-SANTE-00040","limit":"USES_PER_DAY","month":"2026-12","day":"2026-12-02","max":2,"actual":4,"over":2,
   "stores":[{"storeId":7,"code":"STORE-D","name":"Store D","uses":2,"amount":19.040},
             {"storeId":8,"code":"STORE-E","name":"Store E","uses":2,"amount":19.040}]}
  ```

  (the live row of test 1 below, as the API answered it)

  `day` only for `USES_PER_DAY`; `holderName` when the card has one; `max` the limit it was judged with, `actual` the
  network's figure, `over` the excess (uses, or TTC to the millime). `stores`: each store's part of the real figure in
  the row's period (its uses, its amount), by store code; the excess is not shared out. **A return counts at the store
  that made it**: a store that took back another store's sale has a negative amount (kept as it is). Order: convention
  code, card number, limit (day, month uses, month amount), day.
- **The rules** (N1's): only the stores whose reported `owner_promotions` is `HEAD_OFFICE`; tickets `COMPLETED` or
  `REFUNDED`; a use while `convention_use` is 1; the calendar day and month of the payment (`completed_date`); a
  `COMPLETED` return gives its amount back to the month (and day) of the original sale. **Today's limits** of the
  convention (each row says the limit); a convention without limits never appears; exactly at the limit is not an
  overrun.
- **The amounts, in SQL**: each `convention_amount` (a float) cast to `decimal(38,18)`, summed exactly, rounded half up
  to 9 decimals, then to the millime: `Quantities.roundExactSum`'s own steps. **SQL Server rounds** (it does not cut) when
  it turns a float into a decimal, and it rounds the float's binary value (0.0000000019 gives 0.000000002 at 9 places;
  0.0000000015, stored as 1.4999…e-9, gives 0.000000001); `ROUND` on a decimal is half away from zero, as Java's
  `HALF_UP`. **Proved on SQL Server** (2026-12-02, the dev head office, SELECT only): 145,068 amounts read back bit for
  bit; A2's example (384.925 for 4 with 3.28 back, 643.17408 all back) gives 69.287; 20,000 random months shaped as the
  store sends them (1 to 6 tickets, 1 to 4 lines, whole and decimal quantities, millime and 5-decimal till amounts, 0 to 3
  partial returns each) against `roundExactSum`: **0 differences**. A constructed edge (three amounts of 0.00049999983)
  splits a cast to 9 places (0.002) from Java (0.001): the 18-place cast gives 0.001, hence 18 then 9.
- **Paging in the query**: the candidate groups (a card's uses of a day, of a month, its amount of the month) in one
  `UNION ALL`, joined to their convention and kept when over today's limit, sorted, `OFFSET` / `FETCH`; the total by
  `count(*)` of the same. The page's stores: one more query for the page's cards (per store, card and day: uses and the
  amount at 18 decimals), the day sums added in Java the same way (exact, 9, then the millime).
- **Indexes**: `ix_ho_ticket_convention_date` (`completed_date`) INCLUDE (`convention_card_number`, `convention_code`,
  `status`, `convention_use`, `convention_amount`, `store_id`) and `ix_ho_return_convention_date`
  (`original_completed_date`) INCLUDE (card, code, `status`, `convention_amount`, `store_id`), both `WHERE
  convention_card_number IS NOT NULL` (`db/3.6.0/update.sql`, guarded, and `ConventionScriptObjects`): U1's two start
  with the card, so a month of every card would read them whole, every month kept. The month's uses are the sum of the
  day groups, not a second grouping of the tickets by card: grouped by card, SQL Server chose a scan of U1's card-led
  index (its order), every month kept. **Since step 5, part B2** both are in their final form: the Relevé's two figures
  (`convention_public_amount`, `convention_paid_amount`) included and `WHERE convention_code IS NOT NULL`; the month's
  queries say `convention_code is not null` too (a filtered index is used only when the query implies its filter; the
  same rows: a card copy always carries its code, and a row without one never joined a convention). See "The copies'
  figures (part B2)".
- **The plan** (SQL Server, the dev head office, the parameters as the driver sends them: `datetime2`, `bigint`,
  `nvarchar`): the rows and the count, Index Seeks only: `ix_ho_ticket_convention_date` (the day groups, twice, and the
  amounts), `ix_ho_return_convention_date`, `uk_convention_code` (one per group), `uk_convention_card_number` (the
  holder); the page's stores: Index Seeks of U1's `ix_ho_ticket_convention_card` and `ix_ho_return_convention_card` (by
  the page's cards). Page reads (27 convention tickets, 4 returns, 2 overruns): `ho_ticket` 6, `ho_return` 2,
  `convention_card` 8, `convention` 156 (a seek per candidate group: SQL Server joins with a hash once the groups are
  many); the stores' query 4 and 4. N1's question after the new indexes: still its own two (an Index Seek of
  `ix_ho_ticket_convention_card` and of `ix_ho_return_convention_card`). One call over HTTP: 20 to 50 ms (the first
  after a start 150 to 350 ms).
- **The tickets behind a row**: a second call, with step 5's page (its planned shape in the roadmap, R1).
- No configuration key, right or event code.
- **Live** (2026-12-02, head office 888 with the script run twice, stores D 559 and E 561; D2-SANTE: 2 uses a day, 20 a
  month, 300.000 a month; store E's switch off):

  | Test | Result |
  |---|---|
  | 1. Card `00040` sold twice at store D (9.52 each), the head office stopped, twice at store E, started, both pushed | one row `USES_PER_DAY` 2026-12-02: max 2, actual 4, over 2; D 2 (19.040), E 2 (19.040) |
  | 2. Card `00041`: 190.4 at store D, the head office stopped, 190.4 at store E | one row `AMOUNT_PER_MONTH` 2026-12: max 300.000, actual 380.800, over 80.800; D 1 (190.400), E 1 (190.400) |
  | 3. Store E's `STORE-E261202006` returned in full (`RET-202612-000001`), pushed | the uses row: actual 3, over 1; E 1 use (9.520) |
  | 4. `conventionId=1`; `=3` (D4-NEW); `storeId=7`, `=8`, `=5` (store B); `search=00040`, `sante-0004`; `size=1` pages 0 and 1; count | 2; 0; 2, 2, 0; 1, 2; one row each, total 2, 2 pages; `{"count":2}` (November: 0) |
  | 5. Card `00020` (exactly 2 uses that day), `D4-NEW-00001` (3 sales of 202.3 at store E, no limit) | no row |

  Found on the way: SQL Server leaves an expression's column unnamed and Hibernate refuses two empty names (500 on the
  first try); H2 names them. Fixed (every column named) and guarded by a test.

### A store whose conventions are the head office's, in the front (part F1)

The front's rules (`ZSRetail-Front`, commits `bcd4546` the till, `b764468` the pages):

- **The till** (`libs/convention-card.js`, `tillConventionsOn`, `recallsHeldCard`): the card button, the card put back
  on a recalled held or table ticket, and the card sentence of a refused reserved promo code follow the module alone
  (`GET /config` `conventionEnabled`). Before F1 they followed the pages' "made here" rule and were hidden at a store
  whose conventions are the head office's, although it has the head office's reserved promotions since D4.
- **The condition**: one getter, `conventionsFromHeadOffice` (module on, `ownership.PROMOTIONS` = `HEAD_OFFICE`, never a
  head office); `conventionShown` keeps "the conventions made here"; `conventionEnabled` "the module on". No new back
  end answer.
- **The pages** (where `conventionsFromHeadOffice`): shown (before F1, hidden), read-only. The list, a convention's page
  and its tabs carry the Promotions page's info note ("Les conventions sont gérées par le headoffice : …"); `canWrite` is
  false whatever the role (no new, save, suspend, reactivate, delete; the Cartes tab without generate, add, import,
  export or block; the Promotions tab without "Nouvelle promotion"); the fields disabled; `/new` goes back to the list.
  The menu entry with `read:admin-conventions` (A1 gives it to ADMIN); the Roles page lists that key only. A change
  still sent: the 409's sentence (`serverErrors.CONVENTION_OWNED_BY_HEAD_OFFICE`, fr / en / ar).
- **The Promotions page**: a head office promotion's "Réservée à" shown read-only there (the form's read-only
  fieldset), with the list's badge and filter.
- **Correction (F1 fix, front `80c2831`)**: as F1 was first pushed, a reserved promotion clicked in a convention's
  Promotions tab at such a store did **not** open (the Promotions page stopped on its read-only form; F1's report said
  it opened read-only, which was wrong). Since the fix it opens the promotion's read-only view and closing it goes back
  to the convention's tab (`addressAction`, `conventionTabRoute`, the route names from `conventionRouteNames`).
- Unchanged: a store making its conventions (store B), the head office, the module off (nothing shown, the till
  included). Checks: `tools/conventions-check.mjs` (the till's three cases, the pages, the Promotions field, the
  labels, the tab's link to the opened view), `tools/store-menu-check.mjs` (the menu, the routes, the Roles keys). No
  browser test yet (after F3).

### The head office, in the front (part F2)

Front commits `4ff4ef2` (the head office) and `b34a59c` (the domains' labels):

- **The promotion form** at the head office, the module on: "Réservée à" (everybody by default, or one convention),
  the list's badge and filter "Toutes / Publiques / Réservées", as at a store making its conventions
  (`conventionFieldShown`: the conventions made here, a head office included since D4). A new promotion goes with its
  stores (`POST /admin/headoffice/promotions`, the reservation in the promotion), an edit by `PUT /promotion/{id}`.
- **The convention page's Promotions tab** at the head office: the promotions reserved to it; a click opens the
  promotion's form on the head office's own Promotions page (`admin-headoffice-promotions`, `promotionFormRoute`
  headOffice), "Nouvelle promotion" a new one already reserved to it; closing goes back to the head office's
  convention page (`conventionTabRoute`, `conventionRouteNames`).
- **The Stores page**: "Conventions : seulement avec la réponse du headoffice" (`conventionRequiresOnline`, S1), a switch in
  the form's first section next to "Le headoffice gère les modèles de tickets" and in the details (saved at once, as the
  loyalty switches), with its help: on, a convention with limits gives its price at that store only when the head
  office answers as the card is set, else public prices and the sale goes on; off, the store counts with what it has.
  Shown with the module on, for a store whose promotions are the head office's or not reported yet.
- **"Données échangées"** (a store): every domain of `DataDomain` named in fr / en / ar (`CONVENTIONS` "Conventions et
  cartes", `TICKET_TEMPLATES`, `CUSTOMERS` were raw codes).
- The three obsolete sentences of `CONVENTION_PROMOTION_HEAD_OFFICE` removed (the code is no longer answered since D4).
- Not built (head office places that could show a convention, left for later): the tickets and returns history at
  the head office (the copies carry the convention card since U1), the overruns page (step 5).
- Checks: `tools/conventions-check.mjs` (the field, the tab and its links, the head office route, the Stores switch,
  the labels against `DataDomain`). No browser test yet.

### The till's reason when the head office does not answer (part F3)

Front commit `eb3321d`. At a store "online only" (S1) with no current answer of the head office, the price answers'
`conventionLimit.code` is `HEAD_OFFICE_UNREACHABLE`: a reason of its own in `libs/convention-limit.js`, never a limit
reached.

- **The sentence** (`pos.convention.limit.unreachable`): fr "Plafonds non vérifiés auprès du headoffice : vente aux prix
  publics", en "Limits not checked with the head office: sale at public prices", ar "تعذّر التحقق من السقوف لدى
  المقر: البيع بالأسعار العامة". The "limit reached" sentences unchanged.
- **Where the cashier sees it**: the card set (the card's toast, its text), each price answer and cart pass on the items
  and payment screens (a warning toast with a wifi-off icon, once per ticket), the card pill (blue, a wifi-off icon, the
  sentence in its tooltip), the card window's line (the sentence, no figure: the store's own count alone would read as
  the network's), a recalled held ticket (said at once) or table ticket (its pill), a reserved promo code refused
  (`promoRefusalSaid`, the limit's sentence; before F3 the L2 codes `USES_PER_DAY_REACHED`… showed raw there). The
  save does not judge the switch (S1): no 409 for it. The event `CONVENTION_LIMIT_REACHED`, reason
  `HEAD_OFFICE_UNREACHABLE`, "plafonds non vérifiés (headoffice injoignable), prix publics".
- **A store not "online only"** whose head office does not answer: N2 (own count, or the day's last figures); the till
  says nothing. A hint was proposed, not built.
- Checks: `tools/conventions-check.mjs` (the rules, each place, the three sentences, their length).

### The script's objects on a new installation (with D3)

`ConventionScriptObjects` (core, every start, a store and a head office): `ix_sales_header_convention_card` (the
counts of a card), `ix_promotion_convention` and `fk_promotion_convention`, the three objects of `db/3.6.0/update.sql`
no entity declares, made when missing with the script's own statements; U1 adds the head office's two
(`ix_ho_ticket_convention_card`, `ix_ho_return_convention_card`), R1 two more led by the date
(`ix_ho_ticket_convention_date`, `ix_ho_return_convention_date`; all four guarded by their table and the new column: nothing at a store, whose old empty `ho_` tables, if any, have no such column; the script adds them there, unused). A new installation runs no script, so before
this bean it never had them (store D). Guarded: nothing happens on a database that has them; each runs on its own; a
failure is one WARN line and the start goes on. Checked live: store D got the three at its start, store B unchanged.
- **Live check** (2026-12-01, SQL Server, the dev head office 888 with `convention.enabled=true` and store D: port 559,
  `pos_store_d`, a new installation, `ownership.promotions=HEAD_OFFICE`, `devenv` instance `store-d`): `D2-SANTE`, 5,000
  cards generated at the head office in 0.7 s (5,002 change rows, every store); store D's pull, 10 pages of 500 in 12.1 s
  (0.4 to 2.3 s a page; the growth's cause is not measured: not the tracking read, which scans either way, see the
  roadmap), the last 2 records 5 s later; 5,000 cards, none with a phone or `exported_at`, the holder's name and employee number of the one
  given; then a card blocked, the convention edited and an unused convention deleted: one pull of 0.2 s, all three
  there (the deleted one gone with its tracking row). Store B (it owns its promotions): no cursor, no record, no
  convention of the head office.

## The Relevé (step 5)

The usage of a convention for a period, read from the tickets (no usage table). The decisions (2026-12-02/03) and the
parts: `docs/roadmap/conventions.md`, "Step 5". B1 is the store's back end, B2 the copies' figures, B3 the head office's
(read from the copies, by card and by store), B4 the Excel files (the Relevé's, the overruns'), F1 + F3 the Relevé tab and its Excel button, F2 the
head office's overruns page and its Excel button, B5 and F4 the convention in the tickets histories (both
applications). Step 5 is complete.

### The figures (part B1, `ConventionFigures`)

One rule, in one place (store, `store.service.ConventionFigures`): the store's Relevé reads it, and B2 copies its
figures up so the head office shows the same millimes.

- **A ticket in the Relevé**: the convention's (`sales_header.convention_id`), sold (`COMPLETED`, `REFUNDED`: never a held
  or cancelled one), with a benefit (`convention_use` not null: a card on a ticket with public lines only is not
  there), completed in the period.
- **A counted line**: a line with a `convention_amount` (L1: a convention line, or every goods line under a reserved
  ticket discount); never the fiscal stamp (`TAX_STAMP`). The amount itself is the limits' figure and is **not** used
  here: it stays for the overruns.
- **Public** = quantity x unit price TTC (the list price). **Paid** = the line's TTC x the ticket's factor
  (`ConventionUsage.ticketFactor`: the ticket discount's percentage, else its amount over the goods, the stamp left
  out); the loyalty points, vouchers and meal tickets are payments and change nothing. **Discount** = public - paid.
  A line capped at the month's amount (L2) counts whole: 100.000 at 20 % with g = 0.5 is public 100, paid 90,
  discount 10 (its limits' amount is 40).
- **Tickets** = the limits' uses: the tickets whose `convention_use` is 1. A full return gives the use back (option B),
  so a ticket returned in full is still listed behind its row, marked "rendu", but no longer counted.
- **Returns**: a `COMPLETED` return takes back, of each counted line, its share by quantity of the public and of the
  paid value, **whatever its date**: it goes back to the period of the sale (as the limits count; a past period can
  still change). A return of public lines only is not listed.
- **Rounding**: exact decimals (each value as it prints, products and shares at 18 places, then 9, then half up to the
  millime, as `Quantities.roundExactSum`), **once per ticket and once per return**, a return as the cumulative amount
  returned after it minus before it: the returns of a ticket returned in full add up to the ticket exactly (1 of 3
  pieces of 10.000: 3.333, 3.334, 3.333). The sums of a row are sums of millimes: exact.

### The Relevé at a store (part B1)

- **The calls** (`ConventionAPI`, the module on: off, no bean, 404; the right `read:admin-conventions`, 403
  `CONVENTION_FORBIDDEN`):
  - `GET /conventions/{id}/statement?from=yyyy-MM-dd&to=yyyy-MM-dd&q=&page=&size=` → `{from, to, content: [row],
    totalElements, totalPages, number, size, totals: {cards, tickets, publicAmount, paidAmount, discountAmount}}`. A row
    (`ConventionStatementRowDTO`, core): `cardId`, `cardNumber`, `holderName` (when the card has one), `tickets`,
    `publicAmount`, `paidAmount`, `discountAmount`, net of the returns; sorted by card number; `q` in the card number and
    the holder's name (contained, case ignored); `size` 20 by default, at most 100; the totals are those of every row
    the search keeps, not of the page.
  - `GET /conventions/{id}/statement/tickets?card=<number>&from=&to=` → `{from, to, cardNumber, holderName, tickets,
    totals}`; a ticket (`ConventionStatementTicketDTO`, core): `salesNumber`, `completedDate`, `status`, `cashier` (the
    ticket's user, else its session's cashier, as the history), `use`, `returnedInFull`, its own `publicAmount`,
    `paidAmount`, `discountAmount`, its `returns` (`returnNumber`, `returnDate`, `publicAmount`, `paidAmount`) and the
    `net...` three; by completed date.
  - **The period** (`ConventionStatementPeriod`, core): two calendar days, both included; none: the current month
    (server's date); one: the month of the other. Refused 400 `CONVENTION_STATEMENT_PERIOD_INVALID` with `reason`
    `FORMAT` (not yyyy-MM-dd), `ORDER` (the end before the start) or `TOO_LONG` (over 366 days, `max`). The tickets by
    `completed_date` in [first day 00:00, the day after the last 00:00).
  - Other refusals: 400 `CONVENTION_STATEMENT_CARD_REQUIRED` (no `card`), 404 `CONVENTION_NOT_FOUND`,
    `CONVENTION_CARD_NOT_FOUND` (unknown, or a card of another convention; the number trimmed and upper-cased), 404
    `CONVENTION_STATEMENT_UNAVAILABLE` where no source exists (none now: a head office answers since B3, below).
    The head office's own parameters (`view`, `store`) are refused at a store: 400
    `CONVENTION_STATEMENT_HEAD_OFFICE_ONLY` (`field`).
- **Where it reads** (`ConventionStatement`, store, a plain bean on every store as `ConventionUsage`: it does nothing
  until the API calls it; the core interface `ConventionStatementSource`, which B3 implements at the head office):
  the period's tickets (`SalesHeaderRepository.conventionStatementTickets`, on the new filtered index), then every line
  of them by ids (`SalesLineRepository.statementLines`, `ix_sales_line_sales_header`, 1,000 ids a query: all the goods
  give the factor), then the returned pieces of the counted lines (`ReturnLineRepository.statementReturns`,
  `ix_return_line_original_sales_line`, in the order the returns were made); the cards' numbers and holders by ids.
  Summed, sorted and paged in Java: a store's period of one convention is small (the head office pages in SQL, B3).
- **The same at every store with the module on**: a store that owns its conventions reads its own tickets; a store
  whose conventions are the head office's reads its own sales only, with the read right A1 gives (its local ids of
  the copied convention and cards).
- **The index** (`db/3.6.0/update.sql`, guarded, and `ConventionScriptObjects` on a new installation):
  `ix_sales_header_convention` (`convention_id`, `completed_date`) INCLUDE (`convention_card_id`, `status`,
  `convention_use`) WHERE `convention_id IS NOT NULL`: only the tickets of a convention are in it (a ticket without one
  costs nothing more to write). sqlcmd needs
  `-I`, as for L1's index.
- **C7 not in 3.6.0**: the row carries an optional `memberNumber`, unused (`NO_CARD` is switched off in this release).
- No configuration key, right, event code or table; nothing at the POS, the engine or the limits.
- Tests: `ConventionFiguresTest` (store: the capped line, payments, counted lines and the stamp, a ticket discount in
  amount and in percentage, a partial return, a full return over two, the thirds, a return of a public line, bulk
  quantities and a float's noise), `ConventionStatementTest` (store, H2, the real JPQL: one row per card, net of a
  partial return and of a full return made the next month, the uses, the totals; nothing of a card without benefit, a
  held or cancelled ticket, another convention, another month; the search, the page and the totals; a card's tickets
  with the cashier, the returns, "rendu", the net), `ConventionStatementPeriodTest` (core), `ConventionAPITest` (the
  rights, the refusals, no source), `ConventionScriptObjectsTest` (the eighth statement).

### The copies' figures (part B2)

The head office's Relevé (part B3) sums figures the store computed, never a second rule: each ticket and return copy of
a card carries its Relevé figures, computed by `ConventionFigures` when the copy is built.

- **What travels** (`TicketCopyDTO`, `ReturnCopyDTO`, core; `NON_NULL`, numbers to the millime):
  `conventionPublicAmount`, `conventionPaidAmount`.
  - A ticket: its figures **as sold** (no return taken off). Only on a ticket with a benefit (`convention_use` set): a
    card without a benefit, and every ticket without a card, travel exactly as before (same JSON, same copy hash). A
    ticket sent again after a full return keeps them (its use alone changes).
  - A return: **what it took back**, its entry among its ticket's COMPLETED returns in the order made (the cumulative
    difference, so a full return nets the ticket to exactly 0; three thirds of 10.000: 3.333, 3.334, 3.333). A later
    return never changes it: a return's copy keeps its hash. None when the ticket had no benefit or the return took
    back no counted line.
- **Where** (`JpaSalesDocumentSource`, store): `ticketCard` from the lines its copy is built of (no query of its own);
  `returnCard` reads the original ticket's lines and the returned pieces of its counted lines
  (`ReturnLineRepository.statementReturns`, as the Relevé). `SalesCopyMapper.CardNames` carries them
  (`withFigures`). `ConventionFigures.line` and `ConventionFigures.piece` give the Relevé and the copies the same inputs.
- **At the head office** (`HoTicket`, `HoReturn`): `convention_public_amount`, `convention_paid_amount`
  (`double precision`, nullable, no default, no backfill), set by `HoSalesCopyMapper` when a copy is received and when
  it is received again (the same row). A copy of an older store, or sent before B2, keeps them empty: no error. The
  stores' card documents of before B2 get them when sent again (on the dev pair: marked PENDING in `hol_sales_copy` by
  SQL, then one SALES_PUSH; nothing in the product).
- **The indexes**: R1's two date-led ones rebuilt with the two figures in INCLUDE, filtered on `convention_code`
  (`db/3.6.0/update.sql` and `ConventionScriptObjects`, the same statements). Guarded on the definition: made when
  missing, dropped and made again when the filter or one of the two figures differs (R1's first form), nothing when it
  has this form: a second run of the script, and every start, change nothing. `sqlcmd -I`.
- **The sum** (B3's rule, R1's): each figure cast to `decimal(38,18)`, summed, rounded to 9 places then half up to the
  millime; the tickets of the period (`completed_date`, COMPLETED or REFUNDED, `convention_use` set) less the COMPLETED
  returns given back to them (`original_completed_date` in the period), each at the store that made it.
- **Checked live (2026-12-03)**: `pos_headoffice` with stores D and E (port 888, 559, 561, the B2 build): the 3.6.0
  script rebuilt the two indexes, its second run and the start left them alone; the card documents sent again (D: 19
  sent, 1 unchanged; E: 10 sent, 2 unchanged: no figure); for December the head office's sums per store, convention and
  card equal each store's Relevé to the millime (D 1,475.600 public / 1,180.480 paid over 11 cards; E 606.900 / 485.520
  and 714.000 / 606.900), the uses too, full returns netting their ticket to 0; R1's month queries seek the rebuilt
  indexes (no lookup).
- Tests: `ConventionStatementTest` (store, H2: the store's Relevé = the copies' sum done as the head office does it,
  per card, returns of the next month and three thirds included; a ticket's copy as sold, again after a full return;
  a return's copy unchanged by later returns; no figure without a benefit; the capped line 100 / 90),
  `SalesCopyMapperTest` (the figures in the JSON; the names alone add no key; the copies without a card keep 2.2.0's and
  3.5.0's JSON and hash), `SalesCopyReceiverTest` (network: a U1 copy then a B2 copy, received twice, the same row and
  values; an older store's copy, columns empty), `HoConventionColumnsTest` (the four columns in Hibernate's form),
  `ConventionScriptObjectsTest` (the definition guard, word for word in the script), `HoConventionOverrunServiceTest`
  (R1's queries with and without the code condition give the same rows, per store and search).

### The Relevé at the head office (part B3)

The same two calls as the store, answered at a head office with the module on (`HoConventionStatement`, headoffice,
`@ConditionalOnInstallation(CONVENTION)`: off, no bean, the API answers 404 as every convention call; the right
`read:admin-conventions`, 403 `CONVENTION_FORBIDDEN`, as A1). The same DTOs, so the front has one shape. It sums the
figures the copies carry (B2) with R1's rule, in SQL, never a second rule.

- **Which tickets**: the copies (`ho_ticket`, `ho_return`) of the stores whose promotions come from the head office
  (`StoreRepository.promotionsFromHeadOfficeIds`: a store that owns its promotions owns its conventions, its copies are
  not read). None (a head office without such a store, or `store=` one that is not among them): an empty page, all
  totals 0, not an error. A ticket: its `convention_code` is the convention's, `completed_date` in the period, `COMPLETED`
  or `REFUNDED`, `convention_use` set; its figures as sold. A return: `COMPLETED`, `original_completed_date` in the period
  (whatever its own date: it goes back to its sale's period, as at the store), less what it took back. Each figure cast to
  `decimal(38,18)`, summed, rounded to 9 places then half up to the millime (R1's sum).
- **`GET /conventions/{id}/statement?from=&to=&view=card|store&store=<id>&q=&page=&size=`** → the store's shape:
  `{from, to, content: [row], totalElements, totalPages, number, size, totals}`.
  - `view=card` (the default; case ignored; another word: 400 `CONVENTION_STATEMENT_VIEW_INVALID`, `field`): a row per
    card number: `cardNumber` (whole), `cardId` and `holderName` when the head office knows the card, `tickets` (the
    uses), `publicAmount`, `paidAmount`, `discountAmount`; sorted by card number; `q` in the card number or the holder's
    name (contained, case ignored). `totals`: `cards`, `tickets`, `publicAmount`, `paidAmount`, `discountAmount`.
  - `view=store`: a row per store: `storeId`, `storeCode`, `storeName` and the same four figures; sorted by store code;
    `q` in the store's code or name. `totals`: `stores` (the rows), `cards` (the distinct cards with a ticket in those
    stores: a card used in two stores counts once), then the same figures.
  - `store=<id>` (both views): one store only.
  - The totals are over every row the filters keep, never the page (`size` 20 by default, at most 100).
- **`GET /conventions/{id}/statement/tickets?card=<number>&store=<id>&from=&to=&page=&size=`**: the tickets behind a row;
  by card (`card`), by store (`store`) or both (the overruns page: card + month + store). At least one of the two (`card`
  missing without a store: 400 `CONVENTION_STATEMENT_CARD_REQUIRED`). A ticket as at the store (`salesNumber`,
  `completedDate`, `status`, `cashier`, `use`, `returnedInFull` "rendu", its figures, its `returns`, the `net...` three)
  with, at the head office, `storeId`, `storeCode`, `storeName`, `limitAmount` (the limits' figure, `convention_amount`)
  on the ticket and on each return. Sorted by completed date; paged in SQL (50 by default, at most 200: a store's month
  may be thousands of tickets; the store's call stays unpaged). `totals` (over every page): `tickets` (the uses),
  `publicAmount`, `paidAmount`, `discountAmount`, `limitAmount`; `cardNumber` / `holderName` and `storeId` /
  `storeCode` / `storeName` at the top when given.
  - **`limitAmount`** equals what the overruns (R1) sum for the same card and period, in total and per store: the
    tickets' `convention_amount` less their returns', by the same rule (`HoConventionStatementTest.limitAmountIsR1s`).
- **The period**: `ConventionStatementPeriod`, the store's class (the current month by default, at most 366 days).
- **A return made in another store** cannot happen today: a return is always of a ticket of its own store
  (`return_header.original_sales_header_id` is NOT NULL, the store looks the ticket up in its own database), and a
  return's copy names its ticket by number only. The Relevé sums by R1's rule anyway, so that day it would show as
  follows: by card, nothing changes (the card's row is the network's: the sale and the return both in it); by store, the
  return is taken off the store that made it (store B's row lower, store A's row as sold), the two totals still equal;
  behind a row, the return is in the sums of its store but under no ticket (the tickets call attaches a return by
  store and number).
- **An older store's copies** (sent before B2, or by a store before 3.6.0): no figures. Their use counts (`tickets`),
  their amounts add 0; the row and the totals say how many with `ticketsWithoutFigures` (only when some), the ticket
  with `figuresMissing: true` (its amounts 0, never "rendu"); `limitAmount` is there when the copy has it (U1). Never an
  error. A store's documents sent again after its upgrade get the figures (B2).
- **At a store** the two head office forms are refused: `view=store` or `store=`, 400
  `CONVENTION_STATEMENT_HEAD_OFFICE_ONLY` (`field` `view` or `store`); `view=card` is accepted (the default).
- **The SQL** (native, `EntityManager`; `ConventionStatementQuery`, core, carries view, store, search, page, size):
  one union of the tickets and the returns, grouped by card (left join `convention_card` for the holder) or by store
  (join `ho_store`), a `having` keeping a group with a ticket or a return with figures, paged with `offset / fetch`; a
  totals query over the same groups. Every query says `convention_code is not null` so SQL Server seeks B2's filtered
  date-led indexes (`ix_ho_ticket_convention_date`, `ix_ho_return_convention_date`); the tickets of one card seek U1's
  card-led ones. Every column of a query has its own name: SQL Server names no expression and Hibernate refuses two
  columns of one name (H2 names them by their text, so only the live check showed it;
  `HoConventionStatementTest.everyColumnNamed`).
- **Measured** in a scratch database at ZEN's size (34 stores, 3.1M tickets, 93k returns, 5 conventions, SANTE 12,750
  tickets a month over 5,000 cards; created and dropped), a month of SANTE, reads per table and time:

  | Call | Every store | Store 5 |
  |---|---|---|
  | by card, totals | ticket 336, return 39 / 21-201 ms | the same reads / 21 ms |
  | by card, page 1 of 20 | + card 88 / 118 ms | + card 80 / 19 ms |
  | by card, last page | + card 20,321 / 270 ms | |
  | by card, holder search (totals) | + card 126 (scan) / 248 ms | |
  | by card, 366 days, totals / page 1 | ticket 4,057, return 414 / 2.3 s / 1.3 s | |
  | by store, totals / page | ticket 336, return 39, store 34 / 126-211 ms | store 2 / 15 ms |
  | by store, the cards count | ticket 336 / 72 ms | |
  | a card's tickets, totals / page / returns | ticket 12, return 3 / 1-8 ms | ticket 6 / 1-6 ms |
  | a store's tickets, totals / page 1 / last page / returns | | ticket 336 / 189 / 1,415, return 507 / 7-18 ms |

  Every plan seeks B2's date-led indexes (a month's SANTE tickets of the whole network: 336 pages) or U1's card-led
  ones; no clustered scan of `ho_ticket` or `ho_return`. The holder search scans `convention_card` (126 pages: its
  `like '%x%'` cannot seek). The last page of the by-card view joins every card before the offset (20k reads, 0.27 s);
  not worth more today.
- **Checked live (2026-12-03)**: `pos_headoffice` with stores D and E (ports 888, 559, 561, B3's build), December: for
  each store and each convention, the head office's Relevé with `store=` equals the store's own to the millime, per
  card, per ticket (use, "rendu", returns, net) and in total (D: D2-SANTE 11 cards, 14 uses, 1,475.600 public / 1,180.480
  paid; E: D2-SANTE 5 cards, 606.900 / 485.520; D4-NEW 1 card, 714.000 / 606.900), and the head office's store tickets
  call gives the same totals; with every store, the by-card total equals the by-store total (D2-SANTE 13 cards, 19 uses,
  2,082.500 / 1,666.000: three cards used in both stores counted once). The first run found the unnamed columns above
  (500 at the head office); fixed and checked again.
- No configuration key, right, event code, table or index.
- Tests: `HoConventionStatementTest` (head office, H2, the real native SQL: by card with the holder and an older
  store's copy; by store, and both totals equal; no store of the head office's promotions: an empty page; a return
  made at another store; the search on card and holder, and on store; paging with the totals over every page; the
  tickets behind a row, by card and by store, with the store, cashier, returns, "rendu", net, a return of the next
  month; `limitAmount` = R1's; the 366-day cap; the bean only with the module; every column named),
  `ConventionStatementRoundTripTest` (network-tests: a store's tickets copied by the real `JpaSalesDocumentSource` and
  received by the real `SalesCopyReceiver`, the head office's Relevé with that store = the store's own, per card, per
  ticket and in total, with other stores' copies at the head office), `ConventionStatementTest` (store: the head office
  forms refused), `ConventionAPITest` (core: `view`, `store`, the tickets' paging and its cap, the refusals),
  `InstallationBeansProofTest` ("decided 159", `HoConventionStatement` on the head office shapes with the module on).

### The Relevé's Excel file (part B4)

Two downloads for the filters on screen, made with the app's POI (`SXSSFWorkbook`, no new library). Each call checks
like its page (A1's right `read:admin-conventions`, 403 `CONVENTION_FORBIDDEN`; with the module off there is no bean, so
404) and answers its refusals in JSON before any byte. Then it writes the file to the response as it is made.

- **`GET /conventions/{id}/statement/export?from=&to=&view=card|store&store=<id>&q=&lang=`** (store and head office;
  `ConventionAPI`, then `ConventionStatementSource.export` and `ConventionStatementExcel`, core). Same parameters and
  refusals as `/statement` (the period: the current month by default, at most 366 days; at a store `view=store` and
  `store=` are refused). File `releve-convention-<code>-<from>-<to>.xlsx` (English: `convention-statement-...`).
  - **Sheet 1** ("Relevé"): the title (convention code and name), then Du / Au (date cells), the view, the store
    ("Tous les magasins" or "CODE — Name"; head office only since the closing pass: a store's file holds its own sales),
    the search ("—" when none), "Exporté le", and the sentence that a past period
    can still change (a later return goes back to its sale's period). Then the view's rows: by card (card, holder, uses,
    public, discount, paid) or by store (store code, store, the same figures). At the head office, a "tickets sans montants"
    column follows (an older store's copies). The **total row** always comes from the page's totals query, never from
    the rows written: it equals the page to the millime even when the file is cut ("Cartes : N", or by store
    "Magasins : N · Cartes : N").
  - **Sheet 2** ("Tickets", also by store): one row per ticket, sorted like the view (card then date, or store code then
    date). Columns: card, holder, store ("CODE — Name", head office only), date and time, number, cashier, use (Oui /
    Non), public, discount, paid, the returns' numbers (", "), public returned, paid returned, "Rendu", net public / net
    discount / net paid, and "Sans montants" (head office). The total row (uses and every sum) appears only when no
    ticket was cut.
- **`GET /admin/headoffice/conventions/overruns/export?month=&conventionId=&storeId=&search=&lang=`** (head office only;
  `HoConventionReportAPI`, `HoConventionOverrunService.export`, `ConventionOverrunExcel`). R1's rows for the same filters
  (a month that is not yyyy-MM: 400 `CONVENTION_OVERRUN_MONTH_INVALID`). File `depassements-conventions-<yyyy-MM>.xlsx`.
  Header block: month, convention, store, search, export date. One row per overrun: convention code and name, card
  (text), holder, the limit (its label), the day (date cell, per-day limits), "Autorisé", "Compté", "Dépassement" (the
  page's words since the closing pass)
  (3-decimal amounts for the monthly amount limit, whole numbers otherwise), and "Part des magasins" in one text column
  (`STORE-D 2 / 40.000 ; STORE-E 1 / 12.000`). Total row: the count of overruns.
- **The cap**: 20,000 rows per sheet. When a sheet has more, a dark red line under its title says so ("Fichier limité à
  20000 lignes : les 20000 premières sur N. Resserrez les filtres pour avoir le reste."); the file never cuts silently.
- **Cells**: amounts are numbers (`#,##0.000`, set to the millime); dates and date-times are date cells (`dd/mm/yyyy`,
  `dd/mm/yyyy hh:mm`); card numbers, ticket numbers and codes are text cells, so a card `00042` stays whole. An empty
  period gives the header block, the headers and a total row of 0.
- **`lang`** = `fr` | `en` | `ar` (a region allowed: `ar-TN`, `en_GB`); missing or unknown means French, never an error.
  The front sends the user's language (F3). Arabic sheets are right to left, with text cells aligned right; numbers and
  dates keep their formats (Western digits). The file name follows the language (French name for Arabic).
  - **Checked in Excel** (2026-12-03, `releve-ar.xlsx` of `ConventionStatementExcelTest`, opened and printed to PDF):
    both sheets right to left, the Arabic labels, the dates as dates (`01/01/2026`, `03/12/2026 09:00`), the amounts as
    numbers (`100.000`, total `400.000`). The first look found two things, fixed the same day: Latin text (codes, names)
    sat on the left of right-to-left cells (the text styles are now aligned right in Arabic), and the count labels read
    badly ("البطاقات: 4" now).
- **The labels** of every export language live in one class, `ExportLabels` (core `utils`: `lang(String)`,
  `get`, `format`; an unknown key is a programming error). `ExcelSheets` (core `utils`) holds the workbook, its styles and
  cell helpers. Both are meant for the other back-end exports later; those are not translated yet.
- **Streaming**: the checks and the reading build the workbook first (POI keeps 100 rows in memory and writes the rest to
  temporary files, removed on close). Then `workbook.write` zips straight to the response; the call returns no body. At a
  store the period is read once (a store's period is small, as for B1). At the head office the rows are read by pages of
  1,000 (the page's SQL). The tickets come from one streamed query that joins their returns
  (`HoConventionStatement.exportTickets`: the first 20,000 tickets in a derived table, left joined to `ho_return`), so no
  second query runs while the stream is open (the SQL Server driver would load the rest of it into memory). The overruns
  are read by pages of 1,000.
- **A failure while writing** goes to the log with the file name, the convention id, every filter (from, to, view,
  store, q, lang; for the overruns: month, conventionId, storeId, search, lang) and the user, and says whether it came
  "before any byte" (then 500 in JSON) or "after its first bytes" (the download is cut; nothing more can be sent).
- **Measured**: the writer alone, 20,000 rows + 20,000 tickets (a head office file, every column), 0.75 to 1.4 s,
  1.7 MB (`ConventionStatementExcelTest.twentyThousand`). The head office's new SQL in a scratch database at ZEN's size
  (B3's: 34 stores, 3.1M tickets, SANTE 12,750 a month; created and dropped), reads and time with the rows sent:

  | Query | Reads | Time |
  |---|---|---|
  | tickets count, a month / 366 days | ticket 336 / 4,057 | 34 / 353 ms |
  | tickets by card or by store, a month (12,750) | ticket 39,454, card 373, return 2,719 | 424-464 ms |
  | tickets by store, a month, one store | ticket 2,641, card 3,055, return 507 | 148 ms |
  | tickets by card or by store, 366 days, first 20,000 | ticket 479,423, card 373, return 2,719 | 1.6 s |
  | tickets by card, 366 days, card search | ticket 479,291 | 685 ms |

  Every plan seeks B2's date-led index. The ticket reads above the count's come from looking up the cashier columns
  that index does not include. With every store, `ho_return` (36 MB) and `convention_card` are scanned once and hashed.
  A year's file is a rare call: not worth an index today.
- No configuration key, right, event code, table or index.
- Tests: `ExportLabelsTest` (the language rule, every label in three languages), `ConventionStatementExcelTest` (20,000
  rows: no cut line, the totals, time and size; over the cap: the line on both sheets, sheet 1's total still every row's,
  no tickets total; Arabic: right to left, labels, a date a date), `ConventionAPITest` (the file's name and headers, its
  total = the page's, the card `00042` a text cell, `lang` unknown → French, `ar-TN` → right to left, view and store
  passed, the 400s, 404, 403, 500 before any byte), `ConventionStatementTest` (store: the file's totals = the API's to
  the millime, its tickets, the search), `HoConventionStatementTest` (head office, the real SQL: by card
  and by store, sheet 1 = the page, by card total = by store total, one store, the cap with its lines, the search, an
  empty period, the overruns' file = R1's rows with each store's share; every column named),
  `HoConventionReportAPITest` (the overruns' file: 403, name and headers, `lang` unknown → French, 400, 500 before any
  byte).

### The Relevé tab and its Excel button (parts F1 and F3, front)

The convention's page has a fourth tab, "Relevé" (`ZSRetail-Front/src/views/admin/conventions/ConventionStatementTab.vue`;
its rules in `src/libs/convention-statement.js`; the calls `getStatement`, `getStatementTickets` and `downloadStatement`
in `src/libs/conventions.js`). It appears on every saved convention, NO_CARD included, at a store and at a head office
(`TABS` in `src/libs/convention-form.js`). The page itself needs `read:admin-conventions` and the module on (its routes
and menu entry), as for the back end. A store whose conventions are the head office's shows its own sales.

- **The period**: Du / Au (the app's date field), the current month by default, buttons "Ce mois" and "Mois
  précédent". The screen checks the server's rule before any call: both days given, the end not before the start, at
  most 366 days. It then shows its own warning and asks nothing. A refusal from the server shows its text
  (`serverErrors.CONVENTION_STATEMENT_*`, the five codes in fr / en / ar).
- **The views**: by card everywhere. At a head office, a switch "Par carte" / "Par magasin" and a store filter ("Tous
  les magasins", or one of the stores taking its promotions: `ownership.PROMOTIONS = HEAD_OFFICE` in
  `GET /admin/headoffice/stores`). A store never sends `view` or `store` (it would answer 400
  `CONVENTION_STATEMENT_HEAD_OFFICE_ONLY`). The search covers the card or the holder (by store: the store's code or
  name), sent 300 ms after the last key.
- **The rows**: by card, the card number whole and the holder; by store, the code and the name. Then tickets (the limits'
  uses), public price, discount and paid, all net of the returns, with 3 decimals. At a head office, a row with an older
  store's copies says "N sans montants". The figures above the table and the **total row** come from the call's
  `totals` (every row kept, never the page's sum); pages of 10 to 100. A line at the top says a past period can still
  change. An empty period shows an empty state that names the period; an empty search offers to clear it.
- **The tickets behind a row**: a click opens a wide window (`size="xl"`, scrollable), never a small popup. Its header
  shows the row (card and holder, or store), the period and the row's totals. Each ticket shows its date, number,
  store (head office), card (by store), cashier, use, paid with the public price under it, the returns (number, date,
  − paid), and net public, net discount and net paid. A ticket returned in full is greyed and marked "Rendu"; an older
  store's copy is marked "Sans montants". The call is `/statement/tickets`: by card, the card whole (at a head office
  with a store chosen, that store too, so the tickets match the row); by store, the row's store. At a head office it is
  paged by 50; a store answers whole.
- **The Excel button** (F3): `GET /conventions/{id}/statement/export` with exactly the filters and the view on screen
  (`exportParams`: the page's parameters without page and size) and `lang`, the screen's language (fr, en, ar; any other
  French). The file is downloaded as a blob through the app's API client (the user's session, as the cards' export) and
  saved under the server's name (`Content-Disposition`). The button spins and is disabled while the file comes. A
  refusal (JSON before any byte) is read from the blob and shown with its text, and nothing is saved; an answer typed
  JSON is never saved as a file either.
- **Labels**: `admin.conventions.statement.*` and `admin.conventions.page.tabs.statement` in fr / en / ar. Numbers, codes
  and dates are written left to right inside the Arabic page.
- **Checks**: `tools/conventions-check.mjs`. It covers the tabs, the current month, the 366-day rule (a whole leap year
  allowed, 367 days refused), each call's parameters at a store and at a head office (the card's leading zeros kept),
  the export's parameters and language, the stores kept, that a JSON answer is never saved, the labels the tab builds,
  and the five refusal codes, read from the back end's Java, in three languages.
- **Not checked on screen yet**: no instance ran when it was built (2026-12-03). The screen tests (a store and a head
  office, one file each, the tab in Arabic) come after.
- **Since F2** the tickets window is one component, `ConventionTicketsWindow.vue`, shared with the overruns page (below);
  the tab gives it the row's query (`ticketsQuery`), and the window adds the page at a head office (`pagedTickets`).

### The overruns page and its Excel button (part F2, front)

A head office page only: "Dépassements" (`ZSRetail-Front/src/views/admin/conventions/ConventionOverruns.vue`; its rules
in `src/libs/convention-overruns.js`; the calls `listOverruns`, `countOverruns` and `downloadOverruns` in
`src/libs/conventions.js`). Route `admin-headoffice-convention-overruns` (`/headoffice/conventions/overruns`), no store
twin; `read:admin-conventions` and the module on (`byConvention`, `meta.conventions`), as the back end's
`HoConventionReportAPI`. The menu entry is in Catalogue just after "Conventions"; the module off, the menu hides it as it
hides Conventions.

- **The filters**: the month (the current one at once; previous / next, never past the current month, and "Ce mois";
  its name in the screen's language), a convention ("Toutes les conventions" or one, every state), a store (the stores
  taking the head office's promotions, as the Relevé) and a search on the card or the holder (300 ms after the last
  key). They are exactly `GET /admin/headoffice/conventions/overruns`'s parameters (`overrunsParams`: month,
  conventionId, storeId, search trimmed, page from 0, size at most 100).
- **The page**: one sentence says what an overrun is (stores sold while the head office could not be asked, and a card
  went over a limit). A row: the convention (code and name), the card whole and its holder, the limit (its kind, with
  its day for a per-day limit, its month otherwise), the limit's value, the counted figure, the excess (red, "+"),
  and each store's share (its code, uses and amount). An amount limit's figures have 3 decimals; the others are counts
  of uses. An empty month names the month; with filters, the empty state offers to clear them. A refusal shows its
  text (`serverErrors.CONVENTION_OVERRUN_MONTH_INVALID` translated).
- **The tickets behind a row**: the Relevé's window (`ConventionTicketsWindow.vue`) and the Relevé's call
  (`/conventions/{id}/statement/tickets`, `overrunTicketsQuery`): the row's card over the row's day (a per-day limit)
  or its month, every store (no store parameter: the store column says who sold what), by 50. For an amount limit the
  window adds the "Compté (limite)" column and figure: the ticket's `limitAmount` net of its returns' (`netLimitAmount`).
- **The Excel button**: `GET .../overruns/export` with exactly the filters on screen (never the page) and `lang`, the
  screen's (`overrunsExportParams`), through the Relevé's helper (`downloadExport`): busy while the file comes, a
  refusal shown as sent and nothing saved, a JSON answer never saved. Name when the answer gives none: the server's
  pattern (`depassements-conventions-<yyyy-MM>.xlsx`, `convention-overruns-<yyyy-MM>.xlsx` in English).
- **The count** (`/overruns/count` for the current month): a warning line on the Conventions list at a head office,
  only when it is above 0 ("N dépassements de convention en décembre 2026", a link to the page). Not on the menu entry:
  the horizontal menu's links carry no badge in `@core`, and a badge there would need a call after login and a refresh
  inside a closed dropdown.
- **Labels**: `admin.conventions.overruns.*` (30 keys, two plural forms of the count), `statement.figures.limit` and
  `statement.ticketColumns.limit`, in fr / en / ar.
- **Checks**: `tools/conventions-check.mjs` (the month helpers across a year and a leap February, the month in three
  languages, the list's and the export's parameters and language, the tickets' query, the limits read from
  `HoConventionOverrunService.java`, the stores' share, the page's calls, the count on the list, the labels in three
  languages, the one download helper and the one tickets window) and `tools/headoffice-menu-check.mjs` (the route, its
  guard and keys, no store twin, the entry just after Conventions).
- **Not checked on screen yet** (2026-12-03, no instance running).

### The convention in the histories (parts B5 and F4)

The tickets histories and the return details of both applications show the convention a ticket was sold under, and
the tickets histories filter on it. All of it only with the module on: off, the choices are empty, the filter is
ignored and the details carry no convention field; the front hides the filter (its choices not even loaded) and the
lines. The store's C5 detail line is hidden with the module off too since F4.

**At the head office** (B5). The copies carry `convention_code` and `convention_card_number` (U1), never an id, so the
filter is by code:
- `GET /admin/headoffice/tickets?conventionCode=` (missing or blank: every ticket, the query of before). With a code,
  `HoTicketRepository.searchByConvention`, `t.conventionCode = :conventionCode` and the other filters as `search`
  (a separate query: `(:x = '' or col = :x)` would never seek the index). Sorted by sale date then id, newest first.
- The index `ix_ho_ticket_convention_history` on `ho_ticket` (`convention_code`, `sales_date`) INCLUDE (`store_id`,
  `status`, `session_number`, `sales_number`) `WHERE convention_code IS NOT NULL` (the 3.6.0 script, guarded on its
  definition; the same statement in `ConventionScriptObjects`, the ninth). Measured on a copy of ZEN's size (3.1M
  tickets) on H1's indexes alone: a code without tickets read 9,528,383 pages (10.5 s), `SANTE`'s page 644 and its count
  31,634. With the index: the absent code 3 reads, the page 34, the whole count 1,592 (108 ms), a month and a store 37;
  the list without a convention unchanged (41). 24.8 MB, built in 1 s.
- `GET /admin/headoffice/convention-options`: `[{code, name}]` of the head office's conventions by code (every state:
  an old ticket's convention may be expired), for the select. It answers with the history's access, not
  `read:admin-conventions`: a user who sees the history may filter it.
- The ticket detail (`/admin/headoffice/tickets/{id}`) and the return detail (`/returns/{id}`, in `returnHeader`) give
  `conventionCode`, `conventionName` (the head office's convention of that code; a store's own convention, unknown at
  the head office: null, the front shows the code) and `conventionCardMasked` ("•••" and the last digits,
  `ConventionNumbers.masked`, as the store). `HoHistoryConventions` (head office only) answers both; nothing without a
  code.

**At a store** (B5, parity). The tickets carry `convention_id`:
- `GET /sales-header/history?conventionId=` and `/history/export` (the same `ofConvention` specification, so the Excel
  file is the page's): blank, `all` or not a number is no filter.
- `GET /sales-header/history/conventions`: `[{id, code, name}]` by code, the store's conventions (its own and the head
  office's copies), every state; the history's access.
- The return details (`/return-header/{id}/details`, in `returnHeader`) give the original ticket's convention and
  masked card (`ConventionResolver.putTicketConvention`, the ticket detail's since C5).

**The front** (F4, `src/libs/convention-history.js`, its pure rules checked by `tools/conventions-check.mjs`):
- The "Convention" select on the head office's "Historique des tickets" (`HeadOfficeTicketsHistory.vue`, sends
  `conventionCode`) and the store's (`TicketsHistory.vue`, sends `conventionId` from `listParams`, so the list and the
  Excel export alike): "Toutes les conventions" first (sends nothing), then "CODE — Name". It counts in the active
  filters and is cleared by the reset.
- The detail's line (`conventionLine`): the name, else the code, and the masked card as sent; on the two ticket details
  and the two return details (`HeadOfficeReturns.vue`, `ReturnsManagement.vue`, after the original ticket).
- Labels: `admin.ticketsHistory.convention`, `admin.ticketsHistory.allConventions`,
  `admin.returnsManagement.modal.convention`, in fr / en / ar.
- The filter is on the tickets only: the returns' pages have none (a return's convention is its ticket's).

## Accepted payment methods (ZEN, 3.6.0)

A convention may list the payment methods its tickets are paid with ("Modes de paiement acceptés"). Empty, the default
and every convention of before: every method, as before. Filled: every payment line of a ticket carrying a card of that
convention must be a listed method, a mixed payment included. A ticket without a card is never touched.

**Stored by code, not id** (the copies down carry no store id): the child table `convention_payment_method`
(`convention_id`, `payment_method_code` nvarchar(255), primary key on both, foreign key to `convention`), in
`db/3.6.0/update.sql` in Hibernate's exact form (`ConventionTableTest`), on a store and a head office. The entity's
`Convention.acceptedPaymentMethodCodes`, an `@ElementCollection` read eagerly (`@BatchSize(100)`: the store's copy
down compares a convention outside a transaction). `core.convention.ConventionPaymentMethods` holds the rules:
- codes compared **trimmed and case ignored** (`ESP` = ` esp `); the list deduplicated the same way, the first spelling
  kept, sorted;
- `accepts(list, code)`: true when the list is empty, else the code is in it.

**The form and the API** (`ConventionAPI`, `ConventionService`):
- `acceptedPaymentMethodCodes` (a list of codes) joins the form of `POST` / `PUT /conventions/{id}` and the row. Missing
  or empty: every method. A code over 255 characters: `CONVENTION_TOO_LONG` (`field` `acceptedPaymentMethodCodes`,
  `max` 255). The same list in another order or another case changes nothing (no event, `updated_by` kept); a change
  is in `CONVENTION_UPDATED`'s description ("Modes de paiement acceptés": the codes, comma-separated).
- `GET /conventions/payment-method-choices` (`read:admin-conventions`): `[{code, name, source}]`, for the form's
  checkboxes. First the installation's own active `payment_method` rows by display order then name (`METHOD`). At a
  head office, then the codes found in the stores' tickets that no own row has (`STORES`, the latest name seen;
  `HoConventionPaymentMethodSource`): a walk of the distinct codes of `ho_ticket_payment`, one seek each on the new
  index `ix_ho_ticket_payment_method` (`payment_method_code`), at most 500, never a GROUP BY over the payments (3.4M
  rows at ZEN). 3.14.0: a code a method of the head office had before (`payment-methods-head-office.md`, "The old codes") is that
  method, never a `STORES` row. It is left out, unless an active store manages its own payment methods: such a store still has the
  old code, so the row is there as `OLD_CODE`, `name` the method's, shown "ancien code de ...". A convention may hold both codes: the
  head office keeps the old one by itself when the code changes, while such a store exists ("Both codes in a convention", same file).
  The parameter is cast to `varchar(255)`, the column's type, so the index is sought, not scanned. The
  index: in the 3.6.0 script (guarded by its table, its column and its name) and in `HoTicketPayment`'s `@Index`.
- **A typed code** (head office only, Zein's decision: a new customer has no ticket yet): the form adds any code typed
  as it is, with the hint that it must match the method's code in the stores exactly.
- At a store that takes its conventions from the head office the form is read-only (as every field: 409
  `CONVENTION_OWNED_BY_HEAD_OFFICE`).

**The copy down** (D1 / D2): `ConventionCopyDTO.acceptedPaymentMethodCodes` (sorted). The store keeps the list as
received (normalised before its "changed?" comparison, so the same list again writes nothing). A code the store does
not know stays in the list: its form shows it "code inconnu ici", and the restriction still applies (that code's
payments cannot exist there, so the other listed methods only).

**The sale's save** (`store.service.ConventionPaymentMethodCheck`, called by `SalesHeaderService` right after
`ConventionSaleCheck`, before anything is written): `POST /sales-header/process-sale`, the held ticket paid
(`/complete-pending/{id}`) and the split payment of a held table ticket (`/split-and-pay/{id}`: each part's payments,
against the part's convention). The held saves (`/save-pending`, `/update-pending/{id}`) carry no payment and are not
judged. **The admin's correction of a saved ticket's method** (`POST /sales-header/{id}/change-payment-method`, behind
`ENABLE_PAYMENT_METHOD_CHANGE`, off by default) is judged too since 2026-12-04: the new method against the ticket's
stored convention (`sales_header.convention_id`), after the change's own checks and before anything is written; a
ticket without convention (no query) or a convention with an empty list changes as before (`ConventionPaymentMethodChangeTest`;
the page's toast shows the refusal through `errorText`). With a card whose convention lists methods, each payment line's
method is read; the first one not listed refuses the whole ticket:

| Status | Code | Params |
|---|---|---|
| 409 | `CONVENTION_SALE_PAYMENT_METHOD` | `conventionCode`, `conventionName`, `paymentMethodCode`, `paymentMethodName` |

- No card, or the module off (`ConventionSaleCheck`'s none): no query. An empty list: one query (the codes, on their
  primary key), nothing else.
- **Loyalty points are always accepted** (Zein's decision A, 2026-12-04): points are no payment line, the list never
  restricts them, whatever it holds.
- Returns, limits, the Relevé and loyalty are unchanged; no new event (the refused sale is the refusals' of before).
- **A renamed code**: the list holds codes. A store admin who changes a payment method's code (`ESP` to `CASH`) leaves
  every convention listing the old code refusing that method until the convention's list is corrected (at the head
  office for its conventions); a code changed by the head office is followed by its conventions. Choose the codes once; the head office's form shows the stores' codes it has seen.

**The till** (`Payment.vue`, `src/libs/convention-card.js`): the till card's answer (`GET /conventions/till-card`, C1)
gains `acceptedPaymentMethodCodes` (sorted; empty: every method), kept on the card (`cardOf`).
`paymentMethodAccepted(card, method)` (trimmed, case ignored, as the server) drives the methods list:
- a method not accepted stays shown, greyed (`payment-class-item--refused`), and a tap shows "Ce mode de paiement n'est
  pas accepté pour la convention {name}." (`pos.convention.paymentMethodRefused`) and adds no line;
- the automatic cash line (the payment screen's opening line, the keypad's amount without a method chosen) is skipped
  when cash is not accepted: the cashier chooses the method;
- the card is only set on the items screen and the payment lines are the payment screen's own, so a card set after a
  payment line is not a case on screen (the save would refuse it anyway);
- a card removed before the payment: no card, no restriction.
- The save's refusal shows `serverErrors.CONVENTION_SALE_PAYMENT_METHOD` (fr / en / ar), the split payment's window
  too (its `errorText`), with nothing else built there.

**The admin form** (`ConventionInfoTab.vue`, `src/libs/convention-form.js`): the "Modes de paiement acceptés" section,
a checkbox per choice (the methods, then the stores' codes at a head office, then the list's codes found in no choice:
"code saisi" at the head office, "code inconnu ici" at a store), "Tous les modes de paiement" when none is ticked, and
at the head office an input to add a typed code (at most 255). Labels `admin.conventions.form.paymentMethods.*`,
`admin.conventions.form.sections.paymentMethods`, `admin.conventions.form.fields.acceptedPaymentMethodCodes`, in fr / en
/ ar; the pure rules checked by `tools/conventions-check.mjs`.

## Tests

- Accepted payment methods (ZEN): `ConventionPaymentMethodsTest` (core: the rule, the list normalised, created,
  changed, the same list again writes nothing, too long, the copy, the event's description, the choices' order);
  `ConventionTableTest` (the child table and its foreign key, word for word the script's); `HoHistoryIndexesTest`
  (`ix_ho_ticket_payment_method`); `ConventionDownHandlerTest.acceptedPaymentMethods` (store: received, an unknown code
  kept, the same copy again writes nothing, changed, emptied); `ConventionPaymentMethodSaleTest` (store, the sale's save:
  no convention (no query), empty list, accepted (case ignored), refused (the params, nothing written), mixed payment,
  the module off, the held ticket paid, the split payment). Front: `tools/conventions-check.mjs`.
- Step 5, B5 and the `NO_CARD` switch-off: `ConsolidatedSalesServiceTest` (head office: `ticketsOfOneConvention`, the
  code passed to `searchByConvention` and no other query; `conventionOnTheDetails`, the ticket and the return, a
  store's own code without a name, nothing with the module off; `conventionOptions`); `TicketConventionTest` (store:
  `returnDetail`, `historyConventions`); `TicketsHistoryExportTest.conventionFilter` (the list and the export filter
  alike; blank, `all` and a word are no filter); `ConventionScriptObjectsTest` (the ninth statement, word for word the
  script's, after `ho_ticket.convention_code`); `ConventionServiceTest.noCardSwitchedOff` (creation and change refused
  with the field, a saved `NO_CARD` kept on edit and changed to cards); the tests needing a `NO_CARD` convention make
  it through `ConventionTestBed.createNoCard` (persisted directly, no event); `InstallationBeansProofTest`: "decided
  160", `HoHistoryConventions` on every head office shape. Front: `tools/conventions-check.mjs` (the filter's rules and
  parameters against the Java names, the pages, the four details, the labels, `recognitionChoices`, the refusal's field
  and its sentence in fr / en / ar).

- Step 6, D1: `HoConventionServiceTest` (head office: the real services and repositories over H2, `ConventionTestBed`,
  their hooks given to the real `HoConventionService`, the real `CopiesDownFeed` over `InMemoryDownTables`): each change
  of the table above by record code, the copies' fields, no phone and no `exported_at`, one sequence update per bulk,
  the backfill's order, the domain answered empty, 5,000 cards in 10 pages; `CopiesDownFeedTest`
  (`fiveThousandCardsInOneUpdate`, `conventionsBackfillByChunks`: 11 updates for 5,002 records, the same rows as one
  `recordChange` each); `ConventionsDomainTest` (core: no key, not an ownership domain, before `PROMOTIONS`);
  `InstallationBeansProofTest`: "decided 149", `HoConventionService` on every head office shape (module on or off),
  none on a store.
- Step 6, D2: `ConventionDownHandlerTest` (store: the real handler, repositories and `DownRecordLog` over H2, the new
  cards by `ConventionCardBatchInsert`'s statement on the session's connection): a convention created and updated (its
  counter untouched), a card created and updated (no phone, no `exported_at`), a card waiting for its convention then
  applied by the same cycle's retry, the two clashes (the local rows untouched, the page going on), the local
  conventions suspended, the removals (deleted, suspended for a ticket or a card, a local code left alone), a removed
  card blocked, a page of 500 in one batch and the same page twice unchanged, a page refused then saved record by
  record, no event; `CopiesDownPullerTest.conventionsFirstWithTheirPageSize`; `InstallationBeansProofTest`: "decided
  150", `ConventionDownHandler` only in the shapes whose promotions are the head office's (`zen-store`, the Happyness
  stores from scratch, "store, promotions from the head office, conventions on"), none on store B or C.
- Step 6, U1: `SalesCopyMapperTest` (store: `withoutConventionAsBefore`, the JSON and hash of before for a ticket and
  a return without a card; `ticketWithCard`, `cardWithoutBenefit`, `returnWithCard` (whole, half, 0.3: the unrounded
  share), `returnOfPublicLinesOnly`, `olderHeadOffice`: a strict mapper reads a copy with fields it does not know);
  `SalesCopyCardNamesTest` (store: one query by the card's id, none without a card, a card not found);
  `SalesCopyReceiverTest` (network-tests: `conventionCopiesArrive` store mapper, wire and receiver; `olderStoreCopyAccepted`;
  `sentAgainGetsTheNewValues`); `SalesCopyRoundTripTest.conventionTicketAndItsUseGivenBack` (the real push, HTTP client
  and receiver: the use given back replaces the use, one row); `HoConventionColumnsTest` (head office: the script's
  columns are Hibernate's, nvarchar for the codes, each guarded; the two filtered indexes); `ConventionScriptObjectsTest`
  (the five statements). After U1: `ConventionCopyAmountsTest` (store: the head office's millime is the store's: 1 of 3,
  a half-millime tie, 20,000 random tickets).
- Step 6, U2: `EarlyRunPlanTest` (one sale, covered, two sales 20 s apart, a sale after a run, many sales in a minute,
  a late start covering, the longest wait, not scheduled); `LinkJobSchedulerTest` (`runSoon`: false before the start
  and after the stop, never blocking, the run on ho-link-1 and recorded; two runs the spacing apart, not three; a job
  throwing recorded as ERROR); `ConventionEarlyPushTest` (a limit asks once after the commit and nothing before; no
  limit, no card, no benefit, a rollback, the link not ONLINE, not linked: nothing; every failure swallowed; no
  transaction: at once); `ConventionUsageSaveTest.earlyPushFailureNeverReachesTheSale` (the real save: a failing early
  push leaves the sale saved and counted); `InstallationBeansProofTest` "decided 151", `ConventionEarlyPush` only in
  the shapes whose promotions are the head office's.
- Step 6, N1: `HoConventionUsageServiceTest` (head office, H2 with the real repositories and their native queries):
  the other stores only (the asking store, a `LOCAL` owner and a store that has not reported left out; a `LOCAL` store
  asking gets the others), no other store, a full return, a partial return, a return in the next month (given back to
  November, nothing taken from December), the statuses (`COMPLETED` and `REFUNDED` tickets, `COMPLETED` returns), another
  card or code, the day and month edges (30 Nov 23:59:59.999, 1 Dec 00:00, 31 Dec, 1 Jan), the half-millime tie of A2
  (69.287), not found (convention, card, a card of another convention), a blocked card and a suspended convention,
  the parameters required, read only; `HeadOfficeConventionAPITest` (the principal, the JSON of a found and of a not
  found answer, 400 for a day that is not a date or a missing parameter); `ConventionCopyAmountsTest` now through
  `Quantities.roundExactSum`; `InstallationBeansProofTest` "decided 153" (the two beans on every head office shape) and
  both proof records with `configs/dev/store-e.properties`.
- Step 6, N2: `ConventionNetworkCountsTest` (13: an answer kept on the store's day; the 30 s reuse; no answer with
  nothing received that day: own count only, marked; a failure after an answer the same day: figures and statuses
  kept, marked with the last answer's time; a failure kept 30 s; the link not `ONLINE`: no question; back `ONLINE`; a
  new day starts empty and asks again; not found; a 400 or a client that throws; no limit; the stricter status kept
  through a reuse and a failure, replaced by a new answer; the bean's condition); `ConventionNetworkUsageTest` (15:
  the sum with the other stores; the decimal sum; each limit reached by the network: uses per day, per month, amount;
  no answer; the card window asking, reusing, refusing by the stricter status (the store's card untouched, never
  saved), kept after the head office stops, no question without a limit, not `ONLINE`, at a store owning its
  conventions; the save's recount on the kept figures, never a call); `HeadOfficeClientConventionTest` (5: the path,
  the parameters and the key headers; a 5xx; the 1 s / 2 s transport; a head office that accepts and never answers
  left after 2 s; a timeout is OFFLINE, never thrown). Step 4's tests unchanged. `InstallationBeansProofTest`
  "decided 154" and its record (the bean at every store whose promotions are the head office's, never store B's shape).
- Step 6, S1: `ConventionOnlineOnlyTest` (12, the real engine: off = N2; on with an answer, also minutes later; on with
  "no answer today", with "last answer at ...", the link not `ONLINE` after an answer (and back), nothing kept: public,
  `HEAD_OFFICE_UNREACHABLE`, the card kept, no refusal, the cart pass counting nothing; a limit reached first; a
  convention without a limit; a store owning its conventions; the promo code's reason; the card window 200 and
  accepted; the save keeping the price on the kept figures, never a call); `ConventionRequiresOnlineTest` (5, through
  `HeartbeatJob` and the client: saved in `hol_link_right` when received, not written again; kept after a restart with
  the head office unreachable; an older head office without the field; a field the store does not know; the bean's
  condition); `HeadOfficeHeartbeatAPITest` (the field in the answer, false for null, sent to an older store too; the
  answer's keys); `StoreServiceTest` (off by default, set on create and update, kept when absent).
  `InstallationBeansProofTest` "decided 155". N2's and step 4's tests unchanged.
- Step 6, R1: `HoConventionOverrunServiceTest` (14, H2 with the real native SQL: each limit passed and exactly at it;
  A2's half millime in the network (69.287 over 69.286, 0.001); a full return bringing the uses under; a partial return
  bringing the amount under (300.000) or not (300.001); a return in the next month given back to the sale's; a return at
  another store (its part negative); a LOCAL store and one that has not reported ignored; a convention without limits;
  the order, paging and count; the filters (convention, store, card number, holder, `%` as text); the month default and
  400; every result column named); `HoConventionReportAPITest` (403 without the right, nothing computed; the page and
  the count; 400; only with the module on); `ConventionScriptObjectsTest` (the seven statements, the two new ones the
  script's, filtered). `InstallationBeansProofTest` "decided 157". The decimal rule proved on SQL Server (above).
- `ConventionServiceTest` (core): the rules above over the real repositories and their JPQL (`ConventionTestBed`:
  Hibernate over H2 with core's entities, the event log in memory): the code and its uniqueness, the code fixed, the
  texts, the dates, the limits, recognition / prefix / digits and their lock with a card, suspend / reactivate, delete
  only without a card, 409, the list (counts, the state filter and its boundary days, search, pages), the events'
  sentences.
- `ConventionCardsTest` (core): the generation (prefix, digits, the counter, each kind of number skipped, 1 to 5,000,
  5,000 in one run, all or nothing when the digits run out, two generations at the same moment in two sessions: no
  number twice, a number taken meanwhile: 409), which conventions take cards, a card by hand and each refusal, block /
  unblock (the unchanged left alone, a card of another convention refusing the call), the holder (the phone never in
  an event), 409, the list and its filters.
- `ConventionCardExcelTest` (core, no database): the header in French and English (variants, any order, extra columns,
  an export read back), each whole-file refusal (empty, a .csv, an old .xls, no header, the header only, over 2 MB,
  over 5,000 lines; 5,000 accepted), the cells (12345, 1.2345E4, an EAN-13, 16 digits marked, a formula, a text
  1.2345E4, Arabic, accents, a phone typed as a number), the export's columns and text cells, the template.
- `ConventionCardImportTest` (core, H2): every refusal reason in one file with the good lines kept and their holders
  (Arabic, accents, none), the event; the same file again (all `CARD_TAKEN`) and a generation after it (skips); which
  conventions, 404, 409, the wrong files without an event; 5,000 lines; the export (columns, the active cards by
  default, never the phone, `exported_at` stamped and the first export kept, "never exported" twice: the second
  empty, `all`, `BLOCKED`, the events).
- `ConventionAPITest` (core): standalone MockMvc over the real API and services: 403 per right, each refusal's status,
  code and params, 404, 409, the fields of a form that are ignored, the JSON (dates as text), the card endpoints, the
  template, the multipart import, the export's file and headers (a reader gets 403); the five beans only with
  `convention.enabled=true` (false, blank, a wrong value, no line: none).
- `ZZDataInitializerRolesTest.conventionRightsGivenToAdmin`; `ConventionKeyTest`, `AppConfigAPITest` (B1);
  `ConventionTableTest` (B2).
- Step 2, B1: `PromotionReservedTest`, `PromotionConventionColumnTest`, F1 `PromotionConventionFilterTest` (core), `HoPromotionServiceTest`
  (`reservedNeverDown`, `reservedRefusedAtHeadOffice`), `PromotionDownHandlerTest.neverReserved`
  (`docs/modules/promotion.md`, "Réservée à").
- `InstallationBeansProofTest` (network-tests): "decided 148" (step 3, C1: `ConventionTillAPI` in the two store
  shapes); the shapes "store, conventions on", "head office, conventions on", "store, promotions from the head office,
  conventions on" (the beans are there: the reads stay).
- Step 3, C1: `ConventionNumbersTest` (core: the masked number, the loyalty range), `ConventionServiceTest.prefixInTheLoyaltyRange`,
  `ConventionCardsTest.loyaltyRange`, `ConventionCardImportTest.loyaltyRange`; `ConventionTillAPITest` (store: accepted,
  each refusal with its code, sentence and values, the server's date, no number, one query per call);
  `HeldTicketCardTest` (store: the two held lists with and without a card, one query per list, none without a card
  or with the module off, a card no longer found). Broken on purpose (the range always false, the held card not
  written): 5 of these tests fail.
- Step 3, L1: `ConventionUsageSaveTest` (store, the real save over `SaleFixture` with the real sale check: a convention
  line, after a percentage and an amount ticket discount, a reserved ticket discount, a card without a benefit, a held
  ticket then paid, a split table's one use, its first part public; no card: the save's calls the same, in the same
  order, as without `ConventionUsage`); `ConventionUsageTest` (store, Hibernate over H2, the real JPQL: the counts, a
  card without a ticket, the month's boundary 30 Nov 23:59:59 / 1 Dec 00:00, a November sale returned in December,
  option B in full and in part, a split table returned in three times); `ReturnRefundLoyaltyTest`
  (`conventionUseGivenBack`, `noConventionNoCall`: option B through `processReturn`); `SaleConventionColumnsTest` (the
  columns and the indexes). `SaleFixture` has the real `ConventionUsage` on every fixture: `SaleSaveGoldenTest`
  unchanged. Broken on purpose, one at a time: the reserved ticket discount ignored, every split part a use, the
  returns not given back, the month's end a second late, option B blind to the split table: each fails its tests (1,
  1, 4, 1, 1).

## Real checks (store B, `pos_store_b`, port 555, `-Set 'convention.enabled=true','eventlog.enabled=true'`)

- B3, 2026-11-28: each call once, the refusals, the rows and the events; three conventions left: `MIN-SANTE` (active,
  limits), `BANQUE-BT` (`NO_CARD`, starts 2026-12-01), `POSTE` (expired, prefix `PT`, 6 digits).
- B4, 2026-11-28: the list by state (ACTIVE `MIN-SANTE`, UPCOMING `BANQUE-BT`, EXPIRED `POSTE`); 20 cards on
  `MIN-SANTE`, `MIN-SANTE-00022` by hand, 5 more (00022 skipped: 00021 to 00026); `CLINIQUE-TEST` (prefix `CLT`) with
  5,000 cards in 484 ms (all distinct, one batch); an item barcode typed by hand refused (`ITEM_BARCODE`), a card
  number twice refused, `POSTE` refused (expired), `BANQUE-BT` refused (no cards); three blocked in one call, again
  (changed 0, unchanged 2), one unblocked; a holder changed twice (the phone never in the log); a card asked through
  another convention: 404. Left in the database: `MIN-SANTE` 26 cards (00001 and 00003 blocked, 00004 with a holder),
  `CLINIQUE-TEST` 5,000 cards.
- B5, 2026-11-28: the template in French and English (the four columns, text); 29 lines on `MIN-SANTE`, 12 kept (Arabic
  and accented holders, `77001` and `7.7002E4` typed as numbers read `77001` / `77002`) and 17 refused, each with its
  reason (empty ×2, invalid ×3 among them `MIN-SANTÉ-15`, too long, 16 digits, duplicates ×3, holder name and phone too
  long, a card of `MIN-SANTE` and one of `CLINIQUE-TEST`, an item code, a barcode, a loyalty card typed in lower case);
  a .csv, a file without header and a header-only file refused whole; 5,000 lines on `IMPORT-TEST` in 17.5 s, then,
  the lookups fixed, 5,000 on `IMPORT-TEST-2` in 2.0 s and the same file again (5,000 `CARD_TAKEN`) in 0.34 s;
  `CLINIQUE-TEST` exported twice with "never exported": 5,000 cards (117 KB, its six columns, one stamp), then 0 (the
  header only); `MIN-SANTE`'s active cards: 36 lines, the Arabic name intact in the file. Left in the database:
  `MIN-SANTE` 38 cards (36 exported), `CLINIQUE-TEST` 5,000 (exported), `IMPORT-TEST` and `IMPORT-TEST-2` 5,000 each.
- Step 2, B1, 2026-11-28 (the 3.6.0 script run again on `pos_store_b` and `pos_headoffice`: the column, the index and
  the foreign key added; a second run changed nothing). Through the API, the test promotions inactive: the choices (the
  six conventions in force or to come, `POSTE` expired left out); a promotion reserved to `MIN-SANTE` created, changed to
  `ESSAI-IMPORT` and back (a `conventionCode` sent ignored); 999 refused (`CONVENTION_PROMOTION_UNKNOWN`), a free-piece
  and a buy A, get B promotion refused (`CONVENTION_PROMOTION_KIND`, `FREE_QUANTITY` / `CROSS_PRODUCT`); `MIN-SANTE`'s
  delete refused by its cards first (`CONVENTION_HAS_CARDS`), `BANQUE-BT` (no card) with one promotion reserved to it
  refused (`CONVENTION_HAS_PROMOTIONS`, 1); module off (a restart): a full PUT without the field and one with another
  convention kept `MIN-SANTE`, a new promotion stored none, the choices and `/conventions` 404; module on again: the
  reservation taken off. The event log: "Réservée à" at the creation, each change before → after, "MIN-SANTE → —" taken
  off. Found: the delete's event said "convention 2" (the deleted promotion not labelled), fixed in `PromotionAPI.deleteById`
  (`PromotionReservedTest.apiEvents`). The three test promotions deleted: store B has no promotion, as before.
- Step 2, F1, 2026-11-28, on screen in French (front 8082): a promotion reserved to `MIN-SANTE` created from the form
  (the badge in the list), reopened (still `MIN-SANTE`), changed to "Tout le monde" (no badge) and back; "Une
  convention" without one keeps "Enregistrer" off; the second one created from `MIN-SANTE`'s Promotions tab ("Nouvelle
  promotion" arrives set to it, back to the tab after the save, both listed; a row opens its form, Cancel comes back);
  `BANQUE-BT` reads "(À venir)" with the warning; a reserved promotion switched to "Achetez X obtenez Y gratuit": the red
  sentence and "Créer" off, "Tout le monde" then leaves "Une convention" not offered with its line; the filter
  Publiques / Réservées; `BANQUE-BT`'s delete refused, its sentence in the page's banner. Module off (a restart): no
  field, no badge, no filter, no Conventions menu, the convention page goes home; a reserved promotion saved from the
  form kept `convention_id` 1 (the database) and the form sends it (`buildPayload`). Module on again: the badges back.
  Left on `pos_store_b`: `CONV-MS-PEINT` (family PEINTURE, 10 %) and `CONV-MS-SANIT` (family SANITAIRE, 15 %), both
  inactive, reserved to `MIN-SANTE`; `CONV-BT-TEST` deleted.
- Step 2, B2, 2026-11-28 (store B on 22b2418d, the price calls of the logged-in front). The data set, left active: two
  PEINTURE items inserted in the database (store B's items come from its head office: the item API answers 409),
  `B2-PEINT-01` (id 3188, 50.000 HT) and `B2-PEINT-02` (id 3189, 20.000 HT); `B2-PUB-PEINT5` (public, 5 % on
  B2-PEINT-01), `CONV-MS-PEINT` and `CONV-MS-SANIT` activated, `B2-PUB-QUINC21` (public, buy 2 get 1 free on
  `3801711010002`), `B2-PUB-TICKET5` (public ticket 5 %), `B2-MS-TICKET8` (ticket 8 %, MIN-SANTE). Cards: `MIN-SANTE-00001`
  (active), `MIN-SANTE-00003` (blocked); `ESSAI-AVENIR` created (cards, starts 2026-12-15) with `ESSAI-AVENIR-00001`;
  `PT-000001` on `POSTE` (its end moved to 2026-12-31 for the generation, then back to 2026-11-27). One cart (B2-PEINT-01
  x1, B2-PEINT-02 x2, `3801716010001` x1, `3801711010002` x3): no card: public 5 % on B2-PEINT-01, the free piece, ticket
  5 %, no new field; `MIN-SANTE-00001` (and " min-sante-00001 "): 10 % on both PEINTURE lines, 15 % on SANITAIRE, the
  free line kept public (1 free), ticket 8 % MIN-SANTE (56 against 35); blocked, unknown, `ESSAI-AVENIR-00001`
  (`CONVENTION_NOT_STARTED`, 2026-12-15), `PT-000001` (`CONVENTION_EXPIRED`, 2026-11-27): the no-card answer and the
  refusal. A 20-line cart, 20 runs each (browser to store B): median 91.0 ms without a card, 95.9 ms with it.
- Step 2, B3, 2026-11-28 (store B on 0c7c55af, the 3.6.0 script run again on `pos_store_b` and `pos_headoffice`: the
  three columns, no index). The data set's promotions copied with "Dupliquer" (`B3-DUP-MS-PEINT`, `B3-DUP-MS-TICKET8`,
  `B3-DUP-PUB-PEINT5`, active) and only the copies sold: the originals have no use (0). A session opened for admin.
  Real sales refused with each code: no card on a reserved line and on a reserved ticket discount
  (`CONVENTION_SALE_CARD_REQUIRED`), `MIN-SANTE-00003` (`_CARD_BLOCKED`), `NOPE-99999` (`_CARD_UNKNOWN`),
  `ESSAI-AVENIR-00001` (`_NOT_IN_FORCE`, UPCOMING), `PT-000001` (`_NOT_IN_FORCE`, EXPIRED), `ESSAI-IMPORT-I001` on a
  MIN-SANTE line (`_WRONG_CONVENTION`); nothing written. Saved: " min-sante-00001 " with the reserved line and ticket
  discount (the ticket keeps convention 1 and the card, the line convention 1), a valid card with nothing reserved. A
  held ticket: held, updated and paid without the card refused, with it accepted; its split payment, the public line,
  then the reserved one (its line keeps convention 1, the parts the card). After the sales the copy's reservation is
  locked (409 `[conventionId]`). Throwaway `B3-TMP-CODE` (reserved, code): the code alone and with another
  convention's card `RESERVED_TO_CONVENTION`, with the MIN-SANTE card valid, priced at 25 % only with the card and the
  code. Throwaway `B3-TMP-QUINC` (reserved 30 % on QUINC): `3801711010002` x3 keeps the public free piece with the card,
  the other QUINC line takes 30 %; one piece of `3801711010002` alone takes 30 %. Both throwaways deleted. The sale save
  (20 lines, 20 runs, median, browser to store B): before B3 162.8 ms without a card (183.9 with the card field, which
  the WAR of before ignored), after 165.8 ms without a card, 155.4 ms with a card and two reserved lines, 158.8 ms with a
  card and nothing reserved; in memory (500 sales) 729 ms without, 1,084 ms with.
- Step 3, L1, 2026-11-29: `db/3.6.0/update.sql` run twice on `pos_store_b` (the columns, `ix_return_line_original_sales_line`,
  the filtered `ix_sales_header_convention_card`; the second run changed nothing). The two count queries timed from a
  JDBC client over the store's driver (Hibernate's SQL, JDBC's parameter types), plans read with `STATISTICS PROFILE`:
  module doc, "The limits: what a ticket counts (L1)". No store B ticket has the new figures yet (sold before L1, no
  backfill); store B still runs the WAR of `5d0a31cd` (no rebuild, no restart for L1).
- Step 3, L3, 2026-11-29, store B, nothing written: Hibernate's SQL of `lockById` with `SQLServer2012Dialect`
  (`... from convention_card convention0_ with (updlock, holdlock, rowlock) where convention0_.id=?`) run on card 2
  in a transaction: the session held a `U` lock on the card's key (`IU` on its page, `IX` on the table); a second
  session's plain read passed, its locked select failed after 1.5 s (`LOCK_TIMEOUT`, Msg 1222); both rolled back.
