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
   **An inactive account** taken over starts as a new one: active again with **the headoffice's first password** (never without it: it waits
   for the next list), and **without the badge it had**, unless the headoffice gives one. The preview says "réactivé" (`reactivated`).
6. **Same login, another name**: not applied, shown on both sides with the reason. The other users of the list are applied. To settle it: the same
   name if it is the same person, another login if not.
7. **A user of the store the list does not have stays active** and is shown "À régler" (the sellers become inactive). The switch blocks
   nobody. To settle them: add them to the list with the same login and name, or switch them off in the store.
8. **Removed from the store, or switched off at the headoffice: inactive in the store**, never deleted. With an open session: below.
   **A list that would switch off every active user of the headoffice a store has, two or more, is held** ("Liste retenue", below): an
   empty list, the wrong stores ticked, a headoffice restored from a backup.
9. **A badge somebody else has in the store** is refused for that user alone: the user is applied, without the badge. It is tried again when
   the store's users change. Two users of the headoffice never have the same badge.
10. **After the validation** a login does not change any more (409 `STORE_USER_LOGIN_LOCKED`) and a user is not deleted (409
    `STORE_USER_DELETE_LOCKED`): they are switched off.
11. **A right a store does not know** (a store older than its headoffice) is left out of its roles, and shown.
12. **The headoffice offline, or a restart**: the store signs in with what it has. Nothing asks the headoffice at a sign-in.
13. **Back to `LOCAL`** (the line, a restart): the store keeps everybody and edits them. A user who was waiting to be switched off stays active.
14. **A role has one right at least** (400 `STORE_ROLE_EMPTY`). **Once the list is validated, a role that loses rights asks first**: 409
    `STORE_ROLE_LOSES_RIGHTS` `{role, rights, users, stores, till}`, nothing changed, until the form says `confirmed: true`. `users`: the
    active users of the list with that role; `stores`: the stores that follow (their own users of that role lose the rights too);
    `till`: the role loses `read:cashier-interface`, who has it sells no more. Before the validation nothing has left: no question.
15. **Active means the column says so**, at the headoffice and in a store, as at the sign-in (`JwtTokens`): a user whose `active` is
    empty (written by hand) is inactive, not sent, and told inactive by the store.

## The first password

- The headoffice gives it at the creation, with the box **"Doit choisir son mot de passe"**, on by default. It follows the rule of a
  password chosen in a store (`FactoryPasswords.refusalOf`): 400 `PASSWORD_SHORT`, `PASSWORD_IS_LOGIN`, `PASSWORD_FACTORY`.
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
- An active user taken over keeps their password: the first password given at the headoffice does not go there. An inactive account
  taken over receives it (rule 5).
- **The number of a first password is the time it was given** (milliseconds, `ho_user.password_number`, `user_account.head_office_password`,
  both `bigint`). A store writes one only when it is **later** than the one it has: a headoffice restored from a backup does not bring
  an old first password back, and the next one it gives, being later, is applied.
- **Only a bcrypt hash travels**, in the list of the stores of that user alone, and only while the store does not have it yet. It is
  never in a log, an event, a history, the exchange journal nor an answer of the API, and neither is the code of a badge. A failure to write the list is told by its
  kind and its class, never by its message.

A password forgotten while the headoffice is offline waits for it: the store cannot give one to a user of the headoffice. Its own `admin` still signs in.

## Switched off with an open session

The store marks the user (`user_account.switch_off_waiting`) and lets them work and close. From then on they open no other session (409
`USER_SWITCHED_OFF`), take no drawer and do not enter "Gestion". At most a heartbeat after the closing they are inactive, the headoffice
online or not (`UserSwitchOff`). The Users page and the headoffice show it ("Désactivé à la clôture de sa session", "Attend la clôture").

**Sooner, two ways** (3.13.0, after the review). In both the user is inactive at once, signed out at their next request, and **their
session stays open**, exactly as when a store's administrator switches off one of its own users and confirms `USER_HAS_OPEN_SESSION`;
the event `USER_DISABLED` names the session.

- **At the headoffice**: the switch-off asks "À la fermeture de sa session" (the default) or **"Tout de suite"** (`PUT /{id}/active`
  `{active: false, now: true}`, `ho_user.off_now`). The keys of these users travel in the list (`offNow`, part of its version): the store
  makes them inactive when the list arrives. A user already switched off may be switched off "tout de suite" after. Switched on
  again, it is forgotten.
- **At the store**: the administrator switches off, on the Users page, a user of the headoffice **who waits for the closing of their
  session** (`PUT /user-account/{id}` `{active: false}`, then `openSessionConfirmed: true`). Nothing else of that user is read; any
  other user of the headoffice stays 409 `STORE_USER_HEAD_OFFICE_DECIDES`.

**Who closes the session left open.** With the passation (`CASHIER_CHANGE` on): another cashier allowed on that POS machine takes the
drawer and closes it. Without it: **nobody but the user**, who must be active again (the headoffice switches them on, they close,
it switches them off "à la fermeture"); with `CASH_DRAWER_OWNER` = POS machine no other session opens on that machine meanwhile. The
screens say it before the confirmation. A smaller way is proposed in `roadmap/open-points.md`.

## A list held ("Liste retenue")

A list that would switch off **every active user of the headoffice a store has, two or more** (the ones who already wait for their
closing do not count; an empty list too) is more often a mistake than a decision, and would leave the store with its administrator
alone. The store **applies nothing of it** (`StoreUserPlan.holds`, `UserListWriter.Held`), neither its roles nor its new users:

- the store's state is `HELD`, with `details.count`; its Users page shows it with a button for its administrator; event `USERS_HELD`, once;
- the headoffice shows "Liste retenue" for that store, with what the list would switch off;
- **a later list that keeps one of them is applied as usual** and releases it;
- or **the store's administrator confirms** (`POST /user-account/head-office-state/confirm`, the role `ADMIN` with `write:admin-users`;
  409 `STORE_USER_NOTHING_HELD`): the list is asked again and applied at once, or at the next heartbeat. The confirmation is kept
  with the tracking row (a restart does not lose it) and is worth for that list only.

One user switched off, or one who stays, is a decision: applied as usual. A whole team replaced in one go is held too: the store's
administrator confirms it.

## The headoffice (`headoffice.storeuser`)

Tables (`db/3.13.0/update.sql`, section `users-from-headoffice`): `ho_role`, `ho_role_right`, `ho_user`, `ho_user_store` (no row: every
store), `ho_user_list` (the validation), `ho_user_report` (what each store last told), `ho_user_change` (the history), `ho_store.owner_users`.

API `/admin/headoffice/store-users`. Rights, given to ADMIN with the switch only: `read:admin-headoffice-store-users`,
`write:admin-headoffice-store-users` (it reads too). Refusals `{error, code, params}`, 403 `STORE_USER_FORBIDDEN` `{permission}`.

| Call | Right | Answer |
|---|---|---|
| `GET /` | read | `[{id, login, name, roleId, roleName, roleLabel, hasBadge, active, offNow, allStores, storeIds, mustChoose, loginLocked}]`, active first, then by name; never a password **nor the code of a badge** |
| `GET /{id}` | read | one of them; with the write right, `badgeCode` too: the only answer that has it |
| `GET /state` | read | `{validated, validatedAt, validatedBy}` |
| `GET /history?page=0&size=50` | read | `{total, page, size, rows, people}`, the last change first, at most 200 a page; its filters below |
| `GET /stores` | read, or `read:admin-headoffice-stores` | every store, below |
| `POST /` `{login, name, roleId, badgeCode, allStores, storeIds, password, mustChoose}` | write | the new user; no store named: every store |
| `PUT /{id}`, the same without the password | write | the user; the stores or the badge absent: unchanged; a blank badge: taken off |
| `PUT /{id}/active` `{active, now}` | write | the user; `now` with `active: false`: "tout de suite" |
| `POST /{id}/password` `{password, mustChoose}` | write | the user, with another first password |
| `DELETE /{id}` | write | `{deleted}`, before the validation only |
| `POST /validate` | write | the state; 409 `STORE_USER_LIST_EMPTY` without an active user |
| `GET /roles` | read | `[{id, name, label, posRole, rights, users, kept}]` |
| `GET /rights` | read | every right a store of this version has (`StoreRights`) |
| `POST /roles` `{name, label, posRole, rights}` | write | the role |
| `PUT /roles/{id}` `{label, posRole, rights, confirmed}` | write | the role; its technical name never changes; rule 14 |
| `DELETE /roles/{id}` | write | 409 `STORE_ROLE_USED` `{role, count}`, `STORE_ROLE_KEPT` |

| Code | Status | When |
|---|---|---|
| `STORE_USER_LOGIN_REQUIRED`, `STORE_USER_LOGIN_INVALID` `{max}` | 400 | none; a space or more than 50 characters |
| `STORE_USER_LOGIN_RESERVED` | 409 | `admin` |
| `STORE_USER_LOGIN_TAKEN` `{login, name}` | 409 | another user of the list has it, whatever the capitals |
| `STORE_USER_NAME_REQUIRED`, `STORE_USER_NAME_TOO_LONG` `{max}` | 400 | none; more than 100 characters |
| `STORE_USER_LETTERS` `{value}` | 400 | letters a store cannot keep (its columns are `varchar`): Latin letters only |
| `STORE_USER_ROLE_REQUIRED`, `STORE_USER_PASSWORD_REQUIRED` | 400 | |
| `PASSWORD_FACTORY`, `PASSWORD_SHORT`, `PASSWORD_IS_LOGIN` | 400 | a password of the installations; fewer than 6 characters; the login |
| `BADGE_CODE_FORMAT` `{min, max}`, `BADGE_CODE_TAKEN` `{username}` | 400 | as on a store's page |
| `STORE_USER_STORES` | 400 | neither every store nor one, or an unknown one |
| `STORE_ROLE_NAME_INVALID` `{max}`, `STORE_ROLE_LABEL_REQUIRED`, `STORE_ROLE_RIGHTS` `{rights}` | 400 | |
| `STORE_ROLE_RESERVED`, `STORE_ROLE_TAKEN` `{name, role}` | 409 | `ADMIN`; the technical name of another role |
| `STORE_ROLE_EMPTY` `{role}` | 400 | no right ticked |
| `STORE_ROLE_LOSES_RIGHTS` `{role, rights, users, stores, till}` | 409 | rule 14, until `confirmed: true` |

An error of the page is written in the log by its class and where it happened, without its message nor its stack trace (they may quote a row).

**The history** (`HoStoreUserHistory`, in the transaction of the change). `{id, changedAt, changedBy, action, code, name, changes}`, `action`
`VALIDATED`, `CREATED`, `CHANGED`, `SWITCHED_ON`, `SWITCHED_OFF`, `PASSWORD_GIVEN`, `DELETED`, `ROLE_CREATED`, `ROLE_CHANGED`,
`ROLE_DELETED`; `changes` `[{field, old, new}]`. A badge is said `GIVEN`, never its code. A switch-off says `when`: `NOW` or `AT_CLOSING`.
Its filters, done by the server with the pages (`ChangeFilter`, shared with the sellers and the payment methods; each one alone or together):
`from` and `to` (YYYY-MM-DD, both days included), `action` (one of the above), `by` (who did it, as written), `text` (a part of the login or
of the name, of the role's name for a role; any case, `%` and `_` are letters) and `kind`: `USER` (the six actions on a user) or `ROLE` (the
three on a role); the validation is neither. An unknown action or kind gives no row; a day that cannot be read is no filter. `people`: everybody
who appears in the whole history, whatever the filters (the start writes the two first roles as `System`).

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
| `HELD` | "Liste retenue": `reason` `HELD`, `details` `{count}`; nothing applied there (above) |

- `conflicts`: `[{login, name, reason, storeName, holder}]`, `reason` `OTHER_NAME` (rule 6, `storeName`: whose it is) or `BADGE_TAKEN`
  (rule 9, `holder`: whose login).
- `toSettle`: `[{login, name, role}]`, rule 7. `closing`: the users who will be inactive once their session is closed.
- A person of `expected.takenOver` may be `reactivated` (rule 5); one of `expected.switchedOff` may be `now` ("tout de suite").
- `expected`, while the store has not its list: `{created, takenOver, switchedOff, roles}`, **what the list will do there, before the
  validation too** (`StoreUserPlan`, the rules the store applies, run on what the store told). `roles`: `[{name, label, created, added, removed}]`.

## The store (`UsersDownHandler`, `UserListWriter`)

- One record of the copies down `USERS`: the roles, and the active users of this store (`StoreUserListDTO`), its version made from its
  content. The heartbeat answer tells the version; another one than the store's: pulled at once. Written whole in one transaction, or not at all.
- The store tells its users and roles in its heartbeat, only when they changed: login, name, role, active, a mark of the badge (never its code).
  The mark is keyed (`StoreUserPlan.badgeMark`: HMAC-SHA256, 16 characters) with a secret the two sides already share, the SHA-256 of the
  store's `headoffice.api-key` (`StoreUserRules.markSecret`; the headoffice keeps exactly that text, `ho_store.api_key_hash`). Who reads
  what a store told cannot try badge codes against it, and two stores never tell the same mark. Another key for the store: other
  marks, told again at the next heartbeat. Limit: who has the whole headoffice database has both the secret and the marks.
- A user whose first password did not come is created at the next heartbeat, never without a password.
- Columns of `user_account`: `head_office_key` (the headoffice's user this one is; null: the store's own), `head_office_password` and
  `head_office_badge` (the numbers of the last ones received), `password_to_choose`, `switch_off_waiting`; of `app_role`: `head_office_key`.
- **Read only**: a user or a role of the headoffice (409 `STORE_USER_HEAD_OFFICE_DECIDES`, `STORE_ROLE_HEAD_OFFICE_DECIDES`: change,
  password, badge, deletion), and no new user nor role. The store's own users and roles, `admin` included, are changed as before.
- **The users allowed on a POS machine** stay chosen in the store (`pos-machines.md`): a new user of the headoffice is allowed there first.
- `GET /user-account/head-office-state` (`read:admin-users` or `read:admin-roles`; 404 where the store decides): `{state, version,
  receivedAt, conflicts, unknownRights, reason, details}`; `state` `RECEIVED`, `WAITING`, `REFUSED`, `ERROR`, `HELD` (`details.count`),
  `HEAD_OFFICE_NOT_READY` (not validated, or an older headoffice), `HEAD_OFFICE_OFF` (no `user.enabled=true` there: the store keeps its users).
- `POST /user-account/head-office-state/confirm`: "A list held", above.
- Its event log: `USERS_RECEIVED` (what the list changed), `USERS_REFUSED`, `USERS_HELD` (held, then confirmed), `USER_DISABLED` for a
  switch-off after a closing or at once.
- **An account with the role `ADMIN` is changed by an administrator only** (`UserAccountAPI`, every installation): its password, role,
  badge, active, its deletion; 403 `ADMIN_ACCOUNT_ADMIN_ONLY` `{username}` for anybody else, whatever the rights of their role.

## The screens (front `libs/ho-store-users.js`, `tools/ho-users-check.mjs`)

- **The headoffice**: menu Paramètres, "Utilisateurs des magasins" (`StoreUsersManagement.vue`, `/headoffice/settings/store-users`), four tabs.
  - Utilisateurs: each one's stores, and where these are with them. A click opens their window; "Donner un nouveau premier mot de passe" is a
    button of its own there, with its warning: the user is signed out at once, also in the middle of a sale. A badge's code is shown
    in its field only, read with the user's detail for who may change them (the list says "Oui" or "—"; without the detail the field
    is not shown and the badge is not sent); a password never again. The first password has its rule under the field, and the server's
    refusal is said on the field. Switching off asks "À la fermeture de sa session" or "Tout de suite", and says who closes the session
    left open; a user who waits for the closing may be switched off at once after.
  - Rôles: saving a role that loses rights names them, the users and the stores first ("Enregistrer quand même"); the till right has its
    own sentence.
  - Rôles: the store's own Roles page (`RoleManagement.vue`, `storeRoles`), with every right a store may have, whatever the headoffice's modules.
  - Magasins: a block per store (`StoreUsersPreview.vue`; the reason of its state, "Liste retenue" too, on the whole width under its name): refused, to settle, roles, created, taken over, switched off, waiting for a closing,
    unknown rights; "réactivé" beside a taken over account that was inactive, "tout de suite" beside a user switched off at once,
    "Liste retenue" with its reason on a store that holds its list. "Aperçu et validation" shows the same before the first sending; its
    question names the stores where a role loses rights and the administrators who will no longer be.
  - Historique (`PaymentMethodHistory.vue`): the card "Filtres" (period, action, who did it, "Utilisateur" or "Rôle", a search) and the lists'
    footer; the server filters and gives the pages, 10 changes a page, a change with all its fields on one page.
  - The lists' card "Filtres" on the tab Utilisateurs: Magasin (who is addressed to it, "Tous les magasins" included), Rôle, Badge (avec / sans),
    Réception: "Reçu", "En attente" (also the closing of a session), "Refusé" (the list refused, an error, a list held, another name there, a badge
    refused), "Non envoyé" (the list not validated, or no store that follows); with a store chosen, the reception in that store. The list is read
    whole and filtered in the page (`userInFilters`). 3.14.0: the search and the state (the active ones at first) are in the card too, first;
    "Effacer les filtres" gives the page as it opens; the card says "38 sur 41" when a filter hides some. The search of the tabs Rôles and Magasins is in their card.
  - The tabs Rôles and Magasins have the lists' footer and a search (`AdminListPage` `embedded`): the roles by their name, the stores by their code
    or name (`storesMatching`, `StoreUsersPreview`'s `storeIds`). The store's own Roles page has the same search and pages.
- The Stores page: an orange badge while a store has not the list (held too), the state and its reason in the details.
- **A store that follows**: the pages Utilisateurs and Rôles say the state of the list. What is the headoffice's has a badge and opens read only.
  "À régler" on each active user absent from the list, all of them named on top. A headoffice user who waits for the closing of their
  session has one more button, "Désactiver maintenant": the question `USER_HAS_OPEN_SESSION` of the store's own users, then switched off.
  A list held: the message says it on both pages; the Users page gives the store's administrator "Confirmer la liste retenue" (one
  question with the number of users), and tells anybody else who confirms.

## To switch it on

1. **The headoffice**: `db/3.13.0/update.sql` (again on a database already at 3.13.0), the WAR, `user.enabled=true`, a restart; sign out
   and in again to see the menu.
2. Look at the two roles, then create the users: **the same login and the same name as in their store** to take them over.
3. **The stores**: the script (again), the WAR, `ownership.users=HEAD_OFFICE`, a restart. Nothing changes for their users yet.
4. **The preview**, store by store: the rights each role loses, the logins with another name, the badges taken, who stays "À régler".
5. **Validate.** Then allow the new users on the POS machines, in each store.

The hashes and the badges go over the link of `headoffice.url`: use `https://`, or a private network.

**Who has it (3.13.0).** Only ParaFendri's headoffice file has its line (`configs/customers/parafendri-headoffice.properties`,
`user.enabled=true`): the page is shown there and nothing is sent, because no store file has `ownership.users` (ParaFendri's stores stay
`LOCAL`). Each store joins by its own line, one at a time, after its preview. The record of the installations follows
(`installation-beans.txt`: the four classes of `headoffice.storeuser` at ParaFendri's headoffice; `configuration-keys.txt`).

## Tests

`StoreUserPlanTest`, `StoreRightsTest`, `UserKeyTest`, `UserAccountApiAccessTest` (core), `HoStoreUserTablesTest` (the script against
Hibernate's tables), `StoreFollowsUsersTest` (the whole store application), `StoreUsersRoundTripTest` (network-tests: both sides; after each
test no password, hash nor badge in the logs, the events, the histories, the journal, the heartbeats). The tests named "Review, finding
N" are the corrections of the review of 2026-12-29.
