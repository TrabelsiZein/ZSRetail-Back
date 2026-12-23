package com.digithink.zsretail.core.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemDiscount;
import com.digithink.zsretail.core.model.SalesDiscount;
import com.digithink.zsretail.core.model.SalesPrice;
import com.digithink.zsretail.core.model.enumeration.SalesDiscountSalesType;
import com.digithink.zsretail.core.model.enumeration.SalesDiscountType;
import com.digithink.zsretail.core.model.enumeration.SalesPriceType;
import com.digithink.zsretail.core.repository.SalesDiscountRepository;
import com.digithink.zsretail.core.repository.SalesPriceRepository;

import lombok.extern.log4j.Log4j2;

/**
 * Service for calculating item prices using SalesPrice and SalesDiscount tables
 * Implements best-value selection: always chooses lowest price and highest
 * discount.
 * 3.12.0 (ZEN): the item's own percentage (item_discount, ItemDiscounts) is a discount too, whatever the setting
 * pos.pricing.enable-sales-price-group: with the setting on, the higher of the two. The unit price never moves.
 */
@Service
@Log4j2
public class PricingService {

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	@Value("${pos.pricing.enable-sales-price-group:false}")
	private boolean priceGroupEnabled;

	@Autowired
	private SalesPriceRepository salesPriceRepository;

	@Autowired
	private SalesDiscountRepository salesDiscountRepository;

	/** 3.12.0: always present; null in the unit tests built by hand (no item has a discount of its own). */
	@Autowired(required = false)
	private ItemDiscounts itemDiscounts;

	/**
	 * Calculate the final price for an item
	 * 
	 * @param item                 The item to price
	 * @param customer             The customer (can be null)
	 * @param quantity             The quantity (currently not used in matching)
	 * @param responsibilityCenter The responsibility center (currently ignored)
	 * @return PricingResult with final price, discount, and source
	 */
	public PricingResult calculateItemPrice(Item item, Customer customer, BigDecimal quantity,
			String responsibilityCenter) {
		return calculateItemPrice(item, customer, quantity, responsibilityCenter, itemDiscountsOn(LocalDate.now()));
	}

	/** 3.12.0: the same, with the discounts per item a request reads once for all its lines ({@link #itemDiscountsOn}). */
	public PricingResult calculateItemPrice(Item item, Customer customer, BigDecimal quantity,
			String responsibilityCenter, ItemDiscountsOfDay discounts) {
		if (item == null) {
			log.warn("calculateItemPrice called with null item");
			return new PricingResult(0.0, false, null, "ERROR");
		}
		return withItemDiscount(item, erpPrice(item, customer, responsibilityCenter), discounts.of(item));
	}

	/** 3.12.0: the discounts per item in force that day, for one request (NONE: the table is empty, no query). */
	public ItemDiscountsOfDay itemDiscountsOn(LocalDate day) {
		return itemDiscounts == null ? ItemDiscountsOfDay.NONE : itemDiscounts.on(day);
	}

	/** 3.12.0: the ERP's prices and discounts are used (pos.pricing.enable-sales-price-group); off: a discount is the item's own. */
	public boolean usesErpDiscounts() {
		return priceGroupEnabled;
	}

	/** 3.12.0: a price may carry a discount: the ERP's (the setting on) or the item's own (the table used). */
	public boolean mayDiscount() {
		return priceGroupEnabled || !itemDiscountsOn(LocalDate.now()).none();
	}

	/** 3.12.0: the higher of the ERP's discount and the item's own; a tie is the item's. */
	protected static PricingResult withItemDiscount(Item item, PricingResult price, ItemDiscount discount) {
		BigDecimal percentage = discount == null ? null : onThePriceSold(item, price.getUnitPrice(), discount.getPercentage());
		if (percentage != null && (price.getDiscountPercentage() == null
				|| percentage.doubleValue() >= price.getDiscountPercentage())) {
			price.setDiscountPercentage(percentage.doubleValue());
			price.setFromItemDiscount(true);
		}
		return price;
	}

	/**
	 * 3.12.0 (ZEN): the item's own percentage as a percentage of the price sold. The same, except for an item in clearance sold
	 * below its public price: its percentage is off the public price, and the customer gets the better of the two prices, never
	 * both. Then the percentage that takes the price sold to the public price less it (VAT included, to the millime), or null when
	 * the clearance price is already as low. Public 19.500, sold 7.000: 20 % gives nothing, 70 % (5.850) is 16.42857143 % of 7.000.
	 */
	private static BigDecimal onThePriceSold(Item item, Double unitPrice, BigDecimal percentage) {
		if (!LoyaltyEligibility.clearancePrice(item, unitPrice)) {
			return percentage;
		}
		BigDecimal sold = priceWithVat(item, unitPrice);
		BigDecimal target = priceWithVat(item, item.getPublicPrice()).multiply(HUNDRED.subtract(percentage))
				.divide(HUNDRED, 3, RoundingMode.HALF_UP);
		return target.compareTo(sold) >= 0 ? null
				: sold.subtract(target).multiply(HUNDRED).divide(sold, ItemDiscount.DECIMALS, RoundingMode.HALF_UP);
	}

	/** A price of the item with its VAT, to the millime. */
	public static BigDecimal priceWithVat(Item item, Double unitPrice) {
		return priceWithVat(item.getDefaultVAT(), unitPrice);
	}

	/** A price with this VAT rate (null: none), to the millime. */
	public static BigDecimal priceWithVat(Integer vat, Double unitPrice) {
		return BigDecimal.valueOf(unitPrice == null ? 0.0 : unitPrice).multiply(HUNDRED.add(BigDecimal.valueOf(vat == null ? 0 : vat)))
				.divide(HUNDRED, 3, RoundingMode.HALF_UP);
	}

	/**
	 * 3.12.0 (ZEN): the item is soldé, for the condition of a promotion ("soldés seulement / non soldés"): it has a discount
	 * before any promotion: its clearance price (LoyaltyEligibility.clearancePrice), or a discount in this price (its own, or
	 * the ERP's). The one rule of the till's engine, of the explanation and of the promotions of an item.
	 */
	public static boolean solde(Item item, PricingResult price) {
		return LoyaltyEligibility.clearancePrice(item, item.getUnitPrice())
				|| price.getDiscountPercentage() != null && price.getDiscountPercentage() > 0;
	}

	/**
	 * 3.12.0: the same outside a ticket, for the promotions of an item (PromotionsOfItem): today, no customer named (an ERP
	 * discount given to every customer). The items' own discounts in one query.
	 */
	public Predicate<Item> soldeToday(Collection<Item> items) {
		ItemDiscountsOfDay discounts = itemDiscountsOn(LocalDate.now());
		discounts.expect(items);
		return item -> solde(item, calculateItemPrice(item, null, BigDecimal.ONE, null, discounts));
	}

	/** The ERP's price of the item: its SalesPrice and SalesDiscount with the setting on, else the item's price alone. */
	private PricingResult erpPrice(Item item, Customer customer, String responsibilityCenter) {
		// If price group is disabled, use item price directly
		if (!priceGroupEnabled) {
			return new PricingResult(item.getUnitPrice() != null ? item.getUnitPrice() : 0.0, false, null, "ITEM");
		}

		// Find sales price using best-value selection (lowest price)
		SalesPrice salesPrice = findSalesPrice(item, customer, responsibilityCenter);
		Double unitPrice;
		Boolean priceIncludesVat;
		String source;

		if (salesPrice != null && salesPrice.getUnitPrice() != null) {
			unitPrice = salesPrice.getUnitPrice();
			priceIncludesVat = salesPrice.getPriceIncludesVat() != null ? salesPrice.getPriceIncludesVat() : false;
			source = "SALES_PRICE";

			// If price includes VAT (TTC), convert to HT (excluding VAT)
			// Frontend expects HT and will apply VAT again, so we must convert TTC to HT
			if (priceIncludesVat) {
				if (item.getDefaultVAT() != null && item.getDefaultVAT() > 0) {
					// Convert TTC to HT: HT = TTC / (1 + VAT%)
					double vatRate = item.getDefaultVAT() / 100.0;
					unitPrice = unitPrice / (1.0 + vatRate);
					log.debug("Converted TTC price {} to HT price {} for item {} (VAT: {}%)", salesPrice.getUnitPrice(),
							unitPrice, item.getItemCode(), item.getDefaultVAT());
				} else {
					// VAT is null or 0, cannot convert - log warning
					// If VAT is 0%, TTC = HT, so no conversion needed
					log.warn(
							"Price includes VAT but item {} has no VAT rate (defaultVAT: {}). "
									+ "Assuming price is already HT or VAT is 0%.",
							item.getItemCode(), item.getDefaultVAT());
				}
			}
//			if (item.getUnitPrice() != null && unitPrice > item.getUnitPrice()) {
//				unitPrice = item.getUnitPrice();
//				priceIncludesVat = false; // Item price is always HT
//				source = "ITEM";
//			}
		} else {
			// Fallback to item price
			unitPrice = item.getUnitPrice() != null ? item.getUnitPrice() : 0.0;
			priceIncludesVat = false; // Item price is always HT
			source = "ITEM";
		}

		// Find discount
		Double discountPercentage = findSalesDiscount(item, customer, responsibilityCenter);

		// Always return HT price (priceIncludesVat flag is kept for reference but price
		// is always HT)
		return new PricingResult(unitPrice, priceIncludesVat, discountPercentage, source);
	}

	/**
	 * Find SalesPrice using best-value selection: finds all matching records and
	 * returns lowest price No priority - all matching types (Customer Price Group,
	 * Customer, All Customers) are considered equally
	 * 
	 * @param item                 The item
	 * @param customer             The customer (can be null)
	 * @param responsibilityCenter The responsibility center (ignored)
	 * @return SalesPrice with lowest price if found, null otherwise
	 */
	private SalesPrice findSalesPrice(Item item, Customer customer, String responsibilityCenter) {
		if (item == null || !StringUtils.hasText(item.getItemCode())) {
			return null;
		}

		LocalDate currentDate = LocalDate.now();
		String itemNo = item.getItemCode();

		// Get customer info (can be null) - normalize empty strings to null
		String customerPriceGroup = (customer != null && StringUtils.hasText(customer.getCustomerPriceGroup()))
				? customer.getCustomerPriceGroup()
				: null;
		String customerCode = (customer != null && StringUtils.hasText(customer.getCustomerCode()))
				? customer.getCustomerCode()
				: null;

		// Find all matching SalesPrice records across all types
		List<SalesPrice> prices = salesPriceRepository.findAllMatchingSalesPrices(itemNo,
				SalesPriceType.CUSTOMER_PRICE_GROUP, customerPriceGroup, SalesPriceType.CUSTOMER, customerCode,
				SalesPriceType.ALL_CUSTOMERS, currentDate);

		if (!prices.isEmpty()) {
			// Sort by comparable price (price including VAT) so we compare apples to apples
			prices.sort(Comparator.comparingDouble((SalesPrice sp) -> getComparablePriceIncludingVat(sp, item))
					.thenComparing(SalesPrice::getStartingDate, Comparator.nullsLast(Comparator.reverseOrder())));
			SalesPrice bestPrice = prices.get(0);
			log.debug("Found best SalesPrice for item {}: price={}, type={}, code={}", itemNo, bestPrice.getUnitPrice(),
					bestPrice.getSalesType(), bestPrice.getSalesCode());
			return bestPrice;
		}

		log.debug("No SalesPrice found for item {}", itemNo);
		return null;
	}

	/**
	 * Returns the price including VAT for comparison (same basis for all rows). If
	 * price is VAT-inclusive, returns unit_price; otherwise unit_price * (1 +
	 * VAT%).
	 */
	private double getComparablePriceIncludingVat(SalesPrice sp, Item item) {
		Double unitPrice = sp.getUnitPrice();
		if (unitPrice == null) {
			return Double.MAX_VALUE;
		}
		if (Boolean.TRUE.equals(sp.getPriceIncludesVat())) {
			return unitPrice;
		}
		double vatRate = (item != null && item.getDefaultVAT() != null && item.getDefaultVAT() > 0)
				? item.getDefaultVAT() / 100.0
				: 0.0;
		return unitPrice * (1.0 + vatRate);
	}

	/**
	 * Find SalesDiscount using best-value selection: finds all matching records and
	 * returns highest discount No priority - all matching types (ITEM_DISC_GROUP
	 * and ITEM) and sales types are considered equally
	 * 
	 * @param item                 The item
	 * @param customer             The customer (can be null)
	 * @param responsibilityCenter The responsibility center (ignored)
	 * @return Highest discount percentage if found, null otherwise
	 */
	private Double findSalesDiscount(Item item, Customer customer, String responsibilityCenter) {
		if (item == null) {
			return null;
		}

		LocalDate currentDate = LocalDate.now();

		// Get customer info (can be null) - normalize empty strings to null
		String customerDiscGroup = (customer != null && StringUtils.hasText(customer.getCustomerDiscGroup()))
				? customer.getCustomerDiscGroup()
				: null;
		String customerCode = (customer != null && StringUtils.hasText(customer.getCustomerCode()))
				? customer.getCustomerCode()
				: null;

		Double bestDiscount = null;

		// Try ITEM_DISC_GROUP type
		if (StringUtils.hasText(item.getItemDiscGroup())) {
			List<SalesDiscount> discounts = salesDiscountRepository.findAllMatchingDiscounts(
					SalesDiscountType.ITEM_DISC_GROUP, item.getItemDiscGroup(),
					SalesDiscountSalesType.CUSTOMER_DISC_GROUP, customerDiscGroup, SalesDiscountSalesType.CUSTOMER,
					customerCode, SalesDiscountSalesType.ALL_CUSTOMERS, currentDate);

			if (!discounts.isEmpty()) {
				Double discount = discounts.get(0).getLineDiscount(); // First result is highest (sorted DESC)
				if (bestDiscount == null || (discount != null && discount > bestDiscount)) {
					bestDiscount = discount;
					log.debug("Found SalesDiscount for item {} with Item Disc. Group {}: {}%", item.getItemCode(),
							item.getItemDiscGroup(), discount);
				}
			}
		}

		// Try ITEM type
		if (StringUtils.hasText(item.getItemCode())) {
			List<SalesDiscount> discounts = salesDiscountRepository.findAllMatchingDiscounts(SalesDiscountType.ITEM,
					item.getItemCode(), SalesDiscountSalesType.CUSTOMER_DISC_GROUP, customerDiscGroup,
					SalesDiscountSalesType.CUSTOMER, customerCode, SalesDiscountSalesType.ALL_CUSTOMERS, currentDate);

			if (!discounts.isEmpty()) {
				Double discount = discounts.get(0).getLineDiscount(); // First result is highest (sorted DESC)
				if (bestDiscount == null || (discount != null && discount > bestDiscount)) {
					bestDiscount = discount;
					log.debug("Found SalesDiscount for item {}: {}%", item.getItemCode(), discount);
				}
			}
		}

		if (bestDiscount == null) {
			log.debug("No SalesDiscount found for item {}", item.getItemCode());
		}

		return bestDiscount;
	}

	/**
	 * Check if date is valid (current date is between start and end dates) Handles
	 * null endDate or "0001-01-01" as always valid
	 */
	@SuppressWarnings("unused")
	private boolean isDateValid(LocalDate startDate, LocalDate endDate) {
		LocalDate currentDate = LocalDate.now();
		if (startDate != null && startDate.isAfter(currentDate)) {
			return false;
		}
		if (endDate != null && !endDate.equals(LocalDate.of(1, 1, 1)) && endDate.isBefore(currentDate)) {
			return false;
		}
		return true;
	}
}
