# Customer Management

**Status**: ✅ Complete

## The customer at the till: `pos.customer-selection.enabled` (3.6.0)

A store switch, read like `warranty.enabled` (`NodeOwnership.isPosCustomerSelectionSet`,
`ApplicationModeService.isPosCustomerSelectionEnabled`): `true` or `false`, trimmed, any case; absent or blank is
`false`; another value stops the start, and so does `true` on a head office (it has no till). The store type file says
`false`; `docs/config/reference-store.properties` describes it. `GET /config` gives `posCustomerSelectionEnabled`.

**On** (`true`, EMTOP and the demo store): as before 3.6.0. The till's "Clients" button opens the POS customer list
(`/pos/customers`), the payment screen's customer chip too; the ticket is the chosen customer's, priced for them
(SalesPrice / SalesDiscount).

**Off** (the default): the cashier picks no customer, every ticket of the till is the default customer's (General setup
› Comportement POS › Code client passager, `PASSENGER_CUSTOMER`).
- Front: no "Clients" button on the till; the payment screen shows the default customer, not clickable; the route
  `/pos/customers` sends back to the till; a held ticket recalled with another customer (held before the switch) takes
  the default one and is priced again. The "Carte client" button (loyalty, conventions) stays. The admin pages
  (customers, tickets history, invoices) are unchanged.
- Back end, the saves (`SalesHeaderService.tillCustomerWhenSelectionOff`): the sale, the held ticket saved, updated or
  paid, and the split payment end with the request's customer, else the one the held ticket holds. Another one than the
  default customer is refused before anything is written: 409 `{error}` "Le choix du client est désactivé sur ce
  magasin : la vente doit être faite au client par défaut. Rechargez la caisse puis validez de nouveau."
  (`CUSTOMER_SELECTION_OFF`). The default customer (or none) is accepted, and a held ticket takes it.
- Back end, the price calls (`/price-calculate`, `/cart-calculate`, `PromotionCalculationService.resolveCustomer`): they
  only read, so they ignore the customer they name and price for the default one.

**The default customer missing** (on and off): a sale or a held ticket while the `PASSENGER_CUSTOMER` row is missing,
blank, or names no customer is refused with a clear 409 `{error}` naming the setting (`SalesHeaderService.defaultCustomer`).

Tests: `PosCustomerSelectionKeyTest`, `AppConfigAPITest.posCustomerSelectionEnabled` (core),
`CustomerSelectionSaleTest`, `CustomerSelectionPricingTest` (store), the configuration keys record (network-tests).

**POS Customer List (`CustomerList.vue`):**
- **Server-Side Pagination**: 
  - Endpoint: `GET /customer/paginated` (page, size, searchTerm, selectedCustomerId)
  - Only returns active customers (`active = true`)
  - Default page size: 20 customers
  - Debounced search (500ms delay)
- **Visual Selection Indicator**:
  - Removed "Selected" badge text
  - Green highlighted row for selected customer (background: `#e8f5e9`, left border: 4px green)
  - Green checkmark icon in actions column
  - Info alert when selected customer not in current page: "Selected customer: [name] ([code])"
- **Navigation**: Always returns to `ItemSelection` page when customer is changed (ensures cart recalculation)
- **Removed**: Status column (only active customers shown)

**Admin Customer Management (`CustomerManagement.vue`):**
- **Server-Side Pagination**:
  - Endpoint: `GET /customer/admin/paginated` (page, size, searchTerm, statusFilter)
  - Supports status filter: all, active, inactive
  - Default page size: 20 customers
  - Debounced search (500ms delay)
- **Default Customer Protection**:
  - Frontend: Disables "Set as Default" button for inactive customers
  - Backend: Validates customer is active before setting as default
  - Error message: "Cannot set inactive customer as default. Please activate the customer first."
- **Status Column**: Shows active/inactive status with color-coded badges

**Backend Changes:**
- **CustomerService**: 
  - `findActiveCustomersPaginated()`: For POS (only active customers)
  - `findCustomersPaginated()`: For admin (with status filter)
- **CustomerAPI**:
  - `/customer/paginated`: POS endpoint with selected customer support
  - `/customer/admin/paginated`: Admin endpoint with status filter
  - `PUT /customer/{id}/set-default`: Validates customer is active before setting as default; 3.12.0: needs
    `write:admin-customers`, else 403 (any logged user until 3.11.0)

**Translation Keys Added:**
- `pos.customerManagement.selectedCustomer`: "Selected customer" (en/fr/ar)
- `pos.customerManagement.cannotSetInactiveAsDefault`: Error message for inactive customer (en/fr/ar)
