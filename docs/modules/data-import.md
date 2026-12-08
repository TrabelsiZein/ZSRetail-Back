# Data Import

**Status**: ✅ Complete (without an ERP only)

**Overview:**
- Admin-only wizard for bulk-importing data from Excel files (`.xlsx` / `.xls`)
- Visible and accessible **only without an ERP** (menu hidden + route guarded with an ERP)
- Supports 5 entity types: **Item Families**, **Item Subfamilies**, **Items/Products**, **Vendors**, **Customers**
- Uses **Apache POI** (already in `pom.xml` at version 5.0.0) for Excel parsing
- **Upsert logic**: updates existing records if the unique code already exists, creates new ones otherwise — safe for re-imports

### The page and the other imports (3.7.0)

`DataImport.vue` is the admin pages' gradient banner and the catalogue wizard below
(`data-import/CatalogueImportWizard.vue`, before 3.7.0 all in `DataImport.vue`), no tabs. An import that does not follow
the wizard's process (no entity choice, no field mapping) has its own page, and a card of the wizard's "Choose what to
import" grid opens it: the card does not continue the wizard. The first one: "Adhérents fidélité" (head office, shown
only with the right `write:admin-loyalty-import`) opens the loyalty members import, `/headoffice/loyalty/members-import`
(`docs/modules/loyalty.md`, "Members import", "The page"). Step 2d (loyalty members) made it a tab of this page; the
tabs were removed the same release.

**Rights** (3.7.0, `DataImportAPI`): the page needs `read:admin-data-import` (store) or
`read:admin-headoffice-data-import` (head office). The API checks them too: the preview needs `read:admin-data-import`,
the import `write:admin-data-import` ("Import données (exécuter)"), else 403 naming the right; on a head office its page
key opens both (its Roles page lists head office keys only, as for the roles' writes in `AppRoleAPI`). Order: the ERP's
403 ("Data import is not available with an ERP."), then the right, then the closed types' 409 of a store whose
catalogue is the head office's. The wizard hides "Exécuter l'Import" on a store without the write key and says why
(`admin.dataImport.step4.noWriteRight`). A store's ADMIN gets both keys at each start (`API_CHECKED_ADMIN_PERMISSIONS`).
Tests: `DataImportApiAccessTest`.

The stepper and the drop zone are shared components (`components/admin/import/ImportStepper.vue`, `ImportDropZone.vue`):
a new import page uses them for the same look.

### UI — 4-Step Wizard (`data-import/CatalogueImportWizard.vue`, before 3.7.0 `DataImport.vue`)

**Step 1 — Entity Selection**
- 5 responsive cards with Feather icons and descriptions
- Selected card highlighted with primary color border and check icon

**Step 2 — File Upload**
- Drag-and-drop zone (accepts `.xlsx`/`.xls` only)
- On file drop/select, immediately calls `POST /admin/import/preview` to analyze the file
- Shows: total row count, column count, all detected column names as badge chips

**Step 3 — Field Mapping (configurable core)**
- Table: `DB Field` (label + Required/Optional badge) | `→` | `Excel Column` dropdown | `Actions`
- Columns auto-matched by name similarity on entry into this step
- Optional fields can be deleted (removed from table) — they appear as restore buttons below
- "Restore Defaults" button resets to auto-matched state
- Required fields cannot be deleted or left unmapped (validation blocks "Next")

**Step 4 — Preview & Execute**
- Scrollable preview table showing first 5 rows mapped to DB fields
- Import summary card: entity type, total rows, mapped fields count
- "Execute Import" button calls `POST /admin/import/execute` with file + mapping JSON
- After import: success count (green), error count (red), total count; collapsible per-row error list
- "Import Another File" button resets the wizard to Step 1

### Backend — New Files

- **`DataImportAPI.java`** (`controller/`) — Two endpoints, both return HTTP 403 when `applicationModeService.isCatalogueFromErp()` (step 9; before, `!isStandalone()`):
  - `POST /admin/import/preview` — multipart: `file` → returns `ImportPreviewDTO`
  - `POST /admin/import/execute` — multipart: `file` + `entityType` + `mapping` (JSON string) → returns `ImportResultDTO`
- **`DataImportService.java`** (`service/`) — Excel parsing and upsert logic for all 5 entity types; resolves FK for subfamilies (`familyCode` → `ItemFamily`) and items (`familyCode`, `subFamilyCode`)
- **`ImportPreviewDTO.java`** — `{ columns: List<String>, rows: List<List<String>>, totalRows: int }`
- **`ImportFieldMappingDTO.java`** — `{ dbField: String, excelColumn: String }`
- **`ImportResultDTO.java`** — `{ totalRows, successCount, errorCount, errors: List<{ row, message }>, costsIgnored }`
  (`costsIgnored` 3.1.2, the item import only, 0 elsewhere)

### Importable Fields per Entity

| Entity | Required | Optional |
|---|---|---|
| **Families** | `code`, `name` | `description`, `displayOrder` |
| **Subfamilies** | `code`, `name`, `familyCode` | `description`, `displayOrder` |
| **Items** | `itemCode`, `name`, `unitPrice` | `defaultVAT`, `costPrice`, `stockQuantity`, `minStockLevel`, `barcode`, `unitOfMeasure`, `category`, `brand`, `familyCode`, `subFamilyCode`, `description` |
| **Vendors** | `vendorCode`, `name`, `phone` | `email`, `address`, `city`, `country`, `taxId`, `notes` |
| **Customers** | `customerCode`, `name`, `phone` | `email`, `address`, `city`, `country`, `taxId`, `creditLimit`, `notes` |

**Items, the stock column** (3.1.2): each item row is saved in its own transaction (a row in error leaves nothing of
itself), with the movement of the stock it sets: a new item's `OPENING_STOCK` (note "Import Excel", created by
`Import`), an existing item's difference as `ADJUSTMENT_IN` / `ADJUSTMENT_OUT` (note "Import Excel"), nothing when
the stock does not change or the column is not mapped (`DataImportStockMovementsTest`). The stock value at a date
(`modules/reporting.md`) counts back from these movements.

**Items, the cost column** (`costPrice`, page label "Cost Price"; 3.1.2, the initial cost): a new item takes the
row's cost as its starting CMP, with its first history row (`EXCEL_IMPORT`, by `Import`). An existing item **without a
CMP** takes a cost above 0 as its initial one, with the same history row (old cost null); 0, a cell that is not a
number (a warning logged, the row imported as before) or an empty cell: nothing. An existing item **with a CMP**
keeps it: the cell is ignored and counted in `costsIgnored` (the page: "N coûts ignorés, CMP existant"). The decision
reads the CMP as stored with the item's row locked (`ItemRepository.lockForCostChange`, `findCostPriceById`, as "Ajuster
le CMP"), so an entry costed since the row was read is kept. A file without the column imports as before
(`DataImportCostTest`). The page matches the headers "Coût initial" and "Initial cost" to the field too (accents, case,
spaces, `_` and `-` ignored for every field).

### Frontend — Modified Files

- **`navigation/vertical/index.js`** — Added `admin.dataImportMenu` entry (`DownloadCloudIcon`) under the Administration group (3.2.0: in the user dropdown, `navigation/vertical/user-menu.js`)
- **`VerticalNavMenu.vue`** — Added `admin-data-import` to `hideWhenNotStandalone` filter list so the menu entry is hidden in ERP mode
- **`router/index.js`** — Added route `/admin/data-import` (`requiredRole: 'ADMIN'`) + added `admin-data-import` to the standalone guard block
- **`Login.vue`** — Added `read` and `write` abilities for `admin-data-import` to ADMIN role only
- **`en.json` / `fr.json` / `ar.json`** — Added `admin.dataImport.*` keys (all wizard steps, entity names, field labels, errors, results) and `common.next` key in all 3 languages
