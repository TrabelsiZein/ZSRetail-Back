package com.digithink.zsretail.store.service;

import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.repository.LoyaltyMemberRepository;
import com.digithink.zsretail.core.service.LoyaltyLevels;
import com.digithink.zsretail.core.service.LoyaltyService;
import com.digithink.zsretail.core.service.PromotionMemberRule;

/**
 * 3.10.0, promotions for loyalty members, step B3 (docs/modules/promotion.md, "For loyalty members"): which promotions a
 * ticket's loyalty member may have. The member and its level are read here from its id, never taken from the till. A
 * member counts when the loyalty is on (LOYALTY_ENABLED) and it is active. A promotion for every member matches it; one
 * that names levels matches only when the member's level key (LoyaltyLevels.keyHeld) is one of them: a level deleted
 * since, or the programme's levels switched off, matches nobody.
 */
@Component
public class MemberPromotions {

	private final Function<Long, LoyaltyMember> members;
	private final Supplier<LoyaltyProgram> program;
	private final BooleanSupplier loyaltyEnabled;

	@Autowired
	public MemberPromotions(LoyaltyMemberRepository members, LoyaltyService loyalty) {
		this(id -> members.findById(id).orElse(null), () -> loyalty.getActiveProgram().orElse(null),
				loyalty::isLoyaltyEnabled);
	}

	/** Tests: the member by its id, the current programme and the loyalty switch given. */
	MemberPromotions(Function<Long, LoyaltyMember> members, Supplier<LoyaltyProgram> program,
			BooleanSupplier loyaltyEnabled) {
		this.members = members;
		this.program = program;
		this.loyaltyEnabled = loyaltyEnabled;
	}

	/** The ticket's member as the promotions see it; null: none (no id, loyalty off, unknown, inactive). */
	public Holder holderOf(Long loyaltyMemberId) {
		return lookup(loyaltyMemberId).holder;
	}

	/** Step B4: the same, with why there is none (the refusal of a ticket's member price and its event). */
	public Lookup lookup(Long loyaltyMemberId) {
		if (loyaltyMemberId == null) {
			return new Lookup(null, null, Refusal.NO_MEMBER);
		}
		if (!loyaltyEnabled.getAsBoolean()) {
			return new Lookup(null, null, Refusal.LOYALTY_OFF);
		}
		LoyaltyMember member = members.apply(loyaltyMemberId);
		if (member == null) {
			return new Lookup(null, null, Refusal.MEMBER_GONE);
		}
		if (!Boolean.TRUE.equals(member.getActive())) {
			return new Lookup(member, null, Refusal.MEMBER_INACTIVE);
		}
		return new Lookup(member,
				new Holder(LoyaltyLevels.keyHeld(program.get(), member.getLevelName(), member.getLoyaltyPoints())), null);
	}

	/** Why a ticket may not have a promotion for members. */
	public enum Refusal {
		NO_MEMBER, LOYALTY_OFF, MEMBER_GONE, MEMBER_INACTIVE, LEVEL
	}

	/** A member id read: the member, its holder when it counts, else why it does not. */
	public static final class Lookup {

		/** Null: none, not read (loyalty off) or gone. */
		public final LoyaltyMember member;
		private final Holder holder;
		private final Refusal refusal;

		Lookup(LoyaltyMember member, Holder holder, Refusal refusal) {
			this.member = member;
			this.holder = holder;
			this.refusal = refusal;
		}

		/** Why the ticket may not have this promotion for members; null: it may. */
		public Refusal refusalOf(Promotion promotion) {
			return holder == null ? refusal : holder.matches(promotion) ? null : Refusal.LEVEL;
		}
	}

	/** An active member, by the key of its level (null: none). */
	public static final class Holder {

		private final String levelKey;

		Holder(String levelKey) {
			this.levelKey = levelKey;
		}

		/** The promotion is for members, and for this one's level when it names some. */
		public boolean matches(Promotion promotion) {
			if (!Promotion.isForMembers(promotion)) {
				return false;
			}
			Set<String> keys = PromotionMemberRule.keysOf(promotion);
			return keys.isEmpty() || (levelKey != null && keys.contains(levelKey));
		}
	}
}
