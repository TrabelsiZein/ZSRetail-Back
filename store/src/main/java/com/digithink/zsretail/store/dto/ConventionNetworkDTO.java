package com.digithink.zsretail.store.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.6.0, conventions step 6, part N2: in a {@link ConventionLimitDTO}, what the store keeps of the head office's
 * answers for the card today (ConventionNetworkCounts), at a store whose promotions are the head office's and only once
 * the card window has asked. The limit's counts already include these figures (the store's own count plus the other
 * stores'); this part says where they come from. Each field only when set.
 * <ul>
 * <li>{@code answered}: the last question was answered (S1, "online only", reads it); {@code note}: when it was not,
 * "not answered now, last answer at HH:mm:ss" (or "not answered now, no answer today": own count only).</li>
 * <li>{@code lastAnswerAt}: the store's time of the last answer of the day (ISO, seconds); {@code notFound}: the head
 * office does not know the convention (CONVENTION) or the card (CARD): own count only.</li>
 * <li>The other stores' figures of the last answer, and the statuses at the head office.</li>
 * </ul>
 */
@Data
@NoArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ConventionNetworkDTO {

	private Boolean answered;
	private String note;
	private String lastAnswerAt;
	private String notFound;
	private Long otherStoresUsesToday;
	private Long otherStoresUsesThisMonth;
	private Double otherStoresAmountThisMonth;
	private String cardStatus;
	private String conventionStatus;
}
