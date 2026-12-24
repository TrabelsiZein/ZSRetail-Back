# Payment methods managed from the head office (3.12.0, ZEN)

A head office sets the payment methods once; its stores receive the whole list and only consult it. A store without the
setting decides itself, exactly as before.

## The setting (a store)

`ownership.payment-methods=LOCAL | HEAD_OFFICE`. Missing or empty: `LOCAL`, and it never stops the start. `HEAD_OFFICE` needs
`headoffice.url`. On a head office: always `LOCAL`. The question for a bean: `Installation.PAYMENT_METHODS_FROM_HEAD_OFFICE`; for the
code: `ApplicationModeService.isPaymentMethodsOwnedByHeadOffice()`; for the front: `GET /config`, `ownership.PAYMENT_METHODS`.

With `HEAD_OFFICE`, the store only consults:

| Call | Answer |
|---|---|
| `POST`, `PUT`, `DELETE /payment-method`, `PUT /payment-method/{id}/settings`, every write of `/payment-method/{id}/tickets` | 409 `{error, reason: "HEAD_OFFICE_DECIDES"}` (403 first without the right) |
| `PUT /general-setup/{id}` of `PLAFOND_ESPECE`, `AUTO_ADD_CASH_PAYMENT_ON_PAYMENT_PAGE`, `ENABLE_CASH_DISCREPANCY_CHECK`, `RETURN_VOUCHER_VALIDITY_DAYS` with another value | 400 `{error, code: "PAYMENT_METHODS_HEAD_OFFICE", params: {setting}}` |

## Where the code is

| What | Where |
|---|---|
| The API and the rules, both applications | core: `PaymentMethodAPI`, `AcceptedTicketAPI`, `PaymentMethodService`, `AcceptedTicketService` |
| Is a method used? | `PaymentMethodUses`: `StorePaymentMethodUses` (payments, payment changes, session counts), `HoPaymentMethodUses` (the tickets received, by code) |
| The till's check of a scanned ticket | store: `ScannedTicketCheckAPI` |
