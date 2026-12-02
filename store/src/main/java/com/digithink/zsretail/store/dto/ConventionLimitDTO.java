package com.digithink.zsretail.store.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.6.0, conventions limits L2: where a card stands against its convention's configured limits, in a price answer
 * (POST /price-calculate, the cart pass, GET /conventions/till-card). Only for a card whose convention has a limit
 * (a card without one answers as before: no field). Each field only when set.
 * <ul>
 * <li>{@code code}: null while the card is within its limits; a limit reached ({@link #USES_PER_DAY_REACHED},
 * {@link #USES_PER_MONTH_REACHED}, {@link #AMOUNT_PER_MONTH_REACHED}: the ticket priced public, the card kept on it);
 * or {@link #AMOUNT_CAPPED} (the cart pass: less left this month than the convention would give, the convention
 * lines and a reserved ticket discount given the share {@code share} of their benefit).</li>
 * <li>The configured maxima (null: no such limit), the card's counts (this store's tickets; N2, at a store whose promotions are the head office's,
 * plus the other stores' figures kept from the head office, {@code network}) and what is left of the
 * amount ({@code remaining}, TTC; null without an amount limit). {@code share}: g, only with {@code AMOUNT_CAPPED}.</li>
 * </ul>
 */
@Data
@NoArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ConventionLimitDTO {

	public static final String USES_PER_DAY_REACHED = "USES_PER_DAY_REACHED";
	public static final String USES_PER_MONTH_REACHED = "USES_PER_MONTH_REACHED";
	public static final String AMOUNT_PER_MONTH_REACHED = "AMOUNT_PER_MONTH_REACHED";
	public static final String AMOUNT_CAPPED = "AMOUNT_CAPPED";
	/**
	 * 3.6.0, part S1: the store's "online only" switch is on and the head office gave no current answer on the card: the
	 * ticket priced public as for a limit reached (after the limits reached themselves: those come first).
	 */
	public static final String HEAD_OFFICE_UNREACHABLE = "HEAD_OFFICE_UNREACHABLE";

	private String code;
	private Integer maxUsesPerDay;
	private Integer maxUsesPerMonth;
	private Double maxAmountPerMonth;
	private Long usesToday;
	private Long usesThisMonth;
	private Double amountThisMonth;
	private Double remaining;
	private Double share;
	/** 3.6.0, N2: the other stores' part of the counts, as the store keeps it; null at a store asking nobody. */
	private ConventionNetworkDTO network;

	/** A limit is reached: the ticket is priced public. */
	public boolean reached() {
		return USES_PER_DAY_REACHED.equals(code) || USES_PER_MONTH_REACHED.equals(code)
				|| AMOUNT_PER_MONTH_REACHED.equals(code) || HEAD_OFFICE_UNREACHABLE.equals(code);
	}
}
