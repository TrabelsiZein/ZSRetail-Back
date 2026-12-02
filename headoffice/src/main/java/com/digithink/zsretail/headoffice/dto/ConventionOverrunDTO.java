package com.digithink.zsretail.headoffice.dto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.6.0, conventions step 6, part R1: one overrun, a card over one limit of its convention in one period (the day for
 * USES_PER_DAY, the month for USES_PER_MONTH and AMOUNT_PER_MONTH), judged with today's limit. {@code max} the limit,
 * {@code actual} the network's figure, {@code over} the excess (uses, or TTC to the millime); {@code stores} each store's
 * part of the real figure in the period (its uses and amount; a return counts at the store that made it, so a part may
 * be negative). {@code day} only for USES_PER_DAY; {@code holderName} when the card has one.
 */
@Data
@NoArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ConventionOverrunDTO {

	private Long conventionId;
	private String conventionCode;
	private String conventionName;
	private String cardNumber;
	private String holderName;
	/** USES_PER_DAY, USES_PER_MONTH or AMOUNT_PER_MONTH. */
	private String limit;
	/** yyyy-MM. */
	private String month;
	/** yyyy-MM-dd, USES_PER_DAY only. */
	private String day;
	private BigDecimal max;
	private BigDecimal actual;
	private BigDecimal over;
	private List<StorePart> stores = new ArrayList<>();

	/** A store's part of the row's real figure in its period. */
	@Data
	@NoArgsConstructor
	public static class StorePart {
		private Long storeId;
		private String code;
		private String name;
		private long uses;
		private BigDecimal amount;
	}
}
