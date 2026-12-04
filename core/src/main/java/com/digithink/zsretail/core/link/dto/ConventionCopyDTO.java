package com.digithink.zsretail.core.link.dto;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.digithink.zsretail.core.convention.ConventionPaymentMethods;
import com.digithink.zsretail.core.convention.enumeration.ConventionRecognition;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.6.0, conventions step 6, part D1 (docs/roadmap/conventions.md, "Step 6"): a convention as it travels down to the
 * stores whose promotions are the head office's (copies down of the CONVENTIONS domain, record code
 * CONV:&lt;code&gt;, every store), by its code, never a database id. Its cards travel as their own records
 * ({@link ConventionCardCopyDTO}). Not copied: the generation counter (last_card_seq, the head office's own), the origin
 * (the store sets HEAD_OFFICE) and the audit columns. Two conventions with equal copies are the same convention.
 */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ConventionCopyDTO {

	public static final String KIND = "CONVENTION";
	public static final String CODE_PREFIX = "CONV:";

	/** Always CONVENTION: tells the store which record of the CONVENTIONS domain this is. */
	private String kind = KIND;

	private String code;
	private String name;
	private String organisation;
	private LocalDate startDate;
	private LocalDate endDate;
	private ConventionStatus status;
	private ConventionRecognition recognition;
	private Integer maxUsesPerDay;
	private Integer maxUsesPerMonth;
	private Double maxAmountPerMonth;
	/** Null: the code is the prefix. Shown on the store's read-only page; a store never generates. */
	private String cardPrefix;
	private Integer cardDigits;
	/**
	 * 3.6.0 (ZEN): the accepted payment methods' codes, sorted (ConventionPaymentMethods); empty: every method. A copy of
	 * before has none: empty, as the store reads it.
	 */
	private List<String> acceptedPaymentMethodCodes = new ArrayList<>();

	/** The record code of a convention in the CONVENTIONS copies down. */
	public static String recordCode(String code) {
		return CODE_PREFIX + code;
	}

	public static ConventionCopyDTO of(Convention convention) {
		ConventionCopyDTO copy = new ConventionCopyDTO();
		copy.code = convention.getCode();
		copy.name = convention.getName();
		copy.organisation = convention.getOrganisation();
		copy.startDate = convention.getStartDate();
		copy.endDate = convention.getEndDate();
		copy.status = convention.getStatus();
		copy.recognition = convention.getRecognition();
		copy.maxUsesPerDay = convention.getMaxUsesPerDay();
		copy.maxUsesPerMonth = convention.getMaxUsesPerMonth();
		copy.maxAmountPerMonth = convention.getMaxAmountPerMonth();
		copy.cardPrefix = convention.getCardPrefix();
		copy.cardDigits = convention.getCardDigits();
		copy.acceptedPaymentMethodCodes = ConventionPaymentMethods.sorted(convention.getAcceptedPaymentMethodCodes());
		return copy;
	}
}
