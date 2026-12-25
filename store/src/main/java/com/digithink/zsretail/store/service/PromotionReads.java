package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionRules.blankToNull;
import static com.digithink.zsretail.store.service.PromotionRules.contains;
import static com.digithink.zsretail.store.service.PromotionRules.freePieces;
import static com.digithink.zsretail.store.service.PromotionRules.passesQuantityFilter;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.util.StringUtils;

import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.service.ItemDiscountsOfDay;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.service.PromotionsOfItem;
import com.digithink.zsretail.core.utils.PromotionOffer;
import com.digithink.zsretail.store.service.PromotionCalculationService.CartLine;

/**
 * 3.12.0, topic 3 (the promotion engine in several files): what a request reads, each thing once: the promotions of a level
 * for an item ({@link Reads}, readLevel), filtered for the day, the hour, the codes and the run (eligible); an item's price
 * before any promotion (pricing: its ERP price and discount, or its own discount); the request's customer. No rule of choice
 * here: {@link PromotionLevels} and {@link PromotionCalculationService} choose.
 */
final class PromotionReads {

	private final PromotionCalculationService engine;

	PromotionReads(PromotionCalculationService engine) {
		this.engine = engine;
	}

	/** 3.6.0: the cashier picks no customer, every price is the default customer's. */
	private boolean customerSelectionOff() {
		return engine.applicationModeService != null && !engine.applicationModeService.isPosCustomerSelectionEnabled();
	}

	/**
	 * Does this cart item match the promotion's buy-side target (any scope)? 3.1.0 (ZEN): a NAV item number target
	 * matches every variant carrying it. 3.10.0: a group by the item's own groups (the cascade's reads, shared), never by
	 * loading its items: p is active and valid today, as the groups read.
	 */
	boolean matchesBuyTarget(Promotion p, Item item, LocalDate today, Reads reads) {
		if (!meetsClearance(p, item, reads)) {
			return false; // 3.10.0: the soldé condition is on the articles bought, not on the benefit item
		}
		String navItemNo = blankToNull(item.getNavItemNo());
		switch (p.getScope()) {
			case ITEM:
				return p.getItem() != null && p.getItem().getId().equals(item.getId())
						|| navItemNo != null && navItemNo.equals(p.getNavItemNo());
			case ITEM_GROUP:
				return contains(readLevel(Level.GROUP, item, today, reads), p);
			case ITEM_SUBFAMILY:
			case ITEM_FAMILY:
			case SECTION:
			case CATEGORY:
			case DIVISION:
				return matchesLevel(p, item);
			case ALL_ITEMS:
				// Every cart line is a buy line; the caller already skips the get-item's own line
				return true;
			default:
				return false;
		}
	}

	/**
	 * Is the item in the promotion's sub-family, family, section or catégorie (its scope)? 3.10.0: or in one of them, for a
	 * promotion on several (its own target is null: only then are Promotion.targets read); or in one of its divisions.
	 */
	private static boolean matchesLevel(Promotion p, Item item) {
		switch (p.getScope()) {
			case ITEM_SUBFAMILY:
				if (item.getItemSubFamily() == null) return false;
				return p.getItemSubFamily() != null
						? Objects.equals(p.getItemSubFamily().getId(), item.getItemSubFamily().getId())
						: targets(p, item.getItemSubFamily().getCode());
			case ITEM_FAMILY:
				if (item.getItemFamily() == null) return false;
				return p.getItemFamily() != null ? Objects.equals(p.getItemFamily().getId(), item.getItemFamily().getId())
						: targets(p, item.getItemFamily().getCode());
			case SECTION: {
				String code = sectionCodeOf(item);
				if (code == null) return false;
				return p.getItemSection() != null ? code.equals(p.getItemSection().getCode()) : targets(p, code);
			}
			case CATEGORY: {
				String code = categoryCodeOf(item);
				if (code == null) return false;
				return p.getItemCategory() != null ? code.equals(p.getItemCategory().getCode()) : targets(p, code);
			}
			case DIVISION:
				return targets(p, divisionCodeOf(item));
			default:
				return false;
		}
	}

	/** 3.10.0: one of the promotion's several targets has this code (in any case, as the database compares it). */
	private static boolean targets(Promotion p, String code) {
		return p.getTargets() != null && code != null
				&& p.getTargets().stream().anyMatch(target -> code.equalsIgnoreCase(target.getCode()));
	}

	/** 3.1.0 (ZEN): the item's section code; null when it has none (blank counts as none). */
	static String sectionCodeOf(Item item) {
		return PromotionsOfItem.sectionCodeOf(item); // 3.11.0: one rule, with the promotions that reach an item
	}

	/** 3.1.0 (ZEN): the item's catégorie code, else its family's; null when neither has one (blank counts as none). */
	static String categoryCodeOf(Item item) {
		return PromotionsOfItem.categoryCodeOf(item);
	}

	/** 3.10.0 (ZEN): the item's division code; null when it has none (blank counts as none). */
	static String divisionCodeOf(Item item) {
		return PromotionsOfItem.divisionCodeOf(item);
	}

	/**
	 * The promotions a request has read, once per level and key, and its day: read once, so that a request across midnight
	 * picks its promotions, and their extra, on one day (3.11.0). 3.12.0: the discounts per item too, in one query for every
	 * line, and each item's price before any promotion (PricingService), read once.
	 */
	static final class Reads extends HashMap<String, List<Promotion>> {
		private static final long serialVersionUID = 1L;
		final LocalDate today;
		/** The discounts per item of the day, asked for when a first price is needed. */
		final transient Function<LocalDate, ItemDiscountsOfDay> discountsSource;
		private transient ItemDiscountsOfDay discounts;
		private final transient List<Item> expected = new ArrayList<>();
		/** The request's customer, read when first needed. */
		final transient Supplier<Customer> customerSource;
		transient Customer customer;
		final transient Map<Long, PricingResult> prices = new HashMap<>();

		Reads(LocalDate today, Function<LocalDate, ItemDiscountsOfDay> discountsSource, Supplier<Customer> customerSource) {
			this.today = today;
			this.discountsSource = discountsSource;
			this.customerSource = customerSource;
		}

		ItemDiscountsOfDay discounts() {
			if (discounts == null) {
				discounts = discountsSource.apply(today);
				discounts.expect(expected);
			}
			return discounts;
		}

		/** Items whose price may be needed: their discounts are then read with the first one's, in one query. */
		void expect(Iterable<Item> items) {
			if (discounts == null) {
				items.forEach(expected::add);
			} else {
				discounts.expect(items);
			}
		}
	}

	Reads reads(Supplier<Customer> customer) {
		return new Reads(LocalDate.now(), day -> engine.pricingService.itemDiscountsOn(day), customer);
	}

	/**
	 * The item's price before any promotion, once per request (PricingService does not look at the quantity): its price or
	 * SalesPrice, with the ERP's discount or, 3.12.0, its own.
	 */
	PricingResult pricing(Item item, BigDecimal quantity, Reads reads) {
		PricingResult known = reads.prices.get(item.getId());
		if (known == null) {
			if (reads.customer == null) {
				reads.customer = reads.customerSource.get();
			}
			known = reads.discounts().none() ? engine.pricingService.calculateItemPrice(item, reads.customer, quantity, null)
					: engine.pricingService.calculateItemPrice(item, reads.customer, quantity, null, reads.discounts());
			reads.prices.put(item.getId(), known);
		}
		return known;
	}

	/** The cascade's levels, most specific first (decision B): each counts only the lines no earlier level took. */
	enum Level {
		ROW, NAV_ITEM, GROUP, SECTION, SUB_FAMILY, FAMILY, CATEGORY, DIVISION, ALL_ITEMS
	}

	/** The line's percentage before any promotion; 0 without one. */
	double percentage(CartLine line, Reads reads) {
		Double percentage = pricing(line.item, line.quantity, reads).getDiscountPercentage();
		return percentage != null ? percentage : 0.0;
	}

	/** The item's discount is its own (item_discount), not the ERP's: only then may a line leave a free promotion for it. */
	boolean ownDiscount(Item item, BigDecimal quantity, Reads reads) {
		return reads.discounts().of(item) != null && pricing(item, quantity, reads).isFromItemDiscount();
	}

	boolean ownDiscount(CartLine line, Reads reads) {
		if (line.ownDiscount == null) {
			line.ownDiscount = ownDiscount(line.item, line.quantity, reads);
		}
		return line.ownDiscount;
	}

	/**
	 * The promotions of one level for an item, read once per key in a cart (as findBestItemPromotion reads them); 3.10.0:
	 * without those whose soldé condition the item does not meet (the next levels then follow).
	 */
	List<Promotion> read(Level level, Item item, LocalDate today, Reads reads) {
		List<Promotion> found = readLevel(level, item, today, reads);
		return found.stream().allMatch(p -> meetsClearance(p, item, reads)) ? found
				: found.stream().filter(p -> meetsClearance(p, item, reads)).collect(Collectors.toList());
	}

	/**
	 * 3.10.0 (ZEN): the promotion's soldé condition (null: all) for this item. 3.12.0: soldé is a discount before any
	 * promotion (PricingService.solde); the item's price is read only for a promotion with the condition.
	 */
	boolean meetsClearance(Promotion p, Item item, Reads reads) {
		if (p.getClearanceCondition() == null || p.getClearanceCondition() == PromotionClearance.ALL) {
			return true;
		}
		return PricingService.solde(item, pricing(item, BigDecimal.ONE, reads))
				== (p.getClearanceCondition() == PromotionClearance.CLEARANCE_ONLY);
	}

	List<Promotion> readLevel(Level level, Item item, LocalDate today, Reads reads) {
		String navItemNo = blankToNull(item.getNavItemNo());
		switch (level) {
			case ROW:
				return item.getId() == null ? List.of()
						: reads.computeIfAbsent("row:" + item.getId(),
								key -> engine.promotionRepository.findActiveByItemId(item.getId(), today));
			case NAV_ITEM:
				return item.getId() == null || navItemNo == null ? List.of()
						: reads.computeIfAbsent("nav:" + navItemNo,
								key -> engine.promotionRepository.findActiveByNavItemNo(navItemNo, today));
			case GROUP: {
				if (item.getId() == null) {
					return List.of();
				}
				List<Promotion> groups = new ArrayList<>(reads.computeIfAbsent("group:" + item.getId(),
						key -> engine.promotionRepository.findActiveByGroupItemId(item.getId(), today)));
				if (navItemNo != null) {
					groups.addAll(reads.computeIfAbsent("groupNav:" + navItemNo,
							key -> engine.promotionRepository.findActiveByGroupNavItemNo(navItemNo, today)));
				}
				return groups;
			}
			case SECTION: {
				String code = sectionCodeOf(item);
				return code == null ? List.of()
						: reads.computeIfAbsent("section:" + code,
								key -> engine.promotionRepository.findActiveBySectionCode(code, today));
			}
			case SUB_FAMILY:
				return item.getItemSubFamily() == null ? List.of()
						: reads.computeIfAbsent("subFamily:" + item.getItemSubFamily().getId(),
								key -> engine.promotionRepository.findActiveByItemSubFamilyId(item.getItemSubFamily().getId(), today));
			case FAMILY:
				return item.getItemFamily() == null ? List.of()
						: reads.computeIfAbsent("family:" + item.getItemFamily().getId(),
								key -> engine.promotionRepository.findActiveByItemFamilyId(item.getItemFamily().getId(), today));
			case CATEGORY: {
				String code = categoryCodeOf(item);
				return code == null ? List.of()
						: reads.computeIfAbsent("category:" + code,
								key -> engine.promotionRepository.findActiveByCategoryCode(code, today));
			}
			case DIVISION: {
				String code = divisionCodeOf(item);
				return code == null ? List.of()
						: reads.computeIfAbsent("division:" + code,
								key -> engine.promotionRepository.findActiveByDivisionCode(code, today));
			}
			default:
				return reads.computeIfAbsent("all", key -> engine.promotionRepository.findActiveByScope(PromotionScope.ALL_ITEMS, today));
		}
	}

	/**
	 * Does the promotion, read at this level, target this item (the lines counted in its Q)? 3.10.0: its soldé condition
	 * too. Not for the level GROUP (resolveCart).
	 */
	private boolean matches(Level level, Promotion p, Item item, Reads reads) {
		if (!meetsClearance(p, item, reads)) {
			return false;
		}
		String navItemNo = blankToNull(item.getNavItemNo());
		switch (level) {
			case ROW:
				return p.getItem() != null && Objects.equals(p.getItem().getId(), item.getId());
			case NAV_ITEM:
				return navItemNo != null && navItemNo.equals(p.getNavItemNo());
			case SECTION:
			case SUB_FAMILY:
			case FAMILY:
			case CATEGORY:
			case DIVISION:
				return matchesLevel(p, item);
			default:
				return true;
		}
	}

	/**
	 * From a list of pre-filtered (active + date-valid) promotions of a level, the ones the line may have: the remaining filters.
	 * 2026-10-12: a free promotion needs its N, and at least 1 free piece unless zeroFreeAllowed (the hint's cascade).
	 * 3.1.0 (rule 6a): each promotion with its own quantity Q (the pieces of the cart lines it counts); quantityOf null: whatever
	 * the quantity (choices). 3.6.0, B2: only
	 * the run's pool (PUBLIC, or reservedTo a convention), beside the code filter.
	 */
	List<Promotion> eligible(List<Promotion> candidates, Function<Promotion, BigDecimal> quantityOf,
			List<String> codes, LocalTime now, DayOfWeek todayDay, boolean zeroFreeAllowed, Predicate<Promotion> pool) {
		return candidates.stream()
				.filter(pool)
				// Cross-product promotions (getItem set) never discount the buy line
				// itself — they are evaluated by the cart pass and applied to the
				// get-item's line. Existing promotions all have getItem = null. 3.1.0: the same for a benefit on a NAV
				// item number (getNavItemNo).
				.filter(p -> p.getGetItem() == null && p.getGetNavItemNo() == null)
				.filter(p -> p.getBenefitType() != PromotionBenefitType.FREE_QUANTITY
						|| (zeroFreeAllowed ? p.getMinimumQuantity() != null && p.getMinimumQuantity() > 0
								&& p.getFreeQuantity() != null && p.getFreeQuantity() > 0
								: freePieces(p, quantityOf.apply(p)) > 0))
				.filter(p -> passesCodeFilter(p, codes))
				.filter(p -> quantityOf == null || passesQuantityFilter(p, quantityOf.apply(p)))
				.filter(p -> passesTimeFilter(p, now))
				.filter(p -> passesDayFilter(p, todayDay))
				.collect(Collectors.toList());
	}

	/** Auto promotions always pass. Code-required ones need their code in appliedCodes. */
	boolean passesCodeFilter(Promotion p, List<String> codes) {
		if (!Boolean.TRUE.equals(p.getRequiresCode())) return true;
		return codes != null && codes.stream().anyMatch(c -> c.equalsIgnoreCase(p.getCode()));
	}

	/** If minimumAmount is set, the cart total must meet or exceed it. */
	boolean passesAmountFilter(Promotion p, Double cartTotal) {
		return PromotionOffer.reachesAmount(p.getMinimumAmount(), cartTotal);
	}

	/** If timeStart/timeEnd are set, current time must be within the window. */
	boolean passesTimeFilter(Promotion p, LocalTime now) {
		if (p.getTimeStart() == null && p.getTimeEnd() == null) return true;
		if (p.getTimeStart() != null && now.isBefore(p.getTimeStart())) return false;
		if (p.getTimeEnd() != null && now.isAfter(p.getTimeEnd())) return false;
		return true;
	}

	/** If dayOfWeek is set, today's day must be in the comma-separated list. */
	boolean passesDayFilter(Promotion p, DayOfWeek todayDay) {
		if (!StringUtils.hasText(p.getDayOfWeek())) return true;
		return Arrays.stream(p.getDayOfWeek().split(","))
				.map(String::trim)
				.anyMatch(d -> d.equalsIgnoreCase(todayDay.name()));
	}

	/**
	 * Load customer by ID; fall back to default customer if not found. 3.6.0: the customer selection off
	 * (pos.customer-selection.enabled), the default customer whatever the call names: a price call only reads, nothing
	 * to refuse (the save refuses another customer, SalesHeaderService).
	 */
	Customer resolveCustomer(Long customerId) {
		if (customerId != null && !customerSelectionOff()) {
			Optional<Customer> customer = engine.customerRepository.findById(customerId);
			if (customer.isPresent()) return customer.get();
		}
		return engine.customerService.getDefaultCustomer();
	}
}
