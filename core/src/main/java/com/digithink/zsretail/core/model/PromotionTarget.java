package com.digithink.zsretail.core.model;

import javax.persistence.Column;
import javax.persistence.Embeddable;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;

import com.digithink.zsretail.core.model.enumeration.PromotionScope;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.10.0: one target of a promotion that has several of the same level ({@link Promotion#getTargets()}, table
 * promotion_target): the level, which is the promotion's scope, and the business code of the record of that level, as the
 * items carry it.
 */
@Embeddable
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PromotionTarget {

	@Enumerated(EnumType.STRING)
	@Column(name = "target_level", nullable = false, length = 30)
	private PromotionScope level;

	@Column(name = "code", nullable = false)
	private String code;
}
