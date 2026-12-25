package com.digithink.zsretail.headoffice.itemdiscount;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.service.ItemDiscountRows.Live;
import com.digithink.zsretail.core.service.ItemDiscountRows;
import com.digithink.zsretail.core.service.ItemDiscounts;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountFile.Line;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountFile.Value;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountJdbc.Scope;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountLineDTO.Status;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountPlan.Article;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountPlan.Catalogue;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountPlan.Options;
import com.digithink.zsretail.headoffice.itemdiscount.model.HoItemDiscountChange;
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.service.StoreTargets;

import static com.digithink.zsretail.core.service.ItemDiscountRows.key;

/**
 * 3.12.0 (ZEN): the one place that changes the discounts per item at the head office: an import from Excel (preview, then its
 * confirmation), one item set or removed (docs/modules/pricing.md, "The import of the discounts per item"). What a line does is
 * computed by {@link ItemDiscountPlan}; the rows, the history and the changes for the stores (copies down ITEM_DISCOUNTS) are
 * written here, in one transaction. One change at a time: the second is refused (409 ITEM_DISCOUNT_BUSY). A change can be
 * cancelled ({@link #cancel}).
 * <p>
 * Nothing is kept between a preview and its confirmation: the file is sent again with the preview's fingerprint, computed
 * again, and refused when it gives another result (409 ITEM_DISCOUNT_PREVIEW_CHANGED).
 */
@Service
public class ItemDiscountChanges {

	private final ItemDiscountJdbc jdbc;
	private final ItemDiscountRows rows;
	private final CopiesDownFeed stores;
	private final TransactionTemplate write;
	private final TransactionTemplate read;
	private final ReentrantLock lock = new ReentrantLock();

	public ItemDiscountChanges(JdbcTemplate jdbc, PlatformTransactionManager transactions, CopiesDownFeed stores) {
		this.jdbc = new ItemDiscountJdbc(jdbc);
		this.rows = new ItemDiscountRows(jdbc);
		this.stores = stores;
		this.write = new TransactionTemplate(transactions);
		this.read = new TransactionTemplate(transactions);
		this.read.setReadOnly(true);
	}

	/** Who changes the discounts. */
	public static final class User {
		final String login;
		final String name;

		public User(String login, String name) {
			this.login = login;
			this.name = name;
		}
	}

	/** What was written. */
	static final class Written {
		final ItemDiscountPlan plan;
		/** Its history; null: nothing changed, nothing written. */
		final Long changeId;

		Written(ItemDiscountPlan plan, Long changeId) {
			this.plan = plan;
			this.changeId = changeId;
		}
	}

	// ─── The import ──────────────────────────────────────────────────

	/** The dates and the mode of a file or of one item; ADD unless REPLACE. */
	static Options options(LocalDate start, LocalDate end, String mode) {
		LocalDate today = LocalDate.now();
		LocalDate day = start == null ? today : start;
		if (day.isBefore(today)) {
			throw ConventionException.refused("ITEM_DISCOUNT_START_PAST", "The start date is before today.", "startDate",
					day.toString(), "today", today.toString());
		}
		if (end != null && end.isBefore(day)) {
			throw ConventionException.refused("ITEM_DISCOUNT_END_BEFORE_START", "The end date is before the start date.",
					"startDate", day.toString(), "endDate", end.toString());
		}
		boolean replace = "REPLACE".equalsIgnoreCase(mode == null ? "" : mode.trim());
		if (!replace && mode != null && !mode.trim().isEmpty() && !"ADD".equalsIgnoreCase(mode.trim())) {
			throw ConventionException.refused("ITEM_DISCOUNT_MODE", "The mode is ADD or REPLACE.", "mode", mode);
		}
		return new Options(day, end, replace);
	}

	/** What the file would do; nothing is written. */
	ItemDiscountPlan preview(byte[] file, Options options) {
		List<Line> lines = ItemDiscountFile.read(file);
		return read.execute(status -> plan(lines, options));
	}

	/** Writes what the preview of this fingerprint showed, all of it or nothing. */
	Written confirm(byte[] file, String fileName, Options options, String fingerprint, boolean acceptUnknown, User user) {
		List<Line> lines = ItemDiscountFile.read(file);
		return alone(() -> {
			ItemDiscountPlan plan = plan(lines, options);
			if (!plan.fingerprint().equals(fingerprint)) {
				throw new ConventionException(409, "ITEM_DISCOUNT_PREVIEW_CHANGED", "A price, an item or a discount has changed"
						+ " since the preview: look at a new one.");
			}
			if (plan.count(Status.REFUSED) == plan.fileLines()) {
				throw ConventionException.refused("ITEM_DISCOUNT_NOTHING_VALID", "Every line of the file is refused.");
			}
			if (options.replace && plan.unknown() > 0 && !acceptUnknown) {
				throw new ConventionException(409, "ITEM_DISCOUNT_UNKNOWN_LINES", "Lines whose number no item has: " + plan.unknown()
						+ ". If they are typing errors, their items would lose their discount.", "lines", plan.unknown());
			}
			return write(plan, options, "IMPORT", fileName, user);
		});
	}

	// ─── One item ────────────────────────────────────────────────────

	/**
	 * One ERP item number (all its variants) or one item code: a percentage (0: remove) or a new price with VAT, from the
	 * start date; the rules and the code of an import of one line in ADD. dryRun: what it would do.
	 */
	Written set(String code, BigDecimal percentage, BigDecimal newPrice, Options options, boolean dryRun, User user) {
		Line line = new Line(null, code == null ? "" : code.trim(), false,
				percentage == null ? Value.NONE : Value.percentage(percentage), newPrice == null ? Value.NONE : Value.price(newPrice));
		boolean removes = percentage != null && percentage.signum() == 0;
		Supplier<Written> change = () -> {
			ItemDiscountPlan plan = plan(Collections.singletonList(line), options);
			ItemDiscountLineDTO result = plan.lines().get(0);
			if (result.getStatus() == Status.REFUSED) {
				Map<String, Object> params = result.getParams();
				List<Object> keysAndValues = new ArrayList<>();
				params.forEach((k, v) -> {
					keysAndValues.add(k);
					keysAndValues.add(v);
				});
				throw ConventionException.refused(result.getReason(), "The discount is refused: " + result.getReason() + ".",
						keysAndValues.toArray());
			}
			return dryRun ? new Written(plan, null) : write(plan, options, removes ? "REMOVE" : "SET", null, user);
		};
		return dryRun ? read.execute(status -> change.get()) : alone(change);
	}

	// ─── The one write ───────────────────────────────────────────────

	private <T> T alone(Supplier<T> change) {
		if (!lock.tryLock()) {
			throw new ConventionException(409, "ITEM_DISCOUNT_BUSY", "Another change of the discounts per item is being"
					+ " written: try again in a moment.");
		}
		try {
			return write.execute(status -> change.get());
		} finally {
			lock.unlock();
		}
	}

	private Written write(ItemDiscountPlan plan, Options options, String kind, String fileName, User user) {
		List<ItemDiscountPlan.Change> changes = plan.changes();
		if (changes.isEmpty()) {
			return new Written(plan, null);
		}
		LocalDateTime now = LocalDateTime.now();
		String file = fileName == null || fileName.length() <= 255 ? fileName : fileName.substring(0, 255);
		HoItemDiscountChange c = change(kind, user, now);
		c.setFileName(file);
		c.setStartDate(options.start);
		c.setEndDate(options.end);
		c.setMode(options.replace ? "REPLACE" : "ADD");
		c.setCodesChanged(changes.size());
		c.setLinesRead(plan.fileLines());
		c.setLinesNew(plan.count(Status.NEW));
		c.setLinesChanged(plan.count(Status.CHANGED));
		c.setLinesUnchanged(plan.count(Status.UNCHANGED));
		c.setLinesRemoved(plan.count(Status.REMOVED));
		c.setLinesRefused(plan.count(Status.REFUSED));
		c.setLinesRepeated(plan.count(Status.REPEATED));
		c.setStoppedNotInFile(plan.notInFile());
		long changeId = jdbc.history(c, changes);
		jdbc.write(changeId, changes, options.start, file, user.login, now);
		written(changes.stream().map(change -> change.code).collect(Collectors.toList()));
		return new Written(plan, changeId);
	}

	private static HoItemDiscountChange change(String kind, User user, LocalDateTime now) {
		HoItemDiscountChange c = new HoItemDiscountChange();
		c.setCreatedAt(now);
		c.setCreatedBy(user.login);
		c.setUserName(user.name);
		c.setKind(kind);
		return c;
	}

	private void written(List<String> codes) {
		ItemDiscounts.written();
		// Last: the domain's number stays locked until the commit, and a heartbeat reads it
		stores.recordChanges(DataDomain.ITEM_DISCOUNTS, codes, StoreTargets.all());
	}

	/** The last change told to the stores; null: there never was a discount. */
	Long lastChange() {
		return stores.lastVersion(DataDomain.ITEM_DISCOUNTS);
	}

	// ─── The cancellation ────────────────────────────────────────────

	/** The codes named by a refusal, and the lines shown by a cancellation. */
	static final int CODES_NAMED = 50;
	static final int LINES_SHOWN = 200;

	/**
	 * Cancels a change of the history, started or not: every code of it not cancelled yet gets back the rows it had just before,
	 * or none does (409 ITEM_DISCOUNT_CHANGED_SINCE: one of them has been changed again).
	 */
	Map<String, Object> cancel(long changeId, boolean dryRun, User user) {
		return cancelling(dryRun, () -> cancel(changeId, null, dryRun, user));
	}

	/**
	 * Cancels the discount planned for one code from this day, as if it had never been: of an ERP item number, with the variants its
	 * line stopped or set.
	 */
	Map<String, Object> cancelPlanned(String code, LocalDate start, boolean dryRun, User user) {
		String asked = code == null ? "" : code.trim();
		if (!start.isAfter(LocalDate.now())) {
			throw ConventionException.refused("ITEM_DISCOUNT_ALREADY_STARTED", "This discount has started: cancel its change from the"
					+ " history.", "code", asked, "startDate", start.toString());
		}
		return cancelling(dryRun, () -> {
			Object[] last = jdbc.lastChange(asked, start);
			if (last == null) {
				throw new ConventionException(404, "ITEM_DISCOUNT_NOT_PLANNED", "Nothing is planned for " + asked + " from " + start
						+ ".", "code", asked, "startDate", start.toString());
			}
			String lineCode = (String) last[1];
			if (lineCode != null && !key(lineCode).equals(key(asked))) {
				throw new ConventionException(409, "ITEM_DISCOUNT_FROM_NUMBER", "Planned by the line of the ERP item number " + lineCode
						+ ": cancel it for the number, the variants that follow it with it.", "code", asked, "number", lineCode, "startDate",
						start.toString());
			}
			return cancel((Long) last[0], lineCode, dryRun, user);
		});
	}

	private Map<String, Object> cancelling(boolean dryRun, Supplier<Map<String, Object>> cancellation) {
		return dryRun ? read.execute(status -> cancellation.get()) : alone(cancellation);
	}

	/** lineCode null: the whole change. */
	private Map<String, Object> cancel(long changeId, String lineCode, boolean dryRun, User user) {
		HoItemDiscountChange cancelled = jdbc.change(changeId);
		if (cancelled == null) {
			throw new ConventionException(404, "ITEM_DISCOUNT_CHANGE_NOT_FOUND", "No change number " + changeId + ".", "id", changeId);
		}
		if ("CANCEL".equals(cancelled.getKind()) || cancelled.getCodesCancelled() == null) {
			throw new ConventionException(409, "ITEM_DISCOUNT_NOT_CANCELLABLE", "A cancellation, or a change written before this version"
					+ " kept what it replaced: it cannot be cancelled.", "id", changeId);
		}
		Scope scope = new Scope(cancelled, lineCode);
		List<String> codes = jdbc.codes(scope);
		if (codes.isEmpty()) {
			throw new ConventionException(409, "ITEM_DISCOUNT_ALREADY_CANCELLED", "This change is cancelled already.", "id", changeId);
		}
		Set<String> changed = jdbc.changedSince(scope);
		if (!changed.isEmpty()) {
			throw new ConventionException(409, "ITEM_DISCOUNT_CHANGED_SINCE", "Changed again since: " + changed.size()
					+ " item codes. Nothing is cancelled.", "id", changeId, "count", changed.size(), "codes",
					changed.stream().limit(CODES_NAMED).collect(Collectors.toList()));
		}
		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("changeId", null);
		answer.put("cancelsId", changeId);
		answer.put("startDate", cancelled.getStartDate());
		answer.put("codesChanged", codes.size());
		int back = jdbc.codesBack(scope, cancelled.getStartDate());
		answer.put("codesBack", back);
		answer.put("codesNone", codes.size() - back);
		answer.put("plannedRestored", jdbc.plannedKept(scope));
		LocalDate today = LocalDate.now();
		LocalDate day = cancelled.getStartDate().isBefore(today) ? today : cancelled.getStartDate();
		// Of one number: its line may not be there (a new price: only its variants have one)
		answer.put("variantsKept", lineCode == null ? null
				: jdbc.variantsKept(scope, List.of(lineCode), day).getOrDefault(key(lineCode), 0));
		answer.put("lines", jdbc.cancelLines(scope, LINES_SHOWN, day));
		if (!dryRun) {
			HoItemDiscountChange c = change("CANCEL", user, LocalDateTime.now());
			c.setCancelsId(changeId);
			c.setFileName(cancelled.getFileName());
			c.setStartDate(cancelled.getStartDate());
			c.setMode(cancelled.getMode());
			c.setCodesChanged(codes.size());
			answer.put("changeId", jdbc.cancel(c, scope));
			written(codes);
		}
		return answer;
	}

	/** The items of the lines and the discounts there today, then what the lines do. */
	private ItemDiscountPlan plan(List<Line> lines, Options options) {
		Set<String> values = new LinkedHashSet<>();
		lines.stream().filter(l -> !l.number.isEmpty() && !l.changedByExcel).forEach(l -> values.add(l.number));
		boolean one = lines.size() == 1 && !options.replace;
		Map<String, Live> live = one ? null : ItemDiscountRows.live(rows.live(options.start, null), options.start);
		if (options.replace) {
			live.values().forEach(l -> values.add(l.code));
		}
		Catalogue catalogue = jdbc.catalogue(values);
		if (one) {
			live = ItemDiscountRows.live(rows.live(options.start, codes(catalogue)), options.start);
		}
		return new ItemDiscountPlan(lines, catalogue, live, options);
	}

	private static Collection<String> codes(Catalogue catalogue) {
		Set<String> codes = new LinkedHashSet<>();
		catalogue.byNumber.values().forEach(variants -> variants.forEach(a -> add(codes, a)));
		catalogue.byCode.values().forEach(a -> add(codes, a));
		catalogue.byBarcode.values().forEach(a -> add(codes, a));
		return codes;
	}

	private static void add(Set<String> codes, Article article) {
		codes.add(article.code);
		if (article.number != null) {
			codes.add(article.number);
		}
	}

	// ─── The history ─────────────────────────────────────────────────

	Map<String, Object> changes(int page, int size) {
		return jdbc.changes(page, size);
	}

	Map<String, Object> changeLines(long changeId, int page, int size) {
		return jdbc.changeLines(changeId, page, size);
	}

	/** Of an ERP item number with its variants, or of one item code (an item's own rows, and its number's). */
	Map<String, Object> changesOf(String code, int page, int size) {
		Catalogue catalogue = jdbc.catalogue(Collections.singletonList(code));
		Set<String> codes = new LinkedHashSet<>(codes(catalogue));
		codes.add(code); // an item no longer there
		return jdbc.changesOf(codes, page, size);
	}
}
