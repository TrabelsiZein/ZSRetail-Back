# Change of cashier during a session ("passation de caisse")

3.9.0, optional, off by default, a store only. Asked by ZEN: the responsible opens the session of each POS machine in the
morning, several cashiers hold its drawer one after the other during the day, the responsible closes it at night. One
session per POS machine, no closing and no ticket Z at a change of cashier.

**Not the "drawer handover" of 3.2.0** (`DrawerHandoverService`, `cash-sessions.md`): that one is the money left in the
drawer at the closing and proposed at the next opening.

## Built so far

| Step | What | State |
|---|---|---|
| 1 | Journal, sales report per cashier, tickets history's Cashier filter: the ticket's own user | built |
| 2 | Sessions report per cashier: the same; the setting; the table; `cashier_session.cashier_id` nullable | built |
| 3 | The responsible opens the session of a POS machine, the drawer waits without a cashier; the fixed opening amount | built |
| 4a | Take, change, leave at the till, by badge or password; the server refuses who does not hold the drawer | built |
| 4b | The user of a held ticket set at its payment or cancel; the "sessions" total of the report per cashier; the badge at the login page; the exchange under the POS machine rule, in every store | built |
| 5 | The passations shown: session details, sessions list, tickets X / Z and closing ticket, "Écarts de caisse"; the head office's session details | built |
| 6 | The count at the passation. B1 the setting and the columns, B2 the count of who gives up the drawer, B3 the count due by the next cashier and the badge at the login page, B4 the difference per cashier and the closing check, B5 the parts in the answers of the screens and in the exports, B6 "À surveiller" per own user (back end). F1 the setting on its page and the count of who gives up the drawer at the till, F2 the count due by the next cashier at the till and the login page, F3 the counts and the parts on the screens | built |
| 6, next | the front | to come |

A closing by the responsible is not wanted (decided 2026-12-16): a cashier closes, the responsible does the clôture. A
drawer nobody holds is taken by an allowed cashier, then closed by them.

## Decisions

- **The session's cashier is the current holder of the drawer.** No second field: every "open session of this user"
  lookup (selling, returns, cash movements, the selling guard, the badge) keeps working. The history is the table.
- **A sale belongs to the ticket's own user** (`created_by_user`), never to the session's cashier, on every screen that
  credits a sale to someone.
- With the setting on, a session is opened by a user holding `write:open-machine-session`, never by another cashier.
- The écart d'ouverture belongs to the user who opened.
- With the setting on only: a ticket held by A and paid by B counts for B, and a held ticket cancelled by B shows B
  (step 4b).

## The setting

General setup, tab "Caisse et clôture", "Passation de caisse": `CASHIER_CHANGE` (`AppConfigAPI.CASHIER_CHANGE`), a SELECT
created at the start of a store, `OFF`; never on a head office. `OFF` "désactivée", `WITHOUT_COUNT` on. Whether the drawer
is counted is another setting, `CASHIER_CHANGE_COUNT` ("The count at the passation", below).

Read by the store at each use (`CashierChangeSetting.mode()`): no row, a blank or unknown value is `OFF`; `OFF` too while
the drawer belongs to the cashier, whatever is written.

The refusals (`CashierChangeSettingCheck`, 400 `{error, code, params}`, shown in fr, en and ar); saving the value a
setting has always passes:

| Code | When |
|---|---|
| `CASHIER_CHANGE_INVALID` (value) | not a choice offered |
| `CASHIER_CHANGE_NEEDS_POS_MACHINE` | turned on while the drawer belongs to the cashier (`CASH_DRAWER_OWNER`) |
| `CASHIER_CHANGE_SESSIONS_OPEN` (count) | turned on or off while a session is open |
| `CASHIER_CHANGE_COUNT_INVALID` (value) | the count is not `NEVER`, `OPTIONAL` or `MANDATORY` |
| `CASHIER_CHANGE_COUNT_SESSIONS_OPEN` (count) | the count changed while a session is open |
| `CASH_DRAWER_OWNER_CASHIER_CHANGE_ON` | the drawer given back to the cashier while the change of cashier is on |

The page saves its rows one by one: when both settings change together it sends the change of cashier first to turn it
off, last to turn it on (`GeneralSetupManagement.vue`, `saveAll`). 3.13.0: sent by the head office, the store puts them in that order itself and
keeps them waiting while a session is open (`store-settings.md`, "The three rules of the drawer").

## The opening (step 3)

The right `write:open-machine-session`, "Ouvrir la session d'un poste" (Roles page, group Caisse): ADMIN at each start of a
store, RESPONSIBLE on a new database and by the script on an existing one; never POS_USER, never a head office. It
changes nothing while the setting is off.

**From "Caisse en direct"** (`LiveCash.vue`, `OpenMachineSessionModal.vue`): a card without an open session has the button
"Ouvrir la session" when the setting is on, the user has the right and the POS machine is active. The API
(`MachineSessionAPI`, 403 without the right):

| Call | What |
|---|---|
| `GET /cashier-session/open-machine/proposal?posMachineId=` | the amount proposed and its source (`OpeningFloatDTO`), `{}` when none |
| `POST /cashier-session/open-machine` `{posMachineId, openingCash}` | opens; answers `{sessionId, sessionNumber, openingCash}` |

`CashierSessionService.openMachineSession` shares its code with the opening of the till: the session number, the link to
the POS machine, the float, the events, the copy to the head office. The session has no cashier; one line `OPEN` in
`cashier_change` keeps the opener. The POS machine is the one given, whatever the PC's address, its row locked while the
session is written (two openings at once: the second is refused). Its allowed users are not looked at: the opener does not
sell.

**From the till** (`OpenSession.vue`): `POST /cashier-session/open` asks the right when the setting is on. The user who
opens there holds the drawer at once (two lines, `OPEN` then `TAKE`), and must be among the allowed users of the POS
machine, as before. `GET /cashier-session/current/pos-machine` sends `opening` while the setting is on (`allowed`,
`posMachineName`, `sessionNumber`, `cashierName`; step 4a adds `sessionId`, `cashierId`, `mine`): the page shows a message in place of the form when there is nothing to
open here (not a POS machine, its session waiting for a cashier or held by another one, no session and no right), with
"Actualiser".

The refusals (409, `{error, code, params}`):

| Code | When |
|---|---|
| `CASHIER_CHANGE_OFF` | the setting is off |
| `POS_MACHINE_NOT_FOUND`, `POS_MACHINE_INACTIVE` | the POS machine |
| `POS_MACHINE_IN_USE` (name, cashier) / `POS_MACHINE_IN_USE_WAITING` (name, session) | a session is open on it, held / waiting for a cashier |
| `PREVIOUS_SESSION_NOT_VERIFIED` | `VERIFY_PREVIOUS_SESSION_BEFORE_OPENING`, as at the till |
| `SESSION_OPENED_BY_RESPONSIBLE` | from the till, without the right |

`POS_MACHINE_OPEN_SESSION_WAITING` is the refusal to deactivate a POS machine whose session waits for a cashier.

### The amount proposed

1. What the last clôture of the POS machine left in the drawer, when above 0.
2. Else `FIXED_OPENING_AMOUNT`, "Montant fixe d'ouverture" (General setup, beside the setting; a store only, empty at the
   start; above 0, 3 decimals at most, else 400 `FIXED_OPENING_AMOUNT_INVALID`). Read only while the setting is on
   (`FixedOpeningAmount`).
3. Else nothing.

When the previous session is not clôturée, what it leaves is not known: the fixed amount is proposed, with the notice of
3.2.0. The opening keeps its proposal as before (`cashier_session_opening_float`); `source_session_id` is empty for the
fixed amount (script section `opening-float-source`), shown "Montant fixe d'ouverture".

### The écart d'ouverture

It is the opener's (`SessionOpeners`: the user of the `OPEN` line, else the session's cashier): the Journal's
"Écarts d'ouverture" name the opener; "Écarts de caisse" shows "Ouverte par X", its summary per cashier counts the
opening part (the écart, "ouverte sans clôture de la précédente") for the opener and the closing part for the session's
cashier, and its Cashier filter finds both: the sessions the user held, with their closing, and those they opened, with
their opening. Without an `OPEN` line (every session with the setting off) nothing differs.

### The events

`SESSION_OPENED_FOR_MACHINE` (Notable, "Session ouverte pour un poste"): the opener, the POS machine, the amount, and in the
details the amount proposed and the gap. `SESSION_OPENING_GAP` and `SESSION_OPENED_PREVIOUS_UNVERIFIED` follow as at the
till, on that POS machine. An opening from the till stays `SESSION_OPENED`.

## Taking, changing and leaving the drawer (step 4a)

The API (`DrawerAPI`, a store only, any signed-in user; the bodies are never logged):

| Call | What |
|---|---|
| `POST /cashier-session/drawer/take` `{mode, badgeCode \| username + password, sessionId, holderId, countedCash, cashCountDetail, countSkipped, holderAbsent}` | takes the drawer of the POS machine that calls; answers `DrawerTaken`: `login` (as a login, with the token), `expiresAt`, the session, `previousCashierName`, `releasedPosMachineName` |
| `POST /cashier-session/drawer/leave` `{sessionId, cartLines, countedCash, cashCountDetail}` | "Quitter la caisse", by its holder; 204 |
| `GET /cashier-session/drawer/block` | `{blocked, seconds, minutes}` of this POS machine |

**Who takes it** (`DrawerTaking`) is identified by badge or by login and password, always, even just after a login by password (a
badge at the login page takes a waiting drawer itself, below): the
checks of "Gestion" (`posaccess.PosIdentification`, shared), with their codes `POS_ACCESS_*`. Five refusals in a row block
the address for five minutes; the count is the drawer's own, not the one of "Gestion". Then the role must hold the cashier
interface (`read:cashier-interface`) and the user be allowed on the POS machine
(`pos_machine_user`; no line: everyone); those two refusals are written as events and do not count for the block.

**The token** is a normal sign-in of the new cashier (`signin.hours`, `sign-in.md`; 16 hours before 3.12.0), so the tickets
carry their name. The next morning the login page takes the badge (step 4b) or the login and password.

**One change at a time** (`DrawerHolders`, the one place that changes `cashier_session.cashier_id` of an open session;
`DrawerLock` locks the row `CASHIER_CHANGE` of `general_setup`, then the session's row, the one the closing locks). The caller
sends the session and the holder shown (`holderId`, null for nobody): somebody else took it meanwhile, 409
`DRAWER_CHANGED`, nothing written. The holder identifying again gets a new token and no line. The cashier holds the drawer
of another POS machine: it is released in the same transaction, its session waits. The openings take the same lock,
whatever the setting.

**Lines written**: `TAKE` (nobody held it), `CHANGE`, `LEAVE` (left, or released because its cashier took another one).

**The lock of the server**: with the setting on, `PosMachineSellingGuard` (sales, held tickets, returns, cash movements, and
the exchange) refuses a user who holds no drawer, and `POST /cashier-session/close` who does not hold that session's. A
drawer nobody holds must be taken first. The closing, the clôture, the head office copy and the sends to the ERP are
otherwise unchanged: the session's cashier is who closes it.
The guard asks before the request has its database session: what its refusal says must be read whole (3.10.0: the session's
number was not, a 500).

| Code | Status | When |
|---|---|---|
| `DRAWER_WAITING` (posMachine, session) | 409 | nobody holds it |
| `DRAWER_TAKEN_OVER` (posMachine, session, cashier) | 409 | another cashier holds it |
| `DRAWER_NO_SESSION` (posMachine) | 409 | no session open on this POS machine, or none for the user |
| `DRAWER_CHANGED` (posMachine, session, cashier: empty for nobody) | 409 | it changed hands since the screen read it |
| `DRAWER_LEAVE_CART_NOT_EMPTY` (count) | 409 | "Quitter la caisse" with lines in the cart (the count is the screen's: the cart is never on the server) |
| `DRAWER_COUNT_REQUIRED` (cashier), `DRAWER_COUNT_DUE` (cashier, skippable), `DRAWER_COUNT_INVALID` | 409 | the count ("The count at the passation") |
| `DRAWER_NO_POS_MACHINE` (address) | 409 | the PC is not an active POS machine |
| `DRAWER_LOGIN_REQUIRED` | 400 | no login in password mode |
| `DRAWER_ROLE_NOT_CASHIER` (role), `DRAWER_USER_NOT_ALLOWED` (cashier, posMachine) | 403 | the user |
| `CASHIER_CHANGE_OFF` | 409 | the setting is off |

**The events** (`DrawerEvents`): `DRAWER_TAKEN`, `CASHIER_CHANGED`, `DRAWER_LEFT`, `DRAWER_RELEASED`, `DRAWER_TAKE_REFUSED`
(Notable) and `DRAWER_TAKE_BLOCKED` (Alert). A till event of a former cashier of the session, or of one to come, is not
flagged (`TillEventBatch`, the lines of `cashier_change`).

### The till

Everything follows `opening` of `GET /cashier-session/current/pos-machine` (`sessionId`, `cashierId`, `cashierName`, `mine`, and
`count`: `NEVER`, `OPTIONAL` or `MANDATORY`), not sent while the setting is off: the screens are then those of before and ask nothing more.

- `DrawerWatch.vue` (App.vue) reads it every 15 seconds while a till screen or the opening page shows, when the tab
  or the window comes back, at the first touch or key on a till screen after 3 seconds without a reading (beside the gesture,
  which does not wait), and as soon as a call is refused because the drawer moved (`libs/axios.js`). A screen whose user does not
  hold the drawer is locked: "Caisse reprise par X", "En attente d'un caissier", "Vous tenez la caisse du poste Y", "Aucune
  session ouverte ici". The cart stays in sight and in memory, with "Prendre la caisse" and "Se déconnecter".
- The POS screen has "Changer de caissier" and "Quitter la caisse" (refused with lines in the cart or an exchange under
  way). The opening page shows the same identification when its session waits, or is held by another cashier.
- `DrawerIdentification.vue`: the badge first, the switch to login and password, the way last used kept on the POS machine
  (`drawerTakeMode`, apart from the one of "Gestion").
- A change keeps the cart: the new cashier finishes the sale, which is then theirs. The screens are built again for them
  (`drawerState.screen`, the key of the layout), with their rights; the loyalty member of the ticket goes on.
- "Caisse en direct": "Caissier actuel : X, depuis 14:05", or "En attente d'un caissier, personne ne tient la caisse depuis
  14:05 (dernier caissier : X)".

Session numbers: `CashierSessionService.nextSessionNumber` gives the next number not used yet, and the openings take
`DrawerLock` one after the other, with the setting off too; the unique index on `session_number` was there already.

## The count at the passation (step 6)

General setup `CASHIER_CHANGE_COUNT` (`AppConfigAPI`, `CashierChangeCount`), a SELECT created at the start of a store,
`NEVER`; never on a head office: `NEVER`, `OPTIONAL`, `MANDATORY`. Read through `CashierChangeSetting.count()`: `NEVER` while
the change of cashier does not apply. Not changed while a session is open. It may be written while the change of cashier is
off, where it does nothing (the page saves its rows one by one). On `NEVER` nothing is written, and a count sent is not
looked at.

**The LEAVING cashier counts**, the cash only, blind, once: no answer and no refusal of take or leave holds an amount
expected or a difference. The count comes with the request that gives up the drawer (`countedCash`), never on its own: the
count and the new holder are one line of one transaction, so a badge or a password refused saves nothing. A difference
never refuses anything.

`DrawerCounts` decides, called by `DrawerHolders` with the session locked:

| The drawer given up | `OPTIONAL` | `MANDATORY` |
|---|---|---|
| "Changer de caissier" from the holder's screen, "Quitter la caisse", with a count | `COUNTED` | `COUNTED` |
| the same, without | `SKIPPED` | 409 `DRAWER_COUNT_REQUIRED` (cashier) |
| released, its cashier took another POS machine's | `MISSING` | `MISSING` |

An amount is 0 or more, 3 decimals at most (409 `DRAWER_COUNT_INVALID`). Whose screen it is comes from the token of the
call. The refusals of the count write no event: they are a step of the window, and they do not count for the block.
3.11.0: `cashCountDetail`, optional, the notes and coins of `countedCash` (`cash-count.md`); it changes no rule here.
3.11.0 (ZEN): the window may show, read-only, the system amounts of the methods ticked "show the system amount at the count"
(`GET /cashier-session/current/system-amounts`, `cash-sessions.md`), never cash; nothing of them is sent, stored or checked here,
and `HolderDifferences` is unchanged.

**The count due by the next cashier** (`DrawerCounts.ofTake`), who counts in the place of the one before, when:

- nobody holds the drawer and its last line is a `LEAVE` `MISSING` (it was released);
- "Changer de caissier" with `holderAbsent` ("Le caissier est absent", any cashier), or from a screen that is not the
  holder's, said or not.

The take is sent once without a count: the cashier identified and allowed, 409 `DRAWER_COUNT_DUE` says for whom (`cashier`)
and whether they may skip it (`skippable`: `OPTIONAL`), no amount, and the drawer does not move. It is sent again, the
identification included, with `countedCash` (`COUNTED`, `counted_by_id` the next cashier, `counted_for_id` the one before, who
carries the difference) or, in `OPTIONAL`, `countSkipped` (`SKIPPED`). The line is the `TAKE` or the `CHANGE` itself. Sent with
the count at once, it passes at once.

No count is due: on a session never held; after a count done or skipped by who left; when the same cashier comes back to the
drawer they left uncounted (their period goes on: the `TAKE` has no state). Who takes a drawer with a count due only to close
it counts twice: kept, it separates the two cashiers.

"Ouvrir le tiroir" during this count: `POST /cashier-session/drawer/opening`, the body of the take (`drawer-opening.md`).

**The badge of the login page** (`BadgeSignIn`): a count due, the sign-in is given without the drawer, and `countDue`
(`sessionId`, `sessionNumber`, `posMachineName`, `cashierName`, `skippable`) is in the answer. The page keeps the badge's code in
memory for the count step and sends `POST /cashier-session/drawer/take` with it: no second scan. No count due: one scan,
and no `countDue` in the answer.

**At the till** (F1, `DrawerCount.vue` in `DrawerWatch.vue`), while `opening.count` is not `NEVER` and the drawer is the screen's
user's (`countAsked`):

- "Changer de caissier" has two steps, the count then the new cashier; the amount typed is confirmed ("Vous avez compté
  ...") before going on, and stays in the window when a badge or a password is refused. "Passer le comptage" in `OPTIONAL`.
- "Quitter la caisse" has the same count in place of its small confirmation.
- "Ouvrir le tiroir" is in the count when its setting is on (`from: CASHIER_CHANGE`, `drawer-opening.md`).
- The same cashier identifies again after counting: the drawer does not move, no count is kept, the window says it.
- The count due by the next cashier (F2, `DrawerCountDue.vue` in `DrawerIdentification.vue`): on `DRAWER_COUNT_DUE` the window goes
  on with the count, whatever place asked for the drawer (waiting page, locked screen, another cashier's screen). The same
  identification is sent again with `countedCash` or `countSkipped`; it lives in the window's memory, dropped when it closes.
- "Le caissier est absent", a link of the count step of "Changer de caissier": the new cashier identifies first, then counts
  (`holderAbsent`); the window says the cashier is absent, and that the count goes on their name.
- The login page (`Login.vue`): `countDue` in the badge's answer shows the count step in the page. Leaving it: signed in on the
  waiting page without the drawer, the badge code dropped; "Prendre la caisse" asks for a new scan.

### The difference per cashier

`HolderDifferences` is the one place that splits a session's cash difference. It is computed at each read, never stored.
`expected_cash` is the WHOLE session's expected cash at the count (`CashierSessionService.getExpectedCash`), frozen. The gap of
a count is counted - expected; a part is the gap at a count less the gap at the count before it (0 at the opening), so the
parts always add up to the session's cash difference.

Opening 200 in each example:

| What happens | Parts | Session |
|---|---|---|
| A sells 100, counts 298; B sells 50, closes at 347 | A -2, B -1 | -3 |
| the same, B closes at 348 | A -2, B 0: no warning for B | -2 |
| A sells 100 and skips; B sells 50, counts 346; C sells 100, closes at 445 | A and B share -4, C -1 | -5 |
| the first one, then the responsible counts 345 at the clôture | A -2, B -1, after the closing -2 on B | -5 |
| the first one, then a cash ticket of 20 of A changed to card after A's count | A +18, B -1 | +17 |

- **A stretch without a count** (`SKIPPED`, or `MISSING` never counted) goes on until the next count: one part, shared by the
  cashiers of that stretch only. The closing is the last count: who skipped before it shares its part.
- **No count in the session**: one part, the whole difference, with everybody who held the drawer.
- **After the closing**: what the responsible finds more or less than the cashier's closing is on who closed, a part of its own
  (`isAfterClosing`), also when it is an excess; none when they agree.
- **A cashier who comes back** after a count has one part per stretch; a screen that wants one number per cashier adds them.
- **An open session**: the parts as far as its last count.
- **The other payment methods** are not split. The differences of the Sessions list and of Écarts de caisse are of every
  method: the parts add up to their cash only.
- **A payment method changed after a count** (`PaymentChangeLog`): for each change made after the count on a ticket paid
  before it, the expected cash of that count moves by the cash payment gained or lost and by the change given, in the
  computation only. The correction stays with who held the drawer when the ticket was paid. The session's own expected cash
  (`real_cash`) follows as before.
- **Amounts hidden**: `HolderDifferences.of(sessions, amountsVisible)` leaves out a session not finally closed for a user
  without "Voir montants session" (`SessionAmounts.hidden`).

**The closing** of a session with a count: the closing cashier is checked on their own part
(`HolderDifferences.ofClosing`): the warning, the right `CLOSE_SESSION_WITH_DISCREPANCY`, and, for who may see them,
`expectedAmount` (the session's expected cash and the gap of the last count) and `discrepancyAmount`. So an exact cashier is not
stopped by a difference of the one before, and a session that happens to be exact does not hide a difference of theirs.
`real_cash`, the cash counted and the session's total difference are the same as before. `SESSION_CLOSED_WITH_DIFFERENCE`
follows the same part (its amount; who shares it), and its text gives the session's total, as does `SESSION_CLOSED`. Without a
count in the session: the check, the event and its text are those of before.

Tests: `HolderDifferencesTest` (the parts, over the real queries), `DrawerTakingTest` (the closing).

**The events**: `DRAWER_COUNTED` (Notable), `DRAWER_COUNTED_WITH_DIFFERENCE` (Alert, above 0.01, the difference as the
amount, since the count before: each is said once), `DRAWER_COUNTED_BY_NEXT` (Notable:
by the next cashier, without a difference; with one it is the Alert, which names both), `DRAWER_COUNT_SKIPPED` (Notable); the user is who counted or skipped. A count missing is said by
`DRAWER_RELEASED`, a change without its holder by `CASHIER_CHANGED` ("Passation faite en l'absence de X").

**Blind, whatever the settings** (3.9.0): the session's own cashier gets the ticket X of their OPEN session only with "Voir
montants session" (the ticket Z of their closed session as before), and `CASH_DISCREPANCY` of `POST /cashier-session/close`
sends `expectedAmount` and `discrepancyAmount` only with that right (the till never showed them).

### The parts on the screens and in the exports (B5)

`DifferenceParts` gives the parts of `HolderDifferences` as one list, `differenceParts` (`DifferencePartDTO`), the same
everywhere. Absent for a session without a count, and while the amounts are hidden ("Voir montants session", until the
clôture).

| Field | What |
|---|---|
| `kind` | `CASHIER` the cash from a count to the next; `AFTER_CLOSING` what the responsible found after the closing; `OTHER_METHODS` "Autres moyens de paiement (partagé)" |
| `cashiers`, `shared` | the names, in the order they held the drawer; several: shared |
| `cashierId`, `cashierName` | who it counts for in "Par caissier": the last cashier of the stretch |
| `closingDifference`, `finalClosingDifference` | what it adds to the session's difference at the closing, at the clôture: the parts add up to both; absent while not closed, not finally closed |
| `difference` | its value now: the clôture's, else the closing's, else the count's |

`OTHER_METHODS` is the session's difference of every method less the cash parts: there only when it is not 0, on everybody
who held the drawer, counted to the session's last cashier.

| Where | What | Field |
|---|---|---|
| Session details | the count of each passation: its state, who counted for whom, the cash counted, expected and the difference since the count before | `sessionCashiers.changes[]`: `countState` (`COUNTED`, `SKIPPED`, `MISSING`), `countedByNext`, `countedByName`, `countedForName`, `countedCash`, `countExpectedCash`, `countDifference` |
| | each cashier's own difference: the sum of the parts that are theirs alone (no shared part, not after the closing) | `sessionCashiers.cashiers[].cashDifference` |
| | the parts, every method | `sessionCashiers.differenceParts` |
| Ticket X / Z | the same two, the cash only (CONTRÔLE has a line per method); a shared session only | `sessionCashiers` |
| Sessions list | nothing new; the Cashier filter finds every session this cashier held | |
| Écarts de caisse | the line's parts; the filter as the list's | `content[].differenceParts` |
| Excel of Écarts de caisse | the sheet "Écarts par caissier", only when a listed session has a count | |
| Caisse en direct | the last time the drawer was counted at a passation | `lastCountAt` of an open session |

- **The details** send `sessionCashiers` also for a session one cashier held alone and counted: the count is told nowhere
  else. Without the right the states and names stay, no amount.
- **Écarts de caisse**: a line keeps the session's differences. A session right on the whole with parts that are not (A -2,
  B +2), or still open with a count that differs, is listed too and adds nothing to a total. "Par caissier" adds each
  cashier's parts per session; the shortages there can add up to more than the total's, which reads whole sessions. Every
  cashier of a counted session has a row. `sharedCashiers` names those who share a part.
- **With a filter on a cashier** there, "Par caissier", "À surveiller" and the totals are that cashier's alone; the lines
  keep the whole session. A user who opened a session and held it too finds it once.
- The declared closing ticket of the cashier tells no difference (a blind count).
- The head office and the ERP closings do not change.

### "À surveiller" (B6)

Each ticket, cancelled ticket, discount and return counts for its own user (`created_by_user`), each dépense and prélèvement
for who did it, each refused scan for who scanned; without a user, for the session's cashier. Whatever the settings. The
total, and Caisse en direct (per session), do not change. A user who is no session's last cashier has a row of their own.
An uncounted shared session then has its difference on its last cashier in "Par caissier" and its tickets on each one here.

**The screens** (F3; the front computes nothing, `libs/difference-parts.js`, `DifferenceParts.vue`):

- The session's details: the columns "Comptage", "Espèces comptées" and "Écart" of "Passations de caisse" when a line has a
  count state, "Écart espèces" in "Ventes par caissier", and "Écart de la session, par caissier": the session's difference, then
  its parts.
- The tickets X / Z: after the cashiers, one row per part ("Écart X", "(partagé)", "(après fermeture)").
- Écarts de caisse: the parts open under the line, unless all are 0; the remark "Écart partagé" is then not repeated. The note
  over "Par caissier" is one fixed sentence, with or without a count, whatever the lines of the page shown.
- "À surveiller": the links of a user's numbers carry `userId` (`libs/event-log-link.js`); Caisse en direct's are per session.
- The count step has the width, the row, the buttons and the footer of "Fermer la session".

Tests: `HolderDifferencesTest` (the parts, the page with and without them, the filter, the masking, the Excel file, the
block per own user, over the real queries).

## Held tickets, the login badge, the sessions total, the exchange (step 4b)

**A held ticket** becomes the one of who pays it or cancels it while the setting is on (`SalesHeaderService.takeHeldTicket`,
`created_by_user`). The events `SALE_VALIDATED` and `PENDING_DELETED` then say who had put it on hold, when it is another
user. Saved again on hold, it keeps its first user. A table ticket paid apart: each part is its payer's, as always; the
ticket emptied by them, cancelled by the server, keeps its user. The setting off, nothing changes.

**The badge at the login page** (`BadgeSignIn`, `BadgeSignInAPI`; a store only, public, the body never logged):

| Call | What |
|---|---|
| `GET /login/badge` | `{offered, blocked, seconds, minutes}`: whether this PC takes a badge, and is blocked now |
| `POST /login/badge` `{badgeCode}` | `BadgeSignedIn`: the fields of a login and `username`, a sign-in like the login page's, and `drawer` (`sessionId`, `sessionNumber`, `posMachineName`, `releasedPosMachineName`), null when no drawer was taken |

- Offered only while the setting is on and from an active POS machine: a badge alone opens nothing from another PC. Refused
  409 `CASHIER_CHANGE_OFF` or `DRAWER_NO_POS_MACHINE` elsewhere. `GET /config` sends `badgeSignInEnabled`: false, the login page
  asks nothing more and is the one of before.
- The checks of "Gestion" with their codes `POS_ACCESS_*`, then those of the drawer: `DRAWER_ROLE_NOT_CASHIER`,
  `DRAWER_USER_NOT_ALLOWED` (not counted). Five refusals in a row block the badge of this address for five minutes, on a
  count of its own: the login by password, the drawer and "Gestion" stay open. Never 401.
- The events are a login's: `LOGIN_OK`, `LOGIN_REFUSED`, and `LOGIN_REFUSED_REPEATED` (Alert) from the refusal that blocks,
  with the badge's owner and the POS machine.
- It lands on the till, never on the admin side: a user who is not a cashier is put in till mode (`Login.vue` `enter`), whose
  router guard refuses the admin pages; "Gestion" asks who they are again. That is the front's rule: the token is the
  user's own, with their rights on the API, as the one given when the drawer is taken.
- One scan in the morning: when the session of this POS machine waits for a cashier, the sign-in takes its drawer too
  (`DrawerHolders.take`: its rules, its line of `cashier_change`, its events after the `LOGIN_OK`; a drawer the cashier holds
  elsewhere is released) and the cashier lands on the POS screen. Held by another cashier, or no session open: the sign-in
  alone, then the screens of those cases. A drawer that cannot be taken (somebody quicker) never refuses the sign-in. The
  login by password takes no drawer.
- The way chosen (Badge | Mot de passe) is kept on the POS machine (`localStorage` `loginMode`), the badge first.
- 3.13.0: a badge scanned on the "Mot de passe" side signs in as from the scan zone, where the badge is offered; the same in the
  window that takes the drawer. How: `pos-management-access.md`, "A badge scanned on the password side".

**The sessions report**: `GET /report/sessions` answers `{rows, totalSessions}`. Per cashier, a session shared by several is in
the row of each and once in the total (`SessionReport.vue`); the other groupings compute their total as before.

**The exchange** (`POST /exchange`) is under the rule of the POS machine in every store, whatever the setting
(`PosMachineSellingGuard.RESTRICTED`, 409 `OTHER_POS_MACHINE`): `pos-machines.md`.

## The passations shown (step 5)

**A passation** is the drawer coming to another cashier than the one who held it last, directly or after it was left. The
first take is none, nor is a cashier who leaves the drawer and takes it back. A session is **shared** when it has at least one.
`SessionCashiers` (store, over `cashier_change`) is the only place that says so; for a session that is not shared no field is
sent (`NON_NULL`), so every screen and ticket stays as without the module.

What each cashier did counts by the document's own user (`created_by_user`, else the session's cashier), as the Journal:
the tickets neither pending nor cancelled, the returns, their amounts. They add up to the session's totals. A cashier who held
the drawer and sold nothing is listed with zeros.

| Where | What | Field |
|---|---|---|
| Session details | "Passations de caisse" (every line of the table: time, type, from, to, recorded by) and "Ventes par caissier" (`SessionCashiers.vue`, two full-width cards) | `sessionCashiers` of `GET /cashier-session/{id}/details`, with `changes` |
| Ticket X / Z | CAISSIERS before the drawer and CONTRÔLE: the number of passations, one row per cashier (tickets, amount) | `SessionReportTicketDTO.sessionCashiers` |
| Declared closing ticket | the same at its end; the amounts only with "Voir montants session", else the numbers of tickets | `SessionCloseTicketDTO.sessionCashiers` |
| Sessions list | the current or last cashier, and "n caissiers" (their names on hover) | `cashierNames`, `lastCashierName` |
| Écarts de caisse | the remark "Écart partagé : A, B" on a line with a difference at the closing or at the clôture, in the Excel file too; a note above "Par caissier" | `Line.sharedCashiers`, `sharedClosingDifferences` |
| Head office session details | "Ventes par caissier" when the copies of its tickets and returns name several cashiers | `salesByCashier` |

- **The last cashier** (`lastCashierName`) shows for a session nobody holds now, even with one cashier: its cell was "—".
- **The amounts** follow "Voir montants session" in the details (`SessionAmounts.maskDetails`). The declared closing ticket
  never told the session's sales to the cashier who counts (a blind count): their sum would.
- **No difference per cashier without a count**: "Par caissier" on Écarts de caisse counts such a session's difference whole to
  its last cashier, and the note says so. With a count: "The parts on the screens and in the exports" above.
- **The head office** gets no list of the passations: its copies did not change. What it can answer (who sold what in the
  session) comes from each ticket's own cashier; only the times of the changes are missing.

Tests: `SessionCashiersTest`, `SessionReportServiceTest`, `ScannedTicketsClosingTest`, `CashDifferencesTest`,
`SessionAmountsTest`, `ConsolidatedSalesServiceTest`; front `tools/drawer-opening-check.mjs`, `tools/internal-ticket-check.mjs`.

## The table `cashier_change`

A store's table (`store.cashierchange.model.CashierChange`), one line each time the drawer of an open session changes
hands: `cashier_session_id`, `type` (`OPEN`, step 3: the session opened, both cashiers null; `TAKE`: a drawer nobody held; `CHANGE`; `LEAVE`: nobody takes over),
`old_cashier_id` (null for a `TAKE`), `new_cashier_id` (null for a `LEAVE`), `changed_at`, `recorded_by_id`, and
the count of step 6, empty without one: `count_state` (`COUNTED`, `SKIPPED`, `MISSING`; null: none asked), `counted_cash`,
`expected_cash` (the whole session's), `counted_by_id` (who counted), `counted_for_id` (who carries the difference). Index `ix_cashier_change_session`.

**Append-only**: the entity has no setter and is `@Immutable` (Hibernate writes no UPDATE), and `CashierChangeRepository`
has only `save` and reads, no delete. Script: `db/3.9.0/update.sql`, section `cashier-change`, in Hibernate's form.

## A session without a cashier

`cashier_session.cashier_id` accepts NULL (script section `session-without-cashier`, store and head office): a drawer that
waits for a cashier (the opening from "Caisse en direct"). What a query on the session must respect:

- The entity's `@JoinColumn` says nullable too. With `nullable = false` Hibernate reads the cashier with an inner join, and
  the session, with it its tickets' session, is silently missing.
- A query that shows the cashier joins it with a LEFT JOIN, in JPQL, Criteria and SQL. `s.cashier.username` in JPQL is an
  inner join; `s.cashier.id` is not (it reads the column).
- A lookup by user is written out (`WHERE s.cashier = :cashier`), never derived from the method's name: Spring Data turns a
  null user into `cashier IS NULL`.
- A filter on a cashier leaves such a session out; a list without filter shows it, with "—" for the name.

## Tests

`DrawerTakingTest` (step 4a: take, change, leave, two at once on real threads, the refusals, the block, the selling guard, the
closing, the numbers, and step 4b's badge at the login page; front `tools/pos-drawer-check.mjs`),
`HeldTicketUserTest` (step 4b: the held ticket paid and cancelled by another),
`MachineSessionOpeningTest` (step 3: the opening, the refusals, the till, the amount proposed, the écart on the opener, the
script), `CashierChangeSettingTest` (read, refusals), `CashierChangeTableTest` (the script, the lines, append-only),
`ZZDataInitializerCashierChangeTest` (the row), `SessionWithoutCashierTest` (a session without a cashier in every query that
reads it), `SalesReportCashierTest` (the sessions total too), `DayJournalServiceTest`,
`TicketsHistoryExportTest` (the ticket's own user).
