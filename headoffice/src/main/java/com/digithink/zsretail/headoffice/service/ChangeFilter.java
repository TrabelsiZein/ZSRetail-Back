package com.digithink.zsretail.headoffice.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import javax.persistence.criteria.Predicate;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import lombok.Data;

/**
 * 3.13.0: the filters of a history of changes of a headoffice (its payment methods, its sellers, the users and roles of its stores), as
 * the parameters of GET .../history give them: {@code from} and {@code to} (days, yyyy-MM-dd, both included), {@code action} (one action
 * of the history), {@code by} (who did it, the name as the history has it), {@code text} (a part of the code or of the name, any case)
 * and {@code kind} (a group of actions the history names, the users' USER and ROLE). Absent or blank: no filter; a day that cannot be
 * read is no filter either. An action or a kind the history does not know: no row. The three change tables have the same three
 * columns (changedAt, changedBy, action); the searched ones are named by each history.
 */
@Data
public class ChangeFilter {

	/** The largest page a history gives. */
	public static final int MAX_PAGE = 200;

	private String from;
	private String to;
	private String action;
	private String by;
	private String text;
	private String kind;

	/** The page asked, the last change first; the size between 1 and {@link #MAX_PAGE}. */
	public static Pageable page(int page, int size) {
		return PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, MAX_PAGE)), Sort.by(Sort.Direction.DESC, "id"));
	}

	/** Who appears in a history, for the filter's list: no blank name. */
	public static List<String> people(List<String> names) {
		return names.stream().filter(name -> name != null && !name.trim().isEmpty()).collect(Collectors.toList());
	}

	/**
	 * @param actions  the actions of this history
	 * @param kinds    its groups of actions, by their name in the address (none: an empty map)
	 * @param searched the attributes the text is looked for in
	 */
	public <T, A extends Enum<A>> Specification<T> spec(Class<A> actions, Map<String, ? extends Collection<A>> kinds, String... searched) {
		return (root, query, cb) -> {
			List<Predicate> all = new ArrayList<>();
			LocalDate first = day(from);
			LocalDate last = day(to);
			if (first != null) {
				all.add(cb.greaterThanOrEqualTo(root.<LocalDateTime>get("changedAt"), first.atStartOfDay()));
			}
			if (last != null) {
				all.add(cb.lessThan(root.<LocalDateTime>get("changedAt"), last.plusDays(1).atStartOfDay()));
			}
			if (!blank(action)) {
				A asked = Arrays.stream(actions.getEnumConstants()).filter(one -> one.name().equals(action.trim())).findFirst().orElse(null);
				all.add(asked == null ? cb.disjunction() : cb.equal(root.get("action"), asked));
			}
			if (!blank(kind)) {
				Collection<A> group = kinds.get(kind.trim());
				all.add(group == null || group.isEmpty() ? cb.disjunction() : root.get("action").in(group));
			}
			if (!blank(by)) {
				all.add(cb.equal(root.get("changedBy"), by.trim()));
			}
			if (!blank(text)) {
				String like = "%" + escape(text.trim().toLowerCase(Locale.ROOT)) + "%";
				all.add(cb.or(Arrays.stream(searched).map(field -> cb.like(cb.lower(root.<String>get(field)), like, '\\'))
						.toArray(Predicate[]::new)));
			}
			return cb.and(all.toArray(new Predicate[0]));
		};
	}

	private static boolean blank(String value) {
		return value == null || value.trim().isEmpty();
	}

	private static LocalDate day(String value) {
		if (blank(value)) {
			return null;
		}
		try {
			return LocalDate.parse(value.trim());
		} catch (DateTimeParseException e) {
			return null;
		}
	}

	/** The text as it is: its % and _ are letters, not jokers. */
	private static String escape(String text) {
		return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
	}
}
