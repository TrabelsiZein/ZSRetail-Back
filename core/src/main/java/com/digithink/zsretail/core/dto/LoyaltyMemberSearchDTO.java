package com.digithink.zsretail.core.dto;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.7.0 (loyalty members step 1): the answer of the POS member search (GET /loyalty/member/search). members: at most
 * {@code limit} active members; truncated: more members hold the text (the till says the list is cut, the cashier types
 * more); exactCard: the text is the card number of the one member answered, typed whole or scanned (the till selects it
 * on Enter). Before 3.7.0 the answer was the list alone, every member found.
 */
@Data
@NoArgsConstructor
public class LoyaltyMemberSearchDTO {

	private List<LoyaltyMemberDTO> members = new ArrayList<>();
	private boolean truncated;
	private boolean exactCard;
	private int limit;

	public static LoyaltyMemberSearchDTO found(List<LoyaltyMemberDTO> members, boolean truncated, int limit) {
		LoyaltyMemberSearchDTO answer = new LoyaltyMemberSearchDTO();
		answer.setMembers(new ArrayList<>(members));
		answer.setTruncated(truncated);
		answer.setLimit(limit);
		return answer;
	}

	public static LoyaltyMemberSearchDTO card(LoyaltyMemberDTO member, int limit) {
		LoyaltyMemberSearchDTO answer = found(Collections.singletonList(member), false, limit);
		answer.setExactCard(true);
		return answer;
	}

	public static LoyaltyMemberSearchDTO none(int limit) {
		return found(Collections.emptyList(), false, limit);
	}
}
