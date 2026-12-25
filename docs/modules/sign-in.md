# Sign-in and the closed addresses (3.12.0)

Steps 1 and 2 of the rights of the API. The rule kept for the next steps: every address that writes names its right, says why
it is open, or is closed; the right is the one that opens the page.

## The key

- Each installation signs its sign-ins with **a key of its own** (`core.security.SignInKey`): 32 random bytes made by the
  application at its first start, one row of `sign_in_key`. Nothing to do by hand. It is written in no log and given by no address.
  Until 3.11.0 the key was one word in the source, the same for every customer: whoever read it could sign in as anybody.
- The row says for which installation it was made (a print of the machine and of the database's name). **A database copied or
  restored elsewhere makes a new key**: a sign-in of one is worth nothing on the other. Restored on the same machine under the same
  name: the same key.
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
- **Each request reads the user** (two columns): switched off or deleted, or their password changed, the next action is refused.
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

## Without a sign-in

`POST /login`, `/login/badge`, `GET /config`, `/license/**`, the API documentation, `GET /company-info`, `GET /item-image/{type}/{id}`;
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
- `SignInKeyTest`, `JwtTokensTest`, `TokenRefusalTest`. Front: `tools/sign-in-check.mjs`.
