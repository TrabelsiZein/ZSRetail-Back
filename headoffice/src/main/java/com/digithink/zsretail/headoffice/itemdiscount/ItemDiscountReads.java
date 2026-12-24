package com.digithink.zsretail.headoffice.itemdiscount;

import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountFile.key;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountPlan.plain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.dto.ItemCatalogueLineDTO;
import com.digithink.zsretail.core.repository.ItemCatalogueQuery;
import com.digithink.zsretail.core.service.ItemDiscounts;
import com.digithink.zsretail.headoffice.dto.ItemCatalogueCardDTO;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountPlan.Live;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountPlan.Row;

import lombok.extern.log4j.Log4j2;

/**
 * 3.12.0 (ZEN): the discounts per item on the head office's Items page: each line of the list (in force today, planned), the
 * card (with who and when), the filter. An empty table, or itemdiscount.enabled off: nothing is read, nothing is added to the
 * list's statement.
 */
@Service
@Log4j2
public class ItemDiscountReads {

	private final ItemDiscountJdbc jdbc;
	private final ItemDiscounts discounts;
	private final ApplicationModeService mode;

	public ItemDiscountReads(JdbcTemplate jdbc, ItemDiscounts discounts, ApplicationModeService mode) {
		this.jdbc = new ItemDiscountJdbc(jdbc);
		this.discounts = discounts;
		this.mode = mode;
	}

	/** Shown here, and there is something to show. */
	private boolean shown() {
		return mode.isItemDiscountEnabled() && discounts.used();
	}

	/** Off while discounts are in force or planned: one WARN at the start. They go on applying and being sent to the stores. */
	@EventListener(ApplicationReadyEvent.class)
	public void warnWhenOff() {
		if (mode.isItemDiscountEnabled() || !discounts.used()) {
			return;
		}
		int codes = jdbc.codesNotEnded(LocalDate.now());
		if (codes > 0) {
			log.warn("Discounts per item: itemdiscount.enabled is off but {} item codes have one in force or planned: they go on"
					+ " applying and being sent to the stores, and nobody can see or change them here", codes);
		}
	}

	// ─── The list ────────────────────────────────────────────────────

	/** Each line of a page of the list gets its discount; activeOnly: the line counts its active items only. */
	public void lines(List<ItemCatalogueLineDTO> content, boolean activeOnly) {
		if (content.isEmpty() || !shown()) {
			return;
		}
		LocalDate today = LocalDate.now();
		Map<String, Live> byCode = ItemDiscountPlan.live(
				jdbc.live(today, content.stream().map(ItemCatalogueLineDTO::getCode).collect(Collectors.toList())), today);
		Map<String, String> numberOf = new HashMap<>();
		List<Row> rows = jdbc.liveOfVariants(today, content.stream().map(ItemCatalogueLineDTO::getNavItemNo)
				.filter(Objects::nonNull).collect(Collectors.toList()), activeOnly, numberOf);
		Map<String, List<Live>> own = new HashMap<>();
		ItemDiscountPlan.live(rows, today).forEach((code, live) -> {
			if (!code.equals(numberOf.get(code))) { // a variant whose code is its number: the number's own rows
				own.computeIfAbsent(numberOf.get(code), k -> new ArrayList<>()).add(live);
			}
		});
		for (ItemCatalogueLineDTO line : content) {
			List<Live> variants = line.isSingle() ? Collections.emptyList()
					: own.getOrDefault(key(line.getNavItemNo()), Collections.emptyList());
			line.setDiscount(discount(byCode.get(key(line.getCode())), variants, line.getVariants()));
		}
	}

	private static ItemCatalogueLineDTO.Discount discount(Live number, List<Live> variants, long items) {
		if (number == null && variants.isEmpty()) {
			return null;
		}
		List<Live> inForce = variants.stream().filter(v -> v.current != null).collect(Collectors.toList());
		long others = items - inForce.size();
		if (others > 0 && number != null && number.current != null) {
			inForce.add(number);
		}
		ItemCatalogueLineDTO.Discount discount = new ItemCatalogueLineDTO.Discount();
		if (!inForce.isEmpty()) {
			boolean every = others <= 0 || inForce.contains(number);
			discount.setPercentageMin(every ? plain(inForce.stream().map(l -> l.current.percentage).min(BigDecimal::compareTo).get())
					: BigDecimal.ZERO);
			discount.setPercentageMax(plain(inForce.stream().map(l -> l.current.percentage).max(BigDecimal::compareTo).get()));
			discount.setItems((int) (every ? items : inForce.size()));
			Live first = inForce.get(0);
			boolean sameDates = inForce.stream().allMatch(l -> l.current.start.equals(first.current.start)
					&& Objects.equals(l.until(l.current.end), first.until(first.current.end)));
			discount.setSameDates(sameDates);
			if (sameDates) {
				discount.setStartDate(first.current.start);
				discount.setEndDate(first.until(first.current.end));
			}
		}
		List<Row> planned = new ArrayList<>(number == null ? Collections.emptyList() : number.planned);
		variants.forEach(v -> planned.addAll(v.planned));
		planned.stream().min((a, b) -> a.start.compareTo(b.start)).ifPresent(p -> discount
				.setPlanned(new ItemCatalogueLineDTO.Planned(plain(p.percentage), p.start, p.end)));
		return discount;
	}

	// ─── The card ────────────────────────────────────────────────────

	public void card(ItemCatalogueCardDTO card) {
		if (!shown()) {
			return;
		}
		LocalDate today = LocalDate.now();
		String number = card.getHeader().getNavItemNo();
		Set<String> codes = new LinkedHashSet<>();
		if (number != null) {
			codes.add(number);
		}
		card.getVariants().forEach(v -> codes.add(v.getItemCode()));
		Map<String, Live> live = ItemDiscountPlan.live(jdbc.live(today, codes), today);
		Live ofNumber = number == null ? null : live.get(key(number));
		card.getHeader().setDiscounts(discounts(ofNumber, false));
		for (ItemCatalogueCardDTO.Variant variant : card.getVariants()) {
			Live own = live.get(key(variant.getItemCode()));
			if (own == null || own == ofNumber) {
				variant.setDiscounts(discounts(ofNumber, true));
				continue;
			}
			ItemCatalogueCardDTO.Discounts its = discounts(own, false);
			if (own.current == null && ofNumber != null && ofNumber.current != null) { // its own is only planned
				its.setFromItemNumber(true);
				its.setCurrent(view(ofNumber, ofNumber.current));
			}
			variant.setDiscounts(its);
		}
	}

	private static ItemCatalogueCardDTO.Discounts discounts(Live live, boolean fromItemNumber) {
		if (live == null) {
			return null;
		}
		ItemCatalogueCardDTO.Discounts view = new ItemCatalogueCardDTO.Discounts();
		view.setFromItemNumber(fromItemNumber);
		view.setCurrent(live.current == null ? null : view(live, live.current));
		live.planned.forEach(p -> view.getPlanned().add(view(null, p)));
		view.setPlannedFromItemNumber(fromItemNumber && !live.planned.isEmpty());
		return view;
	}

	private static ItemCatalogueCardDTO.Discount view(Live live, Row row) {
		return new ItemCatalogueCardDTO.Discount(plain(row.percentage), row.start, live == null ? row.end : live.until(row.end),
				row.fileName, row.by, row.at);
	}

	// ─── The filter ──────────────────────────────────────────────────

	// On :discountDay. A code never has two rows on a day (ItemDiscountChanges ends one the day before the next): no look at the
	// other rows of the code, which SQL Server planned badly on ZEN's 172,641 items
	private static final String IN_FORCE = "d.start_date <= :discountDay AND (d.end_date IS NULL OR d.end_date >= :discountDay)";
	private static final String PLANNED = "d.start_date > :discountDay";
	private static final String IN_FORCE_OR_PLANNED = "(d.end_date IS NULL OR d.end_date >= :discountDay)";

	/** The ids of the items with such a row, their own or their ERP item number's: two reads united, never an OR on the item. */
	private static String ids(String rows) {
		return "SELECT x.id FROM item x JOIN item_discount d ON d.code = x.item_code WHERE " + rows
				+ " UNION SELECT x.id FROM item x JOIN item_discount d ON d.code = x.nav_item_no WHERE " + rows;
	}

	/** The ids of every item of the lines where one item has such a row. */
	private static String idsOfLines(String rows) {
		return ids(rows) + " UNION SELECT y.id FROM item y JOIN (SELECT DISTINCT x.nav_item_no AS nav FROM item x JOIN"
				+ " item_discount d ON d.code = x.item_code WHERE x.nav_item_no IS NOT NULL AND " + rows
				+ ") n ON n.nav = y.nav_item_no";
	}

	/**
	 * The list's filter "discount": WITH (one in force), PLANNED (one starts later), WITHOUT (neither, for no item of the
	 * whole line); anything else, or itemdiscount.enabled off: no filter.
	 */
	public void filter(ItemCatalogueQuery.Criteria criteria, String discount, LocalDate day) {
		if (!mode.isItemDiscountEnabled()) {
			return;
		}
		String asked = discount == null ? "" : discount.trim().toUpperCase(Locale.ROOT);
		String condition = "WITH".equals(asked) ? "{a}.id IN (" + ids(IN_FORCE) + ")"
				: "PLANNED".equals(asked) ? "{a}.id IN (" + ids(PLANNED) + ")"
						: "WITHOUT".equals(asked) ? "{a}.id NOT IN (" + idsOfLines(IN_FORCE_OR_PLANNED) + ")" : null;
		if (condition != null) {
			criteria.getItemConditions().add(condition);
			criteria.getItemParameters().put("discountDay", java.sql.Date.valueOf(day));
		}
	}
}
