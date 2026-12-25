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
   deactivated: noted, not fixed in this topic. Both solved in 3.12.0 (`modules/sign-in.md`).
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
- B4, the events. A fourth code, `POS_ACCESS_BLOCKED` (Alert), beside `POS_ACCESS_REFUSED` (Notable): a code has one
  importance, so the Alert of a block needs its own. Since B4 `/pos-access` writes no `LOGIN_REFUSED`: every refusal
  is its own event, and the journal names the user whose login or badge it is (the answer never does). The two
  refusals that are not counted but say the store does not open this way (off for cashiers, badge not accepted) are
  events too; a body that is not well made is not. The session of these events is the host's (the cashier's), the
  user is the visitor. `ADMIN_RETURN_VERIFIED` keeps its code and is labelled "Accès à la gestion", for the old popup
  too.
- B4, `POST /pos-access/end`: called with the visit's token, which says who, from whose POS, how and since when (a
  claim `since`, not `iat`); the body gives only the reason (`MANUAL`, `IDLE`, `EXPIRED`, `REOPENED`). It writes the
  event and ends nothing on the server: the token is accepted until its four hours (`open-points.md`). A token that
  is not a visit's: 400 `POS_ACCESS_NOT_A_VISIT`.
- F1, the identity module `src/auth/identity.js` (`modules/pos-management-access.md`, "The front"). A stored visit
  counts only on top of its host's login: a sign-out or another user's sign-in ends it without anyone removing it. The
  reads never write; `visitState` says `EXPIRED` or `IDLE` and the screens decide. `getUserData` and the axios token
  are the active user's (the visitor's during a visit), `isUserLoggedIn` and the cart's owner the signed-in user's.
  The event queue is sent with the signed-in user's token also during a visit (the machine's queue; each event names
  its own user, the server keeps the sender apart). The visitor's rights are the answer's `permissions`, built into
  abilities as `Login.vue` does.

## Steps

Back end:

| Step | What | State |
|---|---|---|
| B1 | The three General setup rows (store only), `posManagement` in `GET /config` | **built** 2026-12-04 |
| B2 | `POST /pos-access`, password mode: same user, visit token, coded refusals | **built** 2026-12-04 |
| B3 | Badge mode (`POS_MANAGEMENT_BADGE`), the block after 5 refusals | **built** 2026-12-04 |
| B4 | The events `POS_VISIT_STARTED`, `POS_VISIT_ENDED`, `POS_ACCESS_REFUSED`, `POS_ACCESS_BLOCKED` in a new store class (`PosAccessEvents`); `ADMIN_RETURN_VERIFIED` relabelled; `POST /pos-access/end` | **built** 2026-12-05 |
| B5 | A badge visit asks the password before a sensitive change (users, roles, passwords) | **not built**: `open-points.md` |

Front (after the back end; `ItemSelection.vue` and the locale files last):

| Step | What | State |
|---|---|---|
| F1 | The identity module: the visit in `sessionStorage`, the token and the rights read through it | **built** 2026-12-05 (`src/auth/identity.js`, `tools/pos-visit-check.mjs`; no visible change) |
| F2 | The popup "Accès à la gestion", password mode, replacing `TillAdminModal`; the bare end of a visit ("POS" and "Déconnexion" during a visit) | **built** 2026-12-05 (no screen test yet) |
| F3 | The visit: the strip, "Retour à la caisse", the route guard, the navbar | **built** 2026-12-05 (screen test of F2 and F3 together, next) |
| F4 | The automatic return: the idle minutes, the 30-second countdown, "Rester"; the token's end; the cashier's ticket kept for a reload | **built** 2026-12-05 (screen test with F2 and F3, next) |
| F5 | The badge mode, the mode remembered per POS machine | **built** 2026-12-05 (screen test with F2 to F4, next; test data below) |
| F6 | The three fields on the General setup page, their labels (`AdminLabels` through `admin-labels-check.mjs`), the countdown's unsaved-work warning, the user guide (the `serverErrors.*` texts came at F2) | **built** 2026-12-05 (screen test: "To test in Chrome" below) |

## To remember for the next steps

- **F1 to F4, `POST /pos-access/end`**: the front calls it **with the visit's token**, then forgets the visit. The
  reasons: `MANUAL` ("Retour à la caisse", "Déconnexion"), `IDLE` (the countdown ran out), `EXPIRED` (a timer a little
  before the answer's `expiresAt`: past it the token is refused and the end cannot be said), `REOPENED` (a visit found
  in the tab at a reload **after its time**: its idle minutes or its token's end passed; Zein, 2026-12-05: a reload
  within the idle minutes continues the visit). A failure of this call never keeps the POS from going back.
- **F2, F5**: the same-user answer by badge has `token: null`: the front keeps the host's token and only leaves the
  till mode. A counted refusal may carry `blocked: true` and `minutes`; 429 `POS_ACCESS_BLOCKED` carries `minutes`.
- **Front, the locale files**: done at F2 (Zein, 2026-12-05): the five event labels and the `serverErrors.*` of every
  refusal code. F6 adds the General setup fields' texts.
- The server does not refuse a sale made with a visit token (decision 6 is the front's). If it must, the claim
  `visit` is what the store's sale endpoints would read (`JwtTokens.visitOf`).
- **F2**: `/pos-access` is called with the host's token (`signedInToken()`, not the axios default, which is the
  active token) even during a visit's retry; the front never sends a visit token to it. A visit starts with
  `startVisit(answer)` then `ability.update(visit.user.abilities)`; the same user's answer is no visit (`startVisit`
  gives null): the return of before (a login's token by password, none by badge).
- **F3, F4, the end of a visit** (F4: in `finishReturn`, called by the router's guard): `endVisit()` gives the record, `POST /pos-access/end` goes with its `token` (an
  explicit header: the axios default is the cashier's again once the record is gone), then `ability.update` with the
  signed-in user's abilities. Never `tillLogout`, `tillSignIn` or `pos/dropCart`: a visit is not a user change, the
  cashier's cart stays (`tools/pos-visit-check.mjs`, `event-log.md` "The cart at a user change").
- **A reload during a visit, decided** (Zein, 2026-12-05): the visit goes on while its idle minutes have not run out
  (the record survives the reload of its tab; `visitState` at the start); found after its time, it is ended with
  `REOPENED` (F4 builds the start's check). A duplicated tab copies the visit: `open-points.md`, no work now.
- **F2, built with the bare end** (Zein, 2026-12-05): without it the only way out of a visit was the navbar's
  "Déconnexion", which signs the cashier out and empties his cart. During a visit "POS" and "Déconnexion" call
  `returnToPos(router, 'MANUAL')` (`services/posVisit.js`). **F3** gives them their names ("Retour à la caisse"), adds
  the strip and refuses the `meta.pos` routes during a visit (today a visitor who types a till address reaches it),
  and the other logouts (`LicenseExpired`, `OpenSession`'s "Annuler et se déconnecter") during a visit.
- **F2's choices**: the popup's rules without a screen in `libs/pos-access.js` (node-tested); the mode remembered under
  `posAccessMode`; a non-cashier's own password sends an empty login (the server takes the signed-in user); the
  same-user answer stores the login under the signed-in login's spelling; the popup's styles unscoped under
  `.pos-access-modal`, the look of `TillAuthPopup` as it shows (its scoped `::v-deep` header rules never match).
- **F3, built** (Zein's five decisions, 2026-12-05): the strip under the navbar ("{name} ({role}) · visite sur la
  caisse de {cashier}", "Retour à la caisse"), the navbar's "POS" named "Retour à la caisse" during a visit, the till
  routes refused during a visit (to the admin home, no message), the licence page's and the session opening's logouts
  ending a visit. F3's choices: the visit made reactive (`visitNow` in `services/posVisit.js`, read again at each route
  change): F2's navbar read it once at its mount, and the navbar stays mounted from the till to the admin pages; the
  strip sticky under the navbar, the header gradient; the names in `<bdi>` for Arabic.
- **F4, built** (Zein's four decisions, 2026-12-05): (1) a reload during a visit puts the cashier's ticket back (way
  a: `sessionStorage`, the signed-in cashier's only, dropped at the return and every sign-out, no
  `CART_LOST_ON_RELOAD`; ready for a plain reload at the till behind `SNAPSHOT_AT_TILL`, off); (2) the idle return:
  clicks, keys, touches, scrolling, not mouse moves, the setting's minutes, a centred 30-second countdown with "Rester"
  and "Retour à la caisse", reason `IDLE`; (3) the token's end: the same countdown with its sentence, reason
  `EXPIRED`; (4) unsaved work: answered in `modules/pos-management-access.md` (F4), proposals not built.
- **F4's choices, for Zein's word**: (a) the return navigates first and the visit ends in the router's guard once the
  page left agreed (before, a page refusing to be left stayed under the cashier's identity); an automatic return
  passes `ConventionPage`'s and `TransferReceptionPage`'s leave guards; (b) the expiry fires 2 minutes before the
  token stops (its end said with it) and its popup has no "Rester"; (c) the token's end on the browser's clock (the
  token's life from the claim `since`); (d) while the countdown shows, only "Rester" keeps the visit; (e) "Retour à la
  caisse" in the popup is `MANUAL`; (f) a visit found over at the start is ended at once (`REOPENED`) after its ticket
  came back.
- **F5, built** (Zein's six decisions, 2026-12-05): the badge side read as TillAuthPopup reads a badge, the switch
  shown when the store accepts the badge and opening on the badge when nothing is remembered, a sentence for each badge
  refusal, the field ready again at once. `POS_MANAGEMENT_BADGE` was already `true` on `pos_store_b` (its default since
  B1): the install note's statement changes nothing where the default stayed. F5's choices: the switch remembers a
  mode on a choice too, not only on an access given (so since F2); a touch anywhere on the scan zone gives the field its focus back
  (the state says "Touchez ici" when it lost it); `BADGE_READY` is gone.
- **F6, built** (Zein's five decisions, 2026-12-05): the three rows in "Caisse et clôture" under "Gestion depuis la
  caisse", the idle minutes 1 to 60 (the page only), the warning on `ConventionPage` and `TransferReceptionPage` when
  they hold unsaved changes (simple on both: no page skipped), the guide `modules/pos-management-access-guide.md`
  (French), no properties line (the reference files unchanged). F6's choices: the tab "Caisse et clôture" rather than
  "Comportement POS" (the till's access and its badge authorisation sit there; the other tab is the till screen's
  look), a sub-heading for the three; the warning read from the page's `hasUnsavedChanges()` (no registry).

## The topic, closed (2026-12-05)

**Built**: B1 to B4 (back end), F1 to F6 (front), all pushed on `release/3.6.0`. Back end: the three `general_setup`
rows, `posManagement` in `/config`, `POST /pos-access` by password and by badge with its coded refusals and the block
after 5 refusals, the visit token, `POST /pos-access/end`, the events. Front: the identity module, the "Gestion" button
and the "Accès à la gestion" popup (badge and password), the visit's strip and return, the route guard, the automatic
return (idle, the token's end, a reload after its time) with its countdown, the cashier's ticket kept for a reload, the
settings on the General setup page. What it does: `modules/pos-management-access.md`; for the users, in French:
`modules/pos-management-access-guide.md`. Before deployment: the back end's `CHANGELOG.md`.

**Not built, by decision**: B5 (a badge visit and the sensitive changes); the save before the expiry; the till's ticket
kept at a plain reload outside a visit (`SNAPSHOT_AT_TILL`, ready, off).

**Open points** (`open-points.md`): a badge visit and the sensitive changes (B5); a duplicated tab copies the visit; a
list's column layout saved after the visit's end; a visit token accepted after the visit's end (and a sale with a
visit token not refused by the server); (decision 7, the session closed by its id and the token of a deactivated user: solved in 3.12.0,
`modules/sign-in.md`). Also: the idle minutes' range is checked by the page only.

## To test in Chrome (F2 to F6)

Store B (`pos_store_b`, port 555, its front on 8082), the users of "Test notes" below; the cashier `cashier` signed in
on the till, a session open, a ticket with lines, a customer and (if used) a table. Each language once (fr, en, ar:
right to left). In the Journal des événements after each part: the events said.

1. **The button (F2)**: the cashier sees "Gestion" (`POS_MANAGEMENT_FOR_CASHIERS` on); off on the General setup page
   and the till reloaded: no button for him; a responsible signed in sees it whatever the row.
2. **Password (F2)**: the switch on "Mot de passe": a wrong password, then `f5.responsable`'s: a visit, the admin home.
   Signed in as `responsible` in till mode: his own password gives his pages back (no visit, the ticket kept).
3. **Badge (F5)**: a fresh POS machine (no `posAccessMode`): the popup opens on "Badge", the zone ready. Type each code
   of the test notes and Enter: `F5RESP-4821` a visit; `F5REVOQUE-3307` revoked; `F5EXPIRE-5914` expired;
   `F5INACTIF-6158` account deactivated; `F5CAISSIER-7462` cashier role; an unknown code. Each sentence shows, the
   field is empty and ready at once. Click outside the field: "Touchez ici…", touch the zone: ready again. The fifth
   refusal in a row: blocked, "Réessayez à {time}"; a password try during the block: blocked too. Signed in as
   `f5.responsable`, his own badge: his pages, no visit. `POS_MANAGEMENT_BADGE` off: no switch, password only. The mode
   chosen is the one the next opening shows.
4. **The visit (F3)**: the strip on every admin page, names right in Arabic; the navbar's "POS" says "Retour à la
   caisse"; a till address typed: the admin home; "Retour à la caisse", "Déconnexion", the licence page's and the
   session opening's logouts: the till comes back, the ticket, customer and table as left, no password, the cashier
   still signed in. Something saved during the visit is under the visitor's name.
5. **The automatic return (F4)**: idle minutes set to 1: after 30 s without a click, key, touch or scroll (a mouse
   move does not count), "Toujours là ?" with 30 s; "Rester" goes on; at zero the till (event: IDLE). A reload during
   the visit: the visit goes on, the cashier's ticket is back, no "panier perdu" event; a reload after the idle time:
   the till at once (REOPENED). The expiry (4 h): not to wait for; set the visit's `endsAt` in sessionStorage
   (`posVisit`) to 3 minutes ahead: "Fin de la visite", no "Rester", at zero the till (EXPIRED).
6. **The unsaved-work warning (F6)**: a convention's form changed, not saved, then the countdown: the warning; saved:
   none. A transfer reception with a scan on its way (the network slowed in the browser): the warning. Another page:
   none. At zero the page is left without its own question.
7. **The settings (F6)**: "Caisse et clôture" › "Gestion depuis la caisse": the three rows, their helps; idle minutes
   0, 61, 2.5: refused with the range sentence; 3: saved, the next visit's countdown after 2.5 min; the Journal names
   the change "Caisse et clôture › …". A head office: no such rows.

## Test notes (dev data)

`pos_store_b` (store B, port 555), made 2026-12-05 for F5's screen test (Zein: no backup, on the database directly).
`POS_MANAGEMENT_FOR_CASHIERS` and `POS_MANAGEMENT_BADGE` are `true`, idle minutes 5. The users below are marked
`created_by = 'test-f5'`; their password is the one of the seeded user of the same role (`responsible` for the four
responsibles, `cashier` for the cashier: `ZZDataInitializer.initUsers`, the hash copied).

| Login | Role | Account | Badge code | Badge | What a scan in "Gestion" answers |
|---|---|---|---|---|---|
| `f5.responsable` | Responsable | active | `F5RESP-4821` | valid until 2031-12-31 | a visit (host: the cashier signed in); signed in himself: the same user, his admin pages |
| `f5.revoque` | Responsable | active | `F5REVOQUE-3307` | revoked | `POS_ACCESS_BADGE_REVOKED` |
| `f5.expire` | Responsable | active | `F5EXPIRE-5914` | past its date (2026-11-30) | `POS_ACCESS_BADGE_EXPIRED` |
| `f5.inactif` | Responsable | deactivated | `F5INACTIF-6158` | valid | `POS_ACCESS_ACCOUNT_INACTIVE` |
| `f5.caissier` | Caissier | active | `F5CAISSIER-7462` | valid | `POS_ACCESS_CASHIER_ROLE` |

Any other code: `POS_ACCESS_BADGE_UNKNOWN`. Five refused scans in a row from one POS block it 5 minutes
(`POS_ACCESS_BLOCKED`, password included). The badge not accepted: set `POS_MANAGEMENT_BADGE` to `false` (no
switch; a badge body is refused with `POS_ACCESS_BADGE_NOT_ACCEPTED`, which no screen sends). To remove the data:
`DELETE FROM user_account WHERE created_by = 'test-f5'` once no row refers to them (events, sessions).
