package com.digithink.zsretail.core.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.8.0, loyalty member levels F2: the members of one level, in {@code GET /loyalty/members} ({@code levelCounts}).
 * {@code name} null: the members without a level; {@code inList} false: a name no longer in the active programme's
 * list (members not reclassified yet).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LoyaltyLevelCountDTO {
	private String name;
	private long count;
	private boolean inList;
}
