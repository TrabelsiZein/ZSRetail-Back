package com.digithink.zsretail.core.repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.persistence.criteria.Predicate;

import org.springframework.data.jpa.domain.Specification;

import com.digithink.zsretail.core.model.LoyaltyMember;

/**
 * 3.8.0, loyalty member levels F2: the Members page's search with a level filter, as a query built from what is asked:
 * the text of {@link LoyaltyMemberRepository#findAllBySearchTerm} (the card, the first name, the last name holding it in
 * any case, the phone holding it), the consent of {@link LoyaltyMemberRepository#findAllBySearchTermAndConsent} when
 * asked, and the level: one level's name (on {@code ix_loyalty_member_level_name}), or no level (null or empty). 3.8.0,
 * F3: and the card's state (active; inactive: false or null), the page's "Actifs / Inactifs" filtered here, not in
 * the page.
 */
public final class LoyaltyMemberSpecs {

	private LoyaltyMemberSpecs() {
	}

	/**
	 * The members of the page. {@code level}: a level's name, used when {@code noLevel} is false; {@code noLevel}: the
	 * members without a level. {@code consent}: null, every member.
	 */
	public static Specification<LoyaltyMember> page(String search, Boolean consent, String level, boolean noLevel) {
		return page(search, consent, level, noLevel, null);
	}

	/** {@link #page(String, Boolean, String, boolean)} and the card's state ({@code active}: null, every card). */
	public static Specification<LoyaltyMember> page(String search, Boolean consent, String level, boolean noLevel,
			Boolean active) {
		return (root, query, cb) -> {
			List<Predicate> where = new ArrayList<>();
			String text = search == null ? "" : search;
			if (!text.isEmpty()) {
				String lower = "%" + text.toLowerCase(Locale.ROOT) + "%";
				where.add(cb.or(cb.like(cb.lower(root.get("cardNumber")), lower),
						cb.like(cb.lower(root.get("firstName")), lower), cb.like(cb.lower(root.get("lastName")), lower),
						cb.like(root.get("phone"), "%" + text + "%")));
			}
			if (consent != null) {
				where.add(cb.equal(root.get("messageConsent"), consent));
			}
			if (Boolean.TRUE.equals(active)) {
				where.add(cb.isTrue(root.get("active")));
			} else if (Boolean.FALSE.equals(active)) {
				where.add(cb.or(cb.isFalse(root.get("active")), cb.isNull(root.get("active"))));
			}
			if (noLevel) {
				where.add(cb.or(cb.isNull(root.get("levelName")), cb.equal(root.get("levelName"), "")));
			} else if (level != null) {
				where.add(cb.equal(root.get("levelName"), level));
			}
			return cb.and(where.toArray(new Predicate[0]));
		};
	}
}
