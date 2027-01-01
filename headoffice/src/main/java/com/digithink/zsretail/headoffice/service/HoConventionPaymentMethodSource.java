package com.digithink.zsretail.headoffice.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.service.ConventionPaymentMethodSource;
import com.digithink.zsretail.headoffice.paymentmethod.PaymentMethodStores;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

/**
 * 3.6.0 (ZEN): the payment methods' codes of the stores' ticket copies (ho_ticket_payment), each with its latest name,
 * for the head office's convention form (docs/modules/conventions.md, "Accepted payment methods"). Only with the
 * conventions on.
 * <p>
 * Cost: ZEN's head office holds 3.4M payment copies and a handful of codes, so no GROUP BY over the table. The distinct
 * codes are walked on ix_ho_ticket_payment_method (payment_method_code; its key ends with the primary key): the first
 * code, then the next one above it, one seek each; a code's latest name is the row of the highest id of that code, one
 * more seek. About two seeks per code. The parameter cast to the column's varchar (an nvarchar parameter against a
 * varchar column is a conversion, and a scan).
 */
@Service
@ConditionalOnInstallation(Installation.CONVENTION)
public class HoConventionPaymentMethodSource implements ConventionPaymentMethodSource {

	/** Codes walked at most (a guard: a network has a few dozen methods at most). */
	static final int MAX_CODES = 500;

	static final String FIRST_CODE = "select top 1 payment_method_code from ho_ticket_payment"
			+ " where payment_method_code is not null order by payment_method_code";
	static final String NEXT_CODE = "select top 1 payment_method_code from ho_ticket_payment"
			+ " where payment_method_code > cast(? as varchar(255)) order by payment_method_code";
	static final String LATEST_NAME = "select top 1 payment_method_name from ho_ticket_payment"
			+ " where payment_method_code = cast(? as varchar(255)) order by id desc";

	private final JdbcTemplate jdbc;
	private final StoreRepository stores;

	@Autowired
	public HoConventionPaymentMethodSource(JdbcTemplate jdbc, StoreRepository stores) {
		this.jdbc = jdbc;
		this.stores = stores;
	}

	@Override
	public boolean storesWithOwnMethods() {
		return stores.findAll().stream().anyMatch(PaymentMethodStores::managesItsOwn);
	}

	@Override
	public Map<String, String> codesUsedInStores() {
		return codesUsed(jdbc);
	}

	/** The walk, without the conventions too (3.12.0, the payment methods of the stores: HoReceivedPaymentCodes). */
	public static Map<String, String> codesUsed(JdbcTemplate jdbc) {
		Map<String, String> found = new LinkedHashMap<>();
		String code = first(jdbc.queryForList(FIRST_CODE, String.class));
		while (code != null && found.size() < MAX_CODES) {
			if (!code.trim().isEmpty()) {
				found.put(code, first(jdbc.queryForList(LATEST_NAME, String.class, code)));
			}
			code = first(jdbc.queryForList(NEXT_CODE, String.class, code));
		}
		return found;
	}

	private static String first(List<String> rows) {
		return rows.isEmpty() ? null : rows.get(0);
	}
}
