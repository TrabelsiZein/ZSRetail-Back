# Exchange (échange) — design and steps (3.7.0)

Asked by ZEN, built generic and configurable. An exchange: the customer returns items and takes new items in one
operation at the POS. New items dearer: he pays the difference. Cheaper: the rest becomes a voucher if the voucher is
allowed, else it is lost. Investigation of 2026-12-12 (the code as it was, the ERP, loyalty, the head office): its
report is in the conversation of that day; what it decided is below.

## The model

- No new payment method. An exchange is a return of type `RETURN_VOUCHER` (the existing `processReturn`) whose voucher
  pays the new sale at once (the existing `processCompleteSale`, a payment of type `RETURN_VOUCHER`), both in one
  transaction (both or nothing) and linked. The voucher is not printed, unless a rest stays on it (voucher allowed).
- The ERP, the tickets X and Z need no change: the voucher payment is never sent
  (`SessionExportService.sentToErp`), the voucher return is counted as such. The session closing did: the credit was
  expected like a paper voucher, a false shortage at every closing. Corrected in 3.12.0: the closing counts only the
  difference really paid (`docs/modules/cash-sessions.md`, "The credit of an exchange").
- The credit: what was really paid for the returned items, as a return computes it. The new items: a normal sale.

## Decisions (2026-12-12)

1. Voucher not allowed: the rest of the credit is lost. The cashier confirms ("le client renonce à X TND"); the amount
   is recorded on the voucher (closed with a forfeited amount). Nothing new is sent to the ERP.
2. An exchange never gives cash back, even when cash refunds are allowed. Rest: a voucher if the voucher is allowed
   (printed), else lost.
3. Loyalty: the return removes the points of the returned items (as today); the new sale earns on its full total, the
   credit part included, whatever the voucher method's "gives loyalty points". The new sale takes the original
   ticket's loyalty member.
4. A ticket paid with scanned tickets: never cash. With the voucher off it can only be exchanged (exchange on), else a
   clear refusal.
5. One endpoint `POST /exchange` calling the existing `processReturn` and `processCompleteSale` (not rewritten). Held
   tickets left out. The payment export started after the commit, for the exchange only. The exchange does not depend
   on the "Bon de retour" method being active at the POS.
6. Numbering (store code in the return and voucher numbers, the `count()+1` race) waits for step 3. The normal sale
   path is not touched.
7. Defaults change nothing for an existing store; nothing is added on a normal sale.

## Step 1: exchange in the same store

| Part | What | State |
|---|---|---|
| 1a | Settings: `RETURN_VOUCHER_ENABLED` (true), `EXCHANGE_ENABLED` (false), `MAX_DAYS_FOR_RETURN` empty = no limit, server checks, `/config` `returnModes`, the Returns button, the return screen's modes, General setup (`docs/modules/general-setup.md`, "Returns") | built |
| 1b | Back end: `POST /exchange`, the link, the rest (voucher or lost), loyalty, `EXCHANGE_DONE`, export after the commit | built |
| 1c | Front: the Exchange choice, the credit at the till and on the payment page, one submit, the prints; back end: the original customer forced, the credit outside the convention's method rule | built |
| 1d | The "Échange" block on the sale ticket, X/Z, Journal, returns history, head office copy flag | to do |
| 1e | Docs, user guide (French), Chrome test list | to do |

### Part 1a, what was decided while building

- The two rows are a store's only (seeded by `ZZDataInitializer` and the script's section `return-settings` on a store
  database), as the other till rows of 3.6.0 and 3.7.0; the head office never shows them.
- The reading of the three modes is one class, `core.returns.ReturnSettings`, shared by `/config` and the return flow.
  `ENABLE_SIMPLE_RETURN` keeps `Boolean.parseBoolean` (" true" stays off, as before).
- The server's refusals stay in English and the return screen gives them in the user's language (the pattern of the
  return screen, `serverErrorText`): `Return voucher is not enabled`, `Ticket paid with scanned tickets: no cash refund,
  and the return voucher is not enabled`.
- The General setup label of `ENABLE_SIMPLE_RETURN` becomes "Autoriser le remboursement en espèces" (the three modes
  read alike); the period keeps its label, its help says "Vide : sans limite".
- The exchange's help says its till button is to come (to be removed at part 1c).

### Part 1b, what was built and decided

- `ExchangeService.exchange` (store, `@Transactional`) calls `ReturnHeaderService.processReturnForExchange` then
  `SalesHeaderService.processExchangeSale`. Both are the existing bodies behind a flag (`doProcessReturn`,
  `completeSale`); `processReturn` and `processCompleteSale` call them with the flag off, unchanged. The return of an
  exchange: type `RETURN_VOUCHER` whatever the request says, made with the voucher off and for a ticket paid with
  scanned tickets, no `RETURN_DONE`. The sale of an exchange: `exchangeReturnId` set, the voucher's payment marked
  `exchangeCredit`, the payments' export registered after the commit (none on a rollback).
- Order: the cheap checks first (exchange on, a line given back, a new item, the voucher method), then the return (it
  gives the credit), then the refusals that need the credit (customer payments not needed, the rest not confirmed),
  thrown before the sale: the transaction's rollback leaves nothing, the return included.
- The voucher method: the seeded one (code `RETURN_VOUCHER`), else the first of type `RETURN_VOUCHER` (an active
  one first). Not active at the till is fine. None: 409 `EXCHANGE_VOUCHER_METHOD_MISSING`.
- The rest given up: `return_voucher.forfeited_amount`, status `COMPLETED` (`ReturnVoucherService.forfeitRest`);
  `voucherAmount` = `usedAmount` + `forfeitedAmount`. The voucher lists and reports read `voucherAmount` and
  `usedAmount` as before; `getRemainingAmount` subtracts it (null on every voucher of before).
- The new ticket's member is the original ticket's (none if it had none), the request's `loyaltyMemberId` ignored. Its
  customer is the request's (the till sends the original's at 1c; with the customer selection off, the default one).
  Changed at 1c: the original's customer, forced by the server (below).
- Customer payments sent while the credit covers the ticket: refused (400 `EXCHANGE_PAYMENT_NOT_NEEDED`), rather than
  giving change. The difference paid in cash may give change as at any sale (that is the customer's money).
- `EXCHANGE_DONE`: subject the return, amount the credit, the text in French; the new ticket still writes its
  `SALE_VALIDATED` (Step). The Cash watch's "Retours" link (front `src/libs/event-log-link.js`, `returns`) counts
  `RETURN_DONE`: 1c adds `EXCHANGE_DONE` to it, and `docs/modules/event-log.md` says it.
- The answer of process-sale and of process-return is built by `SalesHeaderAPI.saleAnswer` and
  `ReturnHeaderAPI.returnAnswer` (extracted as they were), `/exchange` reuses them. Errors without a code: the bare
  message, as those two endpoints.
- The two new link columns are plain ids (no relation, no index, no foreign key), in the JSON only when set. The head
  office copies do not carry them yet (part 1d).
- Proofs: `ExchangeServiceTest` (the real return, sale, voucher and loyalty services; through Spring's proxy, one
  commit, or one rollback with every write inside it), `ExchangeColumnsTest`, `LoyaltyPaymentMethodsTest`,
  `ReturnModesTest`, `SessionReportServiceTest.exchange` (X / Z), `SessionExportNavSimulationTest.exchange` (NAV),
  `SessionExportWholeSessionTest.exchange` and `ReturnExportWholeReturnTest.exchangeReturnAsVoucherReturn` (Business
  Central and NAV).

### Part 1c, what was built and decided

Back end (two adjustments, `SalesHeaderService.completeSale` in exchange mode only):
- The new ticket's customer is the original ticket's (the default customer when it had none), forced like the loyalty
  member; the request's `customerId` is not read, and the "customer selection off" rule (only the default customer)
  does not apply to an exchange: a ticket sold to a named customer is exchanged to that customer.
- Conventions: the accepted payment methods (`ConventionPaymentMethodCheck`) judge the customer's payments only; the
  credit's payment (the reference is the exchange's voucher number: `withoutExchangeCredit`) passes. The rest of the
  convention rules (card, limits, reserved promotions) are unchanged.
- `GET /return-header/ticket-details`: the ticket summary gains `loyaltyMember` (id, cardNumber, firstName,
  lastName, loyaltyPoints), for the till to show and lock it.
- Proofs: `ExchangeServiceTest` (customerForced, conventionPaymentMethods, withoutExchangeCredit),
  `ReturnModesTest.ticketDetailsLoyaltyMember`.

Front (`../ZSRetail-Front`, `src/libs/exchange.js`, `tools/exchange-check.mjs`):
- The return screen offers "Échange" beside the modes on; alone, no choice. The goods chosen, nothing is sent: the
  exchange (the original ticket, the credit as the screen computes it, the voucher allowed or not, the customer, the
  member, the return request and its MAKE_RETURN grant) goes into the pos store, and the till opens in exchange mode.
- The exchange needs an empty cart and no held ticket in progress, and only one exchange at a time: the return screen
  says so and greys its button.
- The exchange lives with the cart (the pos store, in memory, a ticket field of a "Gestion" visit's snapshot): a reload
  keeps both (a visit) or loses both (the till), never one. `CLEAR_CART` does not end it (the cashier may empty the
  exchange's cart); it ends when done, cancelled, or at a user change (`dropCart`).
- "Annuler l'échange": a confirmation; new lines in the cart leave under the cart's own rule (the right `EMPTY_CART`,
  else a badge, and its `CART_EMPTIED` event); the customer back to the default one, no member.
- Locked during an exchange: the customer (customer list, payment page chip), the loyalty member (the card window
  attaches or detaches nothing; a convention card can still be set), held tickets (recall and hold), the split bill,
  tables, returns, and the points spending on the payment page (decision: the credit and the customer's payments only;
  points can be spent on a later ticket).
- Payment page: a locked first row "Échange" (credit used = min(credit, total)); the amount due = total - credit used,
  paid with the normal methods (the scanned tickets and the change rule on that amount); covered: nothing to pay, no
  card, none sent; a rest with the voucher allowed: a line "Un bon de retour de X TND sera imprimé pour le reste"; not
  allowed: the line, then "Le client renonce à X TND" confirmed before the send. `paidAmount` sent = the customer's
  payments + the credit used (as a voucher counts in a sale's). A 403 `TILL_RIGHT_REQUIRED` is asked with a badge
  and its grant put on the return (MAKE_RETURN; 3.9.1: ISSUE_RETURN_VOUCHER for a rest kept as a voucher, `typeGrant`,
  `../modules/badge-permissions.md`) or the sale (a manual discount). `EXCHANGE_FORFEIT_NOT_CONFIRMED`
  from the server (its amount differs) asks the confirmation once and sends again. Any refusal: the page as it was.
- Printing: the sale ticket's credit row "Échange" (a payment with `exchangeCredit`, its own row, no voucher number;
  its reprint too); the voucher only for `KEPT_AS_VOUCHER`, after the ticket's window, with "Reste à utiliser" (a
  voucher used in part says it, a whole voucher prints as before).

### Part 1d, what was built and decided

The screen test of step 1 on store B (2026-12-12) passed; its five fixes and part 1d:
- Voucher printing (`return-formats.js`, `return-ticket.js`): a voucher used in part prints large what is left; the
  initial amount, the part used and the part given up in small rows ("Reste à utiliser" gone). Every reprint of a
  partly used voucher; a whole voucher prints as before.
- The sale ticket's block (`sale-ticket.js`, in the PAYMENTS section, the template has no section of its own for it):
  "ARTICLES RETOURNÉS" (original ticket, each line given back with its quantity and amount, the credit) before the
  payments; after them, "Bon de retour pour le reste : VOU-… X TND" or "Reste abandonné par le client : X TND". Its
  data: `exchange` in the sale's answers (`ExchangeTicketInfo`: POST /exchange, the receipt, the history's detail and
  reprint); a normal ticket has no `exchange` key and costs no query.
- Marks: Returns (list and detail: "Échange", the link to the new ticket, the amount given up; `?returnId=` opens a
  return), Tickets history (list and detail: the link to the return). The links open in a new tab, like the existing
  "original ticket" link.
- Payment page: the methods greyed (and not selectable) when the credit covers the total.
- Change of payment method (decision): the exchange's credit row is a voucher row, so the front already offered no
  button; it now says "Crédit d'échange : non modifiable". The server refuses, coded, the credit row and a change to a
  return voucher on an exchange ticket (409 `EXCHANGE_CREDIT_PAYMENT_LOCKED`, fr / en / ar), before anything is
  written; the generic voucher refusals stay as they were for other tickets.
- Tickets X / Z: `Returns.exchangeCount` / `exchangeAmount`, printed "dont échanges (n)" with the credit, only when
  there is one. The exchange's return stays counted where it was (a voucher return): no total changes. 3.12.0: CONTRÔLE
  no longer expects the credit.
- Day journal (screen, print): `JournalLine.exchange` true on the return and the new ticket (absent otherwise; the
  Excel export unchanged). Session details: `exchangesCount`, `exchangesAmount` under the returns count. Live cash
  and the cash differences show no documents: nothing added.
- Head office: by number, not by id (the ids differ): `TicketCopyDTO.exchangeReturnNumber`,
  `ReturnCopyDTO.exchangeSalesNumber` and `voucherForfeitedAmount` (NON_NULL: another copy's JSON and hash unchanged;
  every copy DTO has `ignoreUnknown`, so a 3.6.0 head office takes the copy and drops them), kept in
  `ho_ticket.exchange_return_number`, `ho_return.exchange_sales_number`, `ho_return.voucher_forfeited_amount`
  (section `ho-exchange`, `HoExchangeColumnsTest`), shown as a mark with the other number (no link) on the head
  office's tickets and returns. The credit payment's own flag is not copied (the head office shows it as the
  voucher method's row).
- Proofs: `ExchangeFiguresTest` (the block's three rest modes, X / Z), `ConventionPaymentMethodChangeTest` (the two
  refusals), `HoExchangeColumnsTest`; front `tools/exchange-check.mjs` (the block, the rest lines, a normal ticket,
  the wiring), `ticket-render-check` (every fixture identical).
- User guide (French): `docs/modules/exchange-guide.md`.

### API checks on store B (2026-12-13, pos_store_b, the 1d build)

- Loyalty: member 5 at 1158 points; a sale of 2 padlocks (24.616) gave 24 (1182); its exchange for 3 padlocks
  (36.925, 12.309 paid in cash), sent without a member: the new ticket carries member 5 and the original customer,
  earns 36, the return takes back 24: 1194 = 1158 + 36, the points of the new items.
- A new total equal to the credit (1 padlock back, 1 padlock bought, 12.308): no customer payment, one credit row
  (`exchange_credit` 1), the voucher used in full (COMPLETED), `restMode` NONE, the points unchanged.
- A failing exchange (the new line's item unknown): the return and its voucher were made (RET-202612-000039,
  VOU-202612-000011, 12 points taken back in the log), then the sale refused (400 "Item not found"): afterwards the
  counts of return_header, return_line, return_voucher, stock_movement, sales_header, payment and event_log and the
  member's points are those of before. Nothing is left.

### Screen test list (part 1d, store B)

1. Exchange with a rest kept as a voucher: the voucher prints the rest large, the initial amount and the used part
   small; reprint it from Retours: the same.
2. The same exchange's ticket: "ARTICLES RETOURNÉS" (original ticket, lines, credit) and "Bon de retour pour le reste".
3. Exchange with the voucher off and a rest: "Reste abandonné par le client" on the ticket; Retours shows the amount
   given up.
4. Exchange where the credit covers the total: the methods greyed, no method selectable.
5. Retours: the "Échange" mark, its link opens the new ticket; Tickets history: the mark, its link opens the return.
6. Tickets history, the exchange ticket's detail: "Crédit d'échange : non modifiable" on the credit row; another row
   cannot become a voucher (not offered; the API answers `EXCHANGE_CREDIT_PAYMENT_LOCKED`).
7. Ticket X of the session, then the Z: "dont échanges (n)" with the credit; the other figures as before.
8. Day journal (screen and print) and the session's details: the exchange mark.
9. Head office (after the copies): tickets and returns show the mark and the other number.
10. A normal sale, return, voucher and ticket X with no exchange: printed as before.

### What part 1c (the front) needs from 1b

- `POST /exchange` body: `{ returnRequest: { ticketNumber, returnLines: [{ salesLineId, quantity }], notes,
  returnedEpcs, tillGrant }, saleRequest: { the process-sale body, payments = the customer's for the difference only
  (none when the credit covers the ticket), customerId = the original's }, forfeitConfirmed }`.
- Answer 200: `{ exchange: { credit, creditUsed, newTotal, differencePaid, rest, restMode: NONE | KEPT_AS_VOUCHER |
  FORFEITED, voucherNumber, forfeitedAmount, returnId, salesHeaderId }, returnHeader: (as process-return),
  sale: (as process-sale: the receipt's data) }`. Print the sale ticket; print the voucher only for `KEPT_AS_VOUCHER`.
- Refusals `{error, code, params}`: `EXCHANGE_FORFEIT_NOT_CONFIRMED` (`amount`, `credit`, `total`): ask "le client
  renonce à {amount} TND", then send again with `forfeitConfirmed: true`; `EXCHANGE_PAYMENT_NOT_NEEDED` (`credit`,
  `total`), `EXCHANGE_NOT_ENABLED`, `EXCHANGE_RETURN_REQUIRED`, `EXCHANGE_NO_NEW_ITEM`,
  `EXCHANGE_VOUCHER_METHOD_MISSING`: `serverErrors.<code>`. The return's and the sale's own refusals as today (403
  `TILL_RIGHT_REQUIRED` for `MAKE_RETURN` with the badge fallback, the sellers', the conventions', the stock...).
- The credit to show before the submit: the return screen's amounts (the same computation as the return).
- `ticket-details`: `paidByScannedTickets` true with the voucher off now answers 200 when `isExchangeEnabled`: offer
  the exchange only.
- Remove "(Bouton Échange de la caisse : à venir.)" from the help of `EXCHANGE_ENABLED`; add `EXCHANGE_DONE` to the
  Journal's labels (fr, en, ar) and to `WATCH_LINKS.returns`.

## Step 2: tickets of other stores

### Decisions (2026-12-13)

1. The switch means "takes part": a store with it on accepts the tickets of the other stores taking part AND protects
   its own (a ticket of its own exchanged elsewhere is marked here). One checkbox per store on the head office Stores
   page, « Participe aux échanges inter-magasins ».
2. A ticket of another store: exchange only (no cash refund, no voucher).
3. A ticket paid with a convention card: refused in step 2.
4. The origin store with the head office offline: lenient (it goes on; the copy arrives later).
5. Local test: stores B and D, test items created on D. No new database.
6. Parts: 2a the switch; 2b the head office (the returned quantity per line, two live calls); 2c store B, the foreign
   exchange (nullable originals and snapshot columns); 2d the origin store protects its own tickets; 2e the loyalty
   reversal of a foreign ticket.

### Numbering check before 2a (2026-12-13, read-only)

Question: ZEN's 34 own stores read their items from one reference stock point (commit 7b92b028): would two of them print
the same ticket number on the same day? No. 7b92b028 changes only which Business Central location an own store reads its
items from (`locations.stockPointLocationCode`, kept in General setup `ERP_SYNC_ITEMS_REFERENCE`, `ZenStoreReads`);
`DEFAULT_LOCATION` stays each store's own BC location code (`docs/modules/erp-sync.md`, "ZEN own stores: one reference
point de stock": tickets, returns, closings and transfers keep the store's own code). A sales number is
`DEFAULT_LOCATION` + `yyMMdd` + a 3-digit count of the day (`SalesHeaderService.generateSalesNumber`): each store its
own prefix. Left as it is: `DEFAULT_LOCATION` is typed by hand and nothing makes it unique across a network (its
fallback is `LOC001`); the head office lookup of 2b answers "ambiguous" when two stores match a number, never a guess.

### Part 2a, what was built and decided

- Head office: `ho_store.foreign_returns` (bit, null = off; db/3.7.0 section `ho-foreign-returns`),
  `Store.foreignReturns`, `StoreService` (create: false unless sent; update: kept when absent), the heartbeat answer's
  `foreignReturns` (`Boolean.TRUE.equals`: null in the row is false).
- Store: `ForeignReturns` (`LINKED_TO_HEAD_OFFICE`), a copy of `ConventionRequiresOnline`: saved in `hol_link_right`
  (code `FOREIGN_RETURNS`, no new table or column), written only when it changes with one INFO line, kept when an
  answer does not carry it (an older head office) and after a restart; never received: off. `HeartbeatJob` saves it
  after each ONLINE answer.
- `GET /config` `foreignReturnsEnabled`: `AppConfigAPI` is in core and cannot see the store's bean, so core has the
  interface `core.link.ForeignReturnsSwitch` (`on()`) that `ForeignReturns` implements, as `TicketTemplateLink` /
  `TicketTemplatesManaged`; no bean (a head office, a store without a head office): false.
- The Stores page: the switch in the form and in the details (saved at once), with its help line; a warning when the
  store's reported version is older than 3.7.0 or unknown (it ignores the switch until updated), as the ticket templates'
  switch. No badge in the list. The front reads `foreignReturnsEnabled` into `appConfig` (getter of the same name,
  false on a head office); nothing uses it before 2c.
- No configuration key. `InstallationBeansProofTest`: 169 to 170 (the record: `ForeignReturns` in the 13 linked
  configurations).
- Tests: `ForeignReturnsTest` (off by default, nothing saved; null changes nothing; saved on change only; kept after a
  restart; the heartbeat field read by this store, ignored by an older one, absent from an older head office),
  `ForeignReturnsHeartbeatTest` (through `HeartbeatJob` and the HTTP answer), `StoreServiceTest.foreignReturns`,
  `HeadOfficeHeartbeatAPITest.answerCarriesForeignReturns` and the answer's field list, `AppConfigAPITest
  .foreignReturnsEnabled`, `HoExchangeColumnsTest.foreignReturnsColumn` (Hibernate's form = the section).

### Part 2b, what was built and decided

ZEN (2026-12-13): each own store has its own location code; loyalty belongs to the head office at the own stores. The
"ambiguous" answer stays anyway. Worth knowing: a head office already keeps `ho_store.code` (the store's
`DEFAULT_LOCATION`) unique and the number's tail is a fixed 9 digits (yyMMdd + 3), so within one head office two stores
print the same number only past 999 tickets in a day, or with a number of another shape.

- **Copies**: `ReturnLineCopyDTO.originalLineNo`, the returned line's place in its ticket's copy (the ticket copy numbers
  its lines 1, 2, 3... by line id: `SalesCopyMapper.linePositions`), sent only while the store's switch is on
  (`JpaSalesDocumentSource.positions`, one query on the ticket's lines; off: nothing read, the copy and its hash as
  before). `ReturnCopyDTO.originalStoreCode`, the selling store, only on the return of another store's ticket: nothing
  sets it before 2c. Both `NON_NULL`. The head office keeps a value received when a later copy comes without it (the
  switch turned off between the live call and the push), line by line when it is the same line (same number, same item).
- **Database** (section `ho-returned-lines`): `ho_return_line.original_line_no` (int), `ho_return.original_store_code`
  (varchar(50)), `ix_ho_ticket_sales_number`, `ix_ho_return_original_sales_number` (single-column: they seek with the
  driver's nvarchar parameters). `HoReturn.originalSalesNumber` gained `@Column(name = "original_sales_number")` for its
  index (the same column).
- **Returned quantity**: no table; `ReturnedQuantities` counts the lines of the ticket's COMPLETED returns
  (`HoReturnRepository.returnedLines`): the selling store's own (no original store code) and the other stores' (the
  original store code is the selling store's). A line with its `originalLineNo` counts on that line when it is the same
  item. **The weak case**: a line without it (every return of before 2b, and of a store not taking part) is matched by
  its item code, on the ticket's lines of that item in line order, each filled up to its quantity, the rest on the last.
  A ticket selling one item on two lines (two prices, a promotion on one) may have an old return counted on the wrong
  line; the item's total is right, the split between its lines may not be.
- **Call 1** `GET /ho/tickets/{number}` (`HoForeignReturnsService.ticket`, read only): refused, in this order, asking store
  not taking part (403 `FOREIGN_RETURNS_OFF`), no copy with this number (404 `FOREIGN_TICKET_UNKNOWN`), several (409
  `FOREIGN_TICKET_AMBIGUOUS`, `params.stores`), the selling store not taking part (403 `FOREIGN_TICKET_STORE_OFF`). The
  answer: the store (code, name), the figures, `withConventionCard`, `withLoyaltyCard`, the lines with
  `returnedQuantity` and `remainingQuantity`. No payments (a foreign ticket is exchanged only, part 2c decides if it
  needs them). The number is trimmed; `{number:.+}` keeps a dot.
- **Call 2** `POST /ho/returns/live` (`liveReturn`, one transaction): the asking store must take part; the selling store
  is the copy's `originalStoreCode` (absent or the asking store's own code: its own ticket) and must take part. The
  ticket is found, then its row locked by primary key (`lockById`, PESSIMISTIC_WRITE: SQL Server's updlock, holdlock,
  rowlock on that one row), the returned quantities counted again without this same return (store + number: a repeat is
  never counted against itself), every COMPLETED line checked: over what is left, 409 `FOREIGN_RETURN_OVER` with
  `lineNo`, `itemCode`, `requested`, `remaining`; a line naming a line the ticket does not have or another item, 409
  `FOREIGN_RETURN_LINE_UNKNOWN`; another store's ticket needs each line's `originalLineNo` (400
  `FOREIGN_RETURN_INVALID`); the store's own ticket without positions is matched by item code. Then saved by
  `SalesCopyReceiver.saveReturn` (the push's upsert, made package-visible): the later push of the same return only
  updates its row. Another store's ticket not at the head office: 404; the store's own: saved unchecked (it checked it).
- **Security**: both under `/ho/**` (the store's key; the asking store is the principal), as the other live calls: only
  the stores of this head office, an inactive store refused by its key. No head-office-to-store call, no new job.
- **Answer codes** for 2c's messages: `FOREIGN_RETURNS_OFF`, `FOREIGN_TICKET_UNKNOWN`, `FOREIGN_TICKET_AMBIGUOUS`,
  `FOREIGN_TICKET_STORE_OFF`, `FOREIGN_RETURN_OVER`, `FOREIGN_RETURN_LINE_UNKNOWN`, `FOREIGN_RETURN_INVALID`.
- **Left for 2c / 2d**: until the selling store sends its own returns live (2d), the head office counts its returns of
  the last 30 minutes (the push's rhythm) only once pushed: a unit returned at the selling store and, before the push,
  at another store passes both. The repeat of a live return deletes and inserts its lines again (the upsert's way): the
  same figures, new line ids.
- Tests: `HoForeignReturnsServiceTest` (H2, the real repositories, receiver and lock: the answer, every store counted,
  old returns by item, the cards, the four refusals, the repeat, the later push, the line refusals, not taking part, the
  own ticket not pushed yet, the API's bodies, two returns of the last unit at once: one saved, the other 409 after
  waiting on the lock), `HoExchangeColumnsTest` (the section = Hibernate's columns and indexes, the mapper keeping the
  positions), `SalesCopyMapperTest.originalLinePositions`, `SalesCopyLinePositionsTest`. `InstallationBeansProofTest`
  170 to 172.

### Part 2c, what was built and decided

A store gives back, in an exchange only, a ticket of another store of the network (ships with 2d, not pushed alone).

- **Lookup** (`GET /return-header/ticket-details`): this store's ticket first, unchanged. Not found and the switch on
  (`ForeignReturns.on()`, read at each lookup, never the front's `/config` of the start): call 1 through
  `ForeignReturnService.ticketDetails`. The answer has the keys of a ticket of this store plus
  `foreign: {storeCode, storeName}`; its lines carry `lineNo` and `id: null`, only the lines with something left;
  `isExchangeEnabled` true, the cash refund and the plain voucher false. Switch off and not found: the 400
  "Ticket not found" of before, no call (`ExchangeServiceTest.switchOffNoCall`, a client that fails if called).
- **Refused at the lookup and at the exchange** (`ExchangeRefusal`, `{error, code, params}`): the head office's
  codes passed on (409, `FOREIGN_RETURN_INVALID` 400; their own status 403 / 404 is not passed on, the store
  answers 409), and the store's: `FOREIGN_HEAD_OFFICE_OFFLINE` (no answer within the live timeouts),
  `FOREIGN_HEAD_OFFICE_REFUSED` (a refusal without a code), `FOREIGN_CONVENTION_TICKET`, `FOREIGN_LOYALTY_TICKET`
  (since 2e only where this store's loyalty is not the head office's), `FOREIGN_ITEM_UNKNOWN`, `FOREIGN_EXCHANGE_ONLY` (process-return of such a ticket), and
  `EXCHANGE_NOT_ENABLED` at the lookup when the store has no exchange (nothing else to offer). A ticket not completed
  or older than the store's `MAX_DAYS_FOR_RETURN` (on the ticket's date): the texts of process-return.
- **Items** by item code (`findByItemCodeIn`, one query). A line whose item this store does not know is listed,
  `returnable: false` with its reason ("Article inconnu dans ce magasin"); asked anyway, `FOREIGN_ITEM_UNKNOWN`.
- **The return** (`ForeignReturnService.processForeignReturn`, `doProcessReturn` not edited): the session, call 1
  again (the figures of now), the promotion rule (header and line), the till right (MAKE_RETURN), the decimal policy,
  what is left per line (the head office's `remainingQuantity`, every store counted); the amounts as doProcessReturn:
  the whole formula, the closing return of a decimal line (what is left of its amount), the share otherwise; then the
  ticket's header discount (its %, else its total over its lines' total); since 2e, a ticket paid partly with points
  its loyalty refund factor instead (part 2e). A
  voucher return (the credit), the voucher's customer the ticket's when this store has it (else none). The stock back
  in (voucher return movement). The unit cost: null (the other store's cost is not known here), 0 for a no-cost item.
  Not done: RFID tags, the convention's use, loyalty points, the sellers of the return lines.
- **Call 2** (`confirm`) after the new ticket, the last step before the commit: the return's copy
  (`SalesCopyMapper.returnCopy`: `originalStoreCode`, each line's `originalLineNo`, the new ticket's number).
  Not answered, refused or "not accepted": `ExchangeRefusal`, the whole exchange rolled back (the return, the
  voucher, the stock, the sale), nothing after it (`ExchangeServiceTest.foreignRollback`, every code). Should the
  store's commit fail after call 2 (unlikely), the head office keeps a return the store has not: the store's next
  return takes the same number again and the head office's upsert by (store, number) replaces it.
- **The snapshot**: `return_header.original_sales_header_id` and `return_line.original_sales_line_id` nullable (their
  foreign keys kept); on the return `original_store_code`, `original_store_name`, `original_sales_number`,
  `original_sales_date`, `original_customer_code`, `original_loyalty_card` (null until 2e), on the line
  `original_line_no`, `original_discount_percentage`, `original_promotion_code`, `original_vat_percent`. Two
  additions to the plan: the store's name (the till and the prints name it) and the line's VAT rate (the voucher prints
  the sold rate, not the item's rate of today). All null on every other return; absent from the JSON when null.
  `ReturnHeader.foreignOriginal()`, `originalTicketNumber()`, `originalTicketDate()` (no getters: not in the JSON).
- **Readers** with the snapshot when the original is null: `SalesCopyMapper` (number, store, line numbers; no seller),
  `JpaSalesDocumentSource` (no card, no positions, no query), `TillEvents` (" du ticket X du magasin S"),
  `RfidSaleTags` (the line skipped), `SalesHeaderService.exchangeCustomer` (the ticket's customer when this store has
  it, else the default one), `ReturnExportService` (the number as a plain string; the customer when this store has it,
  else `PASSENGER_CUSTOMER`; each line's discount % and promotion code from the snapshot), `ExchangeTicketInfo`
  (`originalStoreCode`, `originalStoreName` for the receipt), `ReturnHeaderAPI` (`originalSalesHeader` from the
  snapshot with `id: null`, `storeCode`, `storeName`; the VAT rate; the Returns history's search finds the
  snapshot's number too). `SellerReport` joins the sold line (inner
  join): such returns are not in the report per seller (sellers left out).
- **Client**: `HeadOfficeClient.foreignTicket`, `foreignReturn` on the live template (2 s / 3 s); `LiveAnswer` carries
  a refusal's `code` and `params`.
- **Database**: section `store-foreign-returns` (run on the dev stores B and D on 2026-12-13). The index
  `ix_return_line_original_sales_line` is dropped and made again (a column in an index cannot change).
- Tests: `ExchangeServiceTest` (done with the snapshot and call 2's copy, the customer unknown, the switch off with no
  call, this store's ticket unchanged with no call, the refusals with nothing saved, ticket-details, the rollback of
  every code through Spring's proxy), `ExchangeColumnsTest` (the section = Hibernate's, the JSON),
  `SalesCopyMapperTest.foreignReturnCopy`, `SalesCopyCardNamesTest.foreignReturnNoCard`,
  `RfidSaleTagsTest.foreignLineLeftAlone`, `ReturnExportWholeReturnTest.foreignReturn`,
  `ReturnHeaderForeignOriginalTest`. `InstallationBeansProofTest` 172 to 173.

### Part 2d, what was built and decided

The selling store protects its own tickets: another store may have taken some of it back meanwhile.

- **Where**: a new `OwnReturnGuard` (store, `SALES_TO_HEAD_OFFICE`: only a store whose tickets are at the head office
  for the other stores to take back; a linked store without the sales push has no guard and nothing changes there).
  Its switch is `ForeignReturns.on()`, read at each question. Off: no call, no query, no copy read
  (`OwnReturnGuardTest.switchOff`, `ExchangeServiceTest.ownSwitchOffNoCall`: a client and a copy source that fail
  when touched).
- **Call 2 on every return or exchange of an own ticket**, the last step before the commit:
  `ReturnHeaderService.processReturn` after `doProcessReturn` (not edited), `ExchangeService.exchange` where 2c
  calls `ForeignReturnService.confirm` (the new ticket named first). The copy is the push's own
  (`SalesDocumentSource.loadCopy(RETURN, id)`: the card, the sellers, the line positions, the new ticket's number),
  so the later scheduled push is the same copy and only updates the head office's row.
- **Refused over what is left** (`FOREIGN_RETURN_OVER` 409): `ExchangeRefusal` with the head office's text and
  params, everything rolls back (the return, the voucher, the stock, the exchange's sale; no event: the event log
  writes after the commit). The head office names the other stores that took the line back
  (`params.stores`, "Boutique Lac (S02)", only when some other store did); the front has its own text for it
  (`serverErrors.FOREIGN_RETURN_OVER_STORES`, "déjà repris par Boutique Lac (S02)"). process-return now answers an
  `ExchangeRefusal` as `{error, code, params}` with its status (it was a 500).
- **Lenient otherwise**: no answer within the timeouts, any other refusal (`FOREIGN_RETURN_LINE_UNKNOWN`,
  `FOREIGN_RETURNS_OFF`, a 500...), a copy "not accepted", the copy or the call failing: the return goes on as before
  2d, its copy leaves with the scheduled push, and one event `RETURN_NOT_CHECKED` (Alert, subject the return, its
  amount, the reason in French) says the other stores' returns were not counted. Only the over-quantity refusal stops
  a return: the others say nothing about the quantity and would block the cashier for a head office problem.
- **Timeouts**: no new key. The convention question's live template (connect 1 s, read 2 s,
  `HeadOfficeClient.CONVENTION_*_TIMEOUT_MS`), shorter than the foreign calls' 2 s / 3 s: an own return does not
  need the head office, the cashier should not wait for it. New client calls `ownTicket`, `ownReturn`.
- **Lookup of an own ticket** (`GET /return-header/ticket-details`): switch on, one call 1 per lookup
  (`OwnReturnGuard.elsewhere`); the head office's `returnedBy` per line, this store's own entries left out, matched
  to the local lines by their position (`SalesCopyMapper.linePositions`) and checked by item code. A line gets
  `returnedElsewhere: [{storeCode, storeName, quantity}]`, its `remainingQuantity` and
  `remainingLineTotalIncludingVat` less the other stores' share. A line taken back entirely elsewhere is listed with
  `returnable: false` and "Déjà repris par le magasin …" (it was simply missing before). No answer, a refusal (the
  ticket not at the head office yet: 404), or the head office answering another store's ticket with that number: the
  local figures only.
- **Head office**: `ForeignTicketDTO.Line.returnedBy` (`storeCode`, `storeName`, `quantity`, absent when empty);
  `ReturnedQuantities` keeps the quantities per store; a number printed by several stores is the asking store's
  own ticket when it has one (the other stores still get `FOREIGN_TICKET_AMBIGUOUS`).
- **Not done, and why**: there is no cancel of a saved return (`DELETE /return-header/{id}` answers 405 since 3.6.0,
  no code sets a return CANCELLED), so "cancelling a return" has nothing to call; `ReturnDeleteClosedTest` still
  pins it. A ticket not yet at the head office is accepted unchecked (2b).
- **Known limit**: a return saved while the head office was offline and not pushed yet is not counted by the head
  office; for the few minutes until the push, a store's later own return is checked against the other stores without
  it (the local check still counts it). The lookup shows the true figure (local returns plus the other stores').
- Tests: `HoForeignReturnsServiceTest` (`returnedByStore`, `ownOverNamesStores`, `ownTicketWinsAmbiguity`,
  `storeLabel`), `OwnReturnGuardTest` (accepted, refused with the stores, every lenient outcome and its event, the
  switch off, the lookup and its local-only cases, ticket-details with and without an answer, process-return's 409),
  `ExchangeServiceTest` 2d (an own return and exchange recorded live, the refusal of a return, offline goes on with
  its event, the exchange's rollback and its offline commit through Spring's proxy, the switch off).
  `InstallationBeansProofTest` 173 to 174.

### Part 2e, what was built and decided

The loyalty of a ticket given back in another store: its points taken back once, with the selling store's rules, on the
card's member. No new job, no new configuration key, no new bean (`InstallationBeansProofTest` stays at 174).

- **Condition**: the store doing the exchange has the head office's loyalty (`ApplicationModeService
  .isLoyaltyOwnedByHeadOffice()`) and the loyalty on; else `FOREIGN_LOYALTY_TICKET` as in 2c. A convention card ticket
  stays refused. Then two new refusals (409, `{error, code, params}`), nothing saved:
  `FOREIGN_LOYALTY_MEMBER_UNKNOWN` (`cardNumber`): the card is not among this store's members with origin HEAD_OFFICE
  (a member just enrolled elsewhere and not pulled yet; a card of a store whose members are its own; never a local
  member with the same card); `FOREIGN_LOYALTY_BASE_UNKNOWN`: the ticket earned points but the head office has no earn
  base (sold before 3.6.0, or copied before 2e): never guessed.
- **Call 1 answers** (`ForeignTicketDTO.loyalty`, only for a ticket with a card): the card, the member's name, points
  earned and redeemed, the deduction, the earn base, the programme code of the selling store's EARNED movement, and
  `returnedBy` (what earlier returns of the ticket took, per store: points removed and given back). Each line
  `loyaltyEligible` (false on a line that earned none, rules A and B).
- **What earlier returns took**, per return (store and number): the return copy's own figures first
  (`ReturnCopyDTO.loyaltyPointsReversed`, `loyaltyPointsGivenBack`, sent live by call 2 and by the push), else its
  movements at the head office (`ho_loyalty_movement` by the card's member and its aliases and the ticket's number:
  REVERSED removed, ADJUSTED that added given back). The fallback covers the returns of before 2e, those made while the
  switch was off, and those not pushed yet. A return is counted once: its copy figure wins over its movements
  (`HoForeignReturnsService.takenByStore`, pure).
- **The copies**: `TicketCopyDTO.loyaltyEarnBase` and `TicketLineCopyDTO.loyaltyEligible` (false only), sent only when
  set: a ticket without points and every ticket of before 3.6.0 keep their JSON and hash (a card ticket re-queued after
  the update is sent once more, now with its earn base). The return copy's points are sent only while the switch is on
  and the ticket had a card; the head office keeps the received values when a later copy comes without them.
- **Store B computes** with the existing rules (`LoyaltyService.applyForeignReturn`, the body of `applyReturn` moved to
  one private `reverse` shared by both, unchanged): the share returned so far over every store (each line's TTC ×
  quantity returned / sold, a line returned in full counts whole), the earn base, the tier, the floor of the give-back,
  minus what the earlier returns took. Its rows link this store's return and no sale; their description names the
  selling store. The programme: this store's copy of the selling store's programme (by code), else the active one; none
  while the ticket had points: `FOREIGN_LOYALTY_TICKET`.
- **Paid partly with points**: the credit refunds only the money paid (`ReturnHeaderService.loyaltyRefundFactor` from
  the head office's figures, as a return in the selling store), the return's discount % carries the points share for
  the ERP, and the converted points go back in proportion (ADJUSTED). ticket-details gives the same keys as a ticket of
  this store (`loyaltyPointsRedeemed`, `loyaltyDeductionAmount`, `loyaltyRefundFactor`, `loyaltyHeaderFactor`,
  `loyaltyMember`), so the return screen shows the member and the points given back unchanged.
- **The new ticket** earns as in step 1; its member is this store's member of the card
  (`ForeignReturnService.memberIdOf`), its customer the 2c rule (the ticket's customer when this store has it).
- **Up to the head office**: LOYALTY_PUSH takes the rows as any movement. A fix found on the way: a give-back with no
  sale linked here was sent without a sales number, and the head office took it for a manual adjustment (refused
  without the adjust right). `LoyaltyMovementCopyRepository.findMovementDetails` now sends
  `coalesce(sale number, return's original sales number)`, `findNotApplied` counts such a row as linked to a sale
  (`SharedLoyaltyRoundTripTest.foreignReturnMovements`).
- **The selling store counts the other stores too** (my addition: with tiers its own-only figure would remove the tier
  fall a second time): during a return of its own card ticket, switch on and loyalty the head office's, one call 1
  (`OwnReturnGuard.loyaltyElsewhere`); the other stores' quantities and points enter `applyReturn` (a ticket now
  returned in full counts as a full return). No answer: this store's figures, the return marked
  (`ReturnHeader.headOfficeSilence`, transient) so call 2 is not made (the cashier waits once) and its
  `RETURN_NOT_CHECKED` gives the reason. A refusal (the ticket not at the head office yet): no other store could have
  taken it, this store's figures, call 2 as in 2d.
- **Database**: section `ho-loyalty-returns`: `ho_ticket.loyalty_earn_base` (double precision),
  `ho_ticket_line.loyalty_eligible` (bit), `ho_return.loyalty_points_reversed`, `loyalty_points_given_back` (int), all
  nullable, guarded, nothing written. No store column.
- **Known limit**: two stores giving back the same ticket within the same seconds may each miss the other's points (the
  quantities are still locked by call 2's row lock; the points are not). The next return of the ticket counts both.
- Tests: `ExchangeServiceTest` 2e (removed once with call 2's figures and the new ticket's member, a second return in a
  third store removes only the rest then the full return what is left, a promoted line that earned none, a ticket paid
  partly with points with ticket-details' keys, the refusals with nothing saved, the selling store counting S03's
  points with a tiered programme, its silent head office, no call when loyalty is local or the switch off),
  `HoForeignReturnsServiceTest` (`loyaltyOfCardTicket`: copy first, movements for an old copy and a return not pushed,
  negative and manual adjustments ignored, the programme, the promoted line, a later copy without points;
  `takenByStore`), `HoExchangeColumnsTest` (the section = Hibernate's columns, the mapper), `SalesCopyMapperTest
  .loyaltyEarnBaseAndLines`, `SharedLoyaltyRoundTripTest.foreignReturnMovements`.

### Step 2, fixes after the screen test (2026-12-13, the 10 scenarios passed)

- **Ticket not known yet.** `serverErrors.FOREIGN_TICKET_UNKNOWN` (fr, en, ar) adds that a recent ticket of another
  store may not have reached the head office yet: try again later. "Later", not "in a few minutes": a store pushes its
  sales every `headoffice.sales-push.interval-seconds` (1800 s by default), so a ticket can take up to 30 minutes.
- **Rounding of a cart promotion.** 5 % of 113.050 is 5.6525, half a millime. The till showed it with `toFixed` (the
  binary value is just under: 5.652, total 107.397) while the sale saved it half up after 15 digits
  (`Quantities.roundAmount`: 5.653) and the total sent raw (107.3975, saved 107.398): the saved ticket's discount and
  total did not add up to its lines (113.050 - 5.653 = 107.397). Now the cart pass rounds its discount once
  (`PromotionCalculationService`, `Quantities.roundAmount`) and its final total from it; the till rounds the discount,
  the total shown and sent, the payment's total and a manual ticket discount in % with `roundToThousandths` (the same
  steps). The same in a normal sale (the same cart pass and screens): not an exchange matter. Tickets saved before keep
  their figures.
- **"Accès à la gestion" tab.** Not a defect: with the badge accepted (`POS_MANAGEMENT_BADGE`, true on B and D) the
  popup opens on the mode last used on this POS machine (`localStorage.posAccessMode`, written at a tab click and a
  successful access), the badge when none; each dev front (8082, 8084) is its own origin, its own memory.
- **Event log.** Already: `EXCHANGE_DONE` names the selling store of a ticket of another store ("du ticket X du magasin
  S"), the new ticket and the amounts, and the rest given up ("reste ... abandonné par le client"); `RETURN_DONE` a
  return; `RETURN_NOT_CHECKED` an own return saved without the head office's check. No second event for the rest
  given up (it is on its exchange's row). Added: `FOREIGN_RETURN_REFUSED` (Alert), each refused attempt between stores
  with its reason, written at once; none for `FOREIGN_TICKET_UNKNOWN` (a mistyped number, or a ticket not sent up yet).
- **Third store.** `HoForeignReturnsServiceTest.thirdStoreSeesReturns`: B gave back all of D's ticket, C reads every
  line returned (nothing left) and its return of any line is refused 409 naming B, nothing saved.

### Step 2, last touches before the push (2026-12-13)

- **Voucher and refund slip of a ticket of another store**: the store on its own line « Magasin d'origine : <name> »
  (the code without a name) under « Ticket original : <number> », as the exchange ticket prints it, no longer
  "(magasin CODE)" in the ticket's line; same template switch (ORIGINAL_TICKET). The data of this store's returns is
  unchanged (the key only for another store's ticket: the old ticket snapshots still match).
- **Dev databases**: `devenv/db-update.ps1` runs the whole version script on the local databases marked with the
  version; run on the nine 3.7.0 databases, all sections there.
- **Return period of a ticket of another store** (read-only, not changed): the period of the store doing the exchange
  (`MAX_DAYS_FOR_RETURN` of this store, `ReturnHeaderService.canReturnSoldOn`, called by
  `ForeignReturnService.ticket` at the lookup and again at the exchange); the head office checks none and does not
  know the selling store's. Kept on purpose: the customer is served by the rules of the store in front of them. A
  network that wants one rule sets the same period in every store; a period of the selling store (or the shorter of
  the two) would need the head office to know each store's, a later choice.

## Step 3 — vouchers of other stores

**Status (2026-12-13): tested and pushed** on `release/3.7.0` (both repos; the new over-use Alert proved on the dev
instances with a real B / D scenario; the Retours list read in one query, F8). Notes left: the return detail popup
still loads by its own call (0.35-0.5 s); a reprint names the other store by its code; a split bill prints no "reste"
slip; event texts stay in the language they were written in (French, as every event).

A return voucher ("bon d'achat") given by one store, paid with in another store of the network. The head office is
the authority on a voucher used outside its store, as it is on a ticket returned outside its store (step 2).

### Decisions (2026-12-13, plan accepted)

- **Old numbers.** While the store takes part, a voucher number of before (`VOU-yyyyMM-NNNNNN`, the same in every
  store) is also asked at the head office. The same number open in two stores is refused as ambiguous, never picked.
- **The head office debit is a hold**, keyed (using store, sale number, voucher): taken when the other store asks,
  released after its rollback, confirmed by the sales push (the sale's copy names the voucher). The holds never
  confirmed are listed at the head office.
- **The head office registry** of the vouchers: filled by the return copies (voucher number, amount, expiry) and the
  sales copies' `voucherUsedAmount` (only when set); a one-time snapshot of the store's open vouchers when the switch is
  turned on; and an immediate background copy of a new voucher return (not waiting for the next push).
- **Offline.** Store B (not the issuing store) refuses a voucher of another store while it cannot reach the head
  office. Store A (the issuing store) takes its own voucher offline (lenient, recorded as `VOUCHER_NOT_CHECKED`); the
  head office refuses A's vouchers in the other stores while A is offline (two heartbeats missed).
- **Uses elsewhere are copied down** to the issuing store (its voucher's remaining amount follows). A partial use in
  another store prints a "reste" slip (the amount left on the voucher).
- **Parts.** 3a (the switch) and 3b (the numbering) first; 3c + 3d + 3e + 3f ship together.
- **Counting a voucher's rest (decision 1, 2026-12-13, with 3d + 3e; replaces the earlier "the issuing store reports
  only its own uses").** Every use that went through a head office hold is counted from `ho_voucher_use`, the issuing
  store's own included. The issuing store reports only its uses **not checked** at the head office: its used amount
  less `return_voucher.checked_used_amount` (what its own holds took), in the return copies' `voucherUsedAmount` and in
  the snapshot's `usedAmount`. **Rest = amount − given up − the issuing store's unchecked uses − every store's HOLD and
  CONFIRMED uses.** So a use is counted once: held, from its hold; taken offline at the issuing store, from the copy.
- **Snapshots and uses elsewhere (decision 2, 2026-12-13).** A snapshot never closes or reduces a voucher below what
  other stores hold or have confirmed: a voucher it does not name stays OPEN while another store has a HOLD or
  CONFIRMED use on it, and those uses stay counted (a snapshot never touches `ho_voucher_use`). CLOSED only stops new
  holds.

### Part 3a, the switch

The per-store switch "Accepte les bons des autres magasins" on the head office Stores page, next to step 2's
"Participe aux échanges inter-magasins": `ho_store.foreign_vouchers` (bit, null read as off), sent in each heartbeat
answer (`foreignVouchers`; an older store ignores it, an older head office sends none and the store keeps what it
saved). The store saves it in `hol_link_right` (code `FOREIGN_VOUCHERS`, `ForeignVouchers`, cached as
`ForeignReturns`) and shows it in `GET /config` (`foreignVouchersEnabled`, through the core interface
`ForeignVouchersSwitch`, false without the bean). The two switches are independent. Part 3a opens nothing; part 3b
uses it for the numbering only.

### Part 3b, the numbering

- **While the store takes part** (`ForeignVouchers.on()`), a new voucher is numbered
  `VOU-<store code>-<yyyyMM>-<NNNNNN>`, e.g. `VOU-STORE-B-202612-000001`: the store code is `DEFAULT_LOCATION` (the code
  the head office knows the store by, unique in the network), the month of the voucher, a counter of the store and the
  month from 1. Unique in the whole network, never the same as a number of before (those have no store code).
- **The counter**: the table `number_counter` (store database), one row per series (`VOU`), its month and its last
  value. The row is updated first (+1) in the return's own transaction, so it stays locked until the return ends: two
  returns at the same time wait one for the other and both succeed with the next numbers; a return that rolls back gives
  its number back. A new month starts again at 1. The row is created once (the db script; on a new database by the
  first voucher, in its own short transaction).
- **Switch off: today's code, unchanged** (`VOU-yyyyMM-` and the count of the vouchers + 1). Existing vouchers keep
  their numbers. A store code that cannot go in a barcode (empty, or not plain ASCII letters, digits, `-`, `_`, `.`)
  keeps today's number, with a WARN line.
- **RET- numbers are left as they are**: a return number is only unique in its store, and the head office keeps each
  return by (store, number); nothing in step 3 looks a return up by its number alone.
- **Where the number goes** (checked): `return_voucher.voucher_number`, `ho_return.voucher_number` and
  `payment.payment_reference` are varchar(255); the till's voucher field has no length limit; the voucher prints its
  number in a CODE128 barcode that shrinks to the paper's width (`.barcode-svg { max-width: 100% }`): 25 characters
  instead of 17, the bars about a fifth thinner (digits go two per symbol). A long store code makes the barcode denser:
  keep store codes short (10 characters or fewer) on 58 mm paper.
- **Built 2026-12-13** (3a + 3b together): tests `ForeignVouchersTest`, `ForeignVouchersHeartbeatTest`,
  `VoucherNumbersTest` (H2, two sessions: the rollback, the second return waiting for the first), `NumberCounterTableTest`,
  `ReturnVoucherNumberTest` (switch off: today's number), the 3a cases of `AppConfigAPITest`, `StoreServiceTest`,
  `HoExchangeColumnsTest`, `HeadOfficeHeartbeatAPITest`; `InstallationBeansProofTest` 174 to 176. Sections
  `ho-foreign-vouchers` and `number-counter` run on the nine local 3.7.0 databases (`devenv/db-update.ps1`).

### Part 3c, the head office voucher registry

Decided with the 3a + 3b report (2026-12-13): the vouchers switch stays independent of the exchanges switch; the
fallback to today's number for a store code unsafe in a barcode, the counter's transaction, the missing row created by
the first voucher and the help text are accepted. **Still open, carried to 3.8.0 (3.7.0 closed without it,
2026-12-14), then to the next versions (3.8.0 to 3.12.0 closed without it): the 58 mm barcode scan test** of a `VOU-<store code>-yyyyMM-NNNNNN` voucher (print one on 58 mm paper and
scan it at a till).

**No store calls the new endpoints yet** (part 3d): switch off or on, the POS machines behave as today. What 3c adds at
the store only feeds the registry.

- **The registry** (head office): `ho_voucher`, one row per (issuing store, voucher number): amount, used (null:
  unknown), given up, expiry, `OPEN` / `CLOSED`, the source (`RETURN_COPY`, `SNAPSHOT`, `LOADED`). `ho_voucher_use`:
  the uses through the head office, keyed (voucher, using store, sale number), `HOLD` / `CONFIRMED` / `RELEASED`; a
  HOLD or CONFIRMED use counts against the rest. `docs/modules/head-office.md` has the columns, keys and endpoints.
- **Filled from the return copies**: `HoVoucherRegistry.fromReturn`, called by `SalesCopyReceiver.saveReturn` (the
  push's upsert and the live return) in the copy's transaction; the copy code itself is unchanged. `ReturnCopyDTO`
  gains `voucherUsedAmount` (`@JsonInclude(NON_NULL)`): set only while the store takes part and the return has a
  voucher (`JpaSalesDocumentSource.voucherUse`), so every other copy is byte-identical (`SalesCopyVoucherUseTest`).
  A cancelled return, nothing left, or the rest given up: `CLOSED`; a copy without the used amount (the switch off
  since, an older store) keeps what is known and never reopens a closed row.
- **A use re-sends its return.** The push sends a return again only when `return_header.updated_at` moves, and a use
  writes only `return_voucher`: while the store takes part, `ReturnVoucherService.useVoucherAmount` also moves its
  return's `updated_at` (same transaction), so the next push carries the new `voucherUsedAmount`. Switch off: today's
  code, nothing touched.
- **The early copy**: a new voucher (`ReturnHeaderService.createReturnVoucher`) or a use, while the store takes part,
  asks `VoucherEarlyPush` for a sales push after the commit (`ConventionEarlyPush`'s mechanism: the push's settle
  delay + 5 s, about 35 s, only while the link is ONLINE). It registers an after-commit hook and returns: a failure, or
  the head office down, only leaves the copy to the scheduled push; the return is never slowed or failed. Not the live
  route `/ho/returns/live`: it needs the exchanges switch and checks a ticket.
- **The one-time snapshot**: `VoucherSnapshot` (every linked store), after each heartbeat answer: the switch on and no
  acknowledgement saved, the store's open vouchers (PENDING, something left) are sent (`POST /ho/vouchers/snapshot`);
  the head office answers `{received, closed}` and the store saves the acknowledgement in `hol_link_right` (code
  `FOREIGN_VOUCHERS_SNAPSHOT`): never sent again, even after a restart. Not acknowledged (error, an older head office):
  sent again at the next heartbeat. The switch off forgets it: on again, a new snapshot. The head office takes the list
  as complete: the store's OPEN rows made before `takenAt` and not named are closed (a LOADED voucher used up since,
  whose use was never copied). Runs on the heartbeat thread, never in a till's path; a failure never stops the
  heartbeat.
- **The vouchers already at the head office** (29 on the dev head office): loaded once by db/3.7.0 section
  `ho-vouchers` (source `LOADED`, used unknown, CLOSED when the return is cancelled or its rest given up), the newest
  return copy of each (store, number); run again, it loads only a voucher not yet there. Their used amount is known at
  the store's snapshot or the next copy of their return.
- **The endpoints** (`HeadOfficeForeignVouchersAPI`, the store's key, `/ho/**` chain): `GET /ho/vouchers/{number}`,
  `POST /ho/vouchers/{number}/hold` (row lock, the rest counted again under the lock, never more; the same key sent
  again: the same hold), `POST /ho/vouchers/{number}/release`, `POST /ho/vouchers/snapshot`.
- **Refusals** (`{error, code, params}`): `FOREIGN_VOUCHERS_OFF` 403 (the asking store), `FOREIGN_VOUCHER_UNKNOWN` 404,
  `FOREIGN_VOUCHER_NOT_ARRIVED` 404 (a number with the code of a store of this head office, not here yet),
  `FOREIGN_VOUCHER_AMBIGUOUS` 409 (open in two stores, both named, none picked; one open and one closed: the open one),
  `FOREIGN_VOUCHER_STORE_OFF` 403 (the issuing store not taking part), `FOREIGN_VOUCHER_STORE_OFFLINE` 409 (no heartbeat
  for `headoffice.voucher-issuer-offline-after-seconds`, 360 = two heartbeats of 180 s; never for the asking store's
  own voucher), `FOREIGN_VOUCHER_EXPIRED` 409, `FOREIGN_VOUCHER_USED_UP` 409; and for a hold `FOREIGN_VOUCHER_OVER` 409
  (above the rest, `params.rest`), `FOREIGN_VOUCHER_USE_CONFIRMED` 409 (a confirmed use is never changed or released),
  `FOREIGN_VOUCHER_INVALID` 400.
- **Own choices**: the issuer-offline threshold is its own key (the Stores page's offline threshold is three heartbeats,
  540 s); `GET` already refuses an expired or used-up voucher (the till needs no second rule); a release does not ask
  whether the store still takes part (a hold is always given back); the asking store's own voucher skips the issuer
  checks but not the ambiguity rule (as decided: never picked).
- **Built 2026-12-13**: tests `HoForeignVouchersServiceTest` (H2, the real repositories and receiver: the fill paths,
  the snapshot, each refusal, the hold repeated, replaced and over, the release, a confirmed use, the API, and two holds
  at the same time on one voucher in two real sessions: the second waits for the first's commit, then is refused or
  takes the remainder), `HoVoucherTablesTest` (the section in Hibernate's form, the load), `VoucherEarlyPushTest`,
  `VoucherSnapshotHeartbeatTest`, `ReturnVoucherUseTouchTest`, `SalesCopyVoucherUseTest`; `InstallationBeansProofTest`
  176 to 181. Section `ho-vouchers` run on the nine local 3.7.0 databases (`devenv/db-update.ps1`).
- **Open for 3d to 3f**: (1) double counting: settled by decision 1 above (the counting rule, built in 3d + 3e).
  (2) The list of holds never confirmed (decided) is part 3f. (3) A store taking part without a sales push
  (`SALES_TO_HEAD_OFFICE` off) sends no copies: its vouchers reach the registry only through its snapshot; a warning on
  the Stores page, part 3f.

### Parts 3d + 3e, the stores ask the head office

Decided with the 3c report (2026-12-13): decisions 1 and 2 above; the hold is the last step of the sale method; the
lenient path for the store's own voucher unknown or not arrived at the head office; no event for store B's refusals
until 3h. **Switch off (or a store not linked): today's code exactly**, no head office call on any sale; a sale paid
without a voucher never calls it either.

- **`NetworkVouchers`** (store, `LINKED_TO_HEAD_OFFICE`, acts only while `ForeignVouchers.on()`): the validate answer,
  the holds of a sale and their release. `HeadOfficeClient` gains `foreignVoucher` (GET), `holdVoucher` and
  `releaseVoucher` (POST `/ho/vouchers/{number}/hold|release`), on the live calls (short timeouts, never throwing).
- **Validate** (`GET /return-voucher/validate`, the payment page's call, its shape kept: `isValid`, `remainingAmount`;
  added `storeCode`, `storeName`, `foreign`, `headOfficeChecked`): a number this store does not have is asked at the
  head office (its rest, its store); a refusal is the head office's code. A number this store has is checked locally
  first (an invalid one is refused without asking), then asked too: the rest is the smaller of the two; the head office
  not answering, or answering UNKNOWN / NOT_ARRIVED: the local rest.
- **The sale** (`createAndSavePaymentsForSale`): a voucher payment whose number this store does not have is neither
  looked up nor debited locally (a hook beside the local lookup; today's block unchanged for every other number).
- **The hold** (`holdForSale`), the last step of `completeSale` (direct sale and exchange ticket, so before step 2's
  call 2 in an exchange) and of `completePendingSale` (parked ticket): one hold per voucher per sale, the sum of its
  payment rows, keyed (store, sale number, voucher). The exchange's own credit voucher is never sent. Every hold tried
  is released after a rollback (an after-completion hook, best effort, a failure only logged).
- **Store B, another store's voucher**: the head office refuses → the sale is refused with its code (409 / 400,
  `{error, code, params}` through `SalesHeaderAPI`); the head office not answering → refused,
  `FOREIGN_VOUCHER_HEAD_OFFICE_OFFLINE`; an answer without a code → `FOREIGN_VOUCHER_HEAD_OFFICE_REFUSED`. Nothing is
  debited locally. `payment.voucher_store_code` = the issuing store's code.
- **Store A, its own voucher**: held at the head office too; the head office's rest wins over the local balance. Held →
  `payment.voucher_store_code` = its own code and `return_voucher.checked_used_amount` += the amount (decision 1).
  Refused with AMBIGUOUS (an old number open in two stores), USED_UP, OVER, EXPIRED, USE_CONFIRMED or INVALID → the
  sale is refused. The head office not answering, or answering UNKNOWN / NOT_ARRIVED (not there yet) → lenient: the
  local balance is used, `voucher_store_code` stays null, event `VOUCHER_NOT_CHECKED` (Alert, on the ticket) with the
  reason. An old number (no store code) is asked like any other.
- **Copies and snapshot**: `voucherUsedAmount` and the snapshot's `usedAmount` are used − checked (never below 0,
  `SalesCopyMapper.uncheckedUsed`). Which vouchers the snapshot sends is unchanged (a local rest above 0).
- **Head office**: the rest already counted every store's holds (no change); a snapshot no longer closes a voucher
  other stores hold or confirmed (`HoVoucherUseRepository.countByOtherStores`, decision 2).
- **DB**: db/3.7.0 section `voucher-checks` (store tables, guarded): `payment.voucher_store_code varchar(50)`,
  `return_voucher.checked_used_amount double precision`.
- **Front**: only the refusal sentences (`serverErrors.FOREIGN_VOUCHER_*`, `FOREIGN_VOUCHERS_OFF`, fr / en / ar) and the
  event label; the payment page is unchanged. Showing the voucher's store is part 3g.
- **Built 2026-12-13**: tests `NetworkVouchersTest` (accept, each refusal, offline on both sides, hold then rollback
  then release, own held / lenient / refused, the ambiguous old number, the credit voucher skipped, validate),
  `SaleVoucherHoldPathsTest` (direct sale, exchange ticket, parked ticket: no local lookup, the hold after the stock
  and before the export, a refusal refusing the sale), `HeadOfficeClientVouchersTest` (the wire), `UncheckedVoucherUseTest`,
  `VoucherCheckColumnsTest`, `HoVoucherCountingTest` (the issuing store's hold reduces the rest another store reads
  right after; its copy does not count the held use twice; decision 2); `InstallationBeansProofTest` 181 to 182.
- **Open**: (1) if store A's hold answer is lost (sent, held, the answer timed out), A goes on leniently while the head
  office keeps a HOLD: the rest is under-counted (the safe side) until part 3f confirms or releases it, matched by
  `voucher_store_code` null. (2) The confirmation of the holds by the sales push, and the list of holds never
  confirmed: part 3f. (3) No event for store B's refusals until part 3h. (4) The 58 mm barcode scan test (from 3b).
  (5) For part 3f: a use in another store copied down to the issuing store must raise both its `used_amount` and its
  `checked_used_amount` (it is counted at the head office from its hold), or the store would report it back.

### Part 3f, confirm and copy down

Decided with the 3d + 3e report (2026-12-13), with the four answers of the 3f plan: (A) the issuing store pulls the uses
of its vouchers while its switch is on and, once off, until the head office says nothing waits (a store that never took
part makes no extra call); (2) a checked payment without a live hold is recorded CONFIRMED with a WARN; (3) the release
by hand now, its own right and event (the button in 3g); (4) a store taking part without a sales push is refused
another store's voucher, its own stay lenient. **Switch off and no voucher payment: today's code exactly**; the push and
the copies down are not rewritten, the new part sits beside them; no new job.

- **Payment copy** (`PaymentCopyDTO`, `SalesCopyMapper.voucherPayments`): `voucherNumber` and `voucherStoreCode`, written
  only when set (`NON_NULL`), so every other copy is byte-identical. A payment with `voucher_store_code` (checked at the
  head office) sends both, whatever the switch is now; with the switch on, a RETURN_VOUCHER payment without it (the store
  went on leniently) sends `voucherNumber` alone (its reference, trimmed).
- **Confirm** (`HoVoucherUseConfirmer`, head office, in the ticket copy's own transaction, after its save in
  `SalesCopyReceiver.saveTicket`): a COMPLETED copy's voucher payments, summed per voucher. With the voucher's store: the
  use keyed (using store, sale number, voucher) becomes CONFIRMED with the copy's amount (WARN if the hold's differed);
  already CONFIRMED: nothing (a copy sent again); no live hold (none, or RELEASED): recorded CONFIRMED with a WARN (the
  sale happened). A voucher not in the registry: WARN, nothing.
- **Lost answer**: a copy naming the voucher without its store while a HOLD of the same key exists: the store went on
  leniently and reports that use itself (used − checked), so the hold is RELEASED, `released_by` = `SALES_COPY`. Counted
  once.
- **Copy down**: a use confirmed by another store than the issuing one is recorded in the copies down, domain
  `VOUCHER_USES` (new `DataDomain`, LOCAL / HEAD_OFFICE), code `USE:<id>`, addressed to the issuing store alone
  (`HoVoucherUsesDownProvider`; a missing or not confirmed use is answered as removed; the startup backfill targets each
  confirmed use's issuer). At the store, `VoucherUsesDownHandler` (the existing `CopiesDownJob`, every 60 s): one
  transaction per record under the voucher's lock; a new (voucher, store, sale) raises both `used_amount` and
  `checked_used_amount` (so it is never reported back), COMPLETED when nothing is left, and keeps the row in the new
  table `return_voucher_use` (store code and name, sale number, amount, used and confirmed dates). The same record
  again: unchanged. A voucher this store does not have: an error of the record (WARN), not retried. A use taking the
  voucher above its amount is applied as is, with a WARN.
- **Option A**: the heartbeat answer carries `voucherUsesVersion` (absent when none): the last `VOUCHER_USES` change
  addressed to that store (`CopiesDownFeed.lastVersionForStore`). The handler is active while the switch is on, or while
  its cursor is below that number.
- **Holds never confirmed** (`HoVoucherHolds`, `HoVoucherHoldsAPI`): `GET /admin/headoffice/voucher-holds/unconfirmed`
  lists the holds still HOLD after `headoffice.voucher-hold-unconfirmed-after-hours` (default 24), oldest first: store,
  voucher and its store, amount, sale number, held at, age in hours (`{afterHours, holds}`; right
  `read:admin-headoffice-stores`). Nothing is released automatically. `POST .../{id}/release` releases one by hand:
  right `write:admin-headoffice-voucher-holds` (given to ADMIN, listed on the head office Roles page), `released_by` =
  the login, event `VOUCHER_HOLD_RELEASED` (written only where the event log is on: never on a head office in version 1,
  hence `released_by`); RELEASED again: no change; CONFIRMED: 409 `FOREIGN_VOUCHER_USE_CONFIRMED`; unknown: 404
  `VOUCHER_HOLD_UNKNOWN`; no right: 403 `VOUCHER_HOLDS_FORBIDDEN` (params.permission).
- **No sales push**: a store taking part whose reported `salesUpstreams` are known and without HEAD_OFFICE gets 409
  `FOREIGN_VOUCHER_NO_SALES_PUSH` (params storeCode) on another store's voucher (read or hold): its use could never be
  confirmed. Its own vouchers are not held either (same refusal), and the store goes on leniently (not in
  `REFUSING_OWN`: `VOUCHER_NOT_CHECKED`). Unknown upstreams (nothing reported yet) are not refused. The Stores page's
  data gains `foreignVouchersWithoutSalesPush` (switch on and no sales push) for 3g's warning.
- **Turning a store's switch off**. As the using store: its open holds stay and are confirmed by its ticket copies (the
  voucher fields are sent whatever the switch); new holds are refused (`FOREIGN_VOUCHERS_OFF`); its releases are still
  accepted. As the issuing store: new holds by others are refused (`FOREIGN_VOUCHER_STORE_OFF`); holds already made are
  confirmed normally and their uses keep coming down (option A) until the store's cursor reaches the announced number.
  Residual case: a lost answer at a store whose ticket is pushed only after its switch was turned off sends no voucher
  number, so the hold stays: it is listed as unconfirmed (the safe side: the rest is under-counted).
- **DB**: db/3.7.0 section `voucher-uses`: store `return_voucher_use` (where `quick_quantity` is: unique key
  (voucher, store, sale), foreign key to `return_voucher`), head office `ho_voucher_use.released_by varchar(100)`
  (section `ho-vouchers`, not released yet, now creates the table with it; `voucher-uses` adds it where 3c ran). Run
  on the nine local 3.7.0 databases with `devenv/db-update.ps1` (2026-12-13).
- **Front**: only the texts: `serverErrors.FOREIGN_VOUCHER_NO_SALES_PUSH`, `VOUCHER_HOLDS_FORBIDDEN`,
  `VOUCHER_HOLD_UNKNOWN`, the event label, the right's name (`RIGHT_LABEL_KEYS`, `extraPermissions` of the Stores
  route, `AdminLabels.java` regenerated), the domain's label on "Données échangées"; `tools/exchange-check.mjs` 3f cases.
- **Built 2026-12-13**: tests `HoVoucherConfirmTest` (confirm and confirm repeated, the copy down's record and backfill,
  own use not copied down, the lost-answer release, no live hold, amounts summed, the unconfirmed list and the release
  by hand, the API's rights, no sales push, the switches off with open holds and the heartbeat's number),
  `VoucherUsesDownHandlerTest` (applied once, used up and over, problems, active), `SalesCopyVoucherPaymentsTest` (copies
  byte-identical, the fields), `VoucherUsesHeartbeatTest`, `VoucherUsesTablesTest`, `HoVoucherUseReleasedByTest`;
  `InstallationBeansProofTest` 182 to 187.
- **Open**: (1) the residual lost answer after a switch off (above). (2) A sale saving a stale voucher at the issuing
  store while a copied-down use is applied: the same race as two tills of one store today (the copy down locks the
  voucher; the sale's save does not). (3) A record whose voucher is not at the store is not retried (its error stays on
  "Données échangées"). (4) The screens: the unconfirmed list and its release button, the warning on the Stores page,
  where a voucher was used at the store: part 3g.

### Parts 3g + 3h, the screens and the events

Decided with the 3f report (2026-12-13), with the four answers of the 3g plan: (1) the "reste" slip is printed after a
partial use of the store's own voucher too, on every store (written in the 3.7.0 release notes); (2) the head office
page sits under Ventes beside Tickets and Retours, its own right `read:admin-headoffice-vouchers` (ADMIN), and the
unconfirmed list moved to that right; (3) no new columns on `ho_ticket_payment`; (4) the store's uses table lists this
store's own sales too.

- **The ticket's vouchers** (`SaleVouchers`, store): the answers of `POST /sales-header/process-sale`,
  `complete-pending` and the exchange gain `vouchers` (only when the ticket was paid with one; absent otherwise, so every
  other answer is unchanged): one entry per voucher, `voucherNumber`, `amount` (paid with it on this ticket),
  `storeCode`, `storeName` (from the head office's answer), `foreign`, and `rest`, `voucherAmount`, `expiryDate`. The
  own voucher's rest is its local balance after the sale, the head office's when less; another store's is the head
  office's answer to the hold (kept on the sale, `SalesHeader.heldVouchers`, transient). The exchange's credit voucher
  is not listed. `GET /sales-header/{id}/details` (the reprint) carries `vouchers` without the rests.
- **Payment page**: a voucher of another store shows « Bon du magasin X, reste Y » on its card (validate's
  `storeName` / `storeCode`); the refusals keep their sentences (`serverErrors.*`, 3d + 3e).
- **The "reste" slip**: after a sale or an exchange, each voucher of `vouchers` with a rest is printed with the
  voucher print of a partly used voucher (`buildVoucherRest`, `libs/voucher-rests.js`): the same number, « Magasin
  d'origine » when another store's, « MONTANT DU BON » = the rest in large, the initial amount and the part used; no
  lines, no original ticket. Each in its own window 1.2 s after the previous one.
- **The sale ticket** and its reprint: the voucher payment row of another store's voucher adds « Magasin du bon : »
  (the name at the sale, the code on a reprint). Tickets history's detail says « Bon du magasin X » under the reference.
- **Store, Retours**: the voucher's detail lists its uses (`VoucherUsesList`, `returnVoucher.uses` of
  `GET /return-header/{id}/details`): this store's finished tickets paid with it (one row per ticket, « ici ») and the
  uses in other stores copied down (`return_voucher_use`), oldest first.
- **Head office, « Bons du réseau »** (`NetworkVouchers.vue`, route `admin-headoffice-vouchers`, Ventes after
  Retours): `GET /admin/headoffice/vouchers` (`HoNetworkVouchers`, `HoNetworkVouchersAPI`; storeId, status OPEN /
  CLOSED, number: a part, any case; page, size 20, max 100): each voucher with its store, return number, dates, amount,
  used, held, confirmed, rest (the registry's rest less every HOLD and CONFIRMED use, as the stores are answered),
  status and its uses (store, sale, amount, status, held / confirmed / released at, released by), and `summary` (open
  vouchers, uses held, uses confirmed, holds not confirmed after N hours). Right `read:admin-headoffice-vouchers` (403
  `VOUCHER_HOLDS_FORBIDDEN`), also for `GET .../voucher-holds/unconfirmed` (was `read:admin-headoffice-stores`).
  The page: the banner list page, four tiles, filters, a click opens the voucher's uses below its row (no popup); tab
  « Réservations non confirmées » with « Libérer » shown with `write:admin-headoffice-voucher-holds` only, after a
  confirmation. The release right is listed on the Roles page through this route (moved from the Stores route).
- **Stores page**: a warning badge in the list and a note under the switch (form and detail) for a store that takes
  part without sending its sales (`foreignVouchersWithoutSalesPush`; the form reads `salesUpstreams`).
- **Day journal**: a voucher of another store (`voucher_store_code` not this store's) is its own entry « <method>
  (STORE-D) », on the line and in the totals, in the voucher method's place.
- **Events (3h)**: `FOREIGN_VOUCHER_USED` (Notable, the ticket) when the hold of another store's voucher succeeds (the
  amount, the rest); `FOREIGN_VOUCHER_REFUSED` (Alert, the voucher as subject, the code as new value, written at once)
  when the head office refuses a voucher or does not answer, at the payment page's check or at the sale, for another
  store's voucher and for the store's own refused there; never for `FOREIGN_VOUCHER_UNKNOWN`. `VOUCHER_NOT_CHECKED`
  as before. Labels fr / en / ar.
- **Built 2026-12-13**: tests `SaleVouchersTest` (entries, rests, reprint, no key, the uses list),
  `DayJournalServiceTest.foreignVoucherLabel`, `TillEventsTest.foreignVouchers`, `NetworkVouchersTest.heldAndEvents`,
  `HoVoucherConfirmTest.networkVouchersPage` and `apiRights` (the new right); `ZZDataInitializerRolesTest` lists the
  new right; `InstallationBeansProofTest` 187 to 189. Front: `tools/exchange-check.mjs` 3g + 3h cases.
- **Open**: (1) the store's Retours list has no "used elsewhere" mark (the uses are in the detail only): done after
  the screen test (back end; the badge is the front's next step). (2) The reprint names the voucher's store by its code
  (the name is known at the sale only): kept (decided 2026-12-13). (3) The split bill's receipt prints no "reste" slip
  (another answer): not done, no customer uses the split bill (decided 2026-12-13).

### Step 3 screen test setup (2026-12-13, the 3g build)

Instances from the clean copy `C:\zsretail-dev\clean` (back d945be0d, front 8195197; `start-3g.ps1`, the same options as
step 2: the sales push every 60 s, the event log on B and D, B `convention.enabled`, D `ownership.loyalty=HEAD_OFFICE`):

| Instance | Back end | Front (dev server) | Database |
|---|---|---|---|
| Head office | http://localhost:888/zsretail/api | http://localhost:8081 | `pos_headoffice` |
| Store B (STORE-B) | http://localhost:555/zsretail/api | http://localhost:8082 | `pos_store_b` |
| Store D (STORE-D) | http://localhost:559/zsretail/api | http://localhost:8084 | `pos_store_d` |

The seeded logins (`admin`, `responsible`, `cashier`: `ZZDataInitializer.initUsers`). The head office's vouchers
switch is on for STORE-B and STORE-D (saved through the Stores API, as the page does), off for SHOWROOM-S; both stores
had received it and sent their snapshot before the coded voucher was made.

**Vouchers prepared**

| Voucher | Store | Amount / rest | What it is for |
|---|---|---|---|
| `VOU-STORE-D-202612-000001` | D | 59.500 / 59.500 | D's new coded voucher (return `RET-202612-000007` of D's ticket `STORE-D261213008`, after the switch): use it in B in part (the card says « Bon du magasin Store D, reste 59,500 », the "reste" slip prints), then in full; then D's paper again at D: refused (used up). Its uses show at D (Retours, the return's detail) and on the head office page. |
| `VOU-202612-000001` | D | 23.800 / 23.800 | D's old voucher of before the switch, known at the head office from D's snapshot: B takes it as D's. |
| `VOU-202612-000011` | B | 53.699 / 31.089 | B's old voucher used in part before the switch (22.610): D sees only its rest, 31.089. Also `VOU-202612-000013` (59.500, rest 5.801). |
| `VOU-202612-000008` | B and D | B 22.610, D 23.800 | The same old number in two stores (D's: the voucher of return `RET-202612-000006` of `STORE-D261213010`, renamed by SQL): refused as ambiguous everywhere, its own store too (`FOREIGN_VOUCHER_AMBIGUOUS`, event `FOREIGN_VOUCHER_REFUSED`). |
| `VOU-NOPE-1` | none | | An unknown number: `FOREIGN_VOUCHER_UNKNOWN`, no event. |

**Tickets that can be returned or exchanged** (cash, 2026-12-13): B `STORE-B261213015` (83.300: B2-PEINT-01 ×1,
3802216010006 ×2), B `STORE-B261213016` (47.600: B2-PEINT-02 ×2; for the exchange keeping a rest as a voucher, which is
then a coded B voucher `VOU-STORE-B-…` to use at D), D `STORE-D261213009` (38.080: B2-PEINT-02 ×1, 3802216010007 ×1).
`STORE-D261213008` and `STORE-D261213010` were given back whole (the vouchers above). Older tickets of step 2 stay
(this section's list is the one to use).

**Offline scenarios** (from PowerShell; a single `-Name` works with `-File`):

- Head office down: `powershell -NoProfile -File C:\zsretail-dev\clean\stop.ps1 -Name headoffice`. B refuses D's
  voucher (`FOREIGN_VOUCHER_HEAD_OFFICE_OFFLINE`, event `FOREIGN_VOUCHER_REFUSED`); D takes its own voucher
  leniently (`VOUCHER_NOT_CHECKED`). Back: `cmd /c "powershell -NoProfile -File C:\zsretail-dev\clean\start-ho-3g.ps1 >
  C:\zsretail-dev\clean\logs-start-ho-3g.txt 2>&1"`; D's next push (60 s) reports that use and the head office's rest
  follows.
- Store D down: `powershell -NoProfile -File C:\zsretail-dev\clean\stop.ps1 -Name store-d`. After 360 s without its
  heartbeat (two of 180 s) the head office refuses D's vouchers in B (`FOREIGN_VOUCHER_STORE_OFFLINE`). Back:
  `cmd /c "powershell -NoProfile -File C:\zsretail-dev\clean\start-d-3g.ps1 > C:\zsretail-dev\clean\logs-start-d-3g.txt
  2>&1"` (the options of `start-3g.ps1`).
- Everything: `stop-3g.ps1` (the three back ends and the three fronts), then `start-3g.ps1` and
  `start-dev-fronts-3g.ps1`. A java child started from a cmd redirect keeps its log open: a new log name each start.

### Step 3, fixes after the screen test (2026-12-13, back end)

The screen test passed its scenarios and showed one weakness: `VOU-202612-000001` of D (23.800) was used 22.610 at B
(confirmed 18:04:33), then 23.800 at D while the head office was down (18:06:53, `VOUCHER_NOT_CHECKED`). D still had
the whole voucher: it learned B's use only at its copies down (`headoffice.pull.interval-seconds`, 30 minutes by
default), at 18:10:47. The head office's rest went to −22.610, its page showed 0, nothing was flagged. Decided with the
plan (2026-12-13): no event at the head office (the event log stays the stores' in version 1): the page, a tile and a
WARN line instead; no other offline guard than the early fetch; the reprint keeps the store's code; no "reste" slip for
the split bill; the event texts stay French (the event log's habit since 3.4.0, the titles translated).

- **A1, the early fetch** (`HeartbeatJob.pullVoucherUses`): an ONLINE heartbeat answer whose `voucherUsesVersion` is
  above the store's VOUCHER_USES cursor pulls that domain at once (`CopiesDownPuller.runDomain`, as the conventions and
  the ticket templates), so a store's balance of its own vouchers follows within the heartbeat (3 minutes), the
  balance its offline leniency uses. No version (the store takes no part and nothing waits, or an older head office)
  or the cursor already there: nothing, beyond one cursor read when a version is announced. Skipped while a pull runs;
  a failure is one WARN line, the heartbeat stays SUCCESS. No new job, no setting. In the test, D's heartbeat reached
  the head office 4 s after B's confirmation: D would have known 1.190 was left two minutes before the head office
  stopped.
- **The offline leniency**: unchanged, and already "the local rest less the uses copied down" (they raise
  `used_amount`). With A1 the window left is a use confirmed after the store's last heartbeat before the outage; while
  the head office is down no other store can use the voucher (`FOREIGN_VOUCHER_HEAD_OFFICE_OFFLINE`).
- **Head office, « Bons du réseau »** (`HoNetworkVouchers`): `rest` is the true rest, below 0 when over-used (no
  longer capped); `overUsedAmount`; `displayStatus` OPEN, USED_UP (nothing left), OVER_USED, CLOSED (the stored
  CLOSED with something left), the stored `status` untouched (the stores' check reads it); the status filter is on
  `displayStatus` (`HoVoucherRepository.VIEW`, the uses summed in a subquery, to the millime); tiles `openVouchers`
  (something left on them) and `overUsedVouchers`. `HoVoucherRegistry` writes one WARN line when a return copy or a
  snapshot raises the issuing store's used amount and takes the voucher below 0 (once: a copy sent again changes
  nothing).
- **Store, the Alert `VOUCHER_OVER_USED`** (subject the voucher's return, the amount over as the amount, French text
  with the voucher, used of amount, the other store's sale): written by `VoucherUsesDownHandler` with its WARN, after
  the use's commit; nothing when the event log is off. The return's detail carries `returnVoucher.overUsedAmount`
  (used + given up − amount, 0 when not over); its uses list marks `notChecked` on this store's own ticket paid
  without the head office's check (no voucher store code on the payment), only when the voucher was used in other
  stores too (before the vouchers between stores no payment has that code: the mark would say nothing).
- **Store, Retours list**: `GET /return-header/history` adds `usedElsewhereCount` and `usedElsewhereAmount` to a
  voucher used in other stores (one grouped query of `return_voucher_use` for the page; none without a voucher).
- **Index** `ix_payment_reference` (db/3.7.0 section `payment-reference`, Hibernate's form, `@Index` on `Payment`):
  the return's detail read the whole payment table for its voucher's uses; `findVoucherUses` sends the number as
  varchar (`cast(:number as string)`), SHOWPLAN on `pos_store_d`: an Index Seek. Applied to the nine local 3.7.0
  databases with `devenv/db-update.ps1`.
- **Normal sale path and switch off**: nothing on the sale path (the fetch runs on the link thread after the
  heartbeat; the event, the marks and the index are read on admin pages). A store with the switch off and nothing
  waiting: no fetch, no query beyond what it did. The Retours list asks `return_voucher_use` once per page with
  vouchers on every store (an empty table there).
- **Tests**: `VoucherUsesHeartbeatTest` (above the cursor, at it, none, switch off with a use waiting, skipped or
  failing pull), `VoucherUsesEarlyPullRoundTripTest` (network-tests: the head office's feed and provider, the store's
  heartbeat, puller and handler; B's use in D's balance at D's next heartbeat), `HoVoucherConfirmTest.overUsedVoucherShown`
  (rest −7, OVER_USED, USED_UP, CLOSED, OPEN, the filter, the tiles, one WARN), `VoucherUsesDownHandlerTest.overUseWritesAnAlert`,
  `SaleVouchersTest.notCheckedAndOverUsed` and `usedElsewhereMark`, `PaymentReferenceIndexTest`.
- **Front (front a150825, 2026-12-13)**: « Bons du réseau » shows the true rest (red, « dépassé de X TND », a tinted
  row), the four statuses and their filter, the tile « Bons dépassés » (a click filters on them); the store's return
  detail shows the rest at 0 with « Dépassé de X », the uses list « non vérifié par le siège », the Retours list a badge
  « N utilisation(s) ailleurs · montant »; the remaining amount there also takes off the forfeited part (it did not).
  F1 « Émis par {store} », F2 « Utilisations du bon {number} », the event title of `VOUCHER_OVER_USED`, fr / en / ar.
- **F7, what really happened** (read in `Payment.vue`, the focus rule checked in Chrome on a bare page): the voucher
  field was `:disabled="loading"` during the check. Chrome moves the focus of a field that becomes disabled to the page
  and does not give it back, so the next Enter went to the page's own key handler, which **completes the payment when
  the sale is fully paid** (no other guard). And a check again set the card to `min(rest, amount due − total paid)`,
  the card's own amount counted as paid: a voucher paying the whole rest went to 0, the next check put it back (the
  "cleared silently"). Fixed: Enter on keydown, stopped in the field (never completes a payment), read-only (not
  disabled) while checking, the focus put back after (not taken from another field), the page's Enter waits while a
  check runs, a check again keeps the same amount (`libs/voucher-check.js`, cases in `tools/exchange-check.mjs`).

## Later (after 01/01)

- Step 2, tickets of other stores (above); step 3, vouchers of other stores: the head office as the authority (both the origin
  store and the other store ask it while the switch is on), the per-store switches on the Stores page sent with the
  heartbeat, a snapshot of a foreign ticket (the return's links to the sold ticket are not nullable), the loyalty
  reversal at the head office, the copies' missing links (return line to sold line, the voucher payment's reference),
  the numbering with the store code.
