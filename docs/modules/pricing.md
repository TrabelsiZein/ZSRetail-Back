# Dynamic Pricing (SalesPrice & SalesDiscount)

**Status**: ✅ Complete

**Overview:**
- Integrated `SalesPrice` and `SalesDiscount` tables for dynamic pricing and discount calculation
- Implements best-value selection logic (lowest price, highest discount) without priority
- Configuration-driven feature toggle via `pos.pricing.enable-sales-price-group` property
- Only calculates prices when adding items to cart (not for display in POS grid)

**Key Features:**

### Pricing Logic (SalesPrice)
- **Best-Value Selection**: Finds all matching records and selects the **lowest price** (best for customer)
- **Match Criteria**: Customer Price Group → Customer → All Customers (all checked, best wins)
- **Date Validation**: `startingDate <= currentDate` and `endingDate >= currentDate` (null = always valid)
- **VAT Handling**: `Price_Includes_VAT` field determines if price is HT or TTC
  - Backend always returns HT prices (converts TTC to HT if needed)
  - Frontend receives HT prices and applies VAT for display
- **Default Customer**: Uses default customer from `GeneralSetup` (PASSENGER_CUSTOMER) if `customerId` is null

### Discount Logic (SalesDiscount)
- **Best-Value Selection**: Finds all matching records and selects the **highest discount percentage**
- **Type Priority**: Item Disc. Group → Item (both checked, best wins)
- **Sales Type Matching**: Customer Disc. Group → Customer → All Customers (all checked, best wins)
- **Date Validation**: Same as SalesPrice (null dates = always valid)

### A discount per item (3.12.0, ZEN)

A discount percentage kept on the item, with its dates: `item_discount` (`ItemDiscount`, core: a store and a head office). Never a
price: `item.unitPrice` is not changed. Not a promotion: it behaves as a discount read from the ERP (source `SALES_DISCOUNT`).
The table and the price calculation (B1), the changes at the head office, from Excel or by hand (B2, below), their copy to the
stores (B3: `head-office.md`, "The discounts per item in the stores").

**The table**: `code` (an ERP item number, for all its variants, or one item code), `percentage` (above 0, below 100, 8 decimals
kept), `start_date`, `end_date` (its last day; empty: permanent), `origin` (LOCAL, or HEAD_OFFICE for a copy received),
`file_name` (empty: by hand), the audit columns (`active` is not looked at). Unique on `code` + `start_date`. Script:
`db/3.12.0/update.sql`, section `item-discount`.

**Which percentage counts on a day** (`ItemDiscounts`, `ItemDiscountsOfDay`): among the rows of the item's own code, the one with
the latest start date reached; when its end is passed, none. None in force on its own code: the same with its ERP item number.
So a percentage to come waits while today's goes on, and an older one never comes back after a newer one ends.

| Rows | Today |
|---|---|
| 20 % permanent, 30 % from tomorrow | 20 %, then 30 % tomorrow |
| 20 % permanent, then 30 % ended yesterday | none |
| the ERP number at 20 %, one variant at 30 % | that variant 30 %, the others 20 % |

**In the price** (`PricingService`): given whatever `pos.pricing.enable-sales-price-group` says. With the setting on, the higher of the
ERP's discount and this one; a tie is the item's (`PricingResult.fromItemDiscount`). Then as any ERP discount: the better one
between it and a promotion, never both, a tie keeps it; the ticket promotion after, on the total. Article at 100, VAT included, at
20 %: alone 80; with a promotion of 10 % 80, of 20 % 80, of 40 % 60; a ticket promotion of 10 %: 72.

- **An item in clearance** (sold below its public price): the percentage is off its **public price**, and the customer gets the
  better of the two prices, never both. `PricingService` turns it into the percentage that takes the price sold to the public price
  less it (VAT included, to the millime), or into none when the clearance price is already as low; the price sold and the promotions
  on it do not change. The item stays soldé, and its line a clearance line for the points.

  | Public 19.500, sold 7.000 | Pays |
  |---|---|
  | 20 % (15.600), or 28.71794872 % (13.900) | 7.000, no discount on the line |
  | 70 % | 5.850 (16.42857143 % of 7.000) |
  | 74.35897436 % (5.000) | 5.000 (28.57142857 %, `SALES_DISCOUNT`) |
  | the same, a promotion of 40 % / of 10 % | 4.200, `PROMOTION` / 5.000, `SALES_DISCOUNT` |

- **"Buy N, get M free"** no longer always wins over it, and it makes the article **soldé** for a promotion's condition:
  `promotion.md`, "A free promotion against a discount per item" and "Soldé condition". **"Buy A, get B"** when B has such a
  discount: the one that gives more on B's line (same file, "Buy A, get B" against a discount per item).
- **At the till**: no right is asked (`TillRightsGuard` finds it in the price). A held ticket and a bill paid in parts keep it.
- **Changed while a cart is open** (lowered, removed, its end passed at midnight; raised or started, below): the sale is refused with 409
  `ITEM_DISCOUNT_CHANGED`, no right is asked, and none (role or badge) lets it pass; the till prices the cart again and shows the
  new total. A direct sale, a ticket put on hold, updated or paid, an exchange (nothing of it saved). A held ticket keeps what it
  holds when its item's was lowered, so a bill paid in parts does too.
- **Raised or started while a cart is open** (15 % then 30 %): the same refusal, `raised: true` on the line, a held ticket's included, so
  the customer gets the discount of now and the cashier the same message. Such a line is sent below it: at the item's own discount, without
  any (`sent` 0), or at a promotion that gives less now. Not refused: a discount typed by the cashier, a line of a "buy N, get M free"
  (what it pays depends on the whole cart), a line at a promotion with a convention's card (the card's limit), a bill paid in parts.
  Checked on the drawn carts: a price the engine has just given is never refused (`PromotionRandomCartsTest`).
- Both only with `pos.pricing.enable-sales-price-group` off, where a `SALES_DISCOUNT` can only be the item's own; with it on, the
  answer stays 403 `APPLY_LINE_DISCOUNT`. A `SALES_DISCOUNT` made by hand never passes (too high, or an amount without a percentage).

  ```json
  {"error":"The discount of an item has changed on 1 line(s): the ticket must be priced again.","code":"ITEM_DISCOUNT_CHANGED",
   "params":{"lines":[{"lineIndex":1,"itemId":70061,"itemCode":"70061~S","itemName":"Chemise","sent":20.0,"now":0.0}]}}
  ```
  `lineIndex` from 0 in the lines sent; `sent` null: an amount without a percentage; `now` 0: no discount any more. `now` is the
  percentage of the line, so on an item in clearance the one worked out from the public price.
- **Loyalty**: its line is a discounted line (`promotionLinesEarnPoints`), never a clearance one (`clearanceLinesEarnPoints`).
- **The explanation** (`POST /price-calculate/explain`): `itemDiscount` (`percentage`: the one kept on the item, `startDate`,
  `endDate`, `applied`: it is the line's discount), left out when the item has none in force.
- **With an ERP sales price** (the setting on) the line keeps the source `SALES_PRICE`, as with an ERP discount today: see
  `roadmap/open-points.md`, "A line with an ERP sales price and a discount earns points".

**Queries.** Table empty: none (whether it holds a row is known in memory, looked at again after every write of the application).
Table used: one query per price call, for all the lines of the cart, and one per cart pass, through the unique index
(`code`, `start_date`). A write that does not go through JPA (a batch, a bulk delete) calls `ItemDiscounts.written()`. Rows
written by a script into an empty table are seen at the next start.

Tests: `ItemDiscountTableTest` (the script, the dates, the queries counted), `ItemDiscountPricingTest` (the engine), `ItemDiscountCrossTest` ("buy A, get B"),
`ItemDiscountSaleTest` (rights, changed while the cart is open, held ticket, bill in parts, points), `ItemDiscountChangedAPITest`,
`PromotionListFiltersTest.soldeByItsDiscounts`.

### The import of the discounts per item (3.12.0, head office)

Project `headoffice`, package `itemdiscount`. `ItemDiscountFile` reads the .xlsx, `ItemDiscountPlan` computes what the lines do (no
database), `ItemDiscountChanges` is the **only place that writes** `item_discount` at the head office: it knows the codes changed.
`item.unitPrice` is never written.

**The file**: first visible sheet (a hidden one is skipped), columns found by name (French or English), others ignored: the item number, and "Remise %" or "Nouveau
prix TTC" or both. 20,000 lines, 5 MB at most. The sheet is read as a stream (`XlsxFirstSheet`, core) and the reading stops at line
20,001: files of 20,000, 300,000 and 600,000 rows are read or refused with 32 MB of memory, where 600,000 rows took 1.3 GB. The
file's list of texts is still kept whole (it comes before the lines), so a file made of long texts takes more; one larger than 200 MB
once unzipped is refused before it is read (`_FILE_NOT_XLSX`).

- Item number: an ERP item number (all its variants), else an item code, else a barcode (that one item).
- A formula is read by the value Excel gave it. One never calculated (a file written by a program and never opened in Excel) has no
  value: its line is refused, `NO_VALUE`, for the percentage as for the new price, even with the other one filled. It is not a 0:
  only a 0 typed, or a formula that gives 0, removes the discount. To solve: open the file in Excel, save it, import it.
- Percentage: 20, "20 %", "20,5", a cell shown 20 %; 0 removes. A plain number between 0 and 1 is refused as doubtful ("0,5 %" is
  accepted). Below 0, 100 or more: refused.
- New price: % = (1 - new price / current price) x 100, 8 decimals. Current price: `item.unitPrice` with its VAT, to the millime.
  Refused when it is 0 or less, not below the current price, or the item has no price. On an ERP number whose active variants
  have different prices: one row per variant, and the number's own row stops. One variant already at that price or below refuses
  the whole line and names it.
- Both: accepted when they agree to 0.01 point; the percentage of the new price is kept (it is exact).
- The same item twice: the same value counts once (`REPEATED`), different values are all refused.

**From the start date D** (today by default, never before) **to an end date** (none: permanent), for the whole file:

| The line | From D |
|---|---|
| a percentage | replaces the one there: the old row ends the day before D; the same start date: the row is overwritten |
| 0 | the discount stops; the ones planned after D are deleted |
| an ERP item number | the own rows of its variants stop too, except a variant with its own line in the file |
| not in the file | ADD: nothing changes. REPLACE: it stops |
| refused | its item keeps what it has |

- A percentage planned after D: ADD keeps it (the new row ends the day before it), REPLACE deletes it. The preview says so.
- So a code never has two rows on the same day; the list's filter counts on it.
- A refused variant without a row of its own, when its ERP number changes: the number's valid line decides for it too (warning
  `TAKES_NUMBER_PERCENTAGE`); the number stopped by REPLACE: the variant gets a row of its own with its present percentage and end
  (`KEEPS_PRESENT_PERCENTAGE`).
- An inactive item or a pack is refused (`NOT_AVAILABLE`), except to remove its discount.

**Preview, then confirmation.** The preview writes nothing and nothing is kept: the confirmation sends the file again with the
preview's `startDate` and `fingerprint`, computes again, and is refused when the result is another one (a price, an item or a
percentage changed). Then one transaction, all or nothing; the refused lines are left out. One change at a time.

**The API**, `/admin/headoffice/item-discounts`. The import, the change, the removal and the cancellations ask for `write:admin-item-discounts` (given to
ADMIN at the start while `itemdiscount.enabled` is on), the history for `read:admin-headoffice-items`; else 403 `ITEM_DISCOUNT_FORBIDDEN`. A refusal is `{error, code,
params}`. Dates are `yyyy-MM-dd`.

| Call | What |
|---|---|
| `GET /template?lang=fr\|en` | the empty file with its help sheet |
| `POST /preview` (multipart: `file`, `startDate`, `endDate`, `mode` ADD / REPLACE) | the counts and at most 200 lines per status |
| `POST /preview/export` (the same, and `lang` fr / en / ar) | the complete result, .xlsx |
| `POST /import` (the same, `startDate` required, `fingerprint`, `acceptUnknown`) | writes it |
| `POST /item` (JSON: `code`, `percentage` or `newPrice`, `startDate`, `endDate`, `dryRun`) | one ERP number or one item code, as a line in ADD; here 0.5 is 0.5 % |
| `DELETE /item?code=&startDate=&dryRun=` | removes it |
| `DELETE /item/planned?code=&startDate=&dryRun=` | cancels the planned change of one code that starts that day |
| `POST /changes/{id}/cancel?dryRun=` | cancels a whole change of the history |
| `GET /changes?page=&size=` | the history, the last first |
| `GET /changes/{id}/lines?page=&size=` | the codes a change changed, before and after |
| `GET /changes/item?code=&page=&size=` | the history of an ERP number with its variants, or of one item (with its number) |
| `GET /stores` | for the Stores page: whether each store has the last change, and since when (`head-office.md`, "What each store has"). Asks for `read:admin-headoffice-stores` |
| `GET /stores-without` | the active stores that will not receive the discounts, by code; `[]`: all receive them. Asks for `write:admin-item-discounts` |

`/stores-without`: `[{"id":4,"code":"STORE-C","name":"Boutique C","appVersion":"3.11.0","reason":"VERSION_TOO_OLD"}]`; reasons:
`VERSION_UNKNOWN` (never heard, `appVersion` null), `VERSION_TOO_OLD` (below 3.12.0), `PROMOTIONS_NOT_HEAD_OFFICE`.

Preview (the lists shortened; a value that does not exist is left out of a line):
```json
{"fileName":"soldes.xlsx","startDate":"2027-01-01","endDate":"2027-02-01","mode":"REPLACE","fingerprint":"df199bb4…","lines":4,
 "counts":{"NEW":1,"CHANGED":1,"UNCHANGED":0,"REMOVED":0,"REFUSED":2,"REPEATED":0},
 "stoppedNotInFile":1,"codesChanged":4,"plannedDeleted":0,"warned":1,"unknown":1,"linesPerStatus":200,
 "content":{
  "NEW":[{"row":3,"reference":"80012","code":"80012","itemNumber":true,"name":"Article 80012","variants":2,
    "currentPriceMin":80.000,"currentPriceMax":100.000,"newPercentageMin":37.5,"newPercentageMax":50,
    "finalPriceMin":50.000,"finalPriceMax":50.000,"status":"NEW","params":{},"warnings":[],
    "byVariant":[{"code":"80012~1","variant":"Taille 1","currentPrice":100.000,"percentage":50,"finalPrice":50.000}]}],
  "CHANGED":[{"row":2,"reference":"70061","code":"70061","itemNumber":true,"name":"Article 70061","variants":2,
    "currentPriceMin":59.900,"currentPriceMax":59.900,"oldPercentageMin":10,"oldPercentageMax":10,
    "newPercentageMin":33.38898164,"newPercentageMax":33.38898164,"finalPriceMin":39.900,"finalPriceMax":39.900,
    "status":"CHANGED","params":{},"warnings":[{"code":"PERMANENT_LOST","params":{"percentage":10}}]}],
  "REFUSED":[{"row":5,"reference":"ZZ9","status":"REFUSED","reason":"NOT_FOUND","params":{},"warnings":[]}],
  "UNCHANGED":[],"REMOVED":[],"REPEATED":[],"NOT_IN_FILE":[],"WARNED":[]}}
```
`counts` are the lines of the file; `stoppedNotInFile` and `content.NOT_IN_FILE` the codes REPLACE stops; `content.WARNED` the lines
with a warning, whatever their status. The percentages are the ones the items really have on the start date.

- Import: `{"changeId":2,"codesChanged":4,"counts":{…},"stoppedNotInFile":1}`; `changeId` null: nothing changed, nothing written.
- One item: `{"changeId":3,"codesChanged":1,"startDate":"2026-12-23","endDate":null,"line":{…}}`, the line as in the preview. Refused:
  400 with the reason as its code, `{"error":"…","code":"PRICE_NOT_BELOW","params":{"code":"A1","currentPrice":100.000}}`.
- `/changes`: `{"content":[{"id":3,"at":"2026-12-23T09:40:50","by":"zen","userName":"Responsable ZEN","kind":"SET","fileName":null,
  "startDate":"2026-12-23","endDate":null,"mode":"ADD","codesChanged":1,"linesRead":1,"linesNew":1,"linesChanged":0,
  "linesUnchanged":0,"linesRemoved":0,"linesRefused":0,"linesRepeated":0,"stoppedNotInFile":0,"codesCancelled":0,
  "cancelsId":null,"cancelledAt":null,"cancelledByName":null,"cancelled":false,"cancellable":true}],"page":0,"size":50,
  "totalElements":4}`; `kind`: IMPORT, SET, REMOVE, CANCEL (`cancelsId`: the change it cancels). `cancelled`: all its codes are;
  `codesCancelled`: how many (some, when they were cancelled one by one). `cancellable` does not say whether a code was changed
  since: the preview does.
- `/changes/{id}/lines`: `{"content":[{"code":"70061","oldPercentage":10,"oldStartDate":"2026-12-23","oldEndDate":null,
  "newPercentage":33.38898164,"newStartDate":"2027-01-01","newEndDate":"2027-02-01","plannedDeleted":0,"itemNumber":true,
  "name":"Article 70061","variant":null,"cancelledByChangeId":null}],…}`; `/changes/item`: the change's fields and the code's
  together.
- A cancellation, its preview (`dryRun=true`, `changeId` null) as well: `{"changeId":6,"cancelsId":5,"startDate":"2027-01-01",
  "codesChanged":1,"codesBack":1,"codesNone":0,"plannedRestored":0,"lines":[{"code":"70061","oldPercentage":30,"oldStartDate":"2027-01-01","oldEndDate":null,
  "newPercentage":20,"newStartDate":"2026-12-23","newEndDate":null,"itemNumber":true,"name":"Article 70061","variant":null}]}`:
  `old`: what is there, `new`: what comes back (empty: nothing), on the change's start date; 200 lines at most.
  Over all the codes, on the later of today and the change's start date: `codesBack`: a previous percentage applies again (its own,
  or, for a variant without one, its ERP item number's); `codesNone`: all the others, a previous discount ended since among them. The
  two add up to `codesChanged`.

| Codes | |
|---|---|
| The whole file (400) | `ITEM_DISCOUNT_FILE_EMPTY`, `_FILE_TOO_BIG` (maxKb), `_FILE_NOT_XLSX`, `_FILE_NO_HEADER` (expected), `_FILE_TOO_MANY_ROWS` (max), `_START_PAST`, `_END_BEFORE_START`, `_MODE`, `_NOTHING_VALID` |
| The confirmation (409) | `ITEM_DISCOUNT_PREVIEW_CHANGED`; `ITEM_DISCOUNT_BUSY` (another change is being written); `ITEM_DISCOUNT_UNKNOWN_LINES` (lines): REPLACE with numbers no item has, until `acceptUnknown=true` |
| A cancellation | 409 `ITEM_DISCOUNT_CHANGED_SINCE` (id, count, codes: the first 50); 409 `_ALREADY_CANCELLED`; 409 `_NOT_CANCELLABLE` (a cancellation, or a change written before 3.12.0 kept its rows); 409 `_FROM_NUMBER` (code, number, startDate: cancel it for the number); 400 `_ALREADY_STARTED`; 404 `_NOT_PLANNED`, `_CHANGE_NOT_FOUND`; 409 `_BUSY` |
| Reasons of a line | `EMPTY`, `CHANGED_BY_EXCEL`, `NOT_FOUND`, `NOT_AVAILABLE`, `NO_VALUE`, `PERCENTAGE_UNREADABLE`, `PERCENTAGE_DOUBTFUL`, `PERCENTAGE_OUT_OF_RANGE`, `PRICE_UNREADABLE`, `PRICE_NOT_ABOVE_ZERO`, `NO_PRICE` (code), `PRICE_NOT_BELOW` (code, currentPrice), `PRICE_NOT_REACHED`, `VALUES_DISAGREE` (code, currentPrice, percentage), `DUPLICATE_DIFFERENT` (rows) |
| Warnings | `HIGH_PERCENTAGE` (70 or more), `STILL_DISCOUNTED_BY_NUMBER` (percentage, number), `TAKES_NUMBER_PERCENTAGE`, `KEEPS_PRESENT_PERCENTAGE`, `PERMANENT_LOST` (the new one has an end), `PLANNED_AFTER` (percentage, startDate, deleted), `IN_CLEARANCE` (at a point de stock) |

**The cancellation.** Planning a percentage ends the one before; removing the planned one does not bring the old end date back. Only a
cancellation does: every code gets back the rows of `item_discount` it had just before the change, as they were (id apart): the end
dates, the own rows of the variants a line on their ERP number had stopped, the planned rows that were deleted.
- One planned change: by its code and its start date, with the variants its line had stopped. It undoes the last change made for that
  day: 30 then 35 planned for the same day gives the 30 back. A variant stopped by its number is refused (`_FROM_NUMBER`). A
  planned removal is cancelled the same way.
- A whole change, started or not. Codes already cancelled one by one are skipped.
- Refused, nothing written, when one of the codes is no longer as the change left it: the later change is cancelled first. All or
  nothing.
- Of an item number, its answer says `variantsKept`: its variants with a discount of their own from that day on (in force or planned) that
  the cancellation does not touch; on each item number's line too when a whole change is cancelled.
- A cancellation is a change: a `CANCEL` row of the history, sent to the stores as any other; the tickets sold do not change. It is
  not cancellable itself: import, or set the percentage, again.

**The history**: `ho_item_discount_change` (who, when, file, dates, mode, counts), `ho_item_discount_change_line` (one row per code
really changed; `line_code`: the code of the line that did it) and `ho_item_discount_change_row` (the rows of `item_discount` a change
was about to end, overwrite or delete), written in the transaction of the change; a head office only. A change
made by hand on one item is read with its `code` (its lines' `line_code`: a number, whatever the variants it stopped), for the list. A head office has no event log.

**The Items page**: `head-office.md`, "Discounts per item".

**The store's screens** (`StoreItemCatalogueAPI`, read only): the column and the filter of the Articles page and the "Remise" tab of the item
card, by the head office's own code (`ItemDiscountReads` and `ItemDiscountRows`, core). They need no key: they appear once the store holds a
discount (`ItemDiscounts.used()`, in memory), said by `GET /item-catalogue/filters` `withItemDiscounts`. A store holds the ones in force and
planned; who set them, when and the file stay at the head office. No address of the store writes one (`StoreContextTest`): only the copy from the
head office does. A head office's own "Gestion des articles" page (the store's page on the head office's list) does not show them.
Measured on a ZEN own store (172,641 items, 23,433 lines, 10,000 discounts in a temporary table): the list 1.0 to 1.1 s as before, 10 ms
more for the discounts of a page of 20, 20 ms for 100; the filters "en cours" 1.0 to 1.1 s, "prévue" 0.7 s, "sans" 1.9 s; the card's tab 1 ms.

**The switch `itemdiscount.enabled`** (head office only, as `convention.enabled`): `true` or `false`; absent or blank: off; another
value: off with one WARN, never a stop. `GET /config` says it: `itemDiscountEnabled` (always `false` on a store, which does not need
the key). Off:
- every call of `/admin/headoffice/item-discounts` answers 404; the Items list and card hold no discount, their filter `discount` is
  ignored, and no query is made for them;
- ADMIN is not given `write:admin-item-discounts` (a role that already has it keeps it: it opens nothing);
- **no price changes**: the discounts there go on applying and being sent to the stores. One WARN at the start says how many item codes
  have one in force or planned.

**Measured** on ZEN's catalogue (`zen_own_headoffice`, 172,641 items, the discounts in temporary tables): 20,000 item codes with a new
price: preview 3.6 s, confirmation 4 to 7 s; 20,000 ERP numbers in REPLACE over 20,000 rows: 2.8 s and 9.3 s; the complete result in
Excel 1 s more than a preview. Cancelling 20,000 codes: 6 to 9 s, 40,000: 12 to 19 s, a good part of it in the test's own list of the changes for the stores, not
in the application; the preview of 40,000: 2 s; one planned change 0.2 s.

Tests: `ItemDiscountChangesTest` (every rule, down to the rows), `ItemDiscountCancelTest`, `ItemDiscountCancelAnyOrderTest`, `ItemDiscountAPITest`, `ItemDiscountReadsTest`,
`StoreItemDiscountsTest` (the store's screens), `ItemDiscountHistoryTablesTest` (the script), `ItemDiscountKeyTest` (the switch), `XlsxFirstSheetTest` (the reading: the
cells as the whole workbook gives them, the files made to block the server).

### Implementation Details

**Backend:**
- **New Enums**: `SalesPriceType`, `SalesDiscountType`, `SalesDiscountSalesType`
- **Entities**: 
  - `SalesPrice`: Added `priceIncludesVat` (Boolean), dates changed to `LocalDate`, `salesType` as enum
  - `SalesDiscount`: Dates changed to `LocalDate`, `type` and `salesType` as enums
  - `Item`: Added `itemDiscGroup` field
- **Service**: `PricingService` with `calculateItemPrice()` method
  - Single query approach: Finds all matches, database sorts, returns best value
  - Optimized indexes for best-value selection queries
- **Repository Queries**:
  - `SalesPriceRepository.findAllMatchingSalesPrices()`: Returns all matches ordered by `unitPrice ASC`
  - `SalesDiscountRepository.findAllMatchingDiscounts()`: Returns all matches ordered by `lineDiscount DESC`
- **API Endpoints**:
  - `POST /price-calculate`: the price of an item for a customer (`GET /item/{itemId}/calculate-price`, which the till no longer called, closed in 3.12.0)
  - `GET /item/pricing-config`: Returns pricing feature enabled status
- **ERP Sync**: 
  - `ErpItemBootstrapService` handles `priceIncludesVat`, `itemDiscGroup`, enum conversion
  - Skips saving records if enum conversion fails (logs warning)
  - Defaults `startingDate` to `LocalDate.now()` if null from ERP

**Frontend:**
- **ItemSelection.vue**: 
  - Calls `/price-calculate` when adding items to cart (if pricing enabled)
  - Loads default customer on mount to prevent false "customer change" detection
  - Auto-recalculates cart when customer changes (detected via sessionStorage)
- **CustomerList.vue** (POS):
  - Server-side pagination with search (only active customers)
  - Visual selection indicator: Green highlighted row + checkmark icon
  - Info alert when selected customer not in current page: "Selected customer: [name] ([code])"
  - Always returns to ItemSelection when customer is changed (ensures recalculation)
- **CustomerManagement.vue** (Admin):
  - Server-side pagination with search and status filter
  - Prevents setting inactive customers as default (frontend + backend validation)
  - Shows status column (active/inactive)

**Performance Optimizations:**
- Database indexes optimized for best-value queries:
  - `idx_sales_price_best_value`: `(item_no, unit_price, starting_date)`
  - `idx_sales_discount_best_value`: `(type, code, line_discount, starting_date)`
- Early exit when pricing is disabled (no database calls; 3.12.0: one query when a discount per item exists)
- Cached default customer in `CustomerService.getDefaultCustomer()`

**Customer Change Flow:**
1. User selects customer in CustomerList
2. If pricing enabled and cart has items → Shows confirmation dialog
3. On confirm → Customer selected, navigates to ItemSelection
4. ItemSelection detects customer change → Auto-recalculates all cart items
5. User sees updated prices → Can proceed to Payment

**Head office prices (step 6):** on a store whose catalogue is the head office's, the selling price is `item.unitPrice` as the head office sends it (its base price, or the line of the store's selling price list; see `docs/modules/head-office.md`, "Catalogue owned by the head office" and "Price lists"). `PricingService` is not changed: with `pos.pricing.enable-sales-price-group=true`, a `sales_price` row of the store for a head office item would still win when it is lower. So on such a store `POST`/`PUT`/`DELETE /sales-price` and the `SALES_PRICES` import answer 409, and the rows already there are counted in `salesPriceRowsOnHeadOfficeItems` (`GET /catalogue/network` and the `catalogue` block of `GET /admin/holink/status`). `sales_discount` is unchanged.

**Key Files:**
- `core/src/main/java/com/digithink/zsretail/core/service/PricingService.java` - Core pricing logic
- `core/src/main/java/com/digithink/zsretail/core/service/ItemDiscounts.java` - The discounts per item (3.12.0)
- `core/src/main/java/com/digithink/zsretail/core/model/SalesPrice.java` - Entity with enums and indexes
- `core/src/main/java/com/digithink/zsretail/core/model/SalesDiscount.java` - Entity with enums and indexes
- `core/src/main/java/com/digithink/zsretail/core/repository/SalesPriceRepository.java` - Best-value query
- `core/src/main/java/com/digithink/zsretail/core/repository/SalesDiscountRepository.java` - Best-value query
- `core/src/main/java/com/digithink/zsretail/core/controller/ItemAPI.java` - Price calculation endpoint
- `src/views/pos/ItemSelection.vue` - Frontend integration
- `src/views/pos/CustomerList.vue` - Customer selection with pagination
