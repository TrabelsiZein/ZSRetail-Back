# Table Management

**Status**: ✅ Complete (coffee-shop mode)

**Config gate** (3.2.0): the installation's properties `pos.table-management.enabled` (absent or anything but `true`:
off) and `pos.table-management.table-count` (absent, not a number or not positive: 10), read by `AppConfigAPI` into the
same `/config` fields (`tableManagementEnabled`, `tableManagementTableCount`). The store type file
(`application-store.properties`) states the defaults; an installation file needs no line: no line, table management off.
Before 3.2.0 they were the General setup rows `TABLE_MANAGEMENT_ENABLED` and `TABLE_MANAGEMENT_TABLE_COUNT`, shown to
every customer (a head office too) though no current customer uses table management: `db/3.2.0/update.sql` (step 10)
and `PaymentMethodsUpgrade.TABLE_MANAGEMENT_SETTINGS` at each start delete them (the script prints a warning when the
row was on: that installation needs the two lines). When disabled, ALL table management UI and flows are hidden — zero
regression for regular POS use.

### Overview

- Cashier opens a **Table Grid** page (instead of going straight to ItemSelection) showing all tables as colored cards.
- Each table = one **PENDING SalesHeader** with `tableNumber` set.
- So table management keeps the pending tickets on, whatever the switch "Tickets en attente" (3.9.1, `pending-tickets.md`).
- Regular pending tickets (`tableNumber IS NULL`) remain completely separate — no cross-contamination.
- Supported features: open table, add/update items, pay full bill, transfer table, split bill by item.

### Database

**Migration `025_add_table_management.sql`** (SQL Server T-SQL):
- `ALTER TABLE [sales_header] ADD [table_number] INT NULL`
- Inserted `TABLE_MANAGEMENT_ENABLED=false` (BOOLEAN) and `TABLE_MANAGEMENT_TABLE_COUNT=10` (NUMBER) into `general_setup`
  (removed in 3.2.0: the properties above)

### Backend — Modified Files

- **`model/SalesHeader.java`** — added `@Column(name = "table_number") private Integer tableNumber`
- **`dto/ProcessSaleRequestDTO.java`** — added `private Integer tableNumber`
- **`dto/AppConfigDTO.java`** — added `tableManagementEnabled` (boolean), `tableManagementTableCount` (int)
- **`controller/AppConfigAPI.java`** — reads both settings (3.2.0: the properties `pos.table-management.*`), populates AppConfigDTO
- **`repository/SalesHeaderRepository.java`** — added:
  - `findByCashierSessionAndStatusAndTableNumberIsNull(...)` — for regular pending panel (excludes table tickets)
  - `findByCashierSessionAndStatusAndTableNumberIsNotNull(...)` — for table grid
- **`service/SalesHeaderService.java`**:
  - `savePendingSale()`: sets `tableNumber` from request DTO
  - `getPendingSalesForSession()`: uses `TableNumberIsNull` query (regular pending only)
  - `getTableTicketsForSession()`: uses `TableNumberIsNotNull` query (table tickets only)
  - `updatePendingSale(id, request, user)`: replaces lines + recalculates totals on existing PENDING ticket
  - `transferTable(salesHeaderId, targetTableNumber)`: validates target is free, updates `tableNumber`, saves
  - `splitAndPay(originalId, SplitBillRequestDTO, user)`: creates new COMPLETED sale from selected lines (each keeps its discount source and promotion, and takes its unit cost), decrements their stock with their SALE movements as every completed sale (3.1.2; before, a table paid in parts never left the stock), removes them from original, recalculates/cancels original; the lines left go out when the rest is paid (`SplitBillStockTest`); what it still does not do (ERP payment export, loyalty, RFID hook, tax stamp): `docs/roadmap/open-points.md`; 3.6.0 S1: the part gets its share of the ticket discount (the marginal share, `SplitTicketDiscount`, shown first by `POST /sales-header/split-preview/{id}`), stored as a sale (`docs/modules/conventions.md`, "The split's ticket discount (S1)")
- **`controller/SalesHeaderAPI.java`** — added endpoints:
  - `GET /sales-header/table-tickets` — full pending table tickets with salesLines (used by TableSelection)
  - `GET /sales-header/table-status` — lightweight map `tableNumber → { salesHeaderId, totalAmount, salesNumber }`
  - `POST /sales-header/update-pending/{id}` — update lines on existing pending ticket
  - `POST /sales-header/split-and-pay/{id}` — split bill
  - `PATCH /sales-header/{id}/table-number` — table transfer

### Backend — New Files

- **`dto/SplitBillRequestDTO.java`** — contains `selectedLineIds`, totals, `customerId`, and inner `PaymentDTO` list (mirrors `ProcessSaleRequestDTO.PaymentDTO`)

### Frontend — New Files

- **`src/views/pos/TableSelection.vue`** — Full table grid page:
  - Auto-calculating grid columns: `Math.max(2, Math.ceil(Math.sqrt(tableCount * 1.4)))`
  - No-scroll layout: `grid-auto-rows: 1fr; overflow: hidden`
  - Color-coded urgency: blue (<30 min), amber (30–60 min), red + pulse (>60 min) based on `salesHeader.createdAt`
  - Dot-grid background, dashed borders for empty tables, solid for occupied
  - Total revenue badge in header
  - Transfer mode: clicking occupied → action popover (Open / Transfer to…); transfer mode dims occupied, highlights empty; calls `PATCH /sales-header/{id}/table-number`
  - Close session: confirmation modal → navigates to ItemSelection with `?action=closeSession`
  - 30-second timer for elapsed time display
  - Fetches from `GET /sales-header/table-tickets` (NOT `/pending-sales`)
  - When opening occupied table: maps `salesLines` to cart items including `salesLineId`, `lineTotalIncludingVat`, `lineTotal`, `vatAmount` — needed for split bill

- **`src/views/pos/SplitBillModal.vue`** — 2-step split bill modal:
  - Step 1: Line selection with checkboxes, per-line amounts, selected total + remaining on table
  - Step 2: Payment method selection (`GET /payment-method` — singular, not plural) + amount input + change display + confirm
  - Calls `POST /sales-header/split-and-pay/{pendingTicketId}`
  - Emits: `split-done(sale)`, `split-error(message)`, `close`

### Frontend — Modified Files

- **`src/store/app-config/index.js`** — added `tableManagementEnabled`, `tableManagementTableCount` state/getters/mutations; `fetchAppConfig` reads both
- **`src/store/pos/index.js`** — added `selectedTableNumber` state, `SET_SELECTED_TABLE_NUMBER` / `CLEAR_SELECTED_TABLE_NUMBER` mutations, `setSelectedTableNumber` / `clearSelectedTableNumber` actions
- **`src/router/index.js`** — added route `pos-table-selection` → `TableSelection.vue` (requiresAuth, POS_USER role, requiresSession, hideNavMenu)
- **`src/views/pos/OpenSession.vue`** — both redirect points check `isTableManagementEnabled`; go to `pos-table-selection` or `pos-item-selection`
- **`src/views/pos/ItemSelection.vue`**:
  - Table indicator bar above cart (blue gradient, GridIcon) — shown only when table mode enabled AND `selectedTableNumber` set
  - "Back to Tables" button — saves or updates pending ticket if cart has items, then navigates to table grid
  - `mounted()`: detects `?action=closeSession` query param and opens close-session modal
- **`src/views/pos/Payment.vue`**:
  - `selectedTableNumber` and `isTableMode` computed from store
  - Both `saleRequest` objects include `tableNumber: this.selectedTableNumber || null`
  - After payment/save: clears `selectedTableNumber`, redirects to `pos-table-selection` when in table mode
  - "Split Bill" button — shown only when `isTableMode && pendingTicketId`; opens `SplitBillModal`
  - `splitBillLines` computed — maps cart items to SalesLine-like objects using `item.salesLineId` as `id`
  - `onSplitDone(sale)` — prints receipt, shows toast, clears store state, navigates to table grid
  - `onSplitError(msg)` — shows error toast
  - 3.10.0: `openSplitBill` first saves the table again when the member, or the member prices, it was saved with are gone (`docs/modules/promotion.md`, "At the till (F2)")
- **i18n** (`en.json`, `fr.json`, `ar.json`) — added:
  - `pos.tableSelection.*` keys (title, session, refresh, closeSession, loading, empty, occupied, tableLabel, total, items, justNow, action.*, transfer.*, closeConfirm.*)
  - `pos.itemSelection.backToTables`, `pos.itemSelection.tableIndicator`
  - `pos.splitBill.*` keys (title, hint, selected, toPay, remainingOnTable, proceedToPayment, back, amountDue, amountPaid, change, confirmPayment, success, successText, error)

### Key Design Decisions

- **Clean separation**: `TableNumberIsNull` / `TableNumberIsNotNull` Spring Data derived queries guarantee table tickets never appear in the regular pending panel and vice versa
- **No ticket on click**: Table number is stored in Vuex only when opened — backend ticket created only on first "Back to Tables" (auto-save) or on payment; avoids "Sale must have at least one item" error on empty-cart clicks
- **salesLineId in cart**: When loading an occupied table, `salesLineId` (backend SalesLine PK) is stored on each cart item so the split bill modal can send correct line IDs to backend
- **Split and loyalty members (3.10.0, B4)**: a table with a price for loyalty members is not split (409 `MEMBER_SALE_SPLIT`, at the preview and at the payment): paid at once, or the member taken off and the table saved again first. Why: `docs/modules/promotion.md`, "For loyalty members"
- **Known point, a public "from 3 pieces" price on a split table** (seen 2026-12-19, left as it is): the part paid keeps the lines' stored prices, but the lines left are priced again when the rest is paid, and may no longer reach the quantity. The parts can then add up to more than the whole bill. Same for a convention's quantity promotion
- **split-and-pay pattern**: No new entity — creates a new COMPLETED SalesHeader from selected lines, removes them from original, recalculates original or cancels if empty
- **Payment method API**: `GET /payment-method` (singular) — NOT `/payment-methods`
