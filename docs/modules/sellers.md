# Sellers ("Vendeurs", 3.7.0)

A seller ("conseiller de vente") is a person of the store's staff who sells on the floor without logging in. The cashier
puts a seller on each line of the ticket at the till (picked from a list or read from the seller's card). The back end
B1 to B7 and the screens (front F1 to F5 and the report's page) are built.

## The decisions (accepted 2026-12-06)

1. A seller list per store. 3.12.0: a store manages its own list (`ownership.sellers=LOCAL`, the default), or receives it from its
   headoffice (`HEAD_OFFICE`): see "Sellers from the headoffice".
2. The card numbers are `VND-` and six digits. The range is checked both ways: a seller card never takes a number
   another code of the till already holds, and a convention prefix or card cannot enter the `VND-` range.
3. The switch `seller.enabled` lives in the properties file. Absent or blank means false on a store, never an exception. The mode
   is the General setup row `SELLER_MODE` (`OPTIONAL` / `MANDATORY`, default `OPTIONAL`), not a properties line.
4. The mandatory mode is checked by the server too (409 `SELLER_REQUIRED`); the tax stamp line is exempt. Holding a
   ticket is always allowed without a seller.
5. A return takes its seller from the original sold line. `return_line` has no seller column.
6. A line's seller cannot be corrected after the sale in this version. The seller on the printed ticket comes later.
7. A seller once used (a ticket line names it) is deactivated, never deleted.
8. The head office copies carry the seller's code and name (B6).

## The switch and the mode (B1)

- `seller.enabled` (store, default false; `docs/config/reference-store.properties`).
  - Blank or `false`: off. It stays so in 3.14.0: a store is never given sellers at its till by itself.
  - Another value: off with one WARN.
  - On a headoffice (3.14.0: on without the line too, `false` hides it): it never sells, no seller bean of a store; 3.12.0: it manages the sellers of its stores
    (`isHeadOfficeSellersSet`, `Installation.HEAD_OFFICE_SELLERS`). Until 3.11.0 the line did nothing there but a WARN.
  - It is never a reason to stop a start. This follows the `convention.enabled` model
    (`NodeOwnership.isSellerSet`, `Installation.SELLER`).
- When the module is off there is no seller bean: `/sellers` answers 404, and a line's `sellerId` is ignored at a save.
- `GET /config`:
  - `sellerEnabled` (boolean);
  - `sellerMode`: `OPTIONAL` or `MANDATORY` when the module is on, null when it is off.
- The General setup row `SELLER_MODE`:
  - seeded `OPTIONAL` with the options `OPTIONAL,MANDATORY`, on a store with the module on only;
  - its label is "Vendeurs › Vendeur sur chaque ligne (facultatif ou obligatoire)";
  - 3.12.0: `MANDATORY` is refused while the store has no active seller (400 `SELLER_MODE_NO_ACTIVE_SELLER`, `SellerModeCheck`),
    on the General setup page and from the head office;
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
| `head_office_key` | varchar(36) | 3.12.0: the headoffice's seller this one is; null: the store's own |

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
| `SELLER_NO_CARD_LEFT` | 409 | the store gave its last card number (params `last`: `VND-900000`) |
| `SELLER_USED` | 409 | delete refused: the seller is used, so it is deactivated instead (params `code`) |

**The card (`SellerCards`).** The card number is `VND-000001`, `VND-000002`, and so on: the last number given plus
one. **A number given once is never given again** (3.12.0), whatever happens to the seller: a new card, deleted, taken over by the
headoffice, back to `LOCAL`. The last number is kept in `number_counter` (series `VND`), written in the seller's transaction; a database
without that row starts from its highest card. After `VND-900000`, the store's last one: 409 `SELLER_NO_CARD_LEFT`. It skips a number the till would already read as something else: an item's code or barcode (`item`,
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
- `SELLERS_REFUSED` (3.12.0, subject `SELLERS`, alert): such a list refused whole, with the reason; the store keeps its sellers.
- `SELLERS_RECEIVED` (3.12.0, subject `SELLERS`): a list of the headoffice changed something here, a line per seller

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
- No address writes a ticket line outside its ticket (`/sales-line` closed in 3.12.0, `sign-in.md`). Decision 6 rules out
  corrections after the sale.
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

## The report per seller (B7)

The store's page Rapports › Vendeurs reads `GET /sellers/report?dateFrom=&dateTo=&sellerId=` (`SellerReport`, store,
gated by `Installation.SELLER`). Every parameter is optional: `dateFrom` defaults to today, `dateTo` to `dateFrom`. A
period that ends before it starts is 400 `SELLER_REPORT_PERIOD` (params `from`, `to`), an unknown seller 404
`SELLER_NOT_FOUND`. The right is `read:admin-report-sellers` (`SellerSettings.REPORT`, given to ADMIN where the module
is on); without it, 403 `SELLER_FORBIDDEN`.

- **Sales**: the completed tickets of the period, with the sales report's amounts. `SalesReportService.LINE_KEPT` is
  the one formula: each line × (1 − the ticket discount %) × the share the loyalty points left. So the total row is
  the sales report's total for the same days. A row's tickets are the tickets with at least one of its lines: a
  ticket with two sellers counts once for each. The total counts each ticket once, so the rows can add up to more.
  Average basket = sales with VAT / tickets (null without a ticket).
- **Returns**: the completed returns whose date is in the period, whatever the sale's date. Each line goes on the
  seller of its original sales line, at what was given back: its share of the return's total (the lines are stored
  before the ticket discount and the points, the header's total after them). Net = sales − returns.
- **Rows**: every active seller (zeros included) and any seller with a sale or a return in the period, by sales with
  VAT, then code; "Sans vendeur" (`noSeller`) for the lines without one; `total` the store's. With a seller asked:
  that row only, no `noSeller`, and `total` stays the store's.
- **Rounding** (fixed after the screen test): the rows always add up to the total row. Each amount of the total is
  its sum rounded to 3 decimals, half up (the sales report's total as shown). The rows (every seller and "Sans
  vendeur", before a seller is picked out) share it: each row its amount cut to the thousandth, then the thousandths
  left to the rows with the largest remainders (`SellerReport.allocate`). A row is never more than 0.001 from its own
  rounding, and a seller's row is the same whether or not that seller is asked. Before, each row was rounded alone: a
  5% discount on a ticket of 12.308 left 11.6926 on its row, and the rows made 499.475 for a total of 499.474. The
  net and the average basket come from the shared amounts.
- Four queries whatever the period: the sellers, the sales per seller, the store's sales, the return lines.

The answer: `{ dateFrom, dateTo, sellerId, rows: [{ sellerId, code, name, active, tickets, quantity, salesHt,
salesTtc, averageBasket, returnsQuantity, returnsHt, returnsTtc, netHt, netTtc }], noSeller, total }` (amounts rounded
to 3 decimals).

The page (`SellerReport.vue`, rules in `src/libs/seller-report.js`): the stock reports' frame (`AdminListPage`, the
totals strip), the period (this month by default) and a seller (the till's list plus the sellers of the last answer),
the sellers' rows, then "Sans vendeur" and "Total magasin" in the table's foot. A note under the totals says that a
ticket with two sellers counts for each, with the count of tickets counted more than once in the period. Excel (every
figure apart) and print. In Rapports after Promotions, hidden with the module off (`SELLER_ROUTES`), its right on the
Roles page under the same rule.

**The tickets' Excel export**: the Lignes sheet has the columns "Code vendeur" and "Vendeur" after the item when a line
of the file has a seller (`TicketsHistoryExport` reads the names in one query per 1,000 sellers, none without one).

**A head office report**, not built: the copies already carry each line's `sellerCode` and `sellerName`
(`ho_ticket_line`, `ho_return_line`, B6). It would be one grouped query over the copies (by store and seller code,
the returns by their date), an endpoint and a page with a store filter: about a day. Its limits: the amounts would be
the copies' (the head office's sales report's), and a seller is known by code and name only (a renamed seller shows
under each name it was sent with).

## Sellers from the headoffice (3.12.0, ZEN)

The headoffice creates the sellers, says in which stores each one works and makes his card; a store that follows only consults them.
3.14.0: the headoffice shows the page by itself; a store follows with its line only, and nothing is sent before the list is validated:

| Where | Line | Without it |
|---|---|---|
| Headoffice | none; `seller.enabled=false`: no page, no API (404), nothing sent | the page is shown |
| Each store that follows | `ownership.sellers=HEAD_OFFICE`, with its `seller.enabled=true` | the store manages its own sellers, as before |

`ownership.sellers` missing or blank is `LOCAL` and never stops a start. `HEAD_OFFICE` needs `headoffice.url`; without
`seller.enabled=true` on the store it is ignored with one WARN. `GET /config`: `ownership.SELLERS`, `headOfficeSellersEnabled` (the
headoffice; `sellerEnabled` stays false there).

### The rules

1. **Nothing leaves before the validation** (`POST /validate`, once, at least one active seller). After it every change reaches the
   stores concerned within a heartbeat (3 minutes).
2. **The stores of a seller**: every store (the ones created later too), or chosen ones, as a promotion (`StoreTargets.checked`).
3. **A store receives its whole list**: the active sellers addressed to it. A seller of the store that is not in it becomes inactive, never
   deleted: a seller removed from the store, switched off, or the store's own. The old tickets, the held ones and the returns keep him; a held
   ticket is paid with him.
4. **Same code and same name** (capitals, accents and extra spaces apart): the same person, taken over with his history. His old
   card is not read any more.
5. **Same code, another name**: not applied. The store's own seller stays as he is, active, and the headoffice shows him. To settle it: give the
   headoffice's seller the same name (it is the same person); or, two persons, give the headoffice's seller another code and add the store's
   one to the list (else the store's own is absent from it: inactive). Once the list is validated, the code is locked: switch him off and
   create both with other codes. The other sellers of the list are applied.
6. **A name changed at the headoffice is still the same person**: each seller has a hidden key, kept on the store's row
   (`seller.head_office_key`). The names are compared only for a row that has not this key.
7. **The cards** start at `VND-900001` at the headoffice (`SellerCardNumbers`); a store's own ones stay below, also back in `LOCAL` with
   the headoffice's in its list. A number given once is never given again, in a store and at the headoffice (`ho_number_sequence`, series
   `VND`), also when its seller was deleted before the validation: an old card never reads as somebody else. A number an item, a loyalty card, a convention card or a badge known at the headoffice has is skipped.
8. **After the validation** a seller's code does not change any more (409 `SELLER_CODE_LOCKED`) and he is not deleted (409
   `SELLER_DELETE_LOCKED`): he is switched off.
9. **A mandatory seller** (`SELLER_MODE` = `MANDATORY` at the store): a list that would leave no active seller there is refused whole,
   `NO_ACTIVE_SELLER`; the store keeps its sellers and sells. It is asked again when the list changes, or once a seller is not mandatory there.
10. **The headoffice offline**: the store keeps its last list and sells, a restart included.
11. **Back to `LOCAL`** (the line, a restart): the store keeps the list and edits it; its new cards are its own part of the range. A seller given
    another code or name there is its own again. `HEAD_OFFICE` again: the list comes back at the next heartbeat.

### The headoffice (`headoffice.seller`)

Tables (`db/3.12.0/update.sql`, section `sellers-from-headoffice`): `ho_seller` (key, code, name, card, active), `ho_seller_store` (no row:
every store), `ho_seller_list` (the validation), `ho_seller_report` (what each store last told), `ho_seller_change` (the history),
`ho_store.owner_sellers`.

API `/admin/headoffice/sellers`. Rights, given to ADMIN with the switch only: `read:admin-headoffice-sellers`,
`write:admin-headoffice-sellers` (it reads too). Refusals `{error, code, params}`, 403 `SELLER_FORBIDDEN` `{permission}`.

| Call | Right | Answer |
|---|---|---|
| `GET /` | read | `[{id, code, name, cardNumber, active, allStores, storeIds, codeLocked}]`, active first, then by name |
| `GET /{id}` | read | one of them |
| `GET /state` | read | `{validated, validatedAt, validatedBy}` |
| `GET /history?page=0&size=50` | read | `{total, page, size, rows, people}`, the last change first, at most 200 a page, its filters below |
| `GET /stores` | read, or `read:admin-headoffice-stores` | every store, below |
| `POST /` `{code, name, allStores, storeIds}` | write | the new seller; no store named: every store |
| `PUT /{id}` `{code, name, allStores, storeIds}` | write | the seller; no store named: unchanged |
| `PUT /{id}/active` `{active}` | write | the seller |
| `POST /{id}/new-card` | write | the seller with another number |
| `DELETE /{id}` | write | `{deleted}`, before the validation only |
| `POST /validate` | write | the state; 409 `SELLER_LIST_EMPTY` without an active seller |

The refusals of a store's page (`SELLER_CODE_...`, `SELLER_NAME_...`, `SELLER_CODE_TAKEN`, `SELLER_NOT_FOUND`), and 400
`SELLER_STORES` (neither every store nor one, or an unknown one). Every change is in the headoffice's log with its user.

**The history** (`HoSellerHistory`, written in the transaction of the change; nothing when nothing changed). The event log is a store's
(`eventlog.enabled` stops the start of a headoffice): the headoffice keeps a history of its own, as for the payment methods. A row:
`{id, changedAt, changedBy, action, sellerCode, sellerName, changes}`, `action` `VALIDATED`, `CREATED`, `CHANGED`, `SWITCHED_ON`,
`SWITCHED_OFF`, `CARD_REPLACED`, `DELETED`, `changes` `[{field, old, new}]` on `code`, `name`, `cardNumber`, `stores` (their codes, or `ALL`).
3.13.0, its filters, done by the server with the pages (`ChangeFilter`, shared with the payment methods and the users of the stores): `from`
and `to` (YYYY-MM-DD, both days included), `action`, `by` (who did it), `text` (a part of the seller's code or name, any case). An unknown
action gives no row, a day that cannot be read is no filter. `people`: everybody who appears in the whole history, whatever the filters.

A store of `GET /stores`: `{storeId, code, name, active, lastContact, state, toldAt, reason, details, mandatory, conflicts, expected,
waiting}`; what is not known is absent.

| `state` | |
|---|---|
| `UNKNOWN` | never called |
| `TOO_OLD` | before 3.12.0 |
| `NOT_FOLLOWING` | manages its sellers itself |
| `NOT_VALIDATED` | waits for the validation |
| `WAITING` | does not have its present list yet |
| `RECEIVED` | has it |
| `REFUSED` | `reason` `NO_ACTIVE_SELLER`, or `UNREADABLE` (a store older than its headoffice, `details.value`) |
| `ERROR` | the store's database: `reason` `TECHNICAL_ERROR`, `details` `{kind, cause}`, tried again at each heartbeat |

`conflicts`: `[{code, name, storeName}]`, rule 5. `expected`, while the store has not its list: `{created, takenOver, switchedOff, refusal}`, each
one `[{code, name}]`: **what the list will do there, before the validation too** (`SellerListPlan`, the rules the store applies, run on what the
store told).

`waiting` (3.13.0), only in the state `WAITING` and once the store told its sellers: the codes of the sellers it does not have as they are now. A
seller is there when the store does not have him, has him under another name or code, switched off, or with another card, and when he is still
active there though its list does not have him any more (switched off, taken away from the store). **The others are received**: after one change,
only that seller waits. `conflicts` are never in it. `state` stays the one of the whole list.

The card is not among what a store tells. The headoffice therefore keeps, beside what the store told (`ToldSellers`, in
`ho_seller_report.report`, no new column), the cards of the last list the store is known to have: they are taken from that list at the
heartbeat where the version told is the present one. No date is compared: a store tells its sellers again at a start, with the list of the
day before. After an update from 3.12.0 the cards are known at the next heartbeat; until then every seller waits, as before.

### The store (`SellersDownHandler`, `SellerListWriter`)

- One record of the copies down `SELLERS`: the whole list of this store (`SellerListDTO`), its version made from its content. The heartbeat
  answer tells the version; another one than the store's: pulled at once, before the settings (a seller made mandatory needs the sellers).
- Written whole in one transaction, or not at all. Each start asks once more.
- Its event log: `SELLERS_RECEIVED` (what the list changed) and `SELLERS_REFUSED` (why; once for the same list and reason, a restart
  included). A technical error is not a refusal: it is in the log and in the state below.
- `GET /sellers/head-office-state` (`read:admin-sellers`; 404 where the store decides): `{state, version, receivedAt, conflicts, reason,
  details}`; `state` `RECEIVED`, `WAITING`, `REFUSED`, `ERROR`, `HEAD_OFFICE_NOT_READY` (not validated, or an older headoffice),
  `HEAD_OFFICE_OFF` (`seller.enabled=false` there, or no line before 3.14.0: the store keeps its sellers).

### The screens (front `libs/ho-sellers.js`, `tools/ho-sellers-check.mjs`)

- **One page**, `SellersManagement.vue`, for the headoffice (`/headoffice/settings/sellers`, menu Paramètres) and the stores. The
  headoffice adds: the state of the list, the tabs Vendeurs, Magasins and Historique (the payment methods' components), the stores of a
  seller (`PromotionStoresField`, a store that manages its own sellers cannot be chosen, as for the promotions), where each store is
  with him, a box per row to print several cards. The states are read again every 30 seconds.
  Where each store is with a seller is his own state (3.13.0, `sellerState`): "Reçu" while the store waits for the list because of
  another seller. The tab Magasins and the Stores page keep the state of the whole list.
  3.13.0, the headoffice's page: the lists' card "Filtres" with Magasin (who is addressed to it, "Tous les magasins" included) and Réception
  ("Reçu", "En attente", "Refusé": the list refused, an error, another name there; "Non envoyé": the list not validated, or no store that
  follows; with a store chosen, the reception in that store), filtered in the page (`sellerInFilters`); the tab Magasins by pages with a search
  (`SellerStores`' `storeIds`); the tab Historique with its card "Filtres" and the lists' footer, filtered by the server
  (`PaymentMethodHistory.vue`). 3.14.0: the search and the state (the active ones at first) are in the card too, first, and the search of the tab Magasins in its
  own; "Effacer les filtres" gives the page as it opens. A store's own page has no card: its search and state stay above the table.
- **"Aperçu et validation"** opens a large window (`SellerStores.vue`): per store, who is created, taken over, switched off or has another
  name, and whether the store will refuse. "Valider la liste" then asks, and says that the old cards stop working.
- The Stores page: an orange badge while a store has not the list, the state and its reason in the details, "Vendeurs" among what the
  headoffice manages.
- **A store that follows**: the page is read only, with the state of the list in one message. Its cards can still be printed.
- **The till** is unchanged: a `VND-` card it does not know makes it read the sellers once more, so a new card works without reloading the
  page. The lines of the ticket are not touched.
- Every change of `/sellers` (POST, PUT, DELETE, a new card) is 409 `SELLER_HEAD_OFFICE_DECIDES`, the headoffice reachable or not.

**What a store tells**, in its heartbeat, only when the headoffice does not have it (its mark): the code, the name, the state and the key of each
of its sellers, whether a seller is mandatory, the version applied, the refusal. Nothing from a store that decides itself.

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
office ignores them, because the DTOs ignore unknown fields, but the names would be lost. After the upgrade every user
signs out and in again: the screen reads the rights at sign-in, so the Sellers menu and the report stay hidden in a
session opened before (`docs/deploy-note.md`, "Upgrade from 3.6.0 to 3.7.0").

## For the screens (front F1 to F5, built 2026-12-06)

The rules of a line's seller live in one front file, `src/libs/sellers.js`; `tools/sellers-check.mjs` proves them and
their place in the code. With the module off nothing of this shows anywhere (the getter `appConfig/sellerEnabled` is
false on a head office too).

- **The config** (F1): `sellerEnabled` and `sellerMode` from `/config`, the getters `appConfig/sellerEnabled` and
  `appConfig/sellerMandatory`.
- **The Sellers page** (F1), `/admin/sellers`, `SellersManagement.vue`: in the store menu's Users group, after
  Utilisateurs, hidden with the module off (`SELLER_ROUTES`; the route sends home too). The list is data (code, name,
  card, state, used), filtered by state and searched; a row opens a wide window: the identity on the left (the code
  locked once used, the active switch), the card on the right (its barcode, "Imprimer la carte", "Nouvelle carte").
  Delete only for a seller never used. "Imprimer les cartes" prints the active sellers' cards (credit-card size,
  CODE128, `src/libs/seller-cards.js`). The two rights on the Roles page, hidden with the module off. `SELLER_MODE` on
  General setup, "Caisse et clôture" tab, its own sub-section (`AdminLabels`: "Caisse et clôture › Vendeur sur chaque
  ligne").
- **The till's sellers** (F1): `GET /sellers/till` read when the items screen opens (after `/config`), again when the
  list opens and once for a card not in it. `currentSeller` in the POS state, kept in the reload snapshot; back to none
  with the cart (`CLEAR_CART`: a sale, a held ticket, an emptied cart, a user change) and back to the tables.
- **The scan** (F2): a `VND-` text in the existing scan field is read as a card before any item lookup; its seller
  becomes the current one (a short toast "Vendeur : X"); a card of nobody is said like an unknown barcode. A new line
  copies the current seller; a scan merges only into a line of the same item and the same seller.
- **On the screen** (F3): the current seller in the info line after the cashier (cut with "…"), a tap opens the list
  ("Sans vendeur" first); a seller mark on each cart line in its title row, like the "0 pt" badge (muted without a
  seller, amber in the mandatory mode), a tap changes that line only. No button added, no height changed.
- **The payloads** (F4): `sellerId` on each line of the sale, the held ticket and the table's ticket; read back on a
  recall and a table reopened. Mandatory mode: the payment page does not open, and the sale is not sent, while a line
  has none; a `SELLER_REQUIRED` answer's `params.lines` (positions in the request, which is the cart's order) are
  read back as cart lines. The lines are named by their items, short (cut with "…", three then "+N"), in the message
  and in the seller list's title ("Vendeur de « CHEMISE — S / Noir »"), never by a position: the cart shows the
  newest line on top, so the numbers read reversed (screen test, 2026-12-06). `SELLER_UNKNOWN`: the list read again, the lines of a seller gone left without one
  (`pos/forgetGoneSellers`), the ticket kept.
- **Read back** (F5): a seller column in the ticket history (a store with the module on; the head office's history
  shows it when the store's lines carry one), the seller beside the item code on the return screen.
- **The texts** (fr, en, ar): every `SELLER_*` refusal, `CONVENTION_PREFIX_SELLER_RANGE`, the reserved kind and the
  import reason `SELLER_RANGE`, the Journal's subject `SELLER` and its six events.

## Tests

| Step | Tests |
|---|---|
| B1 | `SellerKeyTest`, `AppConfigAPITest.sellers`, `ZZDataInitializerSellerTest`, `ZZDataInitializerRolesTest.sellerRightsGivenToAdmin` |
| B2 | `SellerTableTest` |
| B3 | `SellerServiceTest`, `SalesLineSellerColumnTest`, `ConventionCardsTest.sellerRange`, `ConventionServiceTest.prefixInTheSellerRange`, `ConventionCardImportTest.sellerRange` |
| B4 | `SellerSaleTest` |
| B5 | `SellerReadbackTest` |
| B6 | `SalesCopyMapperTest.sellers`, `HoLineSellerColumnsTest` |
| B7 | `SellerReportTest` (the figures, the returns, the total equal to the sales report's, the rows, one seller, the refusals, the rows adding up to the total with a ticket discount), `TicketsHistoryExportTest` (the seller of a line), `ZZDataInitializerRolesTest.sellerRightsGivenToAdmin` |

3.12.0, from the headoffice: `SellersRoundTripTest` (network-tests: both sides on their databases, every rule above; 3.13.0: `whichSellersWait`, `aCardWaits`, `cardsOfAnOlderReport`), `HoSellerTablesTest`,
`SellerKeyTest`, `ApplicationModeOwnershipTest.sellers`, `HeadOfficeContextTest.sellersOfTheStores`.

`InstallationBeansProofTest` records six beans decided by `Installation.SELLER` (161 to 167): `SellerAPI`,
`SellerService`, `SellerCards`, `SellerEvents`, `SellerLines` and `SellerReport`. Front: `tools/sellers-check.mjs`
(the report's rules, its place, its texts) and `tools/excel-exports-check.mjs` (the seller columns).

## Next

- The screen tests of F1 to F5 and of the report.
- A head office report per seller, if asked (see "The report per seller").
- Later, outside 3.7.0: the seller on the printed ticket, and correcting a line's seller after the sale.
