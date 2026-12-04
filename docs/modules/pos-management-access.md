# "Gestion" from a POS machine (3.6.0)

A responsible reaches the admin pages from a POS machine without closing the cashier's work: the till's button
"Gestion" (the "Admin" button of before) asks who enters, by password or by badge. Who enters is either the POS
machine's own user (the "Retour à l'administration" of before 3.6.0) or someone else: a **visit**, during which
everything is done and recorded under the visitor's name, the cashier's login and session staying as they are; the
POS comes back to the cashier at the end of the visit.

A store only: a head office has no till. The decisions, the steps and what is still to build:
`roadmap/pos-management-access.md`.

**Built so far (back end only):** B1 the three settings and the `/config` field, B2 `POST /pos-access` in password
mode. **Not built yet:** the badge mode and the block after 5 refusals (B3), the visit's own events and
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

## `POST /pos-access` (B2: password mode)

Store only (`store.posaccess`: `PosAccessAPI`, `PosAccessService`, `PosAccessRefusal`, `PosAccessRequest`,
`PosAccessAnswer`). **Not public**: it is called with the host's token (without a token Spring Security answers 403).
The server decides whether the access is the host's own return or a visit; the front never chooses.

Request body (never logged; `PosAccessRequest` has no `toString`):

```json
{ "mode": "PASSWORD", "username": "resp", "password": "…" }
```

`username` absent or blank: the host himself. The login is trimmed; the password is taken as typed.

### The rules, in order

1. The host is read from the token (`CurrentUserProvider`). His account deleted since his login:
   `POS_ACCESS_HOST_UNKNOWN`.
2. The host has a cashier role and `POS_MANAGEMENT_FOR_CASHIERS` is not on: `POS_MANAGEMENT_OFF_FOR_CASHIERS`,
   **before anything is checked** (no user is looked up, no password is tested, no event).
3. `mode` must be `PASSWORD` (any case): else `POS_ACCESS_MODE_INVALID` (`BADGE` too, until B3).
4. No password: `POS_ACCESS_PASSWORD_REQUIRED`.
5. Who enters: the login given, or the host. A login that is nobody's, a user without a stored password and a wrong
   password get the same answer, `POS_ACCESS_WRONG_CREDENTIALS`, after one BCrypt check each (the same time to
   answer): a login cannot be tested.
6. **Only after the right password:** a deactivated account (`active` not true) → `POS_ACCESS_ACCOUNT_INACTIVE`; a
   cashier role → `POS_ACCESS_CASHIER_ROLE` (the host himself included: a cashier has no admin pages).
7. Who enters is the host (same `id`): **the return of before**. Answer `sameUser: true` with a login's token (five
   months, as `POST /login`) and the login's fields; the event `ADMIN_RETURN_VERIFIED`, as the login request marked
   `TILL_ADMIN_RETURN` wrote it.
8. Someone else: he must have a role (else `POS_ACCESS_NO_ROLE`: no page to open). **A visit**: answer
   `sameUser: false`, the visitor's fields, a visit token and the visit's terms.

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
`visit` is `null` when `sameUser` is true. `expiresAt`: milliseconds since 1970 (UTC); `idleMinutes`: the setting as it
applies now.

### Refusals

`{ "error": "<English text>", "code": "<CODE>", "params": { … } }` (`CodedRefusal`; the front shows
`serverErrors.<code>`). **Never 401**: the front reads a 401 as "the login is over" and would log the POS machine's
user out.

| Code | Status | Params | When |
|---|---|---|---|
| `POS_ACCESS_HOST_UNKNOWN` | 403 | | The host's account no longer exists |
| `POS_MANAGEMENT_OFF_FOR_CASHIERS` | 403 | | A cashier's POS, the setting not on |
| `POS_ACCESS_MODE_INVALID` | 400 | `mode` | The mode is not `PASSWORD` |
| `POS_ACCESS_PASSWORD_REQUIRED` | 400 | | No password |
| `POS_ACCESS_WRONG_CREDENTIALS` | 403 | | Unknown login or wrong password (one answer) |
| `POS_ACCESS_ACCOUNT_INACTIVE` | 403 | | Right password, the account is deactivated |
| `POS_ACCESS_CASHIER_ROLE` | 403 | `role` (the role's label) | Right password, a cashier role |
| `POS_ACCESS_NO_ROLE` | 403 | | Right password, a visitor without a role |

## The visit token

`core.security.JwtTokens` signs both tokens (the login's is the one of before: `JWTAuthenticationFilter` now asks it).
A visit token is an ordinary token for `JWTAuthorizationFilter`: its **subject is the visitor**, so every call made
with it is the visitor's (`CurrentUserProvider`: the user of the rows written, the rights an endpoint checks, the
events). It differs by:

- its life: `JwtTokens.VISIT_MINUTES`, **four hours** (the login's is five months). The screen ends a visit long
  before (the idle minutes); four hours is the limit when the screen does not (a browser closed during a visit). Past
  it the token is refused with 403, as any expired token;
- three claims: `visit` (true), `host` (the host's login), `via` (`PASSWORD`; `BADGE` with B3). Nothing reads them yet:
  B4's events and `POST /pos-access/end` will.

The host's own login is never replaced by a visit: the front keeps the visit beside it (decision 1 of the roadmap).

## Events

B2 writes only what existed before 3.6.0, through `AccessEvents` (not changed):

- the host's own return, right password: `ADMIN_RETURN_VERIFIED`;
- a wrong password or an unknown login, and a deactivated account: `LOGIN_REFUSED` "(retour à l'administration)",
  counted with the login's refusals (`LOGIN_REFUSED_REPEATED` from the fifth in a row).

A visit that starts writes **no event yet** (a server log line only); a cashier-role refusal and the off-for-cashiers
refusal write none either. Step B4 adds `POS_VISIT_STARTED`, `POS_VISIT_ENDED`, `POS_ACCESS_REFUSED` and gives the
refusals of a visit their own wording. An event that cannot be written never changes the answer.

## Tests

- core: `PosManagementSettingsTest` (how each row is read, the descriptions fit the column),
  `ZZDataInitializerPosManagementTest` (the three rows on every kind of store, none on a head office, an existing row
  kept), `AppConfigAPITest.posManagement` (the field, its defaults, `null` on a head office; the key is last in the
  JSON), `JwtTokensTest` (the login's token unchanged, the visit's claims and four hours, the filter reads the visitor,
  an ended visit token is a 403).
- store: `PosAccessServiceTest` (every rule above, the order of the checks, the events, no 401),
  `PosAccessAPITest` (the answer's JSON, the body, each refusal's status and body).
