package com.digithink.zsretail.core.convention.dto;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.6.0, conventions step 5 (docs/modules/conventions.md, "The Relevé"): one row of a convention's statement for a
 * period: a card (by card), or a store (the head office's view by store, part B3). Net of the returns. Money TTC, to the
 * millime. {@code memberNumber} in place of the card for a convention without cards (C7, not built); the store fields
 * only in the head office's view by store. Fields only when set.
 */
@Data
@NoArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ConventionStatementRowDTO {

	private Long cardId;
	private String cardNumber;
	private String memberNumber;
	private String holderName;
	private Long storeId;
	private String storeCode;
	private String storeName;
	/** The limits' uses: the tickets with convention_use 1 (a full return gives the use back). */
	private long tickets;
	private BigDecimal publicAmount = BigDecimal.ZERO;
	private BigDecimal paidAmount = BigDecimal.ZERO;
	private BigDecimal discountAmount = BigDecimal.ZERO;
	/**
	 * Part B3, a head office: the tickets counted with no figures (a card ticket copied from a store build before step 5
	 * B2: its use counts, its amounts add 0); only when there are some.
	 */
	private Long ticketsWithoutFigures;
}
