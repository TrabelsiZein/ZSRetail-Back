# The variants grouped in the POS screen (3.13.0, store)

An article (one ERP item number, `item.nav_item_no`) has one row of `item` per size, colour and choice. The POS screen showed one tile per
row. With the setting on it shows **one tile per article**, and a window with its variants. Only the display changes: in the cart, on the
ticket, in the stock, the returns, the promotions and the held tickets a variant is still an item.

## The setting

`POS_GROUP_VARIANTS`, "Regrouper les variantes dans l'écran de caisse" (General setup, "Comportement POS", BOOLEAN, a store only, created
`false` at the start; the headoffice may send it, `store-settings.md`). `GET /config`: `posGroupVariants`, `false` when absent.

**Off, the POS screen sends the requests of before and gets the answers of before.** On, it adds `articles=true` to the requests for items;
the back end does not read the setting there, so a page still open with the old value stays coherent. A catalogue without ERP item number
(EMTOP, Happyness, ParaFendri) shows the same screen on or off.

## The back end

`articles=true` on `/item/by-sub-family/{id}`, `/item/pos/without-sub-family/{id}`, `/item/pos/by-section/{id}`,
`/item/pos/without-section/{id}`, `/item/pos/without-family` and `/item/pos/search`. The grouping is `core.service.PosArticles`, on the items the
POS would have listed (active, shown in the POS, with a price), in their order:

- an article with **two variants or more for sale**: a `PosArticleDTO` (`articleNo`, `name`, `variantCount`, the lowest price with VAT,
  `priceVaries`, the clearance when all have the same, the first picture). It has no item id: nothing can put it in a cart;
- an article with **one variant for sale**, or an item without number: the item itself, as before.

A level is answered whole (no pages), so an article is never cut. **The search** answers at most 30 articles, each with all its variants:
`PosItemSearchRepository.findArticles` finds the numbers first (index `ix_item_pos_article`, `db/3.13.0`), then their variants are read. The words are
looked for in the name and the ERP item number, not in the end of the item code (its variant part). A whole barcode or item code gives its
variant first, alone, without its article beside it.

`GET /item/pos/variants?article=` : the variants for sale of an article, whole items. Asked on the click only, never per tile.

The variants of an article are taken as sharing their place (the ERP gives the classification per number): were they not, each level would show
the article with the variants of that level, and the window all of them.

## The front

`libs/till-variants.js` (the rules), `components/pos/ItemVariantsPopup.vue` and `ItemVariantBox.vue`, `ItemSelection.vue`.

- **The tile of an article**: its name, "6 variantes", its price ("à partir de" when the prices with VAT differ), its number when it has no
  picture, the pieces of all its variants in the cart. No stock (it is on each box) and no promotions button (it is on the cart line). An article with one variant:
  its name, the variant under it, and everything of an item's tile.
- **The click**: one variant for sale, in the cart at once; else the window. Sizes in columns (`compareSizes`, as the store orders), colours in
  rows, nothing where a variant does not exist. **The choice is never shown** (first or second, as in the variant's description): a variant is
  in the row of its colour; two variants of the same size and colour each have their row, the second with its item code, none is hidden. One
  dimension only, or variants without both a size and a colour: a list of boxes.
- **The titles**: "35", "36", "S" and the word "Taille" once, in the corner of the table (above the boxes in a list): the ERP writes it in every
  size. The size titles, the colour names and the corner stay visible when the table scrolls.
- **The window** has three widths, by its number of sizes or boxes (`popupWidth`): 94 % of the screen from 9 sizes, as the ticket details.
- **A box** does one thing, add. It is at least 60 px high and shows the price only when the prices differ, the stock only with `POS_SHOW_STOCK`
  (the colours of the tile) and the pieces in the cart. A box without stock is clickable, as its tile. The item's promotions are read on its
  cart line.
- **A click on a box** is `pickItem`, the path of a tile (price, promotions, seller, bulk quantity, pack), and closes the window. Escape or a
  click outside adds nothing. The focus goes back to the scan field.
- **Double clicks**: for 300 ms after the boxes appear, and after the window closes, a click is not a choice.
- **Scan, RFID, a whole code typed**: the variant goes to the cart, never a window. Scanned while the window is open: the window closes and the
  barcode is scanned.
- The setting changed while the POS screen is open: the tiles are read again from the top, once the page reads `/config` again.

## Speed

Measured on a copy of a ZEN store (172,641 items, 23,748 articles) on the development PC, 2026-12-26: query, grouping and JSON, median of 7,
without the network.

| | Off | On |
|---|---|---|
| Sub-family of 7,116 items (959 articles) | 125 ms, 13.9 MB | 114 ms, 1.4 MB |
| Section of 896 items (94 articles) | 59 ms | 68 ms |
| Search `polo` | 298 ms | 211 ms |
| Search `chemise` | 96 ms | 74 ms |
| Search that finds nothing | 591 ms | 274 ms |
| Search of a whole number, `42ZTAPOH04` | 328 ms | 299 ms |
| Search of the start of a number, `34ZJIB` | **19 ms** | **282 ms** |
| The window, 96 variants | | 24 ms |

The last search is slower on. Off, it stops at the 31st variant, all of the first articles found, and does not see the others. On, it must find
30 articles: there are only four, so it reads every name and number to be sure. It is the longest a search takes, whatever is typed, and half of
the longest one of before. Faster ways were tried: some were slower (another grouping), one could miss an article without saying so (the numbers that
start with the text only).

### Memory of the search

SQL Server reserves the memory of a query before it starts; short of memory, it makes the query wait. `findArticles` asks for the articles and
for the items without an ERP item number **in two statements**, and must stay so. In one statement, SQL Server 2019 did the sort of the
second part (one row) in batch mode, because the first part reads the whole index, and reserved 66 MB for it. Batch mode on such tables is in
the Enterprise and Developer editions only, from 2019: an Express or a Standard was not concerned.

| zs_zen_gremda, 2026-12-26 | Before (one statement) | After |
|---|---|---|
| Memory reserved / used | 66,744 KB / 984 KB | articles 0; other items 1,024 KB (the least SQL Server gives) / 16 KB |
| `polo`, `chemise` (query alone) | 97 ms, 37 ms | 99 ms, 40 ms |
| Nothing found, `34ZJIB` | 359 ms, 365 ms | 379 ms, 351 ms |
| Average of 39 searches | 189 ms | 193 ms |

When both parts find something (a catalogue with and without numbers), a third statement reads the rows found, 62 at most, in the order of the
database (1,024 KB / 24 KB). No query wrote to tempdb (`max_spills` 0). No hint: `MAX_GRANT_PERCENT` is a syntax error on older versions.
To measure: `max_grant_kb`, `max_used_grant_kb` and `max_spills` of `sys.dm_exec_query_stats`.

Tests: `PosArticlesTest`, `PosItemSearchRepositoryTest`, `PosSearchResponseTest`, `ItemPosIndexesTest`; front `tools/pos-variants-check.mjs`.
