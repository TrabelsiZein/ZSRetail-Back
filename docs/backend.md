# Backend Notes

- `TransactionStatus` enum removed `DRAFT`; pending/cancelled sales excluded from session totals.
- Customer API prevents deleting the special PASSENGER customer.
- General setup API blocks updates to read-only entries.
- **PaymentMethod Entity**: Added `displayOrder` field (Integer) to control display order in POS. Initializer service sets order: 1=CLIENT_ESPECES, 2=CLIENT_TPE, (3.2.0: 3 and 4, TICKET_RESTAURANT and CHEQUE_CADEAU, no longer seeded), 5=CLIENT_CHEQUE, 6=CLIENT_TRAITE, 7=DEPOT_BANQUE, 8=RETURN_VOUCHER, 9=VIREMENT_BANCAIRE, 10=RETENUE_SOURCE.
- **Payment methods** (rows of `payment_method`; 3.2.0: one row at most per `PaymentMethodType`, the filtered unique index `ux_payment_method_type`, and any number without type, see "Payment methods 3.2.0" below): the seed (`ZZDataInitializer.initPaymentMethods`, a new database only) uses the type name as the code. The code is what the ERP receives as the payment class (`PaymentHeader.paymentClass`, `SessionExportService`) and what the store sends to its head office; the admin edits it on the Payment Methods page, with the active switch. Every screen that offers a method (payment, split bill, payment change, session closure) keeps only the active ones; the API does not refuse an inactive one. A non-cash payment reaches the ERP only when the ticket has a customer.
- **Retenue à la source** (`RETENUE_SOURCE`, 3.1.0): seeded and added by `db/3.1.0/update.sql` **inactive**, with the neutral code `RETENUE_SOURCE`, so nothing changes for an installation until its admin switches it on and types the ERP code (EMTOP: `ENCAISS-RS-CLT`) as its code. The script inserts it only when no row of the type exists (and the code is free): EMTOP's row from hotfix 1.12.1 (active, `ENCAISS-RS-CLT`) stays as it is. No title number. Tests: `ZZDataInitializerPaymentMethodsTest`, `PaymentMethodScriptTest`.
- **Payment methods 3.2.0, step 1** (model and conversion; the admin screen, the ticket types, the till and the ERP come
  in the next steps): `PaymentMethod.type` is nullable, a method without type being one the code has no rule for (the
  admin's, from step 2); the eight types left (`CLIENT_ESPECES`, `CLIENT_CHEQUE`, `CLIENT_TPE`, `CLIENT_TRAITE`,
  `DEPOT_BANQUE`, `RETURN_VOUCHER`, `VIREMENT_BANCAIRE`, `RETENUE_SOURCE`) stay one row each through the filtered unique
  index `ux_payment_method_type` (`type IS NOT NULL`), not a JPA constraint (SQL Server's would refuse a second NULL).
  New columns: `behaviour` (`PaymentMethodBehaviour`: `AMOUNT`, every method of before, null read as it;
  `SCANNED_TICKETS` from step 3) and `title_number_length` (the exact length of the N° titre when the method requires
  one, null = any; `SalesHeaderService.validateAdditionalPaymentFields`, `Payment.vue`), which replaces the four settings
  `PAYMENT_METHOD_<type>_TITLE_NUMBER_LENGTH`. `TICKET_RESTAURANT` and `CHEQUE_CADEAU` are no longer types: a new database
  does not get them; an existing one keeps its two rows as methods without type, behaviour `AMOUNT`, code, name, active,
  order, switches and payments untouched, the length of their setting copied. `PaymentMethodsUpgrade` (JDBC, at each
  start, before any JPA read of the table) and `db/3.2.0/update.sql` run the same six statements: the unique constraint
  on `type` dropped (its name read), `type` nullable, the index, the two columns, then in one transaction the lengths
  copied, the two rows converted, `behaviour` filled, the four settings deleted. The filtered index needs
  `QUOTED_IDENTIFIER` and `ANSI_NULLS` on for every write of the table (JDBC and SSMS have them; `sqlcmd` needs `-I`).
  Back to 3.1.2 on such a database (APP_VERSION set back by hand): see CHANGELOG 3.2.0, "Before deployment". Tests:
  `PaymentMethodsUpgradeTest`, `ZZDataInitializerPaymentMethodsTest`, `SalesTitleNumberLengthTest`.
- **Startup order (3.2.0)**: `ZZDataInitializer` is `@DependsOn("appVersionGuard")` and `JdbcCatalogueState` asks for the
  guard first (an `ObjectProvider`, so a test context without the guard keeps working), so a
  database of another version is refused before the initializer writes anything (before, the order came from the
  classpath scan, and on a head office `HeadOfficeErpJobs`, which takes the initializer in its constructor, could create
  it first). Still before the guard, as on every 3.x: Hibernate's `ddl-auto=update` (it adds the new columns, nullable).
  Proved on a store database at 3.1.2: the 3.2.0 start refused, the payment methods and settings untouched
  (`StartupOrderTest` pins the annotations).
- **Payment methods 3.2.0, step 2** (the admin adds and edits methods): `PaymentMethodAPI` puts `PaymentMethodService`'s
  rules in front of the generic CRUD. POST, PUT and DELETE need `write:admin-payment-methods` (403; ADMIN has it), the
  reads stay open to a logged user (the till, the closing, the payment change). A created method has no type and the
  behaviour `AMOUNT`, whatever is sent; an update saves the stored row with what may change: code, name, description,
  order, active and the N° titre length on every method, the switches (N° titre, due date, drawer name, bank) only on a
  method without type; never the type or the behaviour. The code is unique. A refusal is 400 (deletion: 409) with
  `{error, reason}` (`CODE_REQUIRED`, `NAME_REQUIRED`, `CODE_TAKEN`, `LENGTH_INVALID` 1-255, `FIXED_TYPE`, `IN_USE`,
  `FORBIDDEN`). Deletion is refused for a fixed type and for a method used by a payment, a payment change (old or new)
  or a session count line: it is switched off. The N° titre has three states with the new `askTitleNumber` (column
  `ask_title_number`, also added by `db/3.2.0/update.sql`): off, optional (asked, a card's slip number), required
  (`requireTitleNumber`); the length is checked on a N° titre given in both (`SalesHeaderService.asksTitleNumber`), and
  a payment change keeps it. A method without type is a non-cash method everywhere: the till, the closing window,
  tickets X/Z, the journal, the ERP export (a header per code, a line per payment with its N° titre), the head office
  (the copies carry the code and name; the head office needs no row for it). Changing a code is allowed (no lock, a NAV
  code is often typed after the first sales); the payment rows already exported or copied keep the old code, the others
  take the new one (the ERP rows of a session are made at the sale and rebuilt by a payment change; the head office copy
  is made when it is sent). Tests: `PaymentMethodServiceTest`, `PaymentMethodAPITest`, `SessionExportMethodWithoutTypeTest`,
  `methodWithoutType` in `SessionReportServiceTest` and `DayJournalServiceTest`, `methodUnknownToTheHeadOffice` in
  `ConsolidatedSalesServiceTest`.
- **Payment methods 3.2.0, step 3** (accepted tickets, the barcode parser, the admin screen; the till takes them at
  steps 4-5): a method of behaviour `SCANNED_TICKETS` owns its accepted tickets, `AcceptedTicket` (table
  `accepted_ticket`, core): issuer, ticket code (digits, the barcode's prefix: positions 1 to its length), deduction
  (0-100 %, 2 decimals, default 0), validity (`validityMonths` after the end of the printed year, default 1 = until 31
  January of the next year; null = no check), barcode layout (`BarcodeLayout`, embedded: total length and the
  position / length of the face value in millimes, the year in 2 or 4 digits, the serial, optional; default 28 digits,
  4-9, 10-11, 12-28), active. `AcceptedTicketService` (core since 3.12.0) keeps the rules: lines only on a scanned-tickets method,
  two lines of the same total length whose codes are equal or one starts the other refused whatever their method or
  switch (so a barcode matches one line at most). `TicketBarcodeParser` (core, pure: barcode, date, lines, the method
  expected) gives the reading: line, method, issuer, face value (TND), year, serial, valid until, value counted (face
  value minus the deduction, half up to the millime) and a status `OK`, `NOT_DIGITS`, `UNKNOWN_TICKET`, `WRONG_LENGTH`,
  `OTHER_METHOD` (the line is another method's), `LINE_INACTIVE`, `EXPIRED`; the longest code wins among the lines of
  the barcode's length (a defence: the rules prevent overlaps). `AcceptedTicketAPI`: `/payment-method/{id}/tickets`
  (list, add, edit, delete), `/tickets/common?kind=MEAL|GIFT` (the six common issuers of `CommonTicketIssuers`, the one
  place they are written, added inactive, a code that would overlap skipped), `/tickets/test?barcode=&date=` (the
  reading, nothing stored); reading and testing need `read:admin-payment-methods` (or the write right), the changes
  `write:admin-payment-methods`; `GET /payment-method/ticket-counts` (lines per method). The behaviour is chosen at
  creation and changes only on a method without type with no payment and no line (`BEHAVIOUR_LOCKED`); a
  scanned-tickets method asks no N° titre or other detail; a method with lines is not deleted (`HAS_TICKETS`). Until
  step 5 a scanned-tickets method pays nothing: the sale, the split bill and the payment change refuse it
  (`SalesHeaderService.refuseScannedTickets`) and the till's screens do not offer it. A new store database gets two
  inactive scanned-tickets methods, Ticket Restaurant (the six repas issuers) and Chèque Cadeau (the six cadeau
  issuers), lines inactive; a new head office too since 3.14.0; an existing database gets nothing (its admin adds the issuers). The
  table is created by `db/3.2.0/update.sql` (the foreign key `fk_accepted_ticket_payment_method` named as in the
  entity) and by Hibernate at a start otherwise. Tests: `TicketBarcodeParserTest` (the real tickets 031 Servimax Repas
  and 042 Sodexo Cadeau), `AcceptedTicketServiceTest`, `CommonTicketIssuersTest`, `PaymentMethodServiceTest`,
  `ZZDataInitializerPaymentMethodsTest`.
- **Payment methods 3.2.0, step 3b** (settings on the card, send to the ERP): the cash method's `PLAFOND_ESPECE`,
  `AUTO_ADD_CASH_PAYMENT_ON_PAYMENT_PAGE` and `ENABLE_CASH_DISCREPANCY_CHECK` and the return voucher's
  `RETURN_VOUCHER_VALIDITY_DAYS` stay in `general_setup`, read where they always were; General setup no longer shows them,
  the method's card does: `GET / PUT /payment-method/{id}/settings` (`PaymentMethodService.SETTINGS` by type, the right
  `write:admin-payment-methods`, only the keys of the method's type, BOOLEAN true / false, NUMBER a whole number from 0,
  `PLAFOND_ESPECE` a number from 0 or empty, saved by `GeneralSetupService.updateFromAdmin`: read-only rows, value checks
  and change log as from General setup). `PaymentMethod.sendToErp` (column `send_to_erp`, default on) replaces
  `ERP_SKIP_CHEQUE_PAYMENTS` and the return voucher's type test in `SessionExportService.createPaymentHeadersAndLines`
  (`sentToErp`: off, or the return voucher, is not sent; the voucher count of the session DTO stays by type);
  `PaymentMethodsUpgrade` and `db/3.2.0/update.sql` set it once (the voucher off, the cheque off when the setting was
  true, the others on) and delete the setting; the initializer no longer creates it; the voucher stays off on update. A
  switch changed applies to the sales made after: the rows already made in a session not synchronised stay as they
  are; a payment change rebuilds its session's rows (only while nothing of it is synchronised) with the switches of the
  moment. The rebuild now also makes the rows of the ticket whose payment changed when it had none (a ticket paid only
  with a method not sent, changed to one that is, never reached the ERP before), never of a split ticket. A refusal
  carries its details (`CODE_CONFLICT`: the ticket overlapped, its issuer, code and method); `GET
  /payment-method/{id}/behaviour-locked`; `/payment-method/ticket-counts` gives `{total, active}` per method. Tests:
  `SessionExportNavSimulationTest` (the real export and sync manager, a recording NAV that can refuse a class),
  `DynamicsNavPaymentLineTest` (network-tests: the EMTOP line DTO), `PaymentMethodServiceTest`, `PaymentMethodsUpgradeTest`.
- **Payment methods 3.6.0, loyalty rule C**: `PaymentMethod.givesLoyaltyPoints` (column `gives_loyalty_points`, null =
  yes, on every method, the fixed ones and the return voucher included), the part of a ticket paid with a method that
  gives none earns no points; read at the sale only (a payment change does not recalculate). `docs/modules/loyalty.md`,
  "Payment methods that give points".
- **Payment methods 3.11.0 (ZEN)**: `PaymentMethod.showSystemAmountAtCount` (column `show_system_amount_at_count`, null =
  off), the system amount shown at the count, never on cash (400 `CASH_ALWAYS_BLIND`); `GET /cashier-session/current/system-amounts`
  and the event `SESSION_AMOUNTS_CHANGED` of the cashier's closing. `docs/modules/cash-sessions.md`, "System amounts shown at the count".
- **Payment methods 3.2.0, step 4** (the sale path of scanned tickets; the till's scan card is step 5): a payment entry of a
  `SCANNED_TICKETS` method carries `barcodes` in scan order and no amount (one sent is ignored; the API no longer asks one
  there). `ScannedTicketService.pay` reads each barcode again (`TicketBarcodeParser`, today), then counted = face value -
  deduction (to the millime), applied = min(counted, what is left to pay), excess = counted - applied (kept by the store:
  no change, cash back or voucher): one payment per ticket (title number = the barcode, amount = applied) and its
  `ScannedTicketPayment` (table `scanned_ticket_payment`, store, one to one with the payment): the barcode, the live
  barcode, the accepted ticket, and copies taken at the sale (issuer, code, printed year, face value, deduction, counted,
  applied, excess), so a later edit of the line changes no past sale. What is left for the tickets is the total minus the
  payments that are neither cash nor tickets (`SalesHeaderService.createAndSavePaymentsForSale`): tickets before cash, the
  change from cash only. Refused, the whole sale with it (French message naming the barcode): unknown, another method's,
  switched off, wrong length, not digits, expired, twice in the sale, held by another sale (its number and date), nothing
  left to pay. Used once: the filtered unique index `ux_scanned_ticket_live_barcode` (`live_barcode IS NOT NULL`,
  `PaymentMethodsUpgrade` and `db/3.2.0/update.sql`); two tills at the same moment, the second insert fails (the
  database waits for the first) and is answered "déjà utilisé : il vient d'être encaissé sur une autre caisse". A sale
  that gives its tickets back would clear `live_barcode` (no such path today: only a pending sale, without payments, is
  cancelled). `GET /payment-method/{id}/tickets/check?barcode=` (any logged user, nothing reserved): the reading and
  `ALREADY_USED` with the sale number, date, session and cashier (no till id exists); the admin's `test` carries the
  same sale beside its reading. A split bill and a payment change refuse a scanned-tickets method, to and from. A line
  that paid sales is not deleted (`USED_BY_SALES`, French message); its code, deduction or layout may change (past sales
  keep their copies; the new values apply to the next tickets). A return of a ticket paid, even in part, with scanned
  tickets is refused in cash (`ReturnHeaderService`: a return voucher only; a refund split between cash and voucher is for
  later). The ERP export needed no change: one line per ticket, title number the barcode (28 digits, never cut: varchar
  255 up to the NAV DTO), amount the part applied; nothing when the method is not sent. Tests: `ScannedTicketSaleTest`
  (the real `processCompleteSale`), `SessionExportNavSimulationTest` (12.000 paid with two Servimax tickets),
  `SessionReportServiceTest`, `AcceptedTicketServiceTest`, `ReturnRefundLoyaltyTest`; the race proved on a scratch database.
- **Payment methods 3.2.0, step 5** (the till's scan card, front `Payment.vue` and `src/libs/scanned-tickets.js`): the
  till reads each scan with `tickets/check` (nothing reserved) and computes the parts itself, as `ScannedTicketService.pay`
  does (after the other non-cash payments, before cash, scan order, the scanned-tickets cards in the order sent); a
  preview endpoint was not needed: the counted value comes from the check, the rule is one line, and the sale reads the
  barcodes again anyway (the till's figures are a display, never sent). The sale sends the method and its barcodes, no
  amount; a refusal names the barcode, the till marks that line. A sale on hold keeps no payment (`save-pending` sends
  none): the scanned tickets are not kept, the till says so first. Back end: Client TPE asks its slip number, optional
  (`askTitleNumber`: the seed, `PaymentMethodsUpgrade.TPE_SLIP_NUMBER`, `db/3.2.0/update.sql` step 9, only where empty).
  Not yet: the closing window has no row for a scanned-tickets method (`ItemSelection.closeCountMethods`).
- Item family/subfamily domain: entities, repositories, services, controllers; `Item` links to both family and subfamily, with legacy `taxable`/`taxRate` flags removed in favor of `defaultVAT`.
- `ItemBarcodeAPI /items-with-barcodes` now supports pagination + filtering; `ItemService` exposes a spec-based search and `ItemBarcodeService` fetches active barcodes per page.
- Admin ERP communications endpoint exposes filtered communications (date range, limit) for the new frontend view.
- Dynamics NAV item fetch now enforces presence of `DEFAULT_LOCATION`; if missing, an `ErpSyncWarningException` is raised, logged as a WARNING communication, job execution is marked accordingly, and the admin "Run Now" endpoint responds with HTTP 400 and the warning message.
- **SalesLine Entity**: Removed `notes` field. Added `vatAmount` (Double), `vatPercent` (Integer), `unitPriceIncludingVat` (Double, not null), and `lineTotalIncludingVat` (Double, not null). Existing `discountPercentage` and `discountAmount` fields are now fully utilized and sent from frontend in `ProcessSaleRequestDTO.SaleLineDTO`.
- **SalesHeaderService**: Updated `processCompleteSale()`, `savePendingSale()`, and `completePendingSale()` methods to set discount fields from DTO when creating sales lines. Discounts are applied to totals including VAT before calculating backwards to excluding VAT amounts. All three methods persist `discountSource` and `promotion` FK on header and lines; `processCompleteSale` and `completePendingSale` also create FREE_QUANTITY free lines when `freeQuantity > 0`.
- **Payment Processing**: Updated to allow completion when `remainingBalance <= 0.01` (enables exact payment and overpayment, with 0.01 TND tolerance for floating point precision).
- **Return refund with loyalty points**: `ReturnHeaderService.processReturn` refunds a ticket paid partly with points at returned goods × (total − stamp) / goods, i.e. only the money paid; points go back through `LoyaltyService.applyReturn`. Tickets without points keep the pct / ratio rules. See `docs/modules/loyalty.md` (Returns).
- **Fiscal stamp line (timbre fiscal)**: `SalesHeaderService.addTaxStampLineIfEnabled` adds the `TAX_STAMP` line when `ENABLE_TAX_STAMP` is true (2.2.1: `TaxStampRule`, true in any case or 1, and the item exists; the till adds the amount only on `/config.taxStampActive`, the same rule), for both a direct sale (`processCompleteSale`) and a parked ticket completed later (`completePendingSale`). Before 2026-09, completed parked tickets had no stamp line although their total included the stamp. Split bills (`splitAndPay`) add no stamp. Tests: `store/src/test/java/com/digithink/zsretail/store/service/SaleCompletionLoyaltyStampTest.java`.
- **RFID (3.1.0, store only)**: `rfid.enabled` (false by default) turns on the store's RFID readers (Hopeland HZ100 through the vendor's SDK, a cleaned copy in `libs/maven`) and POS machines (known by the request's address); every RFID bean is `@ConditionalOnInstallation(Installation.RFID)`. Endpoints `/rfid-reader`, `/pos-machine`, `/rfid/my-machine`, `/rfid/read`. See `docs/modules/rfid.md`.
- **Warranties optional (3.3.0, store only)**: `warranty.enabled` (false by default) keeps the Warranties page; off, every `/warranty` endpoint answers 404 {error} and `GET /config` `warrantyEnabled` is false; the table stays. See `docs/modules/warranties.md`.
- **Event log (3.4.0, store only)**: `eventlog.enabled` (false by default) writes the "Journal des événements" (`event_log`, numbered per importance in `event_log_sequence`) through one helper, `EventLog.write(NewEvent.of(EventCode.X)...)`, that never breaks the gesture (its own transaction, after the caller's commit; `writeNow` for a refusal). Step 2: the till's server events (sales, pending tickets, payment changes, returns, cash movements, sessions) through `store.eventlog.TillEvents`, one call at the end of each service method; the user, the badge's owner, the session and the POS machine filled by `StoreEventContext`. Step 3: the logins (`LOGIN_OK`, `LOGIN_REFUSED` naming a user only when the login typed is his, `LOGOUT` through `POST /logout`), the badge (`TILL_RIGHT_USED` for badge passes, `TILL_RIGHT_REFUSED` for refused scans and 403 `TILL_RIGHT_REQUIRED`) through `core.eventlog.service.AccessEvents`; Spring's default `LogoutFilter` is off. Step 4: `POST /event-log/batch` (store, `store.eventlog.TillEventBatch`) stores the till's queued events in groups (codes of `EventCode.FROM_TILL` only, a UUID once, the claims kept and the doubtful ones marked in `doubt`, numbers reserved per importance, one JDBC batch); `LOGIN_REFUSED` Notable, `LOGIN_REFUSED_REPEATED` from the 5th in a row; `backend.log` never writes the login typed. Step 5: the till sends its gestures (front `src/services/tillEvents.js`), two more codes it may send (`CART_LEFT_AT_LOGOUT`, `CART_LOST_ON_RELOAD`). See `docs/modules/event-log.md`.
- **Vendor balance removed (3.3.0)**: `GET /purchase-header/vendor-balance` and its permissions are gone (store and head office); vendors, purchases and purchase invoices unchanged.
- **Commandes centrale optional (3.3.0)**: `storeorders.enabled` (false by default, true only on a store whose goods come from its head office) keeps the store's orders to its head office; off, every `/store-order` endpoint answers 404 {error}. A head office answering 404 on `/ho/orders` is a 409 `HEAD_OFFICE_NO_STORE_ORDERS` naming `headoffice.storeorders.post`. See `docs/modules/store-orders.md`.
- **POS search over the whole catalogue (3.1.0)**: `GET /item/pos/search?q=` (`ItemAPI.searchForPos`, `ItemService.searchPos`) answers `{families, subFamilies, content: items as the grid gets them, more, exactId: the item of the whole barcode or code typed, else null (Enter in the till adds it)}`; with ZEN's catégories or sections also `categories`, `sections` and a `path` on every hit (`modules/head-office.md`, "Till levels catégorie and section"; without them the answer is unchanged). Under 2 characters: nothing. The words: `core.utils.SearchText` (split on spaces, each once, at most 6; `fold` = lower case without accents). **Families and sub-families** (`PosCatalogueService.search`, at most 10 each): every word in the name, anywhere, accents ignored, in Java (63 families and 193 sub-families at Happyness); only tiles leading to something to sell whatever the "hide empty" settings: active (a sub-family in an active family) and holding an item the grid lists (`countPosGridItems`, run only when a name matched); names starting with the first word first, then by name ("sham": Shampoing before Soins Shampoing; Après Shampoing without item left out). Tests: `PosCatalogueSearchTest`, `SearchTextTest`. **Items**: A whole barcode (active, `item_barcode`'s unique index) or item code typed comes first; then the items whose name or code holds every word typed (split on spaces, at most 6), anywhere and in any order, case and accents ignored (`COLLATE Latin1_General_CI_AI`: "creme" finds "CRÈME"), by name, at most 30 (`more` when there were more). Only the items the grid lists: `ItemService.listedInPos` in an active sub-family or none, the conditions of `ItemRepository.POS_GRID_COUNTS`. The words go through `PosItemSearchRepository` (native SQL Server through `JdbcTemplate`, the typed `%`, `_`, `[` escaped): one scan of `item` with a row limit, 2 to 25 ms on the local copies of 7,806 (Happyness store) and 3,181 items (2026-10-13); accents ignored cost nothing measurable. A part of a barcode is not searched there (inside the item query it costs 300 ms to 1 s, see below). Tests: `PosItemSearchTest`, `PosItemSearchRepositoryTest`.
- **POS items by article (3.13.0)**: `articles=true` on the POS item lists and the search answers one tile per ERP item number (`PosArticles`,
  `PosArticleDTO`), `GET /item/pos/variants?article=` its variants; without it the answers of before. `modules/pos-variants.md`.
- **Speed with a large catalogue (3.12.0)**, measured on ZEN's 172,641 items. The POS search read the whole item table three times
  (the text, the tiles with items, the sections with items). Now: (1) the text is read in the order of `ix_item_pos_name`, so it stops at the
  31st item and sorts nothing; (2) each word goes through a cheap test first (`core.utils.SearchPrefilter`: the text converted to a
  code page without accents, a binary comparison), the `CI_AI` LIKE decides only on the rows kept, so the items found are the same;
  (3) "does this tile lead to an item" is asked tile by tile on `ix_item_pos_place`, no more counted. The indexes are made by
  `db/3.12.0/update.sql` only (section `item-speed`). No cache: a cache could show an old price. A LIKE under a collation costs 2
  microseconds a value: a new search on item texts goes through `SearchPrefilter` too. That test is sent only where it was
  checked never to refuse a row the LIKE finds: **varchar** columns under French_CI_AS or SQL_Latin1_General_CP1_CI_AS, the columns of
  every ZS Retail database (`core.repository.SearchPrefilterColumns` reads the columns' type and collation once per table; a new
  search asks it too). An nvarchar column or another collation: the LIKE alone, the same rows at the speed of before, and one INFO
  line "the quick test before the LIKE is not asked" naming the column. Why not a cast to varchar inside the test: an nvarchar
  "cre" + U+0300 + "me" (the accent as a character of its own) becomes "cre`me", refused for "creme", which the LIKE finds. The items
  list: `modules/head-office.md`, "Fiches items", "SQL". `GET /item-barcode` alone (every barcode in one answer) is refused with 400:
  `GET /item-barcode/list` gives them by pages.
- **Cash difference at session closing compares cash with cash (3.1.0)**: `CashierSessionService.closeSessionWithCashCount` compares the cash expected (`calculateRealCash`: opening float + cash sales - change - simple returns) with the cash counted only (`countedCash`: the rows of the `CLIENT_ESPECES` method and the rows without method), no more with the total of every row: a card slip, cheque or voucher counted beside made a false "Écart de caisse" (badge asked) whenever the session took anything else than cash. `actualCash`, when sent, is still compared as it is. `posUserClosureCash` stays the total of every row counted (the session dashboard and the head office's consolidated sales compare it with opening + all sales). Test: `CashierSessionCountedCashTest`.
- **Return ticket lookup, completed tickets only (3.1.0)**: `GET /return-header/ticket-details` (`ReturnHeaderAPI.getTicketDetails`) refuses a ticket that is not `COMPLETED` (pending, cancelled) with 400 "Only completed tickets can be returned", as `ReturnHeaderService.processReturn` already did: such a ticket loaded on the returns screen and was refused only when the return was sent. Test: `ReturnRefundLoyaltyTest.ticketDetailsOnlyForCompletedTickets`.
- **Purchase item search, barcodes in two steps (3.1.0)**: `GET /item/search` (`ItemService.searchItemsForPurchase`: purchase, promotion, price list, head office BL and kit pickers) still finds an item by a part of a barcode, but first reads the matching barcodes' items in one pass (`ItemBarcodeRepository.findItemIdsByBarcodeLike`, at most 1,000) and then asks for name, code or one of those ids. The barcode condition inside the item query (`EXISTS`, or `IN` a subquery) made SQL Server scan the barcodes once per item: 250 ms to 1 s per keystroke on 3,000 to 8,000 items, 8 to 80 ms in two steps. Test: `BarcodeLikeQueryTest` (the JPQL on H2). The admin items list (`ItemService.findItems`) still has the per-item barcode condition.
- **Item costs, the weighted average cost (CMP, 3.1.2)**: `Item.costPrice` is the CMP of an installation that keeps its own stock (`ApplicationModeService.keepsOwnStock()`: not where the ERP keeps the stock, not on a head office with `headoffice.stock.enabled=false`); `lastDirectCost` / `lastDirectNetCost` stay the last purchase or invoice. Every entry that carries a cost calls `StockService.applyEntryCost` right after its stock increment (`ItemRepository.APPLY_ENTRY_COST`, one native row update in `DECIMAL(19,5)`, rounded to 3): a local purchase (per line, the net price), an ERP invoice received (per item, its paid lines together), a BL with its head office invoice (at the invoice when the BL is received, else at the reception; a BL arriving after its invoice takes the costs from it). Entries without a cost and exits never change it. The last costs by `ItemRepository.updateLastCosts` (renamed from `updateCost`, it no longer writes `costPrice`), never a save of the item. `PUT /item/{id}` keeps the stored CMP; `POST /item/{id}/adjust-cost` ("Ajuster le CMP", right `write:admin-item-cost`, checked by the API) sets it by hand with a reason and a `COST_ADJUSTMENT` movement; the Excel import writes the cost of new items only. The margin's cost is frozen on the line: `SalesLine.unitCost` (`sales_line.unit_cost`, DECIMAL(19,3)) takes the item's CMP when its ticket is completed (a sale, a held ticket paid, a split bill; null on a held ticket, for the tax stamp, without CMP, and on the lines of before 3.1.2), `ReturnLine.unitCost` the cost of its sales line (null included); written on the insert only (`updatable = false`), never in JSON; the admin ticket detail sends `lineCosts` to a role with `read:admin-margins` only. **Cost history** (3.1.2): every change of the CMP writes one `item_cost_history` row in its transaction (`CostHistoryService.record`: date, old and new cost, source `LOCAL_PURCHASE` / `INVOICE_RECEPTION` / `SUPPLY_INVOICE` / `MANUAL` / `EXCEL_IMPORT` / `ITEM_CREATION`, document type and number, the reason typed in "Ajuster le CMP" (`note`), the entry's quantity and unit cost, the user's name or the system writer `HEAD_OFFICE` / `Import`); none when the cost does not change, none on a sale, nothing where the installation keeps no stock of its own. An entry locks the item's row (`ItemRepository.lockForCostChange`, an update that changes nothing) before reading the old cost as stored (`findCostPriceById`), so two entries of the same item one after the other write two consistent rows. The item card reads it with `GET /item/{id}/cost-history` (newest first; `write:admin-item-cost` or `read:admin-margins`, own stock); the stock value at a date takes the CMP of a past day from it (`docs/modules/reporting.md`, "Stock report"). Details and tests: `docs/modules/head-office.md`, "Item costs (CMP)".
- **Journal gains (3.1.2)**: the Journal (days, day journal, print, Excel) shows the cost of the goods sold and the gross margin from the unit costs frozen on the sale and return lines (`JournalCosts`, docs/modules/cash-sessions.md, "Journal"); a service or a discount item freezes and counts 0 (`ItemType.carriesNoCost`). **Who sees costs**: the Journal's gains only with `read:admin-margins` (and own stock), checked by `CashierSessionAPI`; the Articles pages (list cost column, item card costs, stock movements' prices) with `write:admin-item-cost` **or** `read:admin-margins` (whoever edits a cost must see it), checked by their APIs; the ticket detail's line costs with `read:admin-margins`.
