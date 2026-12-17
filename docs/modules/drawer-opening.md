# The button "Ouvrir le tiroir" (3.9.0, store)

Opens the cash drawer without a sale, from three places only: the cashier's "Fermer la session" popup, the responsible's
"Clôturer la session" (the session's details, waiting for its clôture), and the count of a change of cashier
(`cashier-change.md`, step 6). Not on the POS screen itself. Off by default, independent from "passation de caisse".

**The application has no command for the drawer.** The Windows printer driver opens it at each print, so the button prints a
very small slip. The drawer that opens is the one wired to the printer of the PC where the button is clicked.

## The setting

`DRAWER_OPEN_BUTTON` (General setup, "Caisse et clôture", BOOLEAN, a store only, created `false` at the start). No opening
without its event, so the button exists only where the event log is written (`eventlog.enabled`): turning it on elsewhere is
refused (400 `DRAWER_BUTTON_NEEDS_EVENT_LOG`), and a row already `true` then reads as off. `DrawerOpenButton` says it for the
server, `drawerOpenButtonEnabled` of `GET /config` for the front (the same rule).

## The click

1. The front opens the print window while the click still allows one. Blocked by the browser: a message, nothing recorded.
2. `POST /cashier-session/{id}/drawer-opening` `{from: CLOSING | FINAL_CLOSING | CASHIER_CHANGE}` writes the event `CASH_DRAWER_OPENED` and
   answers `{openedAt, userName, sessionNumber, posMachineName}`.
3. The front prints the slip with it: "OUVERTURE DU TIROIR", the user, the date and time, the session, the POS machine. No
   logo, compact, the paper width of the POS machine. Not a document of "Modèles de tickets".

Refused, or no answer: the window closes and nothing prints. Each click is one event and one slip; no limit. Nothing of the
session changes.

| Code (409) | When |
|---|---|
| `DRAWER_BUTTON_OFF` | the setting is off, or the event log |
| `DRAWER_BUTTON_NOT_YOUR_SESSION` (session) | CLOSING, CASHIER_CHANGE: the session is not open, or held by another |
| `DRAWER_BUTTON_NOT_WAITING` (session) | FINAL_CLOSING: the session is not closed and waiting for its clôture |
| `DRAWER_COUNT_NOT_DUE` (posMachine) | the count due by the next cashier (below): none is due from them |
| `DRAWER_OPENING_NOT_RECORDED` | the event could not be written |

No right of its own. CLOSING and CASHIER_CHANGE are for who holds the session, FINAL_CLOSING asks the right of the session's details
(`read:admin-sessions-history`, else 403). 404: no such session; 400: another place.

**The count due by the next cashier** (`cashier-change.md`, step 6): who counts does not hold the session yet, and the screen may
be another cashier's. The button there sends `POST /cashier-session/drawer/opening` with the body of their take (the
identification kept by the window, `sessionId`, `holderId`, `holderAbsent`): identified as for the take, with the same refusals
and the same block, then accepted only when a count is due from them on this POS machine. Same answer, same slip. The
event is in the name of who counts, its place "passation de caisse, pour compter à la place de X". The drawer does not change
hands (`DrawerCountOpening`).

## The event

`CASH_DRAWER_OPENED`, "Tiroir-caisse ouvert", Notable (stored at every level): the user, the session, where from ("fermeture de
la session", "clôture de la session", "passation de caisse") as the new value, the PC's address. Written by `EventLog.record`, at once and in its own
transaction, which throws when the event is not stored, where `write` and `writeNow` let the gesture go on.

The POS machine is the one of the PC that prints, since its drawer opens; from a PC that is not a POS machine, the session's,
and the details say so with the PC's address. Two limits: the event says the print was asked, not that the drawer opened (a
printer off, the print dialog cancelled); a clôture made from an office PC opens the drawer of that PC's printer, or none.

## When direct printing exists

The button stays, its place and its rules too; what changes is after the event:

- The drawer is opened by its own command (the ESC/POS pulse, `ESC p`) sent to the printer, not by a print. The slip is no
  longer needed: an option, off by default, for a shop that keeps a paper.
- The server still records first; the printing service then answers whether the command went out, and the event (or a second
  one) keeps that result. A failure can be said to the user.
- The service knows which printer is wired to which POS machine: from an office PC the clôture could open the drawer of the
  session's POS machine, or refuse.
- The driver's "open the drawer at each print" is then turned off, so reports and slips no longer open it; the sale in cash
  sends the command itself.

## Code and tests

Back: `store.draweropening` (`DrawerOpenButton`, `DrawerOpening`, `DrawerOpeningAPI`). Front: `components/pos/OpenDrawerButton.vue`,
`openCashDrawer` in `printInternalTickets.js`, `buildDrawerOpeningSlip` in `libs/ticket/internal-ticket.js`.
`DrawerOpeningTest`, `EventLogTest` (record), `AppConfigAPITest`, `ZZDataInitializerCashierChangeTest` (the row); front
`tools/drawer-opening-check.mjs`, `tools/internal-ticket-check.mjs` (the slip).
