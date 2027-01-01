# Sellers managed from the headoffice (3.12.0, ZEN): the plan

Written 2026-12-25, before the code. How it works once built: `docs/modules/sellers.md`, "Sellers from the headoffice".

## The decisions

- Store file: `ownership.sellers=HEAD_OFFICE` or `LOCAL`. Missing: `LOCAL`, exactly as today.
- Headoffice file: `seller.enabled=true` shows the page; hidden without it (until 3.13.1; since 3.14.0 shown without it, `false` hides it).
- A seller goes to all the stores, or to chosen ones.
- A store in `HEAD_OFFICE` only consults its sellers, in the API too. Only the headoffice creates them.
- Nothing changes in the stores before the list is validated at the headoffice.
- Same code and same name: the same seller, taken over with his history. Same code, another name: not applied, shown at the
  headoffice with the reason.
- The headoffice makes the card (`VND-`), unique in the network; it replaces the old card of a seller taken over.
- The store's own sellers absent from the list become inactive, never deleted. A seller removed from a store: inactive there.
- A list that leaves a store without an active seller while the seller is mandatory is refused by the store; the headoffice shows why.
- Headoffice offline: the store keeps its last list. Back to `LOCAL`: it keeps the list and can edit it.

Nothing in the code contradicts them. Three points needed a choice:

| Point | Choice |
|---|---|
| A seller renamed at the headoffice looks like "same code, another name" | Each seller of the headoffice has a hidden key, kept on the store's row when he is applied. Same key: the same person, his new name is written. The name is compared only for a row the headoffice never gave |
| An old card (`VND-000001`, made by a store) could be the card of somebody else in the network | The headoffice's cards start at `VND-900001`, a store's own ones stay below: an old card never reads as another seller |
| The store's own seller whose code the list gives to somebody else | He stays as he is, active, until it is settled at the headoffice: the store is never left without him by a mistake of code |

## What is reused

- **The stores of a promotion**: `StoreTargets`, no row = every store (the ones created later too), the same check of the list.
- **The payment methods**: the validation, one record = the whole list, its version made from its content, told by the heartbeat
  (3 minutes), applied whole in one transaction or refused whole, the states of a store, a technical error tried again.
- **The settings of the stores**: what a store tells is kept in one table and told only when it changed (its mark).
- `Seller`, its table, its events, `SELLER_MODE`, the till: unchanged. The till never asks the headoffice.

## What is new

- `ownership.sellers` (store), `seller.enabled` on a headoffice, `GET /config`: `ownership.SELLERS`, `headOfficeSellersEnabled`.
- Headoffice: the tables `ho_seller`, `ho_seller_store`, `ho_seller_list`, `ho_seller_change`, `ho_seller_report`, `ho_store.owner_sellers`; the API
  `/admin/headoffice/sellers`; two rights.
- The list is **one per store**: the active sellers addressed to it.
- `SellerListPlan` (core): what a list does to the sellers of a store. The store applies it; the headoffice runs the same rules on what
  the store told, so it shows the result **before** the validation.
- Store: the column `seller.head_office_key`, the handler and the writer, `GET /sellers/head-office-state`, the event
  `SELLERS_RECEIVED`.

## The steps

1. **S1, the settings**: the two lines, the questions, `/config`, the reference files.
2. **S2, the headoffice**: tables, API, cards, stores, validation, the list of a store.
3. **S3, the store**: the plan, the writer, the handler, the heartbeat, read-only API, back to `LOCAL`.
4. **S4, the state of the stores** at the headoffice, before and after the validation.
5. **S5, the tests by the real path**, the guards, the script, the docs.
6. The front, after Zein's review of the back end: built on 2026-12-25 (`modules/sellers.md`, "The screens"), with five checks on the
   back end: a store never makes a card from 900001 on; a name is the same without its accents; the history of the headoffice and
   `SELLERS_REFUSED`; the reference files; `update.sql` run twice on SQL Server, on a database of a headoffice and on a store's.
