# Exchange (échange) — design and steps (3.7.0)

Asked by ZEN, built generic and configurable. An exchange: the customer returns items and takes new items in one
operation at the POS. New items dearer: he pays the difference. Cheaper: the rest becomes a voucher if the voucher is
allowed, else it is lost. Investigation of 2026-12-12 (the code as it was, the ERP, loyalty, the head office): its
report is in the conversation of that day; what it decided is below.

## The model

- No new payment method. An exchange is a return of type `RETURN_VOUCHER` (the existing `processReturn`) whose voucher
  pays the new sale at once (the existing `processCompleteSale`, a payment of type `RETURN_VOUCHER`), both in one
  transaction (both or nothing) and linked. The voucher is not printed, unless a rest stays on it (voucher allowed).
- The ERP, the session closing, the tickets X and Z need no change: the voucher payment is never sent
  (`SessionExportService.sentToErp`), the voucher return is counted as such.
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
  and its grant put on the return (MAKE_RETURN) or the sale (a manual discount). `EXCHANGE_FORFEIT_NOT_CONFIRMED`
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
  there is one. The exchange's return stays counted where it was (a voucher return): no total changes.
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

## Later (after 01/01)

- Step 2, tickets of other stores; step 3, vouchers of other stores: the head office as the authority (both the origin
  store and the other store ask it while the switch is on), the per-store switches on the Stores page sent with the
  heartbeat, a snapshot of a foreign ticket (the return's links to the sold ticket are not nullable), the loyalty
  reversal at the head office, the copies' missing links (return line to sold line, the voucher payment's reference),
  the numbering with the store code.
