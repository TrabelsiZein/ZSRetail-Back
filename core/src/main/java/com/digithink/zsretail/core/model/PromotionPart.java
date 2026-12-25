package com.digithink.zsretail.core.model;

import javax.persistence.Column;
import javax.persistence.Embeddable;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;

import com.digithink.zsretail.core.model.enumeration.PromotionPartLevel;
import com.digithink.zsretail.core.model.enumeration.PromotionPartRole;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.12.0, the linked offers (docs/modules/promotion.md, "Linked offers"): one row of a part of the offer
 * ({@link Promotion#getParts()}, table promotion_part): the part (the articles to buy, the articles of the gift), a level and
 * the business code of that level. By codes only, never an id: the row travels to the stores as it is.
 */
@Embeddable
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PromotionPart {

	@Enumerated(EnumType.STRING)
	@Column(name = "part", nullable = false, length = 10)
	private PromotionPartRole part;

	@Enumerated(EnumType.STRING)
	@Column(name = "target_level", nullable = false, length = 30)
	private PromotionPartLevel level;

	@Column(name = "code", nullable = false)
	private String code;
}
