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
| 4 | Take, change, leave at the till, by password or badge; the allowed users checked when taking | to come |
| then | The changes shown; with count | to come |

**Not to be turned on in a store that sells before step 4**: a session opened without a cashier cannot be sold on nor
closed from the screens (nobody holds it), and the setting cannot be turned off while it is open.

A closing by the responsible is not wanted (decided 2026-12-16): a cashier closes, the responsible does the clôture. A
drawer nobody holds is taken by an allowed cashier, then closed by them.

## Decisions

- **The session's cashier is the current holder of the drawer.** No second field: every "open session of this user"
  lookup (selling, returns, cash movements, the selling guard, the badge) keeps working. The history is the table.
- **A sale belongs to the ticket's own user** (`created_by_user`), never to the session's cashier, on every screen that
  credits a sale to someone.
- With the setting on, a session is opened by a user holding `write:open-machine-session`, never by another cashier.
- The écart d'ouverture belongs to the user who opened.
- With the setting on only (to build with the change of cashier): a ticket held by A and paid by B counts for B, and a
  held ticket cancelled by B shows B.

## The setting

General setup, tab "Caisse et clôture", "Passation de caisse": `CASHIER_CHANGE` (`AppConfigAPI.CASHIER_CHANGE`), a SELECT
created at the start of a store, `OFF`; never on a head office. `OFF` "désactivée", `WITHOUT_COUNT` "sans comptage".
`WITH_COUNT` exists in the code (`CashierChangeMode`) but is not offered: it is neither in the row's options nor accepted
by the check until its step is built. That step adds it to `CashierChangeMode.isOffered`, to the page's labels and to
`general_setup.config_options` of the existing rows (the start only creates a missing row, it never updates one).

Read by the store at each use (`CashierChangeSetting.mode()`): no row, a blank or unknown value is `OFF`; `OFF` too while
the drawer belongs to the cashier, whatever is written.

The refusals (`CashierChangeSettingCheck`, 400 `{error, code, params}`, shown in fr, en and ar); saving the value a
setting has always passes:

| Code | When |
|---|---|
| `CASHIER_CHANGE_INVALID` (value) | not a choice offered |
| `CASHIER_CHANGE_NEEDS_POS_MACHINE` | turned on while the drawer belongs to the cashier (`CASH_DRAWER_OWNER`) |
| `CASHIER_CHANGE_SESSIONS_OPEN` (count) | turned on or off while a session is open |
| `CASH_DRAWER_OWNER_CASHIER_CHANGE_ON` | the drawer given back to the cashier while the change of cashier is on |

The page saves its rows one by one: when both settings change together it sends the change of cashier first to turn it
off, last to turn it on (`GeneralSetupManagement.vue`, `saveAll`).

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
`posMachineName`, `sessionNumber`, `cashierName`): the page shows a message in place of the form when there is nothing to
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

## The table `cashier_change`

A store's table (`store.cashierchange.model.CashierChange`), one line each time the drawer of an open session changes
hands: `cashier_session_id`, `type` (`OPEN`, step 3: the session opened, both cashiers null; `TAKE`: a drawer nobody held; `CHANGE`; `LEAVE`: nobody takes over),
`old_cashier_id` (null for a `TAKE`), `new_cashier_id` (null for a `LEAVE`), `changed_at`, `recorded_by_id`, and
`counted_cash` / `expected_cash`, empty until the step with count. Index `ix_cashier_change_session`.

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

`MachineSessionOpeningTest` (step 3: the opening, the refusals, the till, the amount proposed, the écart on the opener, the
script), `CashierChangeSettingTest` (read, refusals), `CashierChangeTableTest` (the script, the lines, append-only),
`ZZDataInitializerCashierChangeTest` (the row), `SessionWithoutCashierTest` (a session without a cashier in every query that
reads it), `SalesReportCashierTest`, `DayJournalServiceTest`,
`TicketsHistoryExportTest` (the ticket's own user).
