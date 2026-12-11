# Réception transfert (receiving the ERP's transfers)

**Status**: 3.6.0, back end built (branch `feature/transfer-reception`, steps E1, C1, C2, B1 to B5); the screens come
next. Mock tests only: no live Business Central test yet (L1).

A store whose goods come from its ERP receives the **transfers** the ERP shipped to it (Business Central transfer
orders, "in transit" to the store's location). The store opens a reception on a transfer, **counts the goods by scanning
them** (one scan = one piece), then validates: the counted quantities are received in the ERP, which posts the receipt
and keeps the store's stock. Nothing is written to the store's own stock or costs: the ERP owns them.

## Where it exists

| Key | Values | Absent |
|---|---|---|
| `transferreception.enabled` | `true` \| `false`, trimmed, any case; blank = `false` | `false` |

- A store's line; the store type file states `false`, `docs/config/reference-store.properties` has the commented line.
- `true` is accepted only on a **store whose supply is the ERP's** (`ownership.supply=ERP`) with a connector that
  receives transfers (`ErpAbility.TRANSFER_RECEPTION`: **parafendri**; 3.7.0: **zen** on a ZEN own store). Otherwise the start stops, naming the
  key: a head office (`a head office receives no transfers`), another supply, another connector, or a value other than
  true or false (`NodeOwnership.isTransferReceptionSet`, checked by `ApplicationModeService` at the start).
- `GET /config` `transferReceptionEnabled`; the startup summary says `transfer reception on`.
- **Off**: every `/transfer-receptions` URL answers 404 `{error}`. The tables exist, empty.

### Rights

`read:admin-transfer-receptions` (the history, the transfers in transit, a reception) and
`write:admin-transfer-receptions` (open, scan, reset, cancel, validate, verify); without one, 403
`TRANSFER_RECEPTION_FORBIDDEN`. Where the module is on (`ZZDataInitializer`):
- **ADMIN** gets both at every start (topped up, as every ADMIN permission).
- **RESPONSIBLE** gets both **once**: on a new database, or at the first start with the module on. The read-only
  General Setup row `TRANSFER_RECEPTION_RIGHTS_GIVEN` (its value: when) records it; later starts leave RESPONSIBLE
  alone, so rights removed on the Roles page stay removed. To give them again: on the Roles page.

## Database

The section `transfer-reception` of `db/3.6.0/update.sql` (`transfer-reception.sql` of its own during the
development; a store only: a database where a role holds a `till:` right, never `ho_store` absent, which a store made
before the two WARs has, empty; after 3.5.0; may run again; every object guarded; it prints what it created, or that
everything was there; UTF-8: `sqlcmd ... -I -f 65001`). Every store gets it with the 3.6.0 script, before the first
start of the 3.6.0 WAR: the filtered unique index exists only through the script (`ddl-auto=update` cannot make it). It sets `QUOTED_IDENTIFIER ON` itself; a fix of `transfer_reception` by hand with
sqlcmd afterwards needs `-I` (the filtered index, as for `sales_header` from 3.6.0).

- `transfer_reception`: one reception of a transfer. `bc_transfer_id`, `transfer_no`, `transfer_from_code` /
  `_name`, `transfer_to_code` (the store's location), `shipment_date`, `receipt_date`, `status` (nvarchar(20), default
  `IN_PROGRESS`), `posting_date`, `validated_by`, `validated_at`, `bc_receipt_no`, `completely_received`,
  `verified_by_reading`, `last_error` (1000), `last_error_code` (nvarchar(40), its code: see "The refusal codes"),
  the `_BaseEntity` columns. `ix_transfer_reception_created` (the history).
  **`ux_transfer_reception_open`**: unique (`transfer_to_code`, `transfer_no`) `WHERE status IN ('IN_PROGRESS',
  'TO_VERIFY')`: one open reception per transfer.
- `transfer_reception_line`: one line of the ERP in transit when the reception was opened (or added at validation,
  e4). `bc_line_id` (unique per reception), `line_no`, `item_no`, `variant_code`, `description`, `unit_of_measure_code`,
  `item_id` (the local item, null when absent; no foreign key), `qty_in_transit`, `qty_counted` (default 0),
  `bc_qty_received_before` (the snapshot of the validation).

## The ERP calls (ParaFendri, BC 28, API `sat/zsretail/v1.0`)

| Call | Business Central | Timeout | Log |
|---|---|---|---|
| The transfers in transit | GET `transferOrders?$filter=transferToCode eq '<DEFAULT_LOCATION>'` (headers) | quick | `READ_TRANSFERS` |
| One transfer | GET `transferOrders?$filter=number eq 'N' and transferToCode eq 'L'&$expand=transferOrderLines` (every page of lines) | quick | `READ_TRANSFERS` |
| A line's quantity to receive | PATCH `transferOrders(id)/transferOrderLines(lineId)` `{qtyToReceive}`, `If-Match: *` | quick | `RECEIVE_TRANSFER` |
| The receipt | POST `receiveTransfer` `{transferOrderNo, postingDate}` → `receiptNo`, `completelyReceived` | 120 s | `RECEIVE_TRANSFER` |

- Every call goes through `ErpSynchronizationManager`: one row per HTTP call in the ERP communications log.
- "Quick" = `ErpQuickCalls` (ParaFendri: 5 s to connect, 30 s to answer): someone waits at the screen. The receipt uses
  the connector's own `parafendriReceiptRestTemplate` (5 s / 120 s) whoever calls.
- 3.7.0, a ZEN own store (step Z9): the same four calls on ZEN's Business Central (the same API), copied into
  `connectors/zen` (`ZenStoreTransfers`, `zenReceiptRestTemplate` 5 s / 120 s). Each line keeps its `itemNo` and
  `variantCode` apart, as ParaFendri's: the store finds its item by NAV item number and variant (`item.nav_item_no`,
  `item.variant_code`, written by the ZEN catalogue import), the same item as the code `itemNo~variantCode`.
- 3.7.0 (step Z10): a line names its local item as the till does, "name — variant" (`variantDescription` on the line,
  `itemLabel` on the page; the search finds it too), so two variants of one item read apart. An item without variants:
  its name alone, as before.
- The store's location is General Setup `DEFAULT_LOCATION`. A transfer no longer listed (nothing left in transit) is
  "gone". BC's default quantity to receive on a line is all that is in transit.

## The flow

1. **The transfers** (`GET /transfer-receptions/transfers`): read now from the ERP, each with the reception open on it
   here (`openReceptionId`, `openReceptionStatus`) and `validatedReceptions`, the number of its receptions this store
   validated (a transfer still in transit after one was received in part: the list says "Reçu en partie" while no
   reception is open on it; "Recevoir" stays). This store's table is read twice for the whole list (the open receptions,
   then the validated counts by transfer number, `TransferReceptionRepository.countByTransfer`, at most 1,000 numbers
   a statement), never once per transfer; no other ERP call.
2. **Open** (`POST /transfer-receptions {transferNo}`, 201): the transfer read with its lines; every line with something
   in transit (> 0) copied at 0, with its local item: the item whose code is the ERP item number, else whose ERP id is;
   a line with a variant: the item of that NAV item number and variant. 409 `RECEPTION_ALREADY_OPEN {id}` while one is
   IN_PROGRESS or TO_VERIFY (also when two users open at once: the unique index refuses the second).
3. **Count** (`POST /{id}/scan {code}`): the code's item (an active barcode, else an item code) gets +1 on its first line
   not full, in the ERP's line order. **Reset** (`POST /{id}/lines/{lineId}/reset`): a line back to 0. Both answer
   with **the one line and the totals only** (`TransferReceptionCountDTO`: `id`, `status`, `line`, `lineCount`,
   `totalInTransit`, `totalCounted`), never the whole reception: the server reads that line again, its item (a scan
   knows it already) and the totals in one query, not every line and its item. A line's state: `SCANNABLE`,
   `ABSENT_ITEM`, `UNIT_NOT_SCANNABLE`. Opening a reception and `GET /{id}` give the whole reception with its lines.
4. **Validate** (`POST /{id}/validate`, no body), in this order:
   1. the reception is **taken**: one conditional UPDATE IN_PROGRESS → TO_VERIFY, committed. From here no scan, reset,
      cancel or second validation passes (409): the counts no longer change.
   2. the transfer is **read again**. If it differs from the reception (e4: a new line in transit, another quantity in
      transit, a count above what is now in transit), the reception's lines are brought to the ERP's (new lines at 0,
      quantities replaced, counts kept) and 409 `TRANSFER_CHANGED {newLines, changedLines, linesToReset}`: check and
      validate again (a line counted above its quantity must be reset first). A transfer gone: 409
      `TRANSFER_NOT_FOUND` (received or deleted in the ERP: cancel the reception).
   3. each line's ERP `quantityReceived` is kept (`bc_qty_received_before`); `posting_date` = the store's date of today;
      `validated_by` = the user.
   4. **PATCH** every ERP line whose `qtyToReceive` differs from the count: the count on a counted line, **0 on every
      line not counted** (absent items, other units, lines left at 0, lines with nothing in transit that still carry a
      quantity). One call each, in order; the first failure stops before the receipt.
   5. **POST** the receipt. Received: `VALIDATED`, `bc_receipt_no`, `completely_received`, `validated_at`.
   - Any failure before the POST (read, PATCH, TRANSFER_CHANGED, NOTHING_COUNTED): back to `IN_PROGRESS`, the text in
     `last_error`, `posting_date` and `validated_by` emptied, the snapshots forgotten.
   - The POST refused (BC's 400): back to `IN_PROGRESS`, BC's French text in `last_error`, 502 `ERP_REFUSED {message}`.
     Not reached (nothing sent): back to `IN_PROGRESS`, 503 `ERP_UNREACHABLE`.
   - **No answer** (a timeout, a connector exception, an unknown failure): the ERP may have received it. The reception
     **stays `TO_VERIFY`** (200, the reception with its `last_error`): verify before anything else.
5. **Verify** (`POST /{id}/verify`, only a TO_VERIFY reception): the transfer read again and each line's
   `quantityReceived` compared with its snapshot:
   - the transfer gone from the ERP: `VALIDATED`, `completely_received`;
   - every line received by exactly its count (0 on the lines not counted): `VALIDATED`;
   - in both: `verified_by_reading = 1`, **`bc_receipt_no` stays empty** (the receipt number is not known by reading);
   - nothing received on any line: back to `IN_PROGRESS` (validate again);
   - anything else: stays `TO_VERIFY`, `last_error` names the lines that differ ("line 20000: counted 2, received 0"):
     look at the transfer in the ERP;
   - no snapshot (the application stopped right after taking the reception, before step 3): nothing was sent, back to
     `IN_PROGRESS` without calling the ERP.
6. **Cancel** (`POST /{id}/cancel`, only IN_PROGRESS): `CANCELLED`, kept in the history with its counts; nothing sent to
   the ERP; the transfer can be opened again.
7. **History** (`GET /transfer-receptions?status=&from=&to=&page=&size=`): the store's receptions, newest opened first,
   read here only (no ERP call). `status` one of the four (any case), `from` / `to` the day opened (`yyyy-MM-dd`, both
   included), each optional; `page` from 0, `size` 20, at most 100. Each reception without its lines: `lineCount`,
   `totalInTransit`, `totalCounted`. `GET /{id}` gives one with its lines.

## The statuses

| Status | Meaning | Next |
|---|---|---|
| `IN_PROGRESS` | being counted | scan, reset, cancel, validate |
| `TO_VERIFY` | taken by a validation; after a receipt without answer, the ERP may have received it | verify |
| `VALIDATED` | received in the ERP (by its answer, or by reading it: `verified_by_reading`) | none |
| `CANCELLED` | given up here, nothing sent to the ERP | none (kept in the history) |

At most one `IN_PROGRESS` or `TO_VERIFY` reception per transfer (`ux_transfer_reception_open`).

## The rules

- **Scan only.** No endpoint and no field takes a counted quantity: a scan is +1 (`POST /{id}/scan` reads `code` only),
  a reset is 0. Each is one conditional UPDATE (`TransferReceptionLineRepository.countOne`, `resetCount`) that also
  requires the line's ceiling (`qty_counted + 1 <= qty_in_transit`) and the reception IN_PROGRESS: two people scanning
  at once never count above what is in transit, and nothing is counted once the validation took the reception.
- **Not scannable, stays at 0** (no BC barcode lookup in v1): a line whose item is not in the store (`ABSENT_ITEM`), a
  line in another unit than the item's, or with a quantity in transit that is not whole (`UNIT_NOT_SCANNABLE`). Units
  compare trimmed, any case; a blank unit on either side counts as the same. Such lines stay in transit in the ERP (PATCH
  0 at validation).
- **The posting date** is the store's date of today, set by the back end at validation. The client sends none and the
  page shows it read only.
- **One validation or verification of a reception at a time** in the application (`TransferReceptionValidation.RUNNING`;
  one Tomcat per store): a second one gets 409 `VALIDATION_RUNNING`, so a verification never runs into a validation
  still sending.
- **The ERP stays the reference**: the store writes no stock movement and no cost for a transfer.

## The refusal codes

Every refusal: `{error, code, params}` (`TransferReceptionException`).

| Code | HTTP | When |
|---|---|---|
| `BARCODE_UNKNOWN` | 400 | scan: no item has this barcode or code (`params.code`) |
| `ITEM_NOT_ON_TRANSFER` | 400 | scan: the item is not on the transfer |
| `LINE_FULL` | 400 | scan: every line of the item is counted up to its quantity in transit |
| `UNIT_NOT_SCANNABLE` | 400 | scan: the item's lines are in another unit or not whole (`unit`, `itemUnit`) |
| `TRANSFER_NUMBER_REQUIRED` | 400 | open without a number |
| `INVALID_FILTER` | 400 | history: unknown status, or `from` after `to` |
| `TRANSFER_RECEPTION_FORBIDDEN` | 403 | the read or write right is missing (`permission`) |
| `RECEPTION_NOT_FOUND`, `LINE_NOT_FOUND` | 404 | no such reception, or the line is not the reception's |
| `TRANSFER_NOT_FOUND` | 404 at open, 409 at validation | the transfer is not (or no longer) in transit to this store in the ERP |
| `RECEPTION_ALREADY_OPEN` | 409 | open: a reception of the transfer is IN_PROGRESS or TO_VERIFY (`id`) |
| `NOTHING_IN_TRANSIT` | 409 | open: the transfer has nothing left in transit |
| `RECEPTION_NOT_OPEN` | 409 | scan, reset, cancel, validate on a VALIDATED or CANCELLED reception (`status`) |
| `TO_VERIFY` | 409 | scan, reset, cancel, validate on a TO_VERIFY reception: verify first |
| `NOT_TO_VERIFY` | 409 | verify on a reception that is not TO_VERIFY (`status`) |
| `VALIDATION_RUNNING` | 409 | the reception is being validated or verified right now |
| `NOTHING_COUNTED` | 409 | validate with every line at 0 (no ERP call) |
| `TRANSFER_CHANGED` | 409 | validate: the ERP's transfer changed (`newLines`, `changedLines`, `linesToReset`) |
| `ERP_REFUSED` | 502 | the ERP refused a PATCH or the receipt (`message`: its text; `lineNo` for a PATCH) |
| `ERP_UNREACHABLE` | 503 | the ERP could not be read, or a PATCH or the receipt could not be sent (`detail`) |
| `ERP_LOCATION_NOT_SET` | 409 | 3.7.0: the store's location (General setup `DEFAULT_LOCATION`) is not chosen: the connector refused before any call (`ErpStoreLocationMissingException`), nothing read (`detail`: its text); the list page says to choose it in General setup, without "Try again" |

**`last_error_code`** (the reception's `lastErrorCode`): the code of `last_error`, so that the page shows it in
its language; both are emptied together. A failure of a validation leaves its refusal's code (`ERP_REFUSED`,
`ERP_UNREACHABLE`, `ERP_LOCATION_NOT_SET`, `TRANSFER_CHANGED`, `TRANSFER_NOT_FOUND`, `NOTHING_COUNTED`); a receipt without answer
`TO_VERIFY`; a verification `NOT_RECEIVED` (nothing received, or nothing sent: back to IN_PROGRESS, validate again)
or `RECEIVED_DIFFERENTLY` (stays TO_VERIFY; `last_error` lists the lines). These last two are never a refusal. With
`ERP_REFUSED`, `last_error` is the ERP's own message as it came (the page shows it inside its sentence); otherwise
an English text, shown only when there is no code (an unexpected failure, or a row from before the column).

## Known side effect

After a validation stopped once its PATCHes were made (a refused or unreachable PATCH or receipt, a TRANSFER_CHANGED
does not count: it stops before any PATCH), **BC keeps the quantities to receive the store set**: the count on the
counted lines, 0 on the others. The next validation sets them again. But if the reception is then **cancelled**, BC
keeps those values until someone changes them there (in BC: the transfer's "Qty. to Receive", or "Autofill Qty. to
Receive"). A cancel sends nothing to the ERP.

## Code

- erp-api: `ErpConnector.fetchTransfersInTransit`, `fetchTransferInTransit`, `setTransferLineQuantityToReceive`,
  `receiveTransfer`; `ErpTransferOrderDTO`, `ErpTransferOrderLineDTO`, `ErpTransferReceiptResult`; `ErpFailure`.
- connectors/parafendri: the four calls, `ParafendriTransferMapper`, the receipt's RestTemplate; the descriptor declares
  `ErpAbility.TRANSFER_RECEPTION`.
- connectors/zen (3.7.0, step Z9): `ZenStoreTransfers` (own store only), `ZenTransferMapper`, `ZenConfig`'s receipt
  RestTemplate.
- core: `ErpSyncOperation.READ_TRANSFERS`, `RECEIVE_TRANSFER`; `ErpSynchronizationManager.pullTransfersInTransit`,
  `pullTransferInTransit`, `setTransferLineQuantityToReceive`, `receiveTransfer`; the switch (`NodeOwnership`,
  `ApplicationModeService`) and the rights (`ZZDataInitializer`).
- store, `com.digithink.zsretail.store.transfer`: `model` (the two entities, `TransferReceptionStatus`), `repository`,
  `dto`, `service.TransferReceptionService` (transfers, open, scan, reset, cancel, history),
  `service.TransferReceptionValidation` (validate, verify), `controller.TransferReceptionAPI`,
  `TransferReceptionException`.
- Tests: `TransferReceptionServiceTest`, `TransferReceptionValidationTest`, `TransferReceptionHistoryTest` over
  `TransferTestBed` (H2, the real repositories and communications log) and `FakeBc` (a Business Central of transfers
  in memory); `TransferReceptionAPITest`, `TransferReceptionTableTest`; `TransferReceptionKeyTest` (network-tests).
  The concurrent open (the filtered unique index) cannot be tested on H2; the service's check before inserting is.
