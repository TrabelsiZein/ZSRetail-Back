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
| 1b | Back end: `POST /exchange`, the link, the rest (voucher or lost), loyalty, `EXCHANGE_DONE`, export after the commit | to do |
| 1c | Front: the Exchange choice, the credit at the till and on the payment page, one submit, the prints | to do |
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

## Later (after 01/01)

- Step 2, tickets of other stores; step 3, vouchers of other stores: the head office as the authority (both the origin
  store and the other store ask it while the switch is on), the per-store switches on the Stores page sent with the
  heartbeat, a snapshot of a foreign ticket (the return's links to the sold ticket are not nullable), the loyalty
  reversal at the head office, the copies' missing links (return line to sold line, the voucher payment's reference),
  the numbering with the store code.
