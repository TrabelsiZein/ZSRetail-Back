package com.digithink.zsretail.headoffice.service;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.data.domain.Pageable;
import org.springframework.transaction.support.TransactionOperations;

import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.headoffice.model.HoDownChange;
import com.digithink.zsretail.headoffice.model.HoDownSequence;
import com.digithink.zsretail.headoffice.repository.HoDownChangeRepository;
import com.digithink.zsretail.headoffice.repository.HoDownSequenceRepository;

/**
 * Test support (task 3.3): ho_down_change and ho_down_sequence in memory, applying the rules of the JPQL queries, and a
 * real {@link CopiesDownFeed} over them.
 */
public final class InMemoryDownTables {

	final List<HoDownChange> changes = new ArrayList<>();
	final Map<DataDomain, Long> sequences = new EnumMap<>(DataDomain.class);

	/** 3.6.0, conventions step 6: every update of a domain's sequence (increment, incrementBy), counted. */
	int sequenceUpdates;

	public CopiesDownFeed feed(List<DownDomainProvider> providers) {
		return new CopiesDownFeed(changeRepository(), sequenceRepository(), providers,
				TransactionOperations.withoutTransaction(), TransactionOperations.withoutTransaction());
	}

	HoDownChangeRepository changeRepository() {
		return proxy(HoDownChangeRepository.class, (method, args) -> {
			switch (method) {
				case "findByDomainAndRecordCodeAndStoreId":
					return changes.stream().filter(c -> c.getDomain() == args[0] && c.getRecordCode().equals(args[1])
							&& Objects.equals(c.getStoreId(), args[2])).findFirst();
				case "findByDomainAndRecordCodeAndStoreIdIsNull":
					return changes.stream().filter(c -> c.getDomain() == args[0] && c.getRecordCode().equals(args[1])
							&& c.getStoreId() == null).findFirst();
				case "save":
					HoDownChange change = (HoDownChange) args[0];
					if (changes.stream().noneMatch(c -> c == change)) {
						changes.add(change);
					}
					return change;
				case "saveAll":
					for (Object o : (Iterable<?>) args[0]) {
						if (changes.stream().noneMatch(c -> c == o)) { // a row already there is updated in place
							changes.add((HoDownChange) o);
						}
					}
					return args[0];
				case "findByDomainAndStoreIdAndRecordCodeIn": // stock points: the bulk recording
					return changes.stream().filter(c -> c.getDomain() == args[0] && Objects.equals(c.getStoreId(), args[1])
							&& ((java.util.Collection<?>) args[2]).contains(c.getRecordCode())).collect(Collectors.toList());
				case "findChanged": // 3.7.0 step 2c: the rows in the order of their numbers (HoDownChangeRepository.CHANGED)
					return changedRows(changes, args);
				case "findLastVersionForStore": // 3.7.0, exchange 3f: the last change of the domain for this store alone
					return changes.stream().filter(c -> c.getDomain() == args[0] && Objects.equals(c.getStoreId(), args[1]))
							.map(HoDownChange::getChangeVersion).max(Long::compare).orElse(null);
				case "findCodes":
					return changes.stream().filter(c -> c.getDomain() == args[0]).map(HoDownChange::getRecordCode)
							.distinct().collect(Collectors.toList());
				default:
					throw new UnsupportedOperationException(method);
			}
		});
	}

	HoDownSequenceRepository sequenceRepository() {
		return proxy(HoDownSequenceRepository.class, (method, args) -> {
			switch (method) {
				case "increment":
					sequenceUpdates++;
					if (!sequences.containsKey(args[0])) {
						return 0;
					}
					sequences.merge((DataDomain) args[0], 1L, Long::sum);
					return 1;
				case "incrementBy":
					sequenceUpdates++;
					if (!sequences.containsKey(args[0])) {
						return 0;
					}
					sequences.merge((DataDomain) args[0], (Long) args[1], Long::sum);
					return 1;
				case "lastVersion":
					Long value = sequences.get(args[0]);
					return value == null ? new ArrayList<>() : new ArrayList<>(Collections.singletonList(value));
				case "save":
					HoDownSequence sequence = (HoDownSequence) args[0];
					sequences.put(sequence.getDomain(), sequence.getLastVersion());
					return sequence;
				default:
					throw new UnsupportedOperationException(method);
			}
		});
	}

	interface Handler {
		Object handle(String method, Object[] args);
	}

	/**
	 * findChanged as HoDownChangeRepository.CHANGED answers it (3.7.0 step 2c): [code, number] of each row of the domain
	 * for the store (its own and the every-store rows) after args[2] and up to args[3], by number, store (every-store
	 * first) then code, at most the page's size.
	 */
	static List<Object[]> changedRows(List<HoDownChange> changes, Object[] args) {
		long storeId = (Long) args[1];
		long after = (Long) args[2];
		long upTo = (Long) args[3];
		return changes.stream()
				.filter(c -> c.getDomain() == args[0] && (c.getStoreId() == null || c.getStoreId() == storeId)
						&& c.getChangeVersion() > after && c.getChangeVersion() <= upTo)
				.sorted(Comparator.comparingLong(HoDownChange::getChangeVersion)
						.thenComparing(HoDownChange::getStoreId, Comparator.nullsFirst(Comparator.naturalOrder()))
						.thenComparing(HoDownChange::getRecordCode))
				.limit(((Pageable) args[4]).getPageSize())
				.map(c -> new Object[] { c.getRecordCode(), c.getChangeVersion() }).collect(Collectors.toList());
	}

	@SuppressWarnings("unchecked")
	static <T> T proxy(Class<T> type, Handler handler) {
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) -> {
			switch (method.getName()) {
				case "hashCode": return System.identityHashCode(proxy);
				case "equals": return proxy == args[0];
				case "toString": return type.getSimpleName() + "Stub";
				default: return handler.handle(method.getName(), args == null ? new Object[0] : args);
			}
		});
	}
}
