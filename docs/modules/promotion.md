# Promotion Module

**Status**: ✅ Complete

**Overview:**
- Full promotion engine covering item-level discounts (percentage, fixed amount, free quantity) and cart-level discounts.
- Promotions work on top of the SalesPrice/SalesDiscount system: SalesPrice sets the base price, then the item's promotion and the customer's SalesDiscount are compared and only the better one applies (never both on a line). Cart promotions always apply alongside. See **Resolution order** below.
- Supports promo codes (cashier-entered at ItemSelection or Payment page) and automatic promotions.
- Full audit trail: every sales line and header stores `discountSource` (MANUAL / PROMOTION / SALES_PRICE / SALES_DISCOUNT) and a `promotion` FK.

### Database — New Tables & Columns

**`promotion`** (Flyway migrations 018–021):
- `code` (UNIQUE), `name`, `description`. 3.13.1: a new code, or one that changes, has **20 characters at most** (what Business Central keeps), in
  the store and at the headoffice: else 400 `PROMOTION_CODE_TOO_LONG` (`max`, `length`; `PromotionCodeRule`, in `PromotionService.save`). The column
  keeps its length: a longer code of before still works and is saved as long as it does not change; a promotion received from the headoffice is
  never refused for it (`saveReceived`). The form's field takes 20 characters. Tests: `PromotionCodeRuleTest`.
- `promotion_type` (SIMPLE_DISCOUNT / QUANTITY_PROMOTION / CART_DISCOUNT)
- `scope` (ITEM / ITEM_GROUP / ITEM_FAMILY / ITEM_SUBFAMILY / SECTION / CATEGORY / DIVISION / ALL_ITEMS / CART)
- `item_id`, `item_family_id`, `item_sub_family_id` (nullable FKs — scope determines which is used)
- `item_category_id`, `item_section_id` (3.1.0, ZEN, nullable FKs to `item_category` / `item_section`): the target of a CATEGORY / SECTION promotion; see **Catégorie and section scopes**
- `nav_item_no` (3.1.0, ZEN, nullable varchar(255)): an ITEM promotion on every variant of a NAV item, instead of `item_id`; see **Every variant of a NAV item**
- `promotion_target` table (3.10.0; `promotion_id`, `target_level`, `code`): the targets of a promotion on two or more families, sub-families, sections or catégories, its own column above then null, and of every DIVISION promotion; see **Several targets of the same level** and **Division scope**
- `clearance_condition` (3.10.0, nullable varchar(20)): the soldé articles only, or the others only; see **Soldé condition**
- `extra_discount_percentage`, `extra_start_date`, `extra_end_date` (3.11.0, nullable): an extra percentage on the price after
  the promotion, on its own dates; see **Remise supplémentaire**
- `promotion_group_item` join table (1.10.0): the item set of an ITEM_GROUP promotion
- `promotion_group_nav_item` table (3.1.0, ZEN; `promotion_id`, `nav_item_no`): the NAV item numbers of an ITEM_GROUP promotion
- ALL_ITEMS has no target: `PromotionService.save` clears the three FKs and the group items (the per-item FK lookups have no scope filter, so a leftover FK would make it match early)
- `get_item_id` (nullable FK, 1.10.0): cross-product benefit target, QUANTITY_PROMOTION only, evaluated by the cart pass
- `get_nav_item_no` (3.1.0, ZEN, nullable): the cross-product benefit on any variant of a NAV item (step 2)
- `minimum_quantity`, `minimum_amount`
- `benefit_type` (PERCENTAGE_DISCOUNT / FIXED_DISCOUNT / FREE_QUANTITY)
- `discount_percentage`, `discount_amount`, `free_quantity`
- `start_date`, `end_date`, `priority`, `active`
- `day_of_week` (comma-separated, e.g. "1,2,3"), `time_start`, `time_end`
- `requires_code` (boolean — if true, only activates when code is entered by cashier)
- DB indexes on: scope, active+dates, item_id, item_family_id, item_sub_family_id, item_category_id, item_section_id, nav_item_no, promotion_group_nav_item.nav_item_no, promotion_type

**`sales_line`** (Flyway migration 022):
- Added `discount_source` (VARCHAR 30), `promotion_id` (FK → promotion, nullable)

**`sales_header`** (Flyway migration 022):
- Added `discount_source` (VARCHAR 30), `promotion_id` (FK → promotion, nullable)

### Backend — New Files

- **`model/Promotion.java`** — Entity with all fields above
- **`core/model/enumeration/PromotionType.java`** — SIMPLE_DISCOUNT, QUANTITY_PROMOTION, CART_DISCOUNT
- **`core/model/enumeration/PromotionScope.java`** — ITEM, ITEM_GROUP, ITEM_FAMILY, ITEM_SUBFAMILY, SECTION, CATEGORY (3.1.0), DIVISION (3.10.0), ALL_ITEMS, CART
- **`core/model/enumeration/PromotionBenefitType.java`** — PERCENTAGE_DISCOUNT, FIXED_DISCOUNT, FREE_QUANTITY
- **`repository/PromotionRepository.java`** — standard JpaRepository + `GET /promotion/{id}/usage-count` support
- **`service/PromotionService.java`** — CRUD + `getUsageCount(id)` (counts distinct sales headers linked to promotion)
- **`controller/PromotionAPI.java`** — full CRUD + `GET /promotion/{id}/usage-count`
- **`service/PromotionCalculationService.java`** — Core engine:
  - `calculateItemPrice(itemId, quantity, customerId, appliedCodes)`: selects one promotion for the item (see **Resolution order** below), then compares it with ERP pricing
  - `calculateCartDiscount(cartTotal, cartItems, customerId, appliedCodes)`: finds best CART-scope promotion
  - `validatePromoCode(code)`: returns `{ valid, scope, promotionName, reason }`
- **`controller/PriceCalculateController.java`** — Three endpoints:
  - `POST /price-calculate` — per item (called on scan, qty change, customer change, item-scope code applied)
  - `POST /price-calculate/cart` — cart-level (called on proceed to payment, CART-scope code applied)
  - `POST /price-calculate/failed` — 3.12.0: a calculation that failed and stopped the payment, written in the back end's log with its cart
    (ERROR, "Payment blocked at the POS"; `CartFailureText`), those that never reached the back end included; nothing saved, no query
  - `GET /price-calculate/promo-code/{code}` — validates a promo code before adding it
- **`core/dto/report/PromotionReportRowDTO.java`** — `{ promotionCode, promotionName, promotionType, nbTickets, totalDiscount, revenueInfluenced, totalExtraDiscount }` (the last since 3.11.0: "Remise supplémentaire")

### Backend — Modified Files

- **`model/SalesLine.java`** — added `discountSource` (String), `promotion` (ManyToOne FK)
- **`model/SalesHeader.java`** — added `discountSource` (String), `promotion` (ManyToOne FK)
- **`dto/ProcessSaleRequestDTO.java`** — added `discountSource`, `promotionId` to header DTO and each line DTO; added `freeQuantity` to line DTO
- **`service/SalesHeaderService.java`**:
  - `processCompleteSale()`: persists `discountSource` + `promotion` on header and each line; creates FREE_QUANTITY free lines (discountPercentage=100, lineTotalIncludingVat=0, discountSource=PROMOTION)
  - `completePendingSale()`: mirrored to match `processCompleteSale` — same discountSource/promotionId persistence and free line creation
- **`service/ReportService.java`** — added `getPromotionReport(dateFrom, dateTo)`: two JPQL queries (line-level + header-level), merged by promotionCode, sorted by totalDiscount DESC. 3.12.0: the free pieces' line counts, its `discountAmount` being what the pieces are worth VAT included (tickets before 3.1.0 stored it before VAT); the paid line has no discount for them, the ticket counts once. A paid line of quantity 0 (all the pieces of the line free) is left out: its own promotion gave nothing. A ticket promotion's turnover is without the fiscal stamp's line
- **`controller/ReportAPI.java`** — added `GET /report/promotions?dateFrom=&dateTo=`

### FREE_QUANTITY Lines

When a promotion grants free items (`benefit_type = FREE_QUANTITY`):
- Backend creates **two** `SalesLine` rows per cart item with freeQuantity > 0:
  1. Normal paid line (regular price, regular discount)
  2. Free line: `quantity = freeQuantity`, `discountPercentage = 100`, `discountSource = PROMOTION`, `lineTotalIncludingVat = 0`, `vatAmount = 0`
- Free lines return amount is correctly 0 TND (lineTotalIncludingVat = 0 flows through return calculation naturally)

### Free pieces only when scanned (3.1.0, decision of 2026-10-12)

"A free piece is never added on top. It is free only when it is scanned or read. Stock taken = pieces scanned." For every
store and every cart line, with or without RFID tags.

**Same item, "buy N, get M free"**, repeated for each group of G = N + M pieces (decision of Zein, 2026-10-12, every
store, no setting): Q = all the pieces of the line (scanned, typed or read), free = floor(Q / G) x M + min(M, max(0,
(Q mod G) - N)), paid = Q - free. N = 2, M = 1: Q = 1 to 9 → 0, 0, 1, 1, 1, 2, 2, 2, 3 free (6 pieces: 4 paid + 2 free).
`PromotionCalculationService.freePieces`; `POST /price-calculate` answers `freeQuantity` (the free pieces among the
quantity asked), `freeQuantityAvailable` (the free pieces of the group in progress not scanned yet: with r = Q mod G,
M - max(0, r - N) once r reaches N, else 0; buy 2 get 1: Q = 2 or 5 → 1, Q = 3, 4 or 6 → 0; `freeAvailable`) and
`freePromotionId` / `freePromotionName` (the free promotion they speak of).

**A free promotion takes the line only when it gives at least 1 free piece** (Q >= N + 1, correction of 2026-10-12):
with 0 free piece the line is priced exactly as if that promotion did not exist (the cascade picks another promotion if
one applies, else the ERP SalesPrice / SalesDiscount applies), and the answer still carries the hint: `freeQuantity` 0,
`freeQuantityAvailable` M and `freePromotionName`, while `promotionId` is the other promotion or none. Example: NAV
discount 10 %, "2 → 1 free": 1 piece → 10 %, no hint; 2 pieces → 10 %, 0 free, hint 1; 3 pieces → 1 free, no 10 % (a
FREE_QUANTITY promotion that takes the line never compares with the SalesDiscount, as before). The same cascade finds
both (`findBestItemPromotion`, each scope read once): the promotion applied, and the winner had a free promotion with 0
free piece been allowed; when that winner is such a free promotion, it is the hint. Below N: nothing from the free
promotion, no hint. A FREE_QUANTITY promotion without N (or N = 0) gives no free piece, is never selected and gives no
hint (the line keeps its other promotion or ERP price). A quantity not whole never has a
free piece (`passesQuantityFilter`, and `checkQuantities` refuses a free quantity on a decimal line).

**Cross-product, "buy N of X, get M of Y free"** (per group): since 3.12.0 the free pieces are in Y's own answer (`lineResults`), decided
against Y's other prices ("The best price between promotions", step 5): never with a "buy N, get M free" on the same line, never on a
line with a discount typed by hand. `crossProductAdjustments` only says how many are still to scan (`freeQuantityAvailable`).

**The split paid / free stays in the front** (decision of 2026-10-12): the payment payload keeps its meaning (line
`quantity` = paid pieces, `freeQuantity` = free pieces) and `SalesHeaderService` is unchanged: a paid line and a free
line, `decrementStockForSalesLines` takes both (stock taken = paid + free = pieces scanned). Pending and table tickets save the cart line
(all Q pieces); the recall re-prices, so the free pieces come back.

**Front (3.1.0, ZSRetail-Front)**:
- **The cart line** (`ItemSelection.vue`): its quantity is all its pieces; `freeQuantity` comes from the back end and
  is never computed in the front. `paidQuantity(line)` (`libs/quantity.js`) = quantity - freeQuantity counts the
  line's amounts and the cart totals (`getLineTotalWithVat`, `lineTotalExclVat`), and the payment's line quantity
  (`Payment.vue`: `quantity` = paid pieces, `freeQuantity` = free ones). A pending or table ticket saves the cart line
  (all the pieces) with the paid amounts. The line shows "N free" (also collapsed), the full price struck through then
  the total, "N free (included)" with the free promotion in the breakdown, and "<promotion>: N more piece(s) free" while
  `freeQuantityAvailable` > 0 (no toast). `addToCart` counts a free quantity as a discount, as `applyPriceResult` does.
- **Cross-product**: no free line of Y is added. What Y pays, its free pieces included, is in its line's answer (3.12.0:
  `applyLineResults`). `showCrossMessages` only shows the two messages: the pieces of Y still to scan, a hint at the top of the cart
  ("<promotion>: 2 × <Y> free, scan them"), and once the discount waiting for a Y that is not in the cart. The cart pass sends every
  line with all its pieces. At payment the free line carries the cross-product's promotion (the line's `freePromotionId`, beside the
  `promotionId` of the paid pieces).
- **Recall** (`repriceFreePieces` of `libs/free-pieces.js`, `retrievePendingTicket`, `TableSelection.loadOccupiedTable`): each whole line
  asks its price again and takes back its free pieces, the ones still to scan and the free promotion; the saved price and discount are
  kept; a line with a manual discount asks nothing and keeps it (3.12.0). The cart pass then prices every line, a cross-product's free
  pieces too.
- **Split bill** (`SplitBillModal`): selecting a line asks its free pieces (the cart's, else its price asked again); a
  line with free pieces is not selected: "This line has free pieces: pay the table normally" (`splitAndPay` copies the
  saved line, whose amount excluding VAT counts all Q pieces, and the completed ticket goes to NAV).
- **Pending tickets list**: each line shows its amount excluding VAT from the till's amounts (including VAT minus its
  VAT), the paid pieces, as the ticket's subtotal; the saved `lineTotal` counts every piece. A saved line keeps no free
  count: when the list opens each ticket runs the cart pass on its lines (3.12.0: one request per ticket, no longer one per line), and a
  line with free pieces reads "3 x TND 27.65 (1 free) = TND 55.29" (the free pieces of the promotions of today).

**For the cashiers** (3.1.0): a free piece is never added by the till any more. Scan or read **every** piece the customer
takes, the free ones too: the till makes the free ones free ("1 free" on the line) and the receipt shows them on their
own line at 0. When the line says "1 more piece free", the customer may take one more piece of it for free: scan it. A
"buy X, get Y free" asks to scan Y as well (a hint at the top of the cart names it). On a table, a line with free pieces
is paid with the whole table, not by a split bill. Before the upgrade, pay or cancel every parked and table ticket.

Open points (decisions of 2026-10-12, nothing changed for them): a return refunds each paid piece at its price and a
free line is returned on its own for 0, so a customer can return the paid pieces at full price and keep the free one;
a pending or table line's `line_total` (excluding VAT, computed by the server from all Q pieces) counts the free pieces
until the ticket is paid; "Gratuit" on the free row of the printed ticket (logged, not in 3.1.0). Deploy: close the pending and table tickets before upgrading (`docs/deploy-note.md`).

Tests: `PromotionAllItemsScopeTest` (`freeTable`: buy 2 get 1 and buy 3 get 2, the free pieces and those to scan, `quantityPromotionPerLine`, `freeWithoutMinimum`,
`freeAtThresholdKeepsSalesDiscount`, `freeAtThresholdLetsAnotherPromotionApply`,
`freeAboveThresholdReplacesSalesDiscount`, `freeBelowThresholdNoHint`,
`crossProductFreeOnlyWhenScanned`), `DecimalSafetyNetTest.crossProductIgnoresDecimalLines`; `SaleDecimalQuantityTest`
(`stockTakenPaidPlusFree`, `stockTakenPaidPlusFreeParked`: today's payload paid 3 + free 1 takes 4 from the stock;
`freeQuantityRefusedOnDecimalLine`).

### Frontend — New Files

- **`src/views/admin/PromotionsManagement.vue`** — Full CRUD admin page:
  - The offer first, in five cards since 3.11.0 (see **The five cards of the form**; before, three: Simple Discount, Quantity Promotion, Cart Discount)
  - Two-column modal with all fields; item search autocomplete for ITEM scope
  - Scope select: Item / Group of items / Family / Subfamily / All items, with Catégorie, Section and Division where the installation has them. The five levels take several targets (3.10.0, see **The form: several targets, division, soldé**). ALL_ITEMS shows no target picker, only a hint that more specific promotions take precedence (`admin.promotions.fields.allItemsHint`); the list shows just the scope badge
  - Fields locked when `usageCount > 0`: code, requiresCode, scope, item/family/subfamily, min quantity/amount, benefitType, discount/freeQuantity fields (name, dates, active, priority, time/day remain editable)
  - Deactivate (Pause) button on active promotions — calls `PUT /promotion/{id}` with `active: false`
  - Yellow warning banner in modal when promotion has been used
- **`src/views/admin/reports/PromotionReport.vue`** — Performance report:
  - Date range filter
  - 4 summary cards: promotions used, ticket uses, total discount given, revenue influenced
  - Bar chart (top 15 by discount, orange)
  - Table: code, name, type badge, nbTickets, totalDiscount, revenueInfluenced, discountRate (%)
  - Export Excel (the type named as in the table, the amounts numbers of 3 decimals) + Print

### Frontend — Modified Files

- **`src/views/pos/ItemSelection.vue`**:
  - Calls `POST /price-calculate` instead of `GET /item/{id}/calculate-price` (new unified endpoint)
  - Promo code input row at bottom of cart panel; applied codes displayed as badges with × to remove
  - `applyPromoCode()`: validates code, adds to `appliedCodes`, recalculates CART-scope via `/price-calculate/cart` or ITEM-scope via `/price-calculate` per matching item
  - `removePromoCode()`: removes from list, recalculates all items
  - `refreshCartPromotion()`: calls `/price-calculate/cart`, stores result as `cartPromotion`
  - Cart summary shows promotion name + discount row when `cartPromotion.cartDiscountAmount > 0`
  - `proceedToPayment()`: calls `/price-calculate/cart` with full cart, passes `cartPromotionId/Discount/Name/Percentage` in `orderSummary` to store
  - Cart items carry `discountSource`, `promotionId`, `promotionName`, `freeQuantity`
  - `appliedCodes` persisted in Vuex store (`pos/appliedCodes`) across navigation

- **`src/views/pos/Payment.vue`**:
  - Promo code panel (green bar below summary): same input/badge UX as ItemSelection; always shows when `pricingEnabled`
  - `applyPromoCode()` / `removePromoCode()`: CART-scope updates `orderSummary` in store via `updateOrderSummary`; ITEM-scope recalculates items via `POST /price-calculate`, recomputes cart total with `computeCartTotalFromItems()`, then calls `refreshCartPromotion()`
  - `refreshCartPromotion()` reads from store directly (not `this.orderSummary` which updates async via watcher) so totals update immediately
  - Summary panel shows cart promotion discount row when `orderSummary.cartPromotionDiscount > 0`
  - Manual header discount blocked if a cart promotion is already applied
  - `completePayment()` / `saveAsPending()`: send `discountSource`, `promotionId`, `freeQuantity` per line and on header
  - CSS grid updated to 4 rows: summary / promo / main / actions

- **`src/views/admin/TicketsHistory.vue`**:
  - FREE badge (green) on lines with `discountPercentage=100 && discountSource=PROMOTION` (shows instead of "100%")
  - Discount source badge on each line: PROMOTION=success, SALES_PRICE=info, SALES_DISCOUNT=primary, MANUAL=warning
  - Promotion code shown under source badge when `discountSource=PROMOTION`
  - Same source badge + promo code shown on header discount summary row

- **`src/views/pos/ReturnProducts.vue`**:
  - FREE badge on free lines (instead of "-100%")
  - Info banner when ticket contains free lines: "can be returned physically but carry no refund value"
  - Return amount cell shows "Free item — no refund" label for free lines (amount stays 0 TND)

- **`src/navigation/vertical/index.js`** — Added promotions management entry (TagIcon) and promotion report entry under Reports group
- **`src/router/index.js`** — Added routes `admin-promotions` and `admin-report-promotions`
- **`src/views/Login.vue`** — Added ACL abilities: `admin-promotions` (read+write), `admin-report-promotions` (read) for ADMIN role
- **`src/store/pos/index.js`** — Added `appliedCodes: []` state, `SET_APPLIED_CODES` / `CLEAR_APPLIED_CODES` mutations, `setAppliedCodes` / `clearAppliedCodes` actions
- **i18n** (`en.json`, `fr.json`, `ar.json`):
  - `admin.promotions.*` (all form labels, type/scope/benefit options, messages, locked banner, deactivate action)
  - `admin.reports.promotionsMenu`, `admin.reports.promotions.*` (report page labels)
  - `admin.ticketsHistory.modal.discountSource.{MANUAL,PROMOTION,SALES_PRICE,SALES_DISCOUNT}`
  - `admin.ticketsHistory.modal.free`
  - `pos.itemSelection.promoCode.*` (placeholder, applied, alreadyApplied, invalid, reason.*)
  - `pos.returnProducts.freeItem`, `pos.returnProducts.freeNoRefund`, `pos.returnProducts.freeLinesInfo`, `pos.returnProducts.promotion`

### Catégorie and section scopes (3.1.0, ZEN, 2026-10-22)

ZEN's tree is catégorie > famille > sous-famille > section. A promotion can target a catégorie (scope `CATEGORY`,
`promotion.item_category_id`) or a section (scope `SECTION`, `promotion.item_section_id`). Zero change where the two
tables are empty (EMTOP, Happyness): the scopes are not offered and an item without the codes never reads them.

- **Matching, at ticket time** (nothing is expanded at save): an item carries its catégorie and section as codes
  (`item.category_code`, `item.section_code`, no foreign key). The item's section = its `sectionCode`; its catégorie =
  its own `categoryCode`, else its famille's `categoryCode` (decision of 2026-10-22). Blank counts as none.
  `PromotionCalculationService.sectionCodeOf` / `categoryCodeOf`; `PromotionRepository.findActiveBySectionCode` /
  `findActiveByCategoryCode` join on the target's code and filter on the scope.
- **Order** (decision of 2026-10-22): SECTION right after ITEM_GROUP (the section is below the sous-famille), CATEGORY
  right after ITEM_FAMILY; each branch is added only when the item has the code, the existing branches unchanged.
- **Cart pass**: `matchesBuyTarget` matches the same codes, so a cross-product promotion can have a catégorie or section
  buy side. Free pieces and minimum quantity count the pieces of every cart line of the target (rule 6a, step 2 of
  the promotions for variants), as for a family.
- **Save** (`PromotionService.normalise`): CATEGORY needs its catégorie, SECTION its section (400 otherwise); each owns
  its target alone (item, family and sub-family cleared); every other scope has both new keys cleared. Both targets
  are locked once the promotion is used. The existing scopes are validated as before.
- **Head office to store**: `PromotionCopyDTO.itemCategoryCode` / `itemSectionCode`; the store resolves them by code in
  the catégorie and section rows the head office copies (`PromotionDownHandler.resolve`). Missing: WAITING ("not in
  this store: catégorie X" / "section X"), an existing copy deactivated, retried each cycle, as a family. A store of
  a build before this change cannot read the new scope: the record is in ERROR there and skipped (accepted).
- **Promo code** (`GET /price-calculate/promo-code/{code}`): also answers `itemCategoryCode` / `itemSectionCode`; the
  till already re-prices every line for a scope other than ITEM, so no till change.
- **Front** (`PromotionsManagement.vue`, store and head office): reads `GET /item-category` and `GET /item-section` once
  on load (their entries now carry the row `id`); a scope is offered only when its list has rows, in tree order
  (Catégorie before Famille, Section after Sous-famille). Pickers as the famille one (a section shows its sous-famille);
  the list's target column and the read-only consult view show `[code] name`. The promotion report shows no target.
- **SQL**: `db/3.1.0/update.sql`, section "Promotions by catégorie and section": the two columns, their foreign keys
  (only when the column has none) and indexes; no data changed.
- **Data**: on 2026-10-22 ZEN's test databases had 1 catégorie, no section, and no item or famille carrying a code
  (analysis question Q11), so these scopes match nothing there until ZEN fills the codes.
- Tests: `PromotionCategorySectionScopeTest` (order, own vs famille catégorie, no codes no reads, scope filter,
  cross-product, save rules), `PromotionDownHandlerTest` (`categoryAndSection`, `missingCategoryAndSection`);
  `PromotionAllItemsScopeTest` unchanged (its stubs throw on any other lookup).

### Several targets of the same level (3.10.0, ZEN)

ZEN's families are per catégorie ("Homme" is one famille in Vêtements, another in Chaussures): one promotion may have
several familles, or several sous-familles, sections or catégories. The screens: "The form: several targets, division, soldé"
below.

- **Stored** (`Promotion.targets`, table `promotion_target`): two targets or more, each its level and its code, the
  promotion's own column (`item_family_id`...) then null. **One target is stored as it always was**, in its own column and
  with no row: a promotion of before, and every promotion on one target, is stored, copied and priced the same way.
  SQL: `db/3.10.0/update.sql`, section `promotion-targets`; no data changed.
- **One level**: the targets are all of the promotion's scope; two levels on one promotion are refused for now.
- **In a request** (`PromotionTargetRule`): `targets: [{ "level": "ITEM_FAMILY", "code": "VET-M" }, ...]`, `level` optional
  (the scope). A list of one is stored as one target. The list absent: the stored targets are kept (a page that does not
  know them loses nothing), unless one target is sent the former way (`itemFamily: { id }`), which replaces them; an empty
  list says "no list". Refused (400, `{ error, code, params }`): `PROMOTION_TARGETS_MIXED` (`scope`, `level`),
  `PROMOTION_TARGET_UNKNOWN` (`code`; a target already stored is kept even if its record is gone).
- **Price**: the cascade does not change; the promotion is found at its scope's level for an item of any of its targets
  (`PromotionRepository.findActiveByItemFamilyId` and the three others), beside the promotions on one target, with the same
  priority and value order. `matchesLevel` in the engine. The list is never read for a promotion on one target.
- **Pieces**: "buy 3", "buy 2 get 1" and the buy side of "buy A, get B" count the pieces of all the targets together, as
  in an item group.
- **Used in a sale**: the list is locked: no target added, taken off or changed (`targets` among the refused fields).
- **A code changed or a record deleted** (`PromotionTargetCodes`): a new code of a famille or sous-famille (its page), or
  of a famille, sous-famille, catégorie or section (the ERP import), goes into the targets in the same transaction, the
  promotions already used included: they still mean the same record. Deleting a famille or sous-famille that is a target is
  refused, as the database refuses it for a promotion on one target.
- Dupliquer and the event log ("Cibles", the codes) know the list. A promo code, `memberOnly` and "Réservée à" work on
  several targets as on one.
- Tests: `PromotionTargetsTest` (what is stored, the rules, the lock, the codes), `PromotionSeveralTargetsTest` (the
  engine), `PromotionTargetsScriptTest`.

### Division scope (3.10.0, ZEN)

A promotion may target one or several divisions (scope `DIVISION`), just below the catégorie and just above "all items".

- **The code only**: an item carries `item.division_code` (the ERP import); there is no table of divisions and no name. So a
  DIVISION promotion keeps its codes in `promotion_target`, even when there is one, and has no column of its own.
- **The choices**: `GET /item/divisions`, the codes the items carry, in order, as a list of strings; an empty list where no
  item has a division (EMTOP, Happyness, ParaFendri): nothing is offered there.
- **Save**: at least one division (`PROMOTION_DIVISION_REQUIRED`), each carried by some item (`PROMOTION_TARGET_UNKNOWN`; a
  stored one that no item carries any more is kept). The lock, Dupliquer and the event log as for several targets.
- **Price**: `PromotionRepository.findActiveByDivisionCode`, read only for an item with a division; the pieces of every
  division of the promotion count together. The other levels are unchanged.
- Tests: `PromotionTargetsTest` (`divisionCodes`, `divisions`, `divisionsRefused`), `PromotionSeveralTargetsTest`
  (`divisionInTheCascade`, `severalDivisions`, `noDivisionNoRead`).

### Soldé condition (3.10.0, ZEN)

`Promotion.clearanceCondition` (`promotion.clearance_condition`, enum `PromotionClearance`): which articles of its target a
promotion is for. `ALL` is stored as null: every promotion of before is for all the articles, with the answers of before.

- **Values**: `ALL` (default), `CLEARANCE_ONLY` (the soldé articles only), `NOT_CLEARANCE` (the others only).
- **Soldé** (3.12.0): the article has a discount **before any promotion** (`PricingService.solde`): its clearance price (what the
  till strikes through: flagged `clearance`, its selling price below its `publicPrice`, `LoyaltyEligibility.clearancePrice`), or a
  discount per item in force (`pricing.md`), or an ERP discount with `pos.pricing.enable-sales-price-group` on. Another promotion
  never counts, nor an ERP sales price. Before 3.12.0: the clearance price only. Article at 100 with a discount of 20 %: a promotion
  of 40 % "not soldé" leaves 80, "soldé only" gives 60; an article without a discount: 60 and 100.
- One rule for the engine, the explanation and the promotions of an item. The discounts are read only when a promotion with the
  condition is a candidate. Outside a ticket (the lists), the ERP discount is the one given to every customer.
- **Price**: each line by its own article, so a mixed ticket is split. An article left out gets the next promotion of the
  level, else of the next levels, as with any filter. "Buy 3" and "buy 2 get 1" count only the pieces that meet it.
- **"Buy A, get B"**: the condition is on the articles bought; the benefit article is the one the promotion names, soldé or not.
- **Save**: absent in a request keeps the stored value; refused on a ticket discount, scope CART
  (`PROMOTION_CLEARANCE_CART`). Locked once used (`clearanceCondition`). In the event log: "Articles soldés".
- SQL: `db/3.10.0/update.sql`, section `promotion-clearance`. Tests: `PromotionClearanceConditionTest` (the engine),
  `PromotionTargetsTest` (`clearanceCondition`, `clearanceOnTheTicket`), `PromotionTargetsScriptTest`.

### Remise supplémentaire (3.11.0, ZEN)

A promotion may carry one extra percentage with its own dates, automatic, on all its articles, taken on the price after the
promotion: 50 % from the 1st to the 31st, then 20 % more from the 25th: 100 → 50 → 40 (60 % in all, not 70 %). No second
promotion: the line keeps one promotion and one discount. Built so far: the fields and the save rule (B1), the price (B2), the
extra kept on the sale's lines (B3), its reading (B4), the copy to the stores (B5). The screens: "Where it is read on the screens"
below, and **The five cards of the form** to enter it.

- **Fields** (`Promotion.extraDiscountPercentage`, `extraStartDate`, `extraEndDate`; all null: no extra, every promotion of
  before). Whole days, the last one included. No end: it stops with the promotion.
- **In a request** (`PromotionExtraRule`, called by `PromotionService.save`): the percentage absent (or null) keeps the stored
  extra, a date sent alone changing that date; `0` removes it; a percentage sent comes with its two dates, as sent: an empty
  end removes the stored one, a missing start is refused.
- **Allowed** on a percentage or a fixed amount, "from N pieces" included, for everybody, for members or for a convention.
- **Not locked** once the promotion is used in a sale: added, changed or removed at any time, one at a time. The promotion's own
  percentage stays locked.
- **Refused**, 400 `{error, code, params}`; checked at every save, so also when the promotion's own dates or kind change:

| Case | Code |
|---|---|
| Not above 0 and below 100, or dates without a percentage | `PROMOTION_EXTRA_PERCENTAGE` |
| Free pieces, "buy A, get B", a ticket discount | `PROMOTION_EXTRA_KIND` (`kind`: `FREE_QUANTITY`, `CROSS_PRODUCT`, `CART`) |
| No start; the end before the start; outside the promotion's dates (a promotion without a start or an end sets no limit on that side) | `PROMOTION_EXTRA_DATES` (`reason`: `START_REQUIRED`, `END_BEFORE_START`, `BEFORE_PROMOTION`, `AFTER_PROMOTION`; `start`, `end`, `promotionStart`, `promotionEnd`) |

- **Event log**: "Remise supplémentaire : 20 % du 25/01 au 31/01" ("à partir du 25/01" without an end), only with an extra.
- SQL: `db/3.11.0/update.sql`, section `promotion-extra` (this step's columns and the ones of the steps below). Tests:
  `PromotionExtraRuleTest`, `AdminEventsTest.promotionExtra`.

**The price** (B2; `PromotionExtra` in core, used by `PromotionCalculationService.price()` only):

- **One total discount**, in the line's ordinary fields. A percentage stays a percentage: 50 then 20 is 60, 33 then 15 is 43.05,
  nothing rounded in between. A fixed amount stays one amount for the line: two pieces 200 → 170 → 136, `discountAmount` 64,
  rounded once to the millime. A sale, a return and the ERP read one discount as before.
- **`promotionExtraPercentage`** in the answer (price call and `lineResults` of the cart pass): the extra, only when it is taken on
  the line; absent otherwise, so an answer without an extra is the one of before. For display and for the sale's trace, never to
  be applied again.
- **The day**: the request reads its day once (`Reads.today`); it picks the promotion and decides its extra.
- **The choice of the promotion**: level, priority, then the lowest amount to pay, the extra in it (3.12.0: "40 % then 50 %", 30 to
  pay, is chosen over 50 %; before, the own values: 50 %). The comparisons read the total: with the ERP discount (a tie keeps the ERP's; a fixed amount in money on the line, see "A fixed
  amount against the ERP discount"), and between public, member and convention prices.
- **No extra** when nothing is left to take it on: a promotion of 100 %, a fixed amount that takes the whole line.
- **A fixed amount on a line that also gets free pieces of a "buy A, get B"**: the extra is worked out on the paid pieces only.
  Two pieces at 100, one free, 30 then 20 %: 100 → 70 → 56, `discountAmount` 44 (all pieces counted, it would be 64). All pieces
  free: no extra. For this the price call reads the "buy A, get B" promotions, one read more, only for such a promotion in a
  cart of several lines.
- **A convention's limit** that caps a line gives a share of the line's discount: the extra is no longer told apart there
  (`promotionExtraPercentage` absent).
- Tests: `PromotionExtraEngineTest`, `PromotionExplainTest.drawnWithExtras`; the golden tests are unchanged.

**The sale** (B3): what a line took of the extra is kept beside its one discount, for the reading only.

- The till sends `promotionExtraPercentage` on each line (`SaleLineDTO`), as the price answer gave it. It is already in the
  line's discount and is never applied again. A till that sends nothing: nothing kept.
- `sales_line.promotion_extra_percentage` and `promotion_extra_amount` (VAT included, to the millime), written together, in the
  JSON of a line only when set. The promotion's own part is `discountAmount` − `promotionExtraAmount`: 60 and 10, so 50.
- **The rule** (`PromotionExtra.partOf`, called by `SalesHeaderService.stampPromotionExtra`): on the paid pieces, the promotion's
  own part plus the extra's must be the line's discount as stored, to one millime. Otherwise the line keeps neither, a WARN
  "Extra discount not kept on a sale line" says why, and the sale is saved as sent: never a refusal. So a ticket paid before
  its cart was priced again (64 sent for one paid piece, instead of 44), a discount made by hand or a wrong percentage never
  leave wrong parts.
- **Where**: the sale and the exchange's new ticket (the same save), a ticket held, updated, then paid, and the part a split
  payment takes (copied from the held line). Never on a free line. A held line's quantity counts its free pieces and its
  amounts do not: `freeQuantity` is taken off first.
- A held ticket gives the percentage back with its lines: the till sends it again at the payment.
- **The discount of a held ticket** (3.11.0, every promotion, with an extra or not): a ticket held, updated, then paid stores on
  each line the discount the till applied (its percentage or amount, its source, its promotion), as a direct sale. Before, an
  article with an ERP discount took the ERP's percentage beside a total made with the promotion's. A line sent at full price
  stays at full price too: a "buy N, get M" that gives this line no free piece was chosen over the ERP discount, so no discount
  is stored (it took the ERP's, 10 % and 27 before VAT for 3 at 11.90, beside the 35.70 paid). An ERP discount the till applied
  comes with the line and is kept. The server works out the ERP's percentage itself only for a line sent without its total
  (`SalesHeaderService.applyPricingToSalesLine`, `HeldTicketDiscountTest`, `HeldLineAmountsTest`).
- **The total before VAT of a held line** (3.11.0): with a discount, with an ERP discount on the article or not, it is the till's, as a
  direct sale stores it (`storeLineAmounts`, the one place of both): 2 x 11.90 at 10 % off is 18 before VAT and 21.42. Before, the
  discount, VAT included, was taken off the total before VAT (17.62), at the hold, when held again and once paid; the
  part of a table paid in parts copied it. The same for free pieces: a held line's quantity counts them, its total does not (3 bought
  and 1 free at 11.90: 30, no longer 40). With an ERP discount on the article too: the promotion was chosen over it, so the line has no
  percentage, as sold directly (it took the ERP's, 10 % and 27 once paid, beside the 35.70 paid, and the ERP received that
  10 %). A line without a discount is as before. A decimal quantity was right (`applyDecimalLineAmounts`). Tickets stored before
  are not corrected (`HeldLineAmountsTest`: each case against the same line sold directly).
- A return and the ERP read the line's one discount, as before: 100 at 50 % then 20 % gives back 40.
- The promotion inside a ticket's JSON never shows its extra of today (`SalesLine`, `SalesHeader`): only the line's own values
  count.
- Tests: `PromotionExtraSaleTest`, `ExchangeServiceTest` (`extraGivenBack`, `extraInAnExchange`); `SaleSaveGoldenTest` unchanged
  by the extra (its four totals before VAT of held lines were corrected apart, above).

**The reading** (B4):

- **Tickets history**, a ticket's detail, at a store and at a head office: each line carries `promotionExtraPercentage` and
  `promotionExtraAmount`, only when it has them. The same on every answer that carries a store's ticket lines (held tickets, the
  receipt, the split part).
- **Promotions report** (`GET /report/promotions`): `totalExtraDiscount`, "dont remise supplémentaire", the sum of
  `promotion_extra_amount` over the lines counted; 0 without one. It is already in `totalDiscount`: the other totals are the ones
  of before.
- **Head office copy of a ticket**: the two fields on `TicketLineCopyDTO`, written only when set, kept in
  `ho_ticket_line.promotion_extra_percentage` and `promotion_extra_amount`. A ticket without an extra keeps its JSON and its
  hash: nothing is sent again. An older head office ignores them: a ticket it received before its update keeps no trace of the
  extra (the store does not send it again).
- **The promotions of an item**, a store and a head office: `extraDiscountPercentage`, `extraStartDate`, `extraEndDate` on each
  row (`PromotionOfItemDTO`), in force today or not; absent without an extra. Whether the line takes it today is
  `price.promotionExtraPercentage`.
- Tests: `PromotionReportExtraTest`, `SalesCopyMapperTest.promotionExtra`, `HoPromotionExtraColumnsTest`,
  `ConsolidatedSalesServiceTest`, `PromotionExtraRuleTest.rowOfAnItem`.

**From a head office to its stores** (B5):

- **The copy** (`PromotionCopyDTO`) carries `extraDiscountPercentage`, `extraStartDate` and `extraEndDate`, each only when set: any
  other promotion's copy is the JSON of before, so nothing is sent again at the upgrade.
- **To a store of 3.11.0 or later.** An older store, or one never heard, receives the promotion without its extra: it is never
  held back (`HoPromotionService.receivesExtra`). That store gives 50 %, not 60 %.
- **After its upgrade**: the heartbeat that reaches 3.11.0 records the promotions with an extra again for that store
  (`extrasForStore`), and its next pull brings them.
- **At the store** (`PromotionDownHandler`): the three values are saved as they come; an extra removed at the head office is
  removed.
- **On a used promotion** too, the extra added, changed or removed starts a new copy, as every save.
- **Which stores will not give it**, for the pages: `promotionExtraIgnored` (true, false) on each store of
  `GET /admin/headoffice/stores` and of `GET /admin/headoffice/store-options`: its promotions are the head office's and its
  version is before 3.11.0. `storesWithoutExtra` (`[{id, code, name, appVersion}]`, by code) in the targets of one promotion
  (`GET` and `PUT /admin/headoffice/promotions/{id}/targets`, `targets` of the creation), only for a promotion with an extra:
  the active stores it is addressed to that ignore it, `[]` when none. A store never heard is in neither: its version is not
  known yet.
- Tests: `HoPromotionServiceTest` (`extraToTheStoresThatKnowIt`, `extraOfAUsedPromotion`, `extrasFollowTheHeartbeat`,
  `storesWithoutExtra`), `PromotionDownHandlerTest.extraPercentage`, `StoreServiceTest.promotionExtraIgnored`.

**Where it is read on the screens** (front). The line's one discount already holds the extra: no screen applies it again, it only tells
the two parts apart ("-50 %, puis -20 %"; a fixed amount: "-30.000 TND, puis -20 %"), from `libs/promotion-extra.js`.

| Screen | What it shows |
|---|---|
| Promotions list | Under the benefit, a badge "+20 % du 25/12 au 31/12" ("à partir du 25/12" without an end): grey before it starts, green from its start, gone once over. The type column gives the name of the card |
| Promotions of an item: the till's window, the store's item card, the head office's | "Remise supplémentaire : puis -20 % du … au …" under the promotion, with "À venir" before it starts; nothing once over (`ItemPromotionsList.vue`) |
| Till, the cart | The two parts as a badge on the line, and on the row "Remise" of the opened line; the prices are the server's |
| Till, the ticket recap of the payment | The two parts under the article's name |
| Printed ticket, every template | "Remise <promotion> : -60.000 TND (-50 %, puis -20 %)" (`lineDiscountDisplay`) |
| Tickets history, a ticket's detail, store and head office | The two parts, the line's one amount, then "Promotion : -50.000 TND" and "Remise supplémentaire : -10.000 TND", as the sale kept them (`LineExtraDiscount.vue`) |
| Promotions report and its Excel file | The column "dont remise supplémentaire", already inside the total discount: never to be added to it |

A line sold without an extra, or whose two parts were not kept, is shown as before. Check: `tools/promotion-extra-check.mjs`.

### The five cards of the form (3.11.0, ZEN)

Front: `views/admin/PromotionsManagement.vue`, the rules in `libs/promotion-offer.js` (pure). The form asks "Quelle offre
voulez-vous faire ?" and shows five cards, each with an example. **A card is never stored**: it is read from the fields of before
(`offerOf`), so an old promotion opens in its card and is saved with the same JSON.

| Card | `promotionType` | `benefitType` | Benefit on | "Quand ?" | Extra |
|---|---|---|---|---|---|
| **Remise simple** (`SIMPLE`) | `SIMPLE_DISCOUNT` | percentage, amount | what is chosen | from the first piece | yes |
| **À partir de N pièces** (`FROM_PIECES`) | `QUANTITY_PROMOTION` | percentage, amount | what is chosen | from N pieces | yes |
| **N achetés, M offerts** (`FREE_PIECES`) | `QUANTITY_PROMOTION` | free pieces | what is chosen | N pieces bought | no |
| **Avantage sur un autre article** (`OTHER_ITEM`) | `QUANTITY_PROMOTION` | percentage, amount, free pieces | another item (`getItem` or `getNavItemNo`) | N pieces bought | no |
| **Remise sur le ticket** (`TICKET`) | `CART_DISCOUNT` | percentage, amount | the ticket | the ticket reaches an amount | no |

- **The parts of the form**, from top to bottom: the cards; "Les détails", three questions, "Quand ?", "Quoi ?" and "Sur quoi ?"
  (the target, "Choisir par"; the ticket has none); "Nom et dates" ("Nom, dates et magasins" at a head office); "Options".
- **100 % on another item is "Offert"** (3.12.0, `benefitToSend`): saved, shown and tried as 1 free piece each time; as a percentage it gave
  another total (139.800 / 125.820). A promotion already used in a sale keeps its 100 %. One saved before changes only when it is
  saved again.
- **One sentence under the details** says on which pieces the discount goes (`whereKey`): a percentage on every piece, an amount
  once per ticket line and not per piece (on another article: on each piece discounted), the free pieces the cheapest ones, the ticket discount on top of the articles' ones.
- **Another card chosen** (`offerChanges`): the target is kept, except to and from the ticket. The value stays when the new card has
  the same benefit; otherwise it is emptied and the card's first benefit is taken. A field the new card does not ask is emptied.
- **"Exemple à la caisse"**, beside the details (`PromotionExample.vue`): the offer in one sentence, then the rows of
  `POST /promotion/example` (next section), "Le client prend" and "Il paie". The page works out no figure. Asked 0.4 s after the last
  change; an older answer is dropped; a failure hides the block and the form goes on; nothing is asked before the offer is filled.
- **"Options"**: closed, with the names of the options used beside the title; open when the promotion uses one, and always while
  something inside stops the save. Inside: days and hours, promo code, soldé condition, priority, "Remise supplémentaire",
  "Réservée à", each where it applies.
- **"Remise supplémentaire"**, only on the first two cards: a switch, "Pourcentage en plus", "Du", "Au" (empty: until the end of the
  promotion). Switched on, it starts today, or with the promotion when that is later. What the server would refuse is said before
  the save (`extraProblem`, the texts of `PROMOTION_EXTRA_*`), and the save is off. Switched off, or a card without it chosen: the form
  sends 0, which removes it; a warning says so when a card is the reason. A promotion that never had one sends nothing.
- **A promotion used in a sale**: the cards, the target, the quantities, the value, the code, the soldé condition and "Réservée à" are locked. The
  name, the description, the dates, the days and hours, the priority, the stores, the active switch and "Remise supplémentaire" are not.
- **At a head office**: a warning names the chosen stores too old for the extra (`promotionExtraIgnored`); it does not stop the save.
  After the save a message gives the server's own list (`storesWithoutExtra`).
- **A new kind of offer**: one entry in `OFFERS` and its texts (`admin.promotions.offers`, `.where`, `.summary`).
- Check: `tools/promotion-form-check.mjs` (promotions of every kind opened and saved again send the JSON of the form of before; the
  cards; the extra; the options; the example).

### The example of the form (3.11.0, ZEN)

`POST /promotion/example`, on a store and on a head office, for a logged user as the other reads of this API: what the offer
being typed gives on a few carts. It saves nothing and reads no table; also on a store whose promotions are the head office's.

- **Request** (`PromotionExampleRequestDTO`, every field optional): `promotionType`, `benefitType`, `discountPercentage`,
  `discountAmount`, `minimumQuantity`, `freeQuantity`, `minimumAmount`, `otherItem` (true: the benefit goes to another item; read
  on a quantity promotion only), `extraDiscountPercentage`; 3.12.0 `discountPerPiece`, `progressiveSteps`,
  `progressiveAfterLast`, and for a linked offer (`promotionType` `LINKED_OFFER`) `secondCondition` (true: "A + B gives C").
- **Answer** (`PromotionExampleDTO`): `unitPrice` 100 and `otherUnitPrice` 50, the sample prices, VAT included, and `rows`:

| Offer | `kind` | Rows |
|---|---|---|
| A percentage or a fixed amount | `PIECES` | 1, 2, 3 pieces |
| The same from N pieces | `PIECES` | N-1, N, N+1, N+2 pieces, from 1 up |
| N bought, M free | `PIECES` | N, N+M, 2(N+M) pieces |
| N of A, the benefit on B | `OTHER_ITEM` | N of A alone, with 1 B, with 2 B |
| A ticket discount | `TICKET` | the minimum - 50, the minimum, the minimum + 100 (a total of 0 or less left out); 100, 200, 300 without one |
| 3.12.0, a linked offer: N of A, one piece of B | `LINKED` | N of A alone; with 1 piece of B; 2N of A with 2 pieces of B |
| 3.12.0, "A + B gives C free" | `LINKED` | A and B alone; with 1 piece of C; with 2 pieces of C (one gift per ticket) |
| An extra percentage, on the first two offers | `PIECES` | one row more, `withExtra` true: the first quantity that gets the promotion; none when nothing is left to take it on |

- **A row**: `kind`, `pieces` (null for a ticket), `otherPieces` (null but for `OTHER_ITEM`), `gross` (every piece at its price, the
  free ones too), `discount` (all that is taken off, the value of the free pieces too), `freePieces`, `total` (always `gross` −
  `discount`), `reached` (the offer takes something off this cart), `withExtra`. Codes and numbers only: the front writes the text.
- **A linked offer's row** (3.12.0): `pieces` (of A), `otherPieces` (of the gift's list), `freePieces` (0 at a percentage), and
  piece by piece `piecePrices` (what each pays, the gift 0 or its reduced price) with `pieceParts` at the same place (`BUY`,
  `BUY_2`, `GIFT`); their sum is `total`. Not written above 50 pieces. A piece of A at 100, the gift at 50, a piece of B of
  "A + B gives C" at 80 (`secondUnitPrice`, written for it only).
- **A draft not finished**, or a value that means nothing (0 %, 101 %, 1.5 piece, an unknown kind): 200 with `rows` empty.
- **One formula each**: `PromotionOffer` in core holds the engine's rules (the free pieces, the pieces of B a purchase opens, the
  ticket discount, the two minimums) and `PromotionCalculationService` calls them; the discounts are `LineDiscounts` and
  `PromotionExtra`. The money off B is worked out by the engine since 3.12.0 (`lineResults`).
- **The offer alone**: no ERP discount, no other promotion, the promotion in force.
- Tests: `PromotionExampleTest`, `PromotionExampleEngineTest` (each row against the engine for the same cart).

### Several targets, division and soldé condition at the stores (3.10.0, ZEN)

A head office sends these promotions as it sends those for loyalty members (below), by the store's version only.

- **The copy** (`PromotionCopyDTO`) carries `targetCodes` (the codes, sorted; their level is the promotion's scope) and
  `clearanceCondition`, each only when there is one: any other promotion's copy is the JSON of before.
- **To a store of 3.10.0 or later only** (`HoPromotionService.receivesTargets`, the version of its heartbeat). To an older
  store, or one never heard, the code goes as removed: it would give the benefit to other articles.
- **After an upgrade they go out by themselves**: the heartbeat that reaches 3.10.0 records them again for that store
  (`targetsForStore`), and its next pull brings them. A store put back to an older version gets them as removed.
- **At the store** (`PromotionDownHandler`) the codes are stored as they come: a famille not in the store yet does not hold the
  promotion back (one log line), its articles match once they are there. A promotion on one target waits for it, as before.
- **A code changed at the head office** sends the promotions that have it among their targets again (`PromotionTargetCodes`).
- **The Stores page** says it in the details of a store older than 3.10.0 whose promotions are the head office's
  (`promotionsIgnored`); when its loyalty is the head office's too, the sentence names the promotions for members as well.
- Tests: `HoPromotionServiceTest` (`targetsToTheStoresThatKnowThem`, `targetsFollowTheHeartbeat`),
  `PromotionDownHandlerTest.severalTargets`, `PromotionTargetsTest.renamedAtTheHeadOffice`.

### The form: several targets, division, soldé (3.10.0, ZEN)

Front: `PromotionsManagement.vue`, the rules in `src/libs/promotion-targets.js` (pure), the popup
`components/admin/TargetLevelsModal.vue`, the filters `components/admin/LevelFilters.vue`.

- **Targets**: for the scopes catégorie, famille, sous-famille, section and division, the list adds a target, each one a chip
  that can be taken off; the list button opens the popup. Catégorie, section and division are offered only where the
  installation has some (`GET /item/divisions` for the last). The form has one scope, so one level; the server's
  `PROMOTION_TARGETS_MIXED` remains as a fallback. A code unknown here has the badge "introuvable ici".
- **The popup** shows the whole level, in the order of its codes, without pages (the lists the page has already read): a
  text, the filters of the levels above (each limits the ones below; a choice that no longer fits is cleared), "Tout cocher"
  for the rows shown, ticks hidden by a filter kept and counted. Active rows only; a target that is inactive or gone stays
  ticked.
- **A parent or its rows**: a row with a level below can be opened; inside, "Prendre toute la famille" makes the parent
  itself the target, or the rows are ticked. A parent includes what is created in it later, ticked rows do not: the popup
  says it. The form's scope follows the level confirmed. Ticks of another level are kept, and shown as blocking, until
  "Décocher et choisir ici".
- **Soldé condition**: three radios, "Tous les articles" first. Shown where the installation has catégories, sections or
  divisions, or when the promotion already has a condition; never on a ticket discount. So EMTOP, Happyness and ParaFendri
  see the form of before, with several targets on famille and sous-famille.
- **Sent**: always `targets` (an empty list for the other scopes) and `clearanceCondition` (`targetFieldsToSend`).
  "Dupliquer" copies both. A promotion used in a sale: both locked, with the other fields.
- **The list**: one target by its name, several as "4 familles" with the names in a tooltip (the first 20, then "et n de
  plus"); a badge for the soldé condition.
- Checks: `tools/promotion-targets-check.mjs` (the rules, the popup, the form, the list, the Stores page).

### Items from Excel (3.10.0, ZEN)

On the form, target "Groupe d'articles" (discount and quantity promotions), the button "Importer (Excel)" beside the lookup's
opens a panel (`PromotionItemsImport.vue`, on the pattern of the convention cards' import). It only reads the file: the items
found become chips of the group, and the promotion is saved by "Enregistrer" as before. No event, no right and no
configuration key of its own. Off when the form is locked (promotion used in a sale).

- `GET /promotion/group-items/template?lang=fr|en`: the empty .xlsx, one column "Numéro d'article" / "Item number", as text.
- `POST /promotion/group-items/import` (multipart `file`), store and head office (`PromotionItemsImport`, read only):
  `{lines, accepted, items, refused: [{row, number, reason, firstRow?}]}`, `items` being lines of the target lookup
  (`ItemLookupLineDTO`). The promotion API's right: a logged user; 409 `PROMOTION_OWNED_BY_HEAD_OFFICE` on a store whose
  promotions are its head office's.
- **Each value, in this order**: ERP item number (`nav_item_no`: the target "toutes les variantes"), item code, active barcode
  (that one item). Only what the lookup offers: active items, not packs.
- **Reasons of a refused line**: `EMPTY` (content on the line, no number; a blank line is skipped), `CHANGED_BY_EXCEL` (a
  number cell over 15 digits, or "1,23E+15" as text when no item has that code), `DUPLICATE_IN_FILE` (the same value, or
  another value of the same target), `NOT_FOUND`, `NOT_AVAILABLE` (inactive, or a pack).
- **File refused whole**: `PROMOTION_IMPORT_EMPTY`, `_TOO_BIG` (2 MB), `_NOT_XLSX`, `_NO_HEADER`, `_TOO_MANY_ROWS` (2,000).
  Header names in French or English, other columns ignored.
- Items already in the group are skipped and counted ("déjà dans la liste"). Above 100 items the form draws 100 chips and shows
  a search in the list (`shownGroupEntries`); all of them are saved.
- The save reads the group's items 1,000 ids at a time (SQL Server takes 2,100 parameters).

Tests: `PromotionItemsImportTest`, `PromotionGroupItemsTest.largeGroup`, `PromotionListTest`; front `tools/promotion-items-import-check.mjs`.

Measured on 2026-12-20 with a group of 2,000 items (development PC, SQL Server): reading the file 1.4 s; the save 2 to 4 s.

**The list** (`GET /promotion/paginated`) sends for a group `groupCount` (item rows + ERP item numbers) and neither
`groupItems` nor `groupNavItemNos` (`PromotionListLine`; the counts in one query, `PromotionRepository.countGroups`): 39 KB in
place of 2 MB. Any other promotion is sent as before. The page reads the whole promotion (`GET /promotion/{id}`, 0.3 to 1 s
with 2,000 items) to open, duplicate, activate or deactivate it: those send the whole group back (`wholePromotion`). The
names of the ERP numbers are asked 100 at a time: they are in the address, too long for the server with 2,000.

**The copy to a store**: about 2 s (6 s before), the items read 200 codes at a time (`PromotionDownHandler.itemsOf`) and one
insert per item; a group of 2,000 ERP numbers 2.4 s, as before. The transaction is stopped at 15 s. Measured over 49 groups of
each kind: 2.0 to 2.7 s on a quiet PC, 3 to 7 s on one busy with other work. The stop was reached twice, on a group the store already held:
SQL Server short of memory made the read of its items wait (`RESOURCE_SEMAPHORE`), or the PC was overloaded. Nothing is lost then: the row
is in error, the promotion stays as it was, and the next cycle (30 minutes, or "Run now") tries it again.

**The price at the till** does not depend on the size of the group: whether an item is in it is read from the item's own groups
(`findActiveByGroupItemId`, `findActiveByGroupNavItemNo`, an index seek each), also when the pieces are counted across the
lines and for "buy N of the group, get B"; the engine never loads the group (`PromotionGroupNotLoadedTest`). Only the check of
a typed promo code (`validatePromoCode`) still reads the group once, 0.2 s: the till receives its items. Measured on ZEN's 21,900
items, the engine alone, median of 30:

| Cart of 10 lines | No group | 2,000 items, before | 2,000 items, now | 2,000 ERP numbers, before | 2,000 ERP numbers, now |
|---|---|---|---|---|---|
| the price of one item, discount | 29 ms | 155 ms | 38 ms | 40 ms | 37 ms |
| the cart, discount from 3 pieces | 37 ms | 181 ms | 36 ms | 57 ms | 58 ms |
| the cart, "buy 2 of the group, get B" | 37 ms | 287 ms | 44 ms | 42 ms | 38 ms |

### Every variant of a NAV item (3.1.0, ZEN), step 1

At ZEN every variant is its own item row; the variants of one ERP item share `item.nav_item_no`. EMTOP and Happyness
have no NAV item number on any row (only the ZEN connector fills it): nothing below ever happens there. Design and
steps (step 0, 2026-10-23): 1 data and matching, 1b the "toutes les variantes" box of the promotion form, 3 the head
office copy and `Item` equality, 2 counting across cart lines (every scope, decision 6a), 4 the lookup popup.

- **Targets**: an ITEM promotion targets one item row (`item`, as before) or one NAV item number (`navItemNo`); an
  ITEM_GROUP holds item rows, NAV item numbers (`groupNavItemNos`) or both. A NAV item number stands for every item
  carrying it at ticket time, also the variants synced after the promotion was made: nothing is expanded at save.
  `getNavItemNo` (the benefit of a cross-product on any variant) is in the entity and the table only.
- **Matching** (`findBestItemPromotion`): for an item carrying a NAV item number, ITEM on its row > ITEM on its NAV
  number (`findActiveByNavItemNo`) > its groups, the groups of rows (`findActiveByGroupItemId`) and of NAV numbers
  (`findActiveByGroupNavItemNo`) read as one level where priority decides (decisions 4 of 2026-10-23); then the scopes
  below as before. An item without one reads exactly what it read before (blank counts as none). Both lookups filter
  on the scope. `matchesBuyTarget` (cart pass, cross-product buy side) matches a NAV number the same way; a group by
  the item's own groups (3.10.0), its NAV numbers read only for an item carrying one. A promotion with `getNavItemNo` never discounts the buy line
  (`eligible`, as `getItem`); the cart pass gives it to the lines of the NAV number's variants (step 2).
  Quantities count across the cart lines since step 2 (**Counted across the cart lines** below).
- **Save** (`PromotionService.normalise`, also for a copy received from the head office): the three trimmed, blank =
  none; an ITEM with both `item` and `navItemNo` is refused; `navItemNo` kept on ITEM only, `groupNavItemNos` on
  ITEM_GROUP only (a group needs at least one row or NAV number), `getNavItemNo` cleared outside QUANTITY_PROMOTION as
  `getItem`; a benefit on both `getItem` and `getNavItemNo` is refused; an ITEM promotion whose `getNavItemNo` equals
  its `navItemNo` is a same-item promotion (`getNavItemNo` cleared, decision 6c). Steps 1 to 3 refused NAV targets on
  a QUANTITY_PROMOTION; step 2 lifted it. All three locked once the promotion is used. `POST /promotion` and
  `PUT /promotion/{id}` answer a refusal with 400 and its reason (500 before 3.1.0).
- **SQL**: `db/3.1.0/update.sql`, section "Promotions on every variant of a NAV item"; no data changed.
- **Head office to store (step 3)**: `PromotionCopyDTO.navItemNo`, `getNavItemNo` and `groupNavItemNos` (sorted;
  null / empty when none, as a copy of before reads, so an existing promotion compares equal and is not rewritten).
  `PromotionDownHandler.build` copies them as they are: a NAV target never makes a promotion WAITING (the variants
  synced later match it); a group is missing only when none of its rows is here and it holds no NAV number. A number no
  item of the store carries yet is one INFO log line when the promotion is written ("no item of this store has ERP
  item number X yet"). A store of a build before this step ignores the fields (unknown fields ignored) and saves the
  promotion without that target: it matches nothing there. Tests: `PromotionDownHandlerTest` (`navTargets`,
  `copyOfBeforeEqual`), `HoPromotionServiceTest.payloadNavTargets`.
- **`Item` equality (step 3, root cause of the group saved with one item)**: `Item.equals` / `hashCode` are written
  by hand: equal by id read through `getId()` (a Hibernate proxy equals its item, and an item compares with a proxy not
  loaded without loading it), an item without an id equal only to itself, one hash for every item (it never changes
  when the id comes at save; the sets and maps of items are small: a promotion group, an invoice's lines). Lombok's
  `@EqualsAndHashCode(callSuper = false)` left the id out. The other maps keyed by `Item` hold saved rows only
  (`InvoiceService` and `PurchaseInvoiceService`, the lines of saved tickets / purchases; `HoSupplyPriceService`, items
  loaded by code or id), so they group as before. The group workarounds (`GroupItemsDeserializer`, `loadGroupItems`)
  stay. Test: `ItemEqualityTest`.
- **Form (step 1b, `PromotionsManagement.vue`)**: the item search is unchanged; `GET /item/search` gives each item its
  `navItemNo`. A chosen item that has one shows "Toutes les variantes de cet item (<n°>)" under the field; checked, the
  form sends `navItemNo` and no `item`. The same box on each chip of a group (checked chips go as `groupNavItemNos`,
  the others as `groupItems`) and under the free item (`getNavItemNo`). The boxes are hidden on a quantity promotion
  until step 2 (`NAV_TARGETS_FOR_QUANTITY`, true since step 2). An edit loads the three targets and
  sends them back unchanged (a saved NAV target shows its label, its box checked and disabled; X clears it); they lock
  with the other targets once used. The list's target and benefit columns and the consult view read "<name> —
  toutes variantes (<n°>)"; a group counts rows and NAV numbers. The names come from `GET /nav-item/names` (one read per
  list page, for the numbers not known yet; none when the page has no NAV target).
  `NavItemService.namesOf`, `ItemRepository.NAV_ITEM_NAMES` (a seek on `ix_item_nav_item_no` on ZEN's French_CI_AS,
  plan checked); test `NavItemQueryTest.names`.
- **Target lookup (step 4, 2026-10-23)**: a list button beside each target field of the form (item, free item, group
  items) opens `LookupModal.vue` (`components/admin`; since 3.10.0 the levels have their own popup, `TargetLevelsModal.vue`,
  above): a search (300 ms), a page of 20 lines, the total, the pages (3.10.0, the form passes the two optional properties:
  `endless`, 100 lines at a time while scrolling instead of pages, and `tree`, the filters of the API below); single = a click picks and closes, multiple (group items) = a box per line
  and "Add (n)". The typed searches are unchanged. API `GET /item/lookup?scope&q&page&size` (core, read only, size at
  most 100, 50 before 3.10.0; 3.10.0, scope ITEM: the optional filters `category`, `family`, `subFamily`, `section`,
  `division`, codes, the catégorie as a promotion reads it; `ItemService.lookup`, `ItemLookupQuery`, native SQL): scope ITEM gives, in one UNION ALL, a `NAV_ITEM` line
  per ERP item number of the active items (`id` its lowest active variant, `variantCount`) and a `ROW` line per active
  item, by name, ERP item number (two ERP items of one name: each NAV line right above its own variants), the NAV line
  before its variants, then by code; packs (PACKAGE) and inactive items left out (active 1 or null); search on code, name, ERP item number and barcodes (their item ids read first, as `GET /item/search`), a
  NAV line matching when one of its variants does (a derived table of the matching numbers joined to the group).
  FAMILY, SUBFAMILY (its famille), CATEGORY, SECTION (its sous-famille, by code): code and name of the active rows. The
  total comes with the lines (`COUNT(*) OVER()`). The labels are built by the screen (i18n): "<name> — toutes variantes
  (<n°>)", "<name> — <variant> (<code>)", "[code] name (parent)". A customer without ERP item numbers gets ROW lines
  only, from the same statement. Picked: a ROW as the typed search; a NAV_ITEM on the item or the free item = its
  variant with "toutes les variantes" ticked (unticking it clears the field: no single item was chosen); in the group a
  chip on the ERP item number (`groupNavItemNos`) or the item, duplicates skipped; a sous-famille also sets the famille
  filter. Speed on ZEN's head office (21,904 items, SHOWPLAN and runs of 2026-10-23): a scan of the item table per half
  (a search `LIKE '%…%'` can use no index), about 260 ms for a page and its total with a search, 200 ms without; no
  index would help. Test: `ItemLookupQueryTest` (H2, SQL Server mode).
- Tests: `PromotionNavTargetTest` (every variant, a variant synced later, order, groups one level, no NAV number no
  reads, scope filter, benefit on a NAV number, buy side), `PromotionGroupItemsTest` (save rules, lock);
  `PromotionAllItemsScopeTest` and `PromotionCategorySectionScopeTest` unchanged (their stubs throw on any other lookup);
  `QueryParameterBindingTest` binds the two new queries.

### Counted across the cart lines (3.1.0, rule 6a, step 2 of the promotions for variants)

Decisions of 2026-10-23, every customer, no setting: a quantity promotion (a minimum quantity, "buy N, get M free",
the buy side of a cross-product) counts Q = the whole pieces of **every cart line of its target** (an item row, a NAV
item, a group, a section, a sous-famille, a famille, a catégorie, all items), not each line alone. A cart of one line
is priced exactly as before.

- **Levels** (decision B): row, NAV item, group (rows and NAV numbers), section, sous-famille, famille, catégorie, all
  items. Each level counts only the lines no earlier level took: a line taken by its own row promotion does not count
  in its NAV item's Q (6b), nor a line taken by a NAV promotion in its famille's. Within a level each line takes its
  best promotion as the cascade does; Q counts every open line of the level that the promotion targets.
- **Free pieces**: F = freePieces(N, M, Q), repeated per group (6 pieces of "2 → 1" = 2 free), given to the lines it
  counts cheapest unit price first (3.12.0: VAT included), then the smallest item id, at most each line's pieces; never a piece added (only scanned
  pieces are free). With at least 1 free piece the promotion takes every line it counts (decision C): a line given 0
  is at full price with that promotion and no other one. Below N + 1 it takes no line and the hint is as before; the
  pieces still to scan ("N more free") are on one line of the target only, the last by item id then quantity (3.12.0, `lastByRank`:
  the same whatever the order of the cart).
- **Engine** (`PromotionCalculationService.resolveCart`): reads each level's promotions once per key for the cart,
  `eligible` with each promotion's own Q, the SalesPrice / SalesDiscount comparison per line as before. A line
  not whole keeps its own quantity (never a quantity promotion, 2.2.1).
- **API** (decision A): `POST /price-calculate` takes `cartLines` (`{itemId, quantity, unitPrice}`, the cart in order,
  this line included; absent: first; none or this line alone: priced alone, exactly as before) and answers
  `acrossLines` (the answer differs from the line priced alone). The cart pass (`POST /price-calculate/cart`, with
  `customerId`) adds `lineResults`: every line priced with the cart around it, with `acrossLines`; a cart of one line,
  priced alone (screen test case 6 of 2026-10-23: a line left alone by a removal must lose the free pieces of
  the group it was in). A till of before sends no lines and ignores `lineResults`: single-line pricing as before.
- **One item on several lines (3.12.0, Zein 2026-12-25)**: the lines count, not the items. As soon as a cart has two lines its
  pieces are counted over all of them, even when they are the same item (two sellers, a bulk line beside a whole one): "buy N,
  get M free", "from N pieces" and the progressive promotion. Such a cart is priced exactly as the same lines in a cart that holds
  another item too. Before (rule 6a of 3.1.0, written when one item was always one line), a cart that held one item only priced
  each of its lines alone: "2+1" on lines of 2 and 1 pieces at 100 paid 300, now 200; "from 3 pieces, 10 %" 300, now 270; and one
  amount goes up, as on one line of 3 pieces: with an ERP discount of 40 % the "2+1" paid 180 (the ERP discount on each line),
  now 200 (the group is complete, the free piece replaces the ERP discount). In the price call the line asked is the first line
  of its item with the quantity asked, else the first line of its item, and the item's other lines are kept (before, the line
  asked stood for every line of its item: it could answer the free pieces of its twin line; the request names no line, the cart
  pass does and sets the lines). A cart of one line: not one byte moves. Without a promotion counted by pieces, the same answers
  and the same queries as before, with nobody, a member, a card (a price call of one item on every line reads no "buy A, get B":
  the article given never buys). `PromotionOneItemLinesTest`; the amounts for the customers: `docs/deploy-note.md`, "One item
  on several lines of a ticket".
- **Cross-product**: entitled = floor(Q / N) over every buy line (before: the sum of each line's floor); the benefit
  on an item or on any variant of an ERP item number (`getNavItemNo`), cheapest first; `getItemName` of a NAV benefit with no variant in
  the cart from `ItemRepository.findNavItemNames`. Promo code (`GET /price-calculate/promo-code/{code}`):
  also `navItemNo`, `groupNavItemNos`, `getNavItemNo`.
- **Till** (`ItemSelection.vue`): every price question carries the cart's lines (`priceLines`, `libs/free-pieces.js`);
  the cart pass applies `lineResults` (`applyLineResults`) to every line whose answer differs from what it shows, as a
  per-line answer (the hint included), never to a line with a manual discount, then shows the cross-product messages. A line taken by a free
  promotion with 0 free piece of its own (decision C) shows the promotion's name as a badge (`freeGroupLine`). A line
  keeps `navItemNo` (an ITEM code on an ERP item number re-prices its variants' lines), `freePromotionId` and
  `acrossLines`. Recall and pending list: the ticket's lines go with each question. Payment: its price questions carry
  the cart; a "buy A, get B" code is accepted there since 3.12.0. Split bill (decision D): a line that
  counts in a free promotion giving a free piece to another line (taken by it, 0 of its own) is not paid alone either.
- Tests: `PromotionAcrossLinesTest` (NAV item two variants, repeat per group, hint on one line, 6b, group,
  section, famille and levels, all items, decision C, one line as before, unrelated lines, cross buy side, free item on
  any variant); `PromotionAllItemsScopeTest`, `PromotionCategorySectionScopeTest`, `DecimalSafetyNetTest` unchanged.
  Before deploying: check EMTOP and Happyness for quantity promotions with a scope other than ITEM (their counting
  changes).

### The filters of the list (3.11.0, ZEN)

`GET /promotion/paginated` (`PromotionAPI`, `PromotionService.findAllPaginated(page, size, PromotionListFilter)`): every filter is
optional and is a condition of the query, so the total and the pages are the filtered ones. The order: priority, creation,
then the id (two promotions of the same priority and time keep their place from a page to the next).
- `search` (code, name, description, amounts; the type, level and benefit by their exact name, as before) and `active`, as
  before; `convention` (`public`, `members`, `reserved`, a convention's id) as in **Réservée à**.
- `from` / `to` (`yyyy-MM-dd`): the promotions valid at least one day of the period, both included: starting on or before
  `to` and ending on or after `from`; an empty date of the promotion is no limit; one of the two alone is a limit alone.
  `to` before `from`: 400.
- `type` (`SIMPLE_DISCOUNT`, `QUANTITY_PROMOTION`, `CART_DISCOUNT`): a filter of its own. Before, the page put the type into
  the search text (`search=chemise SIMPLE_DISCOUNT`), which no code or name contains: a search with a type found almost
  nothing. The page now sends `type` apart.
- `kind` (3.12.0, `PromotionKind`): `PROGRESSIVE` or `LINKED`. The type does not tell them apart: a progressive promotion is a
  `QUANTITY_PROMOTION` (and still comes with that `type`).
- `scope`: the target level. `clearance`: `CLEARANCE_ONLY`, `NOT_CLEARANCE`, or `ALL` (those without the condition).
  `requiresCode`: `true` the promo codes, `false` the automatic ones.
- `storeId`, a head office only (`PromotionHeadOfficeHooks.addressedTo`, `HoPromotionService`): the promotions this store
  receives, those with its row in `ho_promotion_store` and those without any row (every store). Ignored on a store. It does
  not look at what a store's version or loyalty keeps it from receiving.
- `itemId`, or `navItemNo` (every variant of the ERP item number): the promotions that reach it, below.
- `state` (`PromotionListFilter.State`, today by the server's date): `CURRENT` active (or null, as the engine) and valid today
  (no start or started, no end or not ended; the day of the week and the hours are not looked at), `UPCOMING` active and
  starting after today, `ENDED` its end date passed (active or not), `DISABLED` switched off. `ENDED` and `DISABLED` may meet.
- A value it cannot read (a type that does not exist, a date not `yyyy-MM-dd`): 400.
- Tests: `PromotionListFiltersTest` (core, H2; `state`), `PromotionsByStoreQueryTest` (head office, H2). Run once, read only, on the
  dev SQL Server databases (head office, store B): each query 3 to 40 ms.

### The promotions that reach an item (3.11.0)

`core.service.PromotionsOfItem.reaching(items)`: one `Specification<Promotion>`, to be combined with any other (state, dates,
store), for the list's filter and for the promotions of an item (below). It reads the levels as the till's engine
(`PromotionCalculationService.readLevel`, the `findActiveBy...` queries; the item's section, catégorie and division codes
come from `PromotionsOfItem`, which the engine now calls): its row (`item_id`), its ERP item number (scope ITEM), the
groups (its row or its ERP number), the section, the sub-family, the family, the catégorie (its own, else its family's), the
division, each alone or among several (`promotion_target`), and every promotion "all the articles". With its soldé condition
read at the item's price today. "Buy A, get B" reaches B too (`get_item_id`, `get_nav_item_no`). 3.12.0: a linked offer that
names the item in any part (`promotion_part`, at any of its seven levels, in any case). Never a ticket discount (CART). Several items (the variants): grouped by what decides (ERP number, levels, soldé), one condition per group. 3.12.0: the
caller says which items are soldé (`reaching(items, solde)`: `PromotionService`, the explanation).
It says which promotions concern the item, not which one the till applies (the most specific level, the priority, the days
and hours, the quantities, the code and the customer are not looked at). Subqueries, never a join on a collection: a
promotion comes once. `PromotionListFiltersTest.sameAsTheEngine` proves the same promotions as the engine's queries.

### The promotions of an item (3.11.0, ZEN, point 5)

Computed on request, for one item; nothing is read when a list loads. Brand is not a target and is not looked at.

**At a store: which one applies, and why not the others** (`PromotionCalculationService.explainItemPromotions`).
- `POST /price-calculate/explain`, the body of `POST /price-calculate` (`itemId`, `quantity`, `customerId`,
  `appliedCodes`, `cartLines`, `conventionCardNumber`, `loyaltyMemberId`): the till, for an item in the cart or not yet
  in it (not in `cartLines`: priced as a line of its own beside them, as the price call does). Any logged user, as the price
  call. No `itemId`, or an unknown item: 400 `{error}`.
- `GET /price-calculate/explain/{itemId}`: the block "Promotions" of the store's item card: a plain ticket (one piece, the
  default customer, no promo code, no member, no card, no other line).
- The winner always comes from `calculateItemPrice`: both run `priceLine`, the code of the price call (unchanged; it only
  records what each run read and found). `price` in the answer is the price call's own answer for the same body, so the
  explanation can never contradict the cart. `PromotionExplainTest` checks, on chosen cases and on 600 drawn ones (levels,
  priorities, members and their levels, a convention and its limit, codes, days, hours, quantities, free pieces, soldé,
  "buy A, get B", the ERP discount, a cart), that the price call's JSON is the same, that the row `APPLIED` is its winner and
  that no reason is `UNEXPLAINED`. The existing price tests did not change.
- Answer `ItemPromotionsExplanationDTO`: `itemId`, `quantity`, `price` (the price call's answer), `appliedPromotionId`
  (null: none, the ERP price or discount wins, or nothing reaches the item), `lineGross` (VAT included, before any discount),
  `lineDiscount` (as the till and the sale compute it, `LineDiscounts`; free pieces apart), `lineNet` (the price after
  promotion), `promotions` (rows below), 3.12.0 `itemDiscount` (the item's own discount in force, `pricing.md`).
- Each row (`core.dto.PromotionOfItemDTO`, empty fields left out): `promotionId`, `code`, `name`, `description`,
  `promotionType`, `scope`, `targetCodes`, `benefitType`, `discountPercentage`, `discountAmount`, `minimumQuantity`,
  `freeQuantity`, `minimumAmount`, `priority`, `startDate`, `endDate`, `extraDiscountPercentage`, `extraStartDate`,
  `extraEndDate` ("Remise supplémentaire"), `requiresCode`, `dayOfWeek`, `timeStart`,
  `timeEnd`, `clearanceCondition`, `memberOnly`, `memberLevelKeys`, `conventionId`, `conventionCode`, `getItemId`,
  `getItemCode`, `getNavItemNo`, `state` (`CURRENT` or `UPCOMING`), `status`, `reason`, `beatenById`, `beatenByCode`.
- `status`: `APPLIED` (it prices the line), `CART` (the article given of a "buy A, get B": the cart's pass gives it on this
  line), `NOT_APPLIED` with a `reason`. Order: applied, cart, not applied; those to come last; then the level (the most
  precise first), the priority, the start, the code.
- `reason`, in the order the explanation looks (`PromotionCalculationService.Reason`):
  - `NOT_STARTED`: starts after today.
  - `RESERVED_TO_MEMBERS`: for loyalty members, none on the ticket. `RESERVED_TO_MEMBER_LEVELS`: the member's level is not
    among its levels.
  - `RESERVED_TO_CONVENTION`: reserved to a convention, not the ticket's card (or none). `CONVENTION_LIMIT_REACHED`: the
    card's limit is reached.
  - `CLEARANCE_NOT_MET`: its soldé condition is not met by the article's price.
  - `CROSS_PRODUCT_BUY`: a "buy A, get B" whose benefit goes to another article. `CROSS_PRODUCT_BENEFIT`: this article is B,
    and the cart does not hold what A asks (or the pass gave it nothing). 3.12.0, this article with a discount of its own: the
    offer is `APPLIED` when it wins, `ERP_DISCOUNT_BETTER` when the item's percentage does.
  - `REQUIRES_CODE`: its promo code is not entered. `DAY_NOT_MET`, `TIME_NOT_MET`: not today, not at this hour.
  - `TAKEN_BY_FREE_PROMOTION`: the line is taken by a free-pieces promotion. `CROSS_PRODUCT_ON_LINE`: the line is reached by
    a "buy A, get B" benefit; the line's own promotions are not tried.
  - `MORE_PRECISE_TARGET`: a promotion on a more precise level applies (`beatenBy…`).
  - `MIN_QUANTITY_NOT_MET` (the pieces of every cart line of its target, rule 6a), `FREE_PIECES_NOT_REACHED` (not enough
    pieces for its free ones).
  - `LOWER_PRIORITY`, `SMALLER_DISCOUNT`: the same level's choice, priority then the bigger discount (`beatenBy…`).
  - `ERP_DISCOUNT_BETTER`: the customer's ERP discount beats it (`price.discountPercentage`, `price.source`); 3.12.0: or the
    item's own discount, a free promotion the line left included (`itemDiscount.applied` tells which).
  - Between the runs (everybody, members, convention), money decides, not the level: a members' promotion on the family wins
    over a public one on the item when it takes more off the line; the public one then shows `SMALLER_DISCOUNT` beaten by it.
  - `UNEXPLAINED`: never returned (the tests); a page shows it as "not applied".
- Reads: the price call's own queries, the levels it did not need (it stops at the first level with a winner), one query for
  those to come and the article given of a "buy A, get B" (`PromotionsOfItem.reaching(item).and(inForceOrLater(today))`),
  and the cart's cross-product pass only when such an article is shown. Ticket discounts (CART scope) are not rows: they do
  not price a line.
- Timings, read only, on the dev SQL Server (store B, 3,183 items, 25 promotions; 30 runs after 5, median / max): the price
  call alone 2.6 to 7.0 ms, the explanation alone 8.3 to 13.1 ms (one max of 220 ms, a pause of the JVM); with a cart of five
  lines, the price call 13.8 to 19.9 ms, the explanation 16.2 to 20.4 ms.

**At a head office: the promotions that reach an item, without "applied"** (the engine is the store's).
- `GET /admin/headoffice/promotions/of-item?itemId=` or `?navItemNo=` (every variant) (`HoPromotionTargetAPI`,
  `HoPromotionService.ofItem`, `PromotionService.ofItem`): the promotions in force or to come (active, no end or not ended;
  `PromotionsOfItem.inForceOrLater`) that reach it, as `PromotionOfItemDTO` with `state`, the conditions above and the
  stores: `allStores` (no row in `ho_promotion_store`) or `stores` (`id`, `code`, `name`, by code). No `status` or
  `reason`. Order: current first, then the start, the priority, the code. An unknown item, or nothing given: `[]`.
- The stores it names are its targets; what a store's version or loyalty keeps it from receiving is not looked at, as the
  list's filter by store.
- Five queries whatever the number of promotions (the item, the promotions, their targets, their rows, the stores).
  Timings on the dev SQL Server (head office, 3,170 items, 23 promotions): 29 to 54 ms median, 137 ms max, for 5 or 6 rows.
- Tests: `PromotionListFiltersTest.ofItem` (core, H2), `PromotionsByStoreQueryTest.ofItem` (head office, H2).

### Resolution order (per item)

`PromotionCalculationService.findBestItemPromotion` then `calculateItemPrice`:

1. **Scope cascade**, most specific first: ITEM > ITEM_GROUP > SECTION > ITEM_SUBFAMILY > ITEM_FAMILY > CATEGORY > DIVISION > ALL_ITEMS
   (SECTION and CATEGORY since 3.1.0, DIVISION since 3.10.0, each skipped for an item without a section / catégorie / division code; for an item carrying
   a NAV item number, ITEM on its row > ITEM on its NAV number > groups of rows and of NAV numbers, see **Every variant
   of a NAV item**).
   Each scope loads its active, in-date promotions, then drops those failing the promo-code,
   minimum-quantity, time-window or day-of-week filters. A scope left with no candidate falls
   through to the next one. The first scope with a candidate wins; less specific scopes are not consulted.
   Cross-product promotions (`get_item_id` set) are skipped here; the cart pass handles them.
2. **Within that scope**: highest `priority`; on a tie between percentages and amounts, the lowest amount the line pays, then the
   smallest id (3.12.0, "The best price between promotions", step 3). With free pieces among them, the lowest amount the cart
   pays, line by line (step 4).
3. **ERP comparison**: SalesPrice, if any, is the base price. FREE_QUANTITY always applies (with its N; free pieces
   only among the pieces scanned, 3.1.0), except against a discount per item (3.12.0, below).
   Otherwise the promotion applies only if it beats the customer's SalesDiscount: a percentage by its %, a fixed
   amount by the money it takes off the line (below). A tie keeps the SalesDiscount. If the promotion loses, ERP
   pricing is kept and no other scope is tried.

**A fixed amount against the ERP discount** (3.11.0). A fixed amount is taken once for the line, whatever its pieces; the
ERP's percentage is taken on every piece. So the two are compared in money on what the line pays, VAT included, to the
millime, the extra percentage in it ("Remise supplémentaire") and without the free pieces of a "buy A, get B"
(`PromotionCalculationService.fixedBeatsErp`). Article at 100:

| Promotion | ERP discount | Pieces | Promotion gives | ERP gives | Kept |
|---|---|---|---|---|---|
| 30 off | 20 % | 1 | 70 | 80 | the promotion |
| 30 off | 20 % | 2 | 170 | 160 | the ERP |
| 30 off, then 20 % | 40 % | 2 | 136 | 120 | the ERP |
| 30 off | 30 % | 1 | 70 | 70 | the ERP (a tie) |

The till asks the price again at each change of quantity, so the choice is made again. Before, the amount was turned into a
percentage of one piece, whatever the quantity, and of a price before VAT: the customer could pay more than with the ERP
discount. A line in a cart reads the "buy A, get B" promotions for this comparison, only when a fixed amount meets an ERP
discount. Two equal ZS Retail promotions: the better one first (rule 2), then against the ERP discount. Tests: `FixedAmountAgainstErpTest`.

**A free promotion against a discount per item** (3.12.0, ZEN). When lines of a "buy N, get M free" have a discount of their own
(`item_discount`, `pricing.md`), the ways they may leave the offer are compared in money, VAT included, on what the whole cart
pays (`PromotionCalculationService.settle`):
- (a) the offer on every line it counts, as always: a line given no free piece is at full price;
- (b) some of the lines with a discount leave the offer for that discount, or for a promotion of the offer's own level and priority
  (topic 2, step 4): never for a wider promotion, nor one of a lower priority; the offer counts the lines that stay, which go on to
  the next levels when it gives them nothing more.

The cart that pays the least wins; a tie keeps the most lines on their percentage. The customer gets the best price, so the lines
with a discount do not always leave together: only those that gain do. Not simply the highest percentages: a free piece goes to the
cheapest line, so a cheap line with a small percentage may be the one to take out ("1 + 1", H at 100 with 50 %, L at 10 with 10 %,
N at 100: L alone leaves, 109; by the percentage 150). How the ways are tried, and what a large cart may miss: "How many ways a cart
tries", below. **The order of the lines changes no total**: the lines are taken by their price, their percentage and their item, never by
their place in the cart. Two free offers at two levels give the same total whichever line was scanned first (X at 40 % x 3 in "2 + 1",
Y x 4, "3 + 1" on the famille: 480 in both orders).

"2 + 1 free", articles at 100 (X) and 20 (Y); (a) every line in the offer, (b) every discounted line out of it:

| Cart | (a) | (b) | Kept |
|---|---|---|---|
| X at 40 % x 3 | 200 | 180 | 180, no free piece |
| X at 20 % x 3 | 200 | 240 | 200, one free piece |
| X at 60 % x 2, Y x 3, one group | 240 | 80 + 40 | 120: X at its percentage, one Y free |
| X at 5 % x 2, Y x 1, one group | 200 | 190 + 20 | 200: Y free, X at full price |
| X at 10 % x 3, Y at 50 % x 1, one famille | 300 | 270 + 10 | 210: Y alone leaves (10), one X free (200) |

- 5 pieces at 100 with 5 %, "4 + 1" on the article, 30 % on its famille: 400, one free. The famille's 70 a piece is never compared:
  a more precise promotion comes first (the decision of 2026-12-23, 350, was withdrawn). At 4 pieces the offer gives nothing yet:
  the famille's 30 % applies, 280. The prices of a loyalty member and of a convention may reach a line that left, as any line no
  free promotion takes.
- **The hint** "one more piece is free" is sent only when that piece would really be free: the cart is worked out again with the
  missing pieces on the line that shows the hint. "2 + 2" at 40 %: at 3 pieces the percentage wins (180), the hint is sent, and the
  4th piece makes two free (200).
- **An ERP discount never leaves the offer**: as before. With both, the higher one is the line's; the ERP's then stays in the offer.
- **A "buy A, get B" on such a line** is compared too (topic 2, step 5): the two never on one line.
- **Two lines at one price**: in a cart with a discount per item, the free or reduced pieces of any offer go to the one with the
  lowest percentage first, then by the item, never by the place in the cart (`rank`): B and C at 100, C with 50 %, one piece free:
  always B's, 50 to pay. A cart without such a discount: the first line of the cart, as before.
- The same function prices a line by itself and in the cart pass. The wider levels are read for such a line only (once per cart);
  nothing more for any other. Tests: `ItemDiscountPricingTest` (1,000
  drawn carts among them), `ItemDiscountFreeOfferTest` (the cases above, and drawn carts whose expected total comes from
  `FreeOfferOracle`, a calculator in integers that does not use the engine: every way the lines may leave), and
  `ItemDiscountCrossTest` (the two kinds of offers in one cart, 1,000 drawn carts in 4 orders each).

**"Buy A, get B" against a discount per item** (3.12.0, ZEN). B at a percentage or an amount, and B has a discount of its own
(`item_discount`): the back end decides, in the cart pass and in the line's own price (`giveCross`). Compared in money on
B's line, VAT included, to the millime: the offer on the pieces it gives, or the item's percentage on every paid piece. The larger
wins, a tie keeps the item's; one discount per piece (below). A bought once, B at 100 with 20 %:

| B | Offer | B's line pays |
|---|---|---|
| 1 | 50 % / 10 % / 20 % / 30 off | 50 / 80 / 80 (the item's) / 70 |
| 3 | one piece at 50 % / the three at 50 % | 80 + 80 + 50 = 210 / 150 |
| 3, B at 5 % | one piece at 50 % | 95 + 95 + 50 = 240 |
| 1 / 2 | one B free | 0 / 80: the free piece is free, the paid one keeps its 20 % |

- **The answer**: `lineResults` holds B's price. The offer wins: `source` `PROMOTION`, `discountAmount` (the whole line's, VAT included),
  its promotion, no percentage. The item's wins: as any discount per item. The same for every B since step 5 of topic 2 ("The best price
  between promotions").

  ```json
  {"lineResults":[{"itemId":1,"source":"BASE_PRICE","acrossLines":false},
    {"itemId":2,"unitPrice":84.0336,"source":"PROMOTION","discountAmount":50.0,"discountPercentage":null,"promotionId":12,
     "promotionCode":"A-B50","promotionName":"Un A, un B à -50 %","promotionType":"QUANTITY_PROMOTION","acrossLines":true}],
   "crossProductAdjustments":[{"promotionId":12,"benefitType":"PERCENTAGE_DISCOUNT","getItemId":2,"getItemName":"B","inCart":true}]}
  ```
- The item's percentage wins: the line is not held by the offer: a member's or a convention's price may reach it.
- B is any variant of an ERP item number: the piece a variant leaves for its own percentage goes to the next one, cheapest first.
- Two offers on B, B's own promotion, the members' and the convention's prices: step 5 of topic 2, below.
- An ERP discount is compared the same way (since topic 2, below; it kept the line before). The ticket promotion: after, on the total.
- The price call reads the "buy A, get B" promotions for an item with a discount of its own only. Tests: `ItemDiscountCrossTest`
  (2,000 drawn carts, the 3.11.0 till's rules replayed).

ALL_ITEMS (next release after 1.11.0) is the storewide fallback. Example: "family Desserts 5%" +
"all items 10%" gives desserts 5% and every other item 10%. To give desserts 10% too, raise or
deactivate the family promotion. If the family promotion is filtered out (wrong day, code not
entered, quantity not met), desserts fall through to the 10%. Minimum quantity is checked on the pieces of every
cart line of the target since step 2 of the promotions for variants (rule 6a), as for every scope. As the buy side of a cross-product promotion, ALL_ITEMS matches every
cart line except the benefit item's own line. The TAX_STAMP line is added server-side at a fixed
price and never goes through promotion pricing.

### The best price between promotions (3.12.0, ZEN, topic 2)

Built one step after the other; what is below is built.

**The ticket promotion** (step 1; `bestCartPromotion`). One per ticket: the highest `priority`, then the lowest amount to pay (in
money on this total, to the millime), then the smallest id. Before, any percentage won over any amount. Between the public one, the
members' and the convention's: as before, in money.

| Ticket | Promotions, same priority | Before | Now |
|---|---|---|---|
| 200 | 10 %, 30 off | 180 | 170 |
| 400 | 10 %, 30 off | 360 | 360 |

**The fiscal stamp is never in it**: neither in the percentage nor in the minimum amount. Goods 100, stamp 1, 10 %: 91.000 to pay
(90.900 before). Goods 99.500 and stamp 1 do not reach a minimum of 100. The stamp off: nothing changes.

- The engine's total is always the goods. Every till sends its total with the stamp in, so `POST /price-calculate/cart` takes it out
  (`PriceCalculateController`, the only place) and answers `finalTotal` with it. The split bill and `MemberSaleCheck` give their goods.
  A till of before is right without a change.
- The amount comes from memory (`TaxStampRule.amount`), no query at the POS: read the first time, again when an administrator saves one
  of the two settings, the switch at each `GET /config`. Changed by hand in the database: restart the store.
- Tests: `TicketPromotionChoiceTest`, `TaxStampRuleTest`, `MemberSaleCheckTest`.

**The order never changes the total** (step 2; `rank`, `cheapestFirst`): neither the order of the lines nor the one the database
gives the promotions in.

- **A free piece, or a discounted one of a "buy A, get B"**, goes to the cheapest piece **VAT included** (to the millime), then to
  the smallest item id, then to the line with the smallest quantity. Before: the price without VAT, then the cart's order.
- **An item with a discount of its own in the cart** (`item_discount`): at one price, the lowest percentage comes before the item id,
  as since 3.12.0's first step: two B at 100, one with 50 %, one piece free: the one without a percentage is free, the customer pays 50, not 100.
- **Between two promotions** nothing else tells apart, of any kind: the smallest id, the oldest.
- The hint "one more piece is free" is on one line, the same whatever the order of the cart; it changes no price.

| Cart | Before | Now |
|---|---|---|
| "1+1", 107 (VAT 7 %) and 119 (VAT 19 %), the same price before VAT | 107 or 119 | 119 |
| Item 4 x 1 and item 6 x 3 at 40, "2+2" on both, "buy 2 of 6, 4 at -55 %" | 58 or 80 | 80 |

Test: `PromotionFixedOrderTest` (2,000 drawn carts, lines and promotions shuffled).

**Between a percentage, an amount and a "Remise supplémentaire"** (step 3; `tiedWith`, `chooseTied`). At the same level and priority,
the one that takes the most money off what the line pays: its paid pieces, VAT included, the extra of the day in it, to the
millime; equal, the smallest id. Before, any percentage won over any amount, and the extra was not looked at.

| Item at 100, same level and priority | Pieces on one line | Before | Now |
|---|---|---|---|
| 10 %, 30 off | 1 | 90 | 70 |
| 10 %, 30 off | 2 | 180 | 170 |
| 10 %, 30 off | 4 | 360 | 360 |
| 40 % then 50 %, 50 % | 1 | 50 | 30 |

- The level and the priority are first, as before: a promotion of 5 % on the item wins over 30 off on its family.
- The choice is made where the line is priced (`ownPrice`), so the price asked at the scan is the cart pass's, for the public, the
  members' and the convention's promotions alike. The till asks again at each quantity. No query more.
- An amount is still one for the line: on two lines of 2 pieces, "30 off" is taken on each.
- An ERP discount, or the item's own, is then compared with the promotion chosen, as before: item at 100, ERP 15 %, the two
  promotions above: 70 (85 before, 10 % having been chosen, then lost). Without a tie, nothing changes.
- One case waits for the cart pass (0.4 s after the scan): the line also gets a free piece of a "buy A, get B". The scan does not
  read those promotions for a tie (it would be one query more), so it counts the pieces as all paid: 3 pieces, 1 free, 20 % or
  50 off: 20 % at the scan, 50 off in the cart, the lowest amount.

Test: `PromotionTieTest` (2,000 drawn carts against a rule written apart, the scan and the cart).

**"Buy N, get M free" against the others** (step 4; `settle`, `everyWay`). At the same level and priority, what the whole cart pays
decides, line by line: a line leaves the offer for its item's own discount, or for an equal percentage, amount or other free offer,
when the cart then pays less. Never for a wider level or a lower priority. Before, an equal percentage or amount always won.

| Cart | Promotions | Before | Now |
|---|---|---|---|
| 3 at 100 | "2+1" and 10 %, same level and priority | 270 | 200 |
| 3 at 100 | 10 % on the item, "2+1" on its famille | 270 | 270 |
| 5 at 100, own 5 % | "4+1" on the item, 30 % on the famille | 350 | 400 |
| 100 + 100 + 20 | "1+1" and 30 % on the famille | 154 | 114: the 20 alone takes 30 % |

- A piece paid in an offer is its condition: full price, no other discount. So the offer counts only the lines it takes, no longer one
  that takes another promotion of the same level. The minimum quantity of a percentage or an amount still counts every piece of its target.
- An offer that gives no free piece yet does not apply: the wider promotion is tried. The hint is sent only when the piece would be free.
- Equal totals: the most lines on their item's own discount, then the smallest promotion id.
- **A line at an ERP price or discount follows the same rules** (since the review of 2026-12-24; before, an equal percentage came
  first and the line never left an offer). Only its ERP discount is apart: once a percentage or an amount is chosen, the better of
  the two; an offer always wins over it, the line never leaves one for its ERP discount alone. All at an ERP price of 100, 2 X and
  1 Y, "2+1" on both, 10 % on Y: 200 (290 before). 4 at 150 and 4 at 40, "3+2" and "2+2" on both: 420, whichever is older (680 or 600).
- Every way the lines may leave is tried, within the limit of "How many ways a cart tries", below.
- No query more. Test: `PromotionTieTest`, `ItemDiscountFreeOfferTest`, the time `PromotionCartSpeedTest`.

**"Buy A, get B" against B's other prices** (step 5; `giveCross`, `linePrices`). The back end decides, no longer the till. B at 100:

| Cart | Before | Now |
|---|---|---|
| 1 A, 1 B at 25 % by its own promotion, the offer -50 % | 75 | 50 |
| 1 A, 1 B, the member's price 40, the offer -50 % | 50 | 40 |
| 0, 1, 2, 3 A and 3 B, "2+1" on B, the offer -50 % for each A | 200, 150, 100, 100 | 200, 200, 200, 150 |
| 1 A, 2 B at their own 20 %, one B free | 80 | 80 |
| 1 A, 3 B, a member at -20 %, one B free | 200 | 160 |
| 1 A, 3 B at their own 20 %, one B at -50 % | 240 | 210 |
| 1 A, 2 B, one offer "one free", another -50 % on one | 100 or 150, by the id | 100 |
| 1 A, B on two lines of 1 | 100 with -50 %, 0 with one free | 150, 100 |

- **One discount per piece**, the rule of the linked offers (since 2026-12-26; before, an offer at a percentage or an amount was the
  line's only discount, and a line with a free piece was at the public price). The pieces the offer gives are free or at its
  discount; the other ones keep the best price they have, public, the member's or the convention's: 3 B at their own 20 %, one
  entitled to -50 %, pay 80 + 80 + 50 = 210, on one line or on three. An amount taken once for the line stays whole on the other
  pieces (15 off once: 200 - 15 + 50 = 235). The list of the amounts that moved: `docs/deploy-note.md`.
- **One offer per item B**, whatever its target (the item or its ERP number): the highest priority, then the lowest amount to pay,
  then the smallest id. Several B linked by an offer on their ERP number: every choice up to 1,024 (250 on 60 lines) for the final price; above, one B
  after the other, then two together, until none pays less.
- **An offer at a discount** is taken when its pieces take strictly more off than the best of the line's other prices on all of them:
  public (own discount, promotion), member, convention. Else they go to the next line of B, the cheapest piece first; **the pieces
  no line took** then go, in the same order, to a line that pays less with them (the 210 above: 50 against 60, then 50 + 40).
  Equal: the item's own discount, then the promotion, then the offer.
- So with several variants of an ERP number the pieces may go to a dearer line, as always: 3 at 100 with 20 % and one at 110, one
  piece at -50 %: 240 + 55 = 295. (A linked offer gives the cheapest piece: 320. Not followed here: that cart would pay more than before.)
- **A free piece** (saved under the offer, 3.12.0) goes to the cheapest piece of B.
- **Never with a "buy N, get M free" on one line**: the cart pays the lower of the two, line by line (step 4's comparison, on the public
  prices). The limit: B split on two lines may pay less than on one, each line having its own offer.
- **An ERP price or discount** is compared with an offer at a discount as the item's own discount (since 2026-12-24): the lowest amount, B at
  100 with the ERP's 20 % and the offer -50 %: 50 (80 before). A "buy N, get M free" still wins over an ERP discount.
- The pieces of a line that takes an offer are not counted for the minimum quantity of a member's or a convention's promotion on the
  other lines, as before; for its own other pieces the whole line counts. A line that takes the pieces no other took is still counted.
- **The price at the scan** of a line with a free piece does not read the member's nor the convention's promotions (it would be queries
  more): the public price, then the cart pass sets the line. The promotions of an article (the popup) say the cart's price.
- **A convention's price beside an offer at a discount**: the line is saved under the offer, a public promotion. The cart says
  `conventionId`, and `conventionAmount` with or without a limit; the till sends that amount back, as it does for every line, and
  the save keeps the line under the convention (`ConventionSaleCheck`): counted by its limit and its reports.
- **A convention's monthly amount** counts B at what it pays now: its free pieces are no longer in it.

The answer: `lineResults` holds each line's one winner. An offer at a discount: `discountAmount` (the whole line's, VAT included), its
promotion, no percentage, what the other pieces take off at their own price in it, with `memberPrice` or `conventionId` when it is one of
those. A free piece: `freeQuantity`, `freePromotionId`, `freePromotionName` (the offer), `freeQuantityAvailable` 0;
`promotionId` is the line's own promotion, else the offer. `crossProductAdjustments` stays for the messages only
(`freeQuantityAvailable`; an offer at a discount whose B is not in the cart, `inCart` false). A page of before cannot save a ticket any
more (`docs/deploy-note.md`).

The price at the scan reads these offers for an item with a discount of its own, a member or a convention, as before: no query more.
For another item the price comes 0.4 s later, with the cart pass. The explanation of a line ("The promotions of an item") reads them in a
cart, one query, so it always says the cart's price. Test: `PromotionCrossBestPriceTest`, `ItemDiscountCrossTest`.

**The till and the payment page** (steps 7 and 8). Both apply `lineResults` to every line of every ticket, a card or a member or not,
and add nothing: B's price, its promotion's name and its badge are the ones of the offer applied. `crossProductAdjustments` gives the POS
screen its two messages only. The payment page accepts the code of a "buy A, get B". "Paiement" waits for the cart's last
calculation; when it fails, the screen stays and says it, and pressed again it asks again: the payment page never opens on a price that
was not calculated. "Retour aux tables" waits the same way. On the payment page, "Valider", Enter, the hold and the split wait for the
last calculation; a failed one blocks the payment, with "Recalculer".

**The payment page calculates the ticket when it opens**, whatever the way to it ("Retour" then "Paiement" at once, the customer list, the
browser's back button): one cart calculation more for each payment, nothing leaves before its answer. A total it changes is said ("Total
recalculé"); an unchanged ticket keeps the POS screen's amounts to the last digit. The check of a promo code waits 30 seconds at most, then
"Recalculer" checks it again. Test: `tools/pos-to-sale-check.mjs` (front).

**A discount typed by hand goes with a new quantity or another customer**, also when the new price is not answered; said each time.

**The receipt** leaves out a line of quantity 0: the sale has one beside the free line when every piece of a line is free.

**A line with a discount typed by hand** (part 4; `CartItemDTO.manualDiscount`, `CartLine.manual`). The till says it for each line of the
cart, on every price question (`priceLine`, `libs/free-pieces.js`: source `MANUAL` and a discount above 0).
- It keeps its discount: no promotion, no free piece, no "buy A, get B" on it. The piece goes to another line that may receive it.
- It is not in a "buy N, get M free": the pieces paid there are at full price. "2+1" on 3 lines of 1 at 50, 60 and 100, the one at 50 with
  10 % typed: 205 to pay and no free piece.
- It counts as A in a "buy A, get B", and for the minimum quantity of a percentage or an amount, which counts every piece of its target.
- Its answer in `lineResults` is its price before promotions; the till does not apply it (the typed discount stays).
- Typing a discount on a line may make another line lose its free piece: the count has one line less, the total may go up.
- Left out (a till of before): the calculation of before.
- **It opens no right.** The field is read by the calculation only. At the sale `TillRightsGuard` reads the line's own discount and source,
  whatever was said here: without the right, 403. The check of a member's prices and of a split table (`MemberSaleCheck`,
  `SplitTicketDiscount`) take the line as typed by the same rule (`LineDiscounts.typed`), so they find the till's total.
- Test: `PromotionManualLineTest`, `PromotionRandomCartsTest.typedDiscounts` (1,500 drawn carts), `TillRightsGuardTest`, `MemberSaleCheckTest`.

**How many ways a cart tries** (`settle`, `Search`). There is no fixed number of ways any more (200 before): the limit is the work,
`WORK` = 60,000 lines priced per cart, so it follows the size of the cart: 12,000 ways for 5 lines, 1,000 for 60.
- **Lines that share nothing are worked out apart** (`Cart.groups`): two lines are together only when one promotion counts the pieces
  of both or one "buy A, get B" may give to both. 60 lines in 12 offers are 12 small carts: their ways add up, they do not multiply.
- **"Buy A, get B" is in the limit** (since the review of 2026-12-24): a choice between its offers counts for the lines it prices. Once the
  cart is settled, the last choice and the one with the member's and the convention's prices have a quarter of `WORK` each, never more
  than 1,024 and 64 choices: a cart prices at most about twice `WORK`.
- **In a group, the cheapest way first**: from it, each line that may leave its offer leaves it, and so on, the same way never tried twice.
  When none is left, it is the lowest total there is.
- **A group too large for its work** starts from the cheapest way seen and from a few others (every line out, every line in one
  offer), then changes one offer, one line, then two lines at a time while the cart pays less. This total is not proven the lowest. The
  hints are then not sent: no hint is better than a false one.
- **Whole groups of pieces** (`wholeGroups`, since the review of 2026-12-24): a "2+2" gives two more pieces only once four more are in it,
  which moves several lines at once. For each number of pieces in the offer, the lines from the cheapest, each in it or out: the lowest
  amount is worked out directly, then that way is priced as any other. One "N+M" and items with their own discount, 23 lines, "2+2":
  2,316 (2,450 before). The review's 2,600 carts of 3 to 24 lines: all at the lowest total, 89 were above; 300 carts of 13 to 30 lines
  too (`PromotionLargeCartsTest`).
- **Measured** (5 lines, 5 to 7 equal promotions, 750 carts): 24 paid 4 to 200 TND too much with 200 ways, none now. 12 to 40 lines
  with 4 to 12 equal promotions, 400 carts: none pays more than with 200 ways, 268 pay less.

**Checked on drawn carts** (step 6). Test: `PromotionRandomCartsTest`.
- **Small carts** (2 to 4 items, 1 to 4 promotions of every kind) against `CartCalculator`, written apart from the engine: every line tries
  everything the rules allow with every choice of the others. 25,000 drawn, no difference.
- **Larger carts** (4 to 10 lines, a member, ERP discounts, two VAT rates, quantities not whole): the order of the lines and of the
  promotions changes no total; no piece has two discounts; a "buy N, get M free" and a "buy A, get B" are never both on a line; the
  explanation says the cart's price.
- **Many equal promotions** (all of ZEN's are at priority 0): 750 carts of 5 lines with 5 to 7 promotions of one level and priority on the
  same items, and 60 carts of 6 to 8 lines: the calculator's total every time.
- **Queries**: none more for an offer that the cart does not use, at the cart pass as at the scan.
- **Time**: under 300 ms in the worst case (`PromotionCartSpeedTest`): 60 lines and 12 offers, 60 lines that all share the same equal
  promotions, and 20, 8 and 5 such lines; 30 lines with three "N+M", three "buy A, get B", a member and a card. Under 1 s the worst drawn
  carts: 40 and 60 lines, 12 equal offers, a member and a card. Measured on 2026-12-24, the longest of 25 carts of each shape of the review,
  before and after its points: 30 lines or fewer 256 and 105 ms, 40 lines 338 and 59 ms, 60 lines 531 and 76 ms.
- **No log line per price** (they were at DEBUG): one calculation tries thousands of prices.

### The engine's files (3.12.0, topic 3)

The engine was one class of 3,669 lines. Since 2026-12-25 it is nine files of `store/.../store/service`, **no rule changed**: every
method was moved as it was. `PromotionCalculationService` stays the Spring bean and the only class the rest of the store calls.

| File | What it holds |
|---|---|
| `PromotionCalculationService` | The calls of the till (a line's price, the cart pass, a promo code, the explanation); the cart and its lines (`Cart`, `CartLine`); the three runs (public, member, convention) and their merge (`linePrices`, `otherRuns`, `best`, `merged`); a convention's limit (`applyLimit`); the ticket promotion (`cartPromotion`). |
| `PromotionReads` | What a request reads, each thing once (`Reads`): the promotions of a level for an item (`readLevel`), the filters of the day, the hour, the codes and the run (`eligible`), an item's price before any promotion (`pricing`), the customer. |
| `PromotionLevels` | The cascade level by level, the pieces counted across the lines (`resolve`, `take`, `LevelPlan`, `LevelWay`). |
| `PromotionFreeOffers` | "Buy N, get M free" settled on the cart's money (`settle`, `Search`), the hints kept true (`keepTrueHints`). |
| `PromotionCrossOffers` | "Buy A, get B": the offers a cart buys, the one each item has, its pieces on each line (`crossOffers`, `giveCross`, `chooseOffers`). |
| `PromotionLinePrice` | One line's price from what was found for it (`ItemPromotions`): the promotion against the ERP's discount or the item's own, the remise supplémentaire, the free pieces (`price`, `ownPrice`, `chooseTied`). |
| `PromotionExplanation` | "The promotions of this item" (`explainItemPromotions`, the reasons). |
| `PromoCodeCheck` | A promo code checked (`validatePromoCode`). |
| `PromotionRules` | The rules that read nothing, static: what a promotion takes off a line, the free pieces and who gets them, the order between two promotions, a line's discount in money. |

- **A part reaches the others through the class** (its field `engine`): the calculation goes from one to the other and back (the
  lowest amount asks the cascade, which asks the reads), so the parts are not layers. What Spring gives (repositories, services) is
  declared in `PromotionCalculationService` only: the tests set them there.
- **Seven one-line methods** of the class pass a call on: `explainItemPromotions` and `validatePromoCode` (its public calls), and
  `paidTtc`, `lineDiscount`, `freePieces`, `freeAvailable`, `passesQuantityFilter`, kept under the class's name for their callers
  (`MemberSaleCheck`, `ConventionResolver`, `SplitTicketDiscount`, `PriceCalculateController`, the tests). The rules are in
  `PromotionRules`.
- **A change that must move no amount** is proven with `PromotionDrawnAnswersRecorder` (store tests; it runs only when asked): it
  writes every answer of the engine for the two recorded data sets and 2,000 drawn worlds, with the count of each query, to a file.
  Run it before the change and after, compare the two files: the same bytes, or the change moved something.
  `mvn -pl store -am test -Dtest=PromotionDrawnAnswersRecorder -Dsurefire.failIfNoSpecifiedTests=false -Dengine.record=<file>`.
  It was the proof of this split: 187,891,704 bytes, the same before and after; the same file from two runs of the same code.
- What comes next on these files: `docs/roadmap/progressive-promotion.md`.

### The members' and a convention's promotions read once (3.12.0, topic 3, A1)

No rule changed, no amount moved. Before, a request with a loyalty member counted the active promotions for members (one query), and
with a card those reserved to its convention (one query); the two runs then read their promotions level by level, as the public
run does. Now these two queries return the promotions themselves (`PromotionRepository.findActiveForMembers`,
`findActiveReservedTo`: they are few), and the two runs take their promotions from these lists, matched to each item in memory
(`PromotionReads.Listed`, `reaches`).

- **The public run is untouched**: it reads each level by its query, as before. A cart without a member and without a card reads
  exactly what it read.
- **The match in memory mirrors the queries** of `PromotionRepository.findActiveBy...`, level by level (the row's query has no
  scope filter, the section's has one, a code among several targets needs the target's level to be the promotion's scope...). A
  change of a query changes `PromotionReads.reaches`: `PromotionListedLevelsTest` (store, over the real repository on H2)
  compares the two for every level and fails otherwise. Codes are compared as SQL Server compares them (in any case, the spaces at
  the end left out).
- **An item group's items are never loaded**: which groups hold an item is the query the public run already makes for that item,
  shared; it is asked only when a listed promotion is on a group.
- **One statement**: the list's query reads each promotion's targets and its own item, family, sub-family, catégorie and section
  with it (`WITH_ITS_TARGETS`), so matching reads nothing more (the same test counts the statements).
- **Never more queries, often fewer**: over the 2,000 drawn worlds of the recorder, every answer the same, no cart with more
  queries, 3,538 of 13,248 carts with fewer.

### The member's or the convention's price against a "buy N, get M free" (3.12.0, topic 3, A2)

**The rule.** Before, a line a public "buy N, get M free" took kept it, whatever the promotions for members or of the ticket's
convention gave. Goods for 324.600 (149.800 + 119.900 + 54.900) in a "2+1" paid 269.700, the cheapest piece free; the members'
30 % on everything gives 227.220. Now **a line leaves the free promotion for the member's or the convention's price when the
cart then pays less**, as it leaves it for its item's own discount (topic 2): the member pays 227.220
(`PromotionReviewCartsTest.theMemberPaysTheLowest`).

- **What is compared** is the cart's total, VAT included, to the millime: every way some lines leave the offer is priced, the
  offer counting the lines that stay (`PromotionFreeOffers.settle`, the search of topic 2). A tie keeps the public offer: at the
  same total, the fewest lines at the member's or the convention's price. With the members at 10 % the "2+1" stays (269.700
  against 292.140, and at 16.9 % too); at 17 % every line leaves it (269.418).
- **One discount per line, as before**: a line at the member's price has no free piece, and the offer no longer counts it. A piece
  a "buy A, get B" gives free stays free; a line that leaves an offer may take a "buy A, get B" at a discount, the member's price
  or the convention's, whichever makes the cart pay the least.
- **A line priced alone follows the same rule**: 3 pieces in a "2+1" against the members' 50 % pay 150, not 200.
- **An ERP discount as good as the member's price, or better, does not keep the line in the offer** (since 2026-12-26): 3 x 25 in a
  "1+1", the members' 40 % and the ERP's 40 % pay 45 (50 before: the member's price was forgotten beside the ERP discount). The
  member's or the convention's price decides, so the cart must pay less with it; the line then pays the lower of the two (the ERP at 50 %:
  37.500). The ERP discount alone never takes a line out of an "N+M" (50, as before).
- **A convention with a monthly limit**: when the lines it would take out of a free promotion count more than the card has left,
  it takes none out (the cap would lower its discount and the free piece would be lost): `overLimit`.
- **The hint "one more piece is free"** is checked with the member's and the convention's prices too: it is shown only when the
  piece, once scanned, is really free.
- **Nothing changes without a member and without a card**: the cart goes through the code of before (`Cart.others` is null). A
  member or a card whose promotions price no line of the cart: the same.
- **Never more than before.** A cart with too many ways for all to be tried (`Cart.complete` false) is also settled as before, the
  public promotions alone then each line's best price, with all of the work, and the lower of the two totals is the cart's. The
  search with the member's prices has a quarter of the work (`OTHERS_SHARE`).
- **The member's and the convention's runs are worked out once.** The search asks what the other lines pay there without the
  lines a free promotion keeps, for many sets of lines. Leaving lines out changes something for the others only when a
  promotion "from N pieces" then no longer reaches its quantity: each run notes these promotions with their lines and the pieces
  they have to spare (`Counted`), and a set of lines that passes none of them is answered from the runs with every line
  (`OtherRuns.sameWithout`); else the runs are worked out again, once per set, charged to the search's work.
  `PromotionOtherRunsTest`: on 400 drawn carts, what is answered that way is what the runs themselves find.
- **Queries.** A cart without a member and without a card: exactly the queries of before. With one: the queries of before when the
  lines stay or leave as a whole (8 lines of 8 families in a "2+1", the members' 15 % or 40 %: 19, the same test); a few more in
  43 of the 2,000 drawn worlds (858 of 4.43 million): the groups of an item a free promotion took, for a member's promotion on an
  item group, and the wider public levels of a line whose offer gives nothing once others left it.
- **Proven**: the independent calculator (`CartCalculator`, which now knows the two other prices) on 2,150 drawn carts with a
  member and a card, at the lowest total; 240 large carts never dearer with a member and a card than without
  (`PromotionRandomCartsTest.neverMoreWithAMember`); the recorder against A1: every answer without a member and a card the same,
  320 of 8,436 carts with one pay less, none more (`docs/roadmap/progressive-promotion-a2-amounts.md`, the list).
- **Time** (`PromotionCartSpeedTest`, fastest of ten, the two versions one after the other, twice): of the worst drawn carts (40
  and 60 lines, 12 offers of one priority, a member and a card) the slowest took 132 ms before and 101 ms now; the next ones 45
  to 67 ms before, 62 to 88 ms now (up to 26 ms more: the cart settled as before too); a usual cart of 30 lines 42 then 43 ms; a
  cart without a member the same; the new carts with a member 16 to 89 ms, under their limit of 150 ms.

### The progressive promotion (3.12.0, topic 3, B)

Back end and front built (`docs/roadmap/progressive-promotion.md`, B3).

**The rule.** A percentage per piece, by the piece's number: "2:10;3:30;4:40" is the 2nd piece at 10 %, the 3rd at 30 %, the 4th
at 40 %; the 1st piece has none. "Buy 2, the 3rd at -20 %" is "2:0;3:20".

- **Pieces are counted over all the lines of the target**, whole quantities only, as "buy N, get M free" counts them (the same
  levels, the same lines: `PromotionLevels`). With Q pieces counted, the piece number k has its step's percentage; past the last
  step, the promotion says: **a new cycle** (`NEW_CYCLE`: the piece `(k - 1) mod last + 1`, so the piece after the last one has
  none) or **the last percentage kept** (`KEEP_LAST`).
- **The cheapest pieces get the highest percentages**: the Q percentages highest first, against the pieces cheapest first (unit
  price VAT included, then the line's rank: never its place in the cart). `PromotionLevels.take`, `PromotionSteps.highestFirst`.
- **One amount per sale line**, VAT included: the sum over its pieces of `price x % / 100`, each piece rounded to the millime
  (`PromotionSteps.takesOff`). No percentage on the line. A line whose pieces all got 0 % carries the promotion and no amount.
- **It starts at the first piece with a percentage above 0** (`minimumQuantity`, set by the save): below it the promotion takes
  no line and the lines are free for the wider levels and the ERP discount.

| Pieces | % given, the highest to the cheapest | Total |
|---|---|---|
| 100 / 80 / 60 / 50 | 0 / 10 / 30 / 40 | 100 + 72 + 42 + 30 = **244** |
| 4 x 100 | 0 / 10 / 30 / 40 | 100 + 90 + 70 + 60 = **320** |
| 100 / 80 / 60 / 50 / 40, a new cycle | 0 / 0 / 10 / 30 / 40 | 100 + 80 + 54 + 35 + 24 = **293** |
| the same, the last % kept | 0 / 10 / 30 / 40 / 40 | 100 + 72 + 42 + 30 + 24 = **268** |

**In the engine it is a promotion "taken by pieces", as "buy N, get M free" is** (`PromotionRules.takenByPieces`): it goes
through the same passes and takes their guarantees with it.

- All the rules of topic 2 stay: one discount per piece, the most precise target, then the priority, then the lowest amount to
  pay, the ticket promotion last, the stamp out.
- **A line leaves it when the cart then pays less** (`PromotionFreeOffers.settle`, the search of topic 2), for: its item's own
  discount or **the ERP's discount** (Zein, 2026-12-25; a "buy N, get M free" still never leaves for the ERP's), a promotion of
  the same level and priority, a "buy A, get B", the member's or the convention's price (A2). Never for nothing; a tie keeps the
  progressive promotion. The lines that stay are counted again: 4 x 100 with one line at its own 30 % pay 70 + 100 + 90 + 70.
- Against a "buy N, get M free" of the same level and priority: the cart that pays the least.
- "Buy A, get B" never gives on a line a progressive promotion keeps. No remise supplémentaire. No hint "one more piece".
- **A line priced alone** (`POST /price-calculate` without the cart) is a cart of one line.
- **One item on several lines** is counted together as soon as the cart has two lines (Zein, 2026-12-25; "One item on several
  lines" above): 2 + 2 pieces at 100, steps 2:10, 3:30, 4:40, pay 320, as 3 + 1, 1 + 1 + 1 + 1 and one line of 4
  (`PromotionOneItemLinesTest`, `PromotionProgressiveEngineTest.oneItemAloneInTheCart`).

**Data.** `PromotionBenefitType.PROGRESSIVE_DISCOUNT` with `promotionType = QUANTITY_PROMOTION`; two columns of `promotion`
(`db/3.12.0/update.sql`, section `promotion-progressive`): `progressive_steps` varchar(255), the text "2:10;3:30;4:40", and
`progressive_after_last` varchar(20), `NEW_CYCLE` or `KEEP_LAST`. A text, not a table: the POS reads the steps with the promotion,
no query more. `core.utils.PromotionSteps` reads the text.

**At the save** (`PromotionStepsRule`, called by `PromotionService`; 400 `{error, code, params}`):

| Code | Params | When |
|---|---|---|
| `PROMOTION_STEPS` | `reason` = `EMPTY` | no step |
| | `FORMAT` | not "piece:percentage" separated by ";" |
| | `MISSING_STEP`, `piece` | a piece between the 2nd and the last one has no step (Zein: every piece is named, 0 allowed) |
| | `PERCENTAGE` | a percentage below 0, above 100 or with more than 2 decimals |
| | `NO_DISCOUNT` | every percentage is 0 |
| | `TOO_MANY`, `most` = 20 | the last piece is past the 20th |
| `PROMOTION_STEPS_KIND` | `kind` = `CART`, `CROSS_PRODUCT` or the type sent | on the whole ticket, with an article given, not a quantity promotion |
| `CONVENTION_PROMOTION_KIND`, `PROMOTION_MEMBERS_KIND`, `PROMOTION_EXTRA_KIND` | `kind` = `PROGRESSIVE_DISCOUNT` | reserved to a convention, to the members, with a remise supplémentaire: public offers only |

The save writes the steps in one form ("2:10;3:30"), `NEW_CYCLE` when nothing is said, the minimum quantity (the first piece with
a percentage above 0), and empties the percentage, the amount and the free quantity. Any other promotion keeps no step. The steps
and what follows them join the fields locked once the promotion is used in a sale. The admin event of a change names them
("Paliers").

**The stores** (`HoPromotionService`): the copy carries the two fields (`PromotionCopyDTO`). A store whose version is below 3.12.0
never receives a progressive promotion (`PROGRESSIVE_FROM_VERSION`): it has it as removed, and receives it by itself once its
version reaches 3.12.0 (`StoreService.recordContact`, `progressiveForStore`). It is needed: an older store cannot read the kind
and would keep what it held under that code. `GET /admin/headoffice/store-options` says it before the first save
(`promotionKindsIgnored` on each store). The promotion's view names the stores held back: `storesTooOld`
(`PromotionTargetsDTO`, as `storesWithoutExtra`).

**What the till receives and sends.**

- `POST /price-calculate` and each `lineResults` row of `POST /price-calculate/cart`: `discountAmount` (the line's amount, VAT
  included; absent when every piece got 0 %), no `discountPercentage`, `promotionId`, `promotionName`, `promotionCode`,
  `promotionType` = `QUANTITY_PROMOTION`, `source` = `PROMOTION`, and **`promotionSteps`**: `[{percentage, pieces}]`, the line's
  pieces by percentage, the highest first (for the screen only; absent on any other line: the answers of before are unchanged).
- The till computes nothing: it sends the line as it received it (`discountAmount`, `discountSource` = `PROMOTION`,
  `promotionId`), as a "buy A, get B" at a discount.
- `POST /price-calculate/explain`: the row of a progressive promotion carries `progressiveSteps` and `progressiveAfterLast`; its
  reasons are those of the other kinds (`MIN_QUANTITY_NOT_MET` below the first step), and a promotion beaten because the line is
  a progressive one's says `TAKEN_BY_PROGRESSIVE_PROMOTION` (new, beside `TAKEN_BY_FREE_PROMOTION`).
- `GET /promotion/...` and the promotions of an item (`PromotionOfItemDTO`): `progressiveSteps`, `progressiveAfterLast`.
- **The live example**, `POST /promotion/example`: the request takes `benefitType` = `PROGRESSIVE_DISCOUNT`, `progressiveSteps`,
  `progressiveAfterLast`; the answer is one row per number of pieces, from 1 to the last step and two more, at the example's
  price, each with **`piecePrices`** ("100 + 90 + 70 + 60"), its total and what is taken off.

**At the sale save** (`MemberSaleCheck`, Zein's answer 5): a ticket that carries a progressive promotion is priced again by the
engine, as one with a member's price is. A progressive line with a discount above the server's own by more than a millime is
refused: **409 `PROMOTION_SALE_PRICE_CHANGED`** (`promotionName`, `itemId`, `sent`, `allowed`), nothing written, no event: the
till prices the ticket again, the same message as for a changed discount. A smaller discount passes. A ticket without such a
promotion is not priced again. The check of the discounts per item (`TillRightsGuard.checkItemDiscounts`) leaves a progressive
line alone, as a line of a "buy N, get M free": its amount depends on the whole cart.

**Nothing built, because the line is stored as a fixed amount is** (one discount amount VAT included, no percentage, the
promotion, the source `PROMOTION`; no new column of `sales_line`):

- **A held ticket**: held as sent, checked as above when put on hold and when paid, priced again by the till at its recall.
- **The return of a piece**: today's way, the line's total divided by its quantity (Zein's answer 1): of 4 x 100 paid 320, a
  piece gives back 80; of the ticket paid 244, the 50 gives back 30 and the 100 gives back 100. The fair refund is a later topic,
  for this kind and "buy N, get M free" together. `BLOCK_RETURN_FOR_PROMOTION` refuses such a return where a store wants it.
- **A table's bill** is not paid in parts when a line has a progressive promotion: **409 `PROMOTION_SALE_SPLIT`**
  (`promotionName`), at the preview and at the payment; paid at once, it is saved as any ticket.
- **The receipt, the reports, the Journal, the Excel export, the tickets X and Z** read the line's discount amount.
- **The ERP export**: the percentage worked out from the line's total, as for a fixed amount (`TicketExportService.lineDiscountPercent`:
  4 x 100 paid 320 is sent at 20 %).

**Proven.**

- **Nothing moves without one**: the recorder (`PromotionDrawnAnswersRecorder`) against A2, the two recorded data sets and the
  2,000 drawn worlds (315,327 answers, none with a progressive promotion): the same file byte for byte, the count of each query
  included.
- **The four amounts by the real path**, from the cart to the saved ticket (`PromotionProgressiveSaleTest`: the real engine, the
  real sale save, a sale, a held ticket, its update and its payment); `PromotionProgressiveEngineTest`: every order of the lines,
  the millimes, the levels, each way a line leaves.
- **The lowest total**: the independent calculator (`CartCalculator`, which learned the kind) on 8,790 drawn carts with
  progressive promotions among the offers (ERP discounts, a member and a card, typed discounts): none wrong; 800 larger carts:
  one total whatever the order of the lines (`PromotionRandomCartsTest`).
- **Time** (`PromotionCartSpeedTest`, the fastest of ten, limit 150 ms): 12 progressive promotions on 60 lines 2 ms; with 12
  "N+M", 12 percentages and 12 amounts tied 42 ms; with "buy A, get B" and the items' own discounts too 50 ms; with a member's
  prices 62 ms; the worst built, three progressive promotions and three "N+M" on all the items, 75 to 120 ms from 4 to 60 lines
  (the search stops at its limit of work, `PromotionFreeOffers.WORK`, as before).
- **Queries**: none added. The steps come with the promotion; the sale save reads the promotions the ticket carries, as before.

### A fixed amount per piece (3.12.0, topic 4c)

A fixed amount (`benefitType = FIXED_DISCOUNT`) is taken **once for the line**, whatever its pieces, as before. With
`discountPerPiece = true` it is taken **on each paid piece of the line**: 3 x 20 with 5 off pay 45 per piece, 55 once for the
line. One piece pays 15 both ways.

- **The form** (3.14.0): a new amount is "Une fois par ligne", and so is a percentage changed into an amount; "Par pièce" is chosen on
  purpose. Until 3.13.1 "Par pièce" was chosen at the start where the new offers were shown. A saved promotion keeps its own value, opened and
  duplicated.
- **Data**: `promotion.discount_per_piece` (bit; null, every promotion of before: once for the line; `db/3.12.0/update.sql`,
  section `promotion-per-piece`). The save keeps it only on a fixed amount asked per piece (`PromotionPerPieceRule`): false, or
  another benefit, stores null. Refused with 400 `{error, code, params}`, code `PROMOTION_PER_PIECE_KIND`, `kind`: `CART` (a
  discount on the whole ticket has no pieces) or `CROSS_PRODUCT` (the amount of a "buy A, get B" is taken on each piece of B
  already). Locked once the promotion is used in a sale (`discountPerPiece` in the message, both ways). Allowed on a simple
  discount and "from N pieces", for everybody, the loyalty members or a convention, with a remise supplémentaire.
- **The amount of a line**: the amount x the line's paid pieces (the pieces a "buy A, get B" gives free are not paid; a quantity
  not whole in proportion: half a piece, 2.5), to the millime, and never more than the line pays (30 a piece on pieces at 20: the
  line pays 0). One function for every place that compares a fixed amount in money (`PromotionRules.amountOn`,
  `PromotionOffer.amountPerPiece` in core, shared with the form's example):
  - against an ERP discount, in money on the line, a tie keeps the ERP's: 3 x 20, 15 against 20 % (12): the promotion; against
    30 % (18): the ERP discount; once for the line, 5 against 12: the ERP discount, as before;
  - between equal promotions (`chooseTied`): 15 against 20 % (12): the amount; against 30 % (18): the percentage;
  - the remise supplémentaire: 15 then 20 % of the 45 left: 24;
  - the member's and the convention's price, the lowest of all, as for any fixed amount; "from N pieces" counted over the lines
    of the target, each line then its own pieces (2 x 40 + 1 x 20 from 3 pieces: 10 + 5 off).
- **The answer** stays one amount for the line, `discountAmount` (15, the remise supplémentaire in it), with
  `discountAmountPerPiece` (5) for the screen only; that key is absent from every other line. A row of "the promotions of an
  item" has `discountPerPiece: true`, absent otherwise.
- **Price call**: a line whose promotion is per piece reads the "buy A, get B" (one query), as a fixed amount against an ERP
  discount does since 3.11.0: its paid pieces. The cart pass reads nothing more.
- **Sale save**: a ticket that carries such a promotion is priced again (`MemberSaleCheck.pricedAgain`, with the progressive
  promotion): a line discount above the server's is refused with 409 `PROMOTION_SALE_PRICE_CHANGED` (`promotionName`, `itemId`,
  `sent`, `allowed`), nothing written; the till prices the ticket again. The same amount once for the line is not priced again,
  as before. The extra's part of the saved line counts the amount on the paid pieces (`PromotionExtra.partOf`). The return, a
  held ticket, the receipt, the reports and the ERP export see a line with one amount, as before.
- **Head office**: the copy to the stores carries `discountPerPiece` only when true. A store older than 3.12.0 would take the
  amount once for the line: it never receives such a promotion (its code goes as removed, `HoPromotionService.needs312`, with
  the progressive promotion), the promotion's stores view names it (`storesTooOld`), and it gets it by itself at the first
  heartbeat after its upgrade.
- **The form's example** (`POST /promotion/example`): `discountPerPiece` in the draft, read with a fixed amount on the items.
- **The journal**: "Remise par pièce : oui" in a promotion's event, only then.
- **Nothing moves without it**: the recorder (315,327 answers and their query counts) is byte for byte the one of before; a cart
  pass with an amount per piece reads what it reads with the amount once for the line.
- **Tests**: `PromotionPerPieceRuleTest` (core: the save, the lock, the copy, the row, the script), `PromotionExampleTest.perPiece`,
  `PromotionPerPieceEngineTest`, `FixedAmountAgainstErpTest.perPiece`, `PromotionRandomCartsTest.amountsPerPiece` (8,250 drawn
  carts at the total of `CartCalculator`, which takes the amount per piece its own way; 1,148 where one prices a line),
  `PromotionProgressiveSaleTest` (the save at its four moments), `PromotionCartSpeedTest.amountsPerPiece`,
  `HoPromotionServiceTest.amountPerPieceToTheStoresThatKnowIt`.

### Linked offers (3.12.0, topics 4a, 4b and 5)

**The switch of the new offers.** The progressive promotion, the linked offers (the three below) and the amount per piece are offered
everywhere since 3.14.0, on a store and on a headoffice; `promotion.new-offers.enabled=false` hides them on the installation that manages the
promotions. Absent or empty: on (off until 3.13.1), never a stop at the start (another value: off, one WARN). `GET /config` says it (`promotionNewOffers`).
Off:

- `POST /promotion`, `PUT /promotion/{id}` and `POST /admin/headoffice/promotions` refuse a promotion of one of these kinds, 400
  `PROMOTION_NEW_OFFERS_OFF` (`kind`: `PROGRESSIVE`, `LINKED` or `PER_PIECE`), before any other rule, used in a sale or not; and a stored
  one sent as another kind (a caller that does not know "per piece" would make its amount one for the whole line);
- the save that only stops one is accepted: the stored promotion sent back as it is with `active: false` (any other field changed or
  left out: refused). So is `DELETE`;
- every other promotion is saved as before.

It is read by that save and by `/config` only (`PromotionAPIGuardTest.newOffersSwitchReadBy`): the prices, the sale, the return and the
promotions a store receives from its headoffice never look at it, and `till:return-with-gift` is given to ADMIN and RESPONSIBLE all
the same.

Three offers on one base:

- **4a, "the ticket reaches an amount, one piece of B free or at a percentage"**, once per ticket;
- **4b, "for N pieces of A, one piece of B free or at a percentage"**, repeated: one piece of B for each N of A;
- **5, "A + B gives C free"**, once per ticket: one piece of A and one piece of B give one piece of C.

A, B and C are each a list of articles, and a list may hold articles, ERP item numbers, familles, sous-familles, sections,
catégories and divisions together. Today's "buy A, get B" (one article given, `getItem` / `getNavItemNo`) keeps its
own data and its own pass, but one price rule holds for both: one discount per piece.

- **Data**: a promotion of scope `LINKED` and type `LINKED_OFFER` (either one sent is enough: the save sets both). Its
  articles are its **parts**, table `promotion_part (promotion_id, part, target_level, code)`: `part` is `BUY` (the
  articles to buy), `GIFT` (the articles the gift is taken from) or `BUY_2` (offer 5 only: the second list to buy; **an offer
  with a `BUY_2` row is an "A + B gives C"**, A its `BUY` rows, B its `BUY_2` rows, C its `GIFT` rows), `level` one of `ITEM` (the item's code), `NAV_ITEM` (the ERP item number: every variant), `ITEM_FAMILY`,
  `ITEM_SUBFAMILY`, `SECTION`, `CATEGORY`, `DIVISION` (the code of each), one row per code. By codes only, never an id:
  the rows travel to the stores as they are, and a code a store does not hold yet matches nothing until it does. N is
  `minimumQuantity` (1 when empty). **An offer without any `BUY` nor `BUY_2` row, with a `minimumAmount` above 0, is an offer by
  the ticket's amount** (4a, `PromotionLinkedRule.byAmount`; its `minimumQuantity` is 1 whatever is sent). The gift is `benefitType = FREE_QUANTITY` (one piece, `freeQuantity` forced to 1) or
  `PERCENTAGE_DISCOUNT` with `discountPercentage` above 0, at most 100. `promotion.gift_label` (100 characters): what the
  cashier is told of the gift ("un article de la collection été"); empty: the promotion's name. Script: `db/3.12.0/update.sql`,
  section `promotion-linked`.
- **The save** (`PromotionLinkedRule`, 400 `{error, code, params}`): `PROMOTION_LINKED_PART` (`part`: `BUY` or `GIFT`,
  the part without a complete row; `BUY` is not asked with a `minimumAmount` above 0), `PROMOTION_LINKED_BENEFIT` (`benefitType`: not free nor a valid percentage; "A + B gives
  C": anything but free; its `minimumQuantity` is 1 whatever is sent),
  `PROMOTION_LINKED_NOT_ALLOWED` (`field`: `memberOnly`, `conventionId`, `clearanceCondition`,
  `extraDiscountPercentage`: a linked offer is for everybody, without a soldé condition nor a remise supplémentaire). Rows
  without a part, a level or a code are dropped, codes trimmed, each row once. No single target, no amount, and no minimum amount beside a
  `BUY` or a `BUY_2` row (one sent is not kept).
  Once used in a sale the parts are locked (`parts` in the message), as the other fields of a promotion; the label is not. Any
  other promotion keeps no part and no label. A group may be in A and in B: nothing is refused for that.
- **Read**: with the "buy A, get B", by the same query (`findActiveCrossProductPromotions` also returns scope `LINKED`): no
  query more for a cart, and none of the queries of a level returns a linked offer. Public only, with its promo code, its days
  and hours.
- **The pass** (`PromotionGifts`), once the cart is priced as before (every line at its best price, the "buy A, get B"
  given): an offer changes no choice made before it. The offers one after the other: the highest priority, then the oldest.
  - **What buys**: the whole pieces of every line whose item is in A, whatever those lines take (a promotion, a typed discount,
    the gift of another offer). A quantity not whole never buys and is never given.
  - **How many**: one piece of B for each N pieces of A, repeated. **A piece is never both bought and given** by one offer;
    a group may be both: a piece of A and B is given only when the pieces left still buy it. A and B the same group, N = 2, at
    -50 %: 60 + 40 + 30 pay 115 (the piece at 30 is the gift), 6 pieces at 60 pay 300 (4 bought, 2 at half price).
  - **Which piece**: the cheapest piece of B by what the customer pays for it without the offer (its line's amount after its own
    promotion or its typed discount, per piece); at one price, the line with a typed discount, then the lines' rank (the item, the
    quantity, the typed discount): never by the place in the cart. 60 + 40 of A, 80 + 50 of B at -50 %, N = 2: 205.
  - **Never on a line** that an "N+M" or a progressive promotion has, nor with a "buy A, get B", nor the gift of another
    offer: the gift goes to the cheapest piece of the other lines. A line below its "N+M" (it takes nothing) may receive it.
  - **A discount typed by hand** is not passed over: when the cheapest piece is on such a line there is no gift, the offer is
    used, and the answer says it (`typedDiscount`, with the article): the cashier takes the typed discount off. Otherwise 1 %
    typed on the cheap piece would make the dear one free. A typed line of A still buys. The typed discount counts in "the
    cheapest": 2 x 30 with 4 typed and 2 x 30, "3 of A, one A free": 116, no gift, in any order of the lines; 80 with 40 typed
    and 50: the piece at 40 is the cheapest, no gift. The till sends `manualDiscountAmount`; not sent, the line counts at its
    price before the discount.
  - **The line of a free gift**: one discount per piece. Its other pieces keep the best price they have, the member's and the
    convention's too, worked out on the pieces paid: 3 pieces at 100, a member at -20 %, one free: 160; 2 pieces at 100 with
    their own 20 %, one free: 80; the same on one line or on several (an amount once for the line is once for each line,
    as always). "Buy A, get B free" follows the same rule since 2026-12-26.
  - **The line of a gift at a percentage**: one discount per piece too. The given piece pays the offer's price, the others keep
    their own (their promotion, the ERP's discount, the item's own, the member's or the convention's price). 3 pieces at 100 with
    their own 20 %, one at -50 %: 80 + 80 + 50 = 210, on one line or on three; the same when the 20 % is a member's or a
    convention's price.
  - **An amount taken once for the line** stays whole on the other pieces, for a free gift and for one at a percentage: 3 pieces
    at 100 with 15 off once, one at -50 %: 200 - 15 + 50 = 235. It is not shared between the pieces: it was never a piece's
    price. A line whose only piece is the gift has the better of the two.
  - When a piece's own price is as low or lower, the line keeps it and **the offer is used all the same**
    (`keptOwnPrice`): the gift does not jump to another piece.
  - **One piece, one offer**: a piece an offer chose is not chosen by the next one; a line holds the gift of one offer.
  - **An accepted limit (Zein, 2026-12-26): the same article on one line or on two may pay another total when several offers apply at
    once.** A line enters or leaves a promotion whole, and holds the gift of one offer only. Not corrected; what a line pays is always
    a right price, and no cart pays more than without the linked offers.

    | The article | The offers | One line | Two lines |
    |---|---|---|---|
    | 5 at 50 | "3 of A, one A at -20 %" and "2 of A, one A at -20 %" | 240: one gift | 3 + 2: 230, one gift on each line |
    | 6 at 100 | "3+1" and "from 3 pieces, 20 %", one priority; "1 of A, one A free" | 240: the line at 20 %, 3 pieces free | 1 + 5: 400, the line of 5 is in the "3+1" and receives no gift, the piece alone is free |

    `PromotionLinkedEngineTest.oneLineOrTwoWithSeveralOffers`. Checked by `PromotionLinkedDrawnCartsTest.anyOrderAndNeverMore`: 7,200
    drawn carts, 5,895 with an article on several lines, typed discounts, a member and a card: **none pays more than without its linked
    offers**, and the order of the lines changes no total. That is before the ticket's promotion, which comes after: a gift lowers the
    total, and the ticket may then miss that promotion's minimum amount, as with any discount on a line.
  - **"A + B gives C free"**: one piece of A and one piece of B, **two different pieces** (one piece of an article that is in
    both lists buys nothing, two do), give **one** piece of C, free, **once per ticket** whatever the pieces. The gift follows
    the rules above: the cheapest piece of C that is neither of the two pieces that buy, never on a held line, lost to a typed
    discount on it. 100 (A) + 80 (B) + 30 (C) pay 180; with another piece of C at 10: 210; without B: 130. A polo at 40 (in A
    and in C) + trousers at 80 (B) pay 120: the polo buys, it is not the gift; with a belt at 30 (C): 120 still, the belt is
    the gift. `available` is 1 while A and B are there and no piece of C can be given: one to add would be free. The ticket's
    promotion comes after, on what is left: the first cart with 10 % on the ticket pays 162.
  - **"The ticket reaches an amount"** (4a): one piece of B, the cheapest, by the rules above. **The offers by amount come after
    every other linked offer** (between them the priority, then the oldest), so the amount is the one of the final lines.
    - **The amount** is the server's own sum of what the lines pay, without the piece given (its other pieces count), without the
      fiscal stamp, before the ticket's promotion or any discount on the whole ticket. A quantity not whole counts. For 200:
      120 + 90 + B 30 pay 210; 120 + 60 + B 30 pay 210 without gift (180); 175 + B 30 + B 20 pay 205; 199.999: no gift.
    - **A line with a typed discount** counts for what the customer pays: the till sends `manualDiscountAmount` with
      `manualDiscount` (what the discount takes off the line, VAT included, in TND: the `discountAmount` of the line it will
      save, a typed percentage in money too). Not sent: the line counts for 0, so a gift is never promised that the save
      would refuse. The save works it out from the ticket's own line.
    - **Several offers by amount**: one whose gift would take an earlier one below its own amount is not given (what is missing
      is said): on the final ticket each offer given has its amount.
    - A piece of B is there and the amount is short: `missingAmount` ("Encore 20,000 pour <offre>"). The amount is reached and
      no piece of B can be given: `available` is 1. Neither: nothing is said.
- **The cart's answer** (`POST /price-calculate/cart`):
  - a free gift: the line's `freeQuantity` and `freePromotionId` (the offer), as the free pieces of a "buy A, get B"; its
    own promotion stays on the paid pieces, with `memberPrice` or `conventionId` when it is one of those; `giftQuantity`;
  - a gift at a percentage: one `discountAmount` for the line, VAT included, under the offer (`promotionId`,
    `promotionType = LINKED_OFFER`, source `PROMOTION`): what the offer takes off the given pieces and what the other ones
    take off by their own price, in one sum (90 for 3 pieces at 100, 20 % and one at -50 %); `giftQuantity` and
    `giftPercentage`; `memberPrice` or `conventionId` when the other pieces have one of those prices. The line of a
    convention's price counts for the card's limit, in the cart and at the save, which keeps the convention on the line
    (`sales_line.convention_id`) although its promotion, the offer, is public;
  - `linkedOffers`, only when an offer has something to say: `{promotionId, promotionName, promotionCode, benefitType,
    discountPercentage, giftLabel, given, available, keptOwnPrice, keptOwnPriceItemId, keptOwnPriceItemName, typedDiscount,
    typedDiscountItemId, typedDiscountItemName, missingAmount}` (`missingAmount` only for an offer by amount that is short). `given`: pieces given; `available`: gifts bought and not taken (one more piece of B would be
    the gift); `keptOwnPrice`: pieces that kept their own price, `keptOwnPriceItemId` and `keptOwnPriceItemName` the article of the first
    line that did (absent when 0); `typedDiscount`: gifts lost to a typed discount. A cart
    without an offer has none of these keys: the answer of before.
  - A cart of one line that buys a gift (its item in A, N pieces at least) is priced as a cart, so its own pieces may be
    given and the piece to add is told; so is one that reaches the amount of an offer by amount, or whose item is in its B. Any other cart of one line: as before.
- **The price call of a line** (`POST /price-calculate`) says the gift only when it reads the "buy A, get B" already (a
  member, a card, an item's own discount...): it never reads more than before. The cart pass sets the line, as for "buy A,
  get B".
- **The promotions of an article** (the popup): an offer in force that names the article, to buy or as its gift, has its row
  (`scope = LINKED`, `giftLabel`): `APPLIED` on the line that holds its percentage (and so is the promotion of its other pieces), `CART` on the line of its free piece,
  `NOT_APPLIED` with `SMALLER_DISCOUNT` (the line kept its own price), `CROSS_PRODUCT_BENEFIT` (the gift is not on this
  line) , `CROSS_PRODUCT_BUY` (the article only buys) or `AMOUNT_NOT_REACHED` (an offer by amount that is short; the
  row's `minimumAmount` is its amount, `missingAmount` what the ticket still misses, as the cart says it; absent without a ticket). Not listed: an offer to come, or out of its hours. No query more:
  for a line priced alone the popup reads the offers in the query it already runs for the promotions to come
  (`PromotionsOfItem.linked`).
- **Sale save**: a ticket that carries a linked offer is priced again (`MemberSaleCheck`): a gift above the server's (a
  larger amount, another piece, pieces that no longer buy it) is refused with 409 `PROMOTION_SALE_PRICE_CHANGED`
  (`promotionName`, `itemId`, `sent`, `allowed`), nothing written. A table's bill with one is paid at once (409
  `PROMOTION_SALE_SPLIT`). The saved ticket: a free gift is a free line under the offer (as every free piece), a gift at a
  percentage a line with one amount under the offer.
- **The return** (`GiftReturnRule`): on a ticket that holds a gift, the return of any other line asks the till right
  `RETURN_WITH_GIFT` while a gift is not returned; the same for an exchange and for a ticket of another store. The gift of a
  ticket: a line whose promotion is a linked offer (the free line, or the line at the offer's percentage: the whole line).
  **A part of the line of a gift at a percentage** asks it too: 3 x 60 with one at -50 % pay 150, and 2 pieces given back may leave
  the customer the reduced one. The whole line does not.
  Returned: every piece of it, by the returns of before and this one together. The gift alone, or with every gift of the
  ticket, asks nothing more. `docs/modules/badge-permissions.md`, "A return without the gift".
- **Headoffice**: the copy to the stores carries `parts` (sorted) and `giftLabel` only for a linked offer. A store older
  than 3.12.0 does not know the scope: it never receives one (`HoPromotionService.needs312`, `storesTooOld`), and gets it
  by itself at the first heartbeat after its upgrade.
- **The journal**: "Articles à acheter", "Articles du cadeau", "Libellé du cadeau" in a promotion's event, each article with its
  level in words ("famille CEINT"). The type is a name, never a code: "Avantage sur d'autres articles" for the three offers, as the form's card (the
  amount of an offer by amount is its "Montant minimum"); a progressive promotion
  "Remise progressive par pièce", its steps "2e pièce 10 %, 3e pièce 30 %" (`PromotionKind`).
- **The promotions report**: `promotionKind` on each row (`LINKED`, `PROGRESSIVE`, null for any other): the screen shows its
  name in place of `promotionType`'s.
- **The lists**: a linked offer is found by the list's filter "by article" and by "the promotions of an item", from any article
  of any part; there its row says the parts that name the article (`linkedParts`: `BUY`, `BUY_2`, `GIFT`), as in the popup;
  `secondCondition: true` on the row of an offer "A + B gives C", whichever part names the article (absent on any other row).
- **The names of its articles** (an offer keeps codes only): `POST /item/names {itemCodes: [...], navItemNos: [...]}` answers
  `{items: [{id, code, name}], navItems: [{navItemNo, name}]}`, in a store and in a headoffice, inactive articles too. A code no
  article has is not in the answer; the codes come back as the articles have them, in no order (compare without the case). One
  query per list that has a value, one more for each 2,000 values (SQL Server's limit). It writes nothing: a logged user, no
  other right, as `GET /item/lookup`.
- **Not built**: no Excel import of the parts.
- **Tests**: `PromotionLinkedRuleTest` (core: the save, the lock, the copy, the script), `PromotionLinkedEngineTest` (the
  amounts above, each rule, the queries, the price call, the popup), `PromotionLinkedDrawnCartsTest` (6,000 drawn carts
  against a calculator written apart, piece by piece: the total, each line, what each offer says, any order of the lines; 7,200
  more with an article on several lines and typed discounts),
  `PromotionLinkedSaleTest` (the real save at its four moments), `ExchangeServiceTest.returnWithGift`,
  `PromotionLinkedPairEngineTest` (offer 5: the amounts above), `GiftReturnRuleTest`, `TillRightsEndToEndTest.returnWithGift`,
  `PromotionCartSpeedTest.linkedOffers` (25 offers of the two kinds with everything else, under 150 ms),
  `PromotionDownHandlerTest.linkedOffer`, `HoPromotionServiceTest.linkedOfferToTheStoresThatKnowIt`. The recorder: byte for
  byte the answers and the query counts of before.

### Key Design Decisions

- **Zero Preloading**: No Vuex preloading of promotions; all calculation is server-side per event (<5ms with DB indexes)
- **Single promotion per item**: Most specific scope wins (ITEM > ITEM_GROUP > SECTION > ITEM_SUBFAMILY > ITEM_FAMILY > CATEGORY > DIVISION > ALL_ITEMS), then highest priority, then the lowest amount to pay — never stacked at item level
- **ITEM-level + CART-level can coexist**: A line can have an ITEM-scope promotion AND the cart can have a CART-scope discount simultaneously
- **Priority is absolute within a scope**: Higher `priority` value always wins regardless of discount value — intentional business control. It never overrides scope specificity
- **ERP pricing vs promotion**: SalesPrice sets the base price the promotion applies to; a percentage/fixed promotion applies only if it beats the customer's SalesDiscount (a fixed amount in money on the line); FREE_QUANTITY always applies
- **Free lines are real DB rows**: `lineTotalIncludingVat=0` ensures return flow gives 0 TND refund without special-casing
- **discountSource tracks origin**: MANUAL (cashier entered), PROMOTION (promo engine), SALES_PRICE, SALES_DISCOUNT — stored on both header and each line for audit and reporting
- **`getItem` is LAZY, so an Item can reach JSON as a Hibernate proxy**: when a page of promotions holds a cross-product promotion whose benefit item is also the `item` (or a group item) of a later promotion, both fields share one proxy. `Item` ignores `hibernateLazyInitializer` / `handler` at class level, so the proxy serializes like a loaded Item. Before 1.12.0 the promotion list returned HTTP 500 in that case ("No serializer found for class ByteBuddyInterceptor"). Test: `core/src/test/java/com/digithink/zsretail/core/model/ItemJsonProxyTest.java`

### Promotions owned by the head office (step 3)

A store with `headoffice.url` and `ownership.promotions=HEAD_OFFICE` receives its promotions from the head office as copies down (task 3.1, `docs/modules/head-office.md`, "Copies down"): the job `COPIES_DOWN` pulls the promotions changed since its cursor. The calculation engine is not changed: it keeps reading the local `promotion` table. Without `headoffice.url`, or with `ownership.promotions` absent or `LOCAL`, nothing changes.

**Origin** (task 3.2): column `promotion.origin` (`VARCHAR(20)`, nullable; entity field `Promotion.origin`, enum `RecordOrigin`): `HEAD_OFFICE` for a promotion received from the head office, `LOCAL` or null for a promotion made at the store. Null means local, so existing rows need no update. Hibernate adds the column (`ddl-auto=update`); for `db/2.1.0/update.sql` (written once at the end of the plan):

```sql
IF COL_LENGTH('promotion', 'origin') IS NULL
    ALTER TABLE promotion ADD origin VARCHAR(20) NULL;
```

The origin is sent in the promotion JSON and never read from a request (`@JsonProperty(access = READ_ONLY)`): the client can never set it. Only the pull job writes `HEAD_OFFICE`; a write through the API keeps the origin the promotion has.

**Write guards** (`PromotionAPI`, task 3.2, with Zein's correction of 2026-10-03: no `promotions.allow-local` setting). The generic CRUD of `_BaseController` is covered: `create`, `update` and `deleteById` are overridden. Reads (`GET /promotion`, `/{id}`, `/paginated`, `/findByField`, `/{id}/usage-count`) are unchanged. `/paginated` takes `active` (true: active, a null flag counts as active; false: inactive; none: all, 2026-10-17): the list page's Active / Inactive / All filter, default All.

| Store | Request | Answer |
|---|---|---|
| Promotions owned by the head office (`ApplicationModeService.isPromotionsOwnedByHeadOffice()`) | `POST /promotion`, `PUT /promotion/{id}` (deactivating included), `DELETE /promotion/{id}`, for every promotion whatever its origin | 409 `Promotions are managed by the head office: on this store they can only be consulted.` (`PUT` on an unknown id: 404) |
| Promotions local | Every promotion of the table, whatever its origin (rule fix of step 3, Zein, 2026-10-03: the store owns them all) | As before: usage lock (409 with the locked fields), delete refused once used (409). The origin is kept: a promotion that came from the head office can be edited, deactivated and deleted, and still shows where it came from |

The page is read-only when `ownership.PROMOTIONS` from `GET /config` is `HEAD_OFFICE` (no new field); `origin` on each promotion is information for a badge only. The guard "origin `HEAD_OFFICE` is always read-only" of the first version of task 3.2 is removed.

**Received promotions** (task 3.3): the head office sends each promotion by codes (`PromotionCopyDTO`: item, family, sub-family, group item and benefit item codes, never an id); the store saves it by its code with `origin=HEAD_OFFICE` through `PromotionService.saveReceived` (same normalisation as `save`, no usage lock, audit user `HEAD_OFFICE`), its codes resolved to the store's own records. Removed or no longer addressed to the store: deleted when never used in a sale here, otherwise set inactive and kept. While promotions are owned by the head office, the store's local promotions are set inactive by the pull job (kept, origin `LOCAL`). Details and the store/head office tables: `docs/modules/head-office.md`, "Promotions owned by the head office".

**Head office** (task 3.3): `PromotionService` calls `PromotionHeadOfficeHooks` (head office only bean): every save and delete is recorded for the promotion's target stores, and `getUsageCount` adds the tickets and lines received from every store with the promotion code, so the edit lock and the delete refusal of a used promotion work for the whole network. Target stores: `/admin/headoffice/promotions/...`.

`PromotionService` changes for this, outside the engine: `normalise` (extracted from `save`, unchanged), `saveReceived`, `getLocalUsageCount`, `deleteById` (transactional, calls the hook on a head office). `PromotionRepository` gains `findByCodeIn` and `findActiveNotFrom`. `PromotionCalculationService`, `PricingService`, `SalesHeaderService` and `ReturnHeaderService` are unchanged.

**Missing targets** (task 3.5): a received promotion whose item, family, sub-family or benefit item is not in the store (or an ITEM_GROUP with none of its items) is not applied: `WAITING` with the reason in `hol_down_record`, and a promotion the store already had becomes inactive. It is retried at every cycle and applies by itself once the record exists. An ITEM_GROUP with some items missing is saved with the items the store has (the missing codes are shown as information). The list and the counts are on the store's Head office link page (`GET admin/holink/received/PROMOTIONS`, `received` in `GET admin/holink/status`).

**Pages** (step 3 frontend, `PromotionsManagement.vue`): on a head office, a Stores section in the form (all stores or a chosen list; a store that owns its promotions cannot be chosen) and a Stores column in the list; on a store whose promotions are owned by the head office, consult only (no create, edit, pause or delete, the form opens read-only, a banner); a "Head office" badge on a promotion whose origin is `HEAD_OFFICE`. A store without a head office sees the page as before. Details: `docs/modules/head-office.md`, "Step 3 pages (frontend)".

**Item groups saved with one item (fixed 2026-10-03, found at L2 of step 3)**: the promotions page sent each group item as `{id}` only. `Promotion.groupItems` is a `Set<Item>` and `Item` uses `@EqualsAndHashCode(callSuper = false)`, which leaves out the id (it is in `_BaseEntity`): items with only an id are all equal, so the set kept one item. Every ITEM_GROUP promotion created or edited from the page before the fix holds one item (two such promotions in `pos_db_prod`, ids from 1.10.0 on). The page now sends `{id, itemCode}` (frontend `PromotionsManagement.vue`). An existing group promotion is corrected by editing it and saving its items again.

**Back end hardened (3.1.0, 2026-10-22)**: the group no longer depends on what the caller sends nor on `Item` equality (made by id since, step 3 of the promotions for variants, see **Every variant of a NAV item**). `Promotion.groupItems` is read by `GroupItemsDeserializer` (`core.utils`): one entry per distinct id, an element `{ id, ... }` or a bare id, an element without an id refused (400). `PromotionService.save` (`loadGroupItems`, before `normalise`) loads those ids with `ItemRepository.findAllById` and refuses an unknown id ("Unknown item id(s) in the group: [..]"), so `POST /promotion`, `PUT /promotion/{id}` and the head office create (`PromotionWithTargetsDTO`) all give the same group for `{ id }`, `{ id, itemCode }` or full items. The store's copy from the head office is unchanged (group items by code, loaded by `PromotionDownHandler`). Test: `PromotionGroupItemsTest`.

### Dupliquer (3.6.0)

A "Dupliquer" button (copy icon) among each row's actions on the Promotions page, beside Modifier. It opens the
promotion form as a **new** promotion filled from the original: the title "Ajouter une Promotion", the "Créer" button,
the checks of a new one, no field locked (the "used in a sale" lock is the original's). Nothing is saved before
"Créer"; Cancel leaves nothing; the original is never written (its row is only read). Front only: the list's row holds
every field the form needs (no new call but the one of the proposed code, 3.13.1).

- **Copied**: every field of the form (the kind, the value, every target: item or "all variants", family, sub-family,
  category, section, the group's items and NAV item numbers, the benefit item; the quantities and amounts; the days and
  hours; the dates; the priority; the description; "requires a code"), and at a head office the original's stores
  (changeable before "Créer").
- **Not copied**: the id; the code (unique): since 3.13.1 the form proposes the original's with "-2", or "-3"... when it is taken
  (`copyCode`; the codes in use read once, `GET /promotion/paginated?search=`), the original cut so that the whole has 20 characters at
  most; it can be changed, its generate button as for a new promotion (before 3.13.1: empty); what records use in sales (counted from the sales, never a field of the form). The
  name is the original's + " (copie)" / " (copy)" / " (نسخة)", the original cut so that the whole fits the column's 255.
  The copy starts **inactive**. "Remise supplémentaire" (3.11.0): its days are the original's; the form says it was not copied.
- **"Réservée à"**: kept only when the field is shown and the original's convention is among the choices
  (`GET /promotion/convention-choices`: in force or to come). A suspended or expired convention: the copy is "Tout le
  monde", one line says why. Module off: the field is hidden and the copy is for everybody, said in the same way (the
  server never stores a convention on a new promotion while the module is off; the copy starts inactive, so it gives
  nothing until someone activates it).
- **Where**: wherever promotions are written (a store, a head office); not on a store whose promotions are its head
  office's (read only: no button). The rights and the event log are those of a creation (`PROMOTION_SAVED`).
- **How**: the edit and the duplicate load the form through one function (`libs/promotion-form.js` `promotionFormOf`;
  `duplicateFormOf` changes only `DUPLICATE_RESET`: id, code, name, active, and the reservation as above).
  `tools/promotions-check.mjs` fails when the form's load misses a field of the form, or when the duplicate drops or
  changes another field.

### Réservée à (3.6.0, conventions step 2)

A promotion may be reserved to one convention (`docs/modules/conventions.md`, `docs/roadmap/conventions.md`): only the
members of that convention get it. Without a convention (null) it is for everybody, as before. Built so far: part B1,
the column, the save rules, the form's choices and the head office guards; part F1, the field of the Promotions page,
its badge and filter, the convention page's Promotions tab (`docs/modules/conventions.md`, "The front (step 2, part
F1)"; the list's `?convention=` below); part B2, the engine ("The engine: two runs" below); part B3, the sale check (a
ticket keeps a reserved price or ticket discount only with a valid card of its convention at the save:
`docs/modules/conventions.md`, "The sale check"). The till sends no card yet (step 3).

**The engine: two runs** (B2, `PromotionCalculationService`, `ConventionResolver`; store). A ticket without a card gets
exactly the answers of before (`PromotionEngineGoldenTest`: 71 answers recorded before the change, compared as JSON).

- **The card** (`conventionCardNumber` on `POST /price-calculate` and `POST /price-calculate/cart`, trimmed and
  upper-cased): `ConventionResolver.resolveCard` turns it into a convention or a refusal; the engine depends only on
  that (a convention picked with a member's number, for the `NO_CARD` conventions, is C7: not built in 3.6.0,
  `NO_CARD` switched off). Module off (`convention.enabled`): the card is ignored, no query, the answer of before. Module on: one
  query (the card and its convention, on `uk_convention_card_number`), no cache. Refusals (never an error, never a
  failed price call; the ticket priced with run 1 only, `conventionRefusal` in the answer): `CARD_UNKNOWN`,
  `CARD_BLOCKED`, `CONVENTION_SUSPENDED`, `CONVENTION_NOT_STARTED` (its `startDate`), `CONVENTION_EXPIRED` (its
  `endDate`); "in force" is the rule of the Conventions list (`Convention.stateOn`, the server's date).
- **Run 1**, for every ticket: the promotions with no convention, exactly as before (the pool beside the code filter in
  `findBestItemPromotion`, `resolveCart`, `eligible`, the CART choice). A reserved promotion never reaches a
  ticket without a valid card. The cross-product pass ("buy A, get B") is public only.
- **Run 2**, only with a resolved convention that has an active reserved promotion today
  (`PromotionRepository.findActiveReservedTo`, on `ix_promotion_convention`; none: no run 2; before 3.12.0 a count): the
  promotions of that convention only, never a free-piece or a cross-product one. Each keeps all its conditions: active, dates,
  days, hours, quantity, its promo code (the card AND the code). 3.12.0: run 2 takes its promotions from that one list
  ("The members' and a convention's promotions read once"): no other query, but the groups of an item when one of them is on
  an item group.
- **Lines kept on run 1** (3.12.0, topic 3, A2: a line a free promotion takes leaves it for run 2's price when the cart then
  pays less, see "The member's or the convention's price against a buy N, get M free"; the rest of this point is for the lines
  that stay) whatever run 2 says, and left out of run 2's cart (their pieces not counted in a reserved
  "from N pieces"): a line a public free promotion takes (the group line given 0 free included), a line a public
  cross-product benefit reaches (free pieces or entitled units given to it). One line, one discount: the till applies
  a cross-product discount only to a line without its own discount, and keeps the larger free count, never the sum.
- **The merge, per line**, in money on the line (`LineDiscounts.money`, the formula of the sale save and of the till: a
  percentage of the line's gross including VAT, else the fixed amount for the line at most the gross): run 2's
  reserved promotion wins only when strictly bigger, to the millime; a tie keeps the public price. Inside each run
  nothing changes (a promotion against the ERP sales discount as before; the clearance price is the starting price of
  both). Run 1's free hint (`freeQuantityAvailable`, `freePromotionId`) is kept on a run-2 answer. `acrossLines`
  compares the merged answers.
- **The ticket discount** (CART): the best public one against the best reserved one, in money on the cart total; a tie
  keeps the public one.
- **The answers** (every new field only when set: a call without a card answers the JSON of before, byte for byte):
  per line `conventionId`, `conventionCode` when the line's price comes from run 2; at the top `convention`
  `{cardNumber, id, code, name}` when resolved, else `conventionRefusal` `{code, cardNumber, conventionCode,
  conventionName, startDate | endDate}`; on the cart answer `conventionId`, `conventionCode` when the reserved ticket
  discount wins. A cart pass's `lineResults` carry only the per-line fields.
- **Promo codes**: `GET /price-calculate/promo-code/{code}?conventionCardNumber=`. A reserved promotion's code is valid
  only with a card of its convention (the answer of before plus `conventionId`, `conventionCode`); otherwise `{valid:
  false, reason: RESERVED_TO_CONVENTION, conventionId, conventionCode}`, the shape of every refusal of before. A public
  code: as before.

Tests: `PromotionEngineGoldenTest`, `PromotionConventionRunsTest` (each refusal, each run alone, public bigger, reserved
bigger, a tie, a percentage against a fixed amount, the ERP discount and the clearance price, the ticket discount both
ways, the free group and its 0-free line, a cross-product benefit, the kept lines not counted, two families, two
conventions, a reserved code, days and hours, the card's case and spaces, the module off, no active reserved promotion,
the golden set with reserved promotions in the data and with a refused card, a 20-line cart).

**Column**: `promotion.convention_id` (`bigint`, nullable; entity `Promotion.conventionId`, a plain `Long`, no
relation), its index `ix_promotion_convention` and its foreign key `fk_promotion_convention` to `convention`
(`db/3.6.0/update.sql`, on a store and on a head office; `PromotionConventionColumnTest` keeps the column in Hibernate's
form). The promotion's JSON also carries `conventionCode` (read only, never a column: `@Transient`, filled by
`PromotionConventionRule.label` on `GET /promotion/paginated` and on the answers of `POST` / `PUT`). It is not a
`@Formula`: many tests build Hibernate over `core.model` without the convention tables.

**Save rules** (`PromotionConventionRule.apply`, called by `PromotionService.save`, so by `POST /promotion`,
`PUT /promotion/{id}` and the head office's create with its stores). A refusal answers 400 `{error, code, params}` (the
front's `serverErrors.<code>`):

| Case | Answer |
|---|---|
| The convention does not exist | `CONVENTION_PROMOTION_UNKNOWN` (`id`) |
| A "buy N, get M free" promotion (`benefitType` `FREE_QUANTITY`) | `CONVENTION_PROMOTION_KIND` (`kind` `FREE_QUANTITY`) |
| A "buy A, get B" promotion (a benefit item `getItem` or a benefit ERP item number `getNavItemNo`) | `CONVENTION_PROMOTION_KIND` (`kind` `CROSS_PRODUCT`) |
| A head office | Accepted with the same rules since 3.6.0 step 6, part D4 (before it: `CONVENTION_PROMOTION_HEAD_OFFICE`, no longer answered). The promotion goes down with its convention's code: "Promotions reserved to a convention at a head office (D4)" below |
| A suspended, upcoming or expired convention | Accepted, nothing special stored (the engine and the sale check judge on the day of the sale) |
| `convention.enabled` off | The value sent is ignored and the stored one kept (a new promotion: none). A full `PUT` from a form without the field never clears a reservation |
| The promotion used in a sale (the usage lock) | `conventionId` is a locked field: 409 with `[conventionId]` among the violations, as the other locked fields. With the module off, the stored value passes |

**The list by reservation** (F1, read only): `GET /promotion/paginated?convention=public` (for everybody), `reserved`
(to any convention), `members` (for loyalty members, 3.10.0) or a convention's id (its promotions: the convention page's
tab), with `search` and `active` as before. While the module is off, `public` and `members` still filter (3.10.0: a store
with loyalty and no conventions) and anything else is ignored; while it is on, another value answers 400
`CONVENTION_PROMOTION_FILTER` (`value`).

**Choices of the form**: `GET /promotion/convention-choices?promotionId=` (the promotion API's rights: a logged user;
404 while `convention.enabled` is off): the conventions that may be chosen, in force today or to come (status ACTIVE,
not ended), by code, plus the promotion's own convention whatever its state, so that the form shows it. Each with `id`,
`code`, `name`, `organisation`, `recognition` and `state` (`ACTIVE`, `SUSPENDED`, `EXPIRED`, `UPCOMING`: the state of
today, as the Conventions list).

**Delete of a convention**: refused while promotions are reserved to it (`CONVENTION_HAS_PROMOTIONS`, `code`,
`promotions`: the count), after the cards' refusal (`CONVENTION_HAS_CARDS`).

**Head office**: besides the save's refusal, `HoPromotionService.load` skips a reserved promotion (a row written by
hand): it never goes down, its code goes to the stores as removed, so a store owned by its head office never holds a
reserved promotion, nor that promotion for everybody. `PromotionCopyDTO` has no convention, and `PromotionDownHandler`
builds each received promotion field by field: a `conventionId` in a copy is ignored.

**Event log**: `PROMOTION_SAVED` and `PROMOTION_DELETED` get the line "Réservée à: <code>" only for a reserved promotion (`AdminEvents.describe`);
a change of the convention shows as that line's before → after, a reservation taken off too (`AdminEvents.changes`
lists a detail of before that the after no longer has: "Réservée à : MIN-SANTE → —").

Tests: `PromotionReservedTest` (core, the real rule over `ConventionTestBed` and the real `PromotionService` and
`PromotionAPI`: each refusal, the module off, the lock, the delete refused, the choices, the codes, the event line),
`PromotionConventionColumnTest`, `HoPromotionServiceTest` (`reservedNeverDown`, `reservedRefusedAtHeadOffice`),
`PromotionDownHandlerTest.neverReserved`.
(These two head office tests and `neverReserved` were replaced by step 6's, below.)

#### For loyalty members (3.10.0, steps B2 to B5, F2, F3)

A promotion is for everybody, for a convention, or for the loyalty members: never two. B2 stores the choice and keeps
it out of the public promotions; B3 is the engine's member run; B4 the server's check of the member prices at each save;
B5 the copy to the stores; F2 the till, which sends its member and prices again; F3 the promotion's form and list, and the
warning of the loyalty programme page.

**Columns** (`db/3.10.0/update.sql`, section `promotion-members`, a store and a head office): `promotion.member_only`
(`bit`; null: everybody, every promotion of before) and `promotion.member_level_keys` (`varchar(1000)`: the fixed keys of
the loyalty levels, `docs/modules/loyalty.md`, "The level's fixed key", comma-separated as `day_of_week`; null: every
member).

**In a request** (`PromotionMemberRule`, called by `PromotionService.save` after the convention's rule): `memberOnly` absent
or null keeps the stored value, `false` is everybody, `true` is members; `memberLevelKeys` absent or null keeps the stored
keys, an empty text is every member. A page that does not know the fields never makes a member promotion one for everybody.
Refusals, 400 `{error, code, params}`:

| Case | Code |
|---|---|
| For members and reserved to a convention | `PROMOTION_MEMBERS_AND_CONVENTION` |
| "Buy N, get M free" or "buy A, get B", as for a convention | `PROMOTION_MEMBERS_KIND` (`kind`: `FREE_QUANTITY`, `CROSS_PRODUCT`) |
| Level keys without `memberOnly` | `PROMOTION_LEVELS_WITHOUT_MEMBERS` |
| A level key while no loyalty programme is active (every member: accepted) | `PROMOTION_LEVELS_NO_PROGRAM` |
| A key that is none of the current programme's levels | `PROMOTION_LEVEL_UNKNOWN` |

Only the keys the stored promotion does not hold are checked, so a level deleted since never blocks another change; a copy
("Dupliquer") is a new promotion, all its keys are checked. The programme's levels are read whether its levels are switched
on or not.

- **Lock**: `memberOnly` and `memberLevelKeys` are locked fields once the promotion is used in a sale, as `conventionId`.
- **Engine**: `PromotionCalculationService.PUBLIC` leaves the member promotions out (item price, cart, "buy A, get B").
- **List**: `?convention=public` leaves them out too, `?convention=members` gives them alone (F3).
- **Head office**: "The copy to the stores (B5)", below.
- **Event log**: the line "Réservée à: membres fidélité" or "membres fidélité (Gold, Silver)", only for a member promotion.

**The member run (B3)**, `PromotionCalculationService` with `MemberPromotions`:

- **The call**: `loyaltyMemberId` on `POST /price-calculate` and `POST /price-calculate/cart`,
  `GET /price-calculate/promo-code/{code}?loyaltyMemberId=`. Only the id: the server reads the member and its level, nothing
  the till says of a level is read. Without it: no query. With it: one query, the active promotions for members (3.12.0: the
  promotions themselves, which the member run then uses; before, a count); none, the
  member is not even read. A split table asks with its ticket's member.
- **The member counts** when the loyalty is on (`LOYALTY_ENABLED`) and it is active; else the ticket is priced as without one.
- **The promotion matches** every such member when it names no level (also without a programme or with its levels off);
  else only a member whose level's key is one of them. The level deleted, the levels off or no programme: nobody, never
  everybody. The member's level (`LoyaltyLevels.keyHeld`) is the one it holds, by name; a member without a level, or whose
  level's name is no longer in the list (renamed or deleted since), counts at the level of its balance, what the next
  movement of its points or the night run gives it.
- **The run** is built as the convention's: over the lines no public free promotion takes and no public "buy A, get B"
  reaches, counted across the cart's lines, the days, hours, codes and priorities as everybody's. Never a free-piece nor a
  "buy A, get B" promotion.
- **The merge**, per line in money and to the millime: the public answer; the member's when strictly better; the
  convention's when strictly better than both. So one discount per line, and on an equal price public, then member, then
  convention. The ticket discount the same way.
- **A convention's limit**: reached, the line and the ticket get the better of public and member; less left than the
  convention gives, the share starts from that better one (D1 and T1 of the limits, below).
- **The answer** names its promotion as any other (`promotionId`, name, `source: PROMOTION`): tickets, reports, returns and
  "no points on promoted items" read it as before. F2: `memberPrice: true` on a line, or on the cart pass for the ticket
  discount, when that promotion is for members; absent from every other answer, so those are the ones of before.
- **The promo code** of a promotion for members: valid with a member it is for; `RESERVED_TO_MEMBERS` without an active
  member; `RESERVED_TO_MEMBER_LEVELS` when the member's level is none of the promotion's. The reasons of before first.
- **Identical to before** without a member or without an active promotion for members: the answers recorded before
  (`promotion-engine-golden.json`, and `promotion-engine-convention-golden.json` for a ticket with a card, recorded before
  B3 at each state of the card's limits) compared as JSON in `PromotionMemberRunsTest`.

**The check at the save (B4)**, `MemberSaleCheck`, called by `SalesHeaderService` at the sale (an exchange's new ticket
too), the ticket put on hold, the held ticket saved again and its payment. Before the till rights, the convention's check
and any write.

The save trusts the till's prices: no rule compares a discount with the server's (a public promotion must only exist and be
active). B4 adds one for the member prices alone: **a ticket none of whose promotions is for members is saved as before**.

- **The member** is the one this save puts on the ticket (`loyaltyMemberId` of the request, as 3.9.1; an exchange's is the
  original ticket's). It is read again here, never a level sent by the till.
- **Not qualified**: one of the ticket's member promotions (a line's or the ticket discount's) is not for that member, or the
  ticket has no member: refused, even when the public price is as good (the line would name a promotion the ticket may not
  have).
- **Priced again**: else the whole ticket goes through the cart pass, with its customer, card, member, its promo codes,
  and its goods (the lines as charged; 3.12.0: without the fiscal stamp). Refused when a
  member discount is larger than the server's own by more than one millime (the till's rounding). Equal or smaller: saved.
  The unit prices, the public discounts and the totals stay the till's, as before.
- **The promo codes** (3.12.0): the till sends every code typed with the ticket (`appliedCodes`), those that won nothing
  included: a code may change the public price of a line, and so the member price of another one ("CODE20", 20 % on X, typed;
  "2+1" and members 30 % on the famille; 3 X at 100 and 1 Y at 50: 245). Sent with the sale, the hold, the held ticket saved again or
  paid, the exchange's sale, and with `split-preview` and `split-and-pay`, whose ticket discount counts them now (a part of a
  table with a "10 % with a code" pays its 90 %; after the part, the rest keeps the codes: `pending-tickets.md`, "Its promo codes").
  The price engine checks each code itself (it exists, its dates, its rules): a false one changes nothing. No code sent (a till of
  before): those of the promotions the ticket carries, as before.
- So an offer for members that ends at 18:00, priced at 17:59 and paid at 18:01, is refused and priced again; a public one
  is still accepted. A member promotion switched off meanwhile asks for new prices, not for a badge.

| Refusal (409 `{error, code, params}`, `MemberSaleRefusal`, nothing written) | Code |
|---|---|
| The member no longer qualifies | `MEMBER_SALE_NOT_QUALIFIED` (`reason`: `NO_MEMBER`, `LOYALTY_OFF`, `MEMBER_GONE`, `MEMBER_INACTIVE`, `LEVEL`; `promotionName`, `memberName`) |
| The price has changed | `MEMBER_SALE_PRICE_CHANGED` (`promotionName`, `itemId` for a line, `sent`, `allowed`) |
| A table bill in parts | `MEMBER_SALE_SPLIT` (`promotionName`) |

- **Never a blocked ticket**: the same ticket without the member price is saved. The till prices it again after the refusal
  ("At the till (F2)", below); a held ticket taken back is priced again by the till at today's promotions, with its member, as it is today.
- **A table bill in parts** (`splitAndPay` and the window's `split-preview`): refused when a line of the table, its ticket
  discount, or the ticket discount the table or what stays after the part would get, is for members. The rest of a table is
  priced again when it is paid, with the member as it is then: deactivated in between, the parts would exceed the bill. The
  cashier pays the whole table, or takes the member off, saves the table again and splits it.
- **Event** `MEMBER_PRICE_REMOVED` (`docs/modules/event-log.md`), only when the member no longer qualifies: a held ticket,
  when it is saved or paid without the price it held; a new sale, at the refusal. A price changed, or a ticket without a
  member: the server log (WARN).
- **Returns** are unchanged (what was paid is given back). **Offline**: the store's own promotions, members and levels.
- **Known points**: a member promotion deleted (not switched off) while it is on a ticket is unknown to the check and falls
  under the till rights, as any promotion that no longer exists. Less left than a convention's limit: the capped price names
  the convention's promotion, so the member's part of it (D1) is not checked here; the limit's own check applies.

**At the till (F2)**, front `src/libs/member-prices.js` (the rules), `ItemSelection.vue`, `Payment.vue`,
`TableSelection.vue`, `SplitBillModal.vue`. A ticket without a member, nor a member price, makes the calls of before.

- **Every price call carries the ticket's member** (`loyaltyMemberId`, left out without one): a line's price, the cart pass
  of both screens, the promo code, the free pieces of a held ticket and of a table, the list of the held tickets (each with
  its own member), the split window.
- **A member added, changed or taken off** (searched, scanned, just enrolled, "Retirer"): one cart pass prices every line
  again, a manual discount kept. The same when the head office's answer moves the member's level, on both screens; on the
  payment page a total that changes is said.
- **The payment page applies the cart pass's lines**, for every ticket since 3.12.0 (before, with a member or a card). The
  HT and the VAT follow every new total of this page, with or without a member (`discounts.md`).
- **The mark "Prix membre"** on the cart line and on the ticket's offer ("Promo" row), from `memberPrice`; a line taken back
  from a held ticket has it from its promotion (`memberOnly`). Not on the printed ticket: a convention price has no mark
  there either (only the promotion's name, as for any promotion).
- **A held ticket or a table taken back** is priced with its own member. Fewer member prices after the cart pass than it was
  held with (`memberPricesHeld` of the pos store: the level lost, the offer ended) is said once
  (`pos.loyalty.memberPriceLost`); its member gone, one message says both. `pending-sales` and `table-tickets` answer
  `memberOffer: true` when the ticket discount it was held with is for members.
- **A refusal** (`MEMBER_SALE_NOT_QUALIFIED`, `MEMBER_SALE_PRICE_CHANGED`): not qualified, the member is read again, taken
  off with its points conversion when it is gone or inactive, kept when only its level no longer qualifies (an exchange
  always keeps the original ticket's). Every line is priced again, the cart and the payments typed stay, one message gives
  the new total. At a payment or an exchange the cashier confirms by paying again; a hold or a table's save is sent once
  more by itself. Refused a second time, or no new price to be had: the server's sentence, and the page stays.
- **A promo code that no longer applies** (3.10.0, `src/libs/promo-code-check.js`): after a cart pass, each code its answer
  does not use is asked again (`GET /price-calculate/promo-code/{code}`). Refused for the member or the level, switched off,
  ended or deleted: its chip is taken off, one message says it, one event a code is written (`PROMO_CODE_DROPPED`, `event-log.md`). A convention's refusals (card, limits) and no answer keep
  the chip. On both screens, for every ticket since 3.12.0.
- **"Paiement"** prices the ticket a last time before the payment page: a member price it takes off or changes is said with
  the new total, in the words of a refused payment (`sayMemberPricesMoved`).
- **A table paid in parts**: the window shows the server's sentence (`MEMBER_SALE_SPLIT`). Once the member, or the member
  prices, the table was saved with are gone (`memberTableSaved`), the till saves the table again before the window opens and
  takes its new line ids.
- Check: `tools/member-prices-check.mjs` (the rules, and the two screens' own methods run on a made-up server).

**The form, the list and the programme page (F3)**, front `src/libs/promotion-members.js` (the rules),
`PromotionsManagement.vue`, `LoyaltyProgramManagement.vue`, `loyalty/LevelPromotionsWarning.vue`:

- **"Réservée à"**: one choice, "Tout le monde", "Une convention" (where the module is on), "Les membres fidélité".
  Members are offered where loyalty is on; at a head office, where a loyalty programme exists (its own `LOYALTY_ENABLED`
  is about tills), with a line saying which stores receive the promotion. A store without loyalty has the form, the
  filter and the words of before, and its page never reads the programmes.
- **The levels**: those of the current programme (`GET /loyalty/programs`, `current`), ticked by name, saved by key. One
  sentence always says for whom the promotion is: every member (none ticked), the levels ticked, or nobody. No active
  programme, or its levels off: every member only, with the reason. The programmes not read: said, the levels kept.
- **A level that no longer exists** ("niveau supprimé", with its name when a programme of before has it): kept and shown on
  an edit, so that it can be unticked; the last one unticked is said as a warning (the promotion becomes one for every
  member). A new promotion, a copy included, is not created until it is unticked. Used in a sale, the levels are locked:
  the form says to duplicate the promotion, correct the copy and deactivate the old one.
- **Free pieces and "buy A, get B"**: the choice is off, with the reason, as a convention's. **Locked or from the head
  office**: the choice and the levels are shown, disabled.
- **The list**: the badge "Membres fidélité" with the levels (or "Tous les membres"), in red when it applies to nobody;
  the filter "Réservée à" has the form's choices. "Activer" on an inactive row, as "Désactiver" on an active one: the
  form's save with the state alone changed (an ended promotion made active stays ended by its dates: a warning says it).
- **The programme page warns, never blocks**, before a save that removes a level, switches the levels off or ends the
  programme by its dates, before a new programme, "Désactiver" and "Supprimer" of the current one. A wide window lists the
  promotions that name these levels (ended ones left out), and for whom each stays: its other levels, or nobody. It also
  carries the question the page asked before (the reclassification, the deactivation, the deletion); with no promotion
  touched the page asks exactly that question, as before. The promotions not read: said, the choice stays the user's. At a
  head office the list is the head office's own promotions: one a store created itself is not in it, and the window says so.
- Check: `tools/member-promotions-check.mjs` (the rules, and the pages' own code and templates run on made-up data).

Tests: `PromotionConventionFilterTest.membersWithoutConventions` (core) for F3;
`MemberSaleCheckTest`, `ExchangeServiceTest.memberPrice` (store) for B4;
`PromotionMemberRunsTest`, `PromotionEngineConventionGoldenTest` (store), `LoyaltyLevelsTest.keyHeld`,
`PromotionConventionFilterTest.findActiveForMembers` (core) for B3;
`PromotionMembersTest`, `PromotionConventionColumnTest.memberColumns`, `PromotionConventionFilterTest.membersNotPublic`
(core), `PromotionMembersFilterTest` (store), `HoPromotionServiceTest` (head office: B5).

**The copy to the stores (B5)**:

- **The copy** (`PromotionCopyDTO`) carries `memberOnly` (true) and `memberLevelKeys` (as stored; absent: every member). A
  public or reserved promotion's copy has neither: the JSON of before.
- **Which stores** (`HoPromotionService.receivesMembers`): the store's last heartbeat says all three: version 3.10.0 or later
  (`ho_store.app_version`), its loyalty is the head office's (`owner_loyalty` = `HEAD_OFFICE`) and it is switched on
  (`loyalty_enabled`, new). Anything unknown: no. A store that does not qualify gets the code as removed (deleted when never
  used there, else inactive), so it never holds it as a promotion for everybody.
- **When that changes** (`StoreService.recordContact`, `HoPromotionService.membersForStore`): the heartbeat that makes a store
  qualify (upgraded, its loyalty now the head office's, switched on) records the member promotions addressed to it again for
  it: its next pull brings them, nobody saves them. The heartbeat that ends it (its own programme, loyalty off, an older
  version) does the same, and they arrive as removed.
- **The store** (`PromotionDownHandler`) stores the two fields as they come; the level keys are not checked: one its programme
  does not hold yet matches nobody. It only consults them, as every promotion the head office owns (`PromotionAPI`, 409).
- **The Stores page** says, in a store's details, when it is too old for them (its promotions and loyalty the head office's).

Tests: `HoPromotionServiceTest` (`membersToTheStoresThatUseThem`, `membersFollowTheHeartbeat`), `StoreServiceTest`
and `HeadOfficeClientTest` (`loyaltyEnabledReported`), `PromotionDownHandlerTest.forMembers`,
`PromotionAPIGuardTest.memberPromotionOwnedByHeadOffice`.

#### Promotions reserved to a convention at a head office (3.6.0, conventions step 6, part D4)

- **The head office saves them** with the store's rules (`PromotionConventionRule`; `CONVENTION_PROMOTION_HEAD_OFFICE`
  is no longer answered), through `POST /promotion`, `PUT /promotion/{id}` and the create with its stores
  (`POST /admin/headoffice/promotions`). The store choice stays on the promotion, as before.
- **The copy** (`PromotionCopyDTO`) carries `conventionCode`, the convention's code, never an id; absent from the JSON
  for a public promotion, whose copy is the JSON of before. `PromotionCopyDTO.of` refuses a reserved promotion whose
  code is not filled: it would travel as public.
- **Older stores** (decision 5 of step 6): the head office answers a reserved promotion as removed to a store whose
  `ho_store.app_version` (the version its heartbeat reports, `StoreService.recordContact`) is older than 3.6.0, unknown
  (no heartbeat yet) or unreadable (`HoPromotionService.receivesReserved`): an older store would ignore the code and
  give the benefit to everybody. When a heartbeat's version reaches 3.6.0, the store's reserved promotions are
  recorded again for it (`HoPromotionService.reservedForStore`), so its next pull brings them.
- **The store** (`PromotionDownHandler`) links the promotion by code to the head office's convention it holds (origin
  `HEAD_OFFICE`; a local convention of that code is not it). Not there yet: `WAITING` `not in this store: convention
  <code>`, retried every cycle; a promotion the store already has becomes inactive meanwhile, so it is never saved nor
  kept as public. The domain `CONVENTIONS` is pulled before `PROMOTIONS`, so in practice the convention arrives first.
- **A convention removed while a promotion uses it**: the head office refuses to delete a convention with promotions
  (`CONVENTION_HAS_PROMOTIONS`); a suspended one keeps its promotions, which give nothing while it is not in force. At
  the store, a convention removed while a received promotion uses it is suspended, never deleted (D2: a promotion
  counts as a use; `fk_promotion_convention` refuses the delete anyway). The promotion keeps its convention: it never
  becomes public. Only the head office making it public (its copy without a code) does.
- **A store whose module is off** receives the reserved promotion and its convention; the engine gives it to nobody
  (`PromotionConventionRunsTest.receivedReservedModuleOff`).

Tests: `HoPromotionServiceTest` (`reservedGoesDownWithItsCode`, `reservedAcceptedAtHeadOffice`,
`neverACopyWithoutItsCode`, `versions`, `reservedRecordedAgainForAStoreUpgraded`), `StoreServiceTest`
(`versionReachingReservedPromotions`), `PromotionDownHandlerTest` (`reservedLinkedByCode`,
`reservedWaitsForItsConvention`, `localConventionNotLinked`, `withoutTheConventionsWaits`, `madePublicAtTheHeadOffice`),
`PromotionReservedTest.headOffice`, `PromotionConventionRunsTest.receivedReservedModuleOff`.
