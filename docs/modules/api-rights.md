# The rights of the API (3.12.0)

Step 3. Hiding a page never protected its address: anybody signed in could call it. Now **every address that is not a read has one of three
states**, in one file, and one guard stands in front of all of them.

## The list: `core/src/main/resources/api-rights.txt`

`METHOD /address | in a store | in a headoffice`

| Column | Means |
|---|---|
| `read:admin-x` | the right of the page that uses the address, or of its button when the page asks one |
| `read:admin-x or read:admin-y` | several pages use it: any one of the rights is enough |
| `OPEN why` | a sign-in is enough, and why |
| `CLOSED` | nobody: no screen, no job, no application uses it there |
| `-` | this application does not have the address |

- **No right was created and no role changed.** The rights are those of the Roles page.
- Open on purpose: the sale, the held ticket, the return, the exchange, the own session, the drawer, the cash movement, the badge, the "Gestion"
  visit, the member created at the till, the till's prices and events. They keep the checks they make themselves (till rights, badge).
- `/ho/**` is another door, with the key of the store (`HeadOfficeApiSecurityConfig`): the guard is not on it, the list only says so.
- The reads (`GET`) are not in the list, but the Excel files of the lists (3.14.0, their own block, `list-exports.md`): a read that has a line is guarded as the
  others, every other read passes. No `GET` changes anything.

**A new address**: add its line. Until then `ApiRightsListTest` fails (store and headoffice), and at run time it is treated as a missing right.
The test also fails on a line whose address is gone and on a right that no role can have.

## The guard: `core.security.ApiRightsGuard`

It runs before the controller, once the sign-in is accepted. **It asks the database nothing**: the number of the role comes with the
query the sign-in already makes (`UserAccountRepository.findSignInState`), the rights of the roles are kept in memory (`RoleRights`):

| Change | Seen |
|---|---|
| a right given | at once: a right that seems missing is always read again before anything is said |
| a role changed on the Roles page | at once |
| a right taken away by a script | within a minute |
| another role given to a user | at once |

A visit ("Gestion") has the rights of the visitor. The checks the addresses made before are unchanged and come after.

## `apirights.mode`

- **`LOG` (default): nothing is refused.** The log (`backend.log`) says what would be, **one line per user and address per day**, and never what the
  request holds:
  `Rights of the API: PUT /item/{id} needs read:admin-item-management; user cash1, role POS_USER (it passed, apirights.mode=LOG)`.
  After a restart a line may be said again. Nothing goes to the Journal.
- **`REFUSE`**: 403 `{error, code: RIGHT_MISSING}`, `error` in three languages (the front: `serverErrors.RIGHT_MISSING`). The same line, once a day,
  ends with `(refused)`. The database does not answer while a role must be read: 503 `SIGN_IN_NOT_CHECKED`, never "no right".
- Another value: `LOG`, and a WARN line at the start.

**Going to REFUSE**: leave LOG for some weeks at the customer, then search `Rights of the API` in the logs. A line is either somebody
who must not (nothing to do), or a role that needs a right (tick it on the Roles page), or a mistake of the list (correct it). No
line of the last two kinds left: `apirights.mode=REFUSE` in the outside file and restart.

## Choices to know (accepted by Zein)

- `POST /loyalty/member`: open in a store, the cashier creates members; at a headoffice, where no cashier works, the right of its members page.
- `POST /cashier-session/verify` (final closing) asks the right of its page, Sessions history. The Roles page has a right "Clôturer la session"
  (`read:verify-session`) that nothing reads.
- `POST /purchase-header/process-purchase` in a store: New purchase or Purchases history, whose page has the button.
- `/location` and `/item/{id}/own-price` are closed at a headoffice: no page there uses them.
- The ERP jobs keep their own check too (the ADMIN role).

## Tests

- `ApiRightsListTest` (store, headoffice): the list against the code. `ApiRightsGuardTest`: the lines, the refusals, the memory, the database down.
- `ApiRightsDayTest`, by the real path, in LOG and in REFUSE. Store alone and store of a headoffice: a day of a cashier and of a responsible
  makes no line and loses no action; a price, an item, a promotion, a stock, points and a setting changed by a cashier make one line each, and
  change nothing in REFUSE. There and on a headoffice: every address called with each role answers and logs what the list says.
