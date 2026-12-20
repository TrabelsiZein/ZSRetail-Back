package com.digithink.zsretail.core.dto;

import java.util.Set;

import org.springframework.beans.BeanUtils;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.fasterxml.jackson.annotation.JsonIgnore;

/**
 * 3.10.0 (ZEN): a promotion on a group of items as the list sends it: every value, but how many items and ERP item numbers
 * the group holds (groupCount) in place of them: 2,000 items were 2 MB. Built to be read only, never saved; the whole
 * promotion is GET /promotion/{id}.
 */
public class PromotionListLine extends Promotion {

	private final long groupCount;

	public PromotionListLine(Promotion promotion, long groupCount) {
		BeanUtils.copyProperties(promotion, this, "groupItems", "groupNavItemNos"); // not even read: LAZY
		this.groupCount = groupCount;
	}

	public long getGroupCount() {
		return groupCount;
	}

	@Override
	@JsonIgnore
	public Set<Item> getGroupItems() {
		return super.getGroupItems();
	}

	@Override
	@JsonIgnore
	public Set<String> getGroupNavItemNos() {
		return super.getGroupNavItemNos();
	}
}
