# Cash counted by notes and coins (3.11.0, store)

A store may count the cash by notes and coins ("Billets et pièces") instead of typing one total. **Only the way the amount is
entered changes**: the amount is sent, checked and kept as before, with its detail beside it. Totals, differences
(`HolderDifferences`), tickets X / Z, the Journal, the copies to the head office and the ERP exports never read the detail.
Not at the opening amount. The count stays blind.

State: built in 3.11.0. Back end: B1 (the tables, the list, the setting), B2 (the closing and the clôture), B3 (the change of
cashier, "passation"), B4 (the detail in the session's details). Front: F1 (the setting's page), F2 (the closing), F3 (the
passation), F4 (the clôture and the session's details).

## The setting

`CASH_COUNT_INPUT`, "Saisie des espèces" (General setup, "Caisse et clôture", SELECT, a store only, created at the start):

- `TOTAL`, the default, also for an absent row or an unknown value: as before 3.11.0;
- `NOTES_AND_COINS`, "Billets et pièces".

Saved with another value: 400 `CASH_COUNT_INPUT_INVALID` {value}. `NOTES_AND_COINS` needs at least one active note or coin: 400
`CASH_COUNT_NO_ACTIVE_DENOMINATION`. It may be changed while sessions are open.

`GET /config` gives `cashCountInput` (null on a head office) and `cashDenominations`, the active lines `[{type, value}]` in their
order, empty while a total is counted. They are there, and not behind a login, because the login page counts too (the
passation). If no line were active the till is told `TOTAL`.

## The list

Table `cash_denomination`, one per store: `type` (`NOTE`, `COIN`), `face_value` (3 decimals), `active`, `display_order`. A line is
known by its type **and** value: 5 dinars exist as a note and as a coin. The application writes the default list at its start
when the table is empty (`CashDenominations.fillWhenEmpty`): notes 50, 20, 10, 5; coins 5, 2, 1, 0.500, 0.200, 0.100, 0.050;
coins 0.020 and 0.010, switched off.

- `GET /cash-denominations` (any logged user): the whole list, `[{type, value, active}]`.
- `PUT /cash-denominations` (the right of the General setup page, `read:admin-general-setup`, else 403
  `CASH_DENOMINATIONS_FORBIDDEN`): the same form, in the new order. A line that exists is switched on or off (`active` absent:
  unchanged), a new one is added, a line not sent stays, after the others: **nothing is ever deleted**. 400
  `CASH_DENOMINATION_INVALID`, `CASH_DENOMINATION_TWICE`, and `CASH_COUNT_NO_ACTIVE_DENOMINATION` for the last active line
  while `NOTES_AND_COINS` is on.
- One Notable event for the whole change, `CASH_DENOMINATIONS_CHANGED` (the active lines before → after, what changed); none
  when nothing changed. The setting's own change is `SETTING_CHANGED`, as any other.

## The detail of a count

Table `cash_count_detail`, added only, never edited nor deleted: the session, `step` (`CLOSING`, `FINAL_CLOSING`; `CHANGE` with
the `cashier_change_id` of the passation counted), the type and the value **copied** from the list (a change of the list never changes an old count),
the quantity. Not in `session_cash_count`, whose rows go to the head office. Nothing is computed from it.

`POST /cashier-session/close` and `/verify` take an optional `cashCountDetail`: `[{type, value, quantity}]`, beside what they took
before (`CashCountDetails`):

- **A total is counted, or no detail is sent** (absent, or an empty list; e.g. a till not reloaded): exactly as before, nothing
  kept. In `TOTAL` a detail sent is not even read.
- Else it must add up, to the millime, to the cash counted: at the closing the rows of the cash method and those without a
  method (`countedCash`, the amount the difference warning uses); at the clôture the cash line (`responsibleCash`, the amount the
  "Retrait du tiroir" uses). Otherwise 400 `CASH_COUNT_DETAIL_TOTAL_DIFFERS` {detail, counted}.
- 400 `CASH_COUNT_DETAIL_INVALID`: not a list, a note the store never had, one twice, a quantity that is not a whole number
  from 0. A line switched off since the till was loaded is accepted.
- Checked before anything is written and before a badge's grant is used, saved in the same transaction. A line of 0 is not kept.
- The sums are in whole millimes (`Millimes`): 3 x 0.100 in doubles is 0.30000000000000004. The front must do the same.

**The passation** (`POST /cashier-session/drawer/take` and `/leave`, `cashier-change.md`): the same optional `cashCountDetail`
beside `countedCash`, whoever counts, the holder or the next cashier. `DrawerCounts` decides first, with its own refusals; the
detail is then checked against the count it accepted (`DrawerHolders.detailOf`), and saved with the line of `cashier_change`. No
count kept (`NEVER`, skipped, none due, the same cashier back): the detail is not looked at. A refused detail is 400, no event and
no try counted for the block, as the count's own refusals; a refused badge keeps nothing, and the request sent again carries the
count and its detail. The badge of the login page (`/login/badge`) takes no count: its count due goes through `/drawer/take`.

No tolerance: `ENABLE_CASH_DISCREPANCY_CHECK` and its 0.01 are unchanged, so an expected cash that no coin can make (2.345) gives a
difference, as a typed rounded amount would.

## Where the detail is shown

The session's details only (`GET /cashier-session/{id}/details`, `CashCountDetails.show`), each list `[{type, value, quantity}]`:

- `cashCountDetail.closing`, the cashier's closing, and `cashCountDetail.finalClosing`, the clôture;
- `sessionCashiers.changes[].cashCountDetail`, a passation counted.

Each is absent when that count was typed as a total, so an answer without any is the one of before. A detail kept stays shown if
the store goes back to `TOTAL`. **Hidden as the amounts are** (`SessionAmounts`, `cash-sessions.md`): without "Voir montants
session" none is sent, not even that there is one, until the session is finally closed, so the cashier's detail never tells its
count before the clôture. Not on tickets X / Z, the closing ticket, the Journal, the exports, the head office's copies nor the ERP.

## Tests

`CashCountChangeTest` (the passation, over H2: who gives up the drawer, the next cashier, a refused badge, each refusal, nothing
looked at without a count), `CashCountTest` (the list, the setting, the event, both closings through the real endpoints, each refusal, `TOTAL` and no detail as
before, an empty drawer, the session's details with and without the amounts' right), `CashCountTablesTest` (the script is Hibernate's form, the lines written and read back),
`AppConfigAPITest`, `ZZDataInitializerCashierChangeTest`.
