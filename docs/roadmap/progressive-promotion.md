# Topic 3 of 3.12.0: the best price with a member or a convention, and the progressive promotion

Written 2026-12-25 on `feature/progressive-promotion`. **Accepted by Zein on 2026-12-25, with his answers below. Built: step
1, A1, A2 and the back end of B (B1, B2, B4). Left: the front (B3), the user guide and the release note.** What B built is
in `docs/modules/promotion.md`, "The progressive promotion". Two goals:

- **A.** A member's or a convention's price against "buy N, get M free": the customer always pays the lowest amount. Left open
  by topic 2 (`open-points.md`, "The best price between promotions: what is left"): built as a draft, right, too slow.
- **B.** The progressive promotion: steps "piece number: %", for example 2:10, 3:30, 4:40.

Each line below says what it rests on: **RAN** (run on this branch), **READ** (read in the code or the docs), **SUPPOSED** (a
design not built yet, or something not checked).

## The rules of B, as decided

- Pieces are counted over all the lines of the target (same item or any item of the target), whole quantities only.
- The cheapest pieces get the highest %.
- After the last step: a new cycle starts, or the last % is kept: an option of the promotion.
- All the rules of topic 2 stay: one discount per piece, the most precise target, then the priority, then the lowest amount, the
  ticket promotion last, the stamp out.
- No remise supplémentaire on it. Public offers only at first: refused at the save for members and conventions.
- The server computes every amount. A store that does not know this kind never receives it.

**Zein's answers of 2026-12-25** to the plan's five questions:

1. The return of a piece: today's way, its share of the line. The fair refund is a later topic, for the two kinds.
2. A line leaves the progressive promotion for its item's own discount or the ERP's when the cart then pays less.
3. A missing step is refused, by the form and by the server: the form shows every piece from the 2nd to the last one with its
   %, and 0 is allowed. "Buy 2, the 3rd at -20 %" is 2:0, 3:20.
4. One amount per sale line.
5. Priced again at the save: a bigger discount is refused with a 409, the same message as for a changed discount.

**The open point found while building B, decided by Zein on 2026-12-25 and built (step 0)**: a cart that held one item only
priced each of its lines alone (rule 6a of 3.1.0, commit `c4779a3d` of 2026-10-23, written as a test on the items when one
item was always one line). As soon as a cart has two lines, its pieces are now counted over all of them, even when they are the
same item: the progressive promotion (2 + 2 pieces pay 320, 380 before), "buy N, get M free" ("2+1" on lines of 2 and 1: 200,
300 before) and "from N pieces". A cart of one line: nothing moves. The amounts that move, one of them up, and the checks:
`docs/modules/promotion.md`, "One item on several lines"; for the customers, `docs/deploy-note.md`.

The amounts, steps 2:10, 3:30, 4:40, worked out by hand:

| Pieces | % given, highest to the cheapest | Total |
|---|---|---|
| 100 / 80 / 60 / 50 | 0 / 10 / 30 / 40 | 100 + 72 + 42 + 30 = **244** |
| 4 x 100 | 0 / 10 / 30 / 40 | 100 + 90 + 70 + 60 = **320** |
| 100 / 80 / 60 / 50 / 40, a new cycle | 0 / 0 / 10 / 30 / 40 | 100 + 80 + 54 + 35 + 24 = **293** |
| the same, the last % kept | 0 / 10 / 30 / 40 / 40 | 100 + 72 + 42 + 30 + 24 = **268** |

So: with Q pieces counted, the piece number k has the % of its step (a new cycle: of the piece `(k - 1) mod last + 1`; the last
% kept: of the piece `min(k, last)`), the list of the Q percentages is sorted, and the cheapest piece takes the highest one.

## 1. The engine in several files (step 1, built)

`PromotionCalculationService` was one class of 3,669 lines and 163 members. It is now nine files of the same package
(`docs/modules/promotion.md`, "The engine's files"): the class itself (the calls of the till, the cart, the three runs and their
merge, the ticket promotion: 1,341 lines) and `PromotionReads`, `PromotionLevels`, `PromotionFreeOffers`,
`PromotionCrossOffers`, `PromotionLinePrice`, `PromotionExplanation`, `PromoCodeCheck`, `PromotionRules`.

**How it was done**: by a script, not by hand. Every member is moved as it is. Three things only change in a member's text:
`private` is taken off a declaration another file uses; a call to a method that now lives in another file is given its
place (`reading.pricing(...)`, `engine.levels.resolve(...)`); five method references name the new class. Seven one-line
methods are added to the class to pass a call on (the explanation, the promo code, and five rules other classes and tests call
by its name). No test file is changed.

**How it is proven** (all RAN):

- **The same answers.** A new tool, `PromotionDrawnAnswersRecorder`, writes every answer of the engine to a file: the two
  recorded data sets, and 2,000 worlds drawn by seed (items in families, sections, catégories, divisions, three VAT rates, ERP
  prices and discounts, clearance prices, discounts per item; promotions of every kind, level and priority, "buy A, get B",
  ticket promotions, promo codes, a remise supplémentaire, promotions for members and of a convention with its monthly limit;
  typed discounts, quantities not whole, an item on two lines; each cart priced with nobody, a member, a card, both; the cart
  pass, each line alone and in the cart, the explanation, the promo codes) and, after each call of the cart pass, how many
  times each query ran. Before the split and after: the two files are the same byte for byte (187,891,704 bytes).
- **The recorder itself is stable**: run twice on the code of before, the same file.
- **The same text.** A second script reads the nine files and finds each of the 163 members of before with the same text, but
  for the three changes above; and nothing else in the files than the parts, their link to the class and the seven one-line
  methods.
- **The same time.** 250 large carts (12 to 30 items) priced twice each, nine rounds, the JVM warm: 210 to 294 ms before, 197
  to 214 ms after. `PromotionCartSpeedTest`: no cart slower (the table below).
- **The whole back end suite**, no test changed.

## 2. A: the member's or the convention's price against "buy N, get M free"

**Today** (READ, `PromotionCalculationService.linePrices` and `otherRuns`): a line a "buy N, get M free" takes keeps its public
price; the member's and the convention's runs do not even read it. So X at 20, 2 Y at 100, "2+1" on both, a member's 40 % on Y
pays 200 where 140 is reachable.

**The draft of topic 2** (READ, commit `bd0a2b6d`, branch `draft/point4-other-price-against-free`): the member's or the
convention's price becomes one more thing a line may leave a free promotion for, in the search that already tries the lines
that leave (`PromotionFreeOffers.settle`). Right on 2,150 drawn carts against the independent calculator. Not kept for two
costs:

1. **Queries: 28 instead of 19** on 8 lines of 8 families in an "N+M" with a member (RAN again here). The public cascade stops reading the
   levels of a line once a promotion takes it; the member's run must now read the wider levels of those lines: 8 families and
   "all items", 9 queries.
2. **Time** (RAN again here): a cart of 12 "N+M" with a member's prices on them goes from 2 ms to 34 ms, the large cart where
   everything ties from 66 ms to 90 ms. Each way the search tries asked the two other runs again for the lines left; and with
   a member's price on every line, every line may leave: the search goes to its limit of work where it stopped early before.

**The plan** (SUPPOSED, to be measured at each step):

- **A1, no rule changed: read the member's and the convention's promotions once.** Today a request with a member counts the
  active promotions for members (`countActiveForMembers`, one query), and with a card those of its convention
  (`countActiveReservedTo`, one query). These two counts become two lists (the same two queries, they return the rows: a few
  promotions). The member's and the convention's runs then take their promotions from these lists, matched to each item in
  memory (`PromotionReads.matchesBuyTarget` and `matchesLevel` already do it for the article bought of a "buy A, get B"); one more query, for the
  whole cart, only when such a promotion is an item group (its items are never loaded: which of the cart's items are in it).
  Their runs read no level any more: **never more queries than today, and fewer on a cart whose lines a public promotion takes
  early**. Proven as step 1: the recorder's answers the same, and its query counts the same or lower on every world.
- **A2 (built 2026-12-25).** What was built and measured is in `docs/modules/promotion.md`, "The member's or the convention's
  price against a buy N, get M free", and every amount that changed in `progressive-promotion-a2-amounts.md`. Against the plan
  below: the runs are worked out again only when leaving lines out makes a promotion "from N pieces" miss its quantity (not for
  each new set of lines: that was too slow with "buy A, get B", 166 ms on the worst cart); a cart with too many ways is settled
  as before too and the lower total kept, so no cart pays more than before (one drawn cart of 8,436 did, by 9.375, the search's
  work being spent sooner); the checks below hold, but one: with a member or a card, 43 of the 2,000 worlds read a few more
  queries (858 of 4.43 million), never a cart without them.
- **A2, the rule** (the plan). The draft's rule on top of A1, with two changes for the time:
  - when no promotion of these runs counts pieces ("from N pieces"), the usual case (ZEN: a percentage for members), a line's
    member price depends on nothing else: worked out once per line, read in a table by every way the search tries, as the
    item's own discount is today;
  - when one counts pieces, the runs are worked out again only for a set of lines not seen yet, and each time is charged to
    the search's work (`WORK`): the limit that makes the time the same whatever the cart stays the only limit.
  - A convention with a monthly limit: when the lines it takes out of a free promotion would pass what the card has left, it
    takes none out (the draft's `overLimit`).
- **Accepted only if** (the checks of step A2): the 8 families cart reads 19 queries or fewer; no world of the recorder reads
  more than before; `PromotionCartSpeedTest` passes with its limits unchanged (300 ms, 1 s for the worst), with the draft's two
  carts with a member added; the 250 large carts stay within 10 % of today's time; the drawn carts against the independent
  calculator (`CartCalculator`, the draft's version knows the member's price) all at the lowest total. If the time does not
  hold, A2 is not merged and A1 stays (it costs nothing).

**The figures** are in "What was measured" below.

**The known case (269.700 paid, 227.220 possible)** is a test since A2, with the lines Zein gave (149.800 + 119.900 + 54.900, a
"2+1", the members' 30 % on everything): `PromotionReviewCartsTest.theMemberPaysTheLowest`. The case of `open-points.md` (200
paid, 140 reachable) is in the same class.

## 3. B in the same calculation

**The idea: a progressive promotion is the general case of "buy N, get M free".** "2+1" is "the third piece at 100 %, then a
new cycle". Both count the pieces of the lines they take, give the most to the cheapest pieces, and a piece paid for them has
no other discount. So B goes where "N+M" is today, pass by pass, and takes its guarantees with it (the lowest amount, the same
total whatever the order of the lines, the time limit).

**Data** (SUPPOSED):

- `PromotionBenefitType.PROGRESSIVE_DISCOUNT`, with `promotionType = QUANTITY_PROMOTION`: the form's sixth card is read from
  it (a card is never stored, `promotion-offer.js` `offerOf`).
- Two columns on `promotion`, in `db/3.12.0/update.sql`: `progressive_steps` (varchar 255, "2:10;3:30;4:40") and
  `progressive_after_last` (`NEW_CYCLE` / `KEEP_LAST`). **A column, not a table**: the engine reads promotions by level; a
  table of steps would be one more query per promotion at the POS. The steps are read from the text once per request.
- `minimumQuantity` is the first step's piece number, set by the server at the save.
- The save (`PromotionService`, a new `PromotionStepsRule`): **as built, after Zein's answer 3**: every piece from the 2nd to
  the last one, each % from 0 to 100 with one above 0, the last piece the 20th at most; refused with a convention (`PromotionConventionRule`), for members (`PromotionMemberRule`), with a remise
  supplémentaire (`PromotionExtraRule`), with an article given ("buy A, get B"). The steps join the fields locked once the
  promotion is used in a sale (`PromotionService`, the lock list): a return then reads the steps of the sale.
- **The stores**: `PromotionCopyDTO` carries the two fields; `HoPromotionService.load` holds a progressive promotion back from
  a store below the version that knows it, as it does for several targets (`TARGETS_FROM_VERSION`): the store gets it as
  removed, and gets it by itself after its upgrade (`StoreService.recordContact`). READ: a store of before that received the
  unknown kind would fail to read the copy and keep an older promotion of that code active: the hold at the head office is
  needed, it is not a comfort.

**The passes, in order** (READ for what exists, SUPPOSED for what is added):

1. **Reads** (`PromotionReads`): nothing new, no new query.
2. **The cascade** (`PromotionLevels`): `LevelPlan.free[p]` marks a promotion that counts only the lines it takes; it becomes
   "takes pieces" (free or progressive). A line takes it when the pieces counted reach the first step. `take` gives the free
   pieces to the cheapest lines (`PromotionRules.share`); beside it, a new `PromotionRules.steps` gives each line the
   percentages of its pieces: the pieces of the lines taken, cheapest first (price with VAT to the millime, then the line's
   rank: never its place in the cart), against the percentages, highest first.
3. **The lowest amount** (`PromotionFreeOffers.settle`): a line may leave a progressive promotion as it leaves an "N+M": for
   its item's own discount, a promotion of the same level and priority, a "buy A, get B", and with A the member's or the
   convention's price. The cart that pays the least wins. `takenByFree` becomes "taken by pieces" in `mayLeave`.
4. **"Buy A, get B"** (`PromotionCrossOffers`): never on a line a progressive promotion takes, as for "N+M".
5. **The line's price** (`PromotionLinePrice.ownPrice`): a new branch beside `FREE_QUANTITY`: **one amount for the line**, VAT
   included, to the millime (the sum over its pieces of price x %), `discountPercentage` empty, the source `PROMOTION`. It is
   the form a "buy A, get B" at a discount has today (`price`, "one amount for the line").
6. **The runs** (`PromotionCalculationService`): the member's and the convention's runs never hold one (refused at the save).
7. **The ticket promotion, the stamp**: unchanged.

READ, to handle in B2: four places of the engine treat "not a percentage" as "a fixed amount" (`ownPrice`, `extraOf`,
`takesOff` / `valueOf`, `applyItemPromotionBenefit`): the new kind is handled before them.

**A line split between several %**: the line keeps one discount, an amount. Its detail (for example "1 piece at 10 %, 1 at
30 %") goes in a new field of the answer, `promotionSteps`, for the screen only, absent when the line has none (the answers of
today do not change). The till computes nothing: it takes the amount, as it does for a "buy A, get B" (READ, front:
`applyPriceResult`, `getLineTotalWithVat` takes the amount first).

**Proof of B2**: the recorder's file the same for every world of today (none has a progressive promotion); the four amounts
above as tests; `CartCalculator` (the independent calculator that tries everything) learns the kind, and the drawn carts with
it are all at the lowest total, whatever the order of the lines and of the promotions; the speed tests with progressive
promotions among the offers.

## 4. The return, the held ticket, the table, the receipt, the reports, the ERP

**What a sale stores** (READ, `SalesHeaderService.completeSale`, `SalesLine`): the line with one discount amount, VAT included,
no percentage, its net totals, the source `PROMOTION`, the promotion. No column is added to `sales_line`.

**The return of one piece** (READ, `ReturnHeaderService.doProcessReturn`): a piece is refunded its line's total divided by the
line's quantity, whatever the discount columns say. Nothing to build. With the steps 2:10, 3:30, 4:40:

| Ticket | Returned | Refunded today's way | The customer keeps | Bought alone, it costs |
|---|---|---|---|---|
| four items, one line each: 100 / 80 / 60 / 50, paid 244 | the 50 (paid 30) | 30 | three pieces for 214 | 214: the same |
| the same | the 100 (paid 100) | 100 | three pieces for 144 | 169: 25 less |
| one line of 4 x 100, paid 320 | one piece | 80 | three pieces for 240 | 260: 20 less |
| the same | all four, one by one | 4 x 80 = 320 | nothing | - |

So a customer who returns the dearest piece keeps the others cheaper than the promotion allows. It is the open point "buy N,
get M free" already has (`promotion.md`, "a customer can return the paid pieces at full price and keep the free one"), and
what the receipt shows: each line at what it paid.

- **Advised for the first delivery: today's way**, said in the user guide; the setting `BLOCK_RETURN_FOR_PROMOTION` refuses
  such returns where a customer wants it.
- **For later, with "N+M"**: refund what was paid less what the pieces kept cost under the promotion (the 100 above: 244 - 169
  = 75). It needs the ticket priced again at the return, the returns before it, the return in another store: a topic of its
  own, the same for the two kinds.
- SUPPOSED (arithmetic, not run): three returns of one piece of a line of 3 paid 260 refund 3 x 86.667 = 260.001, one millime
  too much; it is so today for any line with an amount.

**A held ticket** (READ, `savePendingSale`, `applyPricingToSalesLine`): the line is held as the till sent it and priced again
at its recall: nothing to build.

**A table's bill** (READ, `splitAndPay`, `SplitTicketDiscount`): a part keeps amounts worked out for the whole table. Advised:
a table with a progressive line is not split, refused as one with a member's price is (`MemberSaleCheck.checkSplit`). Tables
are used by no customer: the simplest refusal, no more.

**The receipt** (READ, front `sale-formats.js` `lineDiscountDisplay`): a line with an amount prints "Remise <promotion> : -X",
as a fixed amount does. Nothing to build; no detail per piece is printed.

**The reports** (READ): the promotions report, the sales report, the tickets X and Z, the Journal and the Excel export all read
the line's `discountAmount`; none reads a value per piece. Nothing to build.

**What the ERP receives** (READ, `TicketExportService.lineDiscountPercent` and the three mappers): a line without a percentage
is sent with the percentage worked out from its total (EMTOP: `Line_Discount_Percent`; ParaFendri and ZEN: 5 decimals), as a
fixed amount is today. Happyness sends no ticket. Nothing to build. Two limits that exist today for fixed amounts and will hold
for B: a percentage cut to 5 decimals may differ from our total by less than a millime in the ERP; a return in another store
sends no line percentage (`ForeignReturnService`).

**At the sale save** (SUPPOSED): the till's amounts are stored as sent; only a member's price is priced again
(`MemberSaleCheck`). A progressive line depends on the other lines: advised, the same check for a ticket that carries one (the
engine prices the cart again, a discount above its own is refused with 409 for the till to price again).

## 5. The form, the till, the example

**The form** (READ: five cards today, `promotion-offer.js` `OFFERS`; a new kind is one entry and its texts):

- A sixth card, "Remise progressive": `QUANTITY_PROMOTION`, `PROGRESSIVE_DISCOUNT`, on the same articles, no remise
  supplémentaire.
- "Quand ?": a sentence, "dès la 2e pièce" (the first step).
- "Quoi ?": the first list of values of the form: one row per step, "Pièce n° [2] : [10] %", a button to add a row and one to
  remove it; then "Après la dernière pièce : on recommence / on garde le dernier %".
- "Sur quoi ?": unchanged (the levels and their targets).
- "Réservée à": the member's and the convention's choices disabled for this card, with the sentence the other refused kinds
  have (`promotion-convention.js` `unreservableKind`).
- The list: the card's name, the steps as the benefit ("2e -10 %, 3e -30 %, 4e -40 %").
- The check tools know five cards (`tools/promotion-form-check.mjs`): they learn the sixth.

**The live example** (READ: `PromotionExample.vue` computes nothing, `POST /promotion/example` answers the rows): the server
answers one row per number of pieces, from 1 to the last step and two more, at one price: "4 pièces : 100 + 90 + 70 + 60 =
320", and the next cycle or the last % kept. One sentence under it: "les pièces les moins chères ont le plus fort %".

**At the till**:

- The cart line: the promotion's name and "Remise -X", as an amount shows today; under it, from `promotionSteps`, "1 pièce à
  -10 %, 1 à -30 %".
- "Promotions de cet article" (`ItemPromotionsPopup`, `POST /price-calculate/explain`): the steps, the pieces counted in the
  cart, what this line got; and when not applied, why (the reasons of today: below its first step is "quantity not reached").
- A new answer field must be copied in four places of the front to survive a recalculation (READ: `applyPriceResult` in two
  files, the comparison of `applyLineResults`, the recalled ticket).
- Not in the first delivery (see "To make it simpler"): a hint "une pièce de plus : -30 %".

## 6. EMTOP, Happyness, ParaFendri

- **Step 1** changes nothing for anybody: proven above. The drawn worlds hold their shapes: ERP prices and discounts (EMTOP),
  no ERP discount (Happyness, ZEN), a convention with its limit (ParaFendri).
- **A1** changes no amount for anybody (the same proof), and reads the same queries or fewer.
- **A2** changes an amount only on a ticket that has a member or a convention card, a promotion for them, and a "buy N, get M
  free" on the same lines; then the customer pays less. READ, `configs/customers`: EMTOP makes its own promotions and has no
  head office; ParaFendri's stores have conventions (`convention.enabled=true`): a convention's price may then take a line
  out of an "N+M". SUPPOSED: whether a customer has both kinds of promotions today was not looked at in a database.
- **B** changes nothing until a progressive promotion is created: the two columns are empty, the kinds of today go through the
  code of today (the recorder's file the same). Who can create one: a store that makes its own promotions (EMTOP,
  ParaFendri, a store without head office) at its own version, so it knows the kind; a head office (Happyness, ZEN), whose
  stores below the version never receive it.
- With an ERP discount on the line (EMTOP): see the question on it.

## 7. The steps, each deliverable alone

| Step | What | Changes an amount? | Proof |
|---|---|---|---|
| 1 (built) | The engine in several files | no | recorder, same text, time, suite |
| A1 (built) | The member's and the convention's promotions read once | no | recorder: same answers, queries the same or fewer |
| A2 (built) | A line leaves an "N+M" for the member's or the convention's price | yes, less to pay: 320 of 8,436 drawn carts, none more | the calculator, the known cases, the recorder, queries and time limits |
| B1 (built) | Data, the save's rules, the copy to the stores and its hold by version | no | save tests, the hold, recorder |
| B2 (built) | The engine: cascade, lowest amount, line price, explanation, example | only with such a promotion | the four amounts by the real path, the calculator on 8,790 drawn carts, the recorder (the same bytes), time under 150 ms |
| B3 | Front: the sixth card, the steps, the example; the till's line and popup | - | the front's check tools, Zein's screen test |
| B4 (built, but the guide and the release note) | The sale save's check, the table refused | - | tests |

A before B: B then gets "against the member's price" for nothing. B1 and B2 may be merged without B3: nobody can create one
without the card.

**To make it simpler**, what I would remove first:

1. The hint "one more piece" at the till (a new answer field and its screen): not in this plan.
2. The detail per piece under the cart line (`promotionSteps`): the name and the amount are enough to sell; the popup explains.
3. The check at the sale save (B4): "N+M" has none today.
4. The fair refund of a return: left for later, with "N+M".
5. In the engine after B: the seven one-line methods kept for the callers of before (34 calls to rename, no rule).

## What was measured

RAN on 2026-12-25, this machine, JDK 21, the JVM warm, the engine's log at INFO.

| What | Before the split | After the split |
|---|---|---|
| The recorder's file (2 data sets, 2,000 worlds) | 187,891,704 bytes | the same bytes |
| 250 large carts, twice each, nine rounds | 210 to 294 ms (two runs) | 185 to 214 ms (two runs) |
| `PromotionCartSpeedTest`, the fastest of 10: a usual cart of 30 lines with a member and a card | 30 to 33 ms | 21 to 23 ms |
| the same test: the worst carts of 40 and 60 lines (limit 1 s) | 7 to 77 ms | 6 to 43 ms |

The differences are the machine's (other programs were running): the split is not faster, it is not slower.

**The draft of topic 2 for A** (RAN: commit `bd0a2b6d` and its parent `1a1dd01d` in a work tree, the same tests on both, the
engine's file alone exchanged):

| What | Before the draft | With the draft |
|---|---|---|
| Queries: 8 lines of 8 families, 3 pieces each, a "2+1" on a group of the 8, a member's 15 % on all the items, a member on the ticket | 19 (8 items, 8 groups, 1 by scope, 1 "buy A, get B", 1 count) | 28 (the same, 8 families and 1 more by scope) |
| The same cart without a member | 18 | 18 |
| `PromotionCartSpeedTest` of the draft, "member, 12 N+M" (60 lines), ten times sorted, two runs | 2 to 4 ms | 25 to 48 ms |
| the same test, "12 N+M, 12 %, 12 amounts tied" with the member | 66 to 135 ms | 90 to 149 ms |
| the same test, one group that shares everything with the member, 60 / 20 / 8 / 5 lines | 34 / 31 / 37 / 15 ms | 34 / 31 / 37 / 15 ms |

So the draft's cost is where the member's price meets an "N+M" on many lines: the queries of the wider levels, and the two
other runs asked again by each way the search tries. Both are what A1 and A2 remove; neither is measured yet.
