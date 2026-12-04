# "Gestion" from a POS machine (3.6.0)

A responsible reaches the admin pages from a POS machine without closing the cashier's work: the till's button
"Gestion" (the "Admin" button of before) asks who enters, by password or by badge. Who enters is either the POS
machine's own user (the "Retour à l'administration" of before 3.6.0) or someone else: a **visit**, during which
everything is done and recorded under the visitor's name, the cashier's login and session staying as they are; the
POS comes back to the cashier at the end of the visit.

A store only: a head office has no till. The decisions, the steps and what is still to build:
`roadmap/pos-management-access.md`.

**Built so far (back end only):** B1 the three settings and the `/config` field, B2 `POST /pos-access` in password
mode, B3 its badge mode and the block after 5 refusals. **Not built yet:** the visit's own events and
`POST /pos-access/end` (B4), every screen (F1 to F6): until the front calls it, nothing uses the endpoint and the till
works as before 3.6.0.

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

The General setup page shows only the fields it names: the three fields and their labels come with step F6
(`AdminLabels` is written from the page by the front tool `admin-labels-check.mjs`). Until then the rows exist with
their defaults and no screen changes them.

### `GET /config`: `posManagement`

`AppConfigDTO.posManagement` (`PosManagementConfigDTO`), last field of the answer:

```json
"posManagement": { "forCashiers": false, "badge": true, "idleMinutes": 5 }
```

`null` on a head office. `/config` is public, so the front knows before the login whether the button exists for a
cashier. A front that reads no `posManagement` (an older back end) keeps the button of before.

## `POST /pos-access` (B2: password mode, B3: badge mode)

Store only (`store.posaccess`: `PosAccessAPI`, `PosAccessService`, `PosAccessTries`, `PosAccessRefusal`,
`PosAccessRequest`, `PosAccessAnswer`). **Not public**: it is called with the host's token (without a token Spring
Security answers 403). The server decides whether the access is the host's own return or a visit; the front never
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
   By password: a login's token (five months, as `POST /login`), and the event `ADMIN_RETURN_VERIFIED`, as the login
   request marked `TILL_ADMIN_RETURN` wrote it. **By badge: `token` is `null`**, the host keeps the token he holds
   (a badge alone never makes a five-month token).
10. Someone else: he must have a role (else `POS_ACCESS_NO_ROLE`: no page to open). **A visit**: answer
    `sameUser: false`, the visitor's fields, a visit token and the visit's terms.

### The block after five refusals (B3)

`PosAccessTries` counts the refusals **per address** (the POS machine: `request.getRemoteAddr()`), password and badge
tries together, in the store's memory (a restart forgets the counts and the blocks).

- **Counted**: every refusal from rule 7 on, once a password or a badge was tested: wrong credentials, a badge unknown,
  revoked or expired, a deactivated account, a cashier role, no role. **Not counted**: the refusals before (off for
  cashiers, mode, badge not accepted, missing password or badge, host unknown): nothing was tried.
- The **5th** refusal in a row (`PosAccessTries.BLOCK_AFTER`) blocks the address for **5 minutes** (`BLOCK_FOR`). It
  keeps its own code and status, with two more params: `blocked: true`, `minutes: 5`.
- While blocked, every call from the address is answered **429** `POS_ACCESS_BLOCKED` with `minutes` (what is left,
  rounded up). Nothing is looked up, the call is not counted and the block does not grow. After the block the count
  starts again from zero.
- An access given (the host's return or a visit) ends the run; so does a quarter of an hour without a refusal
  (`RUN_ENDS_AFTER`).
- Each refusal is one WARN line of the server log (the address, the host, the mode, the code, its rank in the run),
  never the password, the login typed or the badge's code. The events: below.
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
`serverErrors.<code>`). **Never 401**: the front reads a 401 as "the login is over" and would log the POS machine's
user out.

| Code | Status | Params | When |
|---|---|---|---|
| `POS_ACCESS_HOST_UNKNOWN` | 403 | | The host's account no longer exists |
| `POS_MANAGEMENT_OFF_FOR_CASHIERS` | 403 | | A cashier's POS, the setting not on |
| `POS_ACCESS_MODE_INVALID` | 400 | `mode` | The mode is not `PASSWORD` or `BADGE` |
| `POS_ACCESS_BADGE_NOT_ACCEPTED` | 403 | | Badge mode while `POS_MANAGEMENT_BADGE` is off |
| `POS_ACCESS_PASSWORD_REQUIRED` | 400 | | Password mode, no password |
| `POS_ACCESS_BADGE_REQUIRED` | 400 | | Badge mode, no badge code |
| `POS_ACCESS_BLOCKED` | 429 | `minutes` (left) | The address is blocked after 5 refusals in a row |
| `POS_ACCESS_WRONG_CREDENTIALS` | 403 | | Unknown login or wrong password (one answer) · counted |
| `POS_ACCESS_BADGE_UNKNOWN` | 403 | | The badge is nobody's · counted |
| `POS_ACCESS_BADGE_REVOKED` | 403 | | The badge was revoked · counted |
| `POS_ACCESS_BADGE_EXPIRED` | 403 | | The badge is past its date · counted |
| `POS_ACCESS_ACCOUNT_INACTIVE` | 403 | | Right password or valid badge, the account is deactivated · counted |
| `POS_ACCESS_CASHIER_ROLE` | 403 | `role` (the role's label) | Right password or valid badge, a cashier role · counted |
| `POS_ACCESS_NO_ROLE` | 403 | | Right password or valid badge, a visitor without a role · counted |

A counted refusal that is the 5th of its run also carries `blocked: true` and `minutes` (the block's length): the
front can say at once that the access is blocked.

## The visit token

`core.security.JwtTokens` signs both tokens (the login's is the one of before: `JWTAuthenticationFilter` now asks it).
A visit token is an ordinary token for `JWTAuthorizationFilter`: its **subject is the visitor**, so every call made
with it is the visitor's (`CurrentUserProvider`: the user of the rows written, the rights an endpoint checks, the
events). It differs by:

- its life: `JwtTokens.VISIT_MINUTES`, **four hours** (the login's is five months). The screen ends a visit long
  before (the idle minutes); four hours is the limit when the screen does not (a browser closed during a visit). Past
  it the token is refused with 403, as any expired token;
- three claims: `visit` (true), `host` (the host's login), `via` (`PASSWORD` or `BADGE`). Nothing reads them yet:
  B4's events and `POST /pos-access/end` will.

The host's own login is never replaced by a visit: the front keeps the visit beside it (decision 1 of the roadmap).

## Events

B2 and B3 write only what existed before 3.6.0, through `AccessEvents` (not changed), in password mode:

- the host's own return, right password: `ADMIN_RETURN_VERIFIED`;
- a wrong password or an unknown login, and a deactivated account: `LOGIN_REFUSED` "(retour à l'administration)",
  counted with the login's refusals (`LOGIN_REFUSED_REPEATED` from the fifth in a row).

A visit that starts writes **no event yet** (a server log line only); the host's return by badge, a refusal by badge,
a cashier-role refusal, a block and the off-for-cashiers refusal write none either: each counted refusal and each
block is a WARN line of the server log. Step B4 adds `POS_VISIT_STARTED`, `POS_VISIT_ENDED`, `POS_ACCESS_REFUSED`
(an Alert when the address is blocked) and gives every refusal of `/pos-access` its own wording. An event that
cannot be written never changes the answer.

## Tests

- core: `PosManagementSettingsTest` (how each row is read, the descriptions fit the column),
  `ZZDataInitializerPosManagementTest` (the three rows on every kind of store, none on a head office, an existing row
  kept), `AppConfigAPITest.posManagement` (the field, its defaults, `null` on a head office; the key is last in the
  JSON), `JwtTokensTest` (the login's token unchanged, the visit's claims and four hours, the filter reads the visitor,
  an ended visit token is a 403).
- store: `PosAccessServiceTest` (the password mode: every rule above, the order of the checks, the events, no 401),
  `PosAccessBadgeTest` (the badge mode: a visit, the host's return without a token, each badge refusal, the cashier
  refusal only after a valid badge, the setting off, the block over both modes, what is counted and what is not),
  `PosAccessTriesTest` (the 5th refusal blocks, the block ends, an access given ends the run, addresses apart, the
  bound), `PosAccessAPITest` (the answer's JSON, the two bodies, each refusal's status and body, the 429).
