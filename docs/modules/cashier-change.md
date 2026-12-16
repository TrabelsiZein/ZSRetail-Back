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
| 3 | The responsible opens the session of each POS machine, the drawer waits without a cashier | to come |
| then | Take, change, leave at the till; the responsible's closing; the changes shown; with count; by badge | to come |

Nothing changes at the till yet: the setting is read by no screen and no service writes the table.

## Decisions

- **The session's cashier is the current holder of the drawer.** No second field: every "open session of this user"
  lookup (selling, returns, cash movements, the selling guard, the badge) keeps working. The history is the table.
- **A sale belongs to the ticket's own user** (`created_by_user`), never to the session's cashier, on every screen that
  credits a sale to someone.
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

## The table `cashier_change`

A store's table (`store.cashierchange.model.CashierChange`), one line each time the drawer of an open session changes
hands: `cashier_session_id`, `type` (`TAKE`: a drawer nobody held; `CHANGE`; `LEAVE`: nobody takes over),
`old_cashier_id` (null for a `TAKE`), `new_cashier_id` (null for a `LEAVE`), `changed_at`, `recorded_by_id`, and
`counted_cash` / `expected_cash`, empty until the step with count. Index `ix_cashier_change_session`.

**Append-only**: the entity has no setter and is `@Immutable` (Hibernate writes no UPDATE), and `CashierChangeRepository`
has only `save` and a read, no delete. Script: `db/3.9.0/update.sql`, section `cashier-change`, in Hibernate's form.

## A session without a cashier

`cashier_session.cashier_id` accepts NULL (script section `session-without-cashier`, store and head office): a drawer that
waits for a cashier. No service opens or leaves a session without one yet. What a query on the session must respect:

- The entity's `@JoinColumn` says nullable too. With `nullable = false` Hibernate reads the cashier with an inner join, and
  the session, with it its tickets' session, is silently missing.
- A query that shows the cashier joins it with a LEFT JOIN, in JPQL, Criteria and SQL. `s.cashier.username` in JPQL is an
  inner join; `s.cashier.id` is not (it reads the column).
- A lookup by user is written out (`WHERE s.cashier = :cashier`), never derived from the method's name: Spring Data turns a
  null user into `cashier IS NULL`.
- A filter on a cashier leaves such a session out; a list without filter shows it, with "—" for the name.

## Tests

`CashierChangeSettingTest` (read, refusals), `CashierChangeTableTest` (the script, the lines, append-only),
`ZZDataInitializerCashierChangeTest` (the row), `SessionWithoutCashierTest` (a session without a cashier in every query that
reads it), `SalesReportCashierTest`, `DayJournalServiceTest`,
`TicketsHistoryExportTest` (the ticket's own user).
