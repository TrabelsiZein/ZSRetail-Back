# ERP Synchronization

## Synchronization Layer Kickoff
- Goal: backend-only abstraction that schedules data sync with external ERPs (one ERP per deployment).
- Jobs read/write via `ERP_Communication` log table; tracking level configurable in General Setup (`Errors only` or `All`).
- Initial scope: read families, subfamilies, items, item barcodes, locations, customers; post customers and ticket headers/lines.
- Sync DTOs are isolated from POS DTOs; each ERP implementation provides its own credentials/transport.
- Execution triggered by scheduled jobs defined in database (future configuration UI).
- Dynamics NAV integration scaffold: properties-driven NTLM REST client, family import wired through `DynamicsNavConnector`; default `NoOpErpConnector` only active when NAV (or other ERP) is disabled.
- ERP sync jobs seeded using job type as unique key (no separate job name column).
- Dynamics NAV now also exposes subfamily fetch (`SubFamilyList`) mapped to neutral DTOs.
- Locations (`LocationList`) pulled with country/block status mapping to ERP DTOs.
- Items (`StockkeepingUnitList`) and barcodes (`BarCodeList`) mapped to ERP DTOs including pricing and primary barcode flag.
- Incremental checkpoints (`ErpSyncCheckpointService`) persist the last `Modified_At` per job in `GeneralSetup`; `ErpSyncFilter.updatedAfter` (offset-aware) is seeded from these values before each run and updated post-import when DTOs expose timestamps.
- ERP sync bootstrap persists item families/subfamilies into local tables using `ErpItemBootstrapService`, with new `erp_external_id` columns for idempotent upserts.
- `ErpItemBootstrapService` now also upserts items, barcodes, customers, and locations into POS repositories, wiring through `ErpSyncJobRunner` so imports immediately populate local data.
- Admin-only REST view `admin/erp/jobs` exposes current ERP sync job configuration, last run metadata, and checkpoint snapshot using `ErpSyncJobViewDTO`.
- Incremental fetch for NAV items/barcodes leverages `Modified_At` when `ErpSyncFilter.updatedAfter` is provided, while other ERPs can still fetch full datasets.


## Dynamics NAV Ticket Synchronization (EXPORT_TICKETS)
**Status**: ✅ Complete

**Overview:**
- Exports completed sales tickets (orders) from POS to Dynamics NAV
- Synchronizes both header and line items sequentially
- Tracks synchronization status for each ticket and line item
- Handles partial synchronization and automatic retries

**Implementation Details:**

**Entity Changes:**
- `SalesHeader`:
  - Added `synchronizationStatus` field (enum: `NOT_SYNCHED`, `PARTIALLY_SYNCHED`, `TOTALLY_SYNCHED`)
  - Added `erpNo` field to store Dynamics NAV document number (`Document_No`)
  - Default status: `NOT_SYNCHED`
- `SalesLine`:
  - Added `synched` boolean field (default: `false`)
  - Tracks individual line synchronization status

**New Enum:**
- `SynchronizationStatus` - Tracks ticket synchronization state

**DTOs:**
- `DynamicsNavSalesOrderHeaderDTO` - For creating sales order headers in NAV
  - `Document_No` field is read-only (excluded from POST requests via `@JsonIgnore` on getter)
  - Fields: Document_Type, Sell_to_Customer_No, Sell_to_Customer_Name, Responsibility_Center, Location_Code, Posting_Date, Fence_No, POS_Document_No, POS_Invoice, Fiscal_Registration, Discount_Percent, POS_Order
- `DynamicsNavSalesOrderLineDTO` - For creating sales order lines in NAV
  - Fields: Document_Type, Document_No, Line_No, Type, No, Quantity, Unit_Price, Line_Discount_Percent

**Services:**
- `TicketExportService` - Main service for exporting tickets
  - `exportTickets()` - Exports all unsynced completed tickets
  - `exportTicket(SalesHeader)` - Exports a single ticket
  - Handles header creation first, then lines sequentially
  - Updates `POS_Order` to `true` in NAV when all lines are synced
  - Logs all ERP communications using `ErpCommunicationService`
  - Captures error response bodies for debugging

**Client:**
- `DynamicsNavRestClient`:
  - `createSalesOrderHeader()` - Creates header in NAV (POST to SalesOrdersPos)
  - `createSalesOrderLine()` - Creates line in NAV (POST to SalesOrdersPosSalesLines)
  - `updateSalesOrderHeaderPosOrder()` - Updates POS_Order flag via PATCH
  - `extractErrorMessage()` - Extracts detailed error messages from NAV JSON responses
  - Re-throws original HTTP exceptions (not wrapped) to preserve error response bodies
  - Reads the store's General Setup `DEFAULT_LOCATION` (items) and the responsibility centre of the default location
    (prices, discounts) through `erp/api/ErpStoreLocation`, answered in core by `ErpStoreLocationService` (code cleanup
    step 5.8d; the same values, `DynamicsNavRestClientValuesTest`)

**Configuration:**
- `DynamicsNavConfig` - Configured RestTemplate with:
  - `JavaTimeModule` for proper `LocalDate` serialization (as "YYYY-MM-DD" string)
  - `NON_NULL` inclusion to exclude null fields from requests
  - Custom ObjectMapper for consistent JSON handling

**Repository:**
- `SalesHeaderRepository`:
  - Added `findByStatusAndSynchronizationStatusNot()` method

**Job Runner:**
- `ErpSyncJobRunner`:
  - Integrated `TicketExportService` for `EXPORT_TICKETS` job type

**Synchronization Workflow:**
1. Scheduled job (`EXPORT_TICKETS`) finds all completed tickets that are not `TOTALLY_SYNCHED`
2. For each ticket:
   - If `NOT_SYNCHED`: Creates header in NAV, saves `erpNo` from response, sets status to `PARTIALLY_SYNCHED`
   - Exports unsynced lines to NAV (starting at line number 10000, incrementing by 10000)
   - Marks each successfully exported line as `synched = true`
   - When all lines are synced: Updates `POS_Order` to `true` in NAV and sets status to `TOTALLY_SYNCHED`

**Field Mappings:**
- `Fence_No` = CashierSession sessionNumber
- `POS_Document_No` = SalesHeader salesNumber
- `Sell_to_Customer_No` = Customer customerCode
- `Document_No` (returned from NAV) = stored in SalesHeader erpNo
- `Responsibility_Center` = from GeneralSetup "RESPONSIBILITY_CENTER"
- `Location_Code` = from GeneralSetup "DEFAULT_LOCATION"

**Error Handling:**
- All ERP communications are logged via `ErpCommunicationService`
- Error response bodies are captured and stored in response payload (not just error message)
- Detailed error messages extracted from NAV JSON responses (handles both array and object formats)
- Failed operations don't block other tickets from being processed
- Original HTTP exceptions are preserved (not wrapped) to allow error response extraction in parent services

**Important Configuration:**
- **GeneralSetup Required:**
  - `RESPONSIBILITY_CENTER` - for Responsibility_Center field
  - `DEFAULT_LOCATION` - for Location_Code field
- **Document_No Handling:**
  - Excluded from POST requests using `@JsonIgnore` on getter
  - Extracted from NAV response and stored in `erpNo` field
- **Date Serialization:**
  - `LocalDate` serialized as ISO date string ("YYYY-MM-DD") via `JavaTimeModule`
- **Null Fields:**
  - Automatically excluded from requests via `NON_NULL` configuration
- **Error Response Payload:**
  - Error responses from NAV are captured and displayed in communication details
  - Both success and error responses are logged in `ErpCommunication` table

**Key Files:**
- `core/src/main/java/com/digithink/zsretail/core/model/SalesHeader.java` - Entity with sync fields
- `core/src/main/java/com/digithink/zsretail/core/model/SalesLine.java` - Entity with synched field
- `core/src/main/java/com/digithink/zsretail/core/model/enumeration/SynchronizationStatus.java` - Sync status enum
- `connectors/emtop/src/main/java/com/digithink/zsretail/connector/emtop/dto/DynamicsNavSalesOrderHeaderDTO.java` - Header DTO
- `connectors/emtop/src/main/java/com/digithink/zsretail/connector/emtop/dto/DynamicsNavSalesOrderLineDTO.java` - Line DTO
- `store/src/main/java/com/digithink/zsretail/store/erp/service/TicketExportService.java` - Export service
- `connectors/emtop/src/main/java/com/digithink/zsretail/connector/emtop/client/DynamicsNavRestClient.java` - NAV client
- `connectors/emtop/src/main/java/com/digithink/zsretail/connector/emtop/config/DynamicsNavConfig.java` - RestTemplate config: connect timeout
  `erp.emtop.connect-timeout-seconds` (30) and read timeout `erp.emtop.read-timeout-seconds` (600, the silence allowed
  while waiting for NAV's data, not the length of a read). Without them a call NAV never answered held the one scheduler
  thread for good: no ERP job ran by itself any more, only "Run now" (Emtop 1.12.1, 2026-10-22)
- `core/src/main/java/com/digithink/zsretail/core/erp/service/ErpSyncJobRunner.java` - Job runner integration


## ERP Synchronization Operations

**Export jobs** (code cleanup step 5): `EXPORT_TICKETS`, `EXPORT_RETURNS`, `EXPORT_SESSIONS` run through `erp/service/ErpExportJob`
(`TicketExportService`, `ReturnExportService`, `SessionExportService`, the store's): `ErpSyncJobRunner` calls the export of the
job's type, in the same transaction as before (`ErpExportJobsTest`); an application without one sends nothing.

**Catalogue import job `IMPORT_CATALOGUE`** (3.1.1, every customer): one job replaced the four `IMPORT_ITEM_FAMILIES`,
`IMPORT_ITEM_SUBFAMILIES`, `IMPORT_ITEMS`, `IMPORT_ITEM_BARCODES`, which ran each on its own cron, in no set order (in one
scheduler tick by job type: barcodes before items, so a new item's barcodes were skipped while the barcodes checkpoint
moved past them). `core/erp/service/ImportCatalogueJob`, called by `ErpSyncJobRunner`, runs in a fixed order:
1. catégories: `ErpConnector.fetchItemCategories` (default: none) → `importItemCategories` (`item_category`, 3.1.0);
2. families: `fetchItemFamilies` → `importItemFamilies` (`item_family`; its `category_code` when the connector gives
   `categoryExternalId`), checkpoint `ERP_SYNC_LAST_ITEM_FAMILY`;
3. sub-families: `fetchItemSubFamilies` → `importItemSubFamilies`, checkpoint `ERP_SYNC_LAST_ITEM_SUBFAMILY`;
4. sections: `fetchItemSections` (default: none) → `importItemSections` (`item_section`, 3.1.0);
5. items: `fetchItems` → `importItems`, checkpoint `ERP_SYNC_LAST_ITEM`;
6. barcodes: `fetchItemBarcodes` → `importItemBarcodes`, checkpoint `ERP_SYNC_LAST_ITEM_BARCODE`.

Each part is today's read through `ErpSynchronizationManager` (one communications log row, its operation as before:
`IMPORT_ITEM_CATEGORIES`, `IMPORT_ITEM_FAMILIES`, ..., `IMPORT_ITEM_BARCODES`; `pullItemCategories` and `pullItemSections`
write no row when the connector answers none without reading, so EMTOP's log is as before), today's import and, for the
four parts that had one, the same General Setup checkpoint (`ErpSyncCheckpointService.createFilterForCataloguePart`,
`updateLastSyncForCataloguePart`); catégories and sections are read whole. **The first failing part stops the run**: the
parts before it are saved, the next run goes on, the job's status `ERROR: Items failed (the parts before it are saved;
barcodes wait for the next run): ...` (a warning, e.g. no `DEFAULT_LOCATION`, stays `WARNING: ...`). The jobs page shows
the items' checkpoint for the job; its statistics gather the six operations. It runs wherever the four ran: a store on the
ERP and a head office whose ERP owns everything; a head office whose catalogue only comes from the ERP refuses it
(`HeadOfficeErpJobs`, it has `SYNC_CATALOGUE`). EMTOP (2026-10-31, accepted): one schedule, the cron of `IMPORT_ITEMS`
(every 12 h), and a failing part (e.g. `FamilyList`) now stops the items until the next run.

**No barcode before the first item (3.7.0, 2026-12-10)**: when the installation holds no ERP item
(`ErpItemBootstrapService.hasErpItem`: no `item.erp_external_id` other than null or blank,
`ItemRepository.existsByErpExternalIdIsNotNullAndErpExternalIdNot("")`), the barcodes part reads nothing, imports
nothing, leaves `ERP_SYNC_LAST_ITEM_BARCODE` where it is and writes one WARNING row `IMPORT_ITEM_BARCODES` "Barcodes
not read: no item in this store yet" (and a WARN in the application log). The run is not stopped (barcodes are its last
part, the parts before are saved), its line counts 0 barcodes. Why: on a ZEN own store or a ParaFendri store,
`barCodes` is company-wide; read while the store had no item (the items part read none, e.g. a location without rows),
every barcode was left out and the checkpoint moved to the newest of them; the items, read whole on the next run (no
checkpoint of their own), are not asked for by code (only a run from a checkpoint does that), so their barcodes were
never read until the checkpoint was cleared by hand. Test: `ImportCatalogueJobTest.noItemYet`.

**Conversion of the rows** (`core/erp/service/ErpSyncJobTypesUpgrade`): at startup, in JDBC, first thing in
`ZZDataInitializer.init()` (before any JPA read of `erp_sync_job`: a row whose type the code no longer has would fail
every read), when one of the four rows is there: `IMPORT_CATALOGUE` updated or inserted with the cron of `IMPORT_ITEMS`
(`0 0 * * * *` without that row) and its next run, enabled when any of the four was, then the four rows deleted, one
transaction. The same batch is in `db/3.1.1/update.sql` (the order of script and deploy does not matter); nothing to do
once the four rows are gone. A new installation is seeded with `IMPORT_CATALOGUE` disabled (`0 0 * * * *`). Tests:
`ImportCatalogueJobTest` (order, stop at the first failure, warnings), `ErpSyncJobTypesUpgradeTest` (the batch, the
script holding it, the startup run).

**A job changed while jobs run** (3.14.0). A run takes minutes, and what it wrote at its end was the whole row read before it: a job
turned off, or planned again, during the run came back as it was. Now:
- `ErpSyncJobService` is the one writer: `finished` (after a run: end, status, next run), `planFirstRun` and `change` (on / off,
  schedule, description) each take the row locked (`findByIdForUpdate`) and read again (`refresh`: a request may hold the row
  of before the run), and write only their own values. The next run is counted with the schedule the job has now; off: none.
- `ErpSyncScheduler` reads each job again just before its turn: one turned off, planned later or deleted while the jobs before it
  ran does not run in that pass. "Run now" uses the same `finished`, and its answer is the job as it is now.
- **One run at a time** (`ErpJobRuns`, in a store and in a head office): the schedule, "Run now" and an order of the head office (`store-jobs.md`)
  take the job's turn first, then read the job again, then run, and let the turn go only once `finished` is saved. Two runs of an export together
  could send a document twice. The turn is taken: the schedule changes nothing on the job and looks again at its next pass; "Run now" answers 409
  `{error, code: "JOB_RUNNING"}` and the page says "déjà en cours". In memory: one installation is one application.
- The next run and the words of a schedule are in one place, `core/erp/util/JobSchedule`. Only a step (`*/N`) counts from the end
  of the last run; `0 0 * * * *`, the default of most jobs, is minute 0 of each hour. Its French words are those of the ERP jobs page
  (`JobScheduleTest` and the front's `tools/erp-jobs-check.mjs` have the same list).
- Each value that really changes writes the event `ERP_JOB_CHANGED` (`event-log.md`), never a run.
- An order of the headoffice goes through the same locked change (`changeByHeadOffice`, `store-jobs.md`).
- Tests: `ErpJobChangedDuringRunTest` (the real scheduler, API and service on H2), `JobScheduleTest`, `ErpSyncJobServiceTest`.

**Removed job type `EXPORT_CUSTOMERS`** (3.1.1): never implemented (the runner only logged "not yet implemented", every
connector's `pushCustomer` answered a failure, nothing called `ErpSynchronizationManager.pushCustomer`; with an ERP the
customers come from it, the application never creates one). Gone: the job type, its operation `EXPORT_CUSTOMER`,
`ErpConnector.pushCustomer` and its five implementations, `ErpSynchronizationManager.pushCustomer`, the disabled template
row seeded by `ZZDataInitializer`, its place in `HeadOfficeErpJobs.NOT_ON_HEAD_OFFICE`. `IMPORT_CUSTOMERS` is unchanged.
The rows: the job and operation columns are read with `EnumType.STRING`, so a value the code no longer has throws
(`No enum constant`) on every read of the table (the scheduler, the jobs page, the communications log). The same
startup step deletes them (`ErpSyncJobTypesUpgrade.DEAD_ROWS`: `erp_sync_job` rows of type `EXPORT_CUSTOMERS`,
`erp_communication` rows of operation `EXPORT_CUSTOMER`, each table guarded, only when there are some), and
`db/3.1.2/update.sql` holds the same statements (3.1.2: 3.1.1 is released without them). Seen 2026-10-31: one disabled row on `pos_db_prod` (EMTOP) and on
`pos_headoffice`, no log row anywhere.

**ErpSyncOperation Enum:**
- `IMPORT_ITEM_FAMILIES`, `IMPORT_ITEM_SUBFAMILIES`, `IMPORT_ITEMS`, `IMPORT_ITEM_BARCODES`, `IMPORT_LOCATIONS`, `IMPORT_CUSTOMERS` - Import operations
- `EXPORT_TICKET` - Export ticket header to ERP (main operation)
- `EXPORT_TICKET_LINE` - Export individual ticket line to ERP (automatically triggered by EXPORT_TICKET)
- `UPDATE_TICKET` - Update ticket status (POS_Order) in ERP (automatically triggered by EXPORT_TICKET)
- `EXPORT_PAYMENT` - Placeholder for future payment export functionality

**Important Notes:**
- `EXPORT_TICKET_LINE`, `UPDATE_TICKET`, and `EXPORT_PAYMENT` are **NOT** in `ErpSyncJobType` enum
- These operations do **NOT** have scheduled jobs or job records
- They are **NOT** shown in the frontend ERP JOBS page
- They run automatically as part of the `EXPORT_TICKETS` job execution
- All operations are logged in `erp_communication` table with their specific operation type

**The communications log, one row per HTTP call (3.6.0, ParaFendri step 4 part 1b, every connector):**
- `ErpCallRecorder` (erp-api) is an interceptor on every connector's RestTemplates (EMTOP, Happyness, ZEN and its
  products client, ParaFendri's two), put after the connector's write guard (a refused request is never sent, so never
  recorded). Inside an `ErpCallTrace` it records each call: method, url (query included), HTTP status (null: no
  answer, the exception kept), duration, the request and response bodies as text (UTF-8 or the type's charset), cut at
  64 KiB with "… [cut: N characters in all]"; a body that is not text (a PDF, an image) is written `<N bytes, type>`.
  Outside a trace it only passes the call on (the startup connection check, the connectors' own tests).
- `ErpSynchronizationManager` starts a trace around each pull and push: when the connector made calls, one row per
  call (`http_method`, `http_status`, its own start and duration); a call answered in 2xx is SUCCESS, any other ERROR.
  The **last row carries the operation's outcome**: its status (an operation that failed after answers in 2xx, e.g.
  "Business Central did not keep the values", or succeeded on an answer the connector accepts, e.g. a closing
  "déjà reçue") and its message. An operation that made no call (refused before any, a connector without the
  recorder) keeps its one row of before, `http_method` / `http_status` null.
- `ErpSyncJobRunner` starts a trace around each job run: the calls made outside the manager's operations (the head
  office's `SYNC_CATALOGUE`, its supply invoices) get their rows under the job's operation, the last one with the
  job's outcome (WARNING for a skipped job). The catalogue's summary row stays as before.
- The tracking level (`ERP_SYNC_TRACKING_LEVEL`) applies to each row. The WARNING rows of the runs (no-double guard,
  lines left out) are unchanged (3.7.0: the barcodes import writes one row per import, not one per barcode left out,
  "Barcodes import, one row per import" below). Columns: `http_method varchar(16)`, `http_status int`, `url` widened to 2048
  (db/3.6.0/update.sql); the admin list API gives `httpMethod` / `httpStatus` (the front page does not show them yet).
- Tests: `ErpCallTraceTest` (core).

**Operation Usage:**
- `ErpSynchronizationManager.pushTicketHeader()` uses `EXPORT_TICKET`
- `ErpSynchronizationManager.pushTicketLine()` uses `EXPORT_TICKET_LINE`
- `ErpSynchronizationManager.updateTicketStatus()` uses `UPDATE_TICKET`

### The session's payment rows and a payment method change (3.6.0)

The payment export of a session (`payment_header` / `payment_line`, sent by `EXPORT_SESSIONS`) is built after each sale
(`SessionExportService.createPaymentHeadersAndLinesAsync`): one header per payment class (the method's code, methods
sent to the ERP only), its post date the latest payment date; a method of type `CLIENT_ESPECES` has **one line per
customer, the session's total for him** (each sale's cash less its change), every other method one line per payment
(title number, due date, drawer).

The admin's change of a saved ticket's method (`POST /sales-header/{id}/change-payment-method`, allowed only while the
session's payments are not synchronised) calls `rebuildPaymentRowsForTicket` (test round of 2026-12-05; before, the
full rebuild `rebuildSessionPaymentRows`, sale by sale through the database: 16 s on a session of 148 sales). The rows
of the whole session are computed **in memory in one pass** (`PaymentRowsPlan`, the full rebuild's rules in the same
order) from three reads (the sales, their payments, the lines of each header); only a class whose rows in the database
differ from that plan is deleted and written again, in practice the classes the ticket's payments were and are in (the
cash class always when the ticket has cash: its total and the ticket's change move). Same rule as before: a session
with a synchronised header is refused and nothing is written. `SessionExportTicketRebuildTest` builds one session
twice, applies the same change, and compares the new rebuild's rows with the full rebuild's, row by row. The full
rebuild stays for the tests and as the reference.

### Already in the ERP with a different amount (3.6.0)

A connector that posts a document whole (`pushTicket`, `pushReturn`, `pushClosing`) looks it up first and never posts it
twice. Found, it answers a success and says so: `ErpOperationResult.alreadyInErp(amount, count)` (erp-api), with what the
ERP holds for it. ParaFendri: a ticket's or a return's `amountIncludingVAT`; a closing's `receiptsAmount` and
`receiptCount` (never its `closingAmount`). EMTOP and ZEN say nothing: nothing changes for them.

The rule is core's, one for every connector (`core.erp.service.ErpAmountConflict`). Ours: a ticket's total TTC, a
return's total, a closing's payment lines (their sum and their number). A conflict: the ERP's amount differs from ours by
more than `TOLERANCE` (0.010 TND: BC works the TTC out again from each line, 0 or 1 millime on the Gremda log of
2026-11-30), or, for a closing, the counts differ. A document posted now, a connector giving no amount, a failure: never
compared.

A conflict (the document in the ERP is most likely another store's under the same number):
- `ErpSynchronizationManager` writes the operation's row as **WARNING** instead of SUCCESS, its message the connector's
  followed by "already in the ERP with a different amount: ERP 152.001, ours 22.000" (a closing: both counts too). The
  result's message says the same.
- The document keeps the ERP's number (`erpNo`), stays **TOTALLY_SYNCHED** (the jobs pick "not TOTALLY_SYNCHED": never
  posted again, the row written once) and keeps the ERP's amount in **`erp_conflict_amount`** (`sales_header`,
  `return_header`, `cashier_session`; null: no conflict). Script `db/3.6.0/update.sql`; a new database gets the column
  from the entities (`ErpConflictColumnsTest`).
- A ticket in conflict is never invoiced (its `erpNo` is the other document's): the job asks no invoice (an invoice that
  was due is dropped, the ticket TOTALLY_SYNCHED), "invoice now" answers `ERP_CONFLICT` (200, with `erpAmount` and
  `ourAmount`, nothing prepared, nothing sent), `prepare-invoice` refuses it (400). Neither writes a row of the
  communications log.
- The screens read `erpConflictAmount`: the tickets list and ticket window (`/sales-header`), the returns list and return
  window (`/return-header`), the sessions (`SessionDashboardDTO`).

Not compared: BC's 400 "déjà reçue" of a closing (no row read back), a ticket or a return BC created as Double.

Tests: `ErpAmountConflictTest`, `ErpConflictColumnsTest` (core); `Parafendri{Ticket,Return,Closing}ExportTest`
(connector); `ErpConflictTicketTest`, `ReturnExportWholeReturnTest`, `SessionExportWholeSessionTest` (network-tests).


## ERP Abstraction Layer

**Design Philosophy:**
- POS system is decoupled from specific ERP implementations (e.g., Dynamics NAV)
- Abstract `ErpConnector` interface (`com.digithink.zsretail.erp.api.ErpConnector`) defines ERP-agnostic methods
- Specific ERP implementations (e.g., `DynamicsNavConnector`) implement the interface
- `NoOpErpConnector` provides stub implementation when ERP is disabled
- **One connector** (code cleanup step 2): `NoOpErpConnector`, `DynamicsNavConnector` and `NavPosPagesConnector` are mutually
  exclusive by the connector in effect (`@ConditionalOnErpConnector`, used by these three classes only), so exactly one
  `ErpConnector` bean exists; no `@Primary`. Nothing injects a list of connectors or one by its class.

**Abstract DTOs:**
- `ErpTicketDTO` - Generic ticket DTO for ERP export
- `ErpTicketLineDTO` - Generic ticket line DTO for ERP export
- `ErpOperationResult` - Generic result object containing success status, external reference, messages, and payloads

**ERP-Specific DTOs:**
- `DynamicsNavSalesOrderHeaderDTO` - NAV-specific header DTO
- `DynamicsNavSalesOrderLineDTO` - NAV-specific line DTO
- Mappers (`DynamicsNavMapper`) convert abstract DTOs to ERP-specific DTOs

**Benefits:**
- Easy to switch between ERP systems
- New ERP implementations only need to implement `ErpConnector` interface
- Business logic in `TicketExportService` remains ERP-agnostic
- Partial synchronization and external reference handling logic preserved across all ERPs

### Abilities (code cleanup step 2)

The connector is chosen by `erp.connector`, the only line since code cleanup step 8 (`deployment-modes.md`). The application asks what
the connector in effect can do, never which one it is: `erp/api/ErpAbilities` gives, for each connector name, its
abilities (`erp/api/ErpAbility`), read from the environment, so a condition uses it before the beans exist. Since code
cleanup step 7 each connector declares its abilities in its descriptor (`ErpConnectorDescriptor`); the table is what
they declare today.

| Connector | `HEAD_OFFICE_STOCK_POINTS` | `SUPPLY_INVOICES` | `STORE_ORDERS` | `WHOLE_TICKET_EXPORT` | `TRANSFER_RECEPTION` | `LOCATION_STOCK` | `SALES_PRICES_AND_DISCOUNTS` | `DELETION_LOG` |
|---|---|---|---|---|---|---|---|---|
| `none` | — | — | — | — | — | — | — | — |
| `emtop` | — | — | — | — | — | — | yes | yes |
| `happyness` | yes | yes | — | — | — | — | — | — |
| `parafendri` (3.1.1: stores, and a head office whose catalogue comes from the ERP) | yes (head office catalogue) | — | — | yes | yes (3.6.0) | yes (3.6.0) | — | — |
| `zen` (3.1.0, item variants step 8) | yes | yes (step 9) | yes (3.1.1) | — | — | — | — | — |

- `HEAD_OFFICE_STOCK_POINTS` (was `CATALOGUE_BY_STOCK_POINTS`): the head office keeps several points de stock in its own
  tables (`ho_stock_point`, `ho_stock_point_item`, the points page), filled by the single catalogue job `SYNC_CATALOGUE`. Not
  "reads items by location": every connector may do that. Its beans (the 7 of the engine in core, the 4 of the points
  in the head office) exist with the ability **and** on a head office whose catalogue only comes from the ERP
  (`@ConditionalOnInstallation(HEAD_OFFICE_ERP_CATALOGUE_ONLY)`, 3.1.1): ParaFendri is the first connector on stores and
  a head office, and a store keeps its job `IMPORT_CATALOGUE` (`ErpAbilityBeansTest.parafendriStoreAndHeadOffice`).
- `SUPPLY_INVOICES`: the ERP's supply invoices are read, so a head office may set `headoffice.supply.source=ERP`.
- `STORE_ORDERS` (3.1.1): the stores' orders are posted as sales orders (`ErpConnector.postSalesOrder`, looked up first by
  their external document number) and the variants' stock for a store is read (`fetchVariantStock`, with its code and ERP customer number), so a head office
  may set `headoffice.storeorders.post=ERP`; the job `POST_STORE_ORDERS` posts them (`docs/modules/store-orders.md`).
  Every other connector keeps the two defaults: not supported.
- `LOCATION_STOCK` (3.6.0): one item's stock in every location of the ERP, read live on demand
  (`ErpConnector.fetchLocationStock(itemNo)`, rows `ErpLocationStockDTO`), so a store may set `locationstock.enabled=true`
  (the startup stops otherwise). Every other connector keeps the default: `ErpNotSupportedException`. A connector's read
  exception may implement `ErpCallFailure` (erp-api) so the store tells "not reached" (503) from "refused" (502) without
  naming it. See `docs/modules/location-stock.md`.
- `SALES_PRICES_AND_DISCOUNTS`, `DELETION_LOG` (3.14.0): the connector reads the sales prices and discounts, and the ERP's log of what was
  deleted in them. Each one is what a job needs.

**The jobs a connector does nothing for (3.14.0).** A job type may name the ability it needs (`ErpSyncJobType.getNeeds()`):
`IMPORT_SALES_PRICES_AND_DISCOUNTS` and `SYNC_ERP_DELETIONS` today, every other job is done by every connector that has it. Where the connector in
effect does not have it (`ApplicationModeService.ignoresErpJob`), the job keeps its row but is **neither shown nor run**: not in "Tâches de synchronisation
ERP" nor its statistics, not told to the headoffice, and the schedule leaves it out even if its row is on (nobody could turn it off any more). A
connector that starts to read them declares the ability in its descriptor, and the job is back.

`ErpAbilities.connectorInEffect(env)` (none, emtop, happyness, parafendri, zen) is the value of `erp.connector`;
`hasConnector(env)` is true for any connector but none. A new ability is added there when the code needs it, never a test on
a connector name.

**Rule: the application never names a connector.** Outside the connector packages (`connector/<name>`, every project of
`connectors/`), no class imports a connector package or contains a connector's key prefix (`erp.emtop`,
`erp.happyness` and the old `erp.dynamicsnav`, `erp.navpospages`: what the descriptors declare), not even in a comment; since code cleanup step 7 not even the
check of `erp.connector` and (step 8) the refusal of the old lines, which read the descriptors. Since code cleanup step 6.3 Maven makes it true as well: the application takes
the connector projects at `runtime` scope, so a main class that names one does not compile, and a connector depends on
erp-api only. It uses `@ConditionalOnErpAbility(...)` or `ErpAbilities.has(env, ...)`; what a
connector's settings give the application goes through `ErpConnector` (the ids of deleted prices, the seller named on the
stores' invoices: `supplyInvoiceSellerName`, the connector's `invoices.seller-name`) or a port in `erp/api` that the
application implements (`StockPoints`, the head office's points de stock). **Guard test**: `erp/ConnectorNamesGuardTest`
scans every project's `src/main/java` and fails naming each offending line. Since code cleanup step 8 it also checks what a user can
read: no string literal outside the connectors (a message, a setting's description) names a connector, its old name or
NAV; it says "the ERP", or words it by the ability ("a connector that keeps points de stock"). No exception: the old name of the
catalogue state table is declared by its connector (`ErpConnectorDescriptor.oldCatalogueStateTable()`).

**Deletion sync** (`ErpDeletionSyncService`, job of the ERP Log): the `erp_external_id` of a deleted sales price or discount
is built by the connector in effect (`ErpConnector.deletedSalesPriceExternalId` / `deletedSalesDiscountExternalId`), the
way it built it at the import: `DynamicsNavConnector` through `DynamicsNavMapper`, the other connectors answer null (they
have no deletion log). The ids are pinned character for character by `ErpDeletionSyncServiceTest`.

### Catalogue engine (code cleanup step 3)

A connector is a thin part: which pages to call, the field names, the rows to `Erp*DTO`, its settings. The catalogue
logic is written once, in `core/erp/engine`, and exists with a connector that has the ability `HEAD_OFFICE_STOCK_POINTS`.

**The engine** (`core/erp/engine`):
- `CatalogueEngine` (was `NavPosPagesSync`): families, sub-families, items per point de stock, barcodes. It compares
  with the head office tables, waits for the families, applies in packets (each its own transaction, through
  `CatalogueImport`), keeps the barcode cursor by position and writes the summary of each run (`RunSummary` of
  `erp/api`, the format of the communications log). One items run and one barcode run at a time.
- `CatalogueJob` (was `NavPosPagesCatalogueJob`): the single job `SYNC_CATALOGUE` (`ErpCatalogueSync`).
- What the engine reads and writes at the head office: `HeadOfficeCatalogue` (`JpaHeadOfficeCatalogue`), `CatalogueState`
  (`JdbcCatalogueState`: the table `erp_catalogue_state`, `navpospages_state` up to 2.2.2 and renamed at the first
  start, see `head-office.md`, "State table"; the keys `items.run`, `items.pending`, `barcodes.cursor`, `needs-barcodes:`
  unchanged), `CatalogueImport` (`BootstrapCatalogueImport`, through `ErpItemBootstrapService`),
  `StockPoints` (`headoffice.service.HoStockPointRows`).

**What a connector gives** (`erp/api`):
- `ErpCatalogueSource`: `categories()` → `ErpCategories` (families and sub-families from one read),
  `items(locationCode)`, `barcodesAfter(position)`, `barcodesOfItems(itemCodes)`, `pageLabel(part)`, `pageUrl(part)`.
  Each read is an `ErpRead<T>`: the rows kept, how many were read, the rows left out by reason (the connector's own
  reasons, shown in the summary), and for barcodes the position of every row read.
- `ErpBarcodeRow`: an `ErpItemBarcodeDTO` (unchanged) with its position, a number the ERP gives each barcode row and
  that only grows (navpospages: `Entry_No`). The engine keeps the highest position of the same barcode and moves its
  cursor over every row read, left-out ones included.
- `ErpSyncWarningException` (`erp/api`): a run that waited or was refused. `ErpSynchronizationManager` logs it as one
  WARN line without a stack trace (3.7.0; any other failure: an ERROR line with its stack trace).
  `ErpStoreLocationMissingException` (3.7.0), a kind of it: the store's location (`DEFAULT_LOCATION`) not chosen, thrown
  by the ZEN and ParaFendri transfer reads, so that a screen reading live says "choose the store's location" instead
  of "the ERP could not be reached".
- Since code cleanup step 5 also in `erp/api`: `CatalogueSettings` (packet size, dry run, default VAT, given by the
  connector from its own keys), `CatalogueRun` (the result of one run) and `RunSummary` (the summary format, used by the
  engine and by a connector's own runs); `ErpInvoiceStart` (the General Setup `ERP_INVOICES_READ_AFTER`, answered by
  the engine's `HeadOfficeCatalogue`), `GeneralSetupValueCheck` (a check of a General Setup value on save),
  `ErpQuantities` (the decimals allowed in a quantity, the same as `utils.Quantities`), and `ErpConnectors`, which also
  answers whether the installation is a head office whose catalogue only comes from the ERP (asked of the application
  through `ErpConnectorResolver`, as the startup resolves the owners); `ErpStoreLocation` (the store's default location
  and its responsibility centre, answered by `ErpStoreLocationService`).

**navpospages today**: `NavPosPagesCatalogueSource` (the pages through `NavPosPagesMapper`),
`NavPosPagesCatalogueSettings` (`erp.happyness.packet-size`, `dry-run`, `default-vat`, unchanged),
`NavPosPagesConnector` (read-only answers; its four catalogue fetches answer none since step 5: the catalogue is
read by the single job, the four import jobs are refused on its head office), and its own thin parts:
`NavPosPagesInvoices` (the invoices page, FVV numbers by year, the seller name).

**How to add a connector** (code cleanup step 7: a connector declares itself):
1. A project `connectors/<name>/` (copy `connectors/happyness/pom.xml`, artifact `zsretail-connector-<name>`): of ours
   it depends on erp-api only. Its classes under `com.digithink.zsretail.connector.<name>`: its settings
   (`erp.<name>.*`), its `ErpConnector` (`@ConditionalOnErpConnector("<name>")`) and, for a head office's catalogue,
   an `ErpCatalogueSource` and a `CatalogueSettings`.
2. Its descriptor, a class implementing `ErpConnectorDescriptor` (its name, its abilities; no old or dead keys for a
   new connector), named in its `src/main/resources/META-INF/spring.factories`:
   `com.digithink.zsretail.erp.api.ErpConnectorDescriptor=com.digithink.zsretail.connector.<name>.<Name>ConnectorDescriptor`.
3. Two lines in `connectors/pom.xml`: `<module><name></module>` and its `<dependency>` (one line).

Nothing else changes: `erp.connector=<name>` is accepted, its abilities answer `ErpAbilities`, its beans are
chosen, the WARs carry it (they depend on `zsretail-connectors`), and the guards find it by its folder and its
descriptor (`ThirdConnectorTest` proves it with a connector that exists only in the tests). The two connectors of
before had other keys until code cleanup step 8: their descriptors give the old prefix (`erp.dynamicsnav`,
`erp.navpospages`), every key under it is refused naming its new name, and EMTOP's gives the NAV address of the startup
summary. A new connector has no old prefix.

**Item variants (ZEN, 3.1.0, step 3; `docs/variants-zen-analysis-2026-10-14.md`)**: an ERP may hand one item per
variant (code = ERP item number + `~` + variant code). `ErpItemDTO` carries 14 variant fields (`navItemNo`,
`variantCode`, `variantDescription`, `sizeCode`, `sizeDescription`, `sizeSortOrder`, `colorCode`, `colorDescription`,
`choiceCode`, `choiceDescription`, `seasonCode`, `divisionCode`, `categoryCode`, `sectionCode`) and `brand`.
`ErpItemBootstrapService` always writes the 14 fields (trimmed, blank as null; null for EMTOP and Happyness, which give
none) and writes `brand` only when the ERP gives one, so a brand typed by hand is never erased. The items run compares
the 14 fields (`erp/service/ItemVariant`) and the brand when given, so a size or colour change at the ERP is a change of
the item; the rows of the points de stock do not compare them. The engine's own copies of a head office item (an item
gone from every point, a point that answered no row) keep its variant fields and brand. The item name stays the ERP's
item description. Tests: `core/erp/engine/CatalogueEngineVariantsTest` (the real import over in-memory tables),
`JpaHeadOfficeCatalogueTest` (the items query on H2). The read-only page "NAV items" (step 11a, one line per NAV item
number): `docs/modules/head-office.md`, "NAV items".

**Catégories and sections (step 4)**: `ErpCategories` gives, from the same categories page, the catégories (above the
families, table `item_category`) and the sections (below the sub-families, table `item_section`); an ERP that has none
uses the 2-argument constructor (empty reads). The job `SYNC_CATALOGUE` runs, in order: categories, families,
sub-families, sections, items, barcodes. The two new parts are handed like the families (one packet per run, compared
by code on name, description, ERP id, parent code, and display order and active when the ERP gives them); they never
wait and nothing waits for them. An empty read is 0 read, 0 changed, nothing imported, no warning. A family keeps its
catégorie by code (`item_family.category_code`, written and compared only when the ERP gives one); a section keeps its
sub-family by code; an item keeps its catégorie and section by code and is never held back for them. Not sent to the
stores yet. Tests: `core/erp/engine/CatalogueCategoriesTest`; the families and sub-families of an ERP without
catégories (Happyness) are summarised as before (`CatalogueEngineTest.catalogueJobOneRun`, network-tests). Each part
reads the categories page: two more reads of that small page per run.

**Clearance of a point de stock row (step 5)**: `ErpItemDTO.clearance` / `clearancePrice` are the values of the point
read; `StockPoints.Row` carries them (`ho_stock_point_item.clearance`, `clearance_price`, written and read by
`HoStockPointRows`; a null column, a row written before 3.1.0, is false). The row compare adds the flag (null = false on
both sides) and the clearance price at 3 decimals (null = no price): the rows of an ERP without clearance (Happyness) do
not change. The item does not compare them. Tests: `CatalogueClearanceTest` (core), `HoStockPointRowsTest` (H2),
`StockPointFilterQueryTest` (3.1.1, the Item cards point price; `HoStockPointItemsServiceTest` retired with its page).

**Page read retry (2026-10-17)**: every page the catalogue engine reads (categories, the items of a point, whole or
since its checkpoint, the barcodes after the cursor or of some items) goes through `RetryingCatalogueSource`, for every
connector: a read that fails on an I/O error or a timeout (an `IOException` among its causes: VPN drop, connection
refused, connect or read timeout) is read again once 5 s later with one WARN line (`ERP catalogue: reading the page
barCodes after 1792170044207 failed (ConnectTimeoutException: ...), retry in 5 s (1/1)`); a second failure fails the
step as before. The same page is asked again: no cursor or checkpoint moves before a read succeeds, and a read that
succeeds on the retry records no failed read. Another failure (an answer refused) is not retried. The connectors
keep the I/O error as the cause of their read exception: ZEN (`ZenReadException`) and Happyness
(`NavPosPagesReadException`, `NavPosPagesReadRetryTest` in network-tests: the real client, a connect timeout read
again). EMTOP has no catalogue source (`HEAD_OFFICE_STOCK_POINTS` not declared): its catalogue does not go through the engine, so no retry there.
Tests: `CatalogueReadRetryTest`, `NavPosPagesReadRetryTest`.

**Item images (3.1.1)**: the job's last part, `images`, after the barcodes, whenever the items part ran
(`core/erp/engine/ItemImagesEngine`). A connector that reads images says so (`ErpCatalogueSource.readsItemImages()`,
false by default: the part is skipped, `"skipped": "not configured"`, no warning; EMTOP and Happyness keep the default)
and answers `itemImages(navItemNos)` (at most `ITEM_IMAGES_PER_CALL` = 100 per call), each an `ErpItemImagesDTO
{navItemNo, urls}` (the addresses in order, the first the main one; empty: the item has none).
- Which items: every run asks the NAV item numbers of the items the items part handed in that run
  (`CatalogueEngine.changedNavItemNos()`; none changed: no call). A **full run** asks every NAV item number of the head
  office instead (`HeadOfficeImages.navItemNos()`), at most once per 24 h (`FULL_EVERY`, no setting): the first run (no
  `images.since` in `erp_catalogue_state`), then the first run 24 h or more after the last full one that succeeded; it
  catches a picture replaced on ZEN's side for an item NAV did not change. `images.since` = the start of the last full
  run, written once every call of it succeeded, never in a dry run; a failed full run is full again at the next run. No
  "changed since" read: ZEN's `updatedAt` filter answers the whole catalogue whatever the window (2026-10-28). An I/O
  failure is read again once (`RetryingCatalogueSource`). To make the next run full, delete the `images.since` row.
- Applied per call (`JpaHeadOfficeImages`, one transaction): every variant of the NAV item (`item.nav_item_no`) gets the
  addresses as `item_image` rows, source URL, the first `is_main`, `sort_order` 0, 1...; a variant already right is left
  as it is; an empty list removes its URL rows; its FILE rows are never touched; an item not answered keeps its rows; an
  address longer than `item_image.path` (1,000) is left out (`urlsTooLong`); a NAV item number the head office has not
  is counted (`unknown`). The variants written are recorded for the stores (`CatalogueHeadOfficeHooks.afterImport`,
  ITEM): their copies go down again with their images (`head-office.md`, "Item images").
- Summary of the part (in the job's one communications log row): `source`, `mode` (full / changes), `lastFull`,
  `asked`, `calls`, `answered`, `itemsChanged`, `itemsEqual`, `itemsCleared`, `notAnswered`, `unknown`, `durationMs`. **A failure never fails the job**: the part's `error`, the run a WARNING "Images failed (the catalogue
  is saved, the next run asks again): ...", the parts before it saved, `images.since` unmoved.
- Tests: `ItemImagesEngineTest`, `JpaHeadOfficeImagesTest` (H2), `CatalogueJobImagesTest` (core).

**Items step speed (2026-10-17)**: the engine hands the import only the rows it found new, changed or gone (every
field compared: the item fields, `ItemVariant`, the brand when given); an equal row is read, never written. The import
(`ErpItemBootstrapService.importItems`) reads a packet's items in one query by ERP id (`findByErpExternalIdIn`) and one
by code, and the families and sub-families once per packet, instead of up to five SELECTs per row (each one scanned
`item`, which has no index on `erp_external_id`, and auto-flushed the packet); its writes and those of
`HoStockPointRows.write` go by JDBC batches of 100 (`Session.setJdbcBatchSize`, that transaction only; new rows still
one by one, IDENTITY). Indexes (2026-10-17, db/3.1.0/update.sql, re-runnable; also `` on the entities):
`ix_item_erp_external_id` (`item.erp_external_id`) and `ix_item_barcode_erp_external_id`
(`item_barcode.erp_external_id`), the ERP id lookups of the item and barcode imports; **to run by hand on existing
databases** (the two `CREATE INDEX` statements after `ix_item_barcode` in the script). Log: `ERP catalogue items: N rows read, E equal, ... written in T ms` per step, `ERP items
import: ...` per packet. The run of 17/10 (846 s, 21,086 changed) was a real change: the first run after the
variant description was built by the connector, before the 3.1.0 UPDATE. Test: `ErpItemImportLookupsTest`.

**Barcodes step speed (3.1.1, 2026-11-01)**: `importItemBarcodes` ran three lookups per row (item by ERP id then by
code, barcode by ERP id then by value), each auto-flushing a session that grew with the packet: quadratic, 13,165
ParaFendri barcodes ran more than 27 minutes in one transaction. It now takes the packet by windows of 1,000 rows
(`IN_CHUNK`): per window, four reads (`ItemRepository.findByErpExternalIdIn` / `findByItemCodeIn`,
`ItemBarcodeRepository.findByErpExternalIdIn` / `findByBarcodeIn`, both with their item joined), the rows in memory
with the same rules (ERP id before value; the primary flag only when
given; a later row of the same barcode finds the one just saved, and a barcode whose value changed is no longer found
by its old one), the writes by JDBC batches of 100, then a flush and a clear, so each window's session holds only its
own rows (a clear every 100 rows would make each later update of an already-read barcode a SELECT by `merge`). The
lookup keys compare as SQL Server's collation does (case and trailing spaces ignored), so a barcode the per-row query
found is found here too. Log: `ERP item barcodes import: N rows handed, W written (C new, U updated) in T ms`. Test:
`ErpBarcodeImportLookupsTest` (2,000 rows: 8 reads).

**Barcodes import, one row per import (3.7.0, 2026-12-10)**: a first run of a ZEN own store read `barCodes` whole
(company-wide) and wrote about 172,000 WARNING rows "Skipping item barcode because parent item ... not found", one per
barcode of an item the store does not hold, each of 0 ms. `importItemBarcodes` now writes **one row per call** in the
communications log, operation `IMPORT_ITEM_BARCODES`: WARNING when a row was left out, else SUCCESS; its start and end
those of the import; its response the counts as JSON (`ErpItemBootstrapService.BarcodeImportCounts`: `read` (the rows
handed, an empty slot not counted), `saved`, `created`, `updated`, `skippedItemNotInStore`, `skippedEmptyBarcode`,
`message`); its message, on a WARNING only (the page shows the message as an error), `Barcodes: 172,000 read, 1,240
saved (310 new), 170,760 skipped: item not in this store, 0 skipped: empty barcode`. The barcodes left out are only in
the application log, one WARN line per window of 1,000 rows (`ERP item barcodes import, rows 1 to 1000: N left out, item
not in this store (item:barcode) [...]; M left out, empty barcode (item:ERP id) [...]`). An empty packet writes no
row. One row per call: the job's barcodes part is one call; the head office's catalogue engine
(`BootstrapCatalogueImport`) calls it once per packet, so one row per packet there. The tracking level applies as to
every row (SUCCESS kept only at `ALL`). The other imports (items, families, ...) keep their WARNING row per row left out.
Tests: `ErpBarcodeImportLookupsTest` (`warnings`, `nothingSkipped`, `everythingSkipped`, `emptyPacket`).

**Clearance price at the till (2026-10-17, reverses step 11b's "no price logic")**: one rule,
`headoffice/service/StockPointPrice.sellingPrice` / `clearanceApplies`: a row with clearance true and a clearance price
above 0 sells at its clearance price, any other row (clearance false or null, a price null or 0) at its own price. Both
are before VAT, the item's VAT applies. The head office applies it where it decides a store's price,
`HoCatalogueService.pointCopy`: the item copy's `unitPrice` is the clearance price, with `clearance` true and
`publicPrice` (the row's price) for the till's display; null both otherwise. The store sells what it receives (scan,
tiles, cart, ticket, price lookup: all from `item.unitPrice`, no store rule); returns and reprints use the prices of
the sale line. The store keeps the two values in `item.clearance` and `item.public_price` (written by the copies down
only; a store's own price still wins, and keeps the till's struck price and badge, test log I-33). A change of clearance or clearance price is a row change (`differs`), and
`HoStockPointRows.write` hands every written row to `stockPointRowsChanged`: the stores of the point receive the item
again. The head office pages read the same rule: `StockPointItemDTO` and `NavItemVariantsDTO.PointPrice` give
`clearanceApplies` and `sellingPrice`. EMTOP and Happyness rows have no clearance: unchanged. Items already at a store
are sent again only on a row change or a change of the store's point (none at the upgrade). Tests:
`StockPointPriceTest`, `HoStockPointCatalogueTest` (clearance), `HoStockPointRowsTest`
(`clearanceChangeRecordedForTheStores`), `StockPointFilterQueryTest.pointPrice` (3.1.1), store `ClearanceAtTheTillTest`,
network-tests `ClearanceRoundTripTest`.

**Items run of changes only (step 6)**: a connector whose `ErpCatalogueSource.readsChangesOnly()` is true (ZEN) is read
per point de stock from its checkpoint: `items(location, since)`, the connector filtering `lastModifiedAt ge since`;
since is null on the first run (a whole read). Happyness and EMTOP (false) run the whole read exactly as before
(`CatalogueEngine.readAndApplyItems` branches to `readAndApplyChanges` only for such a connector).
- Checkpoint: `erp_catalogue_state`, key `items.since:<point id>`, ISO time with offset = the highest `lastModifiedAt`
  of the rows the point answered (never earlier than the one it had), written once all the point's rows are applied;
  kept when the point failed, answered no row or no dated row, and in a dry run. `CatalogueEngine.checkpoint(pointId)`,
  `resetCheckpoint(pointId)` (the next run of that point is a whole read; no screen yet).
- Nothing is deactivated by absence. A row answered inactive makes its row inactive; an item is active when one of its
  rows in the active points is (answered, else stored): its last active row answered inactive makes it inactive, an
  answered active row active again. The rows at the checkpoint itself come back (ge) and compare unchanged.
- The codes answered are handled in packets of packet-size: only the stored rows of a packet's codes are loaded
  (`StockPoints.rows(pointId, codes)`, an `IN` query in `HoStockPointRows`), then the packet's items, then its rows of
  each point. A failed packet of items ends the run; a point whose rows fail stops (checkpoint kept), the others go on,
  the run ends in error. A point answering no row is a success.
- Summary: `changesOnly`, and per point `since`, `read`, `maxSeen`, `new`, `changed`, `deactivated`, `written`,
  `checkpoint`, `checkpointWritten` (`failed` when it failed). Tests: `CatalogueChangesOnlyTest` (core),
  `HoStockPointRowsTest.readsTheRowsOfSomeCodes` (H2).

Tests: `core/erp/engine/CatalogueEngineTest` (the engine and the job, fed page rows of navpospages through its adapter,
`NavPosPagesFixture`), `NavPosPagesInvoicesTest`, `NavPosPagesCatalogueSourceTest`.

**Guard of the connector packages** (`erp/ConnectorDependenciesGuardTest`): a class of `connector/happyness` or
`connector/emtop` may use erp-api (as `ProjectSortingGuardTest` sorts it: `erp/api` with `erp/api/dto`, the project
erp-api since code cleanup step 6.2; not the two admin views of `erp/dto`, in core since step 6.4 as `core/erp/dto`), its own package, the JDK and
libraries. What would break the rule goes on an allow-list
inside the test, each line with its reason (an entry nothing uses any more fails too); empty since code cleanup step
5.8e (navpospages untied at 5.8c, dynamicsnav at 5.8d).

## ZEN's connector (`erp.zen`, item variants, 3.1.0, step 8)

Project `connectors/zen` (`com.digithink.zsretail.connector.zen`), built like `connectors/happyness`: its descriptor
(`ZenConnectorDescriptor`, abilities `HEAD_OFFICE_STOCK_POINTS` and, step 9, `SUPPLY_INVOICES`), its settings
(`ZenProperties`, checked by `ZenStartupCheck`; keys in `docs/deployment-modes.md`), an NTLM client refusing anything but
GET (`ZenConfig`, `ZenRestClient`, following `@odata.nextLink`), the mapper (`ZenMapper`), the source the engine reads
(`ZenCatalogueSource`, `readsChangesOnly()` true), the engine's settings and a read-only `ErpConnector` (`ZenConnector`).
- Pages of ZEN's custom API (`<base-url>/api/sat/zsretail/v1.0/companies(<id>)/`, the id `erp.zen.company-id` or looked up once by the company's name `erp.zen.company`, step 10): `stockPoints`, read per location
  with `$filter=locationCode eq '<code>'` and, from a checkpoint, `and lastModifiedDateTime ge <time in UTC>`, no
  `$select` (the fields not used are ignored);
  `itemCategories`; the barcodes, ZEN's page `barCodes` (step 12a, by default; a page may be given as a whole address).
- Items: one per row, code `itemNo~variantCode` (`itemNo` alone without a variant); name and description the
  `itemDescription`; the 14 variant fields (blank as null), except the variant description, which the mapper builds:
  `sizeDescription`, `colorDescription`, trimmed, the blank ones left out, joined with " / "
  ("Taille Standard / VERT PISTACHE"; "" when none, stored null as every blank variant field). **The choice, first or second,
  is never written** (3.13.0; 3.12.0 left out the first one only). `choiceCode` and `choiceDescription` stay on the item
  (the item card's column and filter); a variant with a choice only, no size and no colour, has no description: its
  name alone is shown (its code in the variant lists). The items saved before: `db/3.13.0/update.sql`, section
  `zen-choice` (after `zen-first-choice` of 3.12.0), a headoffice before its stores; an order already sent keeps its line's text. NAV's
  `variantDescription` is not read: on ZEN's platform it is always the item description. A change of one of the three
  descriptions is a change of the item (the engine compares `variantDescription` with the other variant fields).
  `db/3.1.0/update.sql` had rebuilt (with the first choice) `item.variant_description` the same way for the items with a `nav_item_no`; brand `brandCode`; family and sub-family `familyCode`,
  `subFamilyCode`; the price `unitPrice` (before VAT), 0 or none inactive (noted "null or zero unitPrice");
  `itemBlocked`, `variantBlocked` or `stockPointBlocked` true inactive, each noted under its name (absent: not
  blocked; the engine keeps an item active while one of its rows is); VAT `vatPercent` (rounded to a whole number,
  noted when it was not one), absent `default-vat`; `lastModifiedAt` from `lastModifiedDateTime` (NAV's 0001-01-01:
  none); the location's `clearance` (absent: false) and clearance price `clearancePriceExclVAT` (before VAT). The rows of
  another location, a blank `itemNo`, a `~` in `itemNo` or `variantCode`, the same item and variant twice are left out.
  Not used: `barCode` (the barcodes page is read), `stockPointDescription`, `itemCategoryCode`, `baseUnitOfMeasure`,
  `brandDescription`, `clothingStyleCode`, `cutCode`, `noOfPieces`.
- Prices with VAT (the page of 2026-10-24): `publicPrice` and `clearancePrice` are `unitPrice` and
  `clearancePriceExclVAT` × (1 + `vatPercent` / 100) at 3 decimals (all 100 rows of ZEN's sample). They are never read
  as a price (the till adds the VAT to the price it receives); a check only: a pair that does not agree is noted
  ("publicPrice inconsistent with unitPrice × VAT", "clearancePrice inconsistent with clearancePriceExclVAT × VAT"), the
  data untouched, both above 0 only. The page before had only the prices with VAT, read as before VAT (a till sold
  19.50 × 1.19 = 23.205): a row with `publicPrice` but no `unitPrice` fails the read of its location
  (`ZenCatalogueSource.NO_UNIT_PRICE`, "zen: stockPoints has no unitPrice: update the page"; the point's read failed,
  nothing applied, its checkpoint kept). ZEN's prices before VAT have 5 decimals (16.38655): `item.unit_price` and
  `ho_stock_point_item.unit_price` are float, `ho_stock_point_item.clearance_price` is `numeric(18,5)` since then (at 3
  decimals a price like 16.38655 would sell at 19.501; `db/3.1.0/update.sql` widens a column made with 3), the engine compares
  a clearance price at 5 decimals (`CatalogueEngine.samePrice`). **Deploying it on a head office that already read
  ZEN's rows**: the read is incremental, so the rows NAV does not change again keep the price with VAT as their price.
  Reset every point's checkpoint (the `items.since:<point id>` keys of `erp_catalogue_state`): the next run is a whole
  read, the prices change, the stores receive their items again.
- The tree by `indentation`: 0 catégories, 1 families (`categoryExternalId` = the parent when it is a catégorie), 2
  sub-families (left out when the parent is not a family of the read), 3 sections (left out when the parent is not a
  sub-family of the read); display order `presentationOrder`.
- Barcodes (step 12a, page `barCodes`: `id`, `itemNo`, `variantCode`, `barCode`, `lastModifiedDateTime`, with
  `$select`): the item is `itemNo~variantCode`; a blank `barCode` or `itemNo`, a date not readable, left out. Every row
  is kept whatever its `unitOfMeasureCode` (a question for ZEN). The engine's position is `lastModifiedDateTime` in
  epoch milliseconds (rounded down; NAV's empty date, a date before 1970 or not readable: 1): cursor 0 reads with no
  filter, after it `$filter=lastModifiedDateTime gt <cursor in UTC>`, `$orderby=lastModifiedDateTime`, `$top`
  `barcode-page-size`. A full page is completed with every row of its last time (`eq P`; position 1: `lt 1970`; next
  links followed, the same `id` once), so a page never ends in the middle of a time: the engine's guard "rows at or
  below the cursor" never fires, an empty answer is caught up, a time bigger than a page is read whole. Never a time
  computed from the cursor (+ 1 ms, a half-open range): NAV keeps these dates in SQL `datetime` (ticks of 1/300 s,
  `.000 .003 .007`) and SQL rounds a time it is given to a tick (`ge .208` is `ge .207`); `gt` and `eq` on a time NAV
  gave land on its own tick (step 12a follow-up). A barcode
  changed in NAV is read again (its new date). Those of new items are read by `itemNo eq 'A' or itemNo eq 'B'`
  (`ZenRestClient.barcodesOfItemsFilter`: the itemNo of each code, the part before its first `~`, each once, in the
  order of the codes, quotes doubled), 20 codes per GET; `ZenCatalogueSource.barcodesOfItems` keeps the codes asked,
  a row of another variant left out (counted `variant not asked` in the run's summary). 3.7.0 fix: the filter was
  `(itemNo eq '..' and variantCode eq '..') or ...`; Business Central (ZEN's own-stores head office, BC 28) refuses an
  `or` between different fields with HTTP 501 "The OData filter expression is not supported", and SYNC_CATALOGUE
  failed in its barcodes part. The answer now holds every variant of these items.
- Supply invoices (step 9): on ZEN's second custom API, `api/sat/franchise/v1.0`, page `salesInvoices` under the same
  `companies(<id>)` (NAV's OData V4 page `SalesInvoice` until 2026-10-25), the same client; `ZenInvoices`, a copy of Happyness's invoice read (by year
  prefix after the head office's highest number), only the invoices of the stores' ERP customer numbers
  (`ErpInvoiceCustomers`, erp-api, given by the head office's `HoErpInvoiceCustomers`). Details in `head-office.md`,
  "Invoices from the ERP, ZEN".
- Item images (3.1.1): ZEN's **products API**, outside NAV (`ZenProductsClient`): `erp.zen.products.url` (e.g.
  `https://api-zentral.zen.com.tn/api/products/advanced-search-zs`) and `erp.zen.products.api-key` (header
  `X-Api-Key`, a secret: the machine file only), both or neither (`ZenStartupCheck`; neither: no images). A POST that
  reads: `{"skus": [<NAV item numbers>]}` alone, which filters exactly; **never `updatedAt`**: on ZEN's side any window
  answers the whole catalogue (10,893 products, 3.3 MB, checked 2026-10-28) and overrides `skus`. The answer
  `{"data": [{sku, title, onSell, onSellB2b, dateActiveB2C, dateActiveB2B, frontImg, detailsImg}]}`, flat, one row
  per item (no image per variant or colour). Each product: `sku` (= `nav_item_no`), `frontImg` (the main image) then
  `detailsImg`, blank ones left out (none: the item's URL images removed); the other fields are not used. The reader
  also takes a plain list or a list under `products`, `items`, `results` or `value`. Its own RestTemplate:
  **no NAV login** (the NTLM one answers any host that asks), the connector's two timeouts, a guard letting only a POST
  to that exact address leave (`ZenProductsClient.PostOnlyTo`); no proxy (the head office needs outbound HTTPS to the
  API). A refusal: "zen: reading the products API failed: HTTP <status> (<url>): <body>", never the key.
  Tests: `ZenProductsClientTest` (the sample `products.json` has the live answer's shape; the values of its first
  product are those of ZEN's email of 2026-10-27).
- Tests: `ZenMapperTest` (on the two samples of the API in `connectors/zen/src/test/resources/zen`),
  `ZenRestClientTest`, `ZenCatalogueSourceTest` (in the project); step 9: `ZenMapperInvoicesTest` (the sample
  `salesInvoices.json`), `ZenInvoiceClientTest`, `ZenInvoicesTest`; `ZenBarcodeCursorTest` (the engine's barcode cursor on
  a fake `barCodes` page), `ZenStartupCheckTest`, the pinned lists of
  `ErpConnectorTest`, `OutsideFileUpgradeTest`, `ThirdConnectorTest`, `ErpAbilitiesTest`, `ErpAbilityBeansTest`
  (network-tests). `ConnectorNamesGuardTest` takes a connector's name as a whole word (no letter or digit around it).

### ZEN own stores (3.7.0, step Z1: the installation)

ZEN's own stores (not the franchise stores) work as a ParaFendri store: the store talks to ZEN's Business Central
(extension "ZS Retail Textile", the same API `api/sat/zsretail/v1.0`), with the ZEN head office above. Decision: no
code shared with ParaFendri; what ZEN needs is copied from `connectors/parafendri` into `connectors/zen` and adapted
(variants), never a ParaFendri file touched. Steps Z2 to Z10 add the calls to Business Central, one API per step.
- Installation: `ZenStartupCheck` accepts two, the franchise head office (catalogue only from the ERP) and a ZEN own
  store, a store whose catalogue, customers and supply come from the ERP (`ErpConnectors.isErpStore`, answered by core's
  `NodeOwnership.isErpStoreSet`); any other one stops the start (`ZenStartupCheck.WRONG_INSTALLATION`). The model:
  `configs/customers/zen-own-store.properties` (promotions and loyalty the head office's).
- Abilities: `WHOLE_TICKET_EXPORT`, `TRANSFER_RECEPTION`, `LOCATION_STOCK` added to `ZenConnectorDescriptor`. On the
  franchise head office they change nothing: the export jobs are never run there (`HeadOfficeErpJobs`, a new database
  seeds `EXPORT_RETURNS` / `EXPORT_SESSIONS` disabled instead of enabled, both switched off at each start anyway), the
  invoice-now flag of `/config` is a store's, `transferreception.enabled` and `locationstock.enabled` stop a head office.
  The franchise stores run with `erp.connector=none`. Until Z4 (tickets), Z8 (stock levels) and Z9 (transfers) a ZEN own
  store's exports answer the connector's failure (read only): no store is to be installed before.
- The franchise head office's beans stay there only (`ZenHeadOfficeCondition`, as ParaFendri's): `ZenCatalogueSource`,
  `ZenCatalogueSettings`, `ZenInvoices` (it needs the head office's catalogue, `ErpInvoiceStart`, absent on a store)
  and `ZenInvoiceSettingCheck`; `ZenConnector` takes the invoices when present (none on a store: no invoices).
- Keys of a store (`docs/config/reference-store.properties`): `base-url`, `company` or `company-id`, `domain`,
  `username`, `password`, `default-vat` (required, as on the head office), the two timeouts. The API path and the page
  names are the connector's defaults, never in a store's file; the rest is the head office's (`ReferenceConfigFilesTest`
  `NOT_FOR_STORE`). A timeout written blank (`key=`) is its default (`ZenProperties`: it stopped the start before, on the
  head office too).

### ZEN own stores, steps Z2 and Z3 (3.7.0): the reads

Every read of a ZEN own store, GET only, copied from `ParafendriConnector` / `ParafendriRestClient` /
`ParafendriMapper` into `connectors/zen` and adapted (no ParaFendri file touched). `sync/ZenStoreReads` holds them,
a bean of the own store only (`ZenStoreCondition`, `ErpConnectors.isErpStore`); `ZenConnector` takes it when present.
On the franchise head office it is absent and the connector's catalogue, location and customer fetches answer none,
as before (its catalogue is the engine's, `ZenCatalogueSource`, unchanged).
- Locations (`fetchLocations`): `locations?$select=code,name,customerNo,lastModifiedDateTime`, always whole (the core
  keeps no checkpoint for them); a blank code or the same code twice left out; none marked default: the admin picks the
  store's own (General Setup `DEFAULT_LOCATION`), as on a ParaFendri store.
- Customer (`fetchCustomers`): one row, the account of the store's location: its `customerNo` from
  `locations?$filter=code eq 'X'` (the API's "Client ZS Retail du magasin"; ParaFendri reads it from one `stockPoints`
  row, `$top=1`: the same value, the page the API gives it on), then `customers?$filter=number eq 'X'`; Business
  Central refusing the filter (400 "is not filterable"), the page read whole and that number kept. Blocked (`Ship`,
  `Invoice`, `All`): not active. No `DEFAULT_LOCATION`, a location not in `locations` or without `customerNo`: no row,
  one WARN. The till's default customer is set by hand, as on a ParaFendri store.
- Catalogue, the job IMPORT_CATALOGUE (core's `ImportCatalogueJob`, unchanged): the four levels from `itemCategories`
  read whole (`ZenMapper.categories`, as the head office); the items of the store's location (3.7.0: of its reference,
  see "One reference point de stock"; `DEFAULT_LOCATION`, none:
  a warning) from `stockPoints?$filter=locationCode eq 'X' [and lastModifiedDateTime ge <checkpoint, UTC>]`, mapped by
  `ZenMapper.items` as on the head office (codes `itemNo~variantCode`, a `~` in either part refused, prices before VAT,
  `vatPercent` or `default-vat`, a price of 0 or one of the three blocked flags: inactive); a row of the old page
  (`publicPrice` without `unitPrice`) fails the read (`ZenCatalogueSource.NO_UNIT_PRICE`). The barcodes: `barCodes`
  from the checkpoint (`lastModifiedDateTime ge`), plus every barcode of the items the items part got from its own
  checkpoint (20 codes per GET, by `itemNo` only as on the head office: the answer holds every variant of these items,
  kept; the import puts each on its own variant or leaves it out, item not in this store), a row read twice kept once;
  `ZenMapper.barcodes` (the head office's rule, one helper shared with `barcodeRows`), each with its date for the
  checkpoint.
- Clearance, the head office's rule (`StockPointPrice`): a row in clearance with a clearance price above 0 sells at
  `clearancePriceExclVAT`, the public price (`unitPrice`) in `ErpItemDTO.publicPrice` (`ZenStoreReads.sellAtClearance`).
  The store's import (`ErpItemBootstrapService.applyClearance`) then sets `item.clearance` and `item.public_price` as a
  franchise store's copy does (the till strikes the public price; loyalty's clearance rule applies); an item in
  clearance that comes back without `publicPrice` leaves it. Only a ZEN own store's reads set `publicPrice`: the
  head office's engine never does, and no other installation has an item in clearance through this import.
- Images: not on a ZEN own store yet. `ItemImagesEngine` runs in the head office's catalogue job only, on head office
  beans (`HeadOfficeImages`, `CatalogueState`, the source's `itemImages`); a store would need its own images writer
  for `item_image`, its state (`images.since`) and an images hook in `ImportCatalogueJob` (or a new `ErpConnector`
  method), more than a small change. The other way: the head office sends `item_image` down to the own stores (their
  item codes are the head office's).
- No new key: the pages `locations` and `customers` are the connector's names (`ZenRestClient`).

### ZEN own stores, steps Z4 and Z5 (3.7.0): tickets and invoices

The first writes of a ZEN own store, copied from ParaFendri's (`ParafendriConnector.pushTicket` / `requestInvoice`,
its client and mapper) into `connectors/zen` and adapted (no ParaFendri file touched). `sync/ZenStoreSales` holds them,
a bean of the own store only (`ZenStoreCondition`); `ZenConnector` takes it when present. On the franchise head office
it is absent: `pushTicket` answers a failure and `requestInvoice` "not supported", nothing sent, as before.
- The guard (`ZenConfig.GetOnly`): on a ZEN own store only (`ErpConnectors.isErpStore`), a POST to `salesOrders` and
  to `shipAndInvoice` and a PATCH of `salesOrders(<guid>)`, no query; every other write refused before it leaves. The
  franchise head office's guard is unchanged (GET, and the stores' orders' POST to `commandesVente`). The startup line
  says `(GET; POST salesOrders, shipAndInvoice; PATCH salesOrders(id))` on an own store (steps Z6 and Z7 add
  `salesReturnOrders, posClosings` to the POSTs), `(read only, GET)` elsewhere.
  Every call goes through `ErpCallRecorder` (the communications log), as before.
- A ticket (`pushTicket`, the jobs' export and "invoice now"): looked up first by `salesOrders?$filter=ticketNo eq 'X'`
  (Business Central creates a ticket it already has with the status Double: the lookup avoids it); found, the order's
  number is answered with `alreadyInErp(amountIncludingVAT)`, nothing posted (core's "already in the ERP with a
  different amount" rule applies). Business Central refusing the filter: posted anyway, one warning
  (`ZenStoreSales.NO_DOUBLE_GUARD`). Then one POST `salesOrders`, header and lines together (`ZenMapper.salesOrder`,
  ParaFendri's body): the customer is the store location's `customerNo` (Z2), `pricesIncludingVAT: false` sent
  explicitly (the API's default is the customer's), prices without VAT, a discount as `lineDiscountPercent` (5
  decimals) and the ticket's reduction as `invoiceDiscountPercent`, the tax stamp as ParaFendri's; an invoice ticket
  carries `billToName` and `vatRegistrationNo`. Each line's code is cut at its first `~` (`ZenMapper.itemParts`, the
  reverse of `itemCode`): `itemNo` and `variantCode`; no `~` (the tax stamp, an item without variant): no
  `variantCode` sent. A failure keeps its kind (`ZenReadException.getFailure`): refused (an HTTP status), not reachable
  (no connection), no answer (sent, no answer in time: the next run's lookup finds it before posting again).
- 3.13.1, as ParaFendri's (its own copy in `ZenMapper`, no key): the header of a ticket and of a return carries
  `promotionNo` (the promotion on the whole ticket) and `conventionNo` (the ticket's convention), left out of the body
  without one; a code longer than 20 characters (`ZenMapper.CODE_MAX`) is left out, **on the lines too** (`""`), with one
  warning per code and per run (`ZenMapper.codeTooLong`), the ticket sent as usual. **Install it only when ZEN's BC has the
  two fields** (`docs/deploy-note.md`, "Upgrade from 3.13.0 to 3.13.1"). Tests: `ZenHeaderCodesTest`, `ZenStoreSalesTest`,
  `ZenStoreReturnsClosingsTest`.
- An invoice (`requestInvoice`, "invoice now" and the PDF re-fetch): looked up first in
  `salesInvoices?$filter=orderNo eq 'X'` (the API keeps no shipAndInvoice request): found, it is answered with its PDF,
  nothing posted. Else the order's invoice fields as ParaFendri's (read by number; lacking the asked `vatRegistrationNo`
  / `billToName`: PATCH `salesOrders(id)`, `If-Match` its etag, else `*`, then read again; not kept: refused), then one
  POST `shipAndInvoice {orderNo}`. No answer in time: `salesInvoices` read once more; the invoice there: invoiced; else
  the failure (the next try looks it up first). A 201 with `pdfError` (Business Central could not make the PDF): the
  invoice is done, without its PDF, the message says so (`... invoice done but its PDF is missing: Business Central could
  not make it (<pdfError>)`); the PDF re-fetch asks again later through the lookup.
- Timeouts: the jobs use the connector's two keys; "invoice now" (`ErpQuickCalls`) a second template of 5 s / 30 s
  (`ZenConfig.QUICK_REST_TEMPLATE`), as ParaFendri's.
- No new key.

### ZEN own stores, steps Z6 and Z7 (3.7.0): returns and closings

A ZEN own store's returns and cash sessions, copied from ParaFendri's (`ParafendriConnector.pushReturn` /
`pushClosing`, its client and mapper) into `connectors/zen` and adapted (no ParaFendri file touched), in
`sync/ZenStoreSales` (own store only). The store's export services already send them whole (`ErpAbility.
WHOLE_TICKET_EXPORT`: `ReturnExportService.pushReturn`, `SessionExportService.exportWholeSession`); nothing changed in
core or the store. On the franchise head office (no `ZenStoreSales`) `pushReturn` and `pushClosing` stay "not
supported", nothing sent. The guard allows two more POSTs on an own store only: `salesReturnOrders` and `posClosings`
(no query; no PATCH of either, no payment sent alone to `posClosings(id)/payments`). Every call is in the
communications log (`ErpCallRecorder`).
- A return (`pushReturn`): its ticketNo in Business Central is the store's code, `-` and the return number
  (`MAG01-RET-202612-000001`, at most 30 characters, else nothing sent). Looked up first by
  `salesReturnOrders?$filter=ticketNo eq 'X'`: a row of another location is never this store's, a row not in Double
  comes first; found, its number answers with `alreadyInErp(amountIncludingVAT)` (core's "different amount" rule),
  nothing posted. The filter refused: posted anyway, one warning (`ZenStoreSales.NO_RETURN_DOUBLE_GUARD`). Then one
  POST, header and lines (`ZenMapper.salesReturnOrder`, ParaFendri's body): `originalTicketNo` the sale's number (the
  ticketNo it was posted with), the store's customer and location, the return's date, `fenceNo` its session,
  `ticketAmount` the amount refunded, the sale's ticket-wide reduction as `invoiceDiscountPercent` / `discountPercent`
  ((1 − refunded / the lines' TTC) × 100). ZEN's differences: `pricesIncludingVAT: false`; each line's code cut by
  `ZenMapper.itemParts` into `itemNo` and `variantCode` (no `~`: no `variantCode`); `returnReasonCode` never sent.
  3.13.1: the header's `promotionNo` and `conventionNo`, the original ticket's (below).
  Answered Double: a success with that number, never posted again, one warning (`ZenStoreSales.doubleWarning`).
- A closing (`pushClosing`): copied as is (the ZEN document gives ParaFendri v1.2's fields). Looked up first by
  `posClosings?$filter=locationCode eq 'L' and fenceNo eq 'F'`; found: a success, its `receiptsAmount` and
  `receiptCount` compared by core with the payments sent, nothing posted. The filter refused: posted, one warning
  (`NO_CLOSING_DOUBLE_GUARD`). Then one POST with its payments, all or nothing; Business Central's 400 "déjà été
  reçue" (a closing sent again after a lost answer) is a success. The reference kept is the session number. The body
  (`ZenMapper.closing`): the totals, `cashedReturnCount` / `cashedReturnAmount` (the session's returns refunded in
  cash), the cashier's and the responsible's names and amounts, one payment per ticket payment: `paymentClass` the
  payment method's code in the store (`SessionExportService.wholeClosing`; no ZEN list in the code), `customerNo` the
  store's (its row of `locations`), title number, due date and drawer when stored. A refusal (an unknown payment class,
  an amount of 0) answers Business Central's own text, nothing kept, sent again next run.
- Before installing: each payment method's code must be its payment class in ZEN's Business Central (ESPECES,
  CHEQUES...), as on a ParaFendri store.
- No new key.

### ZEN own stores, steps Z8 and Z9 (3.7.0): stock in all locations, transfer reception

Copied from ParaFendri's (`ParafendriConnector.fetchLocationStock` and its Réception transfert section, its client, its
`ParafendriTransferMapper`) into `connectors/zen` and adapted (no ParaFendri file touched). Core and the store are
unchanged: the keys `locationstock.enabled` and `transferreception.enabled` (store only) already accept `zen`, whose
descriptor has `LOCATION_STOCK` and `TRANSFER_RECEPTION` since step Z1. On the franchise head office both stay "not
supported" (no `ZenStoreReads`, no `ZenStoreTransfers`).
- Stock in all locations (`ZenStoreReads.locationStock`, `docs/modules/location-stock.md`): read live when the popup
  opens (the item card's Stock button, the till's cart line), never stored, inside `ErpQuickCalls` (5 s / 30 s). ZEN's
  difference: `stockLevels?$filter=itemNo eq 'X' and variantCode eq 'V'` (3.7.0: `storeStockLevels`, see "One reference
  point de stock"), cut from the store's item code `X~V`
  (`ZenMapper.itemParts`); no `~`: `itemNo eq 'X'` only. `ZenMapper.storeStockLevels`: a blank location, a row of another
  item or (with a variant asked) another variant, the same location twice (the first kept) left out; the quantity as
  given (null: unknown).
- Transfer reception (`ZenStoreTransfers`, `docs/modules/transfer-reception.md`): the transfers of the store's location
  (`transferOrders?$filter=transferToCode eq 'L'`, a row of another location left out), one with all its lines
  (`$expand=transferOrderLines`, the lines' next pages followed, a line given twice kept once, two rows of a number
  refused), a line's quantity to receive by the line's own id (PATCH `transferOrders(id)/transferOrderLines(lineId)`
  `{qtyToReceive}`, `If-Match: *`, ids that are not GUIDs or a negative quantity refused before sending), the receipt
  (POST `receiveTransfer {transferOrderNo, postingDate}`, its own RestTemplate `zenReceiptRestTemplate`, 5 s / 120 s).
  Each line keeps `itemNo` and `variantCode` apart (`ZenTransferMapper`, ParaFendri's): the store finds its item by NAV
  item number and variant (`TransferReceptionService.localItems`; `item.nav_item_no` and `item.variant_code` are
  written by the ZEN catalogue import, `ItemVariant.applyTo`), the same item as the code `itemNo~variantCode`; a line
  without variant by its item code. The local count, the scans and the checks are the store's, unchanged.
- The guard allows two more writes on an own store only: PATCH of one transfer line by its two GUIDs, POST
  `receiveTransfer`; the startup line names them. Every call is in the communications log (`ErpCallRecorder`).
- No new key.

### ZEN own stores, step Z10 (3.7.0): their head office, the live test's preparation

- ZEN has two head offices: the franchise one (`configs/customers/zen-headoffice.properties`, unchanged) and the head
  office of the own stores (`configs/customers/zen-own-headoffice.properties`): catalogue from Business Central
  through the connector zen (GET only, as the franchise one), promotions and loyalty its own, the own stores' tickets
  received, `headoffice.supply.source=NONE`, no stock, no store orders: the ParaFendri head office's shape, the same
  beans (`InstallationBeansProofTest`). Configuration only: no code was needed; it started on a new database.
- Item images: they stay at a head office (`ItemImagesEngine`, `JpaHeadOfficeImages`: an ERP-catalogue head office
  only). An own store reads its catalogue from Business Central, so the head office's catalogue copies (which carry
  the URL images, `CatalogueItemCopyDTO.images`) never reach it: nothing sends the images down yet. Two ways, each more
  than a small change: the own store reads ZEN's products API itself (the images engine opened to an ERP store, its
  part in the store's catalogue job), or a new head office to store message carrying only the images.
- Transfer reception lines show "name — variant" (`docs/modules/transfer-reception.md`).

### ZEN own stores: one reference point de stock (3.7.0, BC extension 1.0.0.4)

ZEN moves its 34 own stores to **one reference point de stock** in Business Central: the stockPoints rows (items,
prices, clearance, blocked flags) of one reference store serve every store. The stores stay 34 BC locations: customer,
tickets, returns, closings and transfers keep the store's own code (`DEFAULT_LOCATION`), unchanged.

**This version needs the BC extension with `storeStockLevels`**: ZEN 1.0.0.4 (API document v2 of 2026-12-08:
`locations.stockPointLocationCode`, page 59019 `storeStockLevels`); ParaFendri: to be confirmed by Sayf (its stock
popup reads `storeStockLevels` too, see below). Without the page, the stock popup shows the "ERP refused" error.

**Catalogue of an own store** (`ZenStoreReads.items`, the job IMPORT_CATALOGUE):
- The reference: `stockPointLocationCode` of the store's own row of `locations`, read first at each run (GET
  `locations?$filter=code eq '<DEFAULT_LOCATION>'&$select=code,name,customerNo,lastModifiedDateTime,stockPointLocationCode`,
  `ZenRestClient.locationReferenceUri`). Blank (BC answers the store's own code itself when nothing is set), the store
  not in `locations` (one WARN), or an extension older than 1.0.0.4 (HTTP 400 whose body names
  `stockPointLocationCode`, one WARN per run): the store's own code, as before. Any other failure fails the items part.
  The locations list and the customer read keep their `$select` without the field (`ZenLocationRow.FIELDS`), so an
  older extension does not break them; the field is asked only here (`FIELDS_WITH_REFERENCE`). No new config key.
- `stockPoints?$filter=locationCode eq '<reference>' [and lastModifiedDateTime ge <checkpoint>]`, mapped with that
  code (`ZenMapper.items` keeps the rows of the reference only).
- **The last reference** is General Setup `ERP_SYNC_ITEMS_REFERENCE` (a store with an ERP; created empty at start by
  `ZZDataInitializer` with the checkpoints, `STRING`, read-only, not on the General setup page; no update script, as
  the checkpoints). Empty = the store's own code: a store already synced on its own code (Gremda) reads nothing again.
  Read and written by the connector through `ErpStoreLocation.lastItemsReference()` / `saveLastItemsReference()`,
  default methods of erp-api (null, nothing saved: EMTOP and ParaFendri unchanged), answered by core's
  `ErpStoreLocationService`.
- **A new reference** (different from the last, case and spaces ignored): the items part reads every row of the
  reference (`ERP_SYNC_LAST_ITEM` ignored for that run), the barcodes part reads every `barCodes` row
  (`ERP_SYNC_LAST_ITEM_BARCODE` ignored, as a first run: an item new to the store may have an old barcode), and the
  reference is saved only once the barcodes are read from BC (`ZenStoreReads.barcodes`, after its reads, before the
  import). The items import or the barcodes read failing: the old reference stays, the next run reads everything
  again. The same reference: from the checkpoints, as before.
- Gap left: if the **import** of the barcodes fails after their read, the reference is already saved; the next run
  reads the barcodes from their checkpoint, not whole. An item new to the store whose barcode row is older than that
  checkpoint then gets it only by emptying `ERP_SYNC_LAST_ITEM_BARCODE` (General setup, ERP checkpoints).
- **Items of the old reference that the new one does not carry stay as they are** (active, their last price): the
  import never switches off an item that is not read.
- The communications log (IMPORT_ITEMS): the reference's `locations` address first, then the summary with `location`
  (the store's), `reference`, `lastReference`, `newReference` (true when everything was read) and `since` (null when
  read whole); IMPORT_ITEM_BARCODES: `newReference` (the reference being saved) and `since`. One INFO line per run
  names the store and its reference, another when the reference is saved.

**Stock in all locations** (ZEN `ZenStoreReads.locationStock`, ParaFendri `ParafendriConnector.fetchLocationStock`,
each its own copy): GET `storeStockLevels` with the same filter as before (ZEN `itemNo eq 'X' and variantCode eq 'V'`,
ParaFendri `itemNo eq 'X'`), same fields (`ZenStoreStockLevelRow`, `ParafendriStoreStockLevelRow`). The page
`stockLevels` is no longer read by any code. Stores only: the locations marked "magasin ZS Retail"; depots drop out of
the popup (accepted). A store absent from the answer has stock 0 (never moved there); the popup lists the rows given.
No fallback: BC without the page answers 404, the popup shows "ERP refused", nothing remembered, no second call. No
change in core or in the front.

**Head office of the own stores** (no code, `configs/customers/zen-own-headoffice.properties`): its stock points only
shape what the head office shows (its items, prices, "NAV items"); an own store never applies the head office's
catalogue copies (`CatalogueDownHandler` exists only with the catalogue from the head office), it reads Business
Central itself as above. Steps:
1. Catalogue › Points de stock: one stock point whose **code is the reference's BC location code** (the code is the
   `stockPoints` filter, `ho_stock_point.code`).
2. Run the head office's catalogue job so the stock point has rows (a stock point without rows cannot be assigned).
3. Stores page: assign that stock point to each of the 34 stores (`PUT /stores/{id}/stock-point`); many stores on one
   stock point is allowed (`HoStockPointService.checkAssignable` checks only active and rows).
4. Switch off the other stock points once no store uses them (a used one is refused).
Each store's code on the head office stays its own BC location code: no head office code compares a store's code with
its stock point's.

**Live test list** (no BC call was made while building):
- BC: the extension is 1.0.0.4; `stockPointLocationCode` set on one test store's location to the reference.
- A store whose field is blank (Gremda): the items run reads from its checkpoint, `reference` = its own code,
  `newReference` false, `ERP_SYNC_ITEMS_REFERENCE` stays empty.
- A store on the reference: the first run reads every item and every barcode (`newReference` true, `since` null in
  both rows), then `ERP_SYNC_ITEMS_REFERENCE` = the reference; the next run reads from the checkpoints again.
- Prices and clearance at the till are the reference's; items the store had only in its old stock point are still
  there, unchanged (expected).
- Tickets, returns, closings, transfers and the customer still use the store's own code.
- Stock popup (till cart line, item card): stores only, ZEN and ParaFendri; on a BC without `storeStockLevels`, "ERP
  refused".
- Head office: the 4 steps above, the head office's items and prices are the reference's.

## ParaFendri's connector (`erp.parafendri`, 3.1.1, step 0)

ParaFendri: six points de vente of its own on Business Central 28 on-prem. Each runs a ZS Retail **store on the ERP as
EMTOP's** (`ownership.*=ERP`, `sales.upstream=ERP`, `erp.connector=parafendri`, `configs/customers/parafendri-store.properties`);
a head office may be added later by configuration only. Their API is the family of ZEN's: custom API pages under
`<base-url>/api/sat/zsretail/v1.0/companies(<company-id>)/` (`locations`, `itemCategories`, `stockPoints`, `barCodes`,
`stockLevels` (3.7.0: `storeStockLevels`), `customers`, `salesOrders`, `salesOrderLines`, `shipAndInvoice`), OData V4, NTLM, prices before VAT and
`vatPercent` on the `stockPoints` row. Keys: `docs/deployment-modes.md`, "The connector of ParaFendri's stores".

Project `connectors/parafendri` (`com.digithink.zsretail.connector.parafendri`), a copy of the existing code with no
dependency on another connector:
- `ParafendriConnectorDescriptor`: name `parafendri`, **no ability** (none needed by a store connector so far), the
  summary `BC <base-url>`.
- `config/ParafendriProperties` (`base-url`, `company-id`, `domain`, `username`, `password`, the two timeouts, EMTOP's
  30 s / 600 s); the API path `api/sat/zsretail/v1.0` and the page names are constants of the connector, not keys.
- `config/ParafendriStartupCheck`: the required keys, `base-url` well formed, `company-id` a GUID; on a store or a
  head office alike (unlike ZEN's, which refuses anything but a head office whose catalogue comes from the ERP). No call
  to Business Central at startup.
- `config/ParafendriConfig`: NTLM `RestTemplate`, GET only (`GetOnly`), the login given to the host (and port) of
  `base-url` only, not `AuthScope.ANY` as the other connectors: a next link or any other host gets no login.
- `client/ParafendriRestClient`: `readCompanies()` (`GET <base-url>/api/sat/zsretail/v1.0/companies`, next links
  followed) and `checkCompany()`, **the connection test**: the row of `company-id` (case ignored), else a
  `ParafendriReadException` naming it and the companies found. A failed read names the page and the HTTP status
  (`ParafendriReadException.getStatus()`). Step 1: `readLocations()` (`GET companies(<company-id>)/locations?$select=
  code,name,lastModifiedDateTime`, next links followed; `dto/ParafendriLocationRow`) and `checkLocation(code)` (true
  when the code, trimmed, case ignored, is a location of the company).
- `config/ParafendriConnectionCheck` (step 1): **the connection check after the start**, on `ApplicationReadyEvent`
  (the database ready, the installation summary logged), on its own daemon thread `parafendri-connection-check`, so it
  never delays the start nor a sale. `checkCompany()`, then `checkLocation(<General Setup DEFAULT_LOCATION>)`, read
  through `ErpStoreLocation` (erp-api, answered by core). One INFO line `ERP connector parafendri: Business Central
  reachable, company <name>, location <code> found.`, else one WARNING naming the problem: Business Central unreachable
  or an HTTP status (the page named), the company missing, `DEFAULT_LOCATION` empty (always on a store's first run,
  until it is set), the location not a location of the company, any other failure. It never throws: the store starts
  and sells without the ERP. Not at `ParafendriStartupCheck` (the settings only, before the start): the database and
  `DEFAULT_LOCATION` are not there yet, and a call there would hold the deploy up to the timeouts (30 s, 600 s) with
  Business Central down. Neither emtop nor ZEN calls their ERP at startup. On a head office (later) `DEFAULT_LOCATION`
  is empty: the check warns until a head office has its own check.
- `connector/ParafendriConnector`: the `ErpConnector` of EMTOP's shape (a store connector, not a catalogue source).
  Step 2, the tree for the job `IMPORT_CATALOGUE`: `fetchItemCategories`, `fetchItemFamilies`, `fetchItemSubFamilies`,
  `fetchItemSections` each read the page `itemCategories` (`ParafendriRestClient.readItemCategories()`,
  `companies(<id>)/itemCategories`, next links followed, no `$select`; 121 rows at ParaFendri: no cache, one GET per
  fetch) and keep their level through `mapper/ParafendriMapper` (`ErpRead` per level, as ZEN's mapper of the same API):
  `indentation` 0 catégorie, 1 famille (`categoryExternalId` = its parent when the parent is a catégorie of the read;
  else kept without one and noted "famille whose parent is not a catégorie"), 2 sous-famille (`familyExternalId`; left
  out "parent not a famille of the read"), 3 section (`subFamilyExternalId`; left out "parent not a sous-famille of the
  read"); code and external id `code`, name and description `description`, display order `presentationOrder`, active. A
  blank code is left out at its level, a row without a level 0 to 3 with the sections ("indentation 4 (deeper than a
  section)", "no indentation"); a level's read counts its own rows only. Each read goes to the communications log as
  EMTOP's (`PullOperationResult`: the address, then `{read, kept, leftOut, notes, rows}`; the address alone when the read
  fails), with one WARN line when a row was left out. No ability on the descriptor: `IMPORT_CATALOGUE` asks none (an
  ability like `HEAD_OFFICE_STOCK_POINTS` would bring the head office's engine). Live, 2026-10-31: 121 rows, 2
  catégories, 16 familles, 103 sous-familles, no section, nothing left out. The other fetches (but the locations and
  the customer, below) answer an empty list, the
  pushes and updates a failure: `erp.sync.enabled=false` in the store's file until the items and barcodes are written.
- Step 3, the items (`fetchItems`, the job's items part): the page `stockPoints` of the store's point de vente (General
  Setup `DEFAULT_LOCATION` through `ErpStoreLocation`; none: the warning "DEFAULT_LOCATION is not configured", as EMTOP's),
  `$filter=locationCode eq '<code>'` and, from the job's checkpoint `ERP_SYNC_LAST_ITEM` (`filter.updatedAfter`: the
  newest `lastModifiedDateTime` of the items it got, as EMTOP's `Modified_At`), `and lastModifiedDateTime ge <time in
  UTC>`: `ge` as ZEN's, so that a row written in the same tick of the SQL `datetime` (1/300 s) as the newest row read is
  never missed (the rows of that time are read again, the import is the same). Next links followed, no `$select`.
  `ParafendriMapper.items`: code and external id `itemNo`; name and description `stockPointDescription`, else
  `itemDescription`; unit `baseUnitOfMeasure` (blank: none; `ErpItemDTO.unitOfMeasure`, 3.1.1, written by the import only
  when the ERP gives one); **the price `unitPrice` as received, before VAT, never rounded** (18.90756 × 1.19 = 22.4999964,
  shown 22.500 by the till, which adds the VAT; 18.908 would give 22.501; ZEN's lesson); the VAT `vatPercent` (not a
  whole number: rounded, noted); `lastModifiedAt` `lastModifiedDateTime` (0001-01-01: none, noted). Inactive, kept and
  noted: `itemBlocked`, `itemSalesBlocked`, `stockPointBlocked`, a null or zero `unitPrice`. The four links
  (`categoryCode`, `familyCode`, `subFamilyCode`, `sectionCode`): blank none; a code that is not a row the tree keeps at
  its level (the tree is read again first, 121 rows) none and noted, the item kept. Left out with their reason: a blank
  `itemNo`, a row of another location, no `vatPercent`, the same `itemNo` twice. Not read: `itemCategoryCode` (the
  sous-famille again), `customerNo` (step 6). The communications log gets the address with its filter, the location,
  the checkpoint, the counts and the reasons, not the rows (13,165 on a first read). Known limit, as EMTOP's: with the
  delta read, an item whose row is deleted in Business Central is not made inactive (a blocked one is). Live,
  2026-10-31, PV-GREMDA: 13,165 rows in one page, 4.4 s, all kept, nothing noted.
- Step 4, the barcodes (`fetchItemBarcodes`, the job's barcodes part): the page `barCodes`, **company-wide** (no
  location: one barcode per item of the company), every row on a first run (no checkpoint), else from the job's
  checkpoint `ERP_SYNC_LAST_ITEM_BARCODE` (the newest `lastModifiedDateTime` of the barcodes it got) with
  `lastModifiedDateTime ge <time in UTC>`, **plus every barcode of the items the items part of the same run got from its
  own checkpoint** (`itemNo eq '..' or ..`, 20 items per GET): the importer leaves out a barcode whose item is not in the
  store, and the checkpoint still moves past it, so an item added to the point de vente later (or fixed later) would
  never get its barcode, its barcode row not changing. The items part notes its items in the connector (a `ThreadLocal`
  of the job's thread, set by `fetchItems` on a run from a checkpoint, taken and cleared by `fetchItemBarcodes`; not by
  `clearLastPullOperationResult`, which the manager calls after every read); a row read twice is kept once.
  `ParafendriMapper.barcodes`: value `barCode`, item `itemNo` (the item's ERP id since step 3), external id the row's
  `id` (a GUID: a barcode changed in Business Central replaces the old one, the import finding it by its ERP id first;
  no id: the value), `lastModifiedAt` (0001-01-01: none, noted); the primary flag left to the import, as EMTOP's. Left
  out with their reason: a blank `barCode`, a blank `itemNo`. Not read: `unitOfMeasureCode` (`item_barcode` has no
  unit), `description` (empty). The communications log gets the address, the counts (`readFromCheckpoint`,
  `itemsAsked`, `readForItems`, `sameRowTwice`) and the reasons, not the rows. **Barcodes of an item this store does not
  have**: the core import writes one WARNING row each in the communications log ("parent item ... not found"), as for
  EMTOP; measured live 2026-10-31 for PV-GREMDA: 0 (its 13,165 items are the company's 13,165 barcodes), so no change in
  core; to measure at each other point de vente when it starts (the live test counts them). Live: 13,165 rows in one
  page, 5.0 s, all kept.
- Step 6, the tickets (`pushTicket`, the job `EXPORT_TICKETS`): **one POST per ticket**, `companies(<id>)/salesOrders`
  with its lines inside (`salesOrderLines`, a contained navigation property: a deep insert). The ability
  **`ErpAbility.WHOLE_TICKET_EXPORT`** (erp-api; only this connector declares it) makes `TicketExportService` take one
  branch at the top of `exportTicket` (`ErpAbilities.has(environment, ...)`, no configuration line): `pushTicket` with
  every line; success = Business Central's number as the ticket's `erpNo`, every line synchronized and the ticket
  `TOTALLY_SYNCHED` at once; failure = nothing changed (no partial state, no status update), counted as an error,
  retried at the next run. Any other connector keeps the header, the lines one by one, then the status, unchanged (the
  shared mapping only fills a few new optional fields of `ErpTicketDTO` / `ErpTicketLineDTO`: the lines' position, TTC
  and promotion code, the ticket's HT and its reduction amount; emtop's mapper reads none of them).
  - **Never twice**: before the POST, `GET salesOrders?$filter=ticketNo eq '<ticket number>'`; a ticket found is
    answered with its order (its number, no POST). **Today Business Central answers 400 "Field 'ticketNo' is not
    filterable"** (2026-10-31: of the header's fields only `number` and `orderStatus` filter); the export then posts
    anyway and the run writes **one** WARN, in the log and as a WARNING row of the communications log (operation
    `EXPORT_TICKET`): "no-double guard unavailable: ticketNo is not filterable in BC — ask the BC contact to make
    ticketNo a stored, filterable field" (the connector's `ErpOperationResult.addWarning`, gathered by
    `TicketExportService` and written once per run; a ticket exported alone writes its own). Any other failure of the
    lookup: the ticket is not posted. Ticket numbers are `DEFAULT_LOCATION` + date + sequence, unique across the
    points de vente.
  - `customerNo`: the point de vente's customer, `customerNo` of one `stockPoints` row of `DEFAULT_LOCATION` (`$top=1`),
    read at the first ticket and kept for the location (none: the ticket is not sent, read again next time).
  - The mapping (`ParafendriMapper.salesOrder`), **each point to confirm with Sayf** (ParaFendri's BC contact):

    | Business Central | Value |
    |---|---|
    | `ticketNo` | the ticket number |
    | `customerNo`, `locationCode` | the point de vente's customer, `DEFAULT_LOCATION` |
    | `orderDate`, `postingDate` | the ticket's date |
    | `ticketAmount` | 3.6.0 (API v1.2 § 4.2): **the total TTC, stamp included** (`SalesHeader.totalAmount`); the HT (`subtotal`) before |
    | `amountIncludingVAT` | **computed by BC**, never sent (read-only: sent, BC answers HTTP 400 "Control 'amountIncludingVAT' is read-only"); read back from the answer and put in the log message next to our total TTC (`totalAmount`, stamp included) |
    | `invoiceDiscountPercent` | 3.6.0: the ticket-wide reduction (manual discount % or amount, cart promotion, loyalty points: `discountAmount` + `loyaltyDeductionAmount`, TTC) ÷ **the goods' TTC, the stamp's line left out** × 100, 5 decimals (`ParafendriMapper.reductionPercent`); 0 without one. Our reduction is spread over every VAT rate in proportion to the lines' TTC, so the same % holds on the HT: BC spreads it over the goods' lines and its `amountIncludingVAT` is our total (±0.001, BC rounds per line). Needs the stamp's item to refuse the invoice discount in BC ("Allow Invoice Disc." = No) |
    | `discountPercent` | 3.6.0: the same % (information); before, a % of the lines' TTC stamp included (EMTOP's `Discount_Percent`, unchanged for EMTOP) |
    | `invoiceDiscountAmount` | 3.6.0: **never sent** (left out of the body: it would win over the %); 0 before |
    | `fenceNo` | the cashier session number, as EMTOP's `Fence_No` (the ticket carries no till id) |
    | `orderStatus` | never sent (Entered, Posted, Error, Double: set by BC), shown in the log message |
    | line `lineNo` | 10000 × its position among the lines sent |
    | line `itemNo` | the item's ERP code; the stamp's `TAX_STAMP_ERP_ITEM_CODE` (its line flagged `ErpTicketLineDTO.taxStamp`), and without it no stamp line and one WARN per run, the ticket still sent (BC's total then 1.000 below `ticketAmount`) |
    | line `quantity`, `unitPrice` | decimals kept; the price before VAT as stored, never rounded |
    | line `lineDiscountPercent` | as EMTOP's (stored, else derived; a free line 100, its price kept) |
    | `promotionNo` | 3.13.1: the code of the promotion on the whole ticket (`SalesHeader.promotion`); **left out of the body without one** |
    | `conventionNo` | 3.13.1: the code of the ticket's convention (`SalesHeader.conventionId`), in the header only; left out without one |
    | `partnerOrderNo`, `creditSale` | 3.13.1: the N° titre of the ticket's B2C payment, and true; both left out without such a payment (below) |
    | line `promotionNo` | the promotion's code, else "" |
    | line `amountIncludingVAT` | **computed by BC**, never sent (read-only, as the header's) |

  - **A promotion or convention code longer than 20 characters** (3.13.1, `ParafendriMapper.CODE_MAX`; ours hold 100 and
    30) is left out, never cut: the header's field is not in the body, a line's `promotionNo` is `""`. The ticket is sent
    as usual, with one warning per code and per run naming it (`ParafendriMapper.codeTooLong`). The same on a return. BC
    must have the two header fields (published on ParaFendri's BC on 2026-12-31): without them it refuses a body that
    carries one, so only the tickets with a promotion on the whole ticket or a convention.
  - **The B2C store** (3.13.1, `ParafendriMapper.b2cFields`): `erp.parafendri.b2c-payment-classes` names the payment methods
    of a B2C sale (Aramex, Glovo), compared trimmed and whatever their case. A ticket with such a payment sends
    `partnerOrderNo` and `creditSale` (true). Several such payments: the first recorded, with a warning. A N° titre missing
    or longer than 35 characters (`PARTNER_ORDER_NO_MAX`) is left out, never cut, with a warning; the ticket is still marked
    and sent. In the closing, **each** such payment has the two fields, its own N° titre, by the same rule. The key empty
    (the default): the bodies of before. The payments reach the connector in `ErpTicketDTO.payments`, filled by
    `TicketExportService` for a ticket posted whole (ZEN does not read them). Not on a return. BC must have
    the two fields, in both pages, before the key is filled; the payment method change: `docs/deploy-note.md`.
  - The communications log (since 3.6.0 one row per HTTP call, the lookup and the POST, the last with the message:
    "The communications log, one row per HTTP call" above): one row per ticket (`EXPORT_TICKET`): the body sent, Business Central's answer, the
    message with its number, `orderStatus` and the two totals ("ticket X posted as sales order N (orderStatus Entered,
    BC amountIncludingVAT 22.5, our total TTC 22.500)": BC's rounding of 18.90756 × 1.19 next to ours), "already in
    Business Central as ..."), Business Central's own error text on a refusal (`{"error":{"code","message"}}`). The
    connector's writes: `GetOnly` lets a POST to `.../salesOrders` (no query) through, since step 7 one to
    `.../shipAndInvoice`, since 3.6.0 one to `.../salesReturnOrders`, nothing else.
  - `ZZDataInitializer` seeds `EXPORT_RETURNS` and `EXPORT_SESSIONS` disabled (switched on by hand; since 3.14.0 with every
    connector, before only with one posting tickets whole, `ApplicationModeService.isWholeTicketExport`); the old `pushSession`, `pushReturnHeader` /
    `Line` / `updateReturnStatus` answer a failure (the whole calls `pushReturn` and `pushClosing` replace them).
- **The closings with their payments (3.6.0, branch `feature/parafendri-returns`)**, API v1.2 § 5,
  `companies(<id>)/posClosings`: a TERMINATED cash session and **all its payments in one POST** (the list `payments`),
  all or nothing. No live POST yet.
  - erp-api: `ErpConnector.pushClosing(ErpSessionDTO)` (default `ErpNotSupportedException`), part of
    `WHOLE_TICKET_EXPORT`; `ErpSessionDTO` gains `postingDate`, `cashierName` / `ClosingAmount`, `responsibleName` /
    `ClosingAmount` and `payments` (`ErpClosingPaymentDTO`: `paymentClass`, `amount`, `ticketNo`, `titleNo`, `dueDate`,
    `drawerName`). Core: `ErpSynchronizationManager.pushClosing`, logged as `EXPORT_SESSION` (body sent, BC's answer,
    message). Store: `SessionExportService.exportSession` takes one branch with the ability (`exportWholeSession`):
    a session with its `erpNo` is never posted again (`TOTALLY_SYNCHED`); else `pushClosing`; success = `erpNo`, the
    session `TOTALLY_SYNCHED`, every payment sent `synched` (a payment method change is then refused, as after EMTOP's
    export); failure = nothing changed, counted as an error, retried next run. The warnings of a run written once
    (WARN line, WARNING row `EXPORT_SESSION`). EMTOP keeps the session, then the payment headers and lines; the
    `payment_header` / `payment_line` rows (built after each sale) are not read by the whole branch.
  - The closing (`SessionExportService.wholeClosing`): `fenceNo` the session number (the tickets' and returns'
    `fenceNo`); `locationCode` `DEFAULT_LOCATION`; `postingDate` the cashier's closing day (`closedAt`);
    `ticketCount` the session's tickets but the pending and cancelled; `returnCount` its returns; `cashierName` /
    `cashierClosingAmount` the cashier (`fullName`, else username) and `posUserClosureCash`; `responsibleName` /
    `responsibleClosingAmount` the final closing's `verifiedBy` and `responsibleClosureCash`.
  - The payments: **one line per `Payment`** of those tickets, in order, with its ticket number; `paymentClass` the
    method's `code`; `customerNo` the point de vente's customer (as the tickets: the account they are invoiced to);
    `titleNo`, `dueDate`, `drawerName` when stored (`issuingBank` has no field); 3.13.1: `partnerOrderNo` and `creditSale`
    on a B2C payment ("The B2C store" above), `titleNo` unchanged. **Cash** (`CLIENT_ESPECES`): received
    minus the ticket's change (taken off its cash payments in order). **Left out**: return vouchers and methods whose
    "send to the ERP" is off (`sentToErp`), pending and cancelled tickets, split-bill tickets (`splitAndPay` never made
    payment export rows: open point, table mode unused), and **a line of 0 or less** after the change (e.g. 5 cash +
    a 30 voucher on a 25 ticket), with one WARNING naming the ticket (BC refuses an amount ≤ 0).
  - **The totals, one method** (`SessionExportService.closingAmounts`, the rule to confirm with Sayf): `closingAmount`
    = the sum of the payments sent; `cashedReturnCount` / `cashedReturnAmount` = the session's returns refunded in cash
    (`ReturnType.SIMPLE_RETURN`) and their refunds (EMTOP's `nber_return_cashed` counts the vouchers spent instead).
    BC justifies `closingAmount − cashedReturnAmount` against the payments: with a cash refund it reads Exceeded.
  - **Never twice** (`ParafendriConnector.pushClosing`): `GET posClosings?$filter=locationCode eq 'L' and fenceNo eq
    'F'` first; found: success, nothing posted. Posted again after a lost answer, BC's HTTP 400 "La clôture … a déjà été
    reçue" is a success too (its payments went in with it; its body read as UTF-8 when it names no charset). The
    reference kept is the session number (as EMTOP's); BC's id, justification and receipts are in the message. Any
    other refusal (an unknown or disabled payment class...) answers BC's own text and nothing is marked.
  - The write guard lets a POST to `.../posClosings` (no query) through.
  - Tests: `ParafendriClosingExportTest` (mock server, the samples `posClosing-request.json` / `-answer.json`: cash +
    cheque, found by the lookup, "déjà reçue", an unknown payment class, the lookup failing, no location), the guard in
    `ParafendriRestClientTest`, `SessionExportWholeSessionTest` (network-tests, end to end: the store's service, the real
    manager and the connector on a mock server: cash with change + cheque + a cash refund = the sample body and every
    mark; the same closing twice; an unknown payment class refused, nothing marked; the lines left out with their
    warnings; `closingAmounts`; EMTOP unchanged).
- **The returns (3.6.0, branch `feature/parafendri-returns`)**, API v1.1 § 4.4, `companies(<id>)/salesReturnOrders`: a
  return and its lines (`salesReturnOrderLines`) in one POST, as a ticket. No live POST yet; the page answers a GET on
  the test BC since 2026-11-30 (HTTP 200, no rows), as `posClosings`.
  - erp-api: `ErpConnector.pushReturn(ErpReturnDTO)` (default `ErpNotSupportedException`), part of
    `WHOLE_TICKET_EXPORT`; `ErpReturnLineDTO.promotionCode`. Core: `ErpSynchronizationManager.pushReturn`, logged as
    `EXPORT_RETURN` (the body sent, Business Central's answer, the message). Store: `ReturnExportService.exportReturn`
    takes one branch with the ability (`exportWholeReturn`): a return with its `erpNo` is never posted again
    (`TOTALLY_SYNCHED`); else `pushReturn`; success = the number as `erpNo`, every line synchronized, the return
    `TOTALLY_SYNCHED`; failure = nothing changed, counted as an error, retried next run. The connector's warnings are
    written once per run, a WARN line and a WARNING row (`EXPORT_RETURN`). EMTOP keeps the header, the lines, then
    `POS_Order`.
  - The mapping (`ParafendriMapper.salesReturnOrder`): `ticketNo` **the store's code, "-" and the return number**
    (`ParafendriConnector.returnTicketNo`: `PV-GREMDA-RET-202611-000001`; each store counts its own returns, so
    `RET-202611-000001` alone is every point de vente's first November return, and the second would be created `Double`
    in BC; the store keeps its own number, EMTOP unchanged). At most 30 characters (BC's Code 30): a location code of
    BC's 10 at most gives 28; longer, the return is not sent and the failure names it; `originalTicketNo` the sale's
    number (`ErpReturnDTO.originalSalesNumber`, now filled whatever the sale's customer); `customerNo` the point de
    vente's customer and `locationCode` `DEFAULT_LOCATION`, as a ticket; `orderDate` and `postingDate` the return's date;
    `fenceNo` the return's cashier session; `ticketAmount` **the return's TTC** (`ReturnHeader.totalReturnAmount`: the
    lines' TTC after the sale's ticket-wide reduction, the amount refunded), as stored; `invoiceDiscountPercent` and
    `discountPercent` the reduction it carries, (1 − `ticketAmount` ÷ the returned lines' TTC) × 100 (derived from the
    amounts: `ReturnHeader.discountPercentage` is null after a sale reduced by an amount only; a partial return gets the
    sale's %), so BC's total is the refund; `invoiceDiscountAmount` never sent. Lines: `lineNo` 10000 × position, `itemNo`, `quantity`, `unitPrice` (HT),
    `lineDiscountPercent` the original line's as its ticket sent it (`TicketExportService.lineDiscountPercent`: the
    stored %, else 1 − line total ÷ (price × quantity) when it has a discount amount; EMTOP's return lines too, which
    sent no % before for such a line), `promotionNo` its promotion's code (else ""). **`returnReasonCode` not sent** (no
    reason in the till, no list of codes from FENDRI yet).
    3.13.1: `promotionNo` and `conventionNo` of the header are **the original ticket's**, by the rules of a ticket. A return
    of another store's ticket has no header `promotionNo` (the snapshot does not hold it); its lines keep theirs.
  - **Never twice** (`ParafendriConnector.pushReturn`): first `GET salesReturnOrders?$filter=ticketNo eq
    '<store code>-<return>'` (the value posted); a row of another location is left out. Found: its first number not in
    `Double` (else the first) answers, nothing posted. Not filterable (400): posted anyway, one WARN per run
    (`NO_RETURN_DOUBLE_GUARD`). Any other lookup failure: not posted.
  - **Double**: Business Central does not refuse a `ticketNo` already received, it creates the return in status
    `Double` (never received in stock). Answered so, the return is a success with that number (never posted again) and
    one WARNING row names it, with the prefixed `ticketNo` (`ParafendriConnector.doubleWarning`): to check in Business
    Central. `ZZDataInitializer` still seeds `EXPORT_RETURNS` disabled.
  - Tests: `ParafendriReturnExportTest` (mock server, the samples `salesReturnOrder-request.json` /
    `-answer.json`: posted, the prefixed `ticketNo` in the lookup and the POST, a store code making it longer than 30,
    `ticketAmount` TTC, found, found twice with a Double and another location's row, answered Double, not filterable,
    lookup failing, refused with BC's text, no location), the guard in `ParafendriRestClientTest`,
    `ReturnExportWholeReturnTest` (network-tests: the branch, the lines' discount % stored or derived, Double with one
    WARNING row, one warning per run, all or nothing, emtop and none unchanged), `ParafendriReductionTest`
    (network-tests, from the stored ticket to the body: no reduction, a manual %, a manual amount, loyalty points, both,
    the stamp left out of the base; a return of a reduced ticket, a partial return), `ParafendriSalesOrderMapperTest`
    (the samples, `reductionPercent`). No live POST.
  - Tests: `ParafendriSalesOrderMapperTest` (the sample `salesOrder-request.json`, the stamp without its ERP code),
    `ParafendriTicketExportTest` (posted, already there, not filterable then posted with the warning, another lookup
    failure, refused with BC's text, `customerNo` once, none, no location), the guard and BC's error text in
    `ParafendriRestClientTest`, `TicketExportWholeTicketTest` (network-tests: the branch, all or nothing, emtop and none
    unchanged, one warning per run, the seeding question). Live (GET only, 2026-10-31): the lookup answers 400 not
    filterable, the test passes on that path; the live POST test runs only with `-Dparafendri.live.post=true` (one test
    ticket, then the same again: no double), not run yet.
- Step 7, the invoice of a ticket (`requestInvoice`, the same job `EXPORT_TICKETS`): Business Central's page
  `companies(<id>)/shipAndInvoice` (key `orderNo`; fields `orderNo`, `invoiceNo`, `invoicePdfBase64`,
  `lastModifiedDateTime`; no OData action): **POST `{ "orderNo": "<the ticket's erpNo>" }`**, Business Central ships and
  invoices the sales order and answers the row with the invoice number and the PDF in base64.
  - erp-api: `ErpConnector.requestInvoice(externalReference, fiscalRegistration, invoiceCustomerName)` →
    `ErpInvoiceResult` (an `ErpOperationResult`: success, message, warnings, plus `invoiceNo` and `pdf`, bytes or null);
    the default throws `ErpNotSupportedException`. No new ability: `WHOLE_TICKET_EXPORT` covers it (a connector posting
    tickets whole answers it). Core: `ErpSynchronizationManager.requestInvoice`, logged as the other pushes under the
    new operation **`REQUEST_INVOICE`** (counted with the job `EXPORT_TICKETS` in its statistics). The front's filter
    list of the communications page (`ErpCommunications.vue`) does not list it yet (no front work in this step).
  - **The service rule** (`TicketExportService`, the whole-ticket branch only): a ticket with its `erpNo` is **never
    posted again**. An invoice is due when the ticket was prepared for one (`prepareInvoice`: `invoiced`, its fiscal
    registration), has no `invoiceNumber` and no local invoice (`SalesHeader.invoice` null). Then:
    - in the ERP already (prepared after the post: `prepareInvoice` set it back to `PARTIALLY_SYNCHED`):
      `requestInvoice`; a failure throws (counted as an error of the run), the ticket stays `PARTIALLY_SYNCHED`;
    - prepared before it went: posted whole, saved `PARTIALLY_SYNCHED` with its `erpNo`, then the invoice asked at once;
      a failure keeps the post (not counted as an error), the invoice asked again next run;
    - success: the PDF written, then `invoiceNumber` = Business Central's number and `TOTALLY_SYNCHED`. A PDF that cannot
      be written: since 3.6.0 the number is kept all the same (`INVOICED`, an ERROR line), the PDF fetched again when it
      is opened (`GET .../erp-invoice-pdf`); before, the step failed and was asked again next run. An answer without a
      PDF is kept with a WARN line;
    - in the ERP with nothing due (e.g. `PARTIALLY_SYNCHED` and not invoiced): `TOTALLY_SYNCHED` again, nothing sent.
      Before step 7 such a ticket would have been posted a second time (the `ticketNo` lookup does not filter).
  - `prepareInvoice` is unchanged; EMTOP's path is unchanged (POS_Invoice through `updateTicketStatus`, never
    `requestInvoice`). The no-ERP invoices are untouched: a ticket with a local `InvoiceHeader` (`invoice` set, its
    number in `invoiceNumber`) is never asked; with sales going to the ERP the till offers only "Prepare invoice".
    `SalesHeader.invoiceNumber` now also holds an ERP invoice number with `invoice` null; it goes up to the head office
    in the ticket's copy as before (`HoTicket.invoiceNumber`, shown in the head office's tickets).
  - **Where the PDF lands**: `<app.upload.dir>/erp-invoices/<invoiceNo>.pdf` (`ErpInvoicePdfFiles`; a character other
    than a letter, a digit, `.`, `_` or `-` becomes `_`), written through a `.part` file beside it. The ticket has no
    path field: the place is derived from `invoiceNumber` (`ErpInvoicePdfFiles.pathOf`). Nothing serves the folder (the
    images are served by `ItemImageController` from their own folders); a screen to open the PDF is a later step.
    ParaFendri's file: `app.upload.dir=C:/zsretail-parafendri/store/uploads/pos-images`, so
    `.../pos-images/erp-invoices/`.
  - **Never twice** (`ParafendriConnector.requestInvoice`): first `GET shipAndInvoice?$filter=orderNo eq '<erpNo>'`; a
    row with its `invoiceNo` answers (its PDF decoded), nothing posted. A failed lookup posts nothing.
  - **Fiscal registration and name, 3.6.0 (step 3 part 4a)**: `shipAndInvoice` has no field for them, but
    `salesOrders` now has **`vatRegistrationNo`** and **`billToName`** (Insertable, **not Updatable**). A ticket prepared
    for an invoice (`ErpTicketDTO.posInvoice`) is posted with them (`ParafendriMapper.salesOrder`; a blank name left
    out); any other ticket without them. The matricule at most `ErpTicketDTO.INVOICE_FISCAL_REGISTRATION_MAX` (20,
    standard BC's VAT Registration No.; this BC's `$metadata` gives no MaxLength): longer, the ticket is not sent
    (`REFUSED`). **Part 4b, the order changed when needed** (`salesOrders` `Updatable` since 2026-11-30; one place,
    `ParafendriConnector.ensureOrderInvoiceFields`): before the POST `shipAndInvoice`, the order is read
    (`salesOrders?$filter=number eq 'X'`, filterable). It carries the matricule and the name asked (trimmed, case
    ignored): straight to `shipAndInvoice`. Else **PATCH `salesOrders(<id>)`** `{vatRegistrationNo[, billToName]}` with
    `If-Match` its `@odata.etag` (none: `*`), the order read again: kept, then `shipAndInvoice` (the message says
    "set on the order first: ..., before ..."); not kept, or the order not found: `REFUSED`, no `shipAndInvoice`. BC
    refusing the PATCH (e.g. the order already invoiced): `REFUSED` with its text. No connection, no answer, or 412
    (the order changed meanwhile): `NOT_REACHABLE`, i.e. `QUEUED`, the job does it again (the change is safe to
    repeat). The write guard lets a PATCH of `.../salesOrders(<guid>)` (no query) through. A ticket posted first then
    prepared (also by the old `prepare-invoice`) is thus changed by the job instead of failing at every run. An order
    already invoiced is answered by the `shipAndInvoice` lookup first, never changed. Before 3.6.0 the invoice was made
    in the point de vente customer's name with a WARN "shipAndInvoice has no fiscal fields" (removed in part 4a).
  - The communications log: the request `{ orderNo }`, the answer without the PDF (`invoicePdfBase64`: its length), the
    message with the invoice number or Business Central's own error text. Since 3.6.0 one row per HTTP call (the
    lookup, the order read, the PATCH and its re-read, the `shipAndInvoice` POST), the answer with the PDF cut at
    64 KiB, the message on the last row.
  - Tests: `ParafendriInvoiceTest` (the samples `shipAndInvoice-request.json` / `shipAndInvoice-answer.json`, a 49-byte
    PDF: posted with the fiscal warning, already invoiced, refused with BC's text, the lookup failing, no PDF, no
    invoice number, no order number), the guard in `ParafendriRestClientTest`, `TicketExportWholeTicketTest`
    (network-tests: asked once and the PDF written, prepared before the post, refused, nothing due, one fiscal warning
    per run, EMTOP unchanged). Live: the GET lookup always (a number that is no order: no row), not run yet (2026-11-01:
    Business Central did not answer, a connection timeout on the first page; to run again with the VPN open, which also
    checks that `orderNo` filters); the live POST `liveInvoicePost` runs only with `-Dparafendri.live.post=true
    -Dparafendri.order=<a test ticket's order>`, not run yet.
  - **Open with Sayf**: the fiscal fields on `shipAndInvoice` (or the customer's own `customerNo`); whether Business
    Central posts the sales orders itself (e.g. a batch at night: an order posted that way is deleted, and an invoice
    asked later would fail at every run); what `shipAndInvoice` answers for an order already shipped.
- **"Invoice now" (3.6.0, ParaFendri step 3 part 1, back end; branch `feature/parafendri-returns`)**:
  `POST /sales-header/{id}/invoice-now` `{fiscalRegistration, invoiceCustomerName}` prepares the ticket's invoice and
  sends it at once, with the job's own code; the front's loading and confirmation are part 2.
  - `InvoiceNowService`: the right **`read:prepare-invoice`** checked on this call only (403; in
    `ZZDataInitializer.API_CHECKED_ADMIN_PERMISSIONS`, given to ADMIN; the old `prepare-invoice` still checks nothing);
    a connector posting tickets whole (`WHOLE_TICKET_EXPORT`), else **409 `NOT_SUPPORTED`, nothing read or changed**
    (EMTOP, no ERP); the fiscal registration required, the name ≤ 50 (400). `PosMachineSellingGuard.NOT_RESTRICTED`.
  - `TicketExportService.invoiceNow`: an invoiced ticket (its `invoiceNumber`) answers `ALREADY_INVOICED` with it,
    nothing changed; else, while it has no invoice number, the fiscal registration and the name **replace** the saved
    ones (a second click after a refusal), `invoiced` true, `TOTALLY_SYNCHED` back to `PARTIALLY_SYNCHED`, **saved in
    its own transaction first** (whatever happens next, the job asks the invoice later); then the whole-ticket work
    with `ErpQuickCalls` (the connector's short timeouts). A ticket not completed or with a local invoice: 400 `INVALID`.
  - **The outcomes** (`WholeTicketOutcome`, the whole-ticket branch refactored to return one; HTTP 200 with
    `{outcome, ticketNumber, erpNo, invoiceNumber, message}`, and with an invoice number `pdfAvailable`: its PDF is
    here, so the screen opens it; false, as on the test BC whose `invoicePdfBase64` is empty, the screen shows the
    invoice made without asking the PDF): `INVOICED` (posted if needed, invoiced, the PDF written),
    `QUEUED` (the ERP not reached: nothing sent, `ErpFailure.NOT_REACHABLE`), **`UNCERTAIN`** (sent, no answer in time:
    it may be in BC, `ErpFailure.NO_ANSWER`; **one WARN "Ticket X: UNCERTAIN ..."** naming the ticket, on the click and
    on the job), `REFUSED` (BC's own text); 409 `BUSY` while the ticket is being sent, 404 not found. The job keeps its
    rules (a failed post, or a failed invoice of a ticket already in BC: an error of the run; posted now and the invoice
    failed: not an error), and a read timeout leaves it to the next run as before.
  - **One ticket at a time**: a lock in memory per ticket number (`TicketExportService.sending`; one store is one
    JVM), shared by the job and the click: the click answers BUSY, the job leaves the ticket to its next run. **Each
    ticket of the whole-ticket branch in its own transaction** (`TransactionTemplate`, `REQUIRES_NEW`): the ticket read
    again from the database after the lock is taken, saved before it is let go (the job's run is one transaction:
    without this the click would not see what the job sent, nor the job what the click sent). EMTOP's path unchanged.
  - **The short timeouts** (`ErpQuickCalls`, erp-api: a mark on the thread): ParaFendri's `parafendriQuickRestTemplate`
    (5 s to connect, 30 s to answer; `ParafendriConfig.QUICK_*`), the job's 30 s / 600 s otherwise. Why a call failed
    (`ErpOperationResult.getFailure`, `ParafendriReadException.getFailure`): an HTTP answer = `REFUSED`; a read (GET) with
    no answer = `NOT_REACHABLE` (nothing sent); a POST whose connection failed (refused, connection timeout, unknown
    host) = `NOT_REACHABLE`, any other lost answer (read timeout, connection cut) = `NO_ANSWER`.
  - **The PDF** (step 3 part 2): `GET /sales-header/{id}/erp-invoice-pdf` (`ErpInvoicePdfService`) answers the ERP's
    invoice inline (`application/pdf`, file name `<invoice number>.pdf`). 403 without `read:prepare-invoice`; 409
    `NOT_SUPPORTED` for another connector; 404 `NO_ERP_INVOICE` without an ERP invoice number (or with a local invoice).
    The file of `<app.upload.dir>/erp-invoices` when it is there; missing (or unreadable), the invoice asked again with
    the short timeouts (`requestInvoice` on the ticket's `erpNo`: the connector's lookup, else `shipAndInvoice`, which
    answers the invoice made, never a second one), written, answered. The ERP not reachable or silent: **503
    `ERP_NOT_REACHABLE`** "Invoice X exists but its PDF is not available now ... try again later"; the ERP refusing, no
    PDF, or **another invoice number** than the ticket's: 502 (nothing written). JSON `{code, message}` on an error.
    The tickets page shows one plain, translated message (the global error popup skipped): 503 "the ERP does not
    answer", `NO_ERP_INVOICE` "no invoice in the ERP", any other "invoice X: the PDF is not available in the ERP for
    now"; the technical text stays in the log and the trace. ParaFendri: an order invoiced in BC leaves its orders, so
    "sales order X was not found" says "(already invoiced there, or deleted)", no longer "not invoiced".
    The ticket is never changed; no lock (the file is written through a `.part` file). A read: not classed in
    `PosMachineSellingGuard` (it classes the writes only; its test refuses a read in its lists).
  - **Order already in BC**: since part 4b invoice now prepares the ticket (a new matricule or name replaces the saved
    one) and the connector changes the order before invoicing (above); part 4a's 409 `ALREADY_IN_ERP` and its local
    check are gone. The matricule over 20 characters: 400 on invoice now and, since the matricule gap fix, on `prepare-invoice` too
    with the same message (`InvoiceNowService.fiscalRegistrationMax`: the limit of a connector with
    `WHOLE_TICKET_EXPORT`; EMTOP and no ERP declare none and keep any length).
  - **Still open**: `ticketNo` is not filterable in BC (checked 2026-11-30 on `salesOrders` and `salesReturnOrders`):
    after an `UNCERTAIN` post the job posts the ticket again and BC makes it `Double`, which `shipAndInvoice` refuses.
  - Tests: `InvoiceNowTest` (network-tests: invoiced with the quick mark, queued, uncertain on the post and on the
    invoice with its WARN, refused then a second click replacing the matricule and name, already invoiced, 409 for
    emtop and none, 403 without the right, the lock both ways, the job not quick), `ParafendriQuickCallsTest` (the
    quick RestTemplate chosen, the failures of a POST and of a read, `ofPost`).
- **The locations and the point de vente's customer (2026-11-01)**, the two reads the till relies on (without them a
  sale fails with "Default customer not found" and the Emplacements page is empty):
  - `fetchLocations` (job `IMPORT_LOCATIONS`): every location of the company, the page the connection check reads
    (`locations?$select=code,name,lastModifiedDateTime`), code (also the ERP id) and name; a blank code or a code read
    twice (case ignored) left out. **Always whole**: the core keeps no checkpoint for the locations (`ErpLocationDTO`
    carries no time) and a location never changed is dated 0001-01-01 (PV-TANIOUR), which a delta would miss. None is
    marked as the default: the admin picks it on the Emplacements page (`DEFAULT_LOCATION`), as at EMTOP.
  - `fetchCustomers` (job `IMPORT_CUSTOMERS`): **one row only**, the account of `DEFAULT_LOCATION`: its `customerNo` from
    `stockPoints?$filter=locationCode eq '<code>'&$top=1` (the read of `pushTicket`, fresh here, and kept for it), then
    `customers?$filter=number eq '<customerNo>'` (`dto/ParafendriCustomerRow`: `number`, `name`, `blocked`,
    `lastModifiedDateTime`). Business Central refusing the filter (HTTP 400 "is not filterable"): the page read whole,
    that number kept, one WARN. Never another point de vente's account (`ParafendriMapper.customer`: left out "another
    customer than the point de vente's"). Code and ERP id the number, the name, **active unless blocked** (`_x0020_`,
    Business Central's blank option, or blank: active; `Ship`, `Invoice`, `All`: inactive), `lastModifiedAt` its
    `lastModifiedDateTime`. **Always read, not from the checkpoint** `ERP_SYNC_LAST_CUSTOMER` (one row: nothing to
    save, and a point de vente changed for one whose account changed earlier would never be read). No
    `DEFAULT_LOCATION`, or no `customerNo` on its rows: no row and one WARN; another failed read fails the job.
  - Tests: `ParafendriLocationsCustomersTest` (the samples `locations.json` and `customers.json`: three accounts,
    4110001 to 4110003, one blocked `All`), the live test (GET only) through the connector.
  - **ParaFendri install**: run `IMPORT_LOCATIONS` and `IMPORT_CUSTOMERS` once, pick the default location on the
    Emplacements page, set `PASSENGER_CUSTOMER` to the point de vente's customer number (e.g. 4110001). Picking the
    location first is needed for the customer: `IMPORT_CUSTOMERS` reads the account of `DEFAULT_LOCATION` (none set:
    no row), so after a first `IMPORT_CUSTOMERS` without it, run it again once the location is picked.
- **The head office catalogue (2026-11-01)**: a ParaFendri head office whose catalogue comes from the ERP, its points de
  stock the six points de vente, runs the catalogue engine as ZEN's and Happyness's: the job **`SYNC_CATALOGUE`**
  (`CatalogueJob` → `CatalogueEngine`), not `IMPORT_CATALOGUE` (on such a head office the conversion of the four old jobs
  still makes an `IMPORT_CATALOGUE` row, which `HeadOfficeErpJobs` switches off at each start and never offers).
  - The descriptor declares `HEAD_OFFICE_STOCK_POINTS` beside `WHOLE_TICKET_EXPORT`. ParaFendri is the first connector
    on stores and a head office: the engine's beans are gated by the ability **and** the installation
    `HEAD_OFFICE_ERP_CATALOGUE_ONLY` (without it a store would have had the engine, which needs the head office's
    `StockPoints` and creates `erp_catalogue_state`, and would not start). The connector's `ParafendriCatalogueSource` and
    `ParafendriCatalogueSettings` exist only there too (`config/ParafendriHeadOfficeCondition`,
    `ErpConnectors.isErpCatalogueOnlyHeadOffice`). A store (Gremda, Taniour...) is unchanged: `IMPORT_CATALOGUE`
    through `ImportCatalogueJob` and the connector's fetches.
  - `client/ParafendriCatalogueSource` (`ErpCatalogueSource`), the client and the mapper of steps 2 to 4, no HTTP code of
    its own: `categories()` the tree `itemCategories` (catégories, familles, sous-familles, sections: the engine uses the
    four levels); `items(point)` and `items(point, since)` the page `stockPoints` of the point (`locationCode eq`, from
    its checkpoint `lastModifiedDateTime ge`, `readsChangesOnly()` true: a row not answered is unchanged, never gone),
    the tree read again for the links, the prices before VAT as received, a blocked row inactive (step 3's rules);
    `barcodesAfter(position)` and `barcodesOfItems(codes)` the page `barCodes`; `readsItemImages()` false.
  - **The barcode cursor, ZEN's contract (step 12a)**: the position of a row is its `lastModifiedDateTime` in epoch
    milliseconds (`ParafendriMapper.position`; the empty date 0001-01-01, a blank or an unreadable date: 1).
    `ParafendriRestClient.readBarcodesAfter(position)`: `barCodes?$filter=lastModifiedDateTime gt <instant>` (no filter
    from 0) `&$orderby=lastModifiedDateTime&$top=1000` (`BARCODE_PAGE_SIZE`, a constant); a full page may end inside a
    millisecond whose other rows are on the next page, so every row of its last millisecond is read too
    (`lastModifiedDateTime eq <instant>`, next links followed; for position 1, `lt 1970-01-01`), a row already on the
    page once (its GUID `id`). `gt` and the strict order: no loop (the engine also stops when a page is at or below its
    cursor), no millisecond half read; a barcode changed later has a newer time and comes back. As ZEN's, a row BC
    commits after a later one with an earlier time could be passed; new items have their barcodes read by item
    (`barcodesOfItems`, 20 per GET, the engine's "needs its barcodes"). Checked live on 2026-11-01 (GET): `$orderby`
    asc and desc, `$top`, `gt`, `lt`, `eq` on a millisecond (one row). Every row's position, left out ones included,
    goes to the engine; the external id is the GUID `id` (the value without one), as on a store.
  - `config/ParafendriCatalogueSettings`: constants, no key: packets of 500, never a dry run, VAT 19 for the rows the
    engine keeps without one (the rows read carry their own `vatPercent`).
  - **The head office's file** (`<Tomcat>/conf/zsretail/zsretailws.properties`, the head office WAR): `ownership.catalogue=ERP`
    (customers and supply kept here: `headoffice.supply.source=HEAD_OFFICE`; ParaFendri reads no supply invoice and
    posts no store order), `headoffice.stock.enabled` as the customer wants, `erp.connector=parafendri`,
    `erp.sync.enabled=true`, and the five `erp.parafendri.*` keys of the store (`base-url`, `company-id`, `domain`,
    `username`, `password`). No `DEFAULT_LOCATION` on a head office: the connection check after the start warns that it
    is empty (the company is still checked).
  - **The first run**: start the head office (the seeding makes `SYNC_CATALOGUE`, disabled, hourly); on the points page
    add the six points de stock, their codes the BC location codes `PV-GREMDA`, `PV-LAFRANE`, `PV-MALL-SF`, `PV-NABEUL`,
    `PV-SOUSSE`, `PV-TANIOUR`; run `SYNC_CATALOGUE` once by hand (the tree, then the items of each point in list order,
    then the barcodes until caught up); then enable it. Expected first run, from the live times of 2026-11-01 (13,165
    rows per point): reads about 6 × 3.6 s for `stockPoints` and about 4 s for `barCodes` (14 pages); writes 13,165
    items, about 79,000 rows of points and 13,165 barcodes: about 2 to 4 minutes. Later runs read the changes only.
  - Tests: `ParafendriCatalogueSourceTest` (the samples of steps 2 to 4: the four levels, the items of one point whole
    and from its checkpoint, the cursor from 0 and after a position, a full page completed with its last millisecond, the
    barcodes by item, the filters, the ability declared), `ErpAbilityBeansTest` in network-tests (the engine's 7 beans
    with a connector that keeps points de stock on such a head office only; the ParaFendri store of configs/customers,
    a store and a head office without the catalogue from the ERP with `erp.connector=parafendri`: the connector, no
    engine, no catalogue source, no stock point bean), `ErpAbilitiesTest` (the abilities), the live test (GET only):
    the source's tree, the items of `-Dparafendri.location` and two pages of the cursor.
- Tests (in the project): `ParafendriRestClientTest` (mock server, the sample `companies.json`: two companies, one the
  configured id; next links, an unknown id, an HTTP 401, GET only, the login's host; step 1, the sample
  `locations.json` with the six points de vente PV-GREMDA, PV-LAFRANE, PV-MALL-SF, PV-NABEUL, PV-SOUSSE, PV-TANIOUR:
  the address, a code found or not, next links, an HTTP 404), step 2: `ParafendriMapperTest` (the sample
  `itemCategories.json`: COS, COS-COF, COS-COF-PAR, COS-PAR and a section, an orphan famille kept and noted, an orphan
  sous-famille, a section under a famille, a level 4 row and a blank code left out) and `ParafendriConnectorTest` (the
  four fetches, one GET each, what the log receives, a failed read), step 3: `ParafendriItemsMapperTest` (the sample
  `stockPoints.json` against the tree of `itemCategories.json`: the fields, the price as received, the VAT rounded, the
  unit, the three blocks and the zero price, codes outside the tree, the empty date, the four left-out reasons), the
  items in `ParafendriConnectorTest` (the tree then `stockPoints`, the checkpoint's `ge`, the log without the rows, no
  `DEFAULT_LOCATION`), the filter and the paging in `ParafendriRestClientTest`, the unit in core's
  `ErpItemImportLookupsTest`; step 4: `ParafendriBarcodesMapperTest` (the sample `barCodes.json`),
  `ParafendriBarcodesConnectorTest` (a first run reads all; an item added later gets its barcode through the read of
  the run's items; a row read twice kept once; the run's items used once; items read whole: no read per item), the
  address and the batches of 20 in `ParafendriRestClientTest`, `ParafendriStartupCheckTest`,
  `ParafendriConnectionCheckTest` (step 1: all found, Business Central down, an HTTP 503, the company missing,
  `DEFAULT_LOCATION` empty, the location missing, the locations page or the location failing; no exception, its own
  daemon thread); `ParafendriLiveConnectionTest`, skipped unless `-Dparafendri.live=true`, reads the companies and (step
  1) the locations of a real Business Central and checks `-Dparafendri.location` (PV-GREMDA by default), with the
  outside file named by `-Dparafendri.file` (no default; never the customer's production without Zein's word).
- **Stock in all locations (3.6.0, `LOCATION_STOCK`)**: `fetchLocationStock(itemNo)` reads the page **`stockLevels`** (3.7.0: **`storeStockLevels`**, same filter, "ZEN own stores: one reference point de stock")
  (GET only; fields `id`, `locationCode`, `itemNo`, `inventory`, `lastModifiedDateTime`; one row per item per location):
  `companies(<id>)/stockLevels?$filter=itemNo eq 'X'` (a quote doubled), next links followed, no `$select`. Checked on
  the ParaFendri test BC on 2026-12-03: six rows in about 50 to 80 ms. `ParafendriMapper.storeStockLevels` keeps the rows in
  the ERP's order, leaves out a blank `locationCode`, a row of another `itemNo` and the same location twice (the first
  kept), keeps the quantity as given (0, decimals, negatives; null stays null). Called live inside `ErpQuickCalls.run`
  (5 s to connect, 30 s to answer); never stored. `ParafendriReadException` implements `ErpCallFailure`. Tests:
  `ParafendriLocationStockTest` (the sample `storeStockLevels.json`, six locations), the ability in
  `ParafendriCatalogueSourceTest.declared`. The feature: `docs/modules/location-stock.md`.
- **Later step: the status on screen.** The connection check is a log line only. Showing it to the user means a small
  change in core: record it in the communications log (`erp_communication`, the admin page) or add a "test connection"
  button (an endpoint asking the connector through erp-api). In network-tests the pinned lists name it (`ErpConnectorTest`, `ThirdConnectorTest`, `OutsideFileUpgradeTest`,
  `ErpAbilitiesTest`, `ErpAbilityBeansTest`) and both proof records have the store's file (`configuration-keys.txt`:
  its section, and `erp.parafendri.*=(none)` in every other configuration; `installation-beans.txt`: its line).

## Head office catalogue from the ERP pages (`erp.happyness`)

The head office reads its catalogue from the ERP pages of one location (details in `head-office.md`, "the connector
navpospages"). Items of the ERP (`item.erp_external_id` set) no longer in the location are handed inactive, never
deleted, **whatever their number** (since 2026-10-08; the old `deactivate-guard-percent` key is gone; since code cleanup
step 8 a line left in a file stops the startup). The only refusal: when the ERP answers 0 rows for the location, nothing is deactivated and the summary
warns "the ERP answered no item for the location: N items not deactivated" (an empty answer is a broken connection or
a wrong location code, never a cleanup). Hand-made items, packs made at the head office and `TAX_STAMP` have no ERP id
and are never touched.

One items run applies **all** its changes (new, changed, deactivated) in packets of `erp.happyness.packet-size` (default
500, formerly `max-changes-per-run`), each packet in its own transaction with the store change rows; a failed packet ends the
run in error and the next run goes on with what is left; one items run at a time. Its summary says what was applied (`new`,
`changed`, `deactivated`, `applied`, `packets`). A blank `Description` never replaces the name of an item already at the head
office.

One barcode run goes on until it has caught up, the same way: every item waiting for its barcodes, then the cursor on
`Entry_No` page after page until the ERP answers no row, packet after packet; the cursor is saved after each packet and never
passes a row not saved. Summary: `read`, `leftOut`, `itemsNeedingBarcodes`, `cursorFrom`, `cursorTo`, `pagesRead`, `applied`,
`packets`, `caughtUp`.
