package com.digithink.zsretail.core.support;

import java.lang.reflect.Field;
import java.util.List;

import javax.persistence.EntityManager;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import com.digithink.zsretail.core.repository.ItemCatalogueQuery;

/** The items list's real query over a test's session (H2: its portable SQL). */
public final class Catalogue {

	private Catalogue() {
	}

	/** Hibernate's Session is the EntityManager. */
	public static ItemCatalogueQuery query(EntityManager session) {
		ItemCatalogueQuery query = new ItemCatalogueQuery();
		query.portable = true;
		try {
			Field field = ItemCatalogueQuery.class.getDeclaredField("entityManager");
			field.setAccessible(true);
			field.set(query, session);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
		return query;
	}

	/** Every line of a criteria, after checking their count: the one read with them and the one of a page beyond the last. */
	public static List<Object[]> lines(EntityManager session, ItemCatalogueQuery.Criteria criteria) {
		ItemCatalogueQuery query = query(session);
		Page<Object[]> page = query.lines(criteria, PageRequest.of(0, 1000));
		long beyond = query.lines(criteria, PageRequest.of(1, 1000)).getTotalElements();
		if (page.getTotalElements() != page.getContent().size() || beyond != page.getTotalElements()) {
			throw new AssertionError(page.getContent().size() + " lines, counted " + page.getTotalElements() + " and " + beyond);
		}
		return page.getContent();
	}
}
