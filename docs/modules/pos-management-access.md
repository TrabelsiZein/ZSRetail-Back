# "Gestion" from a POS machine (3.6.0)

A responsible reaches the admin pages from a POS machine without closing the cashier's work: the till's button
"Gestion" (the "Admin" button of before) asks who enters, by password or by badge. Who enters is either the POS
machine's own user (the "Retour à l'administration" of before 3.6.0) or someone else: a **visit**, during which
everything is done and recorded under the visitor's name, the cashier's login and session staying as they are; the
POS comes back to the cashier at the end of the visit.

A store only: a head office has no till. The decisions, the steps and what is still to build:
`roadmap/pos-management-access.md`.

**Built (the topic is complete; B5 is not built, by decision):** B1 the three settings and the `/config` field, B2
`POST /pos-access` in password mode, B3 its badge mode and the block after 5 refusals, B4 the events and
`POST /pos-access/end`. Front F1: the identity module (`src/auth/identity.js`). Front F2: the "Gestion" button and
the "Accès à la gestion" popup in password mode, the visit's start, and its bare end ("POS" and "Déconnexion" during a
visit). Front F3: the visit's strip and "Retour à la caisse", the route guard, every logout of a visit its end. Front
F4: the automatic return (idle, the token's end, a visit found at a reload) and the cashier's ticket kept for a reload.
Front F5: the badge mode of the popup and the "Badge | Mot de passe" switch. Front F6: the three settings on the General
setup page, the countdown's unsaved-work warning, the event labels of the settings. The user's guide, in French:
`pos-management-access-guide.md`. Not screen-tested yet: the list "To test in Chrome" of the roadmap.

## Words

| Word | Meaning |
|---|---|
| host | The user the POS machine is logged as: the cashier, or a user who is not a cashier and works in till mode |
| visitor | Who enters the admin pages from that POS machine and is not the host |
| visit | The time the visitor spends in the admin pages; it has its own token, kept beside the host's login |
| cashier role | A role with `app_role.is_pos_role` true (the rule of the login and of the front's `isPosRole`) |

## The three settings (B1)

Three rows of `general_setup`, created by `ZZDataInitializer.ensureAllGeneralSetupConfigs()` at the start of a
**store** (with or without an ERP, linked to a head office or not), never on a head office; an existing row is never
touched. Constants and reading: `core.posaccess.PosManagementSettings` (one reading for `/config` and `/pos-access`).

| Code | Type | Default | Meaning | Read as |
|---|---|---|---|---|
| `POS_MANAGEMENT_FOR_CASHIERS` | BOOLEAN | `false` | The "Gestion" button is shown to a cashier too, so that a responsible enters from a cashier's POS. `false`: the button of before, only for a user who is not a cashier | on only for `true` (any case); anything else or the row absent: off |
| `POS_MANAGEMENT_BADGE` | BOOLEAN | `true` | A badge alone opens the access; `false`: the password only | off only for `false`; anything else or the row absent: on |
| `POS_MANAGEMENT_IDLE_MINUTES` | NUMBER | `5` | Minutes without activity before a visit gives the POS back to its cashier (the front shows a 30-second countdown with "Rester": step F4) | a positive whole number; anything else or the row absent: 5 |

With the defaults an existing store changes nothing: no cashier sees the button, so no visit can start from a
cashier's POS until an administrator turns `POS_MANAGEMENT_FOR_CASHIERS` on.

The General setup page shows them since F6 (below). No line of the properties files is read for this topic: the two
reference files of `docs/config/` do not change.

### `GET /config`: `posManagement`

`AppConfigDTO.posManagement` (`PosManagementConfigDTO`), last field of the answer:

```json
"posManagement": { "forCashiers": false, "badge": true, "idleMinutes": 5 }
```

`null` on a head office. `/config` is public, so the front knows before the login whether the button exists for a
cashier. Without `posManagement` (a failed `/config`) a cashier has no "Gestion" button; a user who is not a
cashier keeps it (`libs/pos-access.js`). Front and back end go together: the popup calls `/pos-access` only.

## `POST /pos-access` (B2: password mode, B3: badge mode)

Store only (`store.posaccess`: `PosAccessAPI`, `PosAccessService`, `PosAccessTries`, `PosAccessRefusal`,
`PosAccessRequest`, `PosAccessAnswer`). **Not public**: it is called with the host's token (without a token, or with
a token refused, 401 since test round 2: "A refused token" below). The server decides whether the access is the host's own return or a visit; the front never
chooses.

Request body (never logged; `PosAccessRequest` has no `toString`), one of:

```json
{ "mode": "PASSWORD", "username": "resp", "password": "…" }
{ "mode": "BADGE", "badgeCode": "…" }
```

`username` absent or blank: the host himself. The login and the badge code are trimmed; the password is taken as
typed. In badge mode `username` and `password` are not read.

### The rules, in order

1. The host is read from the token (`CurrentUserProvider`). His account deleted since his login:
   `POS_ACCESS_HOST_UNKNOWN`.
2. The host has a cashier role and `POS_MANAGEMENT_FOR_CASHIERS` is not on: `POS_MANAGEMENT_OFF_FOR_CASHIERS`,
   **before anything is checked** (no user is looked up, no password or badge is tested).
3. `mode` must be `PASSWORD` or `BADGE` (any case): else `POS_ACCESS_MODE_INVALID`.
4. `BADGE` while `POS_MANAGEMENT_BADGE` is off: `POS_ACCESS_BADGE_NOT_ACCEPTED`, the badge not looked up.
5. No password (password mode): `POS_ACCESS_PASSWORD_REQUIRED`; no badge code (badge mode):
   `POS_ACCESS_BADGE_REQUIRED`.
6. The request's address is blocked (below): `POS_ACCESS_BLOCKED`, **nothing is looked up or tested**.
7. Who enters.
   - By password: the login given, or the host. A login that is nobody's, a user without a stored password and a
     wrong password get the same answer, `POS_ACCESS_WRONG_CREDENTIALS`, after one BCrypt check each (the same time
     to answer): a login cannot be tested.
   - By badge: the badge's owner (`user_account.badge_code`). A badge that is nobody's → `POS_ACCESS_BADGE_UNKNOWN`;
     revoked (`badge_revoked`) → `POS_ACCESS_BADGE_REVOKED`; past its date (`badge_expiration_date`, the server's
     local time) → `POS_ACCESS_BADGE_EXPIRED`. The rules of a badge scan at the till (`BadgeService`), without its
     scan log: `badge_scan_log` records till actions, this is not one.
8. **Only after the right password or a valid badge:** a deactivated account (`active` not true) →
   `POS_ACCESS_ACCOUNT_INACTIVE`; a cashier role → `POS_ACCESS_CASHIER_ROLE` (the host himself included: a cashier
   has no admin pages; a cashier's badge is told so only once it is a valid badge).
9. Who enters is the host (same `id`): **the return of before**. Answer `sameUser: true` and the login's fields.
   By password: a login's token (`signin.hours`, as `POST /login`). **By badge: `token` is `null`**, the host keeps the
   token he holds (a badge alone never makes a login's token here). The event `ADMIN_RETURN_VERIFIED` in both modes.
10. Someone else: he must have a role (else `POS_ACCESS_NO_ROLE`: no page to open). **A visit**: answer
    `sameUser: false`, the visitor's fields, a visit token and the visit's terms.

### The block after five refusals (B3)

3.9.0: the identification itself is `PosIdentification`, shared with the taking of the drawer (`cashier-change.md`), which
counts its own refusals.

`PosAccessTries` counts the refusals **per address** (the POS machine: `request.getRemoteAddr()`), password and badge
tries together, in the store's memory (a restart forgets the counts and the blocks).

- **Counted**: every refusal from rule 7 on, once a password or a badge was tested: wrong credentials, a badge unknown,
  revoked or expired, a deactivated account, a cashier role, no role. **Not counted**: the refusals before (off for
  cashiers, mode, badge not accepted, missing password or badge, host unknown): nothing was tried.
- The **5th** refusal in a row (`PosAccessTries.BLOCK_AFTER`) blocks the address for **5 minutes** (`BLOCK_FOR`). It
  keeps its own code and status, with three more params: `blocked: true`, `minutes: 5`, `seconds: 300`.
- While blocked, every call from the address is answered **429** `POS_ACCESS_BLOCKED` with `minutes` (what is left,
  rounded up) and `seconds` (what is left, exact to the second; test round of 2026-12-05). Nothing is looked up, the
  call is not counted and the block does not grow: **the block ends 5 minutes after the 5th refusal, whatever is tried
  meanwhile**. After the block the count starts again from zero.
- `GET /pos-access/block` (test round of 2026-12-05) answers `{blocked, seconds, minutes}` for the calling address
  (0 when it is not blocked): a read only, nothing counted, no event. The popup reads it when it opens.
- An access given (the host's return or a visit) ends the run; so does a quarter of an hour without a refusal
  (`RUN_ENDS_AFTER`).
- Each refusal is one WARN line of the server log (the address, the host, the mode, the code, its rank in the run),
  never the password, the login typed or the badge's code, and one event (below).
- The table is bounded (`MAX_RUNS`, 10,000 addresses: past it the ended runs leave, then all).

Behind a reverse proxy every POS machine would have the proxy's address and the count would be the store's, not the
POS machine's: a reverse proxy in front of Tomcat is not supported (`pos-machines.md`).

### The answer (200)

```json
{
  "sameUser": false,
  "token": "…",
  "username": "resp", "fullName": "Rim Responsable",
  "permissions": ["read:home", "…"],
  "appRoleId": 2, "appRoleName": "RESPONSIBLE", "appRoleLabel": "Responsable", "isPosRole": false,
  "visit": { "host": "caissier1", "via": "PASSWORD", "expiresAt": 1800000000000, "idleMinutes": 5 }
}
```

The user's fields are those of `POST /login` plus `username`, so that the front stores them as it stores a login.
`visit` is `null` when `sameUser` is true. `token` is `null` when `sameUser` is true by badge (rule 9): the front
keeps the host's token. `via`: `PASSWORD` or `BADGE`. `expiresAt`: milliseconds since 1970 (UTC); `idleMinutes`: the
setting as it applies now.

### Refusals

`{ "error": "<English text>", "code": "<CODE>", "params": { … } }` (`CodedRefusal`; the front shows
`serverErrors.<code>`). **Never 401**: the front reads a 401 as "the login is over" and takes the POS machine to the
login page ("A refused token" below); a 401 here only ever comes from the security filter (the host's token refused).

| Code | Status | Params | When |
|---|---|---|---|
| `POS_ACCESS_HOST_UNKNOWN` | 403 | | The host's account no longer exists |
| `POS_MANAGEMENT_OFF_FOR_CASHIERS` | 403 | | A cashier's POS, the setting not on |
| `POS_ACCESS_MODE_INVALID` | 400 | `mode` | The mode is not `PASSWORD` or `BADGE` |
| `POS_ACCESS_BADGE_NOT_ACCEPTED` | 403 | | Badge mode while `POS_MANAGEMENT_BADGE` is off |
| `POS_ACCESS_PASSWORD_REQUIRED` | 400 | | Password mode, no password |
| `POS_ACCESS_BADGE_REQUIRED` | 400 | | Badge mode, no badge code |
| `POS_ACCESS_BLOCKED` | 429 | `minutes`, `seconds` (left) | The address is blocked after 5 refusals in a row |
| `POS_ACCESS_WRONG_CREDENTIALS` | 403 | | Unknown login or wrong password (one answer) · counted |
| `POS_ACCESS_BADGE_UNKNOWN` | 403 | | The badge is nobody's · counted |
| `POS_ACCESS_BADGE_REVOKED` | 403 | | The badge was revoked · counted |
| `POS_ACCESS_BADGE_EXPIRED` | 403 | | The badge is past its date · counted |
| `POS_ACCESS_ACCOUNT_INACTIVE` | 403 | | Right password or valid badge, the account is deactivated · counted |
| `POS_ACCESS_CASHIER_ROLE` | 403 | `role` (the role's label) | Right password or valid badge, a cashier role · counted |
| `POS_ACCESS_NO_ROLE` | 403 | | Right password or valid badge, a visitor without a role · counted |
| `POS_ACCESS_NOT_A_VISIT` | 400 | | `POST /pos-access/end` only: the call is not made with a visit's token |

A counted refusal that is the 5th of its run also carries `blocked: true`, `minutes` and `seconds` (the block's
length): the front can say at once that the access is blocked.

## `POST /pos-access/end` (B4)

The visit is over, the POS goes back to its user. Called **with the visit's token** (the front sends it one last
time, then forgets it), body:

```json
{ "reason": "MANUAL" }
```

| `reason` | When the front sends it |
|---|---|
| `MANUAL` | The visitor chose "Retour à la caisse" (or "Déconnexion", which is the return during a visit) |
| `IDLE` | The idle minutes passed and nobody chose "Rester" |
| `EXPIRED` | The visit reached its four hours (the front ends it 2 minutes before its token stops, F4) |
| `REOPENED` | The page was opened again with a visit left in the tab: it is ended, not resumed |

Absent or anything else is kept as `UNKNOWN`, never as typed. **204**, no body. Who the visitor and the host are, how
he entered and since when come from the token (`JwtTokens.visitOf`), never from the body.

- It writes the event `POS_VISIT_ENDED`, nothing else. **The server keeps no list of visits**: the token is still
  accepted until its four hours (`roadmap/open-points.md`); the front must forget it.
- Called with a token that is not a visit's (the host's own): **400** `POS_ACCESS_NOT_A_VISIT`, no event. A visit
  token past its end never reaches the endpoint (401 from the filter; 403 before test round 2): such a visit has no `POS_VISIT_ENDED`, and
  its start event bounds it (four hours at most).
- Two calls for one visit write two events (nothing remembers the first).

## The visit token

`core.security.JwtTokens` signs both tokens (the login's is the one of before: `JWTAuthenticationFilter` now asks it).
A visit token is an ordinary token for `JWTAuthorizationFilter`: its **subject is the visitor**, so every call made
with it is the visitor's (`CurrentUserProvider`: the user of the rows written, the rights an endpoint checks, the
events). It differs by:

- its life: `JwtTokens.VISIT_MINUTES`, **four hours** (the login's: `signin.hours`, renewed while they work, `sign-in.md`). The screen ends a visit long
  before (the idle minutes); four hours is the limit when the screen does not (a browser closed during a visit). Past
  it the token is refused with 401, as any expired token (403 before test round 2);
- four claims: `visit` (true), `host` (the host's login), `via` (`PASSWORD` or `BADGE`), `since` (when it started,
  milliseconds since 1970; not the standard `iat`, which a verifier checks against its clock: a visit must not be
  refused because the server's clock was set back a second). `JwtTokens.visitOf(<Authorization header>)` reads them
  back (null for anything that is not a valid visit token); `POST /pos-access/end` is its one reader today.

## A refused token: 401 (test round 2, 2026-12-05)

Before, every token the server refused answered **403**, the same status as a signed-in user without the right: an
expired token (`JWTAuthorizationFilter`, an empty body) or none at all (Spring's default entry point, its JSON error
body). The front did nothing of it: the POS stayed on screen with every call refused (the fallback payment methods,
the cart promotion missing from the total, "Failed to load item families").

- **Back end**: `JWTAuthorizationFilter` answers a token it cannot verify (expired, bad signature, not a JWT: a login's
  or a visit's) with **401**; `SecurityConfig.NO_TOKEN`, the entry point, answers a protected path called without a
  token with **401** (the JSON error body of before). **403 stays for a signed-in user without the right** (said by
  the endpoints), and for the coded refusals of `/pos-access`. The login's own refusal (a wrong password) is still
  403 (`JWTAuthenticationFilter`). The `/ho/**` chain (a store's key) is unchanged. Tests: `TokenRefusalTest`,
  `JwtTokensTest.anEndedVisitTokenIsRefused`.
- **Front** (`libs/token-refused.js` says what a 401 means, `services/tokenRefused.js` acts on it; called by the axios
  interceptor of `@core/auth/jwt/jwtService.js`, whose template token refresh, never served by this back end, is gone,
  and by `askPosAccess`, `askPosBlock`):
  - the token refused is **the visit's**: the visit ends as at its expiry (`returnToPos(router, 'EXPIRED')`); the
    cashier stays signed in;
  - the token refused is **the signed-in user's**: its token and data leave `localStorage` (no `POST /logout`: its
    token is refused), a visit on top of it ends, and the app goes to the login page **without a reload**. The cart
    stays in memory and the rule of the login applies (`Login.vue`, `tillSignIn`): the same user signs in again and
    finds his cart; another user, the cart is logged `CART_LEFT_AT_LOGOUT` under the previous user and emptied;
  - nothing for the login request itself, a request sent without a token, or with a token no longer in use (an answer
    that comes after a new login). The request still fails: a screen's own message may show.
  - `POST /pos-access/end` and the event log's silent calls (`quietGet`, `postLogout`) keep their silence: the end of a
    visit already ended is not followed.

The host's own login is never replaced by a visit: the front keeps the visit beside it (decision 1 of the roadmap).

## The front: who is signed in, who is active (F1)

`src/auth/identity.js` is the one place that answers "who is the signed-in user" and "is this a visit". It imports
nothing (it cannot reach a cart, a logout or the store) and runs in node on given storages.

| Word | Where | Read by |
|---|---|---|
| **signed-in user** | `userData` and `accessToken` in `localStorage`, written by `Login.vue` (and `TillAdminModal` for the same user); a visit never writes them | `signedInUser`, `signedInLogin`, `signedInToken`, `isSignedIn`; `isUserLoggedIn`, the cart's owner (`store/pos` `noteCart`), the event log's `postLogout` and its queue's sender |
| **visit** | `posVisit` in `sessionStorage` (this tab): `{endsAt, token, host, via, since, expiresAt, idleMinutes, lastActivity, user}` (`endsAt`, F4: when its token stops, on this browser's clock), `user` in the shape of `Login.vue`'s `userData` (abilities built from `permissions` as at the login) | `currentVisit`, `isVisit`, `visitState` |
| **active user** | the visitor during a visit, else the signed-in user | `activeUser`, `activeToken`; `getUserData`, the axios token (`useJwt` `getToken`), the abilities read at start (`libs/acl/ability.js`), the event log's silent GET |

- A stored visit counts **only on top of its host's login** (`host` = the signed-in login, case and spaces ignored):
  a record left in the tab under another login, or with nobody signed in, is no visit, so a sign-out or another
  user's sign-in ends it without anyone removing it.
- `startVisit(answer)` keeps the record of a `/pos-access` answer that is a visit (not `sameUser`, a token, the terms),
  only when its host is the signed-in user; `noteVisitActivity()` moves `lastActivity`; `endVisit()` removes the record
  and returns it (its token is the one `POST /pos-access/end` needs). These three write `sessionStorage` only.
- The reads never write. `visitState(now)` says `over: 'EXPIRED'` (its `endsAt` reached) or `'IDLE'` (no
  activity for the idle minutes; 0: never) and acts on nothing: the screens (F3, F4) decide, call `/pos-access/end`,
  then `endVisit()` and give the cashier's abilities back (`ability.update`).
- `isTillMode()` is false during a visit (the visitor is in the admin pages; the cashier's till mode comes back with
  the return).
- **The cart at a user change** (`event-log.md`): the cart is the signed-in user's (`noteCart` writes
  `signedInLogin()`), and only a sign-out (`tillLogout`) or the sign-in of another user (`Login.vue`, `tillSignIn`)
  is a user change. A visit is not: its start, its activity and its end write `sessionStorage` only and never call
  `tillLogout`, `tillSignIn` or `pos/dropCart`; the visit's "Déconnexion" (F3) is its end, not a logout.
- The event queue is the machine's: sent with the signed-in user's token also during a visit (each event names its
  user; the server keeps the sender apart, `TillEventBatch`). A gesture's event takes the active user (`getUserData`).
- **A reload during a visit** (Zein, 2026-12-05): the visit goes on while its idle minutes have not run out (the record
  survives the reload of its tab; `visitState`); a visit found after its time is ended with `REOPENED` (F4). A
  duplicated tab copies the visit (`roadmap/open-points.md`).

## The front: the "Gestion" button and the popup (F2)

- **The button**: on the till (`ItemSelection.vue`, the actions' column) and on the session's opening
  (`OpenSession.vue`), where "Admin" was, the same gear icon: "Gestion", "Management", "الإدارة"
  (`pos.posAccess.button`). Shown to a user who is not a cashier (as before), and to a cashier when
  `posManagement.forCashiers` is true (`libs/pos-access.js` `managementButtonShown`; the store's getter
  `appConfig/posManagement`).
- **The popup** `components/pos/PosAccessPopup.vue` (`TillAdminModal.vue` is gone): large (`lg`), centred, 48 px
  fields and buttons, the title with the gear icon. Under it the switch "Badge | Mot de passe" (`posAccessMode` in
  localStorage: the mode last used on this POS machine), shown only when two modes are offered (F5: when the store
  accepts the badge). Its look is the badge popup's (`TillAuthPopup`) as it shows: the theme's
  header and footer, a light card, a red-edged alert; the styles unscoped under `.pos-access-modal` (the dialog
  renders in the body).
- **The password side**: a signed-in user who is not a cashier sees his name and role and the password field only,
  with "Un autre utilisateur ?" (then the login too, and "C'est moi, {name}" to go back); a cashier sees the login and
  the password. "Annuler" and "Entrer" (the primary one); Enter sends.
- **The call** (`services/posVisit.js` `askPosAccess`): `POST /pos-access` `{mode: "PASSWORD", username, password}`
  (an empty login: the signed-in user's own) with the signed-in user's token, on an axios instance of its own (no
  error popup, no refresh, no logout). **The same user** (`sameUser`): the return of before, his fresh token and
  rights stored as `Login.vue` stores them (same login: no cart rule), out of till mode, the admin home. **Someone
  else**: `startVisit(answer)`, the visitor's rights (`ability.update`), the admin home. Neither calls
  `tillLogout`, `tillSignIn` or `pos/dropCart`.
- **The refusals**, a full sentence in the popup: `serverErrors.<code>` for each code of `PosAccessRefusal` (fr, en,
  ar), never a code; no answer: "Le serveur ne répond pas…"; anything else: "L'accès n'a pas pu être vérifié…". A
  blocked POS (the 429, or the refusal that blocked it: `blocked: true`) says until when: "Trop d'essais refusés :
  l'accès à la gestion est bloqué sur cette caisse. Réessayez à {time}." (`pos.posAccess.blockedUntil`). Test round
  of 2026-12-05: {time} is the POS machine's clock plus the server's `seconds` (`libs/pos-access.js` `blockEndsAt`),
  rounded up to the minute (`retryTime`), so every refusal of one block, password or badge, shows the same end; the
  minutes rounded up and added to "now" at each try had made it drift by a minute. The popup reads
  `GET /pos-access/block` when it opens: a blocked POS says it at once, in both modes; while blocked the fields and
  "Entrer" are off ("Lecteur en pause" on the badge side), and they come back by themselves at the end. The password
  is emptied after a refusal.
- **No saved login** (test round of 2026-12-05): the password is typed in a text field masked by
  `-webkit-text-security: disc` where the browser supports it (`CSS.supports`; else a password field), the fields
  `autocomplete="off"` with the password managers' ignore marks: a browser offers its saved logins, and to save one,
  only around a field of type password, so the responsible's saved login is never filled on a cashier's POS. Copy and
  cut are off in the password field.
- **The bare end of a visit** (Zein, 2026-12-05, until F3 renames them): during a visit the navbar's "POS" (shown
  whatever the visitor's rights) and "Déconnexion" call `returnToPos(router, 'MANUAL')`: `endVisit()`, `POST
  /pos-access/end {reason}` with the visit's token (own axios instance, never waited for, a failure ignored), the
  signed-in user's rights back, his home (the till). Never `tillLogout`: the cashier stays signed in, his cart stays.
- **The event labels** in fr, en, ar: `ADMIN_RETURN_VERIFIED` "Accès à la gestion", `POS_VISIT_STARTED`,
  `POS_VISIT_ENDED`, `POS_ACCESS_REFUSED`, `POS_ACCESS_BLOCKED` (French as the server names them).

## The front: the visit on the admin pages (F3)

Zein's five decisions of 2026-12-05.

- **The strip** (`components/pos/PosVisitStrip.vue`, in `layouts/vertical/LayoutVertical.vue` above the pages and the
  licence banner): on every admin page during a visit, "{name} ({role}) · visite sur la caisse de {cashier}" (en
  "visiting the POS of", ar "زيارة على صندوق"; each name in a `<bdi>`, so a Latin name keeps its place in Arabic) and
  one 48 px button "Retour à la caisse" ("Back to the POS", "العودة إلى الصندوق"): `returnToPos(router, 'MANUAL')`, the
  end of F2. The admin pages' header gradient (`AdminPageHeader`), sticky under the navbar (`top: 4.45rem`), logical
  properties only (right to left in Arabic).
- **The navbar**: during a visit "POS" is labelled "Retour à la caisse" (shown whatever the visitor's rights);
  "Déconnexion" keeps its name and is the return (F2). The name and role shown follow the visit (the navbar stays
  mounted from the till to the admin pages: both use the vertical layout).
- **The POS layout** (test round of 2026-12-05): `LayoutVertical`'s `posLayout` (no navbar, no menu) is true on every
  POS route (`meta.pos`), whoever opens it, and on any page of a cashier role or of the till mode outside a visit; it
  reads the route, `visitNow` and the till mode, so it is computed again at each route change and each start or end of
  a visit. Before, a computed over the storages (which Vue does not watch) kept its first answer: the till drawn with
  the admin bar after a return, the strip without the navbar right after a visit's start.
- **The visit, reactive**: `services/posVisit.js` `visitNow` mirrors `currentVisit()` of `@/auth/identity` (the one
  source), read again by the start, the end and every route change (`refreshVisit()` in the layout's `$route`
  watcher).
- **The route guard** (`router/index.js`, after the till mode's rule, before the session check): during a visit a
  till route (`meta.pos`) goes to the visitor's home, the admin home (3.13.0: his landing page, the first page of his menu when he has
  not the right of the home, `docs/frontend.md`), without a message. A sale is never made under the
  visitor's name. "Retour à la caisse" ends the visit before it goes to the till. A page the visitor has no right on
  (test round 2) opens the admin home with a toast ("Page non autorisée", `pos.posVisit.noRightTitle`, `noRightText`),
  the strip with it, never the bare "You are not authorized" page, which has neither; the visit goes on.
- **Every logout during a visit is its end**: the navbar's "Déconnexion" (F2), the licence page's "Déconnexion"
  (`LicenseExpired.vue`) and the session opening's "Annuler et se déconnecter" (`OpenSession.vue`, a till route: only
  if the guard were passed). The till's own logout after a session's closing (`ItemSelection.vue`) is on a till route,
  never reached during a visit; `UserDropdown.vue` (the template's) is mounted by no layout.
- **The return touches nothing of the till**: the return (F4: `returnToPos`, `finishReturn`) dispatches no store action; the cashier's cart, held
  ticket, customer, table, session and till mode are as he left them (Vuex, in memory). No password to come back.
- **A reload during a visit** keeps the cashier's ticket since F4 (below).

## The front: the automatic return and the ticket kept for a reload (F4)

Zein's four decisions of 2026-12-05.

**The visit's clock** (`libs/visit-clock.js`, no import, node-tested; `components/pos/PosVisitWatch.vue` in `App.vue`,
every layout). Each second it reads the tab's visit and where it stands (`visitPhase`):

| Moment | What the screen does | Reason |
|---|---|---|
| No click, key, touch or scroll for the idle minutes less 30 s (`POS_MANAGEMENT_IDLE_MINUTES`, 5 by default; 0: never) | The countdown popup: "Toujours là ?", the sentence, 30 s counted down, a large "Rester" (64 px) and "Retour à la caisse" | |
| The countdown reaches 0 | The visit ends and the POS comes back | `IDLE` |
| 2 min 30 s before the visit token stops (four hours), **even while the visitor is active** | The same popup: "Fin de la visite", "La visite atteint sa durée maximale (4 h) : elle se termine et la caisse revient à {cashier}. Pour continuer, rouvrez « Gestion » depuis la caisse." No "Rester": the token cannot be made longer | |
| Its countdown reaches 0 (2 minutes before the token stops: its end is still said with it) | The visit ends | `EXPIRED` |
| The page starts with a visit already past its time (a reload) | The visit ends at once | `REOPENED` |
| "Retour à la caisse" in the popup | As the strip's button | `MANUAL` |

- **Activity**: clicks, keys, touches and scrolling on the page (capture listeners, passive), never a mouse move; written
  to the visit (`noteVisitActivity`) at most every 5 s. While the countdown shows, the page's activity does not count:
  only "Rester" keeps the visit. The idle return and the expiry share one popup; the nearer moment wins (the expiry on
  a tie: staying cannot push it back).
- **The token's end on this browser's clock**: `endsAt` = the start here plus the token's life (the answer's
  `expiresAt` less the token's claim `since`, both the server's; `@/auth/identity` `visitEndsAt`). A POS machine
  whose clock differs from the server's still ends the visit before its token stops.
- The popup: centred, no close by the backdrop or Esc, the cashier's name in a `<bdi>`, texts in fr, en and ar
  (`pos.posVisit.idleTitle`, `idleText`, `expiryTitle`, `expiryText`, `countdown`, `seconds`, `stay`).

**The return, reworked** (`services/posVisit.js`): `returnToPos(router, reason)` navigates to the till
(`pos-item-selection`); the router's guard ends the visit there (`finishReturn`: `endVisit()`, `POST /pos-access/end`
with the visit's token and the reason, the kept ticket dropped, the signed-in user's rights) **once the page left
agreed to go**. Before F4 the visit ended first: a page that refused to be left (below) then stayed on screen under the
cashier's identity. Now a page that keeps its unsaved work keeps the visit too (a manual return asks it, as any
navigation). An **automatic** return (`IDLE`, `EXPIRED`, `REOPENED`: `isAutomaticReturn()`) passes the two pages'
leave guards; if a navigation is in the way, the watch tries again after 5 s.

**The ticket kept for a reload** (`libs/till-snapshot.js`, node-tested; `services/tillSnapshot.js`; the store's
`pos/RESTORE_TICKET`):

- At a visit's start, and at each change of the pos store while it runs, the ticket is written to the tab's storage
  (`posTicketSnapshot` in `sessionStorage`): the cart lines and summary, the codes, the convention card and its
  limits, the held ticket, the customer, the table, the payments typed, the loyalty member (3.9.1) (`TICKET_FIELDS`); never the session (checked
  again on the way to the till) or the till mode. Its owner is the signed-in login.
- At the start of the page (`main.js`, before the lost-cart check): the signed-in user's own snapshot is put back
  (`RESTORE_TICKET`: no cart note, the cart's record kept), so **no `CART_LOST_ON_RELOAD`**; a snapshot of another
  login, or with nobody signed in, is dropped (the cart rule: the next user never finds the previous one's ticket).
- Dropped at the return (the ticket is in memory again) and at every sign-out (the router's guard, nobody signed in).
- **Ready for a plain reload at the till, not on**: the same code takes reason `TILL` when `SNAPSHOT_AT_TILL`
  (`libs/till-snapshot.js`) is true; today it is false (Zein, 2026-12-05), and a reload at the till loses the cart as
  before.

**Unsaved work when the automatic return fires** (Zein's question 4; what the code does today):

- **Most admin pages** (the lists, the cards, the edit popups, General setup, the items' and customers' cards…) have
  no leave guard: any navigation drops what is typed and not saved, popups included. The automatic return does the
  same. An active visitor never meets the idle return (each click, key or scroll moves it); the **expiry** can reach
  active work, with 30 s of warning, once in four hours.
- **`ConventionPage.vue`** asks before leaving a changed form (`beforeRouteLeave` `confirmLeave`, and the browser's
  `beforeunload`): a manual return asks; an automatic one goes without asking (decided here: the visit must end; the
  countdown said it), the changes are lost.
- **`TransferReceptionPage.vue`** refuses to be left while a scan is being sent or the reception is locked: a manual
  return is refused as before; an automatic one goes (every scan the server answered is saved; a scan still on its way
  may be lost: scan it again at the next visit).
- **`List.vue`** saves a changed column layout when it is left (`beforeDestroy`): after a return that call goes with
  the cashier's token (the visit has ended), so a visitor's column changes on the last list may be saved under the
  cashier or refused. Already so in F3; harmless, noted (`roadmap/open-points.md`).
- **Proposed, not built**: (1) the countdown says "unsaved changes will be lost" when the page has a leave guard
  (a page would declare it); (2) for the expiry, the popup's "Retour à la caisse" first saves what the page can save
  (ConventionPage's own save) — each needs its page's work, so they wait for a request.

## The front: the badge mode (F5)

Zein's decisions of 2026-12-05.

- **The switch** "Badge | Mot de passe" (48 px, at the popup's top) when the store accepts the badge
  (`POS_MANAGEMENT_BADGE`, `/config` `posManagement.badge`): it opens on the mode remembered on this POS machine
  (`posAccessMode` in localStorage, written at each choice and each access given), and **on the badge when nothing is
  remembered**. The badge off (or no `posManagement`): no switch, no badge side, the password alone
  (`libs/pos-access.js` `accessModes`, `initialMode`).
- **The badge side**: a large scan zone (240 px high, the whole of it a target): the card icon, "Scannez votre badge",
  its state ("Lecteur prêt : passez le badge." while the field has the focus, with a slow pulse; "Vérification du
  badge…" while the call runs; "Touchez ici, puis passez le badge." when the focus went elsewhere: a touch on the zone
  gives it back).
- **The reading is TillAuthPopup's**, no new method: a text field that has the focus, where the scanner (a keyboard
  wedge) types the code and Enter; the code hidden (`-webkit-text-security: disc`), no autofill. The field takes the
  focus when the popup opens and again after the modal's transition (150 ms), as TillAuthPopup's. "Entrer" sends a code
  typed by hand. Test round 2: the switch's buttons never take the focus from a click or a touch (`mousedown`
  prevented), and choosing "Badge" or a refusal gives the field the focus at once and again 150 ms later
  (`focusSoon`): a scan never goes to the tab. In the browsers without the masked text field, the password field is
  `autocomplete="new-password"`.
- **A badge scanned on the password side** (3.13.0) is a badge too, where the store accepts it. `badgeScanReader` of
  `libs/scan-keys.js` reads the keys before the fields: characters at most 30 ms apart, known to be a scan at the 4th (or at a
  fast Enter after 3). The fields go back to what they had (the first three characters may show for a few hundredths of a second),
  the whole code goes to `identify(badgeBody(code))`, never as a password. No Enter within 120 ms: a person, their keys go into the
  field. The side shown and the one remembered do not change; refused, the fields stay filled and the field in use has the
  focus again. The same in the drawer window (`DrawerIdentification.vue`) and on the login page (`BadgeSignIn.vue`,
  `besideFields`). `tools/badge-on-password-check.mjs`.
- **The call**: `POST /pos-access` `{mode: "BADGE", badgeCode}` (`badgeBody`: the code trimmed) with the signed-in
  user's token. The field is emptied as the call leaves: the code is kept nowhere. A visit starts as by password; **the
  host's own badge** is the same user (`sameUser: true`, no token): he keeps his own token and leaves the till mode for
  his admin pages, as the back end answers.
- **A refusal**: its full sentence in the popup (`serverErrors.<code>`, fr, en, ar): badge unknown, revoked, past its
  date, its owner's account deactivated, a cashier role (with the role's name), the badge not accepted by the store,
  the POS blocked (with "Réessayez à {time}"). The field is empty and focused at once: the next scan is read; its first
  character takes the sentence away. A badge refusal counts towards the block of 5 as a wrong password does (B3).
- The till's own key handlers (the bulk popup, the item card window) read keys only while their window is open: a
  scan in this popup reaches its field only.

## The front: the settings, the unsaved-work warning (F6)

Zein's decisions of 2026-12-05.

- **The General setup page** (`GeneralSetupManagement.vue`): the three rows in the tab **"Caisse et clôture"** (beside
  the badge authorisation's minutes, `TILL_GRANT_MAX_MINUTES`), under their own sub-heading **"Gestion depuis la
  caisse"** ("Management from the POS", "الإدارة من الصندوق"), shown only where the rows exist (a store):

| Row | Label (fr) | Help (fr) |
|---|---|---|
| `POS_MANAGEMENT_FOR_CASHIERS` | Bouton « Gestion » sur la caisse d'un caissier | Un responsable peut ouvrir la gestion depuis la caisse d'un caissier, avec son badge ou son mot de passe, sans déconnecter le caissier. Désactivé : le bouton « Gestion » n'apparaît pas pour un caissier. |
| `POS_MANAGEMENT_BADGE` | Entrer dans « Gestion » avec un badge | Un badge seul ouvre la gestion depuis la caisse. Désactivé : le mot de passe seulement. |
| `POS_MANAGEMENT_IDLE_MINUTES` | Retour automatique à la caisse après (minutes) | Sans aucune action pendant ce temps, la gestion se ferme et la caisse revient à son caissier, après un compte à rebours de 30 secondes. De 1 à 60 minutes. |

- **The idle minutes, 1 to 60** (`RANGES` of the page): the field's arrows keep to them (`SetupField`'s optional
  `min` and `max`; the other number fields keep 0 and no maximum) and the save refuses another value, the field named
  with "La valeur doit être un nombre entier de 1 à 60." (`rangeError`). 0 would never return; past 60 the token's four
  hours are the limit anyway. The server does not check the range (it reads a non-positive value as 5).
- After a save the page reads `/config` again (as for every row): this browser's till sees the change at once, another
  POS machine at its next reload.
- **The event labels** (`AdminLabels.java`, written by `admin-labels-check.mjs --write` from the page): a change of
  one of the rows is "Caisse et clôture › <its label>" in the Journal, as the other settings.
- **The countdown's unsaved-work warning** (`PosVisitWatch.vue`): during the 30 seconds, "Les modifications non
  enregistrées sur cette page seront perdues." (en, ar) when the page shown has some. A page says so by a method
  `hasUnsavedChanges()`, read from the route's own component at each second of the countdown: **`ConventionPage`**
  (its form differs from what was loaded, `dirty`) and **`TransferReceptionPage`** (scans still on their way,
  `pending > 0`; the scans the server answered are saved). No other page has the method, so no warning elsewhere (a
  page without a leave question loses its unsaved fields without one, as in F4). No save before the expiry (decided).

## Events

B4. Written by `store.posaccess.PosAccessEvents` (the event log: `event-log.md`), each at once (`writeNow`), in
French sentences as the other events. Subject type `LOGIN` for all. Since B4 `/pos-access` writes no `LOGIN_REFUSED`
any more: its refusals are its own.

| Code | Importance | Label | When | User | New value |
|---|---|---|---|---|---|
| `ADMIN_RETURN_VERIFIED` | Step | "Accès à la gestion" | The host's own return, by password or by badge | the host | |
| `POS_VISIT_STARTED` | Notable | "Visite de gestion commencée" | A visit starts | the visitor | `PASSWORD` or `BADGE` |
| `POS_VISIT_ENDED` | Step | "Visite de gestion terminée" | `POST /pos-access/end` | the visitor | `MANUAL`, `IDLE`, `EXPIRED`, `REOPENED`, `UNKNOWN` |
| `POS_ACCESS_REFUSED` | Notable | "Accès à la gestion refusé" | A refusal (below) | who was tried, when the login or the badge is his | the refusal's code |
| `POS_ACCESS_BLOCKED` | Alert | "Accès à la gestion bloqué" | The 5th refusal of a run, and each call refused during the block | as above; nobody during the block | the refusal's code (`POS_ACCESS_BLOCKED` during the block) |

- **`ADMIN_RETURN_VERIFIED` is relabelled** "Accès à la gestion" (was "Retour à l'administration"; the code stays, the
  rows of before keep their text). Its sentence: "Accès à la gestion — mot de passe vérifié pour {name}, depuis
  {address}." or "… badge vérifié …". The login request marked `TILL_ADMIN_RETURN` (the popup of before, until the
  front's F2 replaces it) writes the same code with the same wording.
- **A visit is the visitor's**: he is the event's user and subject. The **session** of the three visit events and of
  the refusals is the **host's open session** (the cashier's; none when the host has none), never the visitor's own on
  another POS (`StoreEventContext` does not fill it for these codes); the POS machine is found from the address as for
  every event. "Visite de gestion : {visitor} ({role}) entre par badge sur le poste de {host} (session {number}),
  depuis {address}." · "Fin de la visite de gestion de {visitor} sur le poste de {host} : retour automatique après
  inactivité, après 12 min, depuis {address}."
- **Which refusals are events**: every counted refusal (wrong credentials, a badge unknown, revoked or expired, a
  deactivated account, a cashier role, no role), each call refused during a block, and the two refusals that say the
  store does not open this way (`POS_MANAGEMENT_OFF_FOR_CASHIERS`, `POS_ACCESS_BADGE_NOT_ACCEPTED`: no screen of ours
  sends such a call; not counted, no group). **Not events**: a body that is not well made (mode, missing password or
  badge), a host whose account is gone, `POS_ACCESS_NOT_A_VISIT`.
- **Who a refusal names**: the user whose login or badge it is (the journal says more than the answer: "mot de passe
  incorrect pour {name}"); a login that is nobody's is "Identifiant inconnu", a badge that is nobody's "Badge
  inconnu", a call during a block "Accès bloqué" (nothing was looked up): no user. **Never written, in any column:**
  the password, the login typed when it is nobody's (it may be a password typed in the wrong field), a badge's code.
  A badge refusal of a known badge keeps its owner in `badge_owner_id`.
- **One line per run on the Journal page**: the refusals of one run from one address share a `group_key`
  (`"P" + address + "@" + the first refusal's time`, `PosAccessTries.Run.groupKey`), as the refused logins do. The
  sentence counts from the second: "2e refus de suite depuis ce poste."; the 5th: "5e refus de suite depuis ce poste :
  accès bloqué 5 min." with the count in the amount (`EventCode.AMOUNT_IS_COUNT`: shown as a number, never as money);
  during the block: "accès bloqué encore 4 min après 5 refus de suite".
- **The Alert has its own code** (`POS_ACCESS_BLOCKED`) because a code has one importance; it keeps the refusal's own
  reason in the new value.
- The event log off: nothing is written and nothing is looked up for it. An event that cannot be written is one WARN
  line and never changes the answer.

**On the Journal page** the action's name comes from the front's locale files when they know the code, else from the
server's label (`EventLogPage.codeLabel`). Since F2 the locale files name the five codes in fr, en and ar
(`ADMIN_RETURN_VERIFIED` "Accès à la gestion", "Access to management", "الدخول إلى الإدارة").

## Tests

- core: `PosManagementSettingsTest` (how each row is read, the descriptions fit the column),
  `ZZDataInitializerPosManagementTest` (the three rows on every kind of store, none on a head office, an existing row
  kept), `AppConfigAPITest.posManagement` (the field, its defaults, `null` on a head office; the key is last in the
  JSON), `JwtTokensTest` (the login's token unchanged, the visit's claims and four hours, the filter reads the visitor,
  an ended visit token is a 401, `visitOf` and what it refuses), `TokenRefusalTest` (test round 2: 401 for a login
  token expired, a token that does not verify, no token; a valid token goes on), `AccessEventsTest` (the relabelled sentence).
- store: `PosAccessServiceTest` (the password mode: every rule above, the order of the checks, its events, no 401;
  the end of a visit: the token's claims, the minutes, the reason, not a visit's token, someone gone; the log off or
  failing), `PosAccessBadgeTest` (the badge mode: a visit, the host's return without a token, each badge refusal, the
  cashier refusal only after a valid badge, the setting off, the block over both modes, what is counted and what is
  not, the events of each), `PosAccessTriesTest` (the 5th refusal blocks, the block ends, an access given ends the
  run, addresses apart, the bound), `PosAccessEventsTest` (in the style of `AccessEventsTest`: each event's code,
  importance, user, session, sentence; the run's group and count; nobody named for an unknown login or badge; off and
  failures), `PosAccessAPITest` (the answer's JSON, the two bodies, each refusal's status and body, the 429, `/end`),
  `StoreEventContextTest` (a visit's events never take the visitor's own session).
- front: `tools/pos-visit-check.mjs` (F1: the module on in-memory storages: nobody, the cashier, what an answer makes,
  a visit's start, activity and end leaving `localStorage` and the cart's record untouched, the host rule, `EXPIRED`
  and `IDLE`, storages that refuse; then the code: the readers go through the module, the module imports nothing,
  `Login.vue` and the till's events never start or end a visit). F2: who sees the button, the modes and the one
  remembered, the body, a refusal's code and block, an answer's kind; then the code: `/pos-access` with the signed-in
  token, every code of `PosAccessRefusal` with its sentence in fr, en and ar, the five event labels (French = the
  server's), the end with the visit's token, the navbar's "POS" and "Déconnexion" ending a visit before any logout,
  the popup without a raw code, `TillAdminModal` gone. `tools/till-cart-check.mjs`: the popup and the visit never
  empty the cart. F3: the route guard and its place, the return without any store action or password, `visitNow`
  mirroring identity.js, the strip (shown during a visit, its button the end of F2, the names in `<bdi>`, 48 px, the
  header gradient, no left/right), the navbar's label and reactivity, each of the five `tillLogout()` callers either
  ending a visit first or out of a visit's reach, the texts in fr, en, ar.
