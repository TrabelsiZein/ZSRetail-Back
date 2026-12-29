# The users and the roles of the stores, from the headoffice (3.13.0)

The headoffice creates the users of its stores, says in which stores each one works, and decides the roles with their rights. A store that
follows only consults them. The model is the one of the sellers (`sellers.md`, "Sellers from the headoffice"); what differs is said here.

| Where | Line | Without it |
|---|---|---|
| Headoffice | `user.enabled=true` | no page, no API (404), nothing sent |
| Each store that follows | `ownership.users=HEAD_OFFICE` | the store manages its own users and roles, as before |

- One switch for **both, the users and the roles**: a user is worth nothing without their role.
- `ownership.users` missing or blank is `LOCAL` and never stops a start. `HEAD_OFFICE` needs `headoffice.url`.
- `GET /config`: `ownership.USERS`, `headOfficeUsersEnabled` (the headoffice).
- **The headoffice's own users and roles are not concerned**: they stay on its pages Utilisateurs and Rôles. The users of the stores
  are in other tables and cannot sign in at the headoffice.

## The rules

1. **Nothing leaves before the validation** (`POST /validate`, once, at least one active user). After it every change reaches the stores
   concerned within a heartbeat (3 minutes).
2. **The roles go to every store that follows.** The list starts with Responsable (`RESPONSIBLE`) and Caissier (`POS_USER`), with the rights
   of a new store; these two are never deleted. A role is known by its technical name: **a store's role with the same name takes the
   rights of the headoffice**, and what it gains and loses is in the preview. A role nobody has may be deleted; the stores keep it, as their own.
3. **`ADMIN` is never edited nor sent**, and the login **`admin` is never created, changed nor switched off**: the administrator of each
   store stays, whatever the list says (checked at the headoffice, 409, and again by the store).
4. **The stores of a user**: every store (the ones created later too), or chosen ones, as a promotion.
5. **Same login and same name** (capitals, accents and extra spaces apart): the same person, taken over with their history, **their password and
   their badge** (unless the headoffice gave them a badge). Their role becomes the headoffice's: an administrator of the store who is not `admin`
   loses ADMIN. The preview says it (`storeRole`).
6. **Same login, another name**: not applied, shown on both sides with the reason. The other users of the list are applied. To settle it: the same
   name if it is the same person, another login if not.
7. **A user of the store the list does not have stays active** and is shown "À régler" (the sellers become inactive). The switch blocks
   nobody. To settle them: add them to the list with the same login and name, or switch them off in the store.
8. **Removed from the store, or switched off at the headoffice: inactive in the store**, never deleted. With an open session: below.
9. **A badge somebody else has in the store** is refused for that user alone: the user is applied, without the badge. It is tried again when
   the store's users change. Two users of the headoffice never have the same badge.
10. **After the validation** a login does not change any more (409 `STORE_USER_LOGIN_LOCKED`) and a user is not deleted (409
    `STORE_USER_DELETE_LOCKED`): they are switched off.
11. **A right a store does not know** (a store older than its headoffice) is left out of its roles, and shown.
12. **The headoffice offline, or a restart**: the store signs in with what it has. Nothing asks the headoffice at a sign-in.
13. **Back to `LOCAL`** (the line, a restart): the store keeps everybody and edits them. A user who was waiting to be switched off stays active.

## The first password

- The headoffice gives it at the creation, with the box **"Doit choisir son mot de passe"**, on by default.
  - On: at the first sign-in in a store, 403 `PASSWORD_CHANGE_REQUIRED` and no sign-in; the login page asks for a password and signs in with it
    (`sign-in.md`, "The factory passwords": the same path). "Gestion" and the drawer refuse the given password with the same code. The
    new one must be another one (`PASSWORD_SAME`).
  - Off: the password given stays (an account several cashiers share).
- **The chosen password stays in that store.** It is never sent, neither to the headoffice nor to another store: a user of three stores
  chooses one in each.
- **A change of the name, the role, the stores or the badge never sends the password again.** Only "Donner un nouveau premier mot de
  passe" does (`POST /{id}/password`): it replaces the password in every store of that user at the next heartbeat, also during an open
  session (the next action asks to sign in again).
- **By badge**: a badge is not a password, it opens as before.
- A user taken over keeps their password: the first password given at the headoffice does not go there.
- **Only a bcrypt hash travels**, in the list of the stores of that user alone, and only while the store does not have it yet. It is
  never in a log, an event, a history, the exchange journal nor an answer of the API, and neither is the code of a badge. A failure to write the list is told by its
  kind and its class, never by its message.

A password forgotten while the headoffice is offline waits for it: the store cannot give one to a user of the headoffice. Its own `admin` still signs in.

## Switched off with an open session

The store marks the user (`user_account.switch_off_waiting`) and lets them work and close. From then on they open no other session (409
`USER_SWITCHED_OFF`), take no drawer and do not enter "Gestion". At most a heartbeat after the closing they are inactive, the headoffice
online or not (`UserSwitchOff`). The Users page and the headoffice show it ("Désactivé à la clôture de sa session", "Attend la clôture").

## The headoffice (`headoffice.storeuser`)

Tables (`db/3.13.0/update.sql`, section `users-from-headoffice`): `ho_role`, `ho_role_right`, `ho_user`, `ho_user_store` (no row: every
store), `ho_user_list` (the validation), `ho_user_report` (what each store last told), `ho_user_change` (the history), `ho_store.owner_users`.

API `/admin/headoffice/store-users`. Rights, given to ADMIN with the switch only: `read:admin-headoffice-store-users`,
`write:admin-headoffice-store-users` (it reads too). Refusals `{error, code, params}`, 403 `STORE_USER_FORBIDDEN` `{permission}`.

| Call | Right | Answer |
|---|---|---|
| `GET /` | read | `[{id, login, name, roleId, roleName, roleLabel, badgeCode, active, allStores, storeIds, mustChoose, loginLocked}]`, active first, then by name; never a password |
| `GET /{id}` | read | one of them |
| `GET /state` | read | `{validated, validatedAt, validatedBy}` |
| `GET /history?page=0&size=50` | read | `{total, page, size, rows}`, the last change first |
| `GET /stores` | read, or `read:admin-headoffice-stores` | every store, below |
| `POST /` `{login, name, roleId, badgeCode, allStores, storeIds, password, mustChoose}` | write | the new user; no store named: every store |
| `PUT /{id}`, the same without the password | write | the user; the stores or the badge absent: unchanged; a blank badge: taken off |
| `PUT /{id}/active` `{active}` | write | the user |
| `POST /{id}/password` `{password, mustChoose}` | write | the user, with another first password |
| `DELETE /{id}` | write | `{deleted}`, before the validation only |
| `POST /validate` | write | the state; 409 `STORE_USER_LIST_EMPTY` without an active user |
| `GET /roles` | read | `[{id, name, label, posRole, rights, users, kept}]` |
| `GET /rights` | read | every right a store of this version has (`StoreRights`) |
| `POST /roles` `{name, label, posRole, rights}` | write | the role |
| `PUT /roles/{id}` `{label, posRole, rights}` | write | the role; its technical name never changes |
| `DELETE /roles/{id}` | write | 409 `STORE_ROLE_USED` `{role, count}`, `STORE_ROLE_KEPT` |

| Code | Status | When |
|---|---|---|
| `STORE_USER_LOGIN_REQUIRED`, `STORE_USER_LOGIN_INVALID` `{max}` | 400 | none; a space or more than 50 characters |
| `STORE_USER_LOGIN_RESERVED` | 409 | `admin` |
| `STORE_USER_LOGIN_TAKEN` `{login, name}` | 409 | another user of the list has it, whatever the capitals |
| `STORE_USER_NAME_REQUIRED`, `STORE_USER_NAME_TOO_LONG` `{max}` | 400 | none; more than 100 characters |
| `STORE_USER_LETTERS` `{value}` | 400 | letters a store cannot keep (its columns are `varchar`): Latin letters only |
| `STORE_USER_ROLE_REQUIRED`, `STORE_USER_PASSWORD_REQUIRED` | 400 | |
| `PASSWORD_FACTORY` | 400 | a password of the installations |
| `BADGE_CODE_FORMAT` `{min, max}`, `BADGE_CODE_TAKEN` `{username}` | 400 | as on a store's page |
| `STORE_USER_STORES` | 400 | neither every store nor one, or an unknown one |
| `STORE_ROLE_NAME_INVALID` `{max}`, `STORE_ROLE_LABEL_REQUIRED`, `STORE_ROLE_RIGHTS` `{rights}` | 400 | |
| `STORE_ROLE_RESERVED`, `STORE_ROLE_TAKEN` `{name, role}` | 409 | `ADMIN`; the technical name of another role |

**The history** (`HoStoreUserHistory`, in the transaction of the change). `{id, changedAt, changedBy, action, code, name, changes}`, `action`
`VALIDATED`, `CREATED`, `CHANGED`, `SWITCHED_ON`, `SWITCHED_OFF`, `PASSWORD_GIVEN`, `DELETED`, `ROLE_CREATED`, `ROLE_CHANGED`,
`ROLE_DELETED`; `changes` `[{field, old, new}]`. A badge is said `GIVEN`, never its code.

A store of `GET /stores` (`StoreUsersState`): `{storeId, code, name, active, lastContact, state, toldAt, reason, details, conflicts, toSettle,
closing, unknownRights, expected, waiting, waitingRoles}`; what is not known is absent.

| `state` | |
|---|---|
| `UNKNOWN` | never called |
| `TOO_OLD` | before 3.13.0 |
| `NOT_FOLLOWING` | manages its users itself |
| `NOT_VALIDATED` | waits for the validation |
| `WAITING` | does not have its present list yet: `waiting` (logins) and `waitingRoles` say what is missing, the others are received |
| `RECEIVED` | has it |
| `REFUSED` | `reason` `UNREADABLE`: a store older than its headoffice; it keeps its users |
| `ERROR` | the store's database: `reason` `TECHNICAL_ERROR`, `details` `{kind, cause}`, tried again at each heartbeat |

- `conflicts`: `[{login, name, reason, storeName, holder}]`, `reason` `OTHER_NAME` (rule 6, `storeName`: whose it is) or `BADGE_TAKEN`
  (rule 9, `holder`: whose login).
- `toSettle`: `[{login, name, role}]`, rule 7. `closing`: the users who will be inactive once their session is closed.
- `expected`, while the store has not its list: `{created, takenOver, switchedOff, roles}`, **what the list will do there, before the
  validation too** (`StoreUserPlan`, the rules the store applies, run on what the store told). `roles`: `[{name, label, created, added, removed}]`.

## The store (`UsersDownHandler`, `UserListWriter`)

- One record of the copies down `USERS`: the roles, and the active users of this store (`StoreUserListDTO`), its version made from its
  content. The heartbeat answer tells the version; another one than the store's: pulled at once. Written whole in one transaction, or not at all.
- The store tells its users and roles in its heartbeat, only when they changed: login, name, role, active, a mark of the badge (never its code).
- A user whose first password did not come is created at the next heartbeat, never without a password.
- Columns of `user_account`: `head_office_key` (the headoffice's user this one is; null: the store's own), `head_office_password` and
  `head_office_badge` (the numbers of the last ones received), `password_to_choose`, `switch_off_waiting`; of `app_role`: `head_office_key`.
- **Read only**: a user or a role of the headoffice (409 `STORE_USER_HEAD_OFFICE_DECIDES`, `STORE_ROLE_HEAD_OFFICE_DECIDES`: change,
  password, badge, deletion), and no new user nor role. The store's own users and roles, `admin` included, are changed as before.
- **The users allowed on a POS machine** stay chosen in the store (`pos-machines.md`): a new user of the headoffice is allowed there first.
- `GET /user-account/head-office-state` (`read:admin-users` or `read:admin-roles`; 404 where the store decides): `{state, version,
  receivedAt, conflicts, unknownRights, reason, details}`; `state` `RECEIVED`, `WAITING`, `REFUSED`, `ERROR`, `HEAD_OFFICE_NOT_READY` (not
  validated, or an older headoffice), `HEAD_OFFICE_OFF` (no `user.enabled=true` there: the store keeps its users).
- Its event log: `USERS_RECEIVED` (what the list changed), `USERS_REFUSED`, `USER_DISABLED` for a switch-off after a closing.

## The screens (front `libs/ho-store-users.js`, `tools/ho-users-check.mjs`)

- **The headoffice**: menu Paramètres, "Utilisateurs des magasins" (`StoreUsersManagement.vue`, `/headoffice/settings/store-users`), four tabs.
  - Utilisateurs: each one's stores, and where these are with them. A click opens their window; "Donner un nouveau premier mot de passe" is a
    button of its own there. A badge's code is shown in its field only, a password never again.
  - Rôles: the store's own Roles page (`RoleManagement.vue`, `storeRoles`), with every right a store may have, whatever the headoffice's modules.
  - Magasins: a block per store (`StoreUsersPreview.vue`): refused, to settle, roles, created, taken over, switched off, waiting for a closing,
    unknown rights. "Aperçu et validation" shows the same before the first sending; its question names the stores where a role loses
    rights and the administrators who will no longer be.
  - Historique.
- The Stores page: an orange badge while a store has not the list, the state and its reason in the details.
- **A store that follows**: the pages Utilisateurs and Rôles say the state of the list. What is the headoffice's has a badge and opens read only.
  "À régler" on each active user absent from the list, all of them named on top.

## To switch it on

1. **The headoffice**: `db/3.13.0/update.sql` (again on a database already at 3.13.0), the WAR, `user.enabled=true`, a restart; sign out
   and in again to see the menu.
2. Look at the two roles, then create the users: **the same login and the same name as in their store** to take them over.
3. **The stores**: the script (again), the WAR, `ownership.users=HEAD_OFFICE`, a restart. Nothing changes for their users yet.
4. **The preview**, store by store: the rights each role loses, the logins with another name, the badges taken, who stays "À régler".
5. **Validate.** Then allow the new users on the POS machines, in each store.

The hashes and the badges go over the link of `headoffice.url`: use `https://`, or a private network.

## Tests

`StoreUserPlanTest`, `StoreRightsTest`, `UserKeyTest` (core), `HoStoreUserTablesTest` (the script against Hibernate's tables),
`StoreFollowsUsersTest` (the whole store application), `StoreUsersRoundTripTest` (network-tests: both sides; after each test no password, hash nor
badge in the logs, the events, the histories, the journal, the heartbeats).
