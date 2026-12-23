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
Built so far (step B1): the table and the price calculation. To come: the Excel import, the API, the copy to the stores.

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
  `promotion.md`, "A free promotion against a discount per item" and "Soldé condition".
- **At the till**: no right is asked (`TillRightsGuard` finds it in the price). A held ticket and a bill paid in parts keep it.
- **Loyalty**: its line is a discounted line (`promotionLinesEarnPoints`), never a clearance one (`clearanceLinesEarnPoints`).
- **The explanation** (`POST /price-calculate/explain`): `itemDiscount` (`percentage`: the one kept on the item, `startDate`,
  `endDate`, `applied`: it is the line's discount), left out when the item has none in force.
- **With an ERP sales price** (the setting on) the line keeps the source `SALES_PRICE`, as with an ERP discount today: see
  `roadmap/open-points.md`, "A line with an ERP sales price and a discount earns points".

**Queries.** Table empty: none (whether it holds a row is known in memory, looked at again after every write of the application).
Table used: one query per price call, for all the lines of the cart, and one per cart pass, through the unique index
(`code`, `start_date`). A write that does not go through JPA (a batch, a bulk delete) calls `ItemDiscounts.written()`. Rows
written by a script into an empty table are seen at the next start.

Tests: `ItemDiscountTableTest` (the script, the dates, the queries counted), `ItemDiscountPricingTest` (the engine),
`ItemDiscountSaleTest` (rights, held ticket, bill in parts, points), `PromotionListFiltersTest.soldeByItsDiscounts`.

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
  - `GET /item/{itemId}/calculate-price`: Calculates price for specific item with customer
  - `GET /item/pricing-config`: Returns pricing feature enabled status
- **ERP Sync**: 
  - `ErpItemBootstrapService` handles `priceIncludesVat`, `itemDiscGroup`, enum conversion
  - Skips saving records if enum conversion fails (logs warning)
  - Defaults `startingDate` to `LocalDate.now()` if null from ERP

**Frontend:**
- **ItemSelection.vue**: 
  - Calls `/item/{itemId}/calculate-price` when adding items to cart (if pricing enabled)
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
