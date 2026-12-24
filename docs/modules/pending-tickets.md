# The pending tickets, and the switch that turns them off (3.9.1, store)

A pending ticket is a sale put on hold at the till: a `sales_header` with the status `PENDING`, its lines, no payment, in
the cashier's open session. It keeps its convention card and its loyalty member (3.9.1, `loyalty.md`). The window that lists them: `../frontend.md`, "pending tickets window".

## Its promo codes (3.12.0)

`sales_header.applied_codes`: the codes typed, one per line, those that won nothing included (such a code can change another line's
price). Written at the hold and at each save again, sent back as `appliedCodes` by `GET /sales-header/pending-sales` and the tables'
tickets, cleared at the payment (the lines then say which promotion they had). The till puts them back in the cart and prices it with the
rules of that moment: a code that is no longer valid is taken off with a message that names it. After a part of a table was paid, the
rest keeps them. Tests: `HeldTicketCodesTest`, `HeldTicketCodesColumnTest`, `HeldTicketMemberAnswerTest`; front `tools/pos-to-sale-check.mjs`.

## The setting

`PENDING_TICKETS_ENABLED`, "Tickets en attente" (General setup, "Caisse et clôture", BOOLEAN, a store only, created `true` at
the start). The whole store, no right of its own. Off only for `false`; the row absent, or any other value, is on. Its
change is an event as any other General setup change.

`AppConfigAPI.pendingTicketsOn` is the one reading: `PendingTickets` (store) for the server, `pendingTicketsEnabled` of
`GET /config` for the front (false on a head office, which has no till; absent, from an older back end: on).

## Off

| | |
|---|---|
| `POST /sales-header/save-pending`, `/update-pending/{id}` | 409 `PENDING_TICKETS_OFF` `{error, code, params}`, whoever asks, nothing written, no event |
| `POST /sales-header/complete-pending/{id}`, `/cancel-pending/{id}` | as before (the cancel keeps its right, "Vider le panier") |
| Payment page | no "Enregistrer en attente" |
| POS screen | "Tickets en attente" only while the session has some |
| "Fermer la session" | its banner and its way to the list, as before: the session does not close while it has some |
| "Quitter la caisse" with lines in the cart | refused as before; the text no longer says to put the sale on hold |

- **No ticket is lost.** A pending ticket belongs to its session, and a session does not close with one, so those left when
  the switch is turned off are in the open sessions, each listed on the till of its own session. Another till's are not
  shown: it could neither pay nor cancel them.
- A ticket taken back ("Continuer") can be changed and paid, not saved again on hold. The cart emptied, it stays on hold as
  it was saved.
- A till reads the switch when its POS screen opens. One that still shows the button gets the refusal, says it, keeps the
  cart and hides the button.

## With table management

Each open table is a pending ticket, so `pos.table-management.enabled=true` (the installation's file) keeps them on:

- turning the switch off is refused: 400 `PENDING_TICKETS_NEEDED_BY_TABLES`;
- a switch already off when table management is turned on later reads as on: without it the tables would not be saved.

The page says so under the field. Tests: `PendingTicketsTest`, `AppConfigAPITest`, `ZZDataInitializerCashierChangeTest`; front
`tools/pending-tickets-check.mjs`.
