# Till rights and badges

The design of 3.1.0 (till authorisation, steps S to E). A till right belongs to the role; a badge is a credential that
lends its owner's role rights at the till; the server checks the rights on the requests that do the actions, and logs
every pass. The history of the steps is at the end.

## The eleven actions

Five since 3.1.0 (step C: `BadgePermission.STEP_C`), the sixth, `CASH_MOVEMENT`, since 3.2.0 (POS machines step 5:
`cash-sessions.md`, "Cash movements"), `REMOVE_LINE` and `EMPTY_CART` since 3.6.0 (`BadgePermission.CART`, below),
`CASH_REFUND` and `ISSUE_RETURN_VOUCHER` since 3.9.1 (`BadgePermission.RETURN_TYPES`, "A return's type" below),
`RETURN_WITH_GIFT` since 3.12.0 ("A return without the gift" below).

`BadgePermission` (core) is the one registry: the constant name is what the database stores and what the till sends,
`key()` the role permission, `checkedOnRequest()` whether one request does the action (step D). `GET /config` serves
it as `tillActions: [{code, key, checkedOnRequest}]` (empty on a head office, which has no till); the frontend keeps no
list of its own (labels: i18n `pos.badge.permissions.<code lower case>`).

| Code | Role permission | Where | Checked on the request |
|---|---|---|---|
| `CONSULT_CUSTOMER_LIST` | `till:consult-customer-list` | the till's Customers button, the payment page's customer chip, the customer list | no |
| `MAKE_RETURN` | `till:make-return` | the till's Returns button and the return screen; the one right of an exchange that gives nothing back | `process-return`, `/exchange` |
| `CASH_REFUND` (3.9.1) | `till:cash-refund` | "Traiter le retour" with the cash refund, on top of `MAKE_RETURN` | `process-return` (`TillRightsGuard.checkReturnType`) |
| `ISSUE_RETURN_VOUCHER` (3.9.1) | `till:issue-return-voucher` | "Traiter le retour" with the voucher, and "Valider l'échange" when its rest is kept as a voucher, on top of `MAKE_RETURN` | `process-return`, `/exchange` (the same) |
| `RETURN_WITH_GIFT` (3.12.0) | `till:return-with-gift` | a return or an exchange of a line of a ticket that holds the gift of a linked offer, while that gift is not returned, or of a part of the line of a gift at a percentage, on top of `MAKE_RETURN` | `process-return`, `/exchange` (`TillRightsGuard.checkReturnWithGift`) |
| `APPLY_LINE_DISCOUNT` | `till:apply-line-discount` | the line discount dialog (till) | each manual line discount of a sale or pending request (3.12.0: a discount per item changed while the cart was open is no right: 409 `ITEM_DISCOUNT_CHANGED`, `pricing.md`) |
| `APPLY_TOTAL_DISCOUNT` | `till:apply-total-discount` | the total discount dialog (payment page) | the manual header discount of a sale or pending request |
| `CLOSE_SESSION_WITH_DISCREPANCY` | `till:close-session-with-discrepancy` | closing a session whose counted cash differs from the expected cash | the close |
| `CASH_MOVEMENT` (3.2.0) | `till:cash-movement` | the till's "Mouvement de caisse" (cash out of / into the drawer) | `POST /cash-movement` (`TillRightsGuard.checkCashMovement`: the role, else the grant; the movement keeps who authorised it) |
| `REMOVE_LINE` (3.6.0) | `till:remove-line` | a cart line's bin; the minus button at a quantity of 1 or less (the line goes) | no |
| `EMPTY_CART` (3.6.0) | `till:empty-cart` | "Vider le panier" (after its confirmation); a held ticket taken back while the cart has lines | no |

### A return without the gift (3.12.0)

A linked offer gives a piece for other pieces bought (`promotion.md`, "Linked offers"). On a ticket that holds such a gift,
giving back any other line while a gift is not returned asks `RETURN_WITH_GIFT`: the customer would keep the gift without
what bought it. The gift of a ticket is a line whose promotion is a linked offer (the free line, or the line at the offer's
percentage); it is returned when every piece of it is, by the returns of before and this one together. The gift alone, or a
return that holds every gift of the ticket, asks nothing more than any return.

**A part of the line of a gift at a percentage** asks it too: the line holds the reduced piece beside the others, and the piece kept
may be that one (3 x 60, one at -50 %, pay 150; 2 given back). The whole line asks nothing. A free gift has a line of its own: a part of
its free pieces pays nothing and asks nothing.

- The right is checked after `MAKE_RETURN` in the same request, as a return's type: the logged user's role holds it; else
  the badge that authorised this return belongs to a role that holds it (one scan is enough); else the grant of its own scan,
  sent as `giftGrant` in the return's body (`returnRequest.giftGrant` for an exchange); else 403 `TILL_RIGHT_REQUIRED`
  with `action: RETURN_WITH_GIFT`, nothing written.
- A ticket of another store (exchange): the same rule, the gifts known by the promotion codes of its lines that are linked
  offers in this store.
- ADMIN and RESPONSIBLE of a new store database, never POS_USER (`GIFT_RETURN_PERMISSIONS`); those of a database of before:
  from `db/3.12.0/update.sql`, section `return-with-gift-right`, once, when the right is created (the database keeps it in
  its extended property `zsretail.return-with-gift-right`). A right taken away on the Roles page stays away: neither a second
  run nor a start gives it back, to ADMIN either. Label: "Retourner un article sans le cadeau de son offre".

### A return's type (3.9.1, ZEN)

A store may let the cashier make an exchange alone and ask the responsible's badge for a cash refund or a voucher.

| What the customer leaves with | Rights |
|---|---|
| cash (`SIMPLE_RETURN`) | `MAKE_RETURN` + `CASH_REFUND` |
| a voucher (`RETURN_VOUCHER`) | `MAKE_RETURN` + `ISSUE_RETURN_VOUCHER` |
| an exchange, the new items worth as much or more | `MAKE_RETURN` |
| an exchange, the new items worth less, the voucher allowed: the rest stays on a voucher | `MAKE_RETURN` + `ISSUE_RETURN_VOUCHER` |
| an exchange, the new items worth less, the voucher not allowed: the customer gives the rest up | `MAKE_RETURN` |

- **When**: `MAKE_RETURN` opens the screen, as before; the type's right is asked when the cashier validates (the return
  screen, or the payment page of an exchange: its rest is known only there). Cancelled: nothing recorded, the screen stays.
- **One scan for one return**: the badge whose grant gave `MAKE_RETURN` to this very request covers the type too when its
  owner's role holds it (a second `BADGE` row of `badge_scan_log`, no second grant). The till then asks nothing; if the
  owner's role lacks it, the 403 names the type's right and the till asks a badge holding it. Otherwise (the cashier's own
  role holds `MAKE_RETURN`) the type's scan gives its own grant, sent as `typeGrant` (`returnRequest.typeGrant` of an
  exchange). The used grant is kept on the request by the guard (`returnGrantUsed`, never read from the JSON).
- **The server** checks before anything is written (an exchange: after its return and before its new ticket, the
  transaction rolled back on a 403).
- **Who holds them**: every role of a new store database; the roles holding `till:make-return` from the section
  `return-type-rights` of `db/3.9.1/update.sql`, once (a second run never gives back a right taken away); on a store
  upgraded from before 3.1.0, a role given `MAKE_RETURN` by `TillRightsMigration`, which runs after the scripts. ADMIN does
  not get them back at a start, as `till:make-return`.

### Removing a line, emptying the cart (3.6.0, ZEN)

The cart is the browser's (Vuex): no request removes a line, so the two rights follow the customer list's pattern. A
role holding the right passes, logged by `POST /badge/pass` (a ROLE row of `badge_scan_log` per line removed; 403
`TILL_RIGHT_REQUIRED` when the role lost it since the login: the popup); otherwise the badge popup, its scan the pass
(`TILL_RIGHT_USED` / `TILL_RIGHT_REFUSED` with the event log on). Refused or cancelled: nothing leaves the cart.
`CART_LINE_DELETED` / `CART_CLEARED` are written only once the right passed.

The ways a line leaves the till's cart (`ItemSelection.vue`), and what asks:

| Way | Right |
|---|---|
| the bin of a line (any line: RFID and bulk lines too, which have no minus button) | `REMOVE_LINE` |
| the minus button at a quantity of 1 or less (2.2.1: the line goes; above 1 it moves by 1, 1.5 to 0.5, nothing asked) | `REMOVE_LINE` |
| "Vider le panier" (the cart header's bin, then its confirmation) | `EMPTY_CART`, after the confirmation |
| "Tickets en attente" → "Continuer" while the cart has lines (the held ticket replaces the cart) | `EMPTY_CART`, the list staying open behind the popup; refused, the cart and the held ticket stay |
| "Tickets en attente" → the red cross of a ticket (its lines go with it), then its confirmation | `EMPTY_CART`, after the confirmation, **checked by the server** on the request ("A pending ticket cancelled" below); the popup cancelled, the ticket stays pending |
| a quantity typed as 0 | none: refused as before (`parseQuantity`, the box back to the line's quantity), nothing leaves |
| the sale validated, the ticket put on hold, the table's ticket saved, the logout | none: the system's (the logout is `CART_LEFT_AT_LOGOUT`) |
| a page reload or the browser closed (the cart is in memory) | cannot be asked; `CART_LOST_ON_RELOAD` at the next opening |
| a reprice (free pieces, promo code, customer, convention card), an RFID read, the payment page | none: they never remove a line (free pieces are inside their line; a read only adds) |

No keyboard shortcut removes a line or empties the cart. Left out, and going around the rule: the table screens
(opening a new table sets an empty cart, the split bill clears it; no customer uses tables). Leaving a table whose cart
was emptied cancels its ticket, and asks `EMPTY_CART` as any cancel.

**A pending ticket cancelled** (3.6.0, the screen tests of 2026-12-04: a cashier without `EMPTY_CART` could park a cart
and cancel the ticket, with no badge). `POST /sales-header/cancel-pending/{id}` needs `EMPTY_CART`, on the server
(`TillRightsGuard.checkPendingCancel`, before anything is written): the user's role holds it → cancelled, one `ROLE` row
of `badge_scan_log`; else the body's `tillGrant`, the grant of a badge scan → cancelled, the grant used (`consumed_by_ref`
"PENDING CANCEL <number>"), one `BADGE` row and `TILL_RIGHT_USED`; else **403** `TILL_RIGHT_REQUIRED` (`EMPTY_CART`),
`TILL_RIGHT_REFUSED`, and the ticket stays pending. `PENDING_DELETED` names the badge's owner by itself. The same rows
as "Vider le panier" writes. `EMPTY_CART` is otherwise not checked on a request and its scan gives no grant: the till
asks this scan "for a request" (`POST /badge/scan {..., forRequest: true}`; `requireTillAction(..., {forRequest: true})`),
which gives the grant and leaves the pass to be logged by the request, as for an action checked on its request. Only
`EMPTY_CART` accepts `forRequest`, and only with an open session (`TillGrantService.grantedForRequest`); the ticket in
the cart keeps its lines when its pending ticket is cancelled, only its pending number is dropped.

A role change (a right ticked or removed on the Roles page) reaches a user at their next sign-in: the till's rights
are the login's; until then the server, which reads the role on each request, has the last word.

Every role of a new store database holds both (`ZZDataInitializer.CART_PERMISSIONS`, the cashier's too); ADMIN of every
store gets them at each start (an administrator's badge opens them even where the script was not run; restricted on
the Roles page, ADMIN gets them back at its next start); the roles of a database of before get them from the section
`till-line-rights` of `db/3.6.0/update.sql` (every role lacking them, only on the pass from 3.5.0: a later run never
gives them back to a role restricted since). A store restricts them on the Roles page ("Actions de caisse").
`TillRightsMigration` never gives them.

## The rights are the role's

- A role holds a right when its permissions (`app_role_permission`) hold the key. The Roles page shows them in the
  "Actions de caisse" block (from `tillActions`); `GET /app-roles/permissions` lists them after the page permissions.
- 3.2.0: a role is written only with the Roles page's rights: `POST` / `PUT /app-roles` need `write:admin-roles`,
  `DELETE` `delete:admin-roles`, on a head office `read:admin-headoffice-roles`, else 403 (`AppRoleAPI`; before, a
  cashier could give their own role every right). The store page hides its create / save and delete buttons without
  them. The reads stay open to any logged user. ADMIN of a store gets the two keys at each start when missing.
- They reach the till with the login's `permissions`, as the page permissions (CASL ability `till` on
  `<key without "till:">`). A role edited takes effect at the user's next login; until then the server, which reads
  the role on each request, has the last word (a 403 asks for a badge).
- A new store database gives the five rights to every role (ADMIN, RESPONSIBLE, POS_USER: `ZZDataInitializer`
  `TILL_PERMISSIONS`); a store restricts them on the Roles page. A head office has none. 3.6.0: the two cart rights
  too (`CART_PERMISSIONS`; "Removing a line, emptying the cart" above).
- 3.2.0, `till:cash-movement`: ADMIN and RESPONSIBLE of a new store database, never POS_USER (a cashier asks a badge);
  ADMIN of every store at each start (`CASH_MOVEMENT_PERMISSIONS`, `addMissingPermissions`); the roles ADMIN and
  RESPONSIBLE of a database of before from `db/3.2.0/update.sql` step 16. The migration of step C
  (`TillRightsMigration`) gives the five only, never this one. Listed on the Roles page in "Actions de caisse" with the
  five (from `tillActions`).
- **Administrator** (step E): the user of the system role named `ADMIN` (`core.security.SystemRoles`; the frontend's
  `isAdminUser` in `@/auth/utils`). A custom role is never one, whatever its permissions. The administrator has no
  till exception: he passes because his role holds the five rights. He alone gives or removes the ADMIN role, and opens
  the ERP admin pages.

## The badge is a credential

- A user's badge: `badge_code` (unique when not null, `ux_user_account_badge_code`), an expiry, revoked or not; the
  Users page keeps the code, Generate, the expiry and Revoke / Reactivate. No list per user (step C).
- **3.13.0, users from the headoffice** (`store-users.md`): the headoffice gives the badge of its users, the store cannot change it (409
  `STORE_USER_HEAD_OFFICE_DECIDES`). A badge somebody else has in the store is refused for that user alone, who keeps the one they had.
- **What a code may hold** (3.13.1, for the badges ParaFendri had already printed): 1 to 50 characters (the columns of the scans), accents and
  spaces inside included, of Latin letters only (windows-1252, `StoreUserRules.latin`): the columns would keep Arabic letters as `????`
  (`BadgeService.validateBadgeCode`; 3.13.0: 6 to 50 visible ASCII characters). The spaces around it are removed when it is given and at
  every scan (`BadgeService.trimmed`, the same characters as the front's `trim()`). The rule is asked when a code is
  given (`POST` / `PUT /user-account`, the users of the stores at the headoffice), never at a scan nor when a store receives its list, and not
  for the code a user already has. Refused 400: `BADGE_CODE_FORMAT` (`min`, `max`) or `BADGE_CODE_TAKEN` (`username`, who has it).
- **A code of 1 or 2 characters** is read on the badge side only: scanned on the "Mot de passe" side it is taken for typing
  (`scan-keys.js`, `SCAN_MIN_KEYS_BEFORE_ENTER`). Left as it is (Zein, 2026-12-31).
- **Upper and lower case**: SQL Server compares the codes under the database's collation, and those of ZS Retail (French_CI_AS,
  SQL_Latin1_General_CP1_CI_AS) ignore the case. So `N8pE%XCkvLqz` and `n8pe%xckvlqz` are one code: two badges that differ by
  the case only cannot be given to two users (`BADGE_CODE_TAKEN`), and a scan whose case is changed (Caps Lock) still finds its user.
  They also take `²` for `2` and `œ` for `oe` (not `é` for `e`). The headoffice asks its own database too (3.13.1, `HoStoreUsers.holderOf`):
  two such badges in one list would break the unique index of every store.
- **The scanner is a keyboard**: it must be set to the keyboard layout of Windows. Set to another one it types other characters (`é` for `2`
  on a French keyboard). Since 3.13.1 such a code is accepted when it is given, and then known only where the scanner and Windows are set the
  same way: before giving the badges, scan one in Notepad and compare it with what is printed. `^`, `~` and the grave accent are dead keys
  on a French keyboard: not to be printed on a badge.
- The code is a secret: it grants a till right. Since 3.1.2 it is not written in an entity's JSON nor in a `toString`
  (`UserAccount.badgeCode`), and the Users pages read it from `/user-account`, behind `read:admin-users`
  (`write:admin-users` for the badge actions; on a head office `read:admin-headoffice-users`). Before, any logged user read
  every code. `POST /badge/scan` stays open to the till, with a code from a real badge. It is sent in a body, never in an address (the server's logs), the search of the scan history included. The Users page needs the code
  in its answers: it shows it and sends it back on a save, so the DTO's field is not write-only.
- Scanned at the till (`POST /badge/scan {badgeCode, permission}`), it opens the action when, in this order: the code is
  known (`BADGE_NOT_EXISTS`), not revoked (`BADGE_REVOKED`), not expired (`BADGE_EXPIRED`), its owner active
  (`BADGE_OWNER_INACTIVE`), and its owner's role holds the right (`BADGE_NO_ACCESS`).
- For an action checked on its request, a successful scan answers a **grant** (below); for the customer list none.

## At the till (frontend)

- One helper, `src/services/tillAuth.js` `requireTillAction(action, {sessionId, reuse, forceScan, reason})`, resolves
  with an Authorisation `{action, grantedBy: ROLE | BADGE, badgeOwnerId, badgeOwnerName, badgeCode, grantToken, at}`
  or rejects `TillAuthCancelled`. The decision is the pure `decide()` of `till-auth-rules.js`: the role holds the
  right (the login's abilities) → ROLE, no popup; else the one popup `TillAuthPopup.vue` (mounted once in the layout).
- A pass on the role's right of the customer list is logged by `POST /badge/pass {action}` (403
  `TILL_RIGHT_REQUIRED` when the role lost the right: the popup); for the other four the request logs it.
- A grant is good for one gesture: every opening of a discount dialog asks; the Returns and Customers buttons hand
  their authorisation to the next screen in memory (30 s), never in the URL.
- The grant goes with the request: a line discount's on its cart line (`tillGrant`), the total discount's in the order
  summary, the return's and the close's with them. `withTillRights(send, attach)` sends a request again after a 403
  `TILL_RIGHT_REQUIRED`, once a new badge is scanned (the popup says the server asked); cancelled, nothing is done and
  the screen stays as it is (the table grid too).
- Closing with a difference: the first close answers `CASH_DISCREPANCY` (3.9.0: the amounts expected and missing only with "Voir montants session"); the warning offers "Confirm
  and close" to a role holding the right (`discrepancyConfirmed`), "Force close" (a badge, `tillGrant`) to anyone else.
- `tools/till-auth-check.mjs`: the table of the rule (role right × badge state × action, the roles of day one) and
  the 403 as the screens read it.

## On the server (store)

- **The grant** (`till_grant`, `TillGrantService`): 32 random bytes (base64url, 43 characters) for the till; the table
  keeps the SHA-256 only. One action, the scanning user's open session, used once (a conditional update: two requests
  cannot both use it), good until used, until the session is no longer the open one, or `TILL_GRANT_MAX_MINUTES` after
  the scan (General Setup, stores, **240** by default; not a positive number: 240). The row keeps who scanned, the
  owner, the badge code, `consumed_at` and `consumed_by_ref` ("SALE ...", "PENDING ...", "RETURN of ...", "CLOSE ...").
- **The check** (`TillRightsGuard`, inside the request's transaction, before anything is written), per action of the
  request: the logged user's role holds the right → it passes, logged once per request (ROLE); else a valid grant
  came → it passes, the grant is used, the pass logged (BADGE); else **403** `{error: TILL_RIGHT_REQUIRED, action,
  reason, lineIndex?}` and nothing of the request is kept. `reason`: `NO_GRANT`, `GRANT_UNKNOWN`, `GRANT_USED`,
  `GRANT_EXPIRED`, `GRANT_OTHER_SESSION`, `GRANT_OTHER_ACTION`.
- **Which discounts**: every discount (a percentage or an amount above 0.001), per line (`SaleLineDTO.tillGrant`) and
  for the header (`ProcessSaleRequestDTO.tillGrant`), on `process-sale`, `save-pending`, `update-pending/{id}`,
  `complete-pending/{id}`, unless the server verifies its source: `PROMOTION` with its promotion (`promotionId`,
  existing and active; the header's: its cart promotion); `SALES_PRICE` or `SALES_DISCOUNT` when the price list
  (`PricingService`, as `POST /price-calculate`) gives the item, for the request's customer (else the stored ticket's,
  else the default customer, as the price calculation), a discount at least the line's percentage, and the amount
  sent is not more than that percentage of the line, VAT included (3.12.0, to the millime; an amount alone: the listed percentage;
  with the ERP's discounts off it never passes). A source missing,
  unknown or not verified counts as `MANUAL`. The split payment of a table ticket takes its lines from the stored ticket.
- **Pending tickets keep their sources**: `save-pending` and `update-pending/{id}` store each line's `discount_source`
  and promotion, and the header's, as a completed sale does (the columns of `sales_line` and `sales_header`); the till
  sends them again when it recalls the ticket (the pending list and the table grid). A ticket parked before has none:
  its discounts count as `MANUAL`, and pass as long as they are not above what it held (below).
- **A pending ticket keeps what it held**: saved again or completed, a discount not above the stored one (same item;
  not a larger percentage with an amount that is not above it (3.12.0), or not a larger amount) passes: it was authorised, and logged, when stored (a ticket parked
  before the upgrade too). A new ticket is credited nothing.
- **A pending ticket cancelled** (3.6.0, `cancel-pending/{id}`, the optional body `{tillGrant}`): `EMPTY_CART`, the
  role's (ROLE) or a grant asked for the request (BADGE), else 403; "Removing a line, emptying the cart" above.
- **Closing with a difference** (`CashierSessionService.checkCashDiscrepancy`, 3.9.0: on the closing cashier's own part when the drawer was counted at a
  change of cashier, `cashier-change.md`; `ENABLE_CASH_DISCREPANCY_CHECK`, a
  difference above 0.01): a confirmation from a role holding the right (ROLE), or a grant (BADGE); neither: 400
  `CASH_DISCREPANCY` (the warning); a confirmation without the right or a grant not valid: 403.
- The head office is unchanged: no till, no grant; its copies of the sales are built from the entities.

## The log

- `badge_scan_log`, one row per pass and per refused scan: `granted_by` `ROLE` (a pass on the logged user's own role
  right: no badge code, the owner is the user himself) or `BADGE` (a scan); the action, who, the owner, the session
  (the server's, never the till's), success or the refusal reason.
- A successful scan of an action checked on its request writes no row; its pass is logged when the request uses the
  grant (a scan whose action never happens leaves no pass). The customer list's scan is its pass. 3.6.0: the same for
  an `EMPTY_CART` scan asked for a request (a pending ticket's cancel); a plain `EMPTY_CART` scan ("Vider le panier")
  is its pass, as before.
- 3.4.0, with the event log on (`docs/modules/event-log.md`, "Step 3"): each badge pass also writes `TILL_RIGHT_USED`,
  and each refused scan, each request refused 403 `TILL_RIGHT_REQUIRED` and each refused `POST /badge/pass` writes
  `TILL_RIGHT_REFUSED`. A pass on the role's own right writes no event. `badge_scan_log` is written as before.
- The Badge scan history page (`read:admin-badge-scan-history`, else 403): flat rows (`BadgeScanLogDTO`, never a badge
  code), newest first (3.6.0: ordered by the server, `timestamp` then `id` descending; before, each page was sorted
  alone and page 1 held the table's oldest rows), read by `POST /badge/scan-history` (the code searched in the body), filters by badge code, user, action, success, `grantedBy` and dates;
  an "Accordé par" column; CSV export. The
  statistics (`/badge/scan-statistics`, the tiles Total / Accordés / Refusés / taux) count every row of the period, ROLE
  and BADGE, as the list shows them.

## Upgrade (day one)

Nothing changes for anyone on the day of the upgrade until an administrator edits a role:

- **Step C, once per store** (`TillRightsMigration`, marker `TILL_RIGHTS_MIGRATED`, a read-only General Setup row with
  the date and the matrix): a role gets a right when every active user of the role passed it before without a badge:
  an admin (the 2.2.2 enum ADMIN) the five; nobody else while `ALWAYS_SHOW_BADGE_SCAN_POPUP` was on; else the actions
  of his card's list with a valid badge, never the close with a difference. The role named ADMIN gets the five; rights
  are only added; the matrix is logged at INFO. The setting is read once, then its row deleted. Matrix of the local
  copies (2026-10-18): Store A (EMTOP copy, setting on) ADMIN the five, RESPONSIBLE / POS_USER / CONTROLE none; the
  other store copies ADMIN the five, RESPONSIBLE consult-customer-list, make-return, apply-line-discount,
  apply-total-discount, POS_USER none.
- **Step E**: a user of before without an AppRole gets the role named as his enum value (`TillSchemaUpgrade`, also by
  the script); `user_account.role` becomes nullable (its type kept) and is no longer read but by the one migration.
- **Schema** (`db/3.1.0/update.sql`, and at each start `TillSchemaUpgrade` for a database already at 3.1.0):
  `badge_scan_log.granted_by` (the rows of before: BADGE), `scanned_badge_code` nullable, `till_grant` (a store only),
  `user_account.role` nullable. **Deprecated, dropped in the next version**: `user_account.badge_permissions` (the card
  lists, read once by the migration) and `user_account.role` (the enum).

## Settings

| General Setup | Default | Meaning |
|---|---|---|
| `ENABLE_CASH_DISCREPANCY_CHECK` | false (absent: on) | check the counted cash at the close |
| `TILL_GRANT_MAX_MINUTES` | 240 | how long a badge scan's grant stays good when no request used it (a store only) |
| `TILL_RIGHTS_MIGRATED` | (read only) | written once by the step C migration |
| ~~`ALWAYS_SHOW_BADGE_SCAN_POPUP`~~ | | retired at step C (read once, then deleted) |

## Tests

- Back end: `TillRightsMigrationTest` (the rule; the run on H2), `TillRightsGuardTest` (the matrix of the requests:
  role, grants per line and header, used, expired, other action, other session, unknown, a race, the discounts that
  need nothing, the pending credit, returns, the grant's issue and lifetime), `CashierSessionDiscrepancyRightTest`
  (the close), `BadgeServiceInactiveOwnerTest`, `UserRoleChangeRuleTest` (the administrator is the system role),
  `ZZDataInitializerRolesTest` (the seed; 3.6.0 `cartRights`, 3.9.1 `returnTypeRights`), `TillLineRightsScriptTest` (the
  3.6.0 script), `ReturnTypeRightsScriptTest` (the 3.9.1 script), `ExchangeServiceTest.voucherRightForTheRest`,
  `PendingCancelRightTest` (3.6.0: the real sale service and guard: refused without the right, the role, a grant used
  once, the grants that do not count, a grant only when asked for a request), `PendingCancelAPITest` (the 403 and the
  body's grant), `BadgeScanLogOrderTest` (the history newest first),
  `AppConfigAPITest.tillActions` (the registry's order); helper `store.support.InMemoryTillRights` (the real guard over in-memory
  tables; `allowAll()` for the tests of something else).
- The codes: `UserAccountCreateBadgeTest` (the rule, character by character, the two refusals), `HoStoreUserBadgeTest` (the headoffice), `SignInPathTest` (real codes given
  on the Users page, then found by the login page, "Gestion" and the till, over the real queries), `BadgeScanHistoryRightTest`.
- Frontend: `tools/till-auth-check.mjs`; `tools/badge-code-check.mjs` (the badge field of the Users page, the codes as sent by every scan);
  `tools/badge-on-password-check.mjs` (the same codes scanned on the password side).

## Known limits

- A promotion is verified by its existence and activity, not by its rules (scope, dates, quantities): a client naming
  an active promotion on a line it does not cover passes unchecked. A price list discount is verified for the item
  and the customer.
- The till's abilities date from the login: a right removed since passes the till's own decision, the server refuses
  it (403, then a badge); a right added since shows the popup until the next login.
- The router checks a page's permission only where its route declares one (`meta.resource`, at the end of the guard);
  most store routes do not (the menu hides them; the server does not check page roles: `Apps/ZSRetail-Back/CLAUDE.md`,
  Conventions).

## History

- **2.2.2**: an admin (the enum `UserAccount.role` ADMIN) never scanned; others scanned unless their own badge's list
  held the action; `ALWAYS_SHOW_BADGE_SCAN_POPUP` made everyone but an admin scan.
- **Step S**: removed the unlogged badge lookups and the `/user` controller; the scan history behind its page
  permission, flat rows; a deactivated owner's badge refused; badge codes unique, generated with `SecureRandom`.
- **Step B**: the registry on `GET /config`; one helper and one popup at the till; the four till screens went from 8
  popups, 7 copied checks, 23 flags and 37 methods to one popup, one helper call per action, 5 flags and 7 methods.
- **Step C**: the rights on the role; the badge a credential; the migration; ROLE passes logged.
- **Step D**: the server checks the rights on the requests; the grants.
- **Step E**: the enum Role retired; the administrator is the system role ADMIN.
