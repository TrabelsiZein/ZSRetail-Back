package com.digithink.zsretail.core.convention.service;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.convention.ConventionPaymentMethods;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;

/**
 * 3.12.0 (ZEN): the conventions keep the codes of the payment methods they accept; when a method's code changes, they follow
 * in the same transaction, or a convention would refuse the method. The module on or off: the rows exist either way.
 * 3.14.0: a head office may keep the old code beside the new one, for its stores that manage their own methods.
 */
@Component
public class ConventionMethodCodes {

	private final ConventionRepository conventions;
	private final Supplier<ConventionHeadOfficeHooks> headOffice;

	@Autowired
	public ConventionMethodCodes(ConventionRepository conventions, ObjectProvider<ConventionHeadOfficeHooks> headOffice) {
		this(conventions, ConventionHeadOfficeHooks.lookup(headOffice));
	}

	public ConventionMethodCodes(ConventionRepository conventions, Supplier<ConventionHeadOfficeHooks> headOffice) {
		this.conventions = conventions;
		this.headOffice = headOffice;
	}

	/** How many conventions name one of these codes. */
	public int naming(Collection<String> codes) {
		Set<String> keys = keys(codes);
		return keys.isEmpty() ? 0 : conventions.findAccepting(keys).size();
	}

	/**
	 * Each old code replaced by its new one, all at once (two codes exchanged stay right), in the caller's transaction.
	 * {@code codesOfTheList}: every code after the change. A convention received from the head office is decided there and
	 * comes with its own copy: only a code that no longer exists is replaced in it, never one of two exchanged codes, which
	 * its copy may already carry. Returns the number of conventions changed.
	 */
	public int follow(Map<String, String> oldToNew, Collection<String> codesOfTheList, String user) {
		return follow(oldToNew, codesOfTheList, user, false);
	}

	/**
	 * 3.14.0. {@code oldKept}: the old code stays beside the new one, for the stores that still have it. Never a code that is a
	 * method's after the change: it would accept that other method.
	 */
	public int follow(Map<String, String> oldToNew, Collection<String> codesOfTheList, String user, boolean oldKept) {
		Map<String, String> renamed = new HashMap<>();
		oldToNew.forEach((from, to) -> {
			if (ConventionPaymentMethods.key(from) != null && !Objects.equals(from, to)) {
				renamed.put(ConventionPaymentMethods.key(from), to);
			}
		});
		if (renamed.isEmpty()) {
			return 0;
		}
		Set<String> existing = keys(codesOfTheList);
		int changed = 0;
		for (Convention convention : conventions.findAccepting(renamed.keySet())) {
			boolean received = convention.getOrigin() == RecordOrigin.HEAD_OFFICE;
			List<String> before = ConventionPaymentMethods.sorted(convention.getAcceptedPaymentMethodCodes());
			List<String> after = ConventionPaymentMethods.normalise(before.stream().flatMap(code -> {
				String key = ConventionPaymentMethods.key(code);
				if (!renamed.containsKey(key) || received && existing.contains(key)) {
					return Stream.of(code);
				}
				return oldKept && !existing.contains(key) ? Stream.of(renamed.get(key), code) : Stream.of(renamed.get(key));
			}).collect(Collectors.toList()));
			if (after.equals(before)) {
				continue;
			}
			convention.getAcceptedPaymentMethodCodes().clear(); // the managed collection kept (Hibernate's own set)
			convention.getAcceptedPaymentMethodCodes().addAll(after);
			convention.setUpdatedAt(LocalDateTime.now());
			convention.setUpdatedBy(user);
			conventions.save(convention);
			ConventionHeadOfficeHooks hooks = headOffice.get();
			if (hooks != null) {
				hooks.conventionChanged(convention.getCode()); // its stores receive it
			}
			changed++;
		}
		return changed;
	}

	private static Set<String> keys(Collection<String> codes) {
		return codes.stream().map(ConventionPaymentMethods::key).filter(Objects::nonNull)
				.collect(Collectors.toCollection(HashSet::new));
	}
}
