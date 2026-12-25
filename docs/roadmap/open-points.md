# Open points

Gaps seen in the code and decided "not now". Each one names where it lives and what a fix would do; none is built.
When one is taken, it moves to its module doc and the CHANGELOG, and leaves this file.

## A head office has no event log

Seen 2026-12-23: `eventlog.enabled=true` refuses its start. Its changes of the discounts per item are in their own history only
(`pricing.md`, "The import of the discounts per item").

## A head office database restored from a backup: the stores do not follow

Seen 2026-12-23 (review of the discounts per item). **To solve before the go-live of a head office with its stores.** A store asks for
the changes after the number of the last one it received (`hol_down_cursor`). A restored head office counts again from an older
number, for every kind of data sent down: catalogue, promotions, conventions and cards, loyalty members, supply, ticket templates,
uses of the vouchers, discounts per item.
- What was created after the backup stays at the stores: nothing tells them to remove it (a promotion goes on, a blocked card
  stays blocked).
- When the head office has written again and its number has caught up with the store's, the changes made in between are never
  received, and nothing says so.
- The other way, the tickets, returns, loyalty movements and confirmations sent up after the backup are marked as sent at the
  store: they are not sent again, and the head office does not have them.

**One general way, not one per kind of data**: the stores start again from zero and replace. The head office has an identifier of its
database's life, changed after a restore (by the operator, or found by itself when a store reports a number the head office never
gave) and told in the heartbeat answer. A store that hears another identifier marks its copies, asks for everything from the
beginning, and once all is received removes (or sets inactive) what is still marked; it sends again what it sent since the backup's
date (the head office already recognises a copy it has). Until then, for the discounts per item only, by hand:
`deploy-note.md`, "A head office database restored from a backup".

## The server believes the unit price and the line total the till sends

Seen 2026-12-23 (review of the discounts per item). At the sale, on hold and at the payment, `SalesHeaderService` saves the unit
price, the line totals and the ticket total of the request. The server checks the discounts (`TillRightsGuard`: the source, the
percentage, the amount against the percentage of the line sent), not the price they apply to: a request made by hand, or a till
whose catalogue is late, sells at another price and no right is asked. A fix: the unit price compared with the price calculation's
for the item, the customer and the quantity (a price changed by hand would need its right, as a discount does), the line total worked
out again from the price, the quantity and the discount, and the ticket total from its lines; first as an event of the log only, to
see what the tills in use really send.

## Discounts per item: what the last review left (3.12.0)

Logged 2026-12-24. None is built.

- **Topic 2: "buy A, get B" lost on the payment page after a 409.** A at 100, B at 100 with its own 20 %, offer "B at 10 %"; B's 20 % is
  removed while the cart is open: the customer pays 200 instead of 190.
- **Before the first soldes of ZEN**, in one step:
  - the head office must see which stores have received the discounts;
  - in the store, the tab "Remise" of the item card in read only, planned discounts included, and the column "Remise" on the Articles
    page;
  - the history of the discounts shows the item's code when a change by hand has only one item;
  - cancelling a planned discount of an item number says "toutes les variantes", but a variant with its own planned discount keeps it:
    the text must say so.
- Later:
  - a formula whose stored value is 0 removes the discount. Kept on purpose: a formula may really give 0;
  - the memory taken by a file with very large shared texts;
  - the confirmation of a planned cancellation is not tied to its preview, as an import's is;
  - `TillRightsGuard` reads the discounts once per discounted line.

## The best price between promotions: what is left (3.12.0, topic 2)

Logged 2026-12-24. The back end and the front are built (`docs/modules/promotion.md`, "The best price between promotions").

- **To deliver together**: the back end and the front, never one alone (`docs/deploy-note.md`).
- **"Promotions of this item" on a line with a discount typed by hand** explains the line as if it had none: the offers it shows as
  applied are not, the typed discount stays.
- **A line's typed discount is lost** when its quantity or the customer changes on the POS screen: it was allowed for that quantity. The
  cashier now sees which item and which discount.
- **A member's or a convention's price never takes a line out of a "buy N, get M free"**, even when the cart would then pay less: X at 20,
  2 Y at 100, "2+1" on both, a member's 40 % on Y: 200, 140 is reachable. Built and measured on 2026-12-24, right on 2,150 drawn carts,
  not kept: these runs must read the wider levels for lines that need none today (8 lines of 8 families: 28 queries, 19 today), and a
  large cart with a member took up to twice the time. The code is on the local branch `draft/point4-other-price-against-free` of the
  working copy, not pushed. To take it up again: one query for all the member's promotions, first. **Taken up again in topic 3**: the plan and the
  draft's figures measured again are in `roadmap/progressive-promotion.md`, section 2. **Done on 2026-12-25 (topic 3, A1 then A2)**: the
  line leaves the offer when the cart then pays less, 140 in this case (`docs/modules/promotion.md`, "The member's or the
  convention's price against a buy N, get M free").
- **A line whose pieces are all free goes to the ERP twice**: the sale saves a paid line of quantity 0 beside the free line, and the ticket
  export sends both. The receipt no longer prints the first one. **To check with Business Central before ZEN sends its tickets**: does it
  accept a quantity of 0?
- **Promotions report: the promotion of such a line (all its pieces free) counts one ticket too many.**
- **An item's own discount raised or started while the cart is open is not detected on a "buy N, get M free" line**, nor on a "buy A,
  get B" line with free pieces priced before the discount started: the sale passes at the price of before, without a message.
- **A "buy N, get M free" always wins over an ERP discount**, as before 3.12.0, even when the ERP's would pay less: 2 at 100, "1+1", the
  ERP's 60 %: 100, not 80. Against the item's own discount and a "buy A, get B" the lowest amount wins.
- **The fiscal stamp changed while a POS is open**: the POS keeps the old amount until its page is reloaded (`docs/deploy-note.md`).
- **The same B on two lines may pay less than on one**: each line has its own offer. Accepted.
- **A very large group of equal promotions** (about ten lines and more that all share several "buy N, get M free" of one level and
  priority): the total is the lowest found within the time allowed, not proven the lowest ("How many ways a cart tries"). With one
  "buy N, get M free" and items with their own discount, up to 30 lines, it was the lowest on every cart drawn.
- **Security, not corrected: a line with a promotion passes the check whatever its amount.** `TillRightsGuard` (lines 171 to 177) accepts
  any discount on a line that names a promotion: only a request made by hand could use it. To correct with "The server believes the unit
  price" above.
- **A scan shows B without the offer for 0.4 s**, until the cart pass, when B has no discount of its own and the ticket no member or
  convention: reading the offers at the scan would be one query more.

## `index.html` is sent without a duration (3.12.0)

Tomcat's `web.xml` of `ROOT` (outside the repositories) sets no `Cache-Control`: the browser may open its own copy of the page after
an update. From 3.12.0 a page below the back end's minimum page number reloads itself as it starts, and each start reads the start page
again for the next one (`docs/deploy-note.md`). The cleaner way, tested on Tomcat 9.0.43 and not delivered: Tomcat's
`ExpiresFilter` in that `web.xml`, `ExpiresByType text/html` = `access plus 0 seconds`, dispatchers `REQUEST` and `ERROR` (the pages
served by the 404 rule). The IIS file (`web.config`) already does it.

## Split bill of a table ticket (`SalesHeaderService.splitAndPay`)

Seen 2026-11-02 (cost topic, step 2). Since 3.1.2 the lines paid apart leave the stock with their SALE movements, keep
their discount source and promotion, and take their unit cost (`docs/modules/table-management.md`). What the other two
ways of completing a ticket (`processCompleteSale`, `completePendingSale`) do and the split ticket still does not:

| Gap | Today | What a fix would do |
|---|---|---|
| ERP payment export | No `triggerSessionExportForPayments`: the split ticket's payments get no payment headers / lines for the session export | Call it with the split ticket's payments, as the two others do |
| Loyalty | No `attachLoyaltyMember` / `processLoyaltyPoints`: a split ticket earns and redeems no points (`SplitBillRequestDTO` carries no card) | The card and points in the request, then the same calls |
| RFID tag hook | No `SaleTagHooks.ticketCompleted`: the tags of the lines paid apart are not marked sold | Hand the hook the split lines with their tags |
| Tax stamp | No `addTaxStampLineIfEnabled`: a split ticket has no fiscal stamp line | Add it on the split ticket (and decide whether the rest, paid later, still gets one: it does today) |
| Payment details (seen 2026-11-12, payment methods topic) | The split ticket's payments (`SalesHeaderService.java:797`, "5. Create payments for the split header") skip `validateAdditionalPaymentFields`; `SplitBillModal.vue:256` offers every active method and `:277` sends only the method and the amount: a cheque or a traite is paid without its N° titre, due date, drawer or bank | Ask the method's fields in the modal (or offer only the methods without any), then validate them as the sale does (`SalesHeaderService.java:1042`) |
| Return voucher (seen 2026-11-12) | The same loop takes a return voucher as any method: no voucher number, the voucher is neither checked nor debited (the sale does it, `SalesHeaderService.java:1022-1039`), so its value can be spent again | Leave the return voucher out of the modal, or ask its number and debit it as the sale does; the scanned tickets (3.2.0, step 4) are refused the same way |
| Sale checks (seen 2026-11-13, 3.2.0 step 7) | Nor the cash ceiling (`validateCashPlafond`), the paid total (`checkPaidCoversTotal`) or the change rule (the change is the request's, kept only with cash; a card above the amount is accepted as paid) | The split's payments through the sale's own payment path (`createAndSavePaymentsForSale`), which would close the four rows above at once |
| Ticket discount (bug seen 2026-11-29, **fixed in 3.6.0 S1**) | Was: the part paid apart got no ticket discount (stored with `discountAmount` 0), the rest got it again on Payment: a table of 76.309 paid in two parts cost 77.499 | **S1 (rule chosen by Zein 2026-11-29: the marginal share)**: the part gets the cart pass on the table before it leaves minus the cart pass on what stays (`SplitTicketDiscount`), stored as a sale (amount, source PROMOTION, promotion, the convention and card of a reserved offer, B3-checked); the rest is priced by the cart pass when paid, as before, and gets exactly what is left: the parts and the rest add up to the table paid at once for every offer (percentage, fixed amount, minimum amount, a convention's). The split window shows the share (`POST /sales-header/split-preview/{id}`); the split refuses (409) a total that changed since. **Still open:** (1) the share is computed on the table as it is at each split: lines added to the table after a part was paid change the offer for what is left (the parts already paid keep theirs); (2) a table without a ticket discount is still split on the totals the till sends, unchecked (the "Sale checks" row above); (3) the parts of one split table must count as one use for the convention limits (decision 12): to build with L1-L3 (they share the note "Split from <number>") |

Checked again 2026-11-13 (3.2.0, step 7): the two payment rows above are still open, the scanned tickets are refused
(`refuseScannedTickets`, and the modal leaves them out). Not fixed in step 7: a server check alone would make a split by
cheque or voucher fail with no field to fill; the fix is the modal's fields (the payment page's method card) and the
sale's payment path on the server, one step of its own.

## A "Nouveautés" screen for the release notes (idea for a later version)

Logged 2026-11-26, at the close of 3.4.0. `APP_RELEASE_NOTES` is written (the notes of each version by its
`db/<version>/update.sql`, one `SETUP` row by the first start of a new database) but nothing reads it: no API serves it
(`AppReleaseNoteRepository.findByVersionOrderByIdAsc` is never called) and no screen shows it. A "Nouveautés" screen
would need an endpoint and a page. The lines of an optional module say "(option, activée sur demande)" (3.3.0
Communication, 3.4.0 Journal des événements, 3.1.0 RFID); the screen could also hide them where the module is off.

## Item cost in the till's JSON

Logged 2026-11-02. `Item.costPrice` (the CMP) has no `@JsonIgnore`: every item the till reads (search, the item of
each ticket line) carries it. The line cost (`SalesLine.unitCost`) is hidden and sent apart behind
`read:admin-margins`; the item's own cost is not. Hiding it touches the admin item pages, the imports and the head
office copies, which read it.

## Convention card number in the till-card lookup's URL

Logged 2026-11-29 (3.6.0 C6b, Zein's decision: no code change). The convention card number is in the URL of the
till-card lookup (`GET /conventions/till-card?number=…`), so a Tomcat access log (`AccessLogValve`, on by default in
`server.xml`) records it. Move to POST if a customer asks. Every other answer and log line of the till shows the card
partly hidden (C6, C6b).

## "Gestion" from a POS machine: a badge visit and the sensitive changes (step B5, not built)

Logged 2026-12-04 (3.6.0, Zein's decision: not now). A visit opened by a badge alone (`POS_MANAGEMENT_BADGE`, step B3 of
`roadmap/pos-management-access.md`) gives the visitor all his rights for the visit: a badge found or lent is enough to
create a user, change a role or reset a password. B5 would ask the visitor's password once before such a change during
a badge visit: the visit token says how it was opened (the claim `via`), so the endpoints of the users, the roles and
the passwords (`/user-account`, `/app-roles`) could refuse a `via: BADGE` token with a coded answer, and the front
would ask the password and reopen the visit with `via: PASSWORD`. Until it is built, a store that does not accept this
turns `POS_MANAGEMENT_BADGE` off (the password only).

## `POST /cashier-session/{id}/close` asks no right

Seen 2026-12-04 (3.6.0, during the analysis of "Gestion" from a POS machine; Zein's decision: not in that topic).
`CashierSessionAPI.closeSessionById` (`store/controller/CashierSessionAPI.java`, "Close a session by ID (for admin
users)") closes any open session by its id for any logged user: it checks no permission, no till right and not that
the session is the caller's. No screen calls it today (the till closes its own session through `POST
/cashier-session/close`), so only a hand-made call reaches it. A fix would check a permission of its own (or
`read:verify-session`), or remove the endpoint if no flow needs it.

## A token stays valid after its user is deactivated

Seen 2026-12-04 (3.6.0, same analysis; Zein's decision: not in that topic). `JWTAuthorizationFilter` checks the
token's signature and its end, never the account: a user deactivated (or whose role changed to a cashier's) keeps
working with the token he holds until it ends, five months after his login. `POST /login` refuses a deactivated
account, and `POST /pos-access` refuses one too (the host included), but every other endpoint accepts the old token. A
fix would read the account in the filter (one query per request, or a short cache) and answer 403 when it is not
active; a visit token (four hours) limits the same gap for a visitor.

## "Gestion" from a POS machine: a duplicated tab copies the visit

Logged 2026-12-05 (3.6.0, step F2, Zein: noted, no work now). A visit lives in the tab's `sessionStorage`; a browser
copies it into a tab made by "Dupliquer l'onglet" (and into a tab a page opens itself). Both tabs are then the same
visit: one returning to the POS ends it on the server and in its own tab, the other still holds the record and the
visit's token until its own idle minutes end it (F4: each tab counts its own activity), it is closed, or its own
"Retour à la caisse" is pressed. Not
a user change (the cashier's login is shared by every tab, unchanged); the second tab only keeps the visitor's pages a
while longer. A fix, if it matters: a `storage` event on a localStorage key written at each visit end, read by the
other tabs of the same visit.

## "Gestion" from a POS machine: a list's column layout saved after the visit's end

Logged 2026-12-05 (3.6.0, step F4). `List.vue` saves a changed column layout when the list is left
(`beforeDestroy`). At a return to the POS the visit ends in the router's guard, before the list is destroyed: that
call goes with the cashier's token, so a visitor's column changes on the last list are saved under the cashier, or
refused. Harmless (a layout, no data). A fix, if it matters: `List.vue` saves in a `beforeRouteLeave` of its page, or
`finishReturn` runs after the navigation (`router.afterEach`), the page then gone.

## "Gestion" from a POS machine: a visit token is accepted after the visit's end

Logged 2026-12-05 (3.6.0, step B4). `POST /pos-access/end` writes the event `POS_VISIT_ENDED` and nothing else: the
server keeps no list of visits, so the visit token is still accepted until its four hours. The front forgets it (a
visit lives in the tab's `sessionStorage`), which is enough against a cashier who takes the POS back; it is not
against someone who copied the token during the visit. A fix: `/end` remembers the token (in memory, until its end)
and `JWTAuthorizationFilter` refuses a remembered one with 403, the same list ending a visit twice only once (today
two calls write two events). The same filter change would carry the point above (a deactivated user). Also not
enforced by the server: a sale made with a visit token (decision 6 is the front's; the claim `visit` is what the
store's sale endpoints would read), and a visit that ends by its four hours while the tab is closed leaves no
`POS_VISIT_ENDED` (its start event bounds it).

## Screen tests carried from 3.10.0

Logged 2026-12-20, at the close of 3.10.0. Each is covered by automatic tests; none was seen on screen (or no result was
recorded). Remove a line when it is done.

| What | Since | How to see it |
|---|---|---|
| Use of points suspended, at store B | 3.10.0 | Seen at the head office and store D. At store B (loyalty of the head office, `HEAD_OFFICE`): the two dates read only on the programme page, the points panel disabled at the payment |
| "Importer (Excel)" on a locked form | 3.10.0 | Open a promotion on a group of items already used in a sale: the import is off |
| ERP item numbers of an Excel import | 3.10.0 | Needs items with variants (a ZEN database): a file of ERP item numbers gives one chip "toutes les variantes" each, with its name |
| A `VOU-<store code>-yyyyMM-NNNNNN` voucher barcode on 58 mm paper | 3.7.0 | Print one and scan it at a till (`exchange.md`, part 3c) |
| The slip of "Ouvrir le tiroir" | 3.9.0 | On a real receipt printer with its drawer: only a simulated print window was used |
| The topics of 3.9.1 | 3.9.1 | No result recorded: the switch "Tickets en attente", the reason and authorisation number of a prélèvement, the two rights of a return's type |

## Deleting a user who has a session shows a raw technical message

Logged 2026-12-24 (seen on screen, 3.12.0). To do: a clear refusal in the three languages.

## Carried from 3.11.0

Logged 2026-12-22, at the close of 3.11.0. None is built.

### A discount % per item, imported from Excel

On the Items page: a file gives each item its discount percentage. It must work with
`pos.pricing.enable-sales-price-group=false`. Taken in 3.12.0: the table and the price calculation are built (`modules/pricing.md`,
"A discount per item"), imported at the head office and copied to its stores.

### A line with an ERP sales price and a discount earns points

Logged 2026-12-22 (3.12.0). Only with `pos.pricing.enable-sales-price-group=true`. A line with an ERP sales price **and** an ERP
discount has the source `SALES_PRICE` (`PromotionCalculationService.price`), so it earns loyalty points even with "the lines in
promotion earn points" (`promotionLinesEarnPoints`) off, where a line with the discount alone earns none. The same with a discount
per item in place of the ERP's. A fix would look at the line's discount too (`LoyaltyEligibility.discountedLine`).

### New kinds of promotion

| Offer | Example |
|---|---|
| Progressive promotion | 2nd piece 10 %, 3rd piece 30 %, 4th piece 40 % |
| Ticket total to a % on another group | from 200 TND of purchases, a discount on 1 piece of group B |
| N of A to group B | 2 pieces of group A bought, a discount on 1 piece of group B |
| 1 of A + 1 of B to 1 of C free | a shirt and trousers bought, the belt free |
| Fixed amount per piece | 5 TND off each piece (today a fixed amount is taken once for the line: 30 off on two pieces at 100 is 170 on one line, 140 on two lines, the same item sold by two sellers) |

To decide before building: what a return of one piece of such an offer gives back, and whether they may be for members or a
convention.

### Promotions report: free pieces count 0 TND of discount

A promotion that gives free pieces shows its tickets with a total discount of 0: the value of the pieces given is not counted.

### Three imports load the whole Excel file before counting its lines

`ConventionCardExcel`, `PromotionItemsImport` and `DataImportService`: a small file with very many rows can take more than 1 GB of
memory. `XlsxFirstSheet` (core) reads a sheet as a stream and stops at the limit: the discounts per item use it since 3.12.0.

### Two points of the review of 3.11.0 (E and F)

- **E. The server never corrects an old fixed amount with "Remise supplémentaire".** The discount depends on the quantity. Two pieces
  at 100, "30 TND off" then 20 %: discount 64. The quantity goes down to 1 while the line's price call, the cart pass and the pass
  of "Paiement" all fail, then the sale goes through: the till keeps 64 and the customer pays 36 instead of 56. The server only
  writes a WARN line (`SalesHeaderService`, the extra kept on the sale line). It needs three failed requests in a row.
- **F. Three small points, no wrong amount.** (1) A recalled line can carry both a percentage and an amount until the cart pass
  runs: the till's line total then takes the amount first (`ItemSelection.vue`), the payment page and the server the percentage.
  (2) `GET /promotion` returns three more fields, null for a promotion without an extra. (3) The server adds up the free pieces of
  every "buy A, get B" on an item, the till takes one; the extra is never too large because of it.

### Screen tests carried from 3.11.0

Each is covered by automatic tests; none was seen on screen. Remove a line when it is done.

| What | How to see it |
|---|---|
| The ERP discount against a promotion | Article at 100, ERP discount 20 %, promotion "30 TND off" without extra: 1 piece 70 (the promotion), 2 pieces 160 (the ERP), back to 1 piece 70 |
| A convention card with "Remise supplémentaire" | A promotion reserved for a convention, 50 % then 20 %: the card scanned at the till, then on the payment page: 40 for 100, "-50 %, puis -20 %" on the receipt |
| The passation and the clôture with notes and coins | "Saisie des espèces" on "Billets et pièces": change of cashier, then "Clôturer la session"; the detail is in the session's details |
