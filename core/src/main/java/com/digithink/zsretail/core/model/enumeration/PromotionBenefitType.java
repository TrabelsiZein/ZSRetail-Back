package com.digithink.zsretail.core.model.enumeration;

/**
 * Defines the type of benefit a promotion provides
 */
public enum PromotionBenefitType {
	PERCENTAGE_DISCOUNT("Percentage Discount"),
	FIXED_DISCOUNT("Fixed Discount"),
	FREE_QUANTITY("Free Quantity"),
	/**
	 * 3.12.0, topic 3 (docs/modules/promotion.md, "The progressive promotion"): a percentage per piece, by the piece's number
	 * among the pieces the promotion counts (Promotion.progressiveSteps). A store older than 3.12.0 cannot read it: the head
	 * office never sends it one (HoPromotionService.receivesProgressive).
	 */
	PROGRESSIVE_DISCOUNT("Progressive Discount");

	private final String displayName;

	PromotionBenefitType(String displayName) {
		this.displayName = displayName;
	}

	public String getDisplayName() {
		return displayName;
	}

	public static PromotionBenefitType fromString(String value) {
		if (value == null || value.trim().isEmpty()) {
			return null;
		}
		String normalized = value.trim();
		for (PromotionBenefitType type : values()) {
			if (type.name().equalsIgnoreCase(normalized) || type.displayName.equalsIgnoreCase(normalized)) {
				return type;
			}
		}
		return null;
	}
}
