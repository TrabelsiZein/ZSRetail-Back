# Loyalty (Fidélité) Program

**Status**: ✅ Complete (designed first for stores without an ERP, ERP-ready)

**Overview:**
- Separate `LoyaltyMember` entity (distinct from `Customer`) — a loyalty cardholder can be a walk-in "passenger" or optionally linked to an existing `Customer`.
- Cashiers can create new loyalty members on the spot at the POS.
- Program configuration (rates, limits, expiry) is managed in a dedicated `LoyaltyProgram` entity (versioned, auditable) — only the master `LOYALTY_ENABLED` toggle lives in `GeneralSetup`.
- Full point earn/redeem/reverse/adjust audit trail in `LoyaltyTransaction`.

### Database — New Tables

**`loyalty_member`**
- `id` (PK), `card_number` (UNIQUE, auto-generated format `LYL-000001`), `first_name`, `last_name`, `phone` (required, 8 digits, unique: enforced by the service, not the database; see **Member phone number**), `email`, `birth_date`
- `customer_id` (FK → `customer`, nullable — optional ERP link)
- `loyalty_points` (current balance, DEFAULT 0), `total_points_earned`, `total_points_redeemed`
- `erp_external_id` (for future ERP sync), `active`, audit fields
- 3.6.0: `first_conversion_at` (null = never converted): see **Minimum balance for the first conversion**

**`loyalty_program`**
- `id` (PK), `program_code` (UNIQUE), `name`, `description`, `start_date`, `end_date`
- `points_per_dinar` (e.g. 10 → 10 pts per 1 TND), `point_value_millimes` (e.g. 10 → 1 pt = 10 millimes = 0.010 TND)
- `minimum_redemption_points`, `maximum_redemption_percentage` (caps redemption as % of the ticket amount after other discounts, before points, fiscal stamp excluded — e.g. 30% means max 30 TND can be paid with points on a 100 TND sale; see **Redemption limit**)
- `points_expiry_days` (null = never expires), `active`
- 3.6.0: `first_conversion_min_balance` (null or 0 = off): see **Minimum balance for the first conversion**
- Only ONE row can have `active = true` at a time (enforced in service)

**`loyalty_program_tier`** (optional earning tiers; created by Hibernate `ddl-auto=update`, no SQL script needed)
- `loyalty_program_id` (FK → `loyalty_program`), `threshold_amount` (TND), `points_per_dinar`
- No rows = flat program: the program's `points_per_dinar` applies to every ticket

**`loyalty_transaction`** (immutable audit log — records never updated/deleted)
- `id`, `loyalty_member_id` (FK), `loyalty_program_id` (FK, nullable), `sales_header_id` (FK, nullable), `return_header_id` (FK, nullable), `cashier_session_id` (FK, nullable)
- `type` (ENUM: `EARNED`, `REDEEMED`, `ADJUSTED`, `REVERSED`), `points` (always positive), `balance_before`, `balance_after`. An `ADJUSTED` row linked to a sale is points given back after a return (manual adjustments are never linked to a sale); the UI shows its sign from the balance before/after
- `description`, `expiry_date`, `created_at`, `created_by`

**`sales_header`** — added columns:
- `loyalty_member_id` (FK → `loyalty_member`, nullable)
- `loyalty_points_earned`, `loyalty_points_redeemed`, `loyalty_deduction_amount`
- 3.6.0: `loyalty_earn_base` (null = a ticket of before, or no member): see **The amount the points were earned on**

### Backend — New Files
- **Entities**: `model/LoyaltyMember.java`, `model/LoyaltyProgram.java`, `model/LoyaltyTransaction.java`, `core/model/enumeration/LoyaltyTransactionType.java`
- **Repositories**: `LoyaltyMemberRepository` (with `findMaxCardSequence(pattern, prefixLength)`, a native SQL Server `MAX` over the cards of one prefix, and `findAllCardNumbers`: see **Members: indexes, names, search, numbering (3.7.0)**), `LoyaltyProgramRepository`, `LoyaltyTransactionRepository` (with `findAllFiltered` JPQL cross-member query)
- **DTOs**: `LoyaltyConfigDTO`, `LoyaltyMemberDTO` (includes `pointsValueDinars`), `CreateLoyaltyMemberRequestDTO`, `LoyaltyTransactionDTO` (includes `memberCardNumber`, `memberFullName` for cross-member queries), `LoyaltyAdjustmentRequestDTO`
- **Service**: `LoyaltyService` — methods: `getLoyaltyConfig`, `searchMembers`, `createMember`, `updateMember`, `toggleActive`, `earnPoints`, `redeemPoints`, `applyReturn`, `adjustPoints`, `activateNewProgram`, `getAllPrograms`, `getTransactionHistory`, `getAllTransactionsFiltered`, `getPointsValueInDinars`
- **Search** (`GET /loyalty/member/search?q=`, the POS popup): 2 characters at least, active members only, the
  card number, the first name, the last name, the phone and (3.5.0) the full name in both orders ("Test Tombola",
  "Tombola Test"), each holding the text, any case; spaces between words count as one. `LoyaltyMemberSearchQueryTest`.
  3.7.0: a whole card number first, the answer an object `{members, truncated, exactCard, limit}` cut at 50 (see
  **Members: indexes, names, search, numbering (3.7.0)**).
- **Controller**: `LoyaltyAPI` (`/loyalty/*`) — endpoints for config, member CRUD/search/toggle, balance, per-member transactions, cross-member transactions (paginated + filtered), adjustment, programs CRUD

### Backend — Modified Files
- `ProcessSaleRequestDTO`: added `loyaltyMemberId`, `loyaltyPointsToRedeem`
- `SalesHeaderService`: both ways of completing a sale, `processCompleteSale()` (direct sale) and `completePendingSale()` (parked ticket completed later), attach the card and call `redeemPoints` then `earnPoints` through the shared helpers `attachLoyaltyMember` / `processLoyaltyPoints`, before the NAV export. Before 2026-09, parked tickets ignored the card: no points earned, and a conversion was discounted without debiting the points. Split bills (`splitAndPay`, restaurant tables) have no loyalty.
- `SalesHeaderAPI`: `POST /sales-header/process-sale` and `POST /sales-header/complete-pending/{id}` both return `loyaltyMember` (with the new balance), `loyaltyPointsEarned`, `loyaltyPointsRedeemed`, `loyaltyDeductionAmount` and the receipt flags `showLoyaltyBalance` / `showLoyaltyEarned` (settings `TICKET_SHOW_LOYALTY_BALANCE` / `TICKET_SHOW_LOYALTY_EARNED`, default true). Before 2026-09 the parked-ticket response had none of them, so its receipt printed no loyalty block.
- `ReturnHeaderService.processReturn()`: calls `applyReturn` (see **Returns**); for a ticket paid partly with points, refunds only the money paid (`loyaltyRefundFactor`). `ReturnHeaderAPI /ticket-details` sends `loyaltyPointsRedeemed`, `loyaltyDeductionAmount`, `loyaltyRefundFactor`, `loyaltyHeaderFactor` so `ReturnProducts.vue` shows the same refund, with the points share on its own line.
- `ZZDataInitializer`: seeds `LOYALTY_ENABLED=false` in `GeneralSetup`
- `AppConfigDTO` / `AppConfigAPI` (`GET /config`): exposes `loyaltyEnabled` flag
- `LoyaltyMemberRepository` (up to 3.6.0; 3.7.0 replaced the query by one `MAX` for every prefix, below): `findMaxCardSequence` uses **native SQL Server query** (`SUBSTRING(card_number, 5, LEN(card_number)-4)`) because SQL Server's `SUBSTRING` requires 3 arguments (unlike MySQL/H2) Since the L2 of steps 4 and 5 (2026-10-04) only cards whose part after `LYL-` is all digits count (a `CASE` guards the cast): a store back to local loyalty that holds network cards (`LYL-HO-000001`, `LYL-STORE-B-000001`) failed every enrol with "Conversion failed"; the result is unchanged for a store that only has `LYL-000001` cards (checked read-only on `pos_db_prod`: 250 with both queries).

### Frontend — New Files
- `src/views/admin/LoyaltyMembersManagement.vue`: paginated member table with search + status filter; detail modal with member info, edit form, points summary, last 5 transactions + "View All" button; adjust points modal; create member modal
- `src/views/admin/LoyaltyProgramManagement.vue`: list of all programs (active highlighted); create new program form (auto-deactivates current); immutable past programs; detail modal; optional earning-tier editor ("above X TND → Y pts/TND") with a live range preview, tiers shown in the detail modal and as a badge in the list
- `src/views/admin/LoyaltyTransactions.vue`: full audit page — search (card/name/phone), type filter (EARNED/REDEEMED/ADJUSTED/REVERSED), date-from/to range, Member column (card # + name, clickable → navigates to member detail), paginated; supports `?memberId=X` query param from member popup "View All" link

### Frontend — Modified Files
- **`ItemSelection.vue`**: "★ Fidélité" action button (shown only when `loyaltyEnabled`); `LoyaltyMemberModal` (search/create modal); loyalty badge in cart showing member name + points; loyalty member stored in component state and passed to Payment via `sessionStorage`
- **`Payment.vue`**: loyalty redemption panel showing current balance, points-to-redeem input (validated against min/max program rules), loyalty deduction shown in summary; `loyaltyMemberId` and `loyaltyPointsToRedeem` sent in `ProcessSaleRequestDTO`
- **`ReceiptTemplate.vue`**: loyalty summary block (shown only on regular sales, not vouchers/warranties) — card number, member name, points earned (+), points redeemed (-), deduction amount, new balance
- **`src/navigation/vertical/index.js`**: three loyalty entries under Sales group (header + Members + Programs + Transactions)
- **`src/router/index.js`**: routes `admin-loyalty-members`, `admin-loyalty-programs`, `admin-loyalty-transactions`
- **`src/views/Login.vue`**: ADMIN and RESPONSIBLE abilities include `admin-loyalty-members`, `admin-loyalty-programs`, `admin-loyalty-transactions` (read + write)
- **`src/store/app-config/index.js`**: `loyaltyEnabled` state fetched from `GET /config`
- **i18n** (`en.json`, `fr.json`, `ar.json`): added `pos.loyalty.*`, `admin.loyaltyMembers.*`, `admin.loyaltyPrograms.*`, `admin.loyaltyTransactions.*`, `admin.loyaltyMembersMenu`, `admin.loyaltyProgramsMenu`, `admin.loyaltyTransactionsMenu`; also added `common.all`, `common.active`, `common.inactive` (were missing from `common` block — caused raw key display in status dropdowns)

### Earning tiers (points by ticket amount)

- A program may define tiers "above X TND → Y points per TND". The ticket amount picks the highest tier it is **strictly above**, and that rate applies to the **whole ticket** (not progressive). A ticket exactly on a limit stays in the lower tier.
- Amount used: the sale total sent by the POS (after discounts and after points redeemed on the same ticket) **minus the fiscal stamp**; `SalesHeaderService` passes the stamp amount returned by `addTaxStampLineIfEnabled` to `earnPoints`. Points are rounded down.
- Example: base 1, above 200 → 1.5, above 500 → 2 gives 150 TND → 150 pts, 200 → 200, 350 → 525, 500 → 750, 650 → 1300.
- **Flat programs are unchanged**: without tiers, `earnPoints` keeps the previous formula `floor(total × points_per_dinar)` on the total including the stamp, with the same history text. Tiered EARNED rows add the rate used: `Points earned from sale #X (1.5 pts/TND)`.
- Validation (`LoyaltyService.normalizeTiers`): amount > 0 (rounded to the millime), rate > 0, no two tiers on the same amount; stored sorted. Invalid tiers return HTTP 400 before the current program is closed.
- Locking follows the rate fields: editable while the program has no transactions, then any change returns HTTP 409 (resending the same tiers is accepted). In `PUT /loyalty/programs/{id}`, `earningTiers` absent or null = unchanged, `[]` = remove all tiers.
- Mapping: `@ElementCollection(fetch = EAGER)` + `@Fetch(FetchMode.SELECT)`, so tiers are never join-fetched with another collection (no `MultipleBagFetchException` at startup).
- Tests: `core/src/test/java/com/digithink/zsretail/core/service/LoyaltyEarningTiersTest.java` (plain JUnit 5 with in-memory stubs, no Spring context).
- 3.1.1, the till's preview: `GET /loyalty/config` sends the active program's `earningTiers` (sorted; `[]` for a flat
  program), and the till's right rail (catalogue hidden) shows "Points fidélité +n pts" (3.6.0: "jusqu'à +n pts") with a member on the ticket:
  `@/libs/loyalty-points` `pointsEarned(program, total, stamp)` is this section's rule on the total shown, read once per
  screen (no call per scan); points spent at the payment lower what the sale finally earns. Proved by
  `tools/loyalty-points-check.mjs` on the cases of `LoyaltyEarningTiersTest`: a change of the rule changes both.

### Returns

`LoyaltyService.applyReturn` runs on every return of a ticket with a member card. It is cumulative over all returns of the ticket (it reads the ticket's EARNED / REDEEMED / ADJUSTED / REVERSED rows), so nothing is given back or removed twice:
- **Converted points go back** in proportion to the goods returned so far (`ADJUSTED` row linked to the sale and the return). A full return gives all of them back.
- **Earned points are removed** for the money returned, rounded down as a sale earns them, at the sale's rate (`pointsRemovedAfterReturn`, cumulative, never more than earned; a full return removes all). From 3.6.0 the money is the ticket's `loyalty_earn_base` (see **The amount the points were earned on**); a ticket without one keeps the total less the stamp. Test log I-57 (2026-10-17): a flat program removes floor(money returned x rate), so 24.657 TND returned of a 48.338 TND ticket (48 pts) removes 24 (it removed 25: the earned points minus the points of the money kept, rounded down). A tiered program also removes what the money kept loses when it falls to a lower tier: floor(returned x sale rate) + floor(kept x sale rate) - floor(kept x kept rate). Example: 650 TND ticket, 1300 pts; returning 200 TND keeps 450 TND at 1.5: 400 + 900 - 675 = 625 removed (`REVERSED`), as before. The balance never goes below 0 (unchanged).
- **Money refund** (`ReturnHeaderService`): for a ticket with `loyaltyDeductionAmount > 0`, refund = returned goods TTC × (total − stamp) / goods TTC, i.e. only the money actually paid. The return's `discountPercentage` stores the combined rate (header discount + points share, 5 decimals) so NAV reconciles lines × (1 − pct) = refund, as the sales export already does. Tickets without points keep the previous pct / ratio rules unchanged.
- Before 2026-09: any return removed all of the ticket's earned points (again on each later return), converted points were never given back, and with a percentage header discount the refund paid the points share back in money.
- Tests: `network-tests/src/test/java/com/digithink/zsretail/store/service/ReturnRefundLoyaltyTest.java` (also pins the unchanged refunds of tickets without points).
- 2.2.2: a return may carry decimals (0.2 of a line sold 0.5); its goods amounts follow `decimal-quantities.md` ("2.2.2, step 1") and `applyReturn` is unchanged: several returns of one ticket add up as before.
- 3.7.0, exchange 2e (`docs/roadmap/exchange.md`, "Part 2e"): a ticket given back in another store of the network, where loyalty is the head office's. `applyForeignReturn` applies the same rules (one private `reverse` shared with `applyReturn`, unchanged) to the head office's figures of the ticket (total, earn base, points earned and redeemed, what earlier returns in every store took) on this store's member of the card; its rows link the return and no sale, and their description names the selling store. `applyReturn` gained a form with `PointsElsewhere`: the selling store counts the points other stores' returns took, so a tier's fall is never removed twice.

### Redemption limit

- **Use by amount (3.11.0)**: the payment page asks for an amount in dinars and works out the points (`src/libs/loyalty-amount.js`); the server still receives points (`loyaltyPointsToRedeem`).
- The POS (`loyalty-amount.js`, `pointsForTicket`) and the server (`LoyaltyService.redeemPoints`) use the same base: ticket amount after other discounts and before points, **fiscal stamp excluded**. Points never pay the stamp, so with a stamp enabled there is always something left to pay.
- **The base comes from the ticket's own lines (3.11.0)**: `SalesHeaderService.goodsToPay` = the saved lines' TTC without the stamp line, less the ticket discount (its amount, else its percentage). Before, the server rebuilt it from the total the till sent (`totalAmount + deduction - stamp`), so too many points sent with a wrong total passed. The `redeemPoints` forms without the goods amount keep that reading (tests only). Half-millime tolerance, as before.
- **The last point (3.11.0)**: when the programme allows 100 % and the amount is not a whole number of points, one more point is accepted and the deduction is limited to the amount: 12.990 at 50 millimes a point takes 260 points and deducts 12.990 (the member gives 13.000 of points for 12.990). 261 points are refused. Under 100 % there is no last point.
- Before 2026-09 the server applied the percentage to the total net of the deduction: at 100%, any conversion over half the ticket was refused.
- Tests: `SaleCompletionLoyaltyStampTest` (conversion tests, last point, points-only ticket) and `LoyaltyEarningTiersTest#redeemWithoutStampOverload`.

### A ticket paid with loyalty points only (3.11.0)

With a programme at 100 % and no fiscal stamp, points may pay the whole ticket. The till sends the usual request to
`POST /sales-header/process-sale` or `/complete-pending/{id}` with `payments: []` (empty, never absent), `totalAmount` 0,
`paidAmount` 0, the member and the points; `subtotal`, `taxAmount` and the lines keep their values from before the points.
- **Accepted** when the total is 0 and a member's points are used (`SalesHeaderService.paidWithPointsOnly`, the one rule of
  both endpoints and of the service), and only if the points really take off the whole of the ticket's lines, stamp included
  (`checkPointsPayAll`, after the points are counted). Everything else without a payment stays refused with a 400 and
  nothing written: no points, no member, loyalty switched off, too few points, a stamp left to pay.
- **What the ticket is afterwards**: a completed ticket with a total, HT and VAT of 0, no payment line, its points in
  `loyalty_points_redeemed` and `loyalty_deduction_amount`. It earns no points.
- **Tickets X / Z and Journal**: counted as a ticket, 0 in the turnover and the VAT, its amount among the loyalty
  reductions, nothing under the payments nor in the cash expected. Its cost stays: the margin of the day goes down by it.
- **Return**: 0 to refund, the points go back in proportion to the goods given back. A return "bon de retour" makes **no
  voucher** (3.11.0; it made one of 0.000). An exchange has a credit of 0: the new articles are paid in full, and the points
  of the old ticket go back.
- **Copy to the head office**: the ticket goes up with an empty list of payments, like any other.
- **ERP**: the ticket is sent with its lines and a reduction of 100 % (never above, 3.11.0), its total 0; no payment is sent,
  so the ERP has nothing to settle for it. The payments of the closing do not know it.
- **Event log**: "Vente validée" says "Payé en points de fidélité : 260 points, 12,990." in the place of the payments.

### Minimum balance for the first conversion (3.6.0, rule D)

Asked by ZEN (2026-12): a member who has never converted points cannot convert until the balance reaches N points; after
the first conversion the minimum of before (`minimum_redemption_points`, points spent per ticket) is the only rule. One
of four loyalty rules asked together (A: lines with a promotion or discount, B: clearance lines, C: payment methods,
D: this one), built one step at a time; D first. Off by default: nothing changes for an existing programme.
- **Programme**: `loyalty_program.first_conversion_min_balance` (`LoyaltyProgram.firstConversionMinBalance`), null or 0
  = off. Unlike the rates it is **never locked** by the programme's transactions: `PUT /loyalty/programs/{id}` changes it
  at any time (absent = unchanged, 0 = off, negative = 400). In `LoyaltyProgramDTO`, `GET /loyalty/config`
  (`activeProgram.firstConversionMinBalance`), the programme copied down (`LoyaltyProgramCopyDTO`, written by
  `LoyaltyCopyWriter.saveProgram`) and the event log's description ("Solde minimum pour la 1re conversion", written only
  when on).
- **Member**: `loyalty_member.first_conversion_at` (`LoyaltyMember.firstConversionAt`), the first conversion's date;
  null = never. Set by `redeemPoints` (the first `REDEEMED` row). **Never cleared**: a full return of the first converted
  ticket gives the points back but the member stays "converted". In `LoyaltyMemberDTO.firstConversionAt` (the members
  pages, the POS search, `GET /loyalty/member/{id}/fresh`).
- **The check** (`LoyaltyService.redeemPoints`, `checkFirstConversion`, before the checks of before, which are
  unchanged): when N > 0, the member has no `first_conversion_at` and **no `REDEEMED` row here**, and the balance is below
  N, the conversion is refused: `LoyaltyRedeemRefusal` (core, an `IllegalArgumentException` with a code),
  code `LOYALTY_FIRST_CONVERSION_BALANCE`, params `minBalance` (N) and `balance`. The sale endpoints
  (`POST /sales-header/process-sale`, `POST /sales-header/complete-pending/{id}`) answer it **400** `{error, code,
  params}`, nothing written (the sale rolls back as for every loyalty refusal); the till's error interceptor shows
  `serverErrors.LOYALTY_FIRST_CONVERSION_BALANCE` in the screen's language. The `REDEEMED` row is read only when the rule
  could refuse, so a database whose backfill was not run never refuses its members who converted before 3.6.0. Once the
  balance reaches N, the normal minimum applies (N 1000, minimum 100: a member at 1000 converts 100).
- **Loyalty owned by the head office**: the head office sets `first_conversion_at` from the first `REDEEMED` movement a
  store sends (`HoLoyaltyReceiver`, the store's date of the movement; the earliest wins) and copies it down with the
  member (`LoyaltyMemberCopyDTO.firstConversionAt`). The store keeps the earliest of the head office's date and its own
  (`LoyaltyCopyWriter.saveMember`): a copy without a date (its own conversion not applied there yet, an older head
  office) never clears it. A member who converted at another store is known here at the next pull or when selected at
  the till (`/fresh`); offline, before that, the store sees "never converted" and may refuse: the rule only gets stricter,
  never looser.
- **Database**: the section `loyalty-first-conversion` of `db/3.6.0/update.sql` (every store and head office; re-runnable; APP_VERSION 3.5.0 or
  3.6.0, unchanged) adds both columns in Hibernate's form (`LoyaltyScriptsColumnsTest`) and gives the members
  who already converted the date of their first `REDEEMED` row, only those without a date. A head office's backfilled
  dates reach a store only with the member's next copy (a change of the member or a movement) or `/fresh`: the members
  converted before 3.6.0 at another store may meet the rule at a store until then.
- **Front**: the programme page (`LoyaltyProgramManagement.vue`) has the field in the "Spending" section (form, never
  disabled by the lock of the rates; empty = 0 = off) and the details; read-only on a store whose loyalty the head
  office owns, as the rest of the programme.
- **The till** (`Payment.vue`, the points panel): `GET /loyalty/config` gives `firstConversionMinBalance`; when it is
  above 0, the member the page loaded (the one chosen on the items screen, then the fresh one with loyalty owned by
  the head office) has no `firstConversionAt` and the balance is below it, the panel stays shown (as before: when the
  balance reaches the normal minimum) with « Première conversion à partir de N points (solde actuel : X points) »
  (`pos.loyalty.panel.firstConversion`), the field and "Appliquer déduction" disabled (`loyaltyFirstConversionBlocked`).
  A balance below the normal minimum hides the panel, as before. The server stays the judge: a member converted before
  3.6.0 whose date was not filled (backfill script not run) is shown blocked here while the server would accept.
- Tests: `LoyaltyFirstConversionTest` (core: off by default, refused below N, accepted at N with the normal minimum,
  second conversion, full return, a conversion of before without date, the programme field),
  `LoyaltyScriptsColumnsTest` (core: the script), `SharedLoyaltyRoundTripTest` `firstConversionAtAnotherStore`
  and `firstConversionHereKeptThroughCopies` (network-tests).

### Suspension of the use of points (3.10.0)

Asked by ZEN: no use of points during the soldes. Two optional days on the programme, both included; empty (every programme
of before) = no suspension. The whole ticket: points cannot be used at all, soldé items or not. **Earning is not touched.**
- **Programme**: `loyalty_program.redemption_suspended_from` and `redemption_suspended_to` (date), not to be confused with
  the programme's own `start_date` / `end_date`. Both or neither, the last not before the first (400). Never locked by the
  programme's transactions. `PUT /loyalty/programs/{id}` writes them as sent, **absent = cleared**, like the end date. In
  `LoyaltyProgramDTO`, `GET /loyalty/config` (with `redemptionSuspended`: today is one of these days, by the server's date) and
  the event "Programme de fidélité enregistré" (before → after, only when set). No configuration key.
- **The check**: `LoyaltyService.redeemPoints`, the only place that uses points (the sale, a held ticket being paid, an
  exchange), by the store server's date, as the programme's and the promotions' dates. Refused with `LoyaltyRedeemRefusal`,
  code `LOYALTY_REDEMPTION_SUSPENDED`, params `from` and `to` (yyyy-MM-dd): **400** `{error, code, params}`, nothing written;
  a held ticket stays on hold. Not traced in the event log.
- **Not concerned**: the points a return gives back (here, or a ticket of another store), the manual adjustments, the
  movements the head office receives (the use already happened: refusing one would part the balances). Points given back
  during the suspension are used once it ends.
- **The stores**: copied down with the programme (`LoyaltyProgramCopyDTO`); a change of the dates alone is written. Once
  received it holds with the head office stopped. A store before 3.10.0 ignores the dates and **keeps accepting points**: when
  its heartbeat reaches 3.10.0 the head office sends it the programme again (`HoLoyaltyService.levelKeysForStore`). A store
  whose loyalty is `LOCAL` sets its own dates.
- **A new programme** holds the dates it is sent with; the page fills them from the active one, as the levels.
- **The page** (`LoyaltyProgramManagement.vue`): the two days in "Dépense des points", optional, and in the details (read only
  where the loyalty is the head office's). One day alone, the last before the first, or a typed day that does not exist:
  said under the fields, not saved.
- **The till** (`Payment.vue`): while `GET /loyalty/config` says `redemptionSuspended`, the points panel stays with the
  balance and the points to earn, its field and button disabled, the two days said. The programme is read when the payment
  page opens: a page left open over midnight gets the server's refusal. The points then come off the ticket, the panel is
  blocked, the payments typed stay, and the message gives the new total. A refusal's days are shown dd/MM/yyyy
  (`server-messages.js`). An exchange has no points panel. The rules: `src/libs/loyalty-suspension.js`.
- Database: `db/3.10.0/update.sql`, section `loyalty-suspension`.
- Tests: `LoyaltySuspensionTest`, `LoyaltySuspensionScriptTest` (core), `SaleLoyaltySuspensionTest` (store),
  `HoLoyaltySuspensionTest` (headoffice), `SharedLoyaltySuspensionTest` (network-tests); front
  `tools/loyalty-suspension-check.mjs`, `tools/member-prices-check.mjs` (the refusal at the payment).

### The amount the points were earned on (3.6.0, step 3)

Rules A, B and C (ZEN, see **Minimum balance for the first conversion**) make a ticket earn on less than its total; a
return must then take back exactly what was given. Step 3 keeps that amount on the ticket, with no change of behaviour.
- **Column**: `sales_header.loyalty_earn_base` (`SalesHeader.loyaltyEarnBase`, double precision, nullable), written by
  `LoyaltyService.earnPoints` at the sale (both completion paths, `processCompleteSale` and `completePendingSale`, through
  `processLoyaltyPoints`, which saves the ticket after) for a ticket with an active member and an active programme: the
  **goods money** the points are earned on, the total less the fiscal stamp, to the millime (from rule C, times the
  share paid with methods that give points: **Payment methods that give points**). Null on a ticket without member, and
  on every ticket of before 3.6.0 (no backfill).
- **The sale's points are those of before**: a tiered programme earns on the base (its tier chosen on it); a flat
  programme keeps `floor(total × points_per_dinar)`, the stamp included, as before. The base is the stamp-free money for
  both because that is what a return has always used for both: the stored value is exactly the old return's
  `total − stamp`.
- **Returns**: `pointsRemovedAfterReturn` takes the goods money from `loyalty_earn_base` when the ticket has one, else
  the total less the stamp (a ticket of before: the formula of before, exactly). Everything else in **Returns** is
  unchanged (the share returned, the tier fall, the cumulative rows).
- **The head office** shows a store ticket's points from its copy and never recomputes them: the base does not travel on
  the ticket copies (`TicketCopyDTO` unchanged).
- **Line mark**: `sales_line.loyalty_eligible`, written at the sale by rules A and B (**Lines that earn points**); the
  return reads it for the share returned of the lines that earned.
- **Database**: the section `loyalty-earn-base` of `db/3.6.0/update.sql` (every store and head office; re-runnable; APP_VERSION 3.5.0 or 3.6.0,
  unchanged) adds the column in Hibernate's form (`LoyaltyScriptsColumnsTest`); no data.
- Tests: `LoyaltyEarnBaseTest` (core: on a grid of totals, stamps, flat and tiered programmes and returned shares, the
  sale's points and every return's points removed are those of before; a ticket without base; two partial returns
  through `applyReturn`), and every loyalty test of before, unchanged.

### Payment methods that give points (3.6.0, rule C)

Asked by ZEN (2026-12): the part of a ticket paid with some payment methods earns no points. Off by default: every
method gives points until the store switches one off.
- **The switch**: `payment_method.gives_loyalty_points` (`PaymentMethod.givesLoyaltyPoints`), null = yes, one setting
  per store (the store's own methods; nothing travels to or from the head office). Yes for the seeded methods (the
  entity's default) and for a method an admin creates (`PaymentMethodService.prepareCreate`); changed on any method on
  update, the fixed ones, the return voucher and the scanned tickets included (absent from the request: unchanged). In
  the event log's description of a method ("Donne des points fidélité : oui / non").
- **The share** (`LoyaltyService.pointsPaymentShare`), computed on the server from the ticket's saved payments, never
  from the till: (payments with methods that give points − the change when cash gives points) / (all payments − the
  change), between 0 and 1. The change is given back from cash only (`SalesHeaderService.changeAmount`), so it comes off
  the cash side, whichever side that is. Cancelled and refunded payments do not count. Exactly 1 when every payment's
  method gives points: the sale of before, to the point. Points spent are not a payment: they already lower the total.
  Both completion paths save the payments before `processLoyaltyPoints`, which reads them in the same transaction.
- **The points**: `loyalty_earn_base` = the goods money (total less stamp) × the share; a tiered programme chooses its
  tier on that base and earns on it; a flat programme earns `floor(round(total × share) × points_per_dinar)` (the stamp's
  share included, as a flat programme always counted the stamp). The EARNED row adds "(N% paid with methods giving
  points)". A ticket paid only with methods that give none earns 0: no EARNED row, the balance unchanged,
  `loyalty_points_earned` left empty as for any ticket that earns nothing (the history shows 0, the printed ticket has
  no "Points gagnés" line), the base 0.
- **Example**: 100 TND paid 60 card + 50 cash, 10 given back. Cash off: 60 / 100 = 60%, 60 points at 1 pt/TND. Card off:
  (50 − 10) / 100 = 40%. Tiered (1, 1.5 above 200, 2 above 500): 651 TND with a 1 TND stamp, half paid with a method
  that gives none: base 325, 1.5 pts/TND, 487 points (1300 on the whole ticket).
- **Returns**: nothing more than step 3: the share is inside the stored base, so a return removes points on the money
  that earned them (half returned of the 60% ticket above: 30 points). A ticket of before (no base) keeps the total
  less the stamp, whatever its methods' switches say now.
- **Changing a payment's method after the sale** (`SalesHeaderService.changePaymentMethod`, tickets of a session not
  yet sent to the ERP) **does not recalculate the points**: the ticket keeps the points and the base of the sale. A
  change of the switch counts for the sales made after it.
- **The till**: the points before the payment (`ItemSelection.vue`, `loyaltyPointsPreview`, the right rail) do not know
  the payments yet and count the whole ticket; since 3.6.0 they read « jusqu'à +n pts » (`pos.itemSelection.rail
  .pointsValue`: a maximum, not a promise). The payment screen (`Payment.vue`) shows no number of points the ticket will
  give (only the member's balance), so it has nothing to follow the payment lines. The ticket printed after the sale
  shows the server's points.
- **Front**: the Payment methods page (`PaymentMethodsManagement.vue`): a "Points fidélité" column (Oui / Non) and a
  "Fidélité" section in the form with the switch "Donne des points fidélité", both shown only with loyalty on (the
  switch is then not sent and the server keeps the value).
- **Database**: the section `loyalty-payment-methods` of `db/3.6.0/update.sql` (every store and head office; re-runnable; APP_VERSION 3.5.0 or
  3.6.0, unchanged) adds the column in Hibernate's form (`LoyaltyScriptsColumnsTest`) and gives yes (1) to every method
  without a value; a second run never undoes a "no".
- Tests: `LoyaltyPaymentMethodsTest` (core: default unchanged, one method off, mixed payment with change from cash,
  tiered with a mixed payment, all methods off, return of such a ticket partial and full, flat and tiered, a ticket of
  before without base, cancelled payments, the event log), `PaymentMethodServiceTest.givesLoyaltyPoints` (store).

### Lines that earn points (3.6.0, rules A and B)

Asked by ZEN (2026-12): lines with a promotion or a discount, and items at clearance price, may earn no points. Off by
default: every programme earns on every line until the switch is turned off.
- **The switches**, on the programme (`loyalty_program`, nullable, null = yes, never locked by the programme's
  transactions, absent from an update = unchanged; copied to the stores with the programme, `LoyaltyProgramCopyDTO`; in
  `/loyalty/config` and the programmes list; in the event log's description only when off, "Non"):
  - `promotion_lines_earn_points` (rule A), "Les lignes en promotion ou remise donnent des points";
  - `clearance_lines_earn_points` (rule B), "Les articles en prix de liquidation donnent des points".
- **The lines** (`LoyaltyEligibility`, core), decided by `LoyaltyService.earnPoints` from the ticket's saved lines,
  never from the till, and only when a switch is off (both on: no line is read, the sale of before):
  - rule A off: a line whose discount source is `PROMOTION` (an item-level promo code included, a free line too) or
    `SALES_DISCOUNT`, a `MANUAL` line with a discount, and a convention line (`convention_id`) earn nothing;
    `SALES_PRICE` earns. A **ticket discount** (a positive `discount_amount` or `discount_percentage` on the header:
    manual ticket discount, cart promotion, cart-level promo code, convention ticket discount) makes the **whole
    ticket** earn 0: every line is marked;
  - rule B off: a line of an item flagged `clearance` whose `public_price` is above the unit price sold (both before
    VAT; what the till shows struck through) earns nothing; at the public price it earns;
  - the fiscal stamp line is never marked and never counted in the goods.
- **The mark**: `sales_line.loyalty_eligible` = 0 on each line that earns nothing (saved at the sale, in its
  transaction); null on a line that earns, so with both switches on nothing is written.
- **The points**: the eligible share = goods TTC of the lines that earn / goods TTC of all lines (stamp excluded; exactly 1
  when nothing is marked). `loyalty_earn_base` = (total − stamp) × eligible share × rule C's payment share: the ticket
  discount and the points spent reduce the eligible lines as they reduce the whole ticket. The tier is chosen on that
  base. A flat programme earns `floor(round(total × eligible share × payment share) × points_per_dinar)`: **the stamp is
  counted in the same share** as the goods that earn, as rule C already does (every line earning: `floor(total × rate)`,
  the result of before exactly). The EARNED row adds "(N% of the goods earning points)". No line that earns: 0 points, no
  EARNED row, the base 0.
- **Example**: 200 TND, 100 plain, 50 promoted, 50 clearance below its public price, rules A and B off, 150 paid by card
  and 50 by a method that gives none: eligible share 50%, payment share 75%, base 75, 75 points at 1 pt/TND. Tiered (1.5
  above 200, 2 above 500): 600 TND of which 300 promoted, 1 TND stamp: base 300, 1.5 pts/TND, 450 points (1200 on the
  whole ticket).
- **Returns** (`ReturnHeaderService.eligibleGoods`, `LoyaltyService.applyReturn` with the two eligible amounts): on a
  ticket with a marked line, the points removed follow the share returned of the lines that earned: returned TTC of
  those lines (every return of the ticket, this one included) / their TTC, on the stored base (tier fall as before);
  returning a line that earned nothing removes nothing. The converted points given back still follow the share of all
  the goods. A ticket without a marked line (both switches on, every ticket of before, a null base): the return of
  before, exactly (the 6-argument `applyReturn`).
- **Changing a switch** counts for the sales made after it; the tickets already sold keep their marks and points.
  Changing a payment's method after the sale recalculates nothing.
- **Front**: the programme page (`LoyaltyProgramManagement.vue`): the two switches in the "Gagner des points" section of
  the form (on by default for a new programme) and two Oui / Non lines in the details; a programme owned by the head
  office is read-only at the store, as the rest of it.
- **The till** (`@/libs/loyalty-points`: `eligibleShare`, `pointsEarned(program, total, stamp, share)`; used by
  `ItemSelection.vue`'s `loyaltyPointsPreview`, the rail's « jusqu'à +n pts »): the same rules line by line on the
  cart (each line's TTC, discount source, discount, clearance flag, public and unit prices), a cart promotion or a
  ticket discount taking the whole ticket with rule A off, the same base, tier and stamp rule as the sale. Both switches
  on: the share is exactly 1, the number of before. Rule C is still unknown there (a maximum). The server decides at the
  sale; the till only previews. A cart line that earns nothing because of rule A or B carries a small "0 pt" badge on
  its title row (`lineEarnsNothing`; `pos.itemSelection.noPointsBadge` / `noPointsTitle`, fr / en / ar; the size of the
  other title badges, so the line keeps its height): with rule A off and a discount on the total, every line; never
  with both switches on, never without a member on the ticket. Proved by `tools/loyalty-points-check.mjs` (the cases of
  `LoyaltyEligibleLinesTest` beside those of `LoyaltyEarningTiersTest`, and the hint's).
- **Database**: the section `loyalty-eligible-lines` of `db/3.6.0/update.sql` (every store and head office; re-runnable; APP_VERSION 3.5.0 or
  3.6.0, unchanged) adds the three columns in Hibernate's form (`LoyaltyScriptsColumnsTest`); no data (null: yes).
- Tests: `LoyaltyEligibleLinesTest` (core: defaults unchanged and no line read; rule A with a promoted line, a manual
  line discount, a sales discount, SALES_PRICE, a ticket discount, a cart promotion, a convention ticket discount, an
  item-level code, a convention line; rule B below and at the public price; A, B and C together; tiered; points spent
  and stamp; no eligible line; returns of the eligible line, of the other, both, partial quantities, the converted
  points; an old ticket; the switches), `ReturnEligibleGoodsTest` (store: the amounts a return gives, earlier returns
  and partial quantities included), and every loyalty test of before, unchanged.

### Levels (3.8.0)

**Status**: built (back end B1 to B5, front F1 to F3), screen-tested on 2026-12-14 (8 tests passed, the head office with
stores B and D), closed with 3.8.0 (tag `v3.8.0`). Left for later: the level on the receipt.

Loyalty member levels ("niveaux de fidélité"): B1 the programme's settings, B2 the member's level where loyalty is
kept (below, "The member's level"), B3 the head office applying the stores' movements and the member's copy down.
A level is a label: the points earned and spent are unchanged.
- **Programme**: `loyalty_program.levels_enabled` (`LoyaltyProgram.levelsEnabled`, null = off, the default),
  `loyalty_program.level_validity_months` (`levelValidityMonths`, null = 0) and the levels in the table
  `loyalty_program_level` (`LoyaltyProgramLevel`: `name` nvarchar(50), `min_points` int, the points a level starts at),
  mapped as the earning tiers (`@ElementCollection(fetch = EAGER)` + `@Fetch(FetchMode.SELECT)`, the list replaced as a
  whole) and always given sorted by `min_points` (`LoyaltyLevels.sorted`).
- **Rules** (`LoyaltyLevels.normalize`, `checkValidity`, beside `normalizeTiers`), only with the switch on: 1 to 10
  levels; each name trimmed, not empty, at most 50 characters, unique case ignored; each `minPoints` a whole number 0 or
  more, unique; exactly one level at 0 (every member always has a level); the validity a whole number 0 or more (empty =
  0). The state the programme **will have** is checked: switching on checks the levels it already holds. With the switch
  off the list and the validity are saved as given (sorted), only what a row needs is required (a name of at most 50
  characters, starting points). A decimal (10.5) or a text is refused while the JSON is read (`LoyaltyLevelNumbers`;
  Jackson would otherwise cut 10.5 to 10). Each refusal is **400** `{error, code, params}` (`LoyaltyLevelRefusal`,
  translated by the front as `serverErrors.<code>`): `LOYALTY_LEVELS_COUNT` (count, min, max),
  `LOYALTY_LEVEL_NAME_EMPTY` (level), `LOYALTY_LEVEL_NAME_TOO_LONG` (level, max), `LOYALTY_LEVEL_NAME_DUPLICATE` (level,
  name), `LOYALTY_LEVEL_MIN_POINTS_INVALID` (level, value), `LOYALTY_LEVEL_MIN_POINTS_DUPLICATE` (level, minPoints),
  `LOYALTY_LEVEL_NONE_AT_ZERO`, `LOYALTY_LEVEL_VALIDITY_INVALID` (value); `level` is the place in the list sent (from 1).
- **API**: `POST /loyalty/programs` (a new programme carries the levels of its form; absent = off, 0, none; refused
  before the current programme is closed) and `PUT /loyalty/programs/{id}` (`levelsEnabled`, `levelValidityMonths`,
  `levels`: each absent = unchanged, `levels: []` = none). **Never locked** by the programme's transactions (as rules A,
  B and D). At a store whose loyalty the head office owns the programme stays read-only (409, as before). Read back in
  `LoyaltyProgramDTO`, `GET /loyalty/config` (`activeProgram.levelsEnabled`, `levelValidityMonths`, `levels`) and the
  event log's description ("Niveaux de fidélité", "Validité des niveaux (mois)", "Niveaux": "Bronze dès 0 pts | Or dès
  5000 pts", each written only when set).
- **Head office → store**: `LoyaltyProgramCopyDTO` carries the three as the head office holds them;
  `LoyaltyCopyWriter.saveProgram` writes them and its signature counts them, so a change of the levels alone is copied
  down. An older store ignores them (the DTO's `ignoreUnknown`); a copy from an older head office reads as off, 0, none.
- **Database**: `db/3.8.0/update.sql`, section `loyalty-levels` (nullable, no backfill, Hibernate's form:
  `LoyaltyLevelsScriptTest`).
- Tests: `LoyaltyLevelsTest`, `LoyaltyLevelsApiTest` (core), `HoLoyaltyRegisterTest.levelsCopiedDown` (head office),
  `SharedLoyaltyRoundTripTest.levelsCopiedDown` / `copyFromAnOlderHeadOffice` (network-tests).

**The level's fixed key (3.10.0)**
- `loyalty_program_level.level_key` varchar(36) (`LoyaltyProgramLevel.levelKey`): created once, kept when the level is
  renamed or starts at other points; never shown. For what must point to a level whatever its name (the promotions for
  loyalty members, `promotion.md`, "For loyalty members"). **The member still holds its level by name**: `LoyaltyLevels.keyHeld`
  gives its key (the level of that name, else the level of its balance; none with the levels off).
- **At a save** (`LoyaltyLevels.assignKeys`): the page sends each level's key back; a level keeps it when it is one of
  the programme's, once. No key sent: the key of the level of the same name (case ignored), else a new one. A **new
  programme** gets new keys, also when it was filled from the active one.
- **Never a change of the levels**: two levels are equal by name and points only, so a key alone asks for no
  reclassification, no confirmation on the page, nothing in the event's text.
- **Levels of before**: `db/3.10.0/update.sql`, section `loyalty-level-key`: a key computed from the programme's code,
  the level's name and points, so the head office and its stores get the same one; only where there is none.
- **Copy down**: the key travels with its level; a key alone is written at the store. An older store ignores it: when a
  store's heartbeat reaches 3.10.0, the head office sends it the active programme again if it has levels (or suspends the use of points)
  (`HoLoyaltyService.levelKeysForStore`, as the reserved promotions at 3.6.0). A copy without keys (an older head
  office): the store keeps its own, by name.
- Tests: `LoyaltyLevelsTest.fixedKeys`, `keyAloneIsNotAChange`, `LoyaltyLevelKeyScriptTest`, `LoyaltyLevelsRunTest`
  (core), `HoLoyaltyRegisterTest.levelKeysCopiedDown`, `StoreServiceTest` (head office),
  `SharedLoyaltyRoundTripTest.levelKeysAtTheStore` (network-tests).

**The member's level (B2)**
- **Member**: `loyalty_member.level_name` nvarchar(50) (`LoyaltyMember.levelName`, the name of a level of the list;
  null: none yet) and `loyalty_member.last_purchase_at` datetime2 (`lastPurchaseAt`). Nullable, no backfill: a member of
  before has no level until its balance next moves. In `LoyaltyMemberDTO` (`levelName`, `lastPurchaseAt` ISO).
- **The rules** (`LoyaltyLevels.levelFor`, `afterBalanceChange`, pure, beside `LoyaltyLedger`): the level for a balance is
  the one with the highest starting points at or below it. Levels off (or no active programme): nothing computed,
  nothing written. **Validity 0**: after every balance change, the level for the new balance (up or down). **Validity
  more than 0**: the balance went up, the level rises when the level for the new balance starts higher; it never goes
  down here (a spend, a return, a negative adjustment keep it; going down after N months without a purchase is a later
  step's night job). A member **without a level, or whose level's name is no longer in the list** (the name compared
  ignoring case since B3: a renamed level counts as removed) gets the level for the new balance, in both modes.
- **Where** (`LoyaltyService.applyLevel`, before the member's save of the change: no extra write): `earnPoints`,
  `redeemPoints`, the two movements of a return (points given back, points removed: `reverse`) and `adjustPoints`, with
  the **active** programme's levels. A return takes them from the programme its ticket's points were moved with while
  that programme is not closed (it is the active one; no query, a return reads no programme otherwise), from the active
  programme when the ticket's was closed since (`levelsProgramOfReturn`). A sale earning 0 points writes nothing, as
  before.
- **Enrolment** (`createMember`): the active programme's levels on, the level that starts at 0.
- **Last purchase**: set by `earnPoints` and `redeemPoints` (a sale that moved points), levels on only; a return or an
  adjustment never sets it.
- **Where the loyalty is kept**: a store with its own loyalty and a head office apply the rules. A store whose loyalty
  the head office owns (`LoyaltyNetworkHooks.levelsHeldByHeadOffice`, true in `StoreLoyaltyHooks`): validity 0, the
  level of the balance the store shows; validity more than 0, the store never changes a member's level (the head
  office's arrives with the member's copy, B3); the enrolment and the last purchase as everywhere.
- Not yet (later steps): the receipt. The programme page: F1 below; the members page: F2 below; the POS: F3 below.
- Tests: `LoyaltyMemberLevelsTest` (core: off, validity 0, the customer's example with validity 6, returns and
  adjustments, a return after the programme changed, the enrolment, a level removed from the list, a store owned by the
  head office in both modes),
  `SharedLoyaltyRoundTripTest.memberLevelAtTheStore` (network-tests, the real store hooks).

**The head office and the copy down (B3)**
- **Level names, case ignored**: a member's level is found in the list ignoring case (`LoyaltyLevels.named`); a held
  level is written back with the list's spelling. A level renamed with other letters (not only their case) counts as
  removed: the member gets the level of its next balance.
- **The head office applies the stores' movements** (`HoLoyaltyReceiver.receiveMovement`, after `LoyaltyLedger.apply`,
  in the same write): the same rules as a local installation (`LoyaltyLevels.Settings.afterBalanceChange`) with the
  levels of the head office's active programme, read once per batch (`activeLevels`). Validity 0: the level of the new
  balance, up or down; validity more than 0: an increase may raise it, a decrease keeps it; no level or a name no longer
  in the list: the level of the new balance. Levels off: nothing computed, nothing written.
- **Last purchase at the head office**: an `EARNED` or `REDEEMED` movement of more than 0 points sets
  `last_purchase_at` to its store date (`movement_date` sent by the store) when that date is later than the one held:
  movements may arrive out of order, the latest is kept. A movement without a date, a return or an adjustment sets none;
  levels off: none.
- **Members arriving at the head office** (`receiveMember`): a member enrolled at a store, levels on, gets the level at 0
  (the level in the store's copy is not read). A card merged into an existing member (same phone): the card that keeps
  the points gets its level recomputed as after an increase (`LoyaltyLevels.asIncrease`): validity 0 the level of its
  balance; otherwise raised when its balance reaches a higher level, kept else, the level of its balance when it had
  none. The survivor is saved (and copied down) only when its consent or its level changed.
- **Copy down**: `LoyaltyMemberCopyDTO` carries `levelName` and `lastPurchaseAt` as the head office holds them
  (`of()`); `LoyaltyCopyWriter.signature` counts them, so a change of the level alone (a later step's night job)
  reaches the stores. An older store ignores them (`ignoreUnknown`); a copy without them (an older head office): the
  store keeps its own values, as `firstConversionAt`.
- **At the store after a copy** (`LoyaltyCopyWriter.saveMember`): validity more than 0 (or levels off), the head
  office's level as received; validity 0, the level of the balance the store shows (the head office's balance plus its
  own movements not applied there yet). Last purchase: the later of the store's and the head office's. The store's
  levels are read once and kept 60 seconds (`levels()`, `LEVELS_KEPT_NANOS`), so a pull of many members reads the
  programme once; every programme change at the store comes through the writer (`saveProgram`, `removeProgram`,
  `deactivateLocal`), which forgets them.
- **Deployment**: the head office before its stores. A 3.8.0 store under an older head office keeps its own level and
  last purchase (the copies carry none); a 3.8.0 head office's copies are read by an older store as before.
- Tests: `LoyaltyMemberLevelsTest.namesIgnoringCase` (core), `SharedLoyaltyLevelsRoundTripTest` (network-tests, a head
  office and two stores B and D through the real link: validity 6 across the network, validity 0 lowered by a spend at
  the other store, the store's own movements counted, a change of the level alone, an older head office and an older
  store, movements out of order, a merged card, levels off).

**The members import (B4)**
- **Where**: the head office only, as the import itself (`core.loyaltyimport`, `@ConditionalOnInstallation(HEAD_OFFICE)`);
  the level code is in core and does not depend on the installation (the core tests run it without the head office's
  hook).
- **The level**: with the active programme's levels on, each imported member gets `level_name` = the level for its
  opening balance (`LoyaltyLevels.Settings.levelFor`, the list's spelling), written in the member's own insert
  (`LoyaltyImportJdbc.insertMembers`, the same JDBC batch): no second pass, no service call per member. Levels off,
  or no active programme: no level, the import as in 3.7.0.
- **The programme**: read once at the start of the run, before the dry-run stop, as `HoLoyaltyReceiver` reads it
  (`findCurrentActivePrograms`, the first); the run keeps those levels to its end, a change of the programme during a
  run included. The log says which: "Loyalty import <run>: levels 3 (on)" or "levels off".
- **Last purchase**: none (the template has no purchase date); the rule for members without a purchase comes with the
  night job (B5).
- **To the stores**: nothing new: each chunk's record of the copies down (`HoLoyaltyImportHooks`) sends the members,
  and their copy (`LoyaltyMemberCopyDTO.of`) carries `levelName` since B3.
- **Not built**: a count of members per level in the run's summary (it needs a column of `loyalty_import_run`; it
  comes on the members page, F2).
- **Speed**: 200,000 members written in batches of 2,000 on H2, levels off against on, four rounds each: 2.4 to 2.6 s
  off, 2.2 to 2.5 s on (no difference beyond the noise); `levelFor` alone about 10 ms for 200,000.
- Tests: `LoyaltyMemberImportTest.levelsAtImport` (0, 200, 201, 400, 401 → Member, Member, Ambassador, Ambassador,
  Legend; two chunks; the programme read once; no last purchase), `levelsOff`, `dryRunWithLevels` (core);
  `SharedLoyaltyLevelsRoundTripTest.importedMemberReachesTheStores` (network-tests).

**The night run and the reclassification (B5)**
- **What** (`LoyaltyLevelsRun`, core; modelled on the Journal's cleanup `EventLogCleanup`): each night at the hour of
  `loyalty.levels.night-hour` (0 to 23; absent or empty: 2, i.e. 02:00; any other value stops the start, naming the
  key), on an hourly tick, and at once by "run now". One run at a time (the night and the button alike), its own thread
  "loyalty-levels", the last result kept in memory.
- **Where**: where the loyalty is kept: a head office, a store with its own loyalty. Never at a store whose loyalty the
  head office holds (`LoyaltyNetworkHooks.levelsHeldByHeadOffice`): the head office's run reaches it by the copies
  down. Levels off or no active programme: nothing read, nothing written.
- **The rules** (`LoyaltyLevels.Settings.atNightRun`, the active programme's levels read once per run): validity more
  than 0, a member with no `last_purchase_at` or one older than N months gets the level of its balance, up or down
  (imported and new members included: no clock of their own); a purchase inside the N months keeps the level, even
  when the balance gives a lower one; in both modes a member with no level or a name not in the list (case ignored) gets
  the level of its balance. Validity 0: nothing else (the sales keep the level on the balance).
- **Reclassification** (`loyalty_program.levels_reclass_requested_at`, datetime2, nullable): set to the time of the
  change by `LoyaltyService.updateProgram` when, the levels on after the save, the switch went on, the validity
  changed, or the list changed (a level added, removed, renamed, its starting points); by `activateNewProgram` for a
  new programme with its levels on (another programme becoming the active one: only one is active at a time, a new one
  closes the current one; a new one starting later keeps its marker until it is active). A save that changes nothing in
  the levels, or switches them off, sets nothing. The next run then gives every member the level of its balance (the
  purchase rule does not apply), and clears the marker at its end only when it still holds the time the run read (a
  change during the run asks for another run). Never read from or written to JSON, never copied down.
- **The writes**: the members read by id in chunks of 2,000 (`id > last order by id`); the ones whose level changes
  written in one JDBC batch per chunk, each its transaction, each update guarded by the balance and the level read (a
  sale between the read and the write wins: that member waits for the next run). Only `level_name`: never the
  balance, the ledger, `last_purchase_at`, `first_conversion_at`. A run cut short keeps its committed chunks and
  the marker: the next run goes through every member again, the ones already done no longer change.
- **Copy down**: at the head office each chunk's changed cards are one record of the copies down
  (`HoLoyaltyLevelsHooks`, as the import's `HoLoyaltyImportHooks`); the stores write the level as received
  (validity 0: from their balance, B3).
- **Run now** (`LoyaltyLevelsAPI`): `POST /loyalty/levels/run` starts the same run at once: 202 and the state;
  needs `write:admin-loyalty-levels-run` (given to ADMIN at every start, head office and store; other roles on the Roles
  page), 403 `LOYALTY_LEVELS_RUN_FORBIDDEN`; 409 `LOYALTY_LEVELS_HELD_BY_HEAD_OFFICE`, `LOYALTY_LEVELS_OFF`,
  `LOYALTY_LEVELS_RUN_BUSY` (a run going on); `{error, code, params}`. `GET /loyalty/levels/run` (any logged user):
  `running`, `heldByHeadOffice`, `levelsEnabled`, `reclassificationPending`, `nightHour`, `last` (`startedAt`,
  `endedAt`, `by` (null: the night), `checked`, `changed`, `reclassification`, `completed`, `skipped`,
  `error`).
- **The event**: `LOYALTY_LEVELS_UPDATED` (subject `LOYALTY`, Notable, its amount the members changed), one per run
  that changed at least one member, night or button: who (the user, or "la tâche de nuit"), the members checked and
  changed, a reclassification or not. None for a run that changed nobody. Written where the Journal is on (a store).
- **Database**: `db/3.8.0/update.sql`, section `loyalty-levels` (B5): the marker column, guarded, in Hibernate's form
  (`LoyaltyLevelsScriptTest`).
- Tests: `LoyaltyLevelsRunTest` (core, H2: the rules with validity 6 and 0, an unknown or empty level, the
  reclassification and its marker, a change during a run, where it never runs, a run that changes nobody, chunks and an
  interrupted run, the night's hour, run now), `LoyaltyLevelsTest.reclassificationAsked` (each change of the levels),
  `SharedLoyaltyLevelsRoundTripTest.reclassifiedMemberReachesTheStores` (network-tests).

**The programme page (F1, front)**
- **Section "Niveaux"** of the programme's form and details (`LoyaltyProgramManagement.vue`, after "Expiration", the
  same look as the earning tiers): the switch (off by default); with it on, the validity in months (0: the level
  follows the balance; more: kept after a conversion, reviewed after that many months without a purchase) and the
  list, name + starting points per row, add and remove (at most 10), the rows sorted by starting points when a
  starting points field is left, the ranges written under the list. Switched off, the rest is hidden and kept in the
  form; a save with the switch off sends the complete rows and a valid validity (the back end does not check them while
  off), so nothing typed is lost. Never locked by the programme's transactions, as the back end.
- **A new programme** starts with the active programme's switch, validity and levels.
- **Errors on their field**: the B1 codes (`{error, code, params}`, `params.level` = the row's place in the list
  sent, the rows sent in the order shown) under the row's name or starting points, the validity, or the list
  (`LOYALTY_LEVELS_COUNT`, `LOYALTY_LEVEL_NONE_AT_ZERO`). A decimal or a text in a number, which the back end refuses
  without a code while reading the JSON, is caught by the page with the same texts.
- **Confirmation** before a save that asks for a reclassification, by B5's own rule (levels on after the save, and a
  new programme, the switch going on, the validity or the sorted list changed; names trimmed): every member reclassified
  from its balance at the night run (its hour from `GET /loyalty/levels/run`), or at once with the button. A save
  that changes nothing in the levels, or turns them off, asks nothing. After such a save of the active programme, its
  details open, where the button is.
- **The run's block** (`views/admin/loyalty/LoyaltyLevelsRunStatus.vue`), in the section of the **active**
  programme only (details, and the form of the active programme): pending or up to date (or levels off), the night's
  hour, the last run (when, by whom or the night run, members checked and changed, a full reclassification, stopped or
  interrupted, skipped and why; none after a restart). "Reclassifier maintenant" with the right
  `write:admin-loyalty-levels-run` only; busy while a run goes on (the state read every 2 s until its end); waits for
  the save while the form holds level changes; the refusals (busy, levels off, held by the head office, the right)
  shown translated in the block. At a store whose loyalty the head office holds: the details only, one line "computed
  by the head office", no button.
- **Roles**: the right in the store's loyalty group (not at a store whose loyalty the head office holds), at the head
  office beside "Programmes fidélité" (`extraPermissions` of its route); named "Niveaux fidélité (reclassifier
  maintenant)" (`libs/right-labels.js`; the event log's name in `AdminLabels.java`, written by
  `tools/admin-labels-check.mjs --write`).
- Labels in fr, en, ar, the 12 codes of B1 and B5 as `serverErrors.<code>`. Check: `tools/loyalty-levels-check.mjs`
  (the front: the confirmation's rule, the payload, each code to its field, the labels, the codes against the Java).
- 3.10.0: before a change that takes a level away (a level removed, the levels off, a new programme, the current one
  deactivated, deleted or ended by its dates), the page lists the promotions for loyalty members that name it and for whom
  each stays; a warning, never a refusal (`promotion.md`, "The form, the list and the programme page (F3)").

**The members page (F2)**
- **The answer** (`GET /loyalty/members`, core: the head office and every store): while the active programme's levels
  are on, `levels` (the list's names by starting points, the filter's choices) and `levelCounts` (`[{name, count,
  inList}]`, `LoyaltyLevelCountDTO`: every member, active or not, per level in the list's order with its zeros, then a
  name no longer in the list (members not reclassified yet, `inList` false), then the members without a level, name
  null, when there are some; names compared ignoring case). Off, or no active programme: neither key, and the level
  params are ignored: the answer of 3.7.0. Each member carries `levelName` and `lastPurchaseAt` (B2).
- **The filter**: `level=<name>` (one level; a whole card number answers its member alone when its level is that one,
  case ignored) or `noLevel=true` (level null or empty), with the search and the consent
  (`LoyaltyService.getMembersPage(search, consent, level, noLevel, page)`, the query built by `LoyaltyMemberSpecs`);
  neither, the queries of before.
- **The count**: one query, `select level_name, count(*) ... group by level_name`
  (`LoyaltyMemberRepository.countByLevel`), at each load of the page as the consent count, on the index
  `ix_loyalty_member_level_name` (`LoyaltyMember`'s `@Table`, `db/3.8.0/update.sql` section `loyalty-levels`, F2;
  SQL Server's plan: an index scan of that index, not of the table).
- **The page** (`LoyaltyMembersManagement.vue`): the column "Niveau" after the points, the select "Tous les niveaux /
  each level / Sans niveau" beside the consent's, the counts in the table's toolbar beside the consent count (a click on
  a count filters on its level, again to clear; a name no longer in the list is shown, not clickable), the level and
  the last purchase read-only in the member's points card. All of it only while the answer holds `levels`; a filter
  whose level is no longer a choice goes back to every member. At a store whose loyalty the head office holds: the
  same, with the levels it received.
- Tests: `LoyaltyMembersByLevelTest` (core, the real queries over H2: the filter with the search and the consent, a
  whole card, the counts in order with a stale name and no level, case ignored, levels off), `LoyaltyLevelsScriptTest`
  (the index in Hibernate's form); front `tools/loyalty-levels-check.mjs` (F2 part).
- **The cards' state (F3)**: `status=active` / `inactive` (inactive: false or null) filters in the query, with the
  search, the consent and the level (`LoyaltyMemberSpecs`, `getMembersPage(..., active, page)`); before, the page
  filtered the rows it had read (a page could show fewer rows, the total was every member's). Test
  `LoyaltyMembersByLevelTest.status` (pages of 2: the totals).

**The POS and the payment screen (F3, front, display only)**
- **Where**: the till's member pill (the cart's header, and its own row with the conventions), the attached member and
  the search results of the loyalty window, the member of an enrolment's duplicate; the payment screen's member badge
  and its conversion panel ("Niveau : …" after the points available). The level beside the points; nothing else moves
  (points, sale, return, conversion).
- **When**: while `GET /loyalty/config`'s `activeProgram.levelsEnabled` is true (the till reads it when a member is
  attached or the loyalty window opens, the payment screen at its start); off, no active programme or an older back
  end: nothing, as in 3.7.0. A member without a level: no label (`libs/loyalty-levels.js` `memberLevelName`).
- **No back-end change**: the member search, the attach and the head office's fresh read (`/loyalty/member/{id}/fresh`)
  answer `LoyaltyMemberDTO`, which carries `levelName` since B2.
- **After a sale or a conversion**: the till starts the next ticket without a member (as the balance, never shown after
  the sale); the member attached again is read again, its new level with its new balance. At a store whose loyalty the
  head office holds, the fresh read brings the head office's level.
- Not here: the return screen (it shows the ticket's member and points; not asked), the receipt.

### The member stays on its ticket (3.9.1)

Until 3.9.1 the till lost the member attached to a ticket in three places, and the customer its points: "Retour" from the
payment page, a ticket put on hold, a page reloaded during a "Gestion" visit. No change to how points are earned or spent.

- **One place at the till**: `loyaltyMember` of the pos store (front), as the convention card; the POS screen and the
  payment page read and write it there (before: each its own, with a copy in `sessionStorage`). It ends with the ticket: the
  sale, the exchange or the split paid, the ticket put on hold, a user change.
- **The POS screen opens** ("Retour", the end of a visit, another page): the member stays only with a cart that has lines. An
  empty cart starts without one, as before, so a member never goes to the next customer.
- **A held ticket** keeps it in `sales_header.loyalty_member_id` (the column of the sale, no script): `save-pending` and
  `update-pending` take `loyaltyMemberId`, no point moves before the payment; `pending-sales` and `table-tickets` answer
  `loyaltyMember` (id, card, name, points), absent without one. The ticket has the member of the last request: one taken off
  at the till is off the ticket too, at the next hold or at the payment. A ticket held without a member ends the one of the
  lines it replaces; a card just attached on an empty cart stays.
- **The snapshot of a visit** (`libs/till-snapshot.js`) has the member among the ticket's fields.
- **Back, it is read again** (`libs/ticket-member.js`, `GET /loyalty/member/{id}`): deactivated (a merged card is) or no
  longer there, the ticket goes on without it and the cashier reads one sentence (`pos.loyalty.memberGone`). No answer: the
  member stays, the sale decides. While the loyalty is off a held ticket comes back without its member, nothing said.
- **3.10.0**: the ticket is priced with its member, and again when it changes, comes back or leaves
  (`docs/modules/promotion.md`, "At the till (F2)").
- An exchange keeps the original ticket's member (`applyExchangeMember`), not concerned. A part of a table paid apart
  (split) still carries no member.

Tests: `HeldTicketMemberTest`, `HeldTicketMemberAnswerTest`; front `tools/ticket-member-check.mjs`, `pos-visit-check.mjs`.

### Member phone number

Requested by Groupe Hammami (2026-09): the phone is required when a member is created and must be unique, so a cashier who can't find a member by name (spelling variants) can't give them a second card.
- `LoyaltyService.normalizePhone` removes spaces, dots, dashes, slashes, brackets and a `+216` / `00216` prefix. The number is saved in that form and must then be exactly 8 digits.
- Unique across **all** members, deactivated ones included. `LoyaltyService.validatePhone` rejects a duplicate by naming the card that holds the number, the active one first: « Ce numéro est déjà utilisé par la carte LYL-000090 (ALI KHARAT) », followed by « , carte désactivée » when that card is inactive.
- Create (`POST /loyalty/member`): always checked. Edit (`PUT /loyalty/member/{id}`): checked only when the normalized number changes, so members saved before the rule (shared or 7-digit numbers) can still be edited without retyping the number. A member saved with no phone must be given one on the next edit.
- HTTP: missing or badly formatted number → 400, duplicate → 409 (`IllegalStateException`). `POST /loyalty/member` used to answer 500 for every validation error.
- Frontend: phone marked `*`, `required` and `type="tel"` in the POS modal (`ItemSelection.vue`) and in the admin create and edit forms (`LoyaltyMembersManagement.vue`). The admin create button is disabled while the request runs.
- No database constraint: members that already share a number would block a unique index. In Hammami production (2026-09-25, 250 members) 9 pairs share a number, almost all the same person entered twice. Merge them by hand: **Adjust points** to move the balance to the card being kept, then deactivate the other card. With loyalty `LOCAL` uniqueness holds per database only; members are not synced between installations. With loyalty owned by the head office (step 4) it holds across the network: see "Shared loyalty".
- Tests: `core/src/test/java/com/digithink/zsretail/core/service/LoyaltyMemberPhoneTest.java`.
- 3.7.0: an index on `loyalty_member(phone)` (still not unique, for the reason above): the duplicate check and the
  search by phone read it.

### Members: indexes, names, search, numbering (3.7.0)

Loyalty members step 1, the prerequisites of the members import (ZEN: tens of thousands of members, their own card
numbers). Nothing changes for an installation that does not use it: the same members found, the same next card number.

**Database** (`db/3.7.0/update.sql`, section `loyalty-members`, re-runnable; `LoyaltyMembersScriptTest` compares it with
Hibernate's DDL, so a start with `ddl-auto=update` and the script give the same indexes):
- `ix_loyalty_member_phone` on `loyalty_member (phone)` (the phone check of each enrol and of the import, the search).
- `ix_loyalty_transaction_member` on `loyalty_transaction (loyalty_member_id)` (a member's history, the balance totals;
  before, a scan of the whole ledger).
- `loyalty_member.first_name` and `last_name` in `nvarchar(100)` (`@Nationalized`): an Arabic name was stored as `?`.
  `ddl-auto` never changes a column's type: the script does, keeping the column's nullability (a column longer than 100
  is left and a WARNING printed). The card, phone and email stay `varchar`.
- Where the names travel: the JSON of the API and of the copies down (`LoyaltyMemberCopyDTO`, UTF-8), the receipts
  (printed by the front from that JSON), the event log and the communication tables (already `nvarchar`). The step's
  clean-up (section `arabic-names`, entities `@Nationalized`) moved the other columns a name reaches from `varchar` to
  `nvarchar` of the same length, nullability kept: `ho_ticket.customer_name`, `cashier_name`, `loyalty_member_name` (255,
  the head office's ticket copies), `hol_down_record.record_name` (255, the store's row of a member copied down),
  `reason`, `info` (1000), `hol_loyalty_member_copy.last_error`, `hol_exchange_log.error` (1000, a head office message
  may quote a name). Run twice on `pos_headoffice` and `pos_store_b` (2026-12-07): the second run changes nothing.

**Search**
- POS (`GET /loyalty/member/search?q=`, `LoyaltyService.searchMembers`): the text trimmed; a **whole card number**
  (`findByCardNumber`, the unique index, any case) of an active member answers that member alone, `exactCard: true`.
  Otherwise the search of before (fields above), now in the query: active members, oldest first, at most
  `LoyaltyService.SEARCH_LIMIT` (50) — 51 asked, `truncated: true` when the 51st exists. The answer is an object
  `{members, truncated, exactCard, limit}` (before: a list); under 2 characters, no member.
- Members page (`GET /loyalty/members?search=`, `getMembersPage`): a whole card number (active or not, the consent filter
  applied) is its member alone on page 0, total 1; otherwise the paged search of before (card, first name, last name,
  phone).
- Front: the POS window searches 400 ms after the last key as before; **Enter** (a scanner's last key) cancels the wait
  and searches now, and an `exactCard` answer attaches its member (loyalty only; with conventions too, after the
  convention card was not found). Under the list, "Liste limitée aux 50 premiers membres…" when `truncated`. Only the
  last search's answer is shown. The Members page: Enter searches now.

**Numbering**
- `LoyaltyCardNumbers.next(prefix, repository)`: `findMaxCardSequence(likePattern(prefix), prefix.length())`, one native
  `MAX` over the cards `LIKE prefix%` (the unique index, a seek: `CAST(:pattern AS VARCHAR)`, a `nvarchar` parameter
  scanned it), counting only those whose rest is 1 to 18 digits, plus one, six digits at least. The same rule for
  `LYL-` (loyalty `LOCAL`), `LYL-HO-` and `LYL-<store>-`: results checked read-only against the old queries on the dev
  databases (`LYL-` 250, `LYL-HO-` 11, `LYL-STORE-B-` 32, `LYL-STORE-C-` 25). Before, the network prefixes loaded every
  card of the prefix (`findCardNumbersLike`) and `LOCAL` had its own query.
- `HoLoyaltyService.currentTargets()` (the head office's start, copies down backfill) reads the card numbers only
  (`findAllCardNumbers`), not every member.
- A card entered by hand or imported must not take the form of these sequences (`LYL-` + digits): the next number would
  follow it. ZEN's own numbers (other prefixes) are never counted.

Tests: `LoyaltyMembersScriptTest`, `LoyaltyMemberSearchTest`, `LoyaltyMemberSearchQueryTest` (active, order, page, an
Arabic name, `findAllCardNumbers`), `LoyaltyCardNumbersTest` (`local`, `sequenceOf`), `HoLoyaltyRegisterTest.targetsReadCardNumbersOnly`;
the Arabic names: `ArabicNameColumnsTest` (headoffice: `ho_ticket`'s DDL and a ticket copy's JSON to the `HoTicket`;
store: the `hol_*` DDL), `DownRecordLogTest.arabicTexts`, `LinkExchangeLogTest.arabicError`,
`SharedLoyaltyRoundTripTest.arabicNameThroughTheLink` (copied down, its down record's name, sent up, quoted in a
rejection: the member copy's last error, the exchange log's error).

### A card number typed in the member form (3.7.0, step 2a)

Loyalty members step 2a: on creation the card may be typed or scanned (ZEN's own cards). Empty: the number is made as
before (`LYL-...`). Typed: checked, then stored **as typed** (trimmed), compared in any case. It never changes after.

**The check** (`core.service.LoyaltyCardCheck`, one class for the form and, step 2b, the Excel import's whole list):
`check(List<String>)` answers each card's `LoyaltyCardRefusal` (or null) in the list's order, one lookup per place for the
whole list (`LoyaltyCardPlaces`; `JpaLoyaltyCardPlaces`: by `in` lists of 1,000, the item, barcode and badge columns
read whole above 50 cards, as the convention import does). In order, each with its code (front `serverErrors.<code>`,
fr / en / ar) and status:
- form, 400: more than 50 characters `LOYALTY_CARD_TOO_LONG` (`params.max`); a blank or a control character inside
  (space, tab, no-break space, a scanner's GS) `LOYALTY_CARD_INVALID`; starting `LYL-`, any case, the whole prefix
  (the application's numbering: `LYL-000001`, `LYL-HO-`, `LYL-<store>-`) `LOYALTY_CARD_LOYALTY_RANGE`; starting `VND-`
  (the sellers' cards) `LOYALTY_CARD_SELLER_RANGE`; the same card twice in one list, the later lines
  `LOYALTY_CARD_DUPLICATE`;
- already something else, 409: a member's card (inactive too) `LOYALTY_CARD_TAKEN`; a card merged into another member
  at the head office (`ho_loyalty_alias`, `HoLoyaltyAliasCards`) `LOYALTY_CARD_MERGED`; a convention card
  `LOYALTY_CARD_CONVENTION`; an item code `LOYALTY_CARD_ITEM_CODE`; an item barcode (the item's own or `item_barcode`)
  `LOYALTY_CARD_BARCODE`; a user's badge `LOYALTY_CARD_BADGE`.
- The card never changes: an update (`PUT /loyalty/member/{id}`, the store's change through the head office) carrying
  another card is refused, 409 `LOYALTY_CARD_IMMUTABLE`; none, or its own in any case, passes.
- `LoyaltyAPI` answers a refusal `{error, code, params, field: "cardNumber"}`; the front shows it under the field.

**Shared loyalty: two stores, one card.** Before, the head office answered `EXISTS` for any card it knew: two stores
could put two people on one card (the second store's movements applied to the first one's person, the copy down
refused at the second store as `LOCAL_CARD`). Now:
- `HoLoyaltyReceiver` accepts a known card (`EXISTS`) only from the store that created it (`createdBy` =
  `STORE:<code>`); any other sender, also for a card the head office made (its page, the import), gets it rejected
  with the code `LOYALTY_CARD_TAKEN` (`LoyaltyMemberResultDTO.code`). A merged card is `MERGED` only for the store that
  merged it, otherwise rejected `LOYALTY_CARD_MERGED`. A typed card (any card not starting `LYL-`, which
  a store never lets through typed) runs the whole check there too (convention cards, item codes, barcodes, badges of
  the head office); a `LYL-` card is a store's numbering, whatever store code it carries, and is not checked again.
- A store whose loyalty is the head office's (`StoreLoyaltyHooks.beforeMemberCreated`) checks the card here, then
  creates the member **at the head office first** (`POST /ho/loyalty/members`, one member, at enrol), and saves it here
  only when accepted. A refusal comes back at once with its code (409, shown under the field). The head office not
  answering: 503 `LOYALTY_CARD_NEEDS_HEAD_OFFICE` ("leave the field empty"); an empty card still works offline. The
  member's `hol_loyalty_member_copy` row is sent again by `LOYALTY_PUSH` and answered `EXISTS` (this store created it);
  the head office's copy coming down updates the member in place (origin `HEAD_OFFICE`): no `LOCAL_CARD`, no second
  member.
- A store with loyalty `LOCAL` (a franchise) makes no head office call: the check runs here only.
- **Deploy the head office before its stores**: an older head office answers `EXISTS` to a typed card another store
  holds, and has no code to send back.

**Known limit**: an item code or barcode imported later (ERP, catalogue copies) may equal a member's card; nothing
checks that direction in this step.

Tests: `LoyaltyCardCheckTest` (each refusal, a list), `LoyaltyMemberTypedCardTest` (empty, typed, refused, update),
`JpaLoyaltyCardPlacesQueryTest` (the queries over H2, by list and read whole), `SharedLoyaltyRoundTripTest.typedCard*`
(online and the quiet copy down, offline, two stores, the head office's whole check, the change refused).

### Card numbers: free or automatic (3.11.0)

Asked by ZEN: a programme may forbid typed card numbers. `loyalty_program.card_number_automatic`
(`LoyaltyProgram.cardNumberAutomatic`): null or false, **free entry**, as before (empty: made by the application); true,
**automatic only**.
- **Programme**: never locked by its transactions; `PUT /loyalty/programs/{id}`: absent = unchanged. A new programme that does
  not send it takes the one of the programme before (the active one, else the latest that started). In `LoyaltyProgramDTO`,
  `GET /loyalty/config` (`activeProgram.cardNumberAutomatic`, true or false: the member forms hide the field) and the event
  log ("Numéro de carte automatique", written only when on). No programme in force: free entry.
- **The refusal**: `LoyaltyService.createMember` (the member page, the till's enrolment, the head office's page) refuses a typed
  number, 400 `LOYALTY_CARD_AUTOMATIC` (`serverErrors.LOYALTY_CARD_AUTOMATIC`), and makes the number when the field is empty.
- **Not in `LoyaltyCardCheck`**: the Excel import keeps the numbers of its file, and the head office receives a member a store
  sends **even with a typed number** (a store that had not the setting yet): a member is never lost.
- **Stores**: the setting travels in the programme's copy (`LoyaltyProgramCopyDTO`; from an older head office it is absent: free
  entry). A store before 3.11.0 ignores it and keeps accepting typed numbers; when it reports 3.11.0 the programme is recorded
  again for it alone (`HoLoyaltyService.cardSettingForStore`), without a save.
- **Script**: `db/3.11.0/update.sql`, section `loyalty-card-automatic`, on the head office and every store.
- Tests: `LoyaltyCardAutomaticTest`, `HoLoyaltySuspensionTest` (the member received, the resend), `SharedLoyaltySuspensionTest`
  (the copy), `StoreServiceTest.versionReachingTheLevelKeys`.

### Members import (3.7.0, step 2b)

Loyalty members step 2b: at the **head office**, the members of the Excel file ZEN fills are imported (built for
200,000 lines). The back end in step 2b (`core.loyaltyimport`, every bean `@ConditionalOnInstallation(HEAD_OFFICE)`),
the screen in step 2d (below, "The page"). A store whose loyalty is `LOCAL` (a franchise) does not have it yet: the service is in core
and the head office's only part is its hook (`LoyaltyImportHooks`), so a store may get its own later.

**The file** (`LoyaltyImportFile`, read as a stream with POI's SAX reader: the sheet is never held whole). The sheet
`Adhérents` (any case, accents or not; any other sheet, "Instructions", ignored); its first row with content is the
header, a contract: `Numéro de carte · Nom · Prénom · Téléphone · Email · Date de naissance · Date d'adhésion · Solde de
points · A déjà converti des points`, in that order (compared without case, accents or the kind of apostrophe; a column
after the ninth ignored). A wrong or missing column stops the import at once: `LOYALTY_IMPORT_HEADER` with the column,
what was expected and what was found. A text cell is read as typed (leading zeros kept); a number cell as its plain
digits (never `1.2E+9`; a format of zeros, `00012345`, padded as shown); a card in a number cell of more than 15 digits
was already changed by Excel: refused `LOYALTY_IMPORT_CARD_CHANGED_BY_EXCEL`; a date cell as `JJ/MM/AAAA`; a boolean as
Oui / Non. Empty rows are skipped; each line keeps its Excel row. Limits (constants, no config line): 100 MB
(`MAX_BYTES`) and 500,000 lines (`MAX_ROWS`); above, refused with "split the file" (`LOYALTY_IMPORT_TOO_BIG`,
`LOYALTY_IMPORT_TOO_MANY_ROWS`). Not a zip (an `.xls`, a `.csv` renamed): `LOYALTY_IMPORT_NOT_XLSX`, checked on the first
bytes before POI opens it (POI keeps a handle on a file it cannot read, and Windows could not delete it).
`GET /loyalty/import/template` gives the empty file (card, phone and names columns as text, an Instructions sheet).

**Each line** (`LoyaltyImportChecks`), two levels (decision of 2026-12-08):
- a mandatory field wrong: the line is **refused**, its first reason in the columns' order: card empty; nom or prénom
  empty or over 100 characters; phone empty or not 8 digits (spaces, dots, `+216` / `00216` removed, as the member
  form); solde empty or not a whole number of 0 or more (`1 200` and `12,0` pass, `12.5` and `-3` do not);
- an optional field wrong: the member is **imported**, that field left empty, and the line gets a **warning** with its
  reason: email badly formed or over 150 characters; birth date not `JJ/MM/AAAA` (from 1900) or in the future;
  enrolment date not a date or in the future (today used); "A déjà converti" not Oui / Non (read Non). A line may have
  several warnings.

**The whole file**: the shared `LoyaltyCardCheck` on the whole list (the step 2a refusals, the same card twice in the
file, any case, included); a card a former import created (`created_by` `IMPORT:<run>`) is refused
`LOYALTY_IMPORT_ALREADY_IMPORTED` naming that run and its date, any other member's card `LOYALTY_CARD_TAKEN`. Then the
phones: twice in the file `LOYALTY_IMPORT_PHONE_DUPLICATE` (the first row named), already a member's
`LOYALTY_IMPORT_PHONE_TAKEN` (its card named): refused, never merged.

**Writing** (a real run): chunks of 2,000, each its own transaction: the chunk's cards and phones asked again (a store's
member may have arrived meanwhile: refused then, same codes), the members in one JDBC batch, their ids read back, one
opening ledger row per balance above zero, then the hook. 3.8.0: with the active programme's levels on, each member's
`level_name` for its opening balance in the same batch ("Levels (3.8.0)", "The members import (B4)"). A member: `created_by` = `IMPORT:<run id>`, `created_at` = the
enrolment date (start of the day) or the import's time, `loyalty_points` = `total_points_earned` = the balance,
`total_points_redeemed` = 0, `first_conversion_at` = the import's date and time when "A déjà converti" is Oui (not the
enrolment date: it would be false), active, no message consent, origin none, the run's function. The opening row:
`loyalty_transaction` `ADJUSTED`, 0 → the balance, "Solde d'ouverture", `created_by` the same. The head office's hook
(`HoLoyaltyImportHooks`): one `CopiesDownFeed.recordChanges(LOYALTY, codes, StoreTargets.all())` per chunk, in the
chunk's transaction: the members reach every store by the normal copies down, as a member created on the page. Step 2c: the head office
reads a page's members with `LoyaltyMemberCardQueries.findByCardNumberIn` (native, each card cast to the column's
`varchar(50)` and joined as a table of values: 1,000 cards in 16 ms with 198k members, against 1.3 s for the derived
query's nvarchar list), and the page of changes by seek (`docs/modules/head-office.md`, `ho_down_change`). A
failure keeps the chunks already committed; the same file run again refuses them as ALREADY_IMPORTED and imports the
rest.

**The function** (decision of 2026-12-08): when the head office has at least one active member function, the run must
name one (`memberFunctionId`): none `LOYALTY_IMPORT_FUNCTION_REQUIRED`, unknown or inactive
`LOYALTY_IMPORT_FUNCTION_UNKNOWN`. No hidden default. No active function: imported without one.

**The dry run** (`dryRun=true`, the default): the same reading and checks, the same counts and lines, nothing written
but the run's record. Its `imported` is what would be imported.

**One import at a time**: a second start while one runs (in this process, or a run `RUNNING` in the table) is refused
409 `LOYALTY_IMPORT_BUSY` naming it. The run goes on in a background thread (`loyalty-import`); its phase (`READING`,
`CHECKING`, `WRITING`, `DONE`) and progress are read live by `GET /runs/{id}`.

**The record**: `loyalty_import_run` (who: login in `created_by`, name in `user_name`; when: `started_at`, `ended_at`;
the file's name and size; dry run; the function; status `RUNNING` / `DONE` / `FAILED` / `INTERRUPTED`, its error code
and values; `lines_read`, `imported`, `refused`, `warnings` = lines with a warning) and `loyalty_import_line` (per run
and Excel row: level `REFUSED` / `WARNING`, column 1 to 9, card, code, values as JSON). The uploaded file is a
temporary file (`java.io.tmpdir/zsretail-loyalty-import/run-<id>.xlsx`), deleted when its run ends; at the start of
the application a run left `RUNNING` is marked `INTERRUPTED` (`LOYALTY_IMPORT_INTERRUPTED`) and the folder emptied.
A real run writes the event `LOYALTY_MEMBERS_IMPORTED` (Notable, subject Loyalty, its amount the members imported).

**The API** (`LoyaltyImportAPI`, `/loyalty/import`, head office). Every call needs `write:admin-loyalty-import`
(`ZZDataInitializer.LOYALTY_IMPORT_PERMISSION`, given to ADMIN at the head office), else 403
`LOYALTY_IMPORT_FORBIDDEN`. A refusal: `{error (in the language asked), code, params}`; `lang` fr (default), en, ar.
- `POST /runs?dryRun=true|false&memberFunctionId=&fileName=`: the file as the request's raw body
  (`application/octet-stream`; not multipart, so the 20 MB multipart limit does not apply). 202 with the run; the
  whole-file refusals at once (400; 409 busy).
- `GET /runs?limit=` (newest first), `GET /runs/current` (204 when none), `GET /runs/{id}`.
- `GET /runs/{id}/lines?severity=REFUSED|WARNING&page=&size=`: `{content [row, severity, column, columnName, card,
  code, params, message], page, size, totalElements}`, in the file's order.
- `GET /runs/{id}/report`: the `.xlsx` report (a summary sheet, then every line with its level, card, column and
  reason, in the language asked; right to left in Arabic). `GET /template`: the empty import file.

**The page** (front `ZSRetail-Front`, `views/admin/loyalty-import/LoyaltyMembersImport.vue`): its own page, not a tab of
the Data import page (the members import has no entity choice and no field mapping). Head office only, with the right
`write:admin-loyalty-import`; route `/headoffice/loyalty/members-import` (`admin-headoffice-loyalty-import`; the address
of step 2d, `/headoffice/settings/data-import/loyalty-members`, sends there), reached from Clients & fidélité › Import des
adhérents (the menu shows Clients & fidélité active), the Members page's "Importer" button and the card "Adhérents
fidélité" of the Data import wizard's grid (the Roles page lists the right with the menu link). The header: title,
subtitle and the way back to the members list. A wizard in the catalogue wizard's look (its stepper and drop zone
shared, `components/admin/import/`), one step on screen at a time, a done step clicked to go back:
1. **Modèle**: the explanation, "Télécharger le modèle", the nine columns (their header as in the file, mandatory or
   optional, what is expected).
2. **Fichier**: a drop zone (drag and drop or browse; the name and size once chosen; .xlsx, 100 MB) and the function
   (required when an active one exists).
3. **Vérification**: the file and function checked ("Changer de fichier" goes back), "Vérifier le fichier" (a dry run:
   upload, then the phases read every second), the result (`LoyaltyImportResult.vue`: counter cards read / to import /
   refused / warnings, All / Refused / Warnings, the lines by pages of 50, line, card, column and reason in the screen's
   language, the report). A file or function changed sends the page back to step 2 and clears the result.
4. **Import**: the summary (file, function, members to import, refused lines not imported), "Importer N adhérents",
   enabled only after a check that ended `DONE` of that same file (name, size, date) and function, with a confirmation
   naming N; then the outcome ("N adhérents importés", the result, "Voir les adhérents", "Importer un autre fichier").

Under the wizard, the runs' history card (the last 50: date, user, file, check or import, status, counts, "—" imported
for a check; a run's result, opened in step 3 or 4, and report). A run going on that the page did not start (another
user, another tab) is shown with its progress and the starts wait. The "same file" rule is the screen's: the real run reads
the whole file again and checks every line again, so a direct API call cannot import a line the checks refuse.
Calls and rules: `src/libs/loyalty-import.js`.

Texts: `LoyaltyImportTexts`, each code in French, English and Arabic. Tests: `LoyaltyImportFileTest`,
`LoyaltyImportChecksTest`, `LoyaltyImportTextsTest`, `LoyaltyImportTablesTest` (the script in Hibernate's form),
`LoyaltyMemberImportTest` (H2: dry run, real run, the file's duplicates, phones and cards taken, the same file twice,
chunks and a member arriving between two, the function, busy, wrong file, start clean-up, report, the right),
`HoLoyaltyImportHooksTest`. Database: `db/3.7.0/update.sql`, section `loyalty-import`.

### Shared loyalty (head office plan, step 4)

With `ownership.loyalty=HEAD_OFFICE` (store with `headoffice.url`), one member register for the network, held by the head office. Full description: `docs/modules/head-office.md`, "Shared loyalty (step 4)". With loyalty `LOCAL` (every existing install) nothing below applies and `LoyaltyService` runs exactly as described above.
- `LoyaltyService` calls `LoyaltyNetworkHooks` only when such a bean exists (head office, or store with loyalty owned by the head office): card number of a new member, which members count for the phone uniqueness, after a member or a program is saved. In the sale only `redeemPoints` calls it (step 5, `beforeRedeem`: a store may require a fresh balance to spend); `earnPoints` and `applyReturn` do not. `normalizePhone` is public, and the duplicate message comes from `phoneTakenMessage` (same text, also used by the head office).
- Card numbers: `LYL-HO-000001` at the head office, `LYL-<store code>-000001` at a store whose loyalty is owned by the head office, each its own sequence (`LoyaltyCardNumbers`). `LYL-000001` stays the format of loyalty `LOCAL`.
- `loyalty_member.origin` and `loyalty_program.origin` (`RecordOrigin`, null = `LOCAL`): `HEAD_OFFICE` marks the network register at a store.
- At the head office the existing pages manage the program, the members and the ledger; every change reaches every store (copies down). The stores' movements arrive as `loyalty_transaction` rows created by `STORE:<code>`, with the store and the sale in the description.
- At the store (`LoyaltyAPI`): enrolling checks the phone across the network first when the head office answers within 3 s (a phone with a card: today's 409 naming that card, the member saved here), otherwise checks here and creates here; the member is sent up by the job `LOYALTY_PUSH`. Edit, deactivate and link a customer go through the head office and need the store's right (`canEditMembers`); manual adjustments too (step 5, `canAdjustPoints`); the program answers 409. Search, the POS, earning, spending and returns are unchanged and work with the head office stopped; their `loyalty_transaction` rows are sent up by the job.
- Step 5: when a member is selected the POS calls `GET /loyalty/member/{id}/fresh` (the head office balance with a 3 s timeout, or the store's copy, never failing). Spending stays against the store's balance; a store set to `redeemRequiresOnline` at the head office refuses spending (in `redeemPoints`, through the `beforeRedeem` hook) unless the card was refreshed in the last 2 minutes. Overspends (a removal that found the head office balance lower) are listed at the head office. Returns are processed in the store that sold the ticket, or since 3.7.0 (exchange 2e) in another store taking part in the exchanges between stores; their movements reach the head office like the others (a return of another store's ticket sends that ticket's number with its rows, so its give-back is never taken for a manual adjustment). Enrol switch (2026-10-04): a store with `enrolRequiresOnline` at the head office refuses an enrol (503) when the head office does not answer the phone check; off by default.
- The balance shown at the store is the head office balance plus the store's movements not applied there yet: it never goes backwards because of the order of sync.
- The members and the program made at the store before the switch are switched off at the first pull (kept); their points are not moved to the network (importing an existing member list is a later tool).
- `GET /loyalty/network` (only then): `{ownedByHeadOffice, linkState, canEditMembers, canAdjustPoints, programEditable: false, pointsAdjustable, redeemRequiresOnline, freshWindowSeconds}` for the pages.
- Pages (step 4 frontend): members page shared with the head office (edit and deactivate with the right), program read-only, the POS offers the existing card on a duplicate phone; see `docs/modules/head-office.md`, "Step 4 pages (frontend)". The enrol 409 gives `existingCardNumber` and `existingCardActive` beside the message when loyalty is owned by the head office.

### Key Design Decisions
- **Loyalty failures refuse the sale with their reason**: `redeemPoints` / `earnPoints` are `@Transactional` and join the sale's transaction, so any failure there rolls the whole sale back. `SalesHeaderService.processLoyaltyPoints` therefore does not catch: the real reason (e.g. "Insufficient points", "Minimum redemption is 600 points", "Redemption exceeds maximum allowed") reaches the POS as HTTP 400/409. Before 2026-09 it caught the exception, and the cashier got Spring's generic `UnexpectedRollbackException` instead.
- **LoyaltyMember ≠ Customer**: Loyalty is lightweight — any walk-in can get a card; linking to a formal ERP customer is optional via nullable FK
- **LOYALTY_ENABLED only in GeneralSetup**: Full program config (rates, limits, expiry) lives in `loyalty_program` table
- **Immutable transaction log**: `loyalty_transaction` rows are never edited; adjustments create new `ADJUSTED` rows
- **ERP-ready**: `erp_external_id` on `LoyaltyMember`; `LoyaltyService` is modular for future ERP sync without changing core logic
- **SQL Server compatibility**: Card number sequence query uses native 3-arg `SUBSTRING` instead of JPQL 2-arg form

### Migration
- `012_add_loyalty_general_setup.sql` — idempotent insert of `LOYALTY_ENABLED=false` into `general_setup` (SQL Server T-SQL)
- New tables (`loyalty_member`, `loyalty_program`, `loyalty_transaction`) and new columns on `sales_header` are created by Hibernate `ddl-auto` or must be added manually via migration if using `validate` mode

- **2.2.2, member function**: required only when at least one active function exists (active not false, as the screens list them; `LoyaltyService.memberFunctionFor`, `MemberFunctionRepository.countActive`). With none (or only inactive ones) the field is hidden (POS popup, Loyalty members page) and the member is created without one; an update without one keeps the member's own. With loyalty owned by the head office the store applies the same rule before sending an edit (`StoreLoyaltyNetwork.edit`), and the head office accepts an edit without function (it keeps the member's own; its list mixes every store's functions). A database with an active function behaves as before. Tests: `LoyaltyMemberFunctionTest`, `HoLoyaltyRegisterTest.editWithoutFunction`, `SharedLoyaltyRoundTripTest.editWithoutFunction`.
- **3.3.0, consent to receive messages** (communication step 5, `docs/modules/communication.md` "Step 5"): `loyalty_member.message_consent` (no by default), `message_consent_at`, `message_consent_by`, changed only through `MessageConsent`. A member field with the communication module on or off; the tick (POS enrolment, members page) and the Messages column, filter (`GET /loyalty/members?consent=yes|no`) and count are shown only with `communication.enabled`. With loyalty owned by the head office it travels with the member (enrolment up, copies down, the edit through the head office), a missing value (older version) changes nothing, a merge keeps a newer yes and never lets a no remove a yes. Tests: `MessageConsentTest`, `SharedLoyaltyConsentTest`.
