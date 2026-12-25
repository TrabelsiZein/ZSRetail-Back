package com.digithink.zsretail.store.service;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemDiscount;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.ItemSubFamily;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model._BaseEntity;
import com.digithink.zsretail.core.model.enumeration.PromotionAfterLast;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.service.CustomerService;
import com.digithink.zsretail.core.service.ItemDiscountsOfDay;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.service.PromotionStepsRule;
import com.digithink.zsretail.core.service.PromotionTargetRule;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;

/**
 * 3.6.0, conventions step 2, part B2: the promotion engine (PromotionCalculationService) over in-memory items and
 * promotions, its repositories mirroring the JPQL of PromotionRepository (as PromotionAcrossLinesTest), and an ERP
 * pricing stub: an item's base price, or its ERP sales discount (erpDiscount), or its clearance price (clearance: the
 * price the till starts from, as PricingService gives it). Shared by the golden test and the convention tests.
 */
class PromotionEngineFixture {

	final List<Promotion> promotions = new ArrayList<>();
	final Map<Long, Item> items = new HashMap<>();
	final Map<Long, Double> erpDiscount = new HashMap<>();
	final Map<Long, Double> clearance = new HashMap<>();
	/** 3.12.0: an ERP price (SalesPrice) per item, before VAT: the line's price is then the ERP's, with its discount (erpDiscount) or not. */
	final Map<Long, Double> salesPrice = new HashMap<>();
	/** 3.12.0: the rows of item_discount (none: the table is empty), and how many times they were queried. */
	final List<ItemDiscount> itemDiscounts = new ArrayList<>();
	int itemDiscountQueries;
	/** The calls of the promotion repository, by method name (the speed test, the "no query" checks). */
	final Map<String, Integer> calls = new HashMap<>();
	/**
	 * 3.11.0, point 5: what PromotionsOfItem finds (a Specification, not evaluated here): the promotions to come and the
	 * article given of a "buy A, get B" a test sets; the price call never asks it. 3.12.0: the explanation asks the linked
	 * offers with them, and the stub adds the ones in force.
	 */
	final List<Promotion> later = new ArrayList<>();
	final PromotionCalculationService engine = new PromotionCalculationService();
	/** The prices of this fixture, as the engine asks them. */
	PricingService pricing;
	private long nextId = 100;

	PromotionEngineFixture() throws Exception {
		inject("itemRepository", itemRepository());
		inject("promotionRepository", promotionRepository());
		inject("customerService", new CustomerService() {
			@Override
			public Customer getDefaultCustomer() {
				return new Customer();
			}
		});
		pricing = new PricingService() {
			@Override
			public PricingResult calculateItemPrice(Item item, Customer customer, BigDecimal quantity,
					String responsibilityCenter) {
				PricingResult erp = new PricingResult();
				erp.setPriceIncludesVat(false);
				Double sold = clearance.get(item.getId());
				erp.setUnitPrice(sold != null ? sold : item.getUnitPrice());
				Double discount = erpDiscount.get(item.getId());
				if (discount != null) {
					erp.setDiscountPercentage(discount);
					erp.setSource("SALES_DISCOUNT");
				} else {
					erp.setSource("BASE_PRICE");
				}
				if (salesPrice.containsKey(item.getId())) {
					erp.setUnitPrice(salesPrice.get(item.getId()));
					erp.setSource("SALES_PRICE");
				}
				return erp;
			}

			@Override
			public ItemDiscountsOfDay itemDiscountsOn(LocalDate day) {
				return itemDiscounts.isEmpty() ? ItemDiscountsOfDay.NONE : new ItemDiscountsOfDay(codes -> inForce(codes, day));
			}

			@Override
			public PricingResult calculateItemPrice(Item item, Customer customer, BigDecimal quantity,
					String responsibilityCenter, ItemDiscountsOfDay discounts) {
				return withItemDiscount(item, calculateItemPrice(item, customer, quantity, responsibilityCenter), discounts.of(item));
			}
		};
		inject("pricingService", pricing);
	}

	/** ItemDiscountRepository.findInForce in memory (the query itself: ItemDiscountTableTest). */
	private List<ItemDiscount> inForce(Collection<String> codes, LocalDate day) {
		itemDiscountQueries++;
		List<ItemDiscount> found = new ArrayList<>();
		for (String code : codes) {
			itemDiscounts.stream().filter(d -> d.getCode().equals(code) && !d.getStartDate().isAfter(day))
					.max(Comparator.comparing(ItemDiscount::getStartDate))
					.filter(d -> d.getEndDate() == null || !d.getEndDate().isBefore(day)).ifPresent(found::add);
		}
		return found;
	}

	// ─── Data ──────────────────────────────────────────────────────

	/** 3.12.0: a discount of an item (its code) or of an ERP item number, permanent from today. */
	ItemDiscount itemDiscount(String code, double percentage) {
		return itemDiscount(code, percentage, LocalDate.now(), null);
	}

	ItemDiscount itemDiscount(String code, double percentage, LocalDate start, LocalDate end) {
		ItemDiscount d = new ItemDiscount();
		d.setCode(code);
		d.setPercentage(BigDecimal.valueOf(percentage));
		d.setStartDate(start);
		d.setEndDate(end);
		itemDiscounts.add(d);
		return d;
	}

	static ItemFamily family(long id, String code) {
		ItemFamily f = new ItemFamily();
		f.setId(id);
		f.setCode(code);
		return f;
	}

	/** What the cart pays by its answers, VAT included. */
	double paid(CartCalculateResponseDTO cart, CartItemDTO... lines) {
		double total = 0;
		for (int i = 0; i < lines.length; i++) {
			total += paid(cart, i, lines[i]);
		}
		return Quantities.roundAmount(total);
	}

	double paid(CartCalculateResponseDTO cart, int i, CartItemDTO line) {
		return Quantities.roundAmount(PromotionCalculationService.paidTtc(cart.getLineResults().get(i), items.get(line.getItemId()),
				line.getQuantity()));
	}

	Item item(long id, ItemFamily family, double price) {
		Item i = new Item();
		i.setId(id);
		i.setItemCode("I" + id);
		i.setName("Item " + id);
		i.setItemFamily(family);
		i.setUnitPrice(price);
		i.setDefaultVAT(19);
		items.put(id, i);
		return i;
	}

	Promotion promotion(String code, PromotionScope scope) {
		Promotion p = new Promotion();
		p.setId(nextId++);
		p.setCode(code);
		p.setName(code);
		p.setScope(scope);
		p.setPriority(0);
		p.setRequiresCode(false);
		p.setActive(true);
		promotions.add(p);
		return p;
	}

	Promotion percent(String code, PromotionScope scope, double percentage) {
		Promotion p = promotion(code, scope);
		p.setPromotionType(PromotionType.SIMPLE_DISCOUNT);
		p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		p.setDiscountPercentage(percentage);
		return p;
	}

	Promotion fixed(String code, PromotionScope scope, double amount) {
		Promotion p = promotion(code, scope);
		p.setPromotionType(PromotionType.SIMPLE_DISCOUNT);
		p.setBenefitType(PromotionBenefitType.FIXED_DISCOUNT);
		p.setDiscountAmount(amount);
		return p;
	}

	Promotion free(String code, PromotionScope scope, int n, int m) {
		Promotion p = promotion(code, scope);
		p.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		p.setBenefitType(PromotionBenefitType.FREE_QUANTITY);
		p.setMinimumQuantity(n);
		p.setFreeQuantity(m);
		return p;
	}

	/** 3.12.0, topic 3: a progressive promotion ("2:10;3:30;4:40"), as the save leaves it (PromotionStepsRule). */
	Promotion progressive(String code, PromotionScope scope, String steps, PromotionAfterLast after) {
		Promotion p = promotion(code, scope);
		p.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		p.setBenefitType(PromotionBenefitType.PROGRESSIVE_DISCOUNT);
		p.setProgressiveSteps(steps);
		p.setProgressiveAfterLast(after);
		PromotionStepsRule.apply(p);
		return p;
	}

	/**
	 * 3.12.0: a linked offer as the save leaves it (PromotionLinkedRule): for n pieces of its articles to buy, one piece of its
	 * gift, free (percentage null) or at a percentage. Its articles: part().
	 */
	Promotion linked(String code, int n, Double percentage) {
		Promotion p = promotion(code, PromotionScope.LINKED);
		p.setPromotionType(PromotionType.LINKED_OFFER);
		p.setBenefitType(percentage == null ? PromotionBenefitType.FREE_QUANTITY : PromotionBenefitType.PERCENTAGE_DISCOUNT);
		p.setDiscountPercentage(percentage);
		p.setFreeQuantity(percentage == null ? 1 : null);
		p.setMinimumQuantity(n);
		return p;
	}

	/** An article of a linked offer: to buy or the gift, by its level and its code (an item: its itemCode, "I" + its id here). */
	Promotion part(Promotion p, com.digithink.zsretail.core.model.enumeration.PromotionPartRole role,
			com.digithink.zsretail.core.model.enumeration.PromotionPartLevel level, String code) {
		if (p.getParts() == null) {
			p.setParts(new java.util.HashSet<>());
		}
		p.getParts().add(new com.digithink.zsretail.core.model.PromotionPart(role, level, code));
		return p;
	}

	Promotion onItem(Promotion p, long itemId) {
		p.setItem(items.get(itemId));
		return p;
	}

	Promotion onFamily(Promotion p, ItemFamily family) {
		p.setItemFamily(family);
		return p;
	}

	Promotion onGroup(Promotion p, long... itemIds) {
		for (long id : itemIds) {
			p.getGroupItems().add(items.get(id));
		}
		return p;
	}

	static CartCalculateRequestDTO.CartItemDTO line(long itemId, int quantity, double unitPrice) {
		return new CartCalculateRequestDTO.CartItemDTO(itemId, BigDecimal.valueOf(quantity), unitPrice);
	}

	static List<String> codes(String... codes) {
		return new ArrayList<>(java.util.Arrays.asList(codes));
	}

	// ─── In-memory repositories mirroring the JPQL of PromotionRepository ───

	private List<Promotion> query(Predicate<Promotion> filter, LocalDate today) {
		return promotions.stream().filter(p -> Boolean.TRUE.equals(p.getActive()))
				.filter(p -> p.getStartDate() == null || !p.getStartDate().isAfter(today))
				.filter(p -> p.getEndDate() == null || !p.getEndDate().isBefore(today)).filter(filter)
				.sorted(Comparator.comparing(Promotion::getPriority).reversed()).collect(Collectors.toList());
	}

	/** What the engine answers as if there were no "buy A, get B": the price call of a line does not read them, the cart pass does. */
	<R> R withoutCrossOffers(java.util.function.Supplier<R> asked) {
		List<Promotion> all = new ArrayList<>(promotions);
		promotions.removeIf(p -> p.getGetItem() != null || p.getGetNavItemNo() != null);
		try {
			return asked.get();
		} finally {
			promotions.clear();
			promotions.addAll(all);
		}
	}

	private static boolean hasId(_BaseEntity entity, Object id) {
		return entity != null && entity.getId() != null && entity.getId().equals(id);
	}

	/** 3.10.0: a promotion on several targets of this level, this code among them (Promotion.targets). */
	private static boolean among(Promotion p, PromotionScope level, Object code) {
		return p.getScope() == level && code != null && PromotionTargetRule.hasTargets(p)
				&& p.getTargets().stream().anyMatch(t -> t.getLevel() == level && code.equals(t.getCode()));
	}

	PromotionRepository promotionRepository() {
		return stub(PromotionRepository.class, (method, a) -> {
			calls.merge(method, 1, Integer::sum);
			switch (method) {
				case "findActiveByItemId": return query(p -> hasId(p.getItem(), a[0]), (LocalDate) a[1]);
				case "findActiveByNavItemNo":
					return query(p -> p.getScope() == PromotionScope.ITEM && a[0].equals(p.getNavItemNo()), (LocalDate) a[1]);
				case "findActiveByGroupItemId": return query(p -> p.getScope() == PromotionScope.ITEM_GROUP
						&& p.getGroupItems().stream().anyMatch(gi -> hasId(gi, a[0])), (LocalDate) a[1]);
				case "findActiveByGroupNavItemNo":
					return query(p -> p.getScope() == PromotionScope.ITEM_GROUP && p.getGroupNavItemNos().contains(a[0]),
							(LocalDate) a[1]);
				case "findActiveBySectionCode":
					return query(p -> p.getScope() == PromotionScope.SECTION && (p.getItemSection() != null
							&& a[0].equals(p.getItemSection().getCode()) || among(p, PromotionScope.SECTION, a[0])), (LocalDate) a[1]);
				case "findActiveByCategoryCode":
					return query(p -> p.getScope() == PromotionScope.CATEGORY && (p.getItemCategory() != null
							&& a[0].equals(p.getItemCategory().getCode()) || among(p, PromotionScope.CATEGORY, a[0])),
							(LocalDate) a[1]);
				case "findActiveByItemSubFamilyId":
					return query(p -> hasId(p.getItemSubFamily(), a[0])
							|| among(p, PromotionScope.ITEM_SUBFAMILY, items.values().stream().map(Item::getItemSubFamily)
									.filter(s -> hasId(s, a[0])).map(ItemSubFamily::getCode).findFirst().orElse(null)),
							(LocalDate) a[1]);
				case "findActiveByItemFamilyId":
					return query(p -> hasId(p.getItemFamily(), a[0])
							|| among(p, PromotionScope.ITEM_FAMILY, items.values().stream().map(Item::getItemFamily)
									.filter(s -> hasId(s, a[0])).map(ItemFamily::getCode).findFirst().orElse(null)),
							(LocalDate) a[1]);
				case "findActiveByDivisionCode":
					return query(p -> among(p, PromotionScope.DIVISION, a[0]), (LocalDate) a[1]);
				case "findActiveByScope": return query(p -> p.getScope() == a[0], (LocalDate) a[1]);
				case "findActiveCrossProductPromotions":
					return query(p -> p.getGetItem() != null || p.getGetNavItemNo() != null || p.getScope() == PromotionScope.LINKED,
							(LocalDate) a[0]);
				case "findActiveReservedTo":
					return query(p -> a[0].equals(p.getConventionId()), (LocalDate) a[1]);
				case "findActiveForMembers":
					return query(Promotion::isForMembers, (LocalDate) a[0]);
				case "findByCode":
					return promotions.stream().filter(p -> p.getCode().equals(a[0])).findFirst();
				case "findAll":
					if (a.length != 1 || !(a[0] instanceof org.springframework.data.jpa.domain.Specification)) {
						return UNHANDLED;
					}
					List<Promotion> found = new ArrayList<>(later);
					found.addAll(query(Promotion::isLinked, LocalDate.now()));
					return found;
				default: return UNHANDLED;
			}
		});
	}

	ItemRepository itemRepository() {
		return stub(ItemRepository.class, (method, a) -> {
			switch (method) {
				case "findById": return Optional.ofNullable(items.get(a[0]));
				case "findAllById": {
					List<Item> found = new ArrayList<>();
					for (Object id : (Iterable<?>) a[0]) {
						if (items.containsKey(id)) found.add(items.get(id));
					}
					return found;
				}
				case "findNavItemNames": {
					List<Object[]> rows = new ArrayList<>();
					for (Object no : (Collection<?>) a[0]) {
						items.values().stream().filter(i -> no.equals(i.getNavItemNo())).findFirst()
								.ifPresent(i -> rows.add(new Object[] { no, i.getName() }));
					}
					return rows;
				}
				default: return UNHANDLED;
			}
		});
	}

	interface Handler {
		Object handle(String method, Object[] args);
	}

	static final Object UNHANDLED = new Object();

	@SuppressWarnings("unchecked")
	static <T> T stub(Class<T> type, Handler handler) {
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) -> {
			switch (method.getName()) {
				case "hashCode": return System.identityHashCode(proxy);
				case "equals": return proxy == args[0];
				case "toString": return type.getSimpleName() + "Stub";
				default: break;
			}
			Object result = handler.handle(method.getName(), args == null ? new Object[0] : args);
			if (result == UNHANDLED) {
				throw new UnsupportedOperationException("Unexpected call: " + type.getSimpleName() + "." + method.getName());
			}
			return result;
		});
	}

	void inject(String fieldName, Object value) throws Exception {
		Field field = PromotionCalculationService.class.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(engine, value);
	}
}
