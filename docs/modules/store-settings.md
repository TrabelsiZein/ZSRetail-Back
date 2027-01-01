# Settings sent to the stores (3.12.0, ZEN)

A head office sets a value of the stores' General setup once, for every store. **No lock**: a store's administrator still changes
every setting; the last change wins. 3.14.0: shown without a line; `storesettings.enabled=false` in the head office's outside file hides it. A store has no
line to write.

## The rules

1. Nothing is set at the beginning: nothing is sent.
2. A setting changed at the head office is sent alone, to every store, within a heartbeat (3 minutes). The value it already has:
   nothing is sent.
3. The head office's change replaces the store's value; the store may change it again afterwards and keeps its value until the head
   office's next change of **this** setting, or "send again".
4. A store that was offline receives the latest value of each setting it missed, once. The order is the one in which a change
   reaches the store: what the store changed while a head office change was on its way (offline, or within the 3 minutes) is replaced.
5. A new store receives every value set, once.
6. A store refuses a value its own rules refuse, keeps its own and says why; the other settings are applied. It is not tried again by
   itself: change it, or send it again. `SELLER_MODE` = `MANDATORY` is refused by a store without an active seller
   (`SELLER_MODE_NO_ACTIVE_SELLER`, `SellerModeCheck`), on its own General setup page too.
7. The head office offline: the store sells and changes its settings as always.

There is no "unset": a setting set once at the head office keeps a value there, and a new store receives it.

## The settings (40)

`core.storesetting.StoreSettingCatalogue`, read by both sides. A setting of a store not in it is never written, whatever is received.

| Tab (`section`) | Codes |
|---|---|
| `posBehavior` | `POS_SHOW_IMAGES`, `POS_SHOW_STOCK`, `POS_HIDE_EMPTY_FAMILIES`, `POS_HIDE_EMPTY_SUB_FAMILIES`, `POS_CATALOGUE_VISIBLE`, `POS_GROUP_VARIANTS` (3.13.0) |
| `returns` | `ENABLE_SIMPLE_RETURN`, `RETURN_VOUCHER_ENABLED`, `EXCHANGE_ENABLED`, `MAX_DAYS_FOR_RETURN`, `BLOCK_RETURN_FOR_PROMOTION` |
| `tillAndClosing` | `TILL_GRANT_MAX_MINUTES`, `CASHIER_CLOSING_TICKET`, `CASH_COUNT_INPUT`, `CASH_DRAWER_OWNER`, `CASHIER_CHANGE`, `CASHIER_CHANGE_COUNT` (these three: 3.13.0, below), `FIXED_OPENING_AMOUNT`, `DRAWER_OPEN_BUTTON`, `PENDING_TICKETS_ENABLED`, `WITHDRAWAL_NOTE_REQUIRED`, `WITHDRAWAL_AUTHORISATION_NUMBER`, `VERIFY_PREVIOUS_SESSION_BEFORE_OPENING`, `ENABLE_PAYMENT_METHOD_CHANGE`, `POS_MANAGEMENT_FOR_CASHIERS`, `POS_MANAGEMENT_BADGE`, `POS_MANAGEMENT_IDLE_MINUTES`, `SELLER_MODE` |
| `taxStamp` | `ENABLE_TAX_STAMP`, `TAX_STAMP_VALUE_MILLIMES`, `TAX_STAMP_ERP_ITEM_CODE` |
| `loyalty` | `LOYALTY_ENABLED`, `TOMBOLA_ENABLED` |
| `stock` | `ALLOW_NEGATIVE_STOCK`, `ALLOW_DECIMAL_QUANTITY` |
| `eventLog` | `EVENTLOG_STORE_FROM`, `EVENTLOG_AUTO_CLEANUP`, `EVENTLOG_KEEP_STEP_MONTHS`, `EVENTLOG_KEEP_NOTABLE_MONTHS`, `EVENTLOG_KEEP_ALERT_MONTHS` |

Left out: the store's own (default location, walk-in customer, responsibility centre), the technical and state rows and the four
of the payment methods' cards (`payment-methods-head-office.md`). A new setting of the stores to offer: one line in the catalogue; `StoreSettingCatalogueTest`
compares it with the row `ZZDataInitializer` creates.

## The three rules of the drawer (3.13.0)

`CASH_DRAWER_OWNER`, `CASHIER_CHANGE`, `CASHIER_CHANGE_COUNT` change how the tills open and close. The checks of the store stay
(`CashDrawerSettingCheck`, `CashierChangeSettingCheck`): none changes while a session is open, the change of cashier needs the drawer of the POS
machine. `StoreSettingsDownHandler`:

- **A session is open**: not refused, kept. The store tries again at each heartbeat the head office answers (3 minutes), by itself and without asking
  the value again, also after a restart, and applies it once no session is open. The head office shows it in `waiting` with the
  reason `SESSION_OPEN`. A newer value of the head office replaces the one that waits. A store that always has a session open at the
  moment of its heartbeats keeps it waiting: every session of the store must be closed for up to 3 minutes.
- **Together**: the drawer first, then the change of cashier, then the count; to give the drawer back to the cashier, the change of cashier off
  first. One that needs another which waits, waits with it. One refused because of another (they arrived in two heartbeats) is tried again
  when that other arrives.
- **No registered, active POS machine** in the store: `POS_MACHINE` is refused, `CASH_DRAWER_OWNER_NO_POS_MACHINE` (no session could open any more).
  Register it, then "send again". This check is for a value of the head office only: the store's own page takes the choice before its POS
  machines are registered, as before.
- Any other refusal: as every setting.

A store built before these three (3.12.0, or 3.13.0 of the tag `v3.13.0`) refuses them, `UNKNOWN_SETTING`: send them again after its update.

## The head office

Tables (`db/3.12.0/update.sql`, section `ho-store-settings`): `ho_store_setting` (code, value, revision, when, who), never its own
`general_setup`; `ho_store_setting_report` (what each store last told). The revision follows the clock and always grows, so a change
made after a restored backup is still a new one for the stores.

API `/admin/headoffice/store-settings` (404 without the switch). Rights, given to ADMIN with the switch only:
`read:admin-headoffice-store-settings`, `write:admin-headoffice-store-settings` (it reads too). Refusals `{error, code, params}`.

| Call | Answer |
|---|---|
| `GET /` | the 40, in the order of the store's page: `{code, section, type, options, min, max, decimals, emptyAllowed, set, value, changedAt, changedBy, stores: {different, refused, waiting}}`; the counts are of the active stores |
| `PUT /{code}` `{value}` | sent to every store; answers the list. 400 `INVALID_VALUE` `{setting, value}`, 404 `UNKNOWN_SETTING` `{setting}`, 403 `FORBIDDEN` `{right}` |
| `POST /{code}/send-again` | the value once more to every store, over what they changed; answers the list. 409 `NOT_SET` `{setting}` |
| `GET /stores` | every store: `{storeId, code, name, active, state, toldAt, different, refused, waiting, absent}`; each line `{code, headOfficeValue, storeValue}`, a refused or absent one `reason, message, params` too |

`state`: `NOT_CONNECTED`, `TOO_OLD` (before 3.12.0), `NOT_TOLD`, `REFUSED`, `DIFFERENT`, `WAITING`, `UP_TO_DATE`; the first that applies.
A setting with the same value on both sides is in no list, whatever happened before.
`reason`: a store rule's own code, `REFUSED` (a rule without one: `message`, in English), `INVALID_VALUE`, `UNKNOWN_SETTING` (a store of an
older version), `TECHNICAL_ERROR`
(its database: tried again at each heartbeat, by itself). A line of `waiting` has none, or `SESSION_OPEN` (above).
`absent` (3.14.0): the store has not the function of this setting (`SETTING_ABSENT`: `SELLER_MODE` without `seller.enabled` in its file). Nothing to correct: in
no count, no badge, not in "À vérifier", and the `state` does not look at it; a grey line in the store's detail. Before, it was a refusal.

`GET /config` `storeSettingsEnabled`: whether to show the page.

## The screens

- **Head office, Paramètres > "Réglages des magasins"** (`headoffice/StoresGeneralSetup.vue`, `libs/ho-store-settings.js`). The tabs, the fields and
  their texts are the ones of a store's General setup page: one component, `general-setup/GeneralSetupTabs.vue`, on the declarations of
  `libs/general-setup.js`. A new setting is declared there once (its tab, its label, its choices) and shows on both pages.
  - Never set: "Non défini : chaque magasin garde sa valeur". Set: the badges of the stores that are different, refused it or wait for it
    (a click: store, its value, the head office's, why), and "Renvoyer à tous les magasins".
  - The save asks first (old value, new value, number of active stores; one warning line for each change that can stop sales:
    `SELLER_MODE` = `MANDATORY`, `ALLOW_NEGATIVE_STOCK` = `false`, `ALLOW_DECIMAL_QUANTITY` = `false`; 3.13.0: one line when a rule of the drawer is among them), then sends one call per changed setting: one that fails is
    named, the others stay saved. A store older than 3.12.0 is named at the top: the settings do not reach it.
- **Head office, Stores page**: a badge in "Géré par le headoffice" (the most serious of its states, every count in the tooltip); the store's
  detail lists its settings. No call without the switch or without one of the two rights.
- **Store, General setup**: "Valeur du headoffice : 10" under a field whose value is not the last one received. Nothing is locked.
- **Till**: `libs/tax-stamp.js` (below).

Checks: `tools/store-settings-check.mjs`, `tools/pos-to-sale-check.mjs`.

## The link

Copies down `STORE_SETTINGS`, one record per setting `{code, value, revision}`. The heartbeat's answer has `storeSettings {version, mark}`
only with the switch on; without it a store tells and asks nothing. The store pulls when `version` is not its cursor
(`StoreSettingsDownHandler`). Each setting is one transaction: the revision kept in `hol_down_record`, then
`GeneralSetupService.updateFromHeadOffice`, the path of the General setup page: checks, change log (source `HEAD_OFFICE`),
listeners (the stamp and the event log settings kept in memory) and one event, "changé par le headoffice". A revision already
handled is skipped, so a page pulled again never takes back the store's own change.

The last value received stays with it, applied or refused: `GET /general-setup/head-office-values` `{code: value}` on a linked store,
`{}` when the head office sends none; the General setup page shows it under a field that is different.

The answer never fails for them: not read (a database error), it is `{null, null}`, logged; the store pulls nothing, keeps what it has
and the next heartbeat goes on. The same for the versions of the payment methods, the discounts per item and the uses of its vouchers.

A store tells `storeSettings {mark, values, received, refused}` in its heartbeat only when its `mark` (a hash of them) is not the one the
head office has: about 2 KB when something changed, nothing otherwise.

## A ticket open at the till when a setting arrives

- **The seller mode**: the sale is refused (409 `SELLER_REQUIRED`) until each line has its seller; no amount changes.
- **The fiscal stamp**: the till keeps the stamp it read when its page opened, the server added the present one: total 10.100, lines
  10.600. Corrected: the sale and the ticket promotions take the stamp the till says it counted (`taxStampAmount` of the sale and of
  `POST /price-calculate/cart`, 0 without one), the new one counts from the next ticket. Only an amount that was really in force:
  the present one, or one that a change replaced in the last 24 hours, read in `general_setup_change_log`
  (`TaxStampRule.ofTicket`); any other: the server's own. A till that does not send the field works as before. The till reads the
  stamp again when a new ticket starts, so one left open for days never counts an older one.
