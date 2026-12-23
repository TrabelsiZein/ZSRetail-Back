package com.digithink.zsretail.headoffice.itemdiscount;

import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountFile.key;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.model.ItemDiscount;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountFile.Line;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountLineDTO.Status;

/**
 * 3.12.0 (ZEN): what the lines of a file (or one line by hand) do to the discounts per item, computed whole before anything is
 * written: no Spring, no database (docs/modules/pricing.md, "The import of the discounts per item"). The preview shows it,
 * the confirmation writes the same one.
 * <ul>
 * <li>A line gives its code a percentage from the start date D ({@link Op}, set), or stops it (0): the row in force ends the
 * day before D, and it is the only one: a line on an ERP item number stops the own rows of its variants, REPLACE the codes not
 * in the file.</li>
 * <li>A percentage planned after D: ADD keeps the one of a code set (the new row ends the day before it); a code stopped, or
 * set by REPLACE, loses it.</li>
 * <li>A line refused never removes a discount: its code is protected from REPLACE, and from its ERP item number's line when it
 * has a row of its own. When its percentage comes from its number: the number's line decides for it, or, the number stopped by
 * REPLACE, it gets a row of its own with the present percentage and end.</li>
 * </ul>
 */
final class ItemDiscountPlan {

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
	private static final BigDecimal HIGH = BigDecimal.valueOf(70);
	/** How far a percentage and a new price of the same line may be. */
	private static final BigDecimal AGREE = new BigDecimal("0.01");
	/** The numbers no item has: the ones REPLACE asks to accept. */
	private static final Set<String> UNKNOWN = Set.of("EMPTY", "CHANGED_BY_EXCEL", "NOT_FOUND");

	// ─── What it reads ───────────────────────────────────────────────

	static final class Options {
		final LocalDate start;
		/** Null: permanent. */
		final LocalDate end;
		final boolean replace;

		Options(LocalDate start, LocalDate end, boolean replace) {
			this.start = start;
			this.end = end;
			this.replace = replace;
		}
	}

	/** An item as the plan needs it. */
	static final class Article {
		long id;
		String code;
		String number;
		String name;
		String variant;
		/** With VAT, to the millime; null: no price. */
		BigDecimal price;
		/** Active, not a pack: what a file's line may name, and what a new price is compared with. */
		boolean targetable;
		/** Sold at a clearance price at a point de stock. */
		boolean inClearance;

		static BigDecimal price(Double unitPrice, Integer vat) {
			BigDecimal price = unitPrice == null ? BigDecimal.ZERO : PricingService.priceWithVat(vat, unitPrice);
			return price.signum() > 0 ? price : null;
		}

		/** What one piece costs with this percentage (null: none). */
		BigDecimal less(BigDecimal percentage) {
			return price == null || percentage == null ? price
					: price.multiply(HUNDRED.subtract(percentage)).divide(HUNDRED, 3, RoundingMode.HALF_UP);
		}
	}

	/** The items the lines, and the discounts read, are about: by ERP item number (every variant), by code, by barcode. */
	static final class Catalogue {
		final Map<String, List<Article>> byNumber = new HashMap<>();
		final Map<String, Article> byCode = new HashMap<>();
		final Map<String, Article> byBarcode = new HashMap<>();

		/**
		 * The target of a number written: an ERP item number, an item code, a barcode, in this order, as the items of a
		 * promotion (PromotionItemsImport); an item whose code is its own ERP item number is the number. Null: not found.
		 */
		Target target(String written) {
			String key = key(written);
			List<Article> variants = byNumber.get(key);
			if (variants != null && variants.stream().anyMatch(a -> a.targetable)) {
				return new Target(variants);
			}
			Article article = byCode.getOrDefault(key, byBarcode.get(key));
			if (article != null) {
				boolean isItsNumber = key(article.code).equals(key(article.number)) && byNumber.containsKey(key(article.number));
				return isItsNumber ? new Target(byNumber.get(key(article.number))) : new Target(article);
			}
			return variants == null ? null : new Target(variants);
		}
	}

	static final class Target {
		final String code;
		final boolean number;
		/** Every variant, active or not. */
		final List<Article> articles;

		Target(List<Article> variants) {
			this.code = variants.get(0).number;
			this.number = true;
			this.articles = variants;
		}

		Target(Article article) {
			this.code = article.code;
			this.number = false;
			this.articles = Collections.singletonList(article);
		}

		String key() {
			return ItemDiscountFile.key(code);
		}

		/** The items a file may name; none (an inactive item, whose discount may still be removed): all of them. */
		List<Article> usual() {
			List<Article> targetable = articles.stream().filter(a -> a.targetable).collect(Collectors.toList());
			return targetable.isEmpty() ? articles : targetable;
		}
	}

	/** A row of item_discount. */
	static final class Row {
		final long id;
		final String code;
		final BigDecimal percentage;
		final LocalDate start;
		final LocalDate end;
		// Who set it, for the item card
		String fileName;
		String by;
		LocalDateTime at;

		Row(long id, String code, BigDecimal percentage, LocalDate start, LocalDate end) {
			this.id = id;
			this.code = code;
			this.percentage = percentage;
			this.start = start;
			this.end = end;
		}
	}

	/** The rows of one code that count from D on: the one in force that day, and the ones planned after it. */
	static final class Live {
		final String code;
		Row current;
		/** By start date. */
		final List<Row> planned = new ArrayList<>();

		Live(String code) {
			this.code = code;
		}

		/** The end cut by the next row planned: the later start always wins. */
		LocalDate until(LocalDate end) {
			LocalDate last = planned.isEmpty() ? null : planned.get(0).start.minusDays(1);
			return last == null || end != null && end.isBefore(last) ? end : last;
		}
	}

	/** By code. The rows: at most one per code starting on D or before (in force on D), in any order. */
	static Map<String, Live> live(List<Row> rows, LocalDate day) {
		Map<String, Live> live = new HashMap<>();
		for (Row row : rows) {
			Live of = live.computeIfAbsent(key(row.code), k -> new Live(row.code));
			if (row.start.isAfter(day)) {
				of.planned.add(row);
			} else {
				of.current = row;
			}
		}
		live.values().forEach(l -> l.planned.sort((a, b) -> a.start.compareTo(b.start)));
		return live;
	}

	// ─── What it gives ───────────────────────────────────────────────

	/** What a code becomes from D on. */
	private static final class Op {
		final String code;
		/** Null: stopped. */
		final BigDecimal percentage;
		final LocalDate end;
		final boolean keepPlanned;

		Op(String code, BigDecimal percentage, LocalDate end, boolean keepPlanned) {
			this.code = code;
			this.percentage = percentage;
			this.end = end;
			this.keepPlanned = keepPlanned;
		}
	}

	/** A code whose rows really change. */
	static final class Change {
		final String code;
		/** The row in force on D (its end as it counts); null: none. */
		final Row before;
		final LocalDate beforeEnd;
		/** Null: none any more. */
		final BigDecimal percentage;
		final LocalDate end;
		final List<Row> plannedDeleted;
		/** The code of the line that decided it: the ERP item number for a variant its line stopped or set. */
		final String lineCode;

		Change(Live live, Op op, LocalDate end, String lineCode) {
			this.lineCode = lineCode;
			this.code = live == null ? op.code : live.code;
			this.before = live == null ? null : live.current;
			this.beforeEnd = before == null ? null : live.until(before.end);
			this.percentage = op.percentage;
			this.end = end;
			this.plannedDeleted = live == null || op.keepPlanned ? Collections.emptyList() : live.planned;
		}
	}

	/** The percentage of a code on D. */
	private static final class State {
		final BigDecimal percentage;
		final LocalDate end;

		State(BigDecimal percentage, LocalDate end) {
			this.percentage = percentage;
			this.end = end;
		}
	}

	private final Options options;
	private final Map<String, Live> live;
	private final Map<String, Op> ops = new LinkedHashMap<>();
	/** The code of the line that decided each op. */
	private final Map<String, String> lineOf = new HashMap<>();
	/** The changes by code, in the order decided. */
	private final Map<String, Change> changes = new LinkedHashMap<>();
	private final List<ItemDiscountLineDTO> lines = new ArrayList<>();
	private final Map<Status, Integer> counts = new EnumMap<>(Status.class);
	private int fileLines;
	private int notInFile;
	private int unknown;

	/** A line of the file on its way. */
	private static final class Entry {
		final Line line;
		final Target target;
		final ItemDiscountLineDTO view = new ItemDiscountLineDTO();
		/** The items it decides for. */
		List<Article> covered = Collections.emptyList();
		/** The codes it changes. */
		final List<String> codes = new ArrayList<>();
		boolean stops;

		Entry(Line line, Target target) {
			this.line = line;
			this.target = target;
			view.setRow(line.row);
			view.setReference(line.number);
		}

		boolean refused() {
			return view.getStatus() == Status.REFUSED;
		}

		boolean decides() {
			return view.getStatus() == null;
		}

		void refuse(String reason, Object... keysAndValues) {
			view.setStatus(Status.REFUSED);
			view.setReason(reason);
			for (int i = 0; i + 1 < keysAndValues.length; i += 2) {
				view.getParams().put(String.valueOf(keysAndValues[i]), keysAndValues[i + 1]);
			}
		}
	}

	ItemDiscountPlan(List<Line> file, Catalogue catalogue, Map<String, Live> live, Options options) {
		this.options = options;
		this.live = live;
		List<Entry> entries = file.stream().map(line -> entry(line, catalogue)).collect(Collectors.toList());
		duplicates(entries);
		List<Entry> known = entries.stream().filter(e -> e.target != null).collect(Collectors.toList());

		known.stream().filter(e -> e.decides() && !e.target.number).forEach(this::item);
		Set<String> decided = keys(known, e -> e.decides() && !e.target.number);
		// A line refused on an item with a row of its own: no other line touches it
		Set<String> kept = keys(known, e -> e.refused() && !e.target.number && live.containsKey(e.target.key()));
		kept.removeAll(decided);
		Set<String> own = new HashSet<>(decided);
		own.addAll(kept);
		known.stream().filter(e -> e.decides() && e.target.number).forEach(e -> number(e, own));

		List<Entry> refused = known.stream().filter(e -> e.refused() && !decided.contains(e.target.key()))
				.collect(Collectors.toList());
		List<Entry> stopped = options.replace ? replace(refused, catalogue) : Collections.emptyList();
		Set<String> stoppedByReplace = stopped.stream().flatMap(e -> e.codes.stream()).collect(Collectors.toSet());
		refused.stream().filter(e -> !e.target.number).forEach(e -> refusedItem(e, stoppedByReplace));

		known.forEach(e -> e.codes.forEach(key -> lineOf.put(key, e.target.code)));
		stopped.forEach(e -> e.codes.forEach(key -> lineOf.put(key, e.view.getCode())));
		ops.forEach((key, op) -> {
			Change change = change(live.get(key), op, lineOf.get(key));
			if (change != null) {
				changes.put(key, change);
			}
		});
		entries.forEach(this::finish);
		stopped.forEach(this::finish);
		fileLines = entries.size();
		notInFile = stopped.size();
	}

	private static Set<String> keys(List<Entry> entries, Predicate<Entry> which) {
		return entries.stream().filter(which).map(e -> e.target.key()).collect(Collectors.toCollection(HashSet::new));
	}

	private static Entry entry(Line line, Catalogue catalogue) {
		Target target = line.number.isEmpty() || line.changedByExcel ? null : catalogue.target(line.number);
		Entry entry = new Entry(line, target);
		if (target == null) {
			entry.refuse(line.number.isEmpty() ? "EMPTY" : line.changedByExcel ? "CHANGED_BY_EXCEL" : "NOT_FOUND");
		} else if (line.reason != null) {
			entry.refuse(line.reason);
		} else if (target.articles.stream().noneMatch(a -> a.targetable) && (line.newPrice != null
				|| line.percentage.signum() != 0)) { // 0 passes: its discount can always be removed
			entry.refuse("NOT_AVAILABLE");
		}
		return entry;
	}

	/** The same item twice: the same value counts once, different ones (an unusable one included) are all refused. */
	private static void duplicates(List<Entry> entries) {
		Map<String, List<Entry>> byTarget = new LinkedHashMap<>();
		entries.stream().filter(e -> e.target != null)
				.forEach(e -> byTarget.computeIfAbsent(e.target.key(), k -> new ArrayList<>()).add(e));
		for (List<Entry> same : byTarget.values()) {
			Entry first = same.get(0);
			boolean equal = same.stream().allMatch(e -> Objects.equals(e.line.percentage, first.line.percentage)
					&& Objects.equals(e.line.newPrice, first.line.newPrice) && Objects.equals(e.line.reason, first.line.reason));
			for (Entry entry : same.size() < 2 ? Collections.<Entry>emptyList() : same) {
				if (!equal && entry.decides()) {
					entry.refuse("DUPLICATE_DIFFERENT", "rows",
							same.stream().filter(e -> e != entry).map(e -> e.line.row).limit(10).collect(Collectors.toList()));
				} else if (equal && entry != first && entry.decides()) {
					entry.view.setStatus(Status.REPEATED);
					entry.view.getParams().put("firstRow", first.line.row);
				}
			}
		}
	}

	// ─── The lines ───────────────────────────────────────────────────

	private void item(Entry entry) {
		Article article = entry.target.articles.get(0);
		entry.covered = entry.target.articles;
		BigDecimal percentage = percentage(entry, article);
		if (percentage != null) {
			set(entry, article.code, percentage);
		}
	}

	/** Own: the variants with a line, or a row, of their own that this line leaves alone. */
	private void number(Entry entry, Set<String> own) {
		Target target = entry.target;
		List<Article> left = target.usual().stream().filter(a -> !own.contains(key(a.code))).collect(Collectors.toList());
		entry.covered = left.isEmpty() ? target.usual() : left;
		Map<Article, BigDecimal> percentages = new LinkedHashMap<>();
		for (Article article : entry.covered) {
			BigDecimal percentage = percentage(entry, article);
			if (percentage == null) {
				return;
			}
			percentages.put(article, percentage);
		}
		boolean samePrice = entry.line.newPrice == null
				|| entry.covered.stream().map(a -> a.price).distinct().count() == 1;
		Set<String> set = new HashSet<>();
		set.add(target.key());
		if (samePrice) {
			set(entry, target.code, percentages.values().iterator().next());
		} else {
			boolean numberIsAVariant = false;
			for (Map.Entry<Article, BigDecimal> each : percentages.entrySet()) {
				if (!own.contains(key(each.getKey().code))) {
					set(entry, each.getKey().code, each.getValue());
					set.add(key(each.getKey().code));
					numberIsAVariant |= key(each.getKey().code).equals(target.key());
				}
			}
			entry.stops = false;
			if (!numberIsAVariant) {
				stop(entry, target.code);
			}
			entry.view.setByVariant(new ArrayList<>());
			percentages.forEach((article, percentage) -> entry.view.getByVariant().add(new ItemDiscountLineDTO.VariantLine(
					article.code, article.variant, article.price, plain(percentage), article.less(percentage))));
		}
		for (Article variant : target.articles) {
			String key = key(variant.code);
			if (!set.contains(key) && !own.contains(key) && live.containsKey(key)) {
				stop(entry, variant.code);
			}
		}
	}

	/** The percentage the line gives this item (0: remove); null: the line is refused now. */
	private static BigDecimal percentage(Entry entry, Article article) {
		BigDecimal percentage = entry.line.percentage;
		BigDecimal newPrice = entry.line.newPrice;
		if (newPrice == null) {
			return percentage;
		}
		if (article.price == null) {
			entry.refuse("NO_PRICE", "code", article.code);
			return null;
		}
		if (percentage != null && percentage.signum() == 0 && newPrice.compareTo(article.price) == 0) {
			return percentage;
		}
		if (newPrice.compareTo(article.price) >= 0) {
			entry.refuse("PRICE_NOT_BELOW", "code", article.code, "currentPrice", article.price);
			return null;
		}
		BigDecimal exact = article.price.subtract(newPrice).multiply(HUNDRED).divide(article.price, ItemDiscount.DECIMALS,
				RoundingMode.HALF_UP);
		if (percentage != null && percentage.subtract(exact).abs().compareTo(AGREE) > 0) {
			entry.refuse("VALUES_DISAGREE", "code", article.code, "currentPrice", article.price, "percentage", plain(exact));
			return null;
		}
		if (exact.signum() == 0 || exact.compareTo(HUNDRED) >= 0 || article.less(exact).compareTo(newPrice) != 0) {
			entry.refuse("PRICE_NOT_REACHED", "code", article.code, "currentPrice", article.price);
			return null;
		}
		return exact;
	}

	private void set(Entry entry, String code, BigDecimal percentage) {
		entry.stops = percentage.signum() == 0;
		if (entry.stops) {
			stop(entry, code);
		} else {
			ops.put(key(code), new Op(code, percentage, options.end, !options.replace));
			entry.codes.add(key(code));
		}
	}

	private void stop(Entry entry, String code) {
		ops.put(key(code), new Op(code, null, null, false));
		entry.codes.add(key(code));
	}

	/** REPLACE: every other code stops, except the ones of a refused line (a number's: its variants too). */
	private List<Entry> replace(List<Entry> refused, Catalogue catalogue) {
		Set<String> kept = new HashSet<>();
		for (Entry entry : refused) {
			kept.add(entry.target.key());
			if (entry.target.number) {
				entry.target.articles.forEach(a -> kept.add(key(a.code)));
			}
		}
		List<Entry> stopped = new ArrayList<>();
		live.entrySet().stream().filter(l -> !ops.containsKey(l.getKey()) && !kept.contains(l.getKey()))
				.sorted(Map.Entry.comparingByKey()).forEach(l -> {
					Target target = catalogue.target(l.getValue().code);
					Entry entry = new Entry(new Line(null, "", false, ItemDiscountFile.Value.NONE, ItemDiscountFile.Value.NONE),
							target);
					entry.view.setReference(null);
					entry.view.setCode(l.getValue().code);
					entry.stops = true;
					entry.covered = target == null ? Collections.emptyList() : target.usual();
					stop(entry, l.getValue().code);
					stopped.add(entry);
				});
		return stopped;
	}

	/** A refused line on an item without a row of its own in force, when its ERP item number changes. */
	private void refusedItem(Entry entry, Set<String> stoppedByReplace) {
		Article article = entry.target.articles.get(0);
		String key = key(article.code);
		String number = key(article.number);
		if (number == null || !ops.containsKey(number) || before(key) != null) {
			return;
		}
		if (!stoppedByReplace.contains(number)) { // the number's line decides, as if this one were not in the file
			State after = after(article);
			entry.view.warn("TAKES_NUMBER_PERCENTAGE", "percentage", after == null ? BigDecimal.ZERO : plain(after.percentage));
		} else if (before(number) != null) {
			State present = before(number);
			ops.put(key, new Op(article.code, present.percentage, present.end, true));
			lineOf.put(key, article.number);
			entry.view.warn("KEEPS_PRESENT_PERCENTAGE", "percentage", plain(present.percentage));
		}
	}

	// ─── The changes ─────────────────────────────────────────────────

	/** Null: the code already is so, nothing is written. */
	private static Change change(Live live, Op op, String lineCode) {
		Row current = live == null ? null : live.current;
		LocalDate end = live != null && op.keepPlanned ? live.until(op.end) : op.end;
		boolean plannedGo = live != null && !op.keepPlanned && !live.planned.isEmpty();
		boolean same = op.percentage == null ? current == null
				: current != null && current.percentage.compareTo(op.percentage) == 0
						&& Objects.equals(live.until(current.end), end);
		return same && !plannedGo ? null : new Change(live, op, end, lineCode);
	}

	private State before(Article article) {
		State own = before(key(article.code));
		return own != null || article.number == null ? own : before(key(article.number));
	}

	private State before(String key) {
		Live of = live.get(key);
		return of == null || of.current == null ? null : new State(of.current.percentage, of.until(of.current.end));
	}

	private State after(Article article) {
		State own = after(key(article.code));
		return own != null || article.number == null ? own : after(key(article.number));
	}

	private State after(String key) {
		Op op = ops.get(key);
		if (op == null) {
			return before(key);
		}
		Live of = live.get(key);
		return op.percentage == null ? null : new State(op.percentage, of != null && op.keepPlanned ? of.until(op.end) : op.end);
	}

	// ─── The view ────────────────────────────────────────────────────

	private void finish(Entry entry) {
		ItemDiscountLineDTO view = entry.view;
		boolean decides = entry.decides();
		if (entry.target != null) {
			Target target = entry.target;
			List<Article> covered = !entry.covered.isEmpty() ? entry.covered : target.usual();
			view.setCode(target.code);
			view.setItemNumber(target.number);
			view.setName(target.articles.get(0).name);
			view.setVariant(target.number ? null : target.articles.get(0).variant);
			view.setVariants(covered.size());
			range(covered, a -> a.price, view::setCurrentPriceMin, view::setCurrentPriceMax);
			percentages(covered, this::before, view::setOldPercentageMin, view::setOldPercentageMax);
			if (decides) {
				percentages(covered, this::after, view::setNewPercentageMin, view::setNewPercentageMax);
				range(covered, a -> {
					State after = after(a);
					return a.less(after == null ? null : after.percentage);
				}, view::setFinalPriceMin, view::setFinalPriceMax);
				warnings(entry, covered);
			}
		}
		if (decides) {
			boolean changed = entry.codes.stream().anyMatch(changes::containsKey);
			view.setStatus(!changed ? Status.UNCHANGED : entry.stops ? Status.REMOVED
					: view.getOldPercentageMax() == null ? Status.NEW : Status.CHANGED);
		}
		if (entry.line.row != null || view.getReference() != null) {
			counts.merge(view.getStatus(), 1, Integer::sum);
			unknown += UNKNOWN.contains(String.valueOf(view.getReason())) ? 1 : 0;
		}
		lines.add(view);
	}

	private void warnings(Entry entry, List<Article> covered) {
		ItemDiscountLineDTO view = entry.view;
		State permanent = null;
		boolean clearance = false;
		for (Article article : covered) {
			State before = before(article);
			State after = after(article);
			if (before != null && before.end == null && after != null && after.end != null) {
				permanent = before;
			}
			clearance |= article.inClearance && after != null;
		}
		if (!entry.stops && view.getNewPercentageMax() != null && view.getNewPercentageMax().compareTo(HIGH) >= 0) {
			view.warn("HIGH_PERCENTAGE", "percentage", view.getNewPercentageMax());
		}
		if (entry.stops && !entry.target.number && view.getNewPercentageMax() != null) {
			view.warn("STILL_DISCOUNTED_BY_NUMBER", "percentage", view.getNewPercentageMax(), "number",
					entry.target.articles.get(0).number);
		}
		if (permanent != null && !entry.stops) {
			view.warn("PERMANENT_LOST", "percentage", plain(permanent.percentage));
		}
		entry.codes.stream().map(live::get).filter(l -> l != null && !l.planned.isEmpty()).findFirst().ifPresent(l -> {
			Row planned = l.planned.get(0);
			view.warn("PLANNED_AFTER", "percentage", plain(planned.percentage), "startDate", planned.start.toString(), "deleted",
					!ops.get(key(l.code)).keepPlanned);
		});
		if (clearance) {
			view.warn("IN_CLEARANCE");
		}
	}

	/** The smallest and largest percentage; an item without one counts as 0 beside others with one; none at all: null. */
	private static void percentages(List<Article> articles, Function<Article, State> state,
			Consumer<BigDecimal> min, Consumer<BigDecimal> max) {
		List<State> states = articles.stream().map(state).collect(Collectors.toList());
		if (states.stream().anyMatch(Objects::nonNull)) {
			min.accept(plain(states.stream().map(s -> s == null ? BigDecimal.ZERO : s.percentage).min(BigDecimal::compareTo).get()));
			max.accept(plain(states.stream().map(s -> s == null ? BigDecimal.ZERO : s.percentage).max(BigDecimal::compareTo).get()));
		}
	}

	private static void range(List<Article> articles, Function<Article, BigDecimal> value,
			Consumer<BigDecimal> min, Consumer<BigDecimal> max) {
		articles.stream().map(value).filter(Objects::nonNull).min(BigDecimal::compareTo).ifPresent(min);
		articles.stream().map(value).filter(Objects::nonNull).max(BigDecimal::compareTo).ifPresent(max);
	}

	/** 20, not 20.00000000 nor 2E+1. */
	static BigDecimal plain(BigDecimal value) {
		BigDecimal stripped = value == null ? null : value.stripTrailingZeros();
		return stripped == null || stripped.scale() >= 0 ? stripped : stripped.setScale(0);
	}

	// ─── The result ──────────────────────────────────────────────────

	/** The lines of the file in its order, then the codes REPLACE stops. */
	List<ItemDiscountLineDTO> lines() {
		return lines;
	}

	/** The codes really changed. */
	List<Change> changes() {
		return new ArrayList<>(changes.values());
	}

	/** The lines of the file with this status. */
	int count(Status status) {
		return counts.getOrDefault(status, 0);
	}

	int fileLines() {
		return fileLines;
	}

	/** The codes not in the file that REPLACE stops. */
	int notInFile() {
		return notInFile;
	}

	/** The refused lines whose number no item has. */
	int unknown() {
		return unknown;
	}

	int warned() {
		return (int) lines.stream().filter(l -> !l.getWarnings().isEmpty()).count();
	}

	int plannedDeleted() {
		return changes.values().stream().mapToInt(c -> c.plannedDeleted.size()).sum();
	}

	/** One value for all the preview shows and the confirmation writes: another one, a price or a discount has changed. */
	String fingerprint() {
		StringBuilder text = new StringBuilder().append(options.start).append(' ').append(options.end).append(' ')
				.append(options.replace);
		for (ItemDiscountLineDTO l : lines) {
			text.append('\n').append(l.getRow()).append('|').append(l.getCode()).append('|').append(l.getStatus()).append('|')
					.append(l.getReason()).append(l.getParams()).append(l.getVariants()).append('|').append(l.getCurrentPriceMin())
					.append('|').append(l.getCurrentPriceMax()).append('|').append(l.getOldPercentageMin()).append('|')
					.append(l.getOldPercentageMax()).append('|').append(l.getNewPercentageMin()).append('|')
					.append(l.getNewPercentageMax()).append('|').append(l.getFinalPriceMin()).append('|')
					.append(l.getFinalPriceMax());
			l.getWarnings().forEach(w -> text.append('|').append(w.getCode()).append(w.getParams()));
		}
		for (Change c : changes.values()) {
			text.append('\n').append(c.code).append('=').append(c.before == null ? null : c.before.id).append('|')
					.append(plain(c.percentage)).append('|').append(c.end);
			c.plannedDeleted.forEach(r -> text.append('|').append(r.id));
		}
		try {
			StringBuilder hex = new StringBuilder();
			for (byte b : MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8))) {
				hex.append(String.format("%02x", b));
			}
			return hex.toString();
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
