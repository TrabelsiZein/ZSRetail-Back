# Cash sessions: tickets X and Z

**Vocabulary (3.2.0).** A session has two closing steps, always named the same on the screens, tickets and messages:
the **cashier closes** it, "Fermer la session" / "Fermée" (en "Close session" / "Closed", ar إغلاق الجلسة / مغلقة;
status `CLOSED`, `closedAt`); the **responsible does the final closing**, "Clôturer la session" / "Clôturée" (en "Final
closing" / "Finally closed", ar الإقفال النهائي / مقفلة نهائيًا; status `TERMINATED`, the counts `RESPONSIBLE`). The
code keeps its names: "verify" / "verification" in this file, in the keys, the endpoint `/cashier-session/verify`, the
permission `read:verify-session` and the setting `VERIFY_PREVIOUS_SESSION_BEFORE_OPENING` mean the final closing.

**Status**: 3.1.0. Step A (backend, `478ed95`) and step B (the print code and the buttons of the two session pages,
front `45cfd32`) done; step 2: the cashier's closing ticket is the ticket Z (setting `CASHIER_CLOSING_TICKET`).
3.2.0, step 6: scanned-tickets methods at closing and on the tickets X / Z ("Scanned tickets" below).

A cashier session (`CashierSession`) is `OPENED` by the cashier, `CLOSED` by the cashier with the count of the till
(`SessionCashCount` rows `POS_USER`), then `TERMINATED` when a responsible verifies it (rows `RESPONSIBLE`,
`responsibleClosureCash`). Customers (ParaFendri, ZEN) asked for the "ticket X" (the open session so far) and the
"ticket Z" (the closed session): one 80 mm ticket built from one DTO.

Store application only; nothing on the head office. No table or column was added; the sale, payment, return and
closing code is unchanged. One General setup row (step 2) chooses the ticket the till prints at the cashier's closing.

## Endpoint

`GET /cashier-session/{id}/report-ticket` (`CashierSessionAPI`), read-only, 404 when the session does not exist.
Like the rest of the API it checks no role: the admin page that prints it (`SessionHistory.vue`, admin and
responsible; the sessions dashboard `SessionDashboard.vue` was removed in 3.2.0) is guarded by the frontend.

Built by `store.service.SessionReportService` into `store.dto.SessionReportTicketDTO`:

| Field | Content |
|---|---|
| `type` | `X` for `OPENED`, `Z` for `CLOSED` and `TERMINATED` |
| header | `sessionNumber`, `status`, `cashierName` (full name, else user name), `openedAt`, `closedAt` (null on X), `openingCash` |
| `sales` | `ticketsCount`, `vatLines[]` (`rate`, `baseHT`, `vatAmount`, `totalTTC`), `totalHT`, `totalVat`, `taxStamp`, `totalTTC`, `lineDiscounts`, `ticketDiscounts`, `loyaltyDiscounts`, `cancelledCount`, `pendingCount` (X only, null on Z) |
| `returns` | `count`, `simpleCount` / `simpleAmount` (SIMPLE_RETURN, cash), `voucherCount` / `voucherAmount` (RETURN_VOUCHER), `totalAmount` |
| `netSales` | `sales.totalTTC - returns.totalAmount` |
| `payments[]` | per method: `code`, `name`, `cash`, `ticketsCount`, `amount` |
| `control[]` | per method: `expected`, `counted`, `difference` (= counted - expected); on X `counted` and `difference` are null |
| `verification` | `TERMINATED` only: `verifiedBy`, `verifiedAt`, `perMethod`, `lines[]` (as `control`) or `totalExpected` / `totalCounted` / `totalDifference` |
| `modifiedAfterClosing`, `paymentChangesAfterClosing` | `PaymentChangeLog` rows on the session's tickets created after `closedAt` |
| `sessionCashiers` | 3.9.0: the cashiers of a session several held, their tickets and amounts, the passations; absent otherwise (`cashier-change.md`, step 5) |
| `printedAt`, `printedBy` | server time, the logged user |

Dates as `yyyy-MM-dd HH:mm:ss`. Every amount in TND rounded to the millime (HALF_UP). The store name and logo are not
in the DTO: the page takes them from `appConfig/companyInfo`, as the other tickets.

## Rules

**Sales.** The session's tickets, `PENDING` and `CANCELLED` left out (as `getSessionDetails`); `REFUNDED` counts.
`totalTTC` is the sum of `SalesHeader.totalAmount`, the same total as the session pages.

**VAT per rate.** The VAT is only on the lines (`SalesLine.vatPercent`, `lineTotalIncludingVat`), sent by the till.
The ticket-level discount (`SalesHeader.discountAmount`) is **not spread on the lines**, and the header's `subtotal`
and `taxAmount` are the amounts before it (`pos_db_prod`, 2026-10-13: 399 of 980 completed tickets); the loyalty points
are not on the lines either, and `totalAmount` is net of them. So for each ticket:

- `goodsAndStamp(lines)` (`ReturnHeaderService`, package-private, shared): goods TTC and fiscal stamp;
- factor = (`totalAmount` - stamp) / goods TTC; each goods line adds its TTC x factor to its rate;
- a ticket with an amount and no goods line (old data) adds its amount at 0 %.

Then each rate's TTC is rounded to the millime and the rounding remainder goes to the largest rate, so that the rates
add up to `totalTTC - taxStamp` exactly; HT = TTC x 100 / (100 + rate) to the millime, VAT = TTC - HT. Hence
`totalHT + totalVat + taxStamp = totalTTC` to the millime. The fiscal stamp (item `TAX_STAMP`) is its own line, never a
VAT 0 % line.

**Discounts.** Three lines:
- `lineDiscounts`: `SalesLine.discountAmount`, which is the discount **of the whole line, TTC** (the till's
  `lineAmountsInclVat`, the server's `applyDecimalLineAmounts`; `pos_db_prod`: 1 162 discounted lines out of 1 162).
  The free-item line the server adds for a FREE_QUANTITY promotion (`lineTotalIncludingVat` 0, 100 %) is counted at
  `unitPriceIncludingVat x quantity`: the value stored since 3.1.0, and the right TTC value of the lines stored before
  (they hold `unitPrice x freeQuantity`, HT; see "Closed points");
- `ticketDiscounts`: `SalesHeader.discountAmount`;
- `loyaltyDiscounts`: `SalesHeader.loyaltyDeductionAmount` (points are not a payment).

**Returns.** The returns processed in the session (`ReturnHeader.cashierSession`), whatever the session of the ticket
returned.

**Payments.** The tickets' payments (one query, `PaymentRepository.findByCashierSession`). A cash payment holds what the
customer handed over: the cash line is cash payments - the change of the tickets that had a cash payment (as
`calculateRealCash`). A ticket paid with two methods counts under both (`ticketsCount` does not add up). A return
voucher spent is the `RETURN_VOUCHER` method. The sum of the payment lines is `totalTTC`.

**Control.**
- Expected: the cash is the stored `realCash` of a `CLOSED` or `TERMINATED` session (recomputed by
  `recalculateRealCashForClosedSession` when an admin changes a payment method), else
  `CashierSessionService.getExpectedCash` (`calculateRealCash`: opening cash + cash payments - change - simple returns).
  Another method: its payments, without the credits of exchanges (3.12.0, "The credit of an exchange"). The cash line is
  always there (the opening cash).
- Counted (Z): the `POS_USER` rows per method, the rows without method (the float) as cash. A method without a row
  was not declared: counted and difference null ("—", as the session history's detail); a row of 0 stays 0. Since
  3.1.0 the till sends no row of 0 (an empty line is not sent), so a method declared 0 at the till reads as not
  declared; only an older till or closing leaves rows of 0. A
  session closed with a total only (no row) has its `posUserClosureCash` as the cash counted, the other methods null.
- The methods in the till's order (`displayOrder`, then code); the name of today's method.

**Verification** (`TERMINATED`): with `RESPONSIBLE` rows (`verifySession` saves the cash without a method), per method
against the same expected amounts; without, `responsibleClosureCash` against **every method's expected amount added up**:
the verification form sends the total of every method, and the session history page compares it with all the methods.

**Modified after closing.** `changePaymentMethod` is allowed on a `CLOSED` session not yet synchronised: `realCash`
moves, the cashier's count does not, so a Z printed again differs from the first one. The ticket then says so.

## Store ticket X / Z

The whole store for one day: the session tickets of the day's sessions added up. Back end only for now; nothing is
stored, and the selling and session code is untouched.

- `GET /cashier-session/store-report-ticket/x`: the store ticket X of today (the server's date).
- `GET /cashier-session/store-report-ticket/z?date=YYYY-MM-DD`: the store ticket Z of that date; 400 for a date that
  does not parse.
- 404 with the reason when no session matches. No role check, as the session ticket.
- 3.2.0, POS machines step 3: `?posMachineId=` on both, the same ticket over that POS machine's sessions (the machine in
  its header; 404 for an unknown machine or one without a session that day); with the drawer of the POS machine the
  store's ticket also carries `posMachines`, its sessions grouped per machine with their blocks
  (`pos-machines.md`, "The day per POS machine").
- Test log I-19 (2026-10-17, front only): the Journal's day page does not print the store Z while a session opened on
  or before that day is still open (the X of today lists the sessions open now); it names them ("Sessions still open:
  ..."). The Z itself is unchanged and still shown.

**The date rule.**
- **Z of a date D**: every session `CLOSED` or `TERMINATED` whose `closedAt` is on D (from D 00:00 included to D+1 00:00
  excluded), **whatever its opening**: a session opened the day before and closed after midnight is in the Z of its
  closing day. The open sessions are left out.
- **X**: today, every session **closed today** (`CLOSED` or `TERMINATED`, the Z's rule for today) and every session
  **open now** (`OPENED`, opened any day). After the last closing of the day, the X and the Z of today hold the same
  sessions; a session opened yesterday and closed today is in both. A session open since two days is in today's X with
  all its sales.

`store.service.StoreReportService` (`buildX()`, `buildZ(LocalDate)`), into `store.dto.StoreReportTicketDTO`:
`type`, `date`, `storeName` (`CompanyInformation.companyName`), `sessions[]` (`id`, `sessionNumber`, `cashierName`,
`openedAt`, `closedAt`, `status`, oldest opening first; the admin page opens a session's details with `id`), `sales`, `returns`, `netSales`, `payments[]`, `openingCash`,
`control[]`, `modifiedAfterClosingCount` (Z only, null on the X: how many of the sessions had a payment method
changed after their closing, the session ticket's flag), `printedAt`, `printedBy`. The blocks have the shapes of the
session ticket (`SessionReportTicketDTO`).

How it is computed: one session ticket per session (`SessionReportService.build`, the rules above, the stored realCash
of a closed session), then added up in BigDecimal from their millimes:
- VENTES: counts and amounts added up; the VAT lines of the same rate merged into one (HT, VAT and TTC each added up,
  so HT + VAT = TTC per rate and HT + VAT + stamp = TTC); the pending tickets on the X only (null on the Z).
- RETOURS, the net line and PAIEMENTS: added up, the methods merged by code in the till's order (`displayOrder`).
- CONTRÔLE: expected = the sessions' expected added up; counted = their counts added up, **null on the X**, and null for
  a method one session declared nothing for (a session closed with a total only has the cash alone); difference =
  counted - expected. `openingCash`, the "Fond de caisse" line: the sessions' opening cash added up, for information:
  the cash line's expected amount and count already hold it, as on the session ticket.
- Not carried over: the responsible's verification of each session.

Queries: `CashierSessionRepository.findByStatusInAndClosedAtGreaterThanEqualAndClosedAtLessThanOrderByOpenedAtAsc`
(Z) and `findByStatusInAndClosedAtGreaterThanEqualAndClosedAtLessThanOrStatusOrderByOpenedAtAsc` (X: "And" binds
before "Or", so (closed today) or (open)); then the session ticket's queries per session.

## Journal

Read-only reporting of the store's days (back end; no page yet). Nothing is stored, the selling code is untouched.
3.2.0: its own right, `read:day-journal` ("Voir le Journal"), never masked ("Amounts hidden and the Journal's right").

**The two date rules.**
- **Tickets and returns by their own date**, whatever their session: every ticket, finished (status neither
  `PENDING` nor `CANCELLED`, so `REFUNDED` counts) or cancelled, by its `salesDate`, as the sales reports
  (`SalesReportService`); a return by its `returnDate`. A ticket parked at 23:50 and finished at 00:10 is on the day
  it was parked (its `completedDate` is not read).
- **The store ticket Z by the sessions closed** (closedAt, "Store ticket X / Z"). So the journal of a day and the Z
  of that day differ when a session crosses midnight: the journal splits its tickets by their date, the Z takes the
  whole session on its closing day.

**`GET /cashier-session/store-days?month=YYYY-MM`** (`StoreDaysService`, `DayRowDTO`), newest first, one row per date
with at least one finished ticket, cancelled ticket, return, session closed or session opened and still open:
`date`, `sessionsClosed` (closed that date, the Z's rule), `sessionsOpen` (opened that date and still open),
`ticketsCount`, `returnsCount`, `cancelledCount`, `totalTTC` (finished tickets), `returnsAmount`, `net`, `inProgress`
(today's row only, while a session is open, whatever its opening day: a session opened yesterday and still open sells into today's journal; `CashierSessionRepository.countByStatus`). A month without anything: `[]`; 400 for a month that does not parse.
Light queries (dates and amounts only): `SalesHeaderRepository.findFinishedTimesAndTotals`,
`findSalesDatesByStatusBetween`, `ReturnHeaderRepository.findReturnTimesAndAmounts`, the Z's session query over the
month, `CashierSessionRepository.findByStatusAndOpenedAtGreaterThanEqualAndOpenedAtLessThan`.

**`GET /cashier-session/day-journal?date=YYYY-MM-DD`** (`DayJournalService`, `DayJournalDTO`): `date`, `storeName`,
`lines[]` in time order, `totals`. 404 when the date has no line, 400 for a date that does not parse.
- A line: `time`, `number`, `type` (`TICKET`, `RETURN`, `CANCELLED`), `sessionNumber`, `cashierName` (since 3.9.0 the user
  who made the document, `created_by_user`; its session's cashier only when it has none), `customerName` (null for the passenger customer `PASSENGER_CUSTOMER`, and for a return), `totalHT`,
  `totalVat`, `taxStamp`, `totalTTC`, `payments[]` (`methodName`, `amount`).
- A ticket: HT and VAT as on the session ticket (the ticket discount and the points spread over the rates,
  `SessionReportService.addTicketTtcByRate` and `vatLines`, shared), so HT + VAT + stamp = TTC; `taxStamp` was added
  to the columns asked so that the line adds up. Payments per method, the cash net of the change.
- A return: its amount given back, negative; HT in the proportion of its lines (their HT over their TTC), VAT = the
  rest. Its money out is a payment line, negative: a simple return under the cash method, a return voucher under the
  return voucher method.
- A cancelled ticket: amounts 0, no payment.
- `totals`: `ticketsCount`, `returnsCount`, `cancelledCount`, `totalHT`, `totalVat`, `taxStamp`, `totalTTC` (the
  finished tickets), `returnsAmount`, `net` (= totalTTC - returnsAmount), `payments[]` per method in the till's order:
  the lines' payments added up, returns included, so they add up to `net` (the cash: in, minus change, minus cash
  refunds; the voucher method: vouchers taken, minus vouchers given).
- Queries: `SalesHeaderRepository.findFinishedBetween`,
  `findByStatusAndSalesDateGreaterThanEqualAndSalesDateLessThanOrderBySalesDateAsc`,
  `ReturnHeaderRepository.findByReturnDateGreaterThanEqualAndReturnDateLessThanOrderByReturnDateAsc`, then one query
  each for the lines, payments and return lines (`findBySalesHeaderIn`, `findByReturnHeaderIn`, never with an empty
  list).

**Excel**: `GET /cashier-session/day-journal/excel?date=` (`journal-2026-10-13.xlsx`, 404 as the journal) and
`GET /cashier-session/store-days/excel?month=` (`jours-2026-10.xlsx`), `JournalExcel` (Apache POI, already in core):
one sheet, a header row (French, as the store's printed tickets), one row per line or day, a totals row, amounts
`#,##0.000`. The journal has two totals rows: "Total ventes TTC" (the finished tickets' HT, VAT, stamp, TTC) then
"Net" (the amount columns added up, returns included, so its TTC is the day's net), with the totals per method.

No role check, as the session ticket.

**Gains (3.1.2)**: the cost of the goods sold and the gross margin, read from the unit costs frozen on the lines
(`SalesLine.unitCost`, `ReturnLine.unitCost`); no table, column or setting. Only where the store keeps its own stock
and for a role with `read:admin-margins` (`CashierSessionAPI.withMargins`, on the four endpoints above): otherwise
nothing is computed and the fields are absent from the JSON (`@JsonInclude(NON_NULL)`) and from the Excel files.
- `JournalCosts`, one rule for both pages: a ticket's HT is the Journal's (what was paid: each costed line's TTC before VAT
  x (total paid - stamp) / goods TTC, so the ticket discount, the cart promotions and the loyalty points are in it); a
  return's is the Journal's too (the lines' HT x refund / lines' TTC), negative. Cost = sum of quantity x unit cost;
  margin = HT - cost; both over the costed lines only. The tax stamp is left out of everything; a service or a
  discount item (`ItemType.carriesNoCost`) counts at 0; any other line with a null cost is a line without cost (never
  0). A ticket, a return or a day without a costed line: the four fields null. A day (and the .xlsx month total, `StoreDaysService.monthGains`) with a costed line counts the lines without cost of ALL its tickets and returns, those without any costed line included; a ticket or a return keeps its own count. Margin % = margin / HT, one decimal,
  null with a line without cost or an HT of 0. Amounts to the millime, half up. A day's (and a month's) cost and margin
  are the sums of its tickets' and returns' cost and margin each rounded to the millime as shown, so the day equals the
  sum of its rows (before, the rounding of the unrounded sums could differ by a millime: 28.782 vs 28.781); the day
  list and the day journal share the rule (`JournalCosts.day`), so the list still equals the detail. Statistics' margin
  of a period runs the same rule over its days (`StoreDaysService.periodGains`, `docs/modules/reporting.md`).
- Fields `cost`, `margin`, `marginPercent`, `linesWithoutCost` on each ticket and return (`JournalLine`), on the day's
  `Totals` (tickets and returns) and on each `DayRowDTO`. The day journal computes them from the lines it reads (no
  query more); the day list reads the month's lines through one projection per kind
  (`SalesLineRepository.findCostLinesOfFinishedBetween`, `ReturnLineRepository.findCostLinesOfReturnsBetween`, no
  entity) and runs the same rule, so a day's row equals its journal's totals. Nothing existing changes.
- Excel: the journal adds Coût, Marge, Lignes sans coût (the day's on the Net row); the days add Coût, Marge, Marge %,
  Lignes sans coût and the month's total (its % only when no day has a line without cost: HT = margin + cost).
- Front (`StoreDays.vue`, `DayJournalCard.vue`, `printDayJournal.js`, rules in `libs/journal-margins.js`,
  `tools/journal-margins-check.mjs`): Coût / Marge / Marge % on the days, Coût / Marge per ticket and return and the
  day's on the Net row, on `$can('read', 'admin-margins')` and own stock; "—" for an absent value, never 0; the marker
  "n ligne(s) sans coût" when `linesWithoutCost` > 0; tooltips on Coût (the CMP frozen at the sale) and Marge ("Marge
  brute HT = ventes HT - coût des articles vendus (CMP)"). The print shows them on the same condition.
- Tests: `JournalMarginsTest` (a day with sales, a service, a ticket discount and a return; a line without cost: the
  marker, no %; a day before 3.1.2: all null; without margins: absent and the lines never read; the API's rule; the
  list equal to the journal), `JournalCostLinesQueryTest` (the two projections on H2).

## Printing (front)

3.5.0 (ticket templates): the tickets below print through the ticket templates (`modules/ticket-templates.md`, documents
`SESSION_REPORT`, `STORE_REPORT`, `CLOSING_DECLARED`, `CASH_MOVEMENT_SLIP`, `CLOSING_WITHDRAWAL_SLIP`), the same
content and order; the entry points are in `src/views/admin/session/printInternalTickets.js` (`printSessionTicket`,
`printStoreTicket`, `printClosingDeclared`, `printCashMovementSlip`, `printClosingWithdrawalSlip`), the old
`printSessionReport.js` is gone. Its rules, kept: `printSessionTicket(vm, sessionId)` opens the print
window first (a popup is allowed only then), calls the endpoint, writes the 80 mm ticket (`sessionReportHtml`, the
style of the cashier's closing ticket, store name and logo from `appConfig/companyInfo`, amounts with 3 decimals) and
prints. It never throws: a blocked popup or a failed request shows a toast and the window closes. It takes `$i18n`,
`$http`, `$toast` and the company info from the page before the request, so the ticket still prints when the page is
gone by then. Labels: `admin.sessionReport.*`, fr, en, ar (de and pt removed in 3.2.0).

- Order of the blocks: header (title from `type`), VENTES, RETOURS and the net line, PAIEMENTS, CONTRÔLE, the
  responsible's verification, "Modifié après clôture", "Imprimé le … par …".
- CONTRÔLE and the verification per method: two lines per method (the name, then the amounts in three columns of a
  third of the width each under a header line "Attendu / Compté / Écart"; "Attendu" only on a ticket X), 12 px; the
  name beside three amounts did not fit 80 mm.
- The admin page: a button in the session details (`SessionDetailsModal.vue`, for Sessions and Écarts de caisse), "Imprimer ticket X" for an open session,
  "Imprimer ticket Z" otherwise (`admin.sessionReport.printX` / `printZ`).

## Session details (3.13.0)

One display for the store and the headoffice: `components/admin/sessions/SessionDetails.vue`, in the frame of the ticket details
(`DetailsModal.vue`).

- Tabs on the left (Paiements, Caissiers, Mouvements, Billets et pièces, Tiroir), each only when it has content.
- On the right, the figures and the final difference, or the responsible's form for a session to close; the tab "Ventes et contrôle" then
  holds the figures.
- The responsible's columns and the final difference appear only after their closing. An open session has no colour of the lines "in the
  system but not counted": nothing is counted yet.
- Every amount goes through `SessionAmount.vue`, which hides it without "Voir montants session"; the tab "Billets et pièces" is then not
  shown, even if the back end sent the counts.
- Check: `tools/session-details-check.mjs` (front).

## The cashier's closing ticket (step 2)

`CASHIER_CLOSING_TICKET` (`general-setup.md`): `Z` (the default, also when the row is absent) or `DECLARED`.

- `ItemSelection.vue`, `closeSession`: once `POST /cashier-session/close` answers, with `Z` the till prints the ticket Z
  of the closed session (`printSessionTicket(this, data.session.id)`), with `DECLARED` the declared amounts as before
  (`printClosingDeclared(sessionCloseTicket)`; 3.5.0: the setting read again when the closing popup opens). The close endpoint still returns `sessionCloseTicket`; the till does
  not read it for a Z. The back end's closing code did not change.
- 3.9.0: the closing popup may have "Ouvrir le tiroir" (`drawer-opening.md`), as the clôture; both tickets list the cashiers of
  a shared session, the declared one without their amounts for who may not see the session's (`cashier-change.md`, step 5).
- The session is closed before anything prints: the print is best effort and is not awaited. A blocked popup or a
  printer failure leaves the session closed and the logout goes on.
- The print window is opened when the close answers, the moment the declared ticket opened its window; the ticket's
  request follows at once. Opening it before the close request would leave an empty window open during the cash
  difference warning and the badge scan, and a badge retry calls `closeSession` without a click anyway.
- The logout 1500 ms after the closing is unchanged: the ticket's request is sent with the token before it, the window
  is the browser's, and the print code needs nothing of the page once it started.

## The session's ticket count at the till (3.1.1)

`GET /cashier-session/current/ticket-count` answers `{"ticketCount": n}`: the tickets of the current user's open
session, the sales `COMPLETED` (and `REFUNDED` since), 0 without a session (`CashierSessionService.countSessionTickets`,
one COUNT on the index `ix_sales_header_session_status` of `db/3.1.1/update.sql`, which also serves the pending tickets
listed when the till opens). The till shows it in its right rail, catalogue hidden (`../frontend.md`).

**A count, never an amount.** The closing is a blind count: the cashier declares what the drawer holds, the server
compares it with the cash expected and the till only says there is a difference. A session total, its sales or its
returns in money shown at the till would let the cashier work the expected cash out; they stay on the session's tickets
X / Z and the reports.

## Scanned tickets (3.2.0, step 6)

A scanned-tickets method (meal tickets, gift cheques, `PaymentMethod.behaviour` `SCANNED_TICKETS`) is declared and
checked on its papers, never on its counted value: the **number of tickets** and their **face total** (what the cashier
reads on them). Its payments stay the net (the parts applied), in PAIEMENTS, the sales and the ERP as before.

- **Storage, no new column.** The closing row of such a method (`SessionCashCount`): `quantity` = the number of tickets,
  `denominationValue` = `lineTotal` = the face total (`CashierSessionService.countLineTotal`: denomination x quantity for
  every other row). The same at the responsible's verification: the form's line sends `count` beside `amount`
  (`verifySession`). `posUserClosureCash` (and the verification total) add every row's total, so they hold the face
  totals; the per-method comparisons use the face total as expected too, so a total compares like with like.
- **Expected.** `ScannedTicketsSummary.byMethodCode` over the session's `ScannedTicketPayment` rows
  (`ScannedTicketPaymentRepository.findByCashierSession`, sales `PENDING` and `CANCELLED` left out): per method the
  number, the face total, the deduction (face - counted), the excess kept (counted - applied), the net (applied); per
  issuer the number and the face total. face = deduction + excess + net.
- **The till's closing window** (`ItemSelection.vue`): one row per active scanned-tickets method, two fields: the number
  of tickets and the face total. Sent as one row (amount = face total, quantity = tickets). The cash check
  (`ENABLE_CASH_DISCREPANCY_CHECK`) compares the cash only, as for every other method: a difference on tickets never
  stops the closing; it shows on the session's pages and tickets. `CASHIER_CLOSING_TICKET`: `Z` prints the ticket Z
  below; `DECLARED` prints the declared face total with "(n tickets)" (`SessionCloseTicketDTO.PaymentMethodAmount.ticketsCount`).
- **The session's details** (`getSessionDetails`, history and verification pages): a scanned row has `scanned`,
  `systemAmount` = the face total, `netAmount` = its payments, `systemCount`, `posClosureCount` / `respClosureCount`
  (null when the amount was not declared), `deltaCountPOS` / `deltaCountResp`.
- **Tickets X / Z** (session and store, the Journal's day page, the print): CONTRÔLE: the method's line is on the face
  total (expected, counted, difference) with `scanned`, `expectedCount`, `countedCount`, `countDifference` (the second
  line of the method on the print, "n ticket(s)"). A new block per method with tickets, `scannedTickets[]`: `ticketsCount`,
  `faceTotal`, `deduction`, `excess`, `net`, `issuers[]` (`issuerName`, `ticketsCount`, `faceTotal`); printed after
  PAIEMENTS. The store X / Z add the sessions' blocks per method, the issuers merged by name, and the counts of
  CONTRÔLE (counted null when a session did not declare the method).
- **Sessions closed before step 6**: the method has no row: counted and its number null ("—"), the expected shown.
- **Signs** (polish): the block prints the deduction and the excess kept negative: face - deduction - excess = net.
- **The closing window's rows** (polish): the active methods and every method of the session's sales, a switched-off
  one included (`GET /cashier-session/current/payment-methods`, `CashierSessionService.sessionPaymentMethods`: methods
  only, never an amount, so the count stays blind).
- **Head office** (3.2.0, last step): the session copy carries one optional field, `scannedTickets`
  (`SessionScannedCopyDTO`, built by `SalesCopyMapper.session` from `ScannedTicketsSummary`, sales PENDING and
  CANCELLED left out as in the details): per scanned-tickets method, `paymentMethodCode`, `ticketCount`, `faceTotal`,
  `netTotal`; a method declared at the closing without a scanned ticket comes with zeros. The head office keeps them in
  `ho_session_scanned` (`HoSessionScanned`, replaced with the session, as its count lines) and applies the store's rule
  (`ConsolidatedSalesService`): a scanned-tickets row (a method of the same code with behaviour `SCANNED_TICKETS`, or a
  code sent by the store) has the face total as `systemAmount`, `netAmount` and `systemCount` beside, `deltaPOS` /
  `deltaResp` face against face and `deltaCountPOS` / `deltaCountResp` tickets against tickets; the totals row's
  differences are shown. The list's "Diff." adds face - net to the system side (`scannedFaceGap`, as on the store).
  **A copy without the field** (a store before 3.2.0, or a session sent before): the row shows the declared face total
  and number of tickets and no difference ("—"; the totals row's too), and the list shows no difference ("—") for a
  session that declared a scanned-tickets method: never a figure computed on the payments' net. Such a session is not
  sent again for it: the store sends a session again only when it changes (a CLOSED session verified later arrives
  with the values); no production session has scanned tickets before 3.2.0. The list reads the count lines and the
  values of its page in batches (`@BatchSize` on `HoSession`).
- **The sessions list** (final pass): its "Diff." and "Diff. Resp" (`SessionDashboardDTO.cashDifference`,
  `responsibleDifference`: the closure total - (opening cash + sales - cash returns)) add to the system side the
  session's scanned tickets' face - net (`CashierSessionService.scannedFaceGap`), as the details compare a scanned
  method face against face: a right count reads 0 (before, deduction + excess, e.g. +3.80). The sessions report has no
  difference. The head office's sessions list: the rule above (Head office).
- **The sessions dashboard removed** (3.2.0, last step): `SessionDashboard.vue` (in no menu, its own older verification
  form) and its `GET /cashier-session/dashboard` (`getSessionDashboard`, every session of the store read) are gone; its
  addresses `/admin/sessions` and `/responsible/sessions` open the Sessions page (`SessionHistory.vue`), where the
  Responsable verifies (menu Caisse > Sessions, `read:admin-sessions-history`; the form for a CLOSED session not yet
  verified). The search's "Sessions" opens it too (its duplicate "Historique Sessions" removed). Its permissions
  `read:admin-sessions`, `read:responsible-sessions`, `write:responsible-sessions` are removed too: no longer seeded
  (`ZZDataInitializer`) nor listed on the Roles page (`AppRoleAPI`, `RoleManagement.vue`), and deleted from the existing
  roles by `db/3.2.0/update.sql` step 12 (a start never adds them back).

## Scanned tickets taken (3.2.0, step 7)

Admin page "Tickets resto / cadeau encaissés" (menu Caisse, after Sessions and Journal; not the sale tickets of the
tickets history), read-only, over `scanned_ticket_payment` and its copies taken at the sale. Store only.

- **Access**: `read:admin-scanned-tickets` (Roles page, group "Caisse" since the 3.2.0 names cleanup); in ADMIN's set of a new database and given to ADMIN at
  every start of a store (a database of before gets it once); RESPONSIBLE has it on a new database, else ticked on the
  Roles page. The API checks it itself (403); the route and the menu carry it.
- **API** (`ScannedTicketsHistoryAPI`, `ScannedTicketsHistoryService`): `GET /scanned-tickets?dateFrom&dateTo&issuer&
  paymentMethodId&cashierId&barcode&page&size` → `{content, totalElements, totalPages, number, size, totals}`;
  `GET /scanned-tickets/export` (same filters, no page) → `{rows, total, truncated, limit, totals}`, the newest 20,000
  at most (the tickets history's limit); `GET /scanned-tickets/issuers` → the issuers met.
- **Rules**: one row per ticket, newest first by the payment's time (when the ticket was taken). The period is on that
  time (the tickets history's format: `2026-11-13T00:00`, or a day). The issuer is the copy's name, the cashier the user
  who took the payment. A barcode search matches the whole barcode or its last digits (`LIKE '%digits'`, no wildcard
  typed) and leaves the period out. The totals are those of the whole filtered result: tickets, face total, deduction
  (face - counted), counted, applied (what entered the sales), excess kept. One projection query for the rows (no entity
  per row), one for the count and the sums. Every sale status counts (the ticket was taken).
- **Page** (`views/admin/session/ScannedTicketsHistory.vue`): the AdminListPage banner and filters (barcode, dates, issuer,
  method, cashier), the totals above the table, the table (date and time, sale number linking to the sale's details in
  the tickets history `?ticketId=`, session, cashier, method, issuer and code, the barcode in groups of 4 with a copy
  button, printed year, face value, deduction and its %, counted, applied, excess). Excel: the whole filtered result,
  `libs/scanned-tickets-export.js` (`tools/excel-exports-check.mjs`), the barcode kept as text.
- **Later** (the remise step): a status per ticket (in the store, sent, repaid) is a column of `scanned_ticket_payment`
  or a row of a remise table pointing to it; the projection, the filters and the page take one column more.
- **Tests**: `ScannedTicketsHistoryServiceTest` (H2: every ticket and its fields, the period, issuer, method and cashier,
  the barcode whole and by its end, paging, the export and its limit, the issuers, the dates, the 403).

## The session's POS machine (3.2.0, POS machines step 2)

`docs/modules/pos-machines.md`, "The session's POS machine". A session keeps the POS machine registered at the address of
its opening request (none from a PC that is not registered, none for the sessions of before), in the store table
`cashier_session_pos_machine` (not a column of `cashier_session`: the head office and its copies are unchanged). Its
tickets and returns get it through the session. The ticket X / Z of a session prints it in its header (the Z of the
closing too); the sessions list, the session details, the sales history, the returns list and the Journal's day show it
("—" without one), on a store that has registered a POS machine.

Part B, General setup "Le tiroir-caisse appartient" (`CASH_DRAWER_OWNER`): **au caissier** (the default) changes nothing.
**Au poste de caisse**: a session opens only on a registered, active POS machine, one open session per machine, and
selling, putting on hold and returns only from the session's machine (409 `OTHER_POS_MACHINE`, one check in front of the
sales and returns endpoints: the sale, return and closing code is unchanged). **Closing is never restricted**: the
cashier closes their own session from any PC (`POST /cashier-session/close`), a responsible or an admin verifies
(`/verify`) from any PC. The choice does not change while a session is open. Details and the
endpoint table: `pos-machines.md`, "The drawer belongs to".

Step 3, the day per POS machine, only with the drawer of the POS machine: the Journal's day groups "Sessions de la
journée" per POS machine with a subtotal each ("—" without one), the store's cards staying the total; its print buttons
print the store's ticket X / Z or one machine's (`?posMachineId=`); the journal's A4 print adds the block "Par poste de
caisse" and its Excel a sheet "Postes de caisse", with the page's subtotals (the store ticket's sessions, by their
closing; the journal's lines are unchanged). With the drawer of the cashier, nothing changes. `pos-machines.md`, "The
day per POS machine".

**The closing body (fixed in step 3).** `POST /cashier-session/close` reads every body the same way: the counted lines
(`cashCountLines`, optional), `actualCash` (optional), `notes`, `tillGrant`, `discrepancyConfirmed`, then
`closeSessionWithCashCount`. Until then a body without `cashCountLines` (the old `{actualCash, notes}`, or the till's
`{notes}` when its closing window has no row because its payment methods did not load) went through a closing method
that called the transactional one from inside the service, outside its transaction: the closing's row lock (1.8.0)
answered 500 "no transaction is in progress". That method is removed. `CloseSessionBodyTest`.

**Nothing counted (3.6.0).** A closing with no counted row and no `actualCash` is cash counted 0: the cash difference
check runs as for any count (same right `CLOSE_SESSION_WITH_DISCREPANCY`, same popup, same log). Before, such a body
skipped the check (`countedCash` null), so a client sending nothing closed any session without a difference. The till
sends the cash row at 0 when every amount is 0 (after its confirmation). `CashMovementTest.nothingCounted`.

## Cash movements (3.2.0, POS machines step 5)

Cash taken out of the drawer or put into it during a session, so that the closing shows no false difference. Store only
(`store.cashmovement`); nothing at the head office but the session copy's totals (below), nothing to the ERP.

**Three fixed types** (`CashMovementType`): `PRELEVEMENT` (out: the safe, the bank, the owner), `DEPENSE` (out: a small
expense; the note is required), `APPORT` (in: change added). Amount above 0, rounded to the millime (0.0004 refused);
note optional (at most 255 characters) except for a dépense. No managed list of reasons, no limit amount, and **no check
of the amount against the cash expected**: the till never knows that amount (the count stays blind), and a prélèvement
larger than the drawer simply shows as a difference at the closing.

**The table** `cash_movement` (`CashMovement`): `movement_number` (the session's number and the rank in it,
`SESSION261114001-M01`, unique; the session row is locked while a movement is recorded, as at the closing, so two
movements never take the same rank and a movement never slips past the expected cash computed at the closing),
`cashier_session_id`, `type`, `amount`, `note`, `done_by_id` (the logged user), `authorised_by_id` (the user himself when
his role holds the right, else the badge's owner), `granted_by` (`ROLE`, `BADGE`), `moved_at`. The POS machine is the
session's (`cashier_session_pos_machine`), not stored again. Never edited, never deleted (no endpoint does it; the API is
not a `_BaseController`): a mistake is corrected by the opposite movement. `db/3.2.0/update.sql` step 16; Hibernate makes
it at a start too.

**`POST /cash-movement`** (`CashMovementAPI`, `CashMovementService.record`): `{type, amount, note, sessionId, tillGrant}`.
- Only on the logged user's own OPENED session: without one 400 `CASH_MOVEMENT_NO_OPEN_SESSION`; a `sessionId` that is
  not it 400 `CASH_MOVEMENT_NOT_YOUR_SESSION` (another user's session, a session closed meanwhile).
- The right `till:cash-movement` (`BadgePermission.CASH_MOVEMENT`, the sixth till action, `badge-permissions.md`): the
  role holds it → passes, logged (ROLE); else the grant of a badge scan for this session → passes, used once, logged
  (BADGE); else 403 `TILL_RIGHT_REQUIRED` (the till then asks a badge and sends again).
- With the drawer of the POS machine: refused from another PC than the session's POS machine, as a sale
  (`PosMachineSellingGuard`, 409 `OTHER_POS_MACHINE`; `pos-machines.md`).
- The other refusals (400, code and values): `CASH_MOVEMENT_TYPE_INVALID`, `_AMOUNT_INVALID`, `_NOTE_REQUIRED`,
  `_NOTE_TOO_LONG` (max).
- The answer is the slip (`CashMovementDTO`): number, time, type, direction (IN / OUT), amount, note, session, cashier,
  POS machine, authorised by. No balance and no session total.

**The prélèvement's rules** (3.9.1, `WithdrawalRules`, General setup "Caisse et clôture", a store only, read at each use):
- `WITHDRAWAL_NOTE_REQUIRED`, "Motif obligatoire pour un prélèvement" (`false`): on, a PRELEVEMENT without a note is refused, 400
  `CASH_MOVEMENT_WITHDRAWAL_NOTE_REQUIRED`.
- `WITHDRAWAL_AUTHORISATION_NUMBER`, "N° d'autorisation pour un prélèvement" (`NOT_ASKED`, the default, `OPTIONAL`, `MANDATORY`;
  another value 400 `WITHDRAWAL_AUTHORISATION_NUMBER_INVALID`): the body's `authorisationNumber`, free text, trimmed, 50
  characters at most (`cash_movement.authorisation_number`). Mandatory and blank: 400 `CASH_MOVEMENT_AUTHORISATION_REQUIRED`;
  too long: 400 `CASH_MOVEMENT_AUTHORISATION_TOO_LONG` (max). Sent while it is not asked: ignored, not stored. A trace only:
  checked against nothing, not unique.
- The PRELEVEMENT only: a dépense keeps its required note, an apport stays free, and a number sent with them is ignored. The
  withdrawal of the clôture ("Retrait du tiroir", `cashier_session_closing_withdrawal`) is **not concerned**: no note, no number.
- The right or the badge is asked as before. `GET /config` sends `withdrawalNoteRequired` and
  `withdrawalAuthorisationNumber` (null on a head office). The till shows the field when it is asked; refused for a missing
  note or number (a till that read its settings before the change), it reads them again and keeps what was typed.
- The number shows on the slip, the event's text, the session's details and the Journal's day (screen, A4, Excel), in these
  lists as a column only when a movement listed has one. Not on the tickets X / Z nor at the head office (totals only), nor in
  the ERP.

**The cash counted by notes and coins** (3.11.0): the closing and the clôture take the detail of their cash beside its amount;
nothing here reads it. `cash-count.md`.

**The expected cash** (`CashierSessionService.calculateRealCash`): opening cash + cash payments - change - simple
returns **+ the apports - the prélèvements - the dépenses**. So the closing's cash check, the stored `realCash`, the
session details' cash row, the CONTRÔLE cash line of the tickets X / Z (session, store, one POS machine) and the head
office's details (the store's `realCash`) hold them. The one place that computed a cash difference another way, the
sessions list's "Diff." and "Diff. Resp" (`SessionDashboardDTO.fromEntity`: closure total - (opening + sales - cash
returns + the scanned tickets' face - net)), adds the movements' in - out to its system side; the head office's sessions
list (`ConsolidatedSalesService`) adds the copy's in - out the same way. The sessions report has no difference. The
ERP's session export sends the payments by method only (no expected cash, no count): nothing to change there.

**Where they show** (no new page, no new ticket):
- Session ticket X / Z (and the Z of the cashier's closing): the block MOUVEMENTS DE CAISSE after PAIEMENTS (apports,
  prélèvements, dépenses: number and total each, the outs negative), absent without any
  (`SessionReportTicketDTO.cashMovements`, `NON_NULL`). `CASHIER_CLOSING_TICKET` = `DECLARED`: unchanged.
- Store ticket X / Z, the store or one POS machine, and each POS machine's group: the sessions' blocks added up
  (`StoreReportService.cashMovements`). The Journal's day shows them in the Contrôle card and in each machine's
  subtotal; the A4 print's "Par poste de caisse" and the Excel's "Postes de caisse" (columns Apports, Prélèvements,
  Dépenses) too: by the sessions' closing, as the groups.
- The Journal's day (`DayJournalDTO.cashMovements`, `cashMovementTotals`): the movements **by their own time** (time, POS
  machine, session, cashier, type, amount, note, authorised by) and their totals, below the journal's lines; never lines
  of the journal (its payments still add up to its net). A day with only a movement has a journal (no line). The A4 print
  adds the block "Mouvements de caisse"; the Excel a sheet "Mouvements de caisse" (an out negative, a total per type and
  the net).
- The session's details (Sessions page): its movements (`cashMovements` of `GET /cashier-session/{id}/details`).
- Head office: the session copy carries `cashMovements: {inTotal, outTotal}` (`SessionCashMovementsCopyDTO`, zeros
  without any); the head office keeps them on `ho_session` (`cash_movements_in`, `cash_movements_out`). A copy without
  the field (a store before 3.2.0) counts no movement, as before. No list of movements at the head office.

**The till** (`views/pos/CashMovementModal.vue`): the button "Mouvement de caisse" of the POS screen (greyed on another PC
than the session's POS machine) opens a wide popup with sections: Sortie / Entrée, the type (Prélèvement or Dépense;
Apport), the amount, the note (required for a dépense); Save asks the right (`requireTillAction('CASH_MOVEMENT')`), sends
the request (a 403 asks a badge again, `withTillRights`), then prints the 80 mm slip (`printCashMovementSlip`: store,
title, type, number, date and time, POS machine, session, cashier, authorised by, amount, note, a signature line).

**Tests**: `CashMovementTest` (the expected cash with each type; the slip, its number, the role's pass logged; refused
without the right, passed with a badge grant, the grant used once, a grant of another action refused; refused on a
closed session and with another user's session; the request's checks; the closing's cash check; the session ticket's
block and its CONTRÔLE; the store ticket, its groups and one POS machine; the Journal's day and its sheet; the sessions
list's difference), `DayJournalServiceTest.dayWithOnlyACashMovement`, `PosMachineSellingGuardTest` (the other POS machine
refused), `SalesCopyMapperTest.sessionCashMovements`, `ConsolidatedSalesServiceTest.cashMovements` (the head office copy
with and without the field), `ZZDataInitializerRolesTest.cashMovementRight`.

## The drawer from one session to the next (3.2.0, the opening amount)

What the responsible takes out of the drawer at the verification, and what he leaves in it as the float of the next
session on the same drawer. Store only (`store.cashmovement`: `DrawerHandoverService`); nothing at the head office, to
the ERP, no new right (the verification's). The cashier's closing window and its blind count do not change.

**3.12.0, a code that no longer exists.** The final closing sends its lines by the payment methods' **codes**, read when the window
opened. A line with an amount whose code is neither the cash's nor a payment method's (renamed or deleted meanwhile: by the admin, or
by the head office's list on a store that follows it) refuses the whole closing: 400
`{error, reason, code: "FINAL_CLOSING_METHOD_UNKNOWN", params: {code}}`, nothing saved; the window says to close it and open it again.
Before, such a line was saved without a method, so as cash.

**At the verification of a CLOSED session** (`POST /cashier-session/verify`), after the responsible's count, a
**required** answer `drawerWithdrawal: {choice, amount}` ("Retrait du tiroir", none chosen by default):
- `ALL` "Tout retirer": taken = the cash he counted, left = 0;
- `NONE` "Rien retirer": taken = 0, left = the cash he counted;
- `AMOUNT` "Retirer un montant": above 0 and not above the cash he counted (to the millime).

The cash counted is the drawer's: his lines of the cash method (a verification with a total only, no line, counts that
total). Checked before anything changes: 400 `CLOSING_WITHDRAWAL_REQUIRED`, `_CHOICE_INVALID`, `_AMOUNT_INVALID` (max);
the session stays CLOSED. Kept in `cashier_session_closing_withdrawal` (`ClosingWithdrawal`, beside the session as
`cashier_session_pos_machine`): choice, cash counted, taken, left, who, when, and the slip's number (`<session>-PC`)
when something was taken. **Outside the session's expected cash**: the closing and the verification differences do not
move. A verification cannot be redone (TERMINATED is refused, as before): the first answer stays.

**The slip "Prélèvement de clôture"** (80 mm, `printClosingWithdrawalSlip`): number, date, session, POS machine,
responsible, amount taken, amount left in the drawer, a signature line. Printed after the verification when something
was taken ("Rien retirer": none); reprinted from the session's details.

**At the next opening on the same drawer**: the drawer is the POS machine when it belongs to the POS machine
(`CASH_DRAWER_OWNER`), else the cashier. Only the **most recent closed session** of that drawer counts (by its closing;
never an older one): verified with an answer that left something → its amount left is proposed. Not verified, nothing
left, or verified before this step (no answer): nothing is proposed, the opening is free as before.
- 3.9.0, only with "passation de caisse" on (`cashier-change.md`): nothing left, the fixed opening amount is proposed; the
  responsible opens the session of a POS machine from "Caisse en direct"; the écart is the opener's.
- `GET /cashier-session/opening-proposal` (the logged user, the PC's address): the float, its session and the time of
  its verification, or `{}`. The opening page prefills the amount with it and says where it comes from.
- `openSession` computes it again and keeps, in `cashier_session_opening_float` (`OpeningFloat`), the float proposed,
  its source session and the **écart d'ouverture** (opening cash typed - proposed). Nothing is refused; no row (no écart)
  when nothing was proposed.
- A next session opened before the verification of the previous one: nothing proposed (the previous one was not
  verified), no écart; once verified, that session's float is never proposed later (it is no longer the most recent).

**Where it shows**: the session's details (the block "Retrait du tiroir" with the reprint, and "Fond d'ouverture" with
the écart); the session ticket X / Z ("Remis à la clôture", "Laissé dans le tiroir", "Écart d'ouverture", each only
when it exists: `closingWithdrawal`, `openingFloat`); the store ticket X / Z, the store, one POS machine and each group
(`drawerHandover`: "Remis à la clôture" a sum; "Laissé dans le tiroir" what is in the drawers at the end, each drawer's last answer, the POS machine or the cashier by `CASH_DRAWER_OWNER`; the écarts a sum; the lines under their own heading TIROIR); the Journal's day: the closing withdrawals that took something are lines of their own
type `PRELEVEMENT_CLOTURE` in "Mouvements de caisse" (by their time, never in the drawer's in / out totals), and the
sessions opened that day with a float and an écart other than 0 (`openingFloats`, `openingGapTotal`), in the A4 print and the
Excel sheet "Mouvements de caisse" too; the sessions list: the écart d'ouverture under the opening cash
(`SessionDashboardDTO.openingGap`, an écart of 0 not shown). The session's details (`session` of `/{id}/details`) give the
list's differences and écart. The verification's count always has the cash line, the cash method found by its type. A session verified before this step shows nothing of it.

`db/3.2.0/update.sql` step 17 (the two tables and the index on `done_at`); Hibernate makes the tables at a start too.

**The previous session not verified (3.2.0, the differences, step A).** "The previous session" of a drawer is the one of
the opening proposal: the most recent closed session of the drawer (`DrawerHandoverService.previousOfDrawer`), never an
older one. When it is CLOSED and not yet verified:
- General setup `VERIFY_PREVIOUS_SESSION_BEFORE_OPENING` (store only, off by default, tab "Caisse et clôture" after
  `CASH_DRAWER_OWNER`, `general-setup.md`) **on**: `openSession` is refused, 409 `PREVIOUS_SESSION_NOT_VERIFIED`
  (session, posMachine: "—" when none is known). The check runs after the POS machine's rules (the cashier's own open
  session, rule 1, the machine's users, rule 2), since the drawer is known only once the machine is; it opens once the
  previous session is verified. **Off**: the opening goes on, as before.
- Either way, the session opened keeps the fact in `cashier_session_opening_unverified` (`OpeningUnverified`: the
  session, the unverified previous session): stored rather than computed later, because the drawer of a past session
  depends on `CASH_DRAWER_OWNER` as it was then; a later page lists these sessions over a period from it.
- `GET /cashier-session/opening-proposal` answers `unverifiedPrevious` (`previousSessionId`, `previousSessionNumber`,
  `previousClosedAt`, `previousPosMachineName`) and `verifyPreviousRequired` (the setting), with no float proposed. The
  opening page says it in orange (setting off) or in red with Open off (setting on).
- The session's details: `openingUnverified` (the same fields), shown in the block "Fond d'ouverture". Nothing on the
  tickets X / Z.
- `db/3.2.0/update.sql` step 18 creates the table (Hibernate at a start too); the start creates the setting, off.

The tickets X / Z print no "Écart d'ouverture" of 0 (the proposal followed), as the Sessions list and the Journal.

**Tests**: `DrawerHandoverTest` (the three choices on the drawer's cash, the amount's limits, the answer required and
nothing changed without it, never redone; the proposal by the drawer of the cashier and of the POS machine, the most
recent session only, the écart; a session verified before this step; the next session already open; the Journal's
lines).

## Cash differences (3.2.0, the differences, step B)

One page for every money difference of the drawers, the ones that may hide a theft (until then spread over the Sessions
list, the Journal's day and the tickets X / Z). Store only (`store.cashdifference`; the head office has neither the
endpoint nor the page). Read only: nothing stored, no rule of its own, no change to selling, the fermeture, the clôture
or the opening.

**The numbers are the Sessions list's.** `SessionFiguresService` (store) gives the Sessions list's line
(`SessionDashboardDTO`, its differences by `SessionDashboardDTO.fromEntity`) for many sessions at once: the sales
(PENDING and CANCELLED left out), the returns, the scanned tickets (face - net) and the cash movements (in - out) of a
group of sessions in one query each (`SessionFiguresRepository`, by chunks of 1,000 ids, under SQL Server's 2,100
parameters), and the credits of the exchanges (3.12.0, taken off), then the details' sums; the POS machine and the écart d'ouverture in one query each too. `GET
/cashier-session/history` uses it since this step (before: 5 to 6 queries per session of the page, and the expected
cash computed for nothing); the details (`/{id}/details`) keep their own reading of the session, kept equal by
`ScannedTicketsClosingTest` / `CashMovementTest` (`loaderEqualsDetails`). `scannedFaceGap` is `SessionFiguresService.faceGap`.

**`GET /cash-differences`** (`CashDifferencesAPI`), parameters `from`, `to` (YYYY-MM-DD, both days included, by the
session's opening as the Sessions list; blank: the current month's first and last day), `posMachineId`, `cashierId`,
`page` (0), `size` (10). 400 for a date that does not parse or `to` before `from`. Answer `CashDifferencesDTO`:
- `periodSessions` (the sessions of the period and filters), `listedSessions`;
- `content`, newest first (opening, then id), paged as the Sessions list (`totalElements`, `totalPages`, `number`,
  `size`): one `Line` per session with at least one of the five reasons: `closingDifference` (the cashier's at the
  fermeture, `cashDifference`), `finalClosingDifference` (the responsible's at the clôture, `responsibleDifference`),
  `openingGap` (the écart d'ouverture), `openedWithoutFinalClosing` (the row of `cashier_session_opening_unverified`:
  the previous session's id, number, closing time, POS machine), `pendingFinalClosing` (CLOSED when the page is read).
  A value below half a millime is no difference (the values are rounded to the millime). Also `sessionId`,
  `sessionNumber`, `openedAt`, `closedAt`, `cashierId`, `cashierName`, `posMachineName`, `status`;
- `cashiers`: one `CashierRow` per cashier of the listed sessions (by name) and `total`: `sessions` (listed),
  `closingTotal` / `closingShortage`, `finalClosingTotal` / `finalClosingShortage`, `openingGapTotal` /
  `openingGapShortage`, `openedWithoutFinalClosing`, `pendingFinalClosing`. Each total keeps its sign (-20 and +5 =
  -15) and each shortage is the sum of the minus values alone (-20): a plus never hides a minus. Sums in BigDecimal, to
  the millime; over the whole period and filters, whatever the page.

**The switch "Afficher les sessions en attente de clôture"** (`showPending`, of both endpoints, default false; front
off by default, kept with the other filters). Off: a session whose only reason is to wait for its clôture is not
listed (a customer that never does the clôture saw every session: 14 of 18 lines in November, all 23 in October on
pos_franchise_customer); a waiting session with another reason stays, with its remark. A hidden fermeture difference
(below) is no reason then: listing only the waiting sessions whose hidden difference is not 0 would tell the
responsible which drawers are off before his blind count. `listedSessions`, the paging and each row's `sessions` follow
the switch; `pendingFinalClosing`, `openedWithoutFinalClosing` and every sum do not (a session only waiting has no
difference and no écart: it adds 0). The answer says `showPending`; the Excel's lines follow it and its Résumé says how
many wait when they are not listed. On the page the card "En attente de clôture" turns the switch on.

**The block "À surveiller" (step C)**: `watch` (one `WatchRow` per cashier, by name) and `watchTotal`, in the same
answer and the Excel's third sheet. Every session of the period and filters (the set of `periodSessions`, the switch
`showPending` has no effect). Since 3.9.0 each document counts for its own user, the session's cashier without one
(`cashier-change.md`, "À surveiller"); before, all for the session's cashier. "Par caissier" since this step lists every
cashier of the period (zeros when nothing). Numbers only, no threshold. Each from a definition
that already exists (`CashWatch`), grouped queries for the whole set (`CashWatchRepository`, by chunks of ids; the
figures of `SessionFiguresService` read once for the lines and the block):
- `tickets`: the Sessions list's (neither PENDING nor CANCELLED), the Journal's TICKET;
- `cancelledCount` / `cancelledAmount`: status CANCELLED (the Journal's CANCELLED, the X / Z's count), the total stored on
  the ticket (the Journal prints a cancelled ticket at 0);
- `returnsCount` / `returnsAmount`: every return and its `totalReturnAmount`, the Journal's RETURN and `returnsAmount`;
- `discountTickets` / `discountAmount`: the X / Z's REMISES, `SessionReportService.ticketXzLineDiscount` of each line (the
  fiscal stamp line left out, a free-item line at its price) plus the ticket discount, loyalty apart as there; and
  `manualDiscountTickets` / `manualDiscountAmount`, the part whose `discount_source` (line or ticket) is MANUAL (the
  others are promotions and price lists, not the cashier's);
- `expenseCount` / `expenseAmount` (DEPENSE) and `withdrawalCount` / `withdrawalAmount` (PRELEVEMENT): `CashMovementTotals`,
  the X / Z's and the Journal's movements;
- `refusedAuthorisations`: `badge_scan_log` rows with success false (a badge scan refused: no badge, revoked, expired,
  owner inactive, no right), by the session the scanning user had open (a scan without open session is not counted; a
  role without the right is never logged, the till asks for a badge).
Without "Voir montants session" the amounts that enter the expected cash (returns, dépenses, prélèvements) of an OPENED
or CLOSED session are neither sent nor summed, their counts are (`hiddenSessions`, `watchHiddenSessions`): the step B
rule. The Journal shows these amounts under its own right (`read:day-journal`), never masked. The
Journal reads each document by its own date and the block by its session's opening: the same day agrees when no
session crosses midnight (`CashWatchJournalTest`). 3.4.0, event log step 7: with the event log on and its right, each
number other than 0 opens the Journal des événements on its sessions (`WatchRow.sessionIds`) and the actions it counts
(`docs/modules/event-log.md`, "Step 7", where they can differ); the cash Journal takes only `?month=` / `?date=`. Indexes (3.2.0, `db/3.2.0/update.sql` step 19, declared on the entities too):
`ix_sales_line_sales_header`, `ix_payment_sales_header`, `ix_return_line_return_header`, `ix_return_header_session`,
`ix_session_cash_count_session`, the foreign keys these readers (the Journal, the X / Z, this page) join on.

**Rights.** No new key: the right of the Sessions page, `read:admin-sessions-history`, opens it (the
menu, the route, and the endpoint itself: 403 without it). "Voir montants session" (`read:view-session-amounts`,
the shared rule `SessionAmounts`): without it the Sessions list sends no amount of a session not yet clôturée (the
responsible counts blind); here the server does not send the fermeture's difference of an OPENED or CLOSED session (`closingDifferenceHidden`, the
screen's "******"), does not sum it (`amountsHidden`, `hiddenClosingDifferences` says how many), and lists the session
anyway (a CLOSED one is "En attente de clôture"). The clôture's difference is never masked (it exists only once the
session is TERMINATED). 3.2.0: the écart d'ouverture of an OPENED or CLOSED session is hidden the same way
(`openingGapHidden`, "******", not summed, `hiddenOpeningGaps` and its note) and, as the hidden fermeture difference, is no
reason: an OPENED session with only that écart is not listed, a CLOSED one only as "En attente de clôture" (switch on).

**`GET /cash-differences/excel`**, the same filters: `CashDifferencesExcel`, French as the Journal's file, the sheet
"Écarts de caisse" (every listed line, not the page; an empty cell for none or 0, "******" for a hidden one, the
remarks "En attente de clôture", "Ouverte sans clôture de la précédente (…)") and the sheet "Résumé" (listed out of the
period's sessions, the hidden ones, the per-cashier rows and the total; a sum of 0 written).

**The page** (front `views/admin/session/CashDifferences.vue`, `../admin-pages.md`): Caisse menu after Journal; a line
opens the Sessions page's details popup (the same component). Tests: `CashDifferencesTest` (each reason alone, several,
none, the filters and the order, one query per kind for 20 sessions, the summary equal to the lines over every page, the
numbers of the list's line, the hidden fermeture difference, the endpoint's period).

## Amounts hidden and the Journal's right (3.2.0)

**One rule, `store.service.SessionAmounts`.** Without "Voir montants session" (`read:view-session-amounts`), a session
OPENED or CLOSED is sent without the amounts that enter or reveal its expected cash; its counts stay, a TERMINATED
session is sent whole, and a user with the right gets every answer unchanged (no field added: `amountsHidden` is only
sent when true). The same rule on the page Écarts de caisse (`CashDifferencesService.line`, `CashWatch`).
- **Sessions list** `GET /cashier-session/history`: `SessionAmounts.mask` on each line after the shared loader: no
  opening cash, cashier's count, total sales, returns amounts, differences, écart d'ouverture; `amountsHidden: true`.
  A filter on an amount (total sales min / max, the difference's sign) finds only TERMINATED sessions
  (`CashierSessionService.amountFilterOnlyFinallyClosed`), else it would tell the hidden amounts; the counts' filters
  are unchanged. The list has no Excel file.
- **Session details** `GET /cashier-session/{id}/details`: `SessionAmounts.maskDetails`: the session as above, the
  totals, per method the system and counted amounts and their deltas (the scanned tickets' numbers too, as the popup
  already hid them), the notes and coins of every count (3.11.0, `cash-count.md`: `cashCountDetail`, not sent at all), the cash
  movements' amounts (type, number, time, note kept), the opening float's amounts;
  `sales`, `returns` and `paymentHeaders` (entities with amounts, not read by the popup) sent empty.
- **Session ticket X / Z** `GET /cashier-session/{id}/report-ticket`: 403 (not masked: a ticket of "******" is no
  ticket), except to the session's own cashier: the till prints the cashier's ticket Z when they close
  (`CASHIER_CLOSING_TICKET` = Z, the default), the session then CLOSED; 3.9.0, never the ticket X of their OPEN session,
  which tells the cash to count. The popup's print button is hidden then.
- **The cashier's own count** (`posUserClosureCash`, the POS_USER count rows) is hidden by the same rule: it is close
  to the expected cash, so showing it would tell the responsible what to find at the clôture.
- **Écarts de caisse**: the fermeture difference and the écart d'ouverture of a session not finally closed, by the same
  rule (above, "Cash differences").
- **Home page of a store** `GET /admin/dashboard/today` (3.13.0, `DashboardService`, `SessionAmounts.dayHidden`): the
  day's total would tell what an open drawer holds, as on Caisse en direct. Without the right, while a session of the
  day is not finally closed, `todaySalesAmount` and `todayReturnsAmount` are sent null with `amountsHidden: true`; the
  numbers of tickets and returns, the open sessions and the pending tickets stay. The sessions of the day: those of
  today's tickets and returns, and every session open now (so an open session without a ticket hides too). Once they
  are all TERMINATED the amounts are sent to everybody, as the Sessions list then shows them. `Home.vue` shows "******"
  and the eye note (`admin.dashboard.amountsHiddenNote`). The headoffice home page (`/admin/headoffice/dashboard/today`,
  the copies of closed sessions) is not concerned: same answer as before, no `amountsHidden`. Tests:
  `DashboardServiceTest`; front `tools/home-amounts-check.mjs`.

**The Sessions' right on the server** (3.2.0): `/history` and `/{id}/details` answer 403 without
`read:admin-sessions-history` (`CashierSessionAPI.SESSIONS_PERMISSION`), as Écarts de caisse. The till never calls them;
the cashier keeps `/current`, `/current/*`, `/opening-proposal`, `/open`, `/close` and their own `/{id}/report-ticket`.

**The generic endpoints do not exist** (403 since 3.2.0, removed in 3.12.0): the list, `/{id}`, `/findByField`, `/{id}/exists`, `/count`, POST,
PUT, DELETE, and `POST /{id}/close`, which closed anybody's session without a right. They sent the whole entity (`realCash`, the counts) to any
logged user and could create, change or delete a session. Nothing called them (`docs/modules/sign-in.md`).

**The Journal's right**, `read:day-journal` ("Voir le Journal"): the days (`/store-days` and its Excel), the day
journal (`/day-journal` and its Excel), the store tickets X / Z (`/store-report-ticket/x`, `/z`): 403 without it
(`CashierSessionAPI.JOURNAL_PERMISSION`), never masked: the right means "allowed to see the day's money" (its
description on the Roles page says so). The menu entry and the route `admin-store-tickets` ask it; the Journal's
"Détails" button of a session (the Sessions page) is shown with `read:admin-sessions-history` only. No POS screen reads
the Journal or a store ticket. Seeded on ADMIN and RESPONSIBLE of a new database; a database of before:
`db/3.2.0/update.sql` step 20 gives it to every role holding `read:admin-sessions-history` (run twice: nothing more).
Tickets history (`read:tickets-history`) and Statistics (`read:admin-statistics`, payments per method) keep their
rights and their amounts: not changed (named in the description of "Voir montants session").

Tests: `CashierSessionEndpointsTest` (MockMvc: the eight generic endpoints 403 and untouched, the cashier's till flow,
`/history` and `/details` with and without the Sessions' right), `CashDifferencesTest.openingGapHidden`,
`SessionAmountsTest` (the list, the details and the ticket with and without the right for OPENED, CLOSED and
TERMINATED; the cashier's own ticket; the amount filters; the six Journal endpoints 403 / 200),
`DayJournalRightScriptTest` (step 20, the Roles page's list), `ZZDataInitializerRolesTest` (the seed).

## Caisse en direct (3.2.0)

A store page for the responsible: the drawers now, read only (no closing, no movement, no print; nothing stored, no
table, no script). `GET /cashier-session/live` (`store.livecash.LiveCashAPI`, `LiveCashService`, `LiveCashDTO`), 403
without `read:admin-sessions-history`; without "Voir montants session" no amount is sent (`SessionAmounts`: an open
session is never clôturée), the counts are.
- **The day**: the open sessions; the tickets and sales of the Journal's day (finished tickets dated today, every
  session, as `StoreDaysService`); the cash expected in all the open drawers (the sum of theirs).
- **The drawers**: each active POS machine (and an inactive one that still holds an open session), by name, with its
  open sessions (one; several only with the drawer "au caissier") and, when its **latest session** (whatever its date)
  is fermée and not clôturée, that session (number, cashier, fermée at): state OPEN, WAITING or NONE. Then one card per
  open session without POS machine ("Sans poste de caisse").
- **An open session**: cashier, opened at, opening amount, tickets and sales (`SessionFiguresService`, the Sessions
  list's), time of its last ticket that counts, the cash movements by kind (`CashMovementTotals`), the cash expected now
  and "À surveiller" (`CashWatch.perSession`: the counting of Écarts de caisse, this session only: cancelled tickets,
  returns, discounts and their manual part, refused authorisations).

**The expected cash, one computation** (`CashierSessionService.expectedCash`): opening + the cash payments of the
tickets that count (neither PENDING nor CANCELLED, a method CLIENT_ESPECES) - their change (a ticket with a cash payment,
change above 0) - the simple returns + the cash movements in - out, to the millime. The closing
(`calculateRealCash`), the ticket X, the session details and this page all call it. Since 3.2.0 its sums are read in
SQL by `ExpectedCashRepository` (`SqlExpectedCashSums`), one grouped query per kind for any number of sessions; until
then the closing read every ticket, then its payments, one query each. Checked on real data (SELECT only, 2026-11-16):
on `pos_franchise_customer` the 45 fermées / clôturées sessions' stored `real_cash` equal the SQL sums; on
`pos_db_prod` 170 of 175, the 5 others fermées between February and May 2026 with an unrounded stored value
(before the 3.1.0 millime rounding), 2 to 3 millimes off. Unit tests give the same sums in memory
(`store.support.InMemoryExpectedCash`, the rules of before written ticket by ticket).

**Queries per call** (none per session or per ticket; ids by chunks of 1,000): the user's rights (2 reads of the
account), `CASH_DRAWER_OWNER`, the open sessions with their cashier, the day's totals, the POS machine of the open
sessions, the latest session of each POS machine, the POS machines shown; for the open sessions only: their sales,
returns, scanned tickets and cash movements (`SessionFiguresService`, 4), the cash paid, the change and the simple
returns (3, only with "Voir montants session"), the time of the last ticket, the four of "À surveiller" (cancelled,
discounted lines, discounted tickets, refused scans). 20 reads (17 without the amounts' right), 7 with no open session.
Sessions and POS machines are read as columns, not entities (their cashier's role, a machine's reader and users would be
read eagerly, one more query each). A read-only transaction, plain reads, no row lock; the databases
run without READ_COMMITTED_SNAPSHOT, so each read takes the usual short shared locks of SQL Server (seeks by session id,
the indexes of step 19); `cashier_session.status` has no index (a small table, scanned for the open sessions).

**The page** (front `views/admin/session/LiveCash.vue`, route `admin-live-cash` `/admin/sessions/live`, resource
`admin-sessions-history`): first entry of the Caisse menu; the banner of the admin pages; the day's tiles, then a card
per drawer. Read again every 30 s while the tab is visible (stopped when hidden or the page is left, read at once when
shown again), the banner's Actualiser, the time of the last reading; a failed reading keeps the data shown with a small
note, no error popup. "******" and the eye note without "Voir montants session". Tests: `LiveCashTest` (the expected cash
as the closing, the drawers' states, without the amounts' right, the endpoint's 403, nothing open).

## The credit of an exchange (3.12.0)

The credit of an exchange is saved as a payment of the new ticket with the method of the return vouchers ("Bon de Retour").
It is in the ticket's total, and there is no paper in the drawer: nobody can count it. From 3.7.0 to 3.11.0 it was expected
like a paper voucher, so every session with an exchange showed a false shortage of that amount.

**The rule** (`ExchangeCredits`, store): a payment marked `Payment.exchangeCredit` is neither expected nor counted, so in no
difference. The mark decides, never the method: a real paper voucher, on the exchange's own new ticket too, stays expected,
counted and in the difference. The expected total of a session is opening + sales - simple returns + scanned tickets' face
gap + cash movements **- the credits of its exchanges**. The credit stays in the sales, the returns and PAIEMENTS.

| Where | What changed |
|---|---|
| Sessions list, "Écarts de caisse" (page, totals per cashier, Excel, "À surveiller") | `SessionFiguresService.Figures.systemExtra`, one query more per group of sessions (`SessionFiguresRepository.exchangeCredits`); each credit on its ticket's user |
| Sessions list, filter by difference | the credits taken off in SQL; above or below 0 by half a millime (a sum of doubles is rarely 0 exactly) |
| Session details | the row of the method expects its other payments only; `exchangeCreditAmount`, `exchangeCreditCount`, `exchangeCreditOnly` (no other payment) say the credits, absent without any; the amount hidden with the others ("Voir montants session") |
| Cashier's closing | `GET /cashier-session/current/methods-not-counted`: the ids of the methods that took only credits, never an amount; the window does not ask them. A session without any voucher keeps the row, as before |
| Final closing | no row for a method with only credits, unless the cashier counted some; "Add a payment method" gives it |
| System amounts shown at the count | without the credits; no row for a method with only credits |
| Tickets X / Z, session and store | CONTRÔLE and the verification without the credits; no line for a method with only credits, unless counted. PAIEMENTS, RETOURS and "dont échanges (n)" as before |
| Parts per cashier ("passation de caisse") | they follow the session's difference; the cash never had the credit |
| Headoffice, sessions | the same rule on the copies (`HoTicketRepository.exchangeCreditsBySession`): they carry no mark, the credit is the first payment of an exchange's new ticket, except when the goods given back were worth nothing. No new column and no new field in the messages: the copies already received and the stores of before are read right |

**Not changed**: what goes to the ERP (`SessionExportService`: the amounts counted, as stored; a voucher payment was never sent),
the copies sent to the headoffice, the expected cash (`realCash`), the events of the Journal.

**The sessions already closed** are not rewritten. The differences are computed at each reading, so they are right at once: a
session whose credit was not counted shows its real difference. One where somebody typed the credit on "Bon de Retour" to
balance it shows a surplus of that amount: it was counted, and it is not in the drawer.

Tests: `ExchangeCreditClosingTest` (store, on H2: only exchanges, only paper vouchers, both, none; the two closings, the list and
its filter, the tickets X and Z, "Écarts de caisse" and its Excel), `ExchangeCreditSessionsTest` (headoffice, on H2);
`tools/exchange-credit-check.mjs` of the front.

## System amounts shown at the count (3.11.0, ZEN)

The count stays blind by default. A payment method may say "show the system amount at the count":
`PaymentMethod.showSystemAmountAtCount` (column `payment_method.show_system_amount_at_count`, bit, null = off, every method of
before). Per store, on the Payment methods page; nothing comes from the head office. Never on the cash method: cash is always
blind, `PaymentMethodService` refuses it, 400 `CASH_ALWAYS_BLIND` (`PaymentMethodAPI.refused`, `{error, reason}`, as the other refusals). Off is
kept as null; absent from an update, unchanged.

**`GET /cashier-session/current/system-amounts`** (`SessionSystemAmounts.of`): the caller's own open session only
(`getCurrentOpenSession`: the cashier of the session, after a passation the one who holds the drawer); empty without one or
without a ticked method. The ticked methods that are active or took a payment in the session, in the till's order
(`displayOrder`), never cash: `[{paymentMethodId, code, name, scanned, systemAmount, ticketCount}]`. The amount is the rule of
the session's details (`getSessionDetails`): the method's payments, PENDING and CANCELLED left out, to the millime; a
scanned-tickets method gives its FACE total and its number of tickets (`ticketCount`, null for another method), what the
cashier declares. Any logged user: the tick is the permission, "Voir montants session" is not asked. The amount covers the
whole session, whoever sold before a passation.

**The cashier's closing** (`POST /cashier-session/close` only, `CloseSessionRequestDTO.cashierClosing`, set by the API and never
read from a body): for each method the call would show, the server computes the system amount again and adds up the amounts
declared (the count lines of its id, a scanned row's face total; a method not sent counts as 0, so a prefilled amount put to 0
is traced; for a scanned method the numbers of tickets too). When one differs (more than half a millime, or another number of
tickets), ONE event `SESSION_AMOUNTS_CHANGED` (Notable) is written after the closing's own: "Montants modifiés à la clôture de
la session … : Carte bancaire : système 35,500 → déclaré 30,000 ; Ticket Restaurant : système 2 tickets, 14,000 → déclaré 1
ticket, 14,000.", the totals of the changed methods as old → new value, the difference declared − system as the amount. No
event when nothing changed. It refuses nothing and stores nothing more: the cash check, the differences, the tickets X / Z, the
closing of a session by its id (the admin), the clôture, the head office copy and the ERP export are unchanged.

**The count at the passation** shows the same call read-only (`cashier-change.md`, step 6): nothing stored, no rule changes.

Tests: `SessionSystemAmountsTest` (the rows, never cash, the same figures as the details, the caller's own session, the closing
unchanged / changed / a method not sent / not the cashier's closing / nothing ticked, the catalogue, the script section),
`PaymentMethodServiceTest.showSystemAmountAtCount`, `CloseSessionBodyTest` (the flag set by `/close` only, the call's JSON).

## Closed points

- **The FREE_QUANTITY line stored an HT discount (fixed in 3.1.0).** For a "X bought, Y free" promotion the server adds
  the free-item line itself (`SalesHeaderService`, at a sale and when a parked ticket is completed): totals 0, 100 %.
  Its `discountAmount` was `unitPrice x freeQuantity`, the price **without VAT**, where every other line stores the
  discount of the whole line **with VAT**. Example: an item at 10.000 HT, 19 % (11.900 TTC), "2 bought, 1 free": the
  free line stored 10.000 instead of 11.900, 1.900 too low, the VAT of the free piece. No total and no VAT amount was
  wrong; only the discount shown for that line: the receipt and its reprints ("Remise : -10.000 (100%)"), the head
  office's ticket copy and detail. The ERP export sends the 100 % rate, the connectors do not read the amount.
  Fix: `SalesHeaderService.freeLineDiscountAmount` stores `unitPriceIncludingVat x freeQuantity` in both places
  (`FreeLineDiscountTest`). The lines stored before keep their HT value (none in `pos_db_prod` on 2026-10-13); the
  ticket X / Z keeps reading every free line at its TTC value (`SessionReportService.lineDiscount`), right for both.

## Tests

`store/src/test/.../service/SessionReportServiceTest`: X (no closing date, pending, expected only), Z with a ticket
discount over two rates, a stamp and points (exact VAT lines and HT + VAT + stamp = TTC), payments (cash net of change,
two methods, voucher, sum = TTC), returns and net, the cashier's count (float), a method not declared (null) beside one declared 0, the stored realCash,
a closing with a total only, the verification per method and in total, modified after closing, the free-item line,
rounding over 60 uneven tickets, an empty session, an unknown session, and the JSON of a Z.

`DayJournalServiceTest`: a day with two tickets, a cancelled ticket and a return (time order, amounts, cash net of the
change, a ticket of the day before and a pending one left out); totals and per method adding up to net; a return
voucher; the passenger customer gives null; a ticket parked before midnight on the day of its salesDate; an empty day
refused; the Excel file. `StoreDaysServiceTest`: two days newest first with their counts and net; inProgress on today's row only, with any
session open (one opened the day before too); a session closed the next day; an empty month; the Excel file. `FreeLineDiscountTest`: the free line's
discount TTC.

`ScannedTicketsClosingTest` (3.2.0, step 6): a session with three scanned tickets (two issuers, an excess kept, a
cancelled sale's ticket left out): declared as expected, a wrong face total, a wrong number of tickets, a session closed
before step 6 (not declared), a ticket X, the block (face = deduction + excess + net, PAIEMENTS the net), the
responsible's verification per method, the closing (the row's total is the face total, the cash check ignores it), the
session's details, the verification form's count, the declared closing ticket, the store Z adding two sessions up.

`store/src/test/.../service/StoreReportServiceTest` (the real SessionReportService over several sessions in memory):
Z sums two sessions closed the same day (sales, returns, net, payments, control, float); VAT lines of the same rate
merged and HT + VAT + stamp = TTC; Z ignores a session closed another day and an open one; a session opened yesterday
and closed today in today's Z only; a terminated session and the day's bounds; Z without a session refused with the
date; X with the sessions closed today and the open ones (counted null, pending tickets, a session open since two
days), not yesterday's closed one; a session opened yesterday and closed today in today's X, the X and the Z of today
holding the same sessions; X without a session refused; a method a session did not declare keeps the counted null;
`modifiedAfterClosingCount` on the Z.
