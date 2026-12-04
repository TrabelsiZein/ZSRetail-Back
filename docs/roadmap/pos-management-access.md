# "Gestion" from a POS machine (3.6.0): decisions and steps

The responsible's access to the admin pages from a POS machine. What is built is described in
`modules/pos-management-access.md`; this file keeps the decisions (the reference) and the steps.

## The need

Before 3.6.0 the till's "Admin" button exists only for a user who is not a cashier and works in till mode: it asks his
own password and gives him his admin pages back ("Retour à l'administration"). On a cashier's POS there is no way to
the admin pages: the responsible must make the cashier log out, or walk to another machine.

3.6.0: the button becomes "Gestion" ("Management", "الإدارة") and opens "Accès à la gestion": who enters proves who he
is by badge or by password. The POS machine's own user: the return of before. Someone else: a **visit**: a strip
"{name} ({role}) · Retour à la caisse" stays on the admin pages, everything is recorded under the visitor's name with an
entry and an exit event, and the POS comes back to the cashier, by the visitor or by itself after a time without
activity. The cashier's login and open session are never touched.

## Decisions (Zein, 2026-12-04)

1. **The visitor beside the cashier.** The visit (token, user, rights) lives in `sessionStorage`, beside the cashier's
   login in `localStorage`, which is never swapped. A closed tab or a reload outside a visit leaves the cashier's POS
   as it was.
2. **One endpoint.** `POST /pos-access`, called with the host's token; the server decides "same user" or "visit".
3. `POS_MANAGEMENT_FOR_CASHIERS` default **false**: an existing store changes nothing until it is turned on.
4. `POS_MANAGEMENT_IDLE_MINUTES` default **5**, with a visible 30-second countdown and a "Rester" button (front, F4).
5. **Badge**: `POS_MANAGEMENT_BADGE` default **true**; the access is blocked after 5 refusals (B3). B5 (what a badge
   visit may not do without the password) is **not built**: `open-points.md`.
6. **During a visit the POS is unreachable**: the navbar's "POS" is "Retour à la caisse", "Déconnexion" is the return,
   the `meta.pos` routes are refused. A sale is never made under a visitor's name by accident.
7. `POST /cashier-session/{id}/close` without a permission check, and a token staying valid after its user is
   deactivated: noted in `open-points.md`, not fixed in this topic.
8. No worktree and no feature branch: built on `release/3.6.0` in the main folders; the events in a new store class;
   `ItemSelection.vue` and the locale files last.

Decided while building (Claude, to confirm or change):

- A visit token lives **four hours** (`JwtTokens.VISIT_MINUTES`). The screen ends a visit after the idle minutes; four
  hours only bounds a visit whose screen is gone.
- The cashier-role refusal and the deactivated-account refusal are said **only after the right password**; an unknown
  login and a wrong password are one answer.
- The off-for-cashiers refusal comes **first**, before any check: on a store that keeps the default, a cashier's token
  cannot be used to test passwords through this endpoint.
- A visitor without a role is refused (`POS_ACCESS_NO_ROLE`); the host himself without a role still gets his own
  return, as his login would.
- The same-user answer in password mode gives a login's token, as the popup of before got from `POST /login` (fresh
  rights).
- B3, the badge mode. The host's own return by badge gives **no new token** (confirmed by Zein, 2026-12-04: a badge
  alone must not make a five-month token; he keeps his own). The body's field is `badgeCode`; the refusal of a badge
  body while `POS_MANAGEMENT_BADGE` is off is `POS_ACCESS_BADGE_NOT_ACCEPTED` (the prefix of the other codes). A badge
  unknown, revoked or expired has its own code each. No `badge_scan_log` row: its `functionality` is a till action.
- B3, the block. Counted: every refusal once a password or a badge was tested (a cashier's badge and an account
  without a role included); the refusals before are not. The 5th in a row blocks the address **5 minutes**
  (`PosAccessTries`); the calls during the block are 429 `POS_ACCESS_BLOCKED`, look nothing up and do not make it
  longer; a run ends at an access given or after 15 minutes without a refusal. In memory, per address: a restart
  gives the tries back.

## Steps

Back end:

| Step | What | State |
|---|---|---|
| B1 | The three General setup rows (store only), `posManagement` in `GET /config` | **built** 2026-12-04 |
| B2 | `POST /pos-access`, password mode: same user, visit token, coded refusals | **built** 2026-12-04 |
| B3 | Badge mode (`POS_MANAGEMENT_BADGE`), the block after 5 refusals | **built** 2026-12-04 |
| B4 | The events `POS_VISIT_STARTED`, `POS_VISIT_ENDED`, `POS_ACCESS_REFUSED` in a new store class; `ADMIN_RETURN_VERIFIED` relabelled; `POST /pos-access/end` | next |
| B5 | A badge visit asks the password before a sensitive change (users, roles, passwords) | **not built**: `open-points.md` |

Front (after the back end; `ItemSelection.vue` and the locale files last):

| Step | What |
|---|---|
| F1 | The identity module: the visit in `sessionStorage`, the token and the rights read through it |
| F2 | The popup "Accès à la gestion", password mode, replacing `TillAdminModal` |
| F3 | The visit: the strip, "Retour à la caisse", the route guard, the navbar |
| F4 | The automatic return: the idle minutes, the 30-second countdown, "Rester" |
| F5 | The badge mode, the mode remembered per POS machine |
| F6 | The three fields on the General setup page, their labels (`AdminLabels` through `admin-labels-check.mjs`), the `serverErrors.*` texts in fr, en and ar, the user guide |

## To remember for the next steps

- **B4**: the password refusals of `/pos-access` are still written as the login's (`AccessEvents.loginRefused`, counted
  by `LoginTries` for `LOGIN_REFUSED_REPEATED`) beside B3's own count (`PosAccessTries`): B4's events replace them.
- **B4**: until then a visit that starts leaves only a server log line, as a refusal by badge and a block; the
  wrong-password event says "(retour à l'administration)" for a visit attempt too. The claims `visit`, `host`, `via`
  of the token are there for B4.
- **B4**: the server does not refuse a sale made with a visit token (decision 6 is the front's). If it must, the
  claim `visit` is what the store's sale endpoints would read.
- **F1**: `/pos-access` is called with the host's token even during a visit's retry; the front never sends a visit
  token to it.
- **F6**: the three rows have no label in `AdminLabels` until the page shows them.
