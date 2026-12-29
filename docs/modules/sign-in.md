# Sign-in and the closed addresses (3.12.0)

Steps 1 and 2 of the rights of the API. Step 3, the right of each address that changes something: `api-rights.md`.

## The key

- Each installation signs its sign-ins with **a key of its own** (`core.security.SignInKey`): 32 random bytes made by the
  application at its first start, one row of `sign_in_key`. Nothing to do by hand. It is written in no log and given by no address.
  Until 3.11.0 the key was one word in the source, the same for every customer: whoever read it could sign in as anybody.
- The row says for which installation it was made (a print of the machine and of the database's name). **A database copied or
  restored elsewhere makes a new key**: a sign-in of one is worth nothing on the other. Restored on the same machine under the same
  name: the same key.
- **3.13.0: the ID of the machine is made another way (`licensing.md`), so the first start after the update makes a new key: everybody signs in again once**, as for a copied
  database. A POS page left open goes to the login page and keeps its ticket for the same user. While the hardware is not read (Windows starting), the key in
  place is kept and compared at the next start; a database without a key gets one, replaced at the first start that knows the machine.
- Two starts at the same moment make one key (a strict insert, then a read).
- To sign everybody out of an installation: delete the row and restart.

## A sign-in

- The header `Authorization: Bearer …` as before. `JwtTokens` makes and checks it: the user, a print of their password's hash
  (claim `stamp`), its end.
- **`signin.hours` (10 by default, 5 to 744)**: how long it lasts without activity. While the user works it is given again: older
  than 15 minutes, the answer carries a new one in `X-Sign-In-Token`. The front keeps it only when the user touched or typed in the last 15
  minutes (`src/libs/sign-in-renewal.js`): the screens that read by themselves do not hold a sign-in open.
- **Why 10 hours**: longer than a day's pause between two actions at a till, shorter than a night. A cashier who works is never signed out,
  neither in a ticket nor in a closing; a PC left open at night asks for the sign-in in the morning.
- **Each request reads the user** (three columns): switched off or deleted, or their password changed, the next action is refused.
  Who changes their own password signs in again too.
- It is made and checked by the store alone: the headoffice offline changes nothing. The link store / headoffice has its own key
  (`X-Store-Api-Key`) and its own chain, `/ho/**`.
- A visit ("Gestion", `pos-management-access.md`): four hours, never renewed, refused the same way when the visitor is switched off.
- The badge at the login page and the drawer taken (`cashier-change.md`) give the same sign-in as the password.

## A refusal

401 `{error, code}`, `error` in three languages, `code` read by the front (`serverErrors.<code>`):

| Code | When |
|---|---|
| `SIGN_IN_AGAIN` | made with another key: before the update, another installation, not a sign-in |
| `SIGN_IN_EXPIRED` | past its end |
| `SIGN_IN_USER_OFF` | the user is switched off or deleted |
| `SIGN_IN_PASSWORD_CHANGED` | the password was changed since |

- Without any sign-in: 401 without a code. The database does not answer: **503 `SIGN_IN_NOT_CHECKED`**, never 401: nobody is
  signed out by it.
- A refused sign-in still reads the public addresses (`/config`, `/login`), so the login page always opens.
- The login page says why, and that the ticket in progress is kept for the same user (`services/signInAgain.js`,
  `services/tokenRefused.js`). Another user signs in: that ticket is emptied, as before. Held tickets are in the database.

3.13.0: a sign-in the server could not take (no answer, 404, 5xx) is no refusal: the login page says "Le serveur ne répond pas" until the
next try (front `serverSilent`, `tools/server-stopped-check.mjs`).

## An administrator's account (3.13.0)

On every installation, only a user with the role ADMIN changes an account that has the role ADMIN: `PUT /user-account/{id}` (password, role,
badge, active), its deletion and the three badge addresses answer **403 `ADMIN_ACCOUNT_ADMIN_ONLY`** `{username}` to anybody else, whatever the
rights of their role (`UserAccountAPI.adminAccountRefused`, `UserAccountApiAccessTest`). Before, a role with `write:admin-users` could give the
administrator a password of its own.

## Switching off a user who has an open session (3.13.0, store)

`PUT /user-account/{id}` from active to inactive while the user holds an `OPENED` session: **409 `USER_HAS_OPEN_SESSION`**, nothing of the body
saved; the same call with `openSessionConfirmed: true` goes through. A warning, never a block. `params`: `{username, session, openedAt, posMachine,
drawerTakeable, machineHeld}` (`posMachine` null: a PC not registered). `core.service.OpenSessionOfUser`, answered by the store's
`HeldSessionOfUser`; a headoffice has no such bean, nothing is asked there.

What happens then, and what the Users page says (`libs/open-session-warning.js`):

- **The sign-in**: refused at the next action (`SIGN_IN_USER_OFF`), no new one.
- **The ticket on the screen**: it cannot be paid. It is in the memory of that page only: a reload loses it, another user's sign-in empties it.
  A held ticket is in the database, in the session, which does not close with one.
- **The session** stays `OPENED`, nothing of it is touched, and the clôture of the responsible needs it closed first. Who can close it:
  - `CASHIER_CHANGE` off: **nobody else** (`POST /cashier-session/close` closes the user's own session). The user must be activated again. With the
    drawer of the POS machine (`CASH_DRAWER_OWNER`), no other session opens on that machine meanwhile (`machineHeld`);
  - `CASHIER_CHANGE` on: another cashier allowed on the POS machine takes its drawer, then closes (`drawerTakeable`).

A user switched off **by the headoffice** (`store-users.md`) is not concerned: they close their session first, then become inactive.

The event `USER_DISABLED` names the session, its opening and its POS machine, and carries it (the session filter of the Journal finds it).

**The deletion asks nothing**: a user who has a session, open or not, cannot be deleted, `cashier_session.cashier_id` refuses it (400, as before).

Tests: `UserSwitchOffOpenSessionTest` (core), `DrawerTakingTest.switchedOffWithAnOpenSession` (store), `AdminEventsTest`; front
`tools/user-switch-off-check.mjs`.

## The factory passwords

The passwords given at the installations were the same for every customer, and written in the README (`core.security.FactoryPasswords` has
them, those of older versions too).

- **A new installation has `admin` alone**, store and headoffice (`ZZDataInitializer.initUsers`); before, a store had a `responsible` and a
  `cashier` too. The roles are the same. No badge code is made nor written in the log: the administrator gives it on the Users page.
- **`admin` and `responsible` still on such a password choose their own at their next sign-in with it.** `POST /login` answers 403
  `PASSWORD_CHANGE_REQUIRED` and gives **no sign-in**: nothing else of the API answers them. The login page asks for the new one and sends
  `POST /login/password {username, password, newPassword}` (204), then signs in with it. That address serves nobody else (409
  `PASSWORD_NOT_FACTORY`). "Gestion" and the drawer refuse such a password with the same code: it is changed on the login page.
- **A refused sign-in says why by a word** (3.13.0), beside its English sentence: `POST /login` answers 403 `{code: 403, msg, reason}`, `reason`
  `WRONG_CREDENTIALS` (a wrong login, a wrong password, an inactive account: one answer, it never says which) or `HEAD_OFFICE_CASHIER` (a
  cashier account on a headoffice). The login page shows the text of the reason in the screen's language (`auth.login.invalidCredentials`,
  `auth.login.headOfficeCashier`); an answer without a known reason is shown as before (`msg`).
- **3.13.0: so does a user of the headoffice on the first password they were given** with "Doit choisir son mot de passe" (`store-users.md`,
  "The first password"): the same refusal, the same page, the same address. Their new password must be another one (400 `PASSWORD_SAME`).
- **`cashier` is never stopped**: several people may share it, and the first one would lock out the others. The Users page shows a warning
  on every active user who still has such a password (`factoryPassword` of `GET /user-account`); the administrator gives a new one there.
- **By badge**: not concerned. **An existing user is never deleted, switched off nor changed** by the update.
- **The new password** (400): not one of the factory ones (`PASSWORD_FACTORY`), at least 6 characters (`PASSWORD_SHORT`), not the login
  (`PASSWORD_IS_LOGIN`). The Users page refuses the factory ones only, for any user.
- The event `PASSWORD_CHANGED` says that the user chose it at the sign-in. A wrong password there is a refused sign-in, as at `/login`.
- **`signin.factory-passwords=true`** keeps them all, nothing asked nor shown: a developer's machine and tests only (`configs/local`), one
  WARN line at each start.
- **The only administrator forgot their password** (another user with the right of the Users page gives a new one, when there is one): a line
  **`signin.reset-admin=<value>`** in the outside file and a restart (`AdminReset`). The user `admin` has the installation's password again, is
  active, and chooses a new one at the sign-in; their sign-ins still open end. Only who has the server can write it.
  - **Each value works once** (table `admin_reset`): the day, for example. The line left there does nothing more; another value resets again. Remove it.
  - One WARN line in the log says what was done or not; the Journal has `PASSWORD_CHANGED` (and `USER_ENABLED`), without a user.
  - Their role is not changed, and a user `admin` who was deleted is not made again (the log says it).
- The dev scripts (`devenv/api.ps1`) give `admin` a dev password at the first sign-in and create the responsible and the cashier they use.

## Without a sign-in

`POST /login`, `/login/badge`, `/login/password`, `GET /config`, `/license/**`, the API documentation, `GET /company-info`, `GET /item-image/{type}/{id}`;
`/ho/**` with the store's key. Everything else asks for one. `/company-info` and `/item-image` are open for the reading only.

**Images**: `POST` and `DELETE /item-image/{type}/{id}` need the right of the page that shows the image. Until 3.12.0 they needed nothing.

| Type | Store | Headoffice |
|---|---|---|
| `item` | `read:admin-item-management` | `read:admin-headoffice-items` |
| `family` | `read:admin-item-families` | `read:admin-headoffice-item-families` |
| `subfamily` | `read:admin-item-subfamilies` | `read:admin-headoffice-item-subfamilies` |

## The closed addresses

Nothing called them: not the front (every address it writes or builds was compared with the API), nor the tagging application (its own database,
no call to this API), the jobs and connectors (they use the services), the link with the headoffice (`/ho/**`), nor the scripts, except
two scenario scripts of `devenv` that checked a refusal (adapted). They answer 404 or 405 (they do not exist any more) or 403 (a generic
address closed on one entity).

| Address | Closed |
|---|---|
| every entity | `GET /findByField`, `GET /{id}/exists`, `GET /count` |
| `/sales-header` | the list, `GET /{id}`, `POST`, `PUT`, `DELETE`, `GET /table-status` |
| `/sales-line`, `/payment` | everything |
| `/return-header` | the list, `GET /{id}`, `POST`, `PUT`, `DELETE` |
| `/return-voucher` | everything but `GET /validate` |
| `/purchase-header` | the list, `GET /{id}`, `POST`, `PUT`, `DELETE` |
| `/cashier-session` | the generic ones (403 since 3.2.0), `POST /{id}/close` |
| `/sales-price`, `/sales-discount` | everything but `GET /paginated` |
| `/item-barcode` | `GET /{id}`, `PUT /{id}` |
| `/item-composition` | the list, `GET /{id}`, `PUT /{id}` |
| `/general-setup` | `GET /{id}`, `POST`, `DELETE` |
| `/customer` | the whole list, `DELETE /{id}` |
| `/vendor` | `DELETE /{id}` |
| `/item` | the whole list, `/by-family/{id}`, `/{id}/calculate-price`, `/{id}/images` |
| `/promotion` | the whole list |
| `/user-account` | `GET /current`, `PUT /{id}/toggle-status` (the Users page saves the card) |
| `/app-roles` | `GET /permissions`, `GET /{id}` |
| `/loyalty` | `PUT /member/{id}/link-customer` |
| `/badge` | `GET /{badgeCode}/scan-history` |
| `/warranty` | `GET /{id}` |

**How it stays so**: `_BaseController` opens no address any more; a controller whose page needs the generic ones extends `_CrudController`
(`docs/generics.md`). A small part of the generic reads of those pages, `GET /{id}`, is kept even where the page reads its list only.

## Tests

- `SignInPathTest` (store and headoffice, `core.security.SignInPath`): the whole application, its real login and filters, with a cashier, a
  responsible and an administrator, on a store alone, a store of a headoffice, a store with an ERP, a headoffice without and with an ERP. The badge
  and the visit on the first.
- `FactoryAccountsTest` (store and headoffice, `core.security.FactoryAccounts`): an empty database until the first sale of a cashier the
  administrator created; a store of before with its three users; the reset of admin. `FactoryPasswordsTest`: the rules.
- `SignInKeyTest`, `JwtTokensTest`, `TokenRefusalTest`. Front: `tools/sign-in-check.mjs`.
