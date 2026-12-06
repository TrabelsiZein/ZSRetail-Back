# Sellers ("Vendeurs", 3.7.0)

A seller ("conseiller de vente") is a person of the store's staff who sells on the floor without logging in. The cashier
puts a seller on each line of the ticket at the till (picked from a list or read from the seller's card). The back end
B1 to B6 is built; the report per seller (B7) and the screens (front F1 to F5) are to come.

## The decisions (accepted 2026-12-06)

1. A seller list per store. Store only: on a head office `seller.enabled=true` gives one WARN and nothing else.
2. The card numbers are `VND-` and six digits. The range is checked both ways: a seller card never takes a number
   another code of the till already holds, and a convention prefix or card cannot enter the `VND-` range.
3. The switch `seller.enabled` lives in the properties file. Absent or blank means false, never an exception. The mode
   is the General setup row `SELLER_MODE` (`OPTIONAL` / `MANDATORY`, default `OPTIONAL`), not a properties line.
4. The mandatory mode is checked by the server too (409 `SELLER_REQUIRED`); the tax stamp line is exempt. Holding a
   ticket is always allowed without a seller.
5. A return takes its seller from the original sold line. `return_line` has no seller column.
6. A line's seller cannot be corrected after the sale in this version. The seller on the printed ticket comes later.
7. A seller once used (a ticket line names it) is deactivated, never deleted.
8. The head office copies carry the seller's code and name (B6).

## The switch and the mode (B1)

- `seller.enabled` (store, default false; `docs/config/reference-store.properties`).
  - Blank or `false`: off.
  - Another value: off with one WARN.
  - `true` on a head office: off with one WARN.
  - It is never a reason to stop a start. This follows the `convention.enabled` model
    (`NodeOwnership.isSellerSet`, `Installation.SELLER`).
- When the module is off there is no seller bean: `/sellers` answers 404, and a line's `sellerId` is ignored at a save.
- `GET /config`:
  - `sellerEnabled` (boolean);
  - `sellerMode`: `OPTIONAL` or `MANDATORY` when the module is on, null when it is off.
- The General setup row `SELLER_MODE`:
  - seeded `OPTIONAL` with the options `OPTIONAL,MANDATORY`, on a store with the module on only;
  - its label is "Vendeurs › Vendeur sur chaque ligne (facultatif ou obligatoire)";
  - any value other than `MANDATORY` (in any case) reads as `OPTIONAL` (`SellerSettings.mode`).
- The rights are `read:admin-sellers` and `write:admin-sellers`. ADMIN receives them on a store with the module on
  (`SellerSettings.ADMIN_PERMISSIONS`).

## The table `seller` (B2, store)

| Column | Type | Rule |
|---|---|---|
| `code` | nvarchar(20) | unique (`uk_seller_code`); A-Z, 0-9 and "-", stored upper-cased |
| `name` | nvarchar(100) | required |
| `card_number` | nvarchar(30) | unique (`uk_seller_card_number`); made by the server |
| `active` | bit | from `_BaseEntity`; an inactive seller is out of the till's list |

There is no login and no password. The script section `seller-table` creates the table on a store database only.

## The Sellers API (B3, store, `SellerAPI`)

| Call | Right | Answer |
|---|---|---|
| `GET /sellers` | read | `[{id, code, name, cardNumber, active, used}]`, active first, then by name |
| `GET /sellers/{id}` | read | one seller |
| `POST /sellers {code, name}` | write | the new seller; its card is the next number of the range |
| `PUT /sellers/{id} {code, name}` | write | the seller |
| `PUT /sellers/{id}/active {active}` | write | the seller (an event only when the value changes) |
| `POST /sellers/{id}/new-card` | write | a lost card: the next number; the old one no longer reads |
| `DELETE /sellers/{id}` | write | `{deleted: id}`, only for a seller no ticket line names |
| `GET /sellers/till` | any logged user | the active sellers `[{id, code, name, cardNumber}]`, by name |

`used` means at least one ticket line names the seller (`sales_line.seller_id`).

**Refusals.** A refusal answers `{error, code, params}` with the status below (`SellerRefusal`).

| Code | Status | When |
|---|---|---|
| `SELLER_FORBIDDEN` | 403 | the right is missing (params `permission`) |
| `SELLER_NOT_FOUND` | 404 | no seller has this id |
| `SELLER_CODE_REQUIRED` | 400 | the code is blank |
| `SELLER_CODE_INVALID` | 400 | the code holds a character other than A-Z, 0-9 and "-" (params `code`) |
| `SELLER_CODE_TOO_LONG` | 400 | the code is longer than 20 characters (params `max`) |
| `SELLER_NAME_REQUIRED` | 400 | the name is blank |
| `SELLER_NAME_TOO_LONG` | 400 | the name is longer than 100 characters (params `max`) |
| `SELLER_CODE_TAKEN` | 409 | another seller has this code (params `code`, `name`: the other seller's name) |
| `SELLER_CODE_FIXED` | 409 | the seller is used: its code stays, only its name may change (params `code`) |
| `SELLER_USED` | 409 | delete refused: the seller is used, so it is deactivated instead (params `code`) |

**The card (`SellerCards`).** The card number is `VND-000001`, `VND-000002`, and so on: the highest seller card plus
one. It skips a number the till would already read as something else: an item's code or barcode (`item`,
`item_barcode`), a loyalty card, a convention card, or a user's badge.

**The convention side, both ways.** The convention side refuses the `VND-` range:
- a convention prefix in the range: `CONVENTION_PREFIX_SELLER_RANGE` (params `prefix`), at create, at change and when
  the cards are generated;
- a card added by hand in the range: `CONVENTION_CARD_NUMBER_RESERVED` with kind `SELLER_RANGE`;
- an imported row in the range: refused with reason `SELLER_RANGE`.

**Events.** Each event has subject `SELLER` (the seller's id, its code as the label), importance Notable, and is
written only when the event log stores it:
- `SELLER_CREATED`
- `SELLER_UPDATED` (the changes, as "Nom : A → B")
- `SELLER_DEACTIVATED`
- `SELLER_REACTIVATED`
- `SELLER_DELETED`
- `SELLER_CARD_REPLACED` (old and new number)

## The seller of a ticket line (B3, B4)

- The column `sales_line.seller_id` is bigint and nullable. Its index is `ix_sales_line_seller`.
  - There is no foreign key: core's `SalesLine` does not know the store's table, and a used seller is never deleted.
  - Hibernate adds the column on both applications. The section `sales-line-seller` adds it on every database.
- The till sends `sellerId` on each line (`ProcessSaleRequestDTO.SaleLineDTO`). This applies to:
  - `process-sale`;
  - `save-pending`;
  - `update-pending`;
  - `complete-pending`.
- The free line of a FREE_QUANTITY promotion takes its paid line's seller. The split payment copies each held line's
  stored seller.
- The generic `/sales-line` API never writes `sellerId`: it is cleared on create and kept on update. Decision 6 rules
  out corrections after the sale.
- `SellerLines` checks the lines before anything is written:
  - at every save, an id no seller has gives 400 `SELLER_UNKNOWN` (params `sellerId`). An inactive seller passes:
    a ticket held before its seller's deactivation can still be paid.
  - with `SELLER_MODE` `MANDATORY`, a completing save (the sale, a held ticket paid, a split payment) with a line
    without a seller gives 409 `SELLER_REQUIRED`. Its params `lines` lists the positions, 1 for the first line of the
    request.
  - the tax stamp item (`TAX_STAMP`) is never asked for a seller, and a hold is never refused for a missing one.
  - module off: there is no `SellerLines`; the id is ignored and nothing is stored.
- The refusals go out through the sale endpoints like the convention refusals (`SalesHeaderAPI`).

## The lines read back (B5)

- Lines with a seller carry `sellerId`, `sellerCode` and `sellerName`. A line without a seller has none of these keys.
  `sellerCode` and `sellerName` are transient on `SalesLine` and are filled by `SellerNames` (one query per ticket,
  none when no line names a seller).
- Where they appear:
  - the sale's and the held ticket's answers;
  - `pending-sales` and `table-tickets`;
  - the split part;
  - `GET /sales-header/{id}/details`;
  - the return screen's `GET /return-header/ticket-details` lines;
  - a return's details: each line's seller is its sold line's (decision 5).
- `SellerNames` is a bean on every store, whether the module is on or off. A ticket sold while the module was on keeps
  its seller's name after it is switched off.

## The head office copies (B6)

- `TicketLineCopyDTO` and `ReturnLineCopyDTO` carry `sellerCode` and `sellerName`. A return line carries its sold
  line's.
- Both are `NON_NULL`. A line without a seller writes no key, so a copy without sellers has the JSON and the hash of
  before, and nothing is sent again after the upgrade.
- The head office stores them as sent in `ho_ticket_line` and `ho_return_line` (`seller_code nvarchar(20)`,
  `seller_name nvarchar(100)`, section `ho-line-seller`). It has no seller table and looks nothing up.

## The script (`db/3.7.0/update.sql`)

| Section | What |
|---|---|
| `seller-table` | the table `seller` and its two unique keys (store) |
| `sales-line-seller` | `sales_line.seller_id` and `ix_sales_line_seller` (every database) |
| `ho-line-seller` | the seller columns of `ho_ticket_line` and `ho_return_line` (head office) |
| `release-notes` | the French note of 3.7.0 |

Every section is guarded, re-runnable and in Hibernate's form:
- `SellerTableTest`, `SalesLineSellerColumnTest` and `HoLineSellerColumnsTest` compare it with SchemaExport;
- `run370.sh` ran it twice on the seven dev databases.

Deployment order: the head office before its stores. A store at 3.7.0 sends `sellerCode` / `sellerName`; a 3.6.0 head
office ignores them, because the DTOs ignore unknown fields, but the names would be lost.

## For the screens (front F1 to F5)

- `/config`:
  - `sellerEnabled` shows the Sellers page and the till's seller choice;
  - `sellerMode` says whether a seller is required at payment.
- The Sellers page reads `GET /sellers` and writes through the calls above (rights `read:admin-sellers` and
  `write:admin-sellers`). A used seller has no Delete action, and its code cannot change.
- The till loads `GET /sellers/till` once per session. It reads a card through the list's `cardNumber` and sends
  `sellerId` on each line.
- The till shows `SELLER_REQUIRED` against the positions in `params.lines`. On `SELLER_UNKNOWN`, the till reloads the
  list.
- The texts to add:
  - every `SELLER_*` code above;
  - `CONVENTION_PREFIX_SELLER_RANGE`;
  - the kind and the reason `SELLER_RANGE` on the convention side;
  - the subject `SELLER` and the six event codes in the Journal.

## Tests

| Step | Tests |
|---|---|
| B1 | `SellerKeyTest`, `AppConfigAPITest.sellers`, `ZZDataInitializerSellerTest`, `ZZDataInitializerRolesTest.sellerRightsGivenToAdmin` |
| B2 | `SellerTableTest` |
| B3 | `SellerServiceTest`, `SalesLineSellerColumnTest`, `ConventionCardsTest.sellerRange`, `ConventionServiceTest.prefixInTheSellerRange`, `ConventionCardImportTest.sellerRange` |
| B4 | `SellerSaleTest` |
| B5 | `SellerReadbackTest` |
| B6 | `SalesCopyMapperTest.sellers`, `HoLineSellerColumnsTest` |

`InstallationBeansProofTest` records five beans decided by `Installation.SELLER` (161 to 166): `SellerAPI`,
`SellerService`, `SellerCards`, `SellerEvents` and `SellerLines`.

## Next

- B7: the report per seller.
- Front F1 to F5.
- Later, outside 3.7.0: the seller on the printed ticket, and correcting a line's seller after the sale.
