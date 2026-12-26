# General Setup

**Right** (3.12.0): the write of `/general-setup` (`PUT`; `POST` and `DELETE` do not exist any more, `sign-in.md`) needs the right of the page,
`read:admin-general-setup` (a head office: `read:admin-headoffice-general-setup`), else 403 naming it; until then any logged
user could change a setting. The reads need none: the till reads its settings there. ADMIN gets the right at every start.
`PUT /payment-method/{id}/settings` keeps its own right. Two other calls write one row each, with the right of their page, else 403: the
default customer (`PUT /customer/{id}/set-default`: `PASSENGER_CUSTOMER`, `write:admin-customers`) and the default location
(`PUT /location/{id}/set-default`: `DEFAULT_LOCATION`, the store's code at its head office, `read:admin-locations`).

**From the head office** (3.12.0): 37 (3.13.0) of a store's settings may be sent by its head office; the store changes them again as it
wants (`store-settings.md`).

**Status**: ✅ Complete (Migration 026)

**Migration**: `026_add_config_type_to_general_setup.sql`

Added two columns to `general_setup`:
- `config_type` NVARCHAR(20) NOT NULL DEFAULT 'STRING' — drives the admin UI input widget (BOOLEAN / NUMBER / STRING / DATETIME / SELECT)
- `config_options` NVARCHAR(500) NULL — comma-separated valid values for SELECT type entries

**Rule**: When adding a new `general_setup` entry (in any migration or `ZZDataInitializer`), always add the corresponding `UPDATE … SET config_type = '…'` statement.

### Type assignments

| Type | Codes |
|---|---|
| BOOLEAN | `ENABLE_SIMPLE_RETURN`, `AUTO_ADD_CASH_PAYMENT_ON_PAYMENT_PAGE`, `ENABLE_CASH_DISCREPANCY_CHECK`, `ENABLE_TAX_STAMP`, `LOYALTY_ENABLED`, `ALLOW_NEGATIVE_STOCK`, `POS_SHOW_IMAGES`, `ALLOW_DECIMAL_QUANTITY` (2.2.1, stores only, see `decimal-quantities.md`), `POS_HIDE_EMPTY_FAMILIES`, `POS_HIDE_EMPTY_SUB_FAMILIES`, `POS_AMOUNTS_3_DECIMALS` (2.2.2, stores only, see below), `POS_CATALOGUE_VISIBLE` (3.1.1, stores only, see below), `POS_GROUP_VARIANTS` (3.13.0, stores only, `pos-variants.md`), `POS_MANAGEMENT_FOR_CASHIERS` and `POS_MANAGEMENT_BADGE` (3.6.0, stores only, see below), `RETURN_VOUCHER_ENABLED` and `EXCHANGE_ENABLED` (3.7.0, stores only, see "Returns" below) (`ALWAYS_SHOW_BADGE_SCAN_POPUP` retired at 3.1.0, step C: `badge-permissions.md`) |
| NUMBER | `MAX_DAYS_FOR_RETURN`, `RETURN_VOUCHER_VALIDITY_DAYS`, `TAX_STAMP_VALUE_MILLIMES`, `TILL_GRANT_MAX_MINUTES` (3.1.0, step D, stores only, `badge-permissions.md`), `POS_MANAGEMENT_IDLE_MINUTES` (3.6.0, stores only, see below) |
| DATETIME | All `ERP_SYNC_LAST_*` checkpoints (×9) (the two `FRANCHISE_LAST_*` rows of an older install stay, unused since step 9) |
| SELECT | `ERP_SYNC_TRACKING_LEVEL` (options: `ERRORS_ONLY,ERRORS_AND_WARNINGS,ALL`), `CASHIER_CLOSING_TICKET` (3.1.0, stores only, options `Z,DECLARED`, see below), `CASH_DRAWER_OWNER` (3.2.0, stores only, options `CASHIER,POS_MACHINE`, see below), `TICKET_RENDERER` (3.5.0, stores only, options `OLD,NEW`, see below) |
| STRING | Default — all other codes not listed above |

## Returns: the modes and the period (3.7.0, exchange part 1a)

The tab "Retours produits" of a store; read in one place, `core.returns.ReturnSettings` (GET `/config` `returnModes`,
`ReturnHeaderService`). A row absent is read as before 3.7.0. The exchange's design: `docs/roadmap/exchange.md`.

| Row | Default (seeded) | Row absent | What it does |
|---|---|---|---|
| `ENABLE_SIMPLE_RETURN` | true | off | A return refunded in cash (`Boolean.parseBoolean`, unchanged). Never for a ticket paid with scanned tickets (3.2.0). |
| `RETURN_VOUCHER_ENABLED` | true (a store only) | on | A return given as a return voucher; off only for `false`. Off: `Return voucher is not enabled` (process-return). |
| `EXCHANGE_ENABLED` | false (a store only) | off | The exchange at the till (parts 1b and 1c; nothing uses it yet but `/config` and the return screen's answer). |
| `MAX_DAYS_FOR_RETURN` | 10 | no limit | Days after the sale; empty or spaces: no limit, nothing logged; not a number: no limit, an error line (as before). |
| `BLOCK_RETURN_FOR_PROMOTION` | false | off | Unchanged. |

- The till's Returns button is hidden when the three modes are off (`returnModes`; absent, an older back end: shown).
- The return screen (`GET /return-header/ticket-details`: `isSimpleReturnEnabled`, `isReturnVoucherEnabled`,
  `isExchangeEnabled`, `paidByScannedTickets`) offers only the modes on for the ticket; one mode: no choice.
- A ticket paid with scanned tickets while the voucher is off has no mode: refused when it is looked up and by the
  return (`Ticket paid with scanned tickets: no cash refund, and the return voucher is not enabled`); with the voucher on
  the 3.2.0 refusal of cash stays word for word.
- `RETURN_VOUCHER_VALIDITY_DAYS` stays on the voucher method's card (Payment methods page).

## "Gestion" from a POS machine (3.6.0)

Three rows created at the start of a **store** (never on a head office), read by `PosManagementSettings` and sent by
`GET /config` as `posManagement` (`pos-management-access.md`):

- `POS_MANAGEMENT_FOR_CASHIERS` (BOOLEAN, default `false`): the till's "Gestion" button is shown to a cashier too, so
  that a responsible enters the admin pages from a cashier's POS. `false`: the button of before, only for a user who
  is not a cashier.
- `POS_MANAGEMENT_BADGE` (BOOLEAN, default `true`): a badge alone opens the access; `false`: the password only.
- `POS_MANAGEMENT_IDLE_MINUTES` (NUMBER, default `5`): the minutes without activity before a visit gives the POS back
  to its cashier; a value that is not a positive whole number is read as 5.

The page shows only the fields it names: these three come with the front's step F6. Until then the rows exist with
their defaults and no screen changes them.

## POS screen: catalogue visible by default (3.1.1)

A store setting (General Setup, POS behaviour section, BOOLEAN, `false`, created at start-up on a store only, as the two
below): `POS_CATALOGUE_VISIBLE` "Catalogue visible by default in the POS screen". Sent by `GET /config` as
`posCatalogueVisible` (`false` when off or absent), read by the front's `appConfig` store; saving it refreshes `/config`.

- The POS screen (`ItemSelection.vue`) shows the scan field, the RFID button and the search in a top row over the whole
  width, with an icon at its start that shows or hides the item catalogue (families, tiles). Catalogue hidden: the
  ticket takes the left of the screen over the whole height, and a right rail holds the client ticker, the totals and
  the action buttons (Paiement last, under the total). Details: `../frontend.md`, "3.1.1, the collapsible catalogue".
- **Which state opens**: the till's own choice when it has one (the cashier tapped the icon once: the browser keeps it,
  `localStorage` key `zsretail.pos.catalogueOpen`), else this setting. Changing the setting does not override a till
  that already chose.
- **Table management** (`pos.table-management.enabled`, a property since 3.2.0, `table-management.md`) always shows the catalogue, without the icon (table service works
  from the tiles).
- Default `false`: after the upgrade to 3.1.1 a till with no choice opens on the ticket alone (a scanning till sees more
  ticket lines); a store that sells from the tiles sets it to yes, or each till taps the icon once.

## POS screen: empty families and sub-families (2.2.2)

Two store settings (General Setup, POS section, BOOLEAN, `false`, created at start-up on a store only, so never shown on a
head office): `POS_HIDE_EMPTY_FAMILIES` "Hide empty families in the POS screen" and `POS_HIDE_EMPTY_SUB_FAMILIES` "Hide
empty sub-families in the POS screen".

- **Empty**: no item the POS grid would list. The grid's rule is one method, `ItemService.listedInPos` (active or not set,
  shown in the POS or not set, unit price above 0), used by `/item/by-sub-family/{id}` as in 2.2.1. A family counts its
  items whatever their sub-family, including none; an item with a sub-family counts for the sub-family's family (where the
  grid shows it), and not at all when that sub-family is inactive (the grid never shows it). The store counts its own items.
- **Where**: `PosCatalogueService` (back end), on the three calls of the POS screen only, new endpoints used by
  `ItemSelection.vue` alone: `GET /item-family/pos`, `GET /item-sub-family/pos/by-family/{familyId}`,
  `GET /item/pos/without-sub-family/{familyId}`. Both settings off, the first two return exactly what `GET /item-family`
  and `GET /item-sub-family/by-family/{id}` return (the same code, nothing counted). Admin pages, filters, imports and
  every other caller keep the full lists (they still call the old endpoints). Head office and sync: unchanged. Scan and
  search: unchanged. 3.1.0 (ZEN): the catégories follow `POS_HIDE_EMPTY_FAMILIES` and the sections
  `POS_HIDE_EMPTY_SUB_FAMILIES` (`modules/head-office.md`, "Till levels catégorie and section").
- **Asked with two queries**, "is there an item to sell" for each sub-family and for each family's direct items:
  `ItemRepository.findPosGridLevels` (JPQL, the conditions of `listedInPos`; kept the same by `PosGridCountQueryTest` on H2),
  run once per list when a setting is on. Until 3.11.0 one grouped query counted every item (0.45 s for 172,641 items).
- **Always on (a fix, not a setting)**: until 2.2.1 an item with a family but no sub-family could not be reached from the
  grid (items were loaded by sub-family only). Now, when a family is opened, its items without sub-family are listed under
  one extra tile at the end of its sub-families ("Without sub-family" / "Sans sous-famille" / Arabic), shown only when such
  items exist; a family with no sub-family tile at all opens directly on them (breadcrumb: Families > the family; Back
  and the family chip work in both cases). One more call per family opened (cached like the others).
- Tests: `PosCatalogueServiceTest` (the four combinations, both off returns the same lists without counting, items
  without sub-family), `PosGridCountQueryTest`.
## Cashier closing ticket (3.1.0)

A store setting (General Setup, payment methods section, SELECT, created at start-up on a store only, `Z`):
`CASHIER_CLOSING_TICKET`, label "Ticket de fermeture caissier" (3.2.0 vocabulary; before "Ticket de clôture caissier"), options `Z` "Ticket Z complet" and `DECLARED` "Montants
déclarés seulement" (`SetupField` prop `optionLabels`: a SELECT shows a label per value; the other SELECT shows its
values as before). Sent by `GET /config` as `cashierClosingTicket` (`DECLARED` in any case, else `Z`, also when the row
is absent; null on a head office), read in the front through the getter `appConfig/closingPrintsTicketZ`. 3.5.0: every save of the page refreshes
`/config` (before, only four codes did, so a change of this one counted at the next login), and a till reads it again
when its screen opens and when its closing popup opens (a failed read keeps the values read before). What the till prints with each value:
`cash-sessions.md`, "The cashier's closing ticket". Test: `AppConfigAPITest#cashierClosingTicket`.

## Ticket printing (3.5.0)

No ticket setting is in General setup any more: every printed ticket follows its template (`modules/ticket-templates.md`,
page "Modèles de tickets"). During 3.5.0 a store setting `TICKET_RENDERER` ("Impression des tickets", `OLD` / `NEW`)
chose between the old print code and the templates' renderer; step 6 made the templates the only printing and retired
it with `TICKET_SHOW_LOYALTY_BALANCE` and `_EARNED` (the upgrade carried the two loyalty rows into the sale ticket's
template). The three are no longer created, not on the page, not in `GET /general-setup` nor found by code
(`GeneralSetupService.RETIRED_CODES`, `GeneralSetupRetiredCodesTest`); an installation of before kept the rows during
3.5.0 as source data, and `db/3.6.0/update.sql` deletes them with the Company Information ticket columns, but for a
row the General setup change log names (kept with its history, still hidden). `GET /config` no longer
sends `ticketRenderer`. `TOMBOLA_ENABLED` stays a
feature setting.

## The cash drawer belongs to (3.2.0)

A store setting (General Setup, tab "Caisse et clôture", SELECT, created at start-up on a store only, `CASHIER`; never on
a head office): `CASH_DRAWER_OWNER` (`AppConfigAPI.CASH_DRAWER_OWNER`), label "Le tiroir-caisse appartient", options
`CASHIER` "au caissier" and `POS_MACHINE` "au poste de caisse", a help text under it (`fields.cashDrawerOwnerHelp`).
`CASHIER` (also no row, a blank or unknown value) is the behaviour of before: nothing refused. `POS_MACHINE` sets the
fixed rules of `pos-machines.md`, "The drawer belongs to" (a session per registered, active POS machine, selling only
from it; since step 4, on a machine "Seulement", only for its users: "The users of a POS machine"); since POS machines step 3 it also shows the Journal's day per POS machine (the groups of the store ticket X / Z,
its print and Excel, the X / Z of one machine: `pos-machines.md`, "The day per POS machine"), read as it is now, not as
it was on that day. Read by the store at each use (`CashDrawerSetting`), not sent by `/config`. Its value is checked
(`CashDrawerSettingCheck`, a `GeneralSetupValueCheck`): `CASHIER` or `POS_MACHINE`, and **not changed while any session
is open** (either way; saving the value it has passes): 400 `{error, code: CASH_DRAWER_OWNER_SESSIONS_OPEN, params:
{count}}`. Since 3.2.0 `PUT /general-setup/{id}` answers a refusal that carries a code (`core.exception.CodedRefusal`)
with `{error, code, params}` (any other refusal keeps its plain message), and the page shows why each row was refused,
in the language of the screen (before: only the codes of the rows). Tests: `CashDrawerSettingCheckTest`,
`GeneralSetupCodedRefusalTest`.

3.9.0, after it: `CASHIER_CHANGE`, "Passation de caisse" (SELECT, created at start-up on a store only, `OFF`): `OFF` or
`WITHOUT_COUNT`, turned on only with `POS_MACHINE`, not changed while a session is open; while it is on,
`CASH_DRAWER_OWNER` does not go back to `CASHIER` (400 `CASH_DRAWER_OWNER_CASHIER_CHANGE_ON`). `cashier-change.md`.
With it, `CASHIER_CHANGE_COUNT`, "Comptage à la passation" (SELECT, a store only, `NEVER`): `NEVER`, `OPTIONAL` or `MANDATORY`, not
changed while a session is open (400 `CASHIER_CHANGE_COUNT_INVALID`, `CASHIER_CHANGE_COUNT_SESSIONS_OPEN`);
shown only while "Passation de caisse" is not off.
With it, `FIXED_OPENING_AMOUNT`, "Montant fixe d'ouverture" (NUMBER, a store only, empty): proposed at an opening when the last
clôture left nothing; shown only while "Passation de caisse" is not off; above 0 with 3 decimals at most, or empty
(400 `FIXED_OPENING_AMOUNT_INVALID`).

3.9.0, independent of it: `DRAWER_OPEN_BUTTON`, "Bouton « Ouvrir le tiroir »" (BOOLEAN, a store only, `false`): the button of the
closing, of the clôture and of the count at a change of cashier; turned on only with the event log (400 `DRAWER_BUTTON_NEEDS_EVENT_LOG`). `drawer-opening.md`.

3.9.1: `PENDING_TICKETS_ENABLED`, "Tickets en attente" (BOOLEAN, a store only, `true`): off, the till puts no ticket on hold; not
turned off with table management (400 `PENDING_TICKETS_NEEDED_BY_TABLES`). `pending-tickets.md`.
`WITHDRAWAL_NOTE_REQUIRED`, "Motif obligatoire pour un prélèvement" (BOOLEAN, a store only, `false`), and
`WITHDRAWAL_AUTHORISATION_NUMBER`, "N° d'autorisation pour un prélèvement" (SELECT, a store only, `NOT_ASKED`, `OPTIONAL` or
`MANDATORY`; 400 `WITHDRAWAL_AUTHORISATION_NUMBER_INVALID`): a prélèvement recorded at the till, not the withdrawal of the
clôture. `cash-sessions.md`, "The prélèvement's rules".

3.11.0: `CASH_COUNT_INPUT`, "Saisie des espèces" (SELECT, a store only, `TOTAL` or `NOTES_AND_COINS`; 400
`CASH_COUNT_INPUT_INVALID`, `CASH_COUNT_NO_ACTIVE_DENOMINATION`): the cash counted as a total or by notes and coins, with the store's
list of them. `cash-count.md`.

A store setting (General Setup, tab "Caisse et clôture", after `CASH_DRAWER_OWNER`, BOOLEAN, created at start-up on a
store only, `false`; never on a head office): `VERIFY_PREVIOUS_SESSION_BEFORE_OPENING`
(`AppConfigAPI.VERIFY_PREVIOUS_SESSION_BEFORE_OPENING`, 3.2.0, the differences, step A), label "Exiger la clôture de la
session précédente avant une nouvelle ouverture" (the responsible's final closing, `cash-sessions.md`, "Vocabulary"). On: a session does not open while the previous session of its drawer (the POS
machine or the cashier, as `CASH_DRAWER_OWNER`) is closed and not verified (409 `PREVIOUS_SESSION_NOT_VERIFIED`). Off
(an existing store): nothing refused, the fact only kept and shown. `cash-sessions.md`, "The previous session not
verified".

## POS screens: amounts with 3 decimals (2.2.2)

**3.1.0 (test log I-06): the till always shows 3 decimals, as the receipt.** The getter `appConfig/posAmountDecimals`
returns 3 whatever the setting; the setting's field is no longer on the General Setup page. The row, the `GET /config`
key and the state stay (nothing removed from a database), unused. Since 3.1.0 the ticket amounts are also stored to the
millime (`discounts.md`, "Amounts stored to the millime"). What follows describes 2.2.2.

A store setting (General Setup, POS section, BOOLEAN, `false`, created at start-up on a store only):
`POS_AMOUNTS_3_DECIMALS` "Show amounts with 3 decimals on the POS screens". Sent by `GET /config` as
`posAmountsThreeDecimals`, read in the front through the getter `appConfig/posAmountDecimals` (2 or 3); saving the setting
refreshes `/config`.

- **Display only**: no stored value, calculation or rounding rule changes.
- **Where the 2 decimals are decided**: `formatCurrencyAmount(value, decimals = 2)` / `formatCurrency` in
  `src/@core/utils/filter.js`, shared by about 30 pages (admin, reports, head office, the receipt template asks for 3).
  The default is untouched; the POS screens pass the decimals through their own wrappers:
  `ItemSelection.vue` (`formatPrice`, `formatShortTun`, `formatTunCurrency`: item tiles, cart, lines, totals, the
  dialogs of the screen), `Payment.vue` (`formatTunCurrency`, `formatTunCurrencyWithoutSuffix`: totals, paid, remaining,
  the voucher amount, the cash-limit message; typed amounts are shown as typed), `SplitBillModal.vue` (opened from the
  payment page), `ReturnProducts.vue` (`formatPrice`: unit price, return amount, VAT, totals, the "voucher created"
  message; discount percentages stay at 2 decimals through `formatPercent`).
- **Unchanged either way**: admin pages, reports, printed documents (the ticket and the voucher already print 3; the
  session closing ticket keeps 2), the navbar cart and the table grid.
