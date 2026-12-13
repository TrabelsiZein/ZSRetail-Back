package com.digithink.zsretail.store.service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.service.ForeignVouchers;
import com.digithink.zsretail.store.model.NumberCounter;
import com.digithink.zsretail.store.repository.NumberCounterRepository;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, exchange step 3, part 3b (docs/roadmap/exchange.md): the number of a new return voucher while the store takes
 * part in the vouchers between stores ({@link ForeignVouchers#on()}): {@code VOU-<store code>-<yyyyMM>-<NNNNNN>}, e.g.
 * {@code VOU-STORE-B-202612-000001}. The store code is DEFAULT_LOCATION, the code the head office knows the store by
 * (unique in the network), so the number is unique in the whole network and never one of before (those have no store
 * code). The counter is the store's and the month's (number_counter, series {@code VOU}): its row is updated first, in
 * the return's transaction, and stays locked until the return ends; two returns at the same time wait one for the other
 * and both get their numbers, a return rolled back gives its number back.
 * <p>
 * {@link #next()} answers null when the store does not take part (ReturnHeaderService then numbers the voucher as
 * before, unchanged) and when the store code cannot go in a CODE128 barcode (empty, or other than ASCII letters,
 * digits, {@code - _ .}; a WARN line). On every store linked to a head office (the switch is only there).
 */
@Component
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
@Log4j2
public class VoucherNumbers {

	/** The series of the vouchers in number_counter. */
	public static final String SERIES = "VOU";

	/** A store code that goes in the number and its barcode as it is. */
	static final Pattern STORE_CODE = Pattern.compile("[A-Za-z0-9_.-]{1,50}");

	private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");

	private final NumberCounterRepository counters;
	private final BooleanSupplier takesPart;
	private final Supplier<String> storeCode;
	private final Supplier<LocalDate> today;
	private final Consumer<Runnable> ownTransaction;

	@Autowired
	public VoucherNumbers(NumberCounterRepository counters, ForeignVouchers foreignVouchers, HeadOfficeClient client,
			PlatformTransactionManager transactionManager) {
		this(counters, foreignVouchers::on, client::readStoreCode, LocalDate::now, ownTransaction(transactionManager));
	}

	/** The tests' constructor: the switch, the store code, the day and the separate transaction given. */
	public VoucherNumbers(NumberCounterRepository counters, BooleanSupplier takesPart, Supplier<String> storeCode,
			Supplier<LocalDate> today, Consumer<Runnable> ownTransaction) {
		this.counters = counters;
		this.takesPart = takesPart;
		this.storeCode = storeCode;
		this.today = today;
		this.ownTransaction = ownTransaction;
	}

	private static Consumer<Runnable> ownTransaction(PlatformTransactionManager transactionManager) {
		TransactionTemplate template = new TransactionTemplate(transactionManager);
		template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		return work -> template.executeWithoutResult(status -> work.run());
	}

	/**
	 * The new voucher's number while the store takes part, else null (the caller keeps today's number). Run in the
	 * caller's transaction (the return's), which holds the counter's row until it ends; alone, in its own.
	 */
	@Transactional
	public String next() {
		if (!takesPart.getAsBoolean()) {
			return null;
		}
		String code = storeCode.get();
		if (code == null || !STORE_CODE.matcher(code).matches()) {
			log.warn("Voucher numbers: the store code (DEFAULT_LOCATION) '{}' cannot go in a voucher number, the voucher"
					+ " keeps the number of before", code);
			return null;
		}
		String month = today.get().format(MONTH);
		return "VOU-" + code + "-" + month + "-" + String.format("%06d", take(month));
	}

	/** The series' next value in this month, the row locked until the caller's transaction ends. */
	long take(String month) {
		if (counters.increment(SERIES) == 0) {
			try {
				ownTransaction.accept(this::createRow); // committed at once: never held by the return
			} catch (RuntimeException alreadyMade) {
				log.debug("Voucher numbers: the counter row was made by another return ({})", alreadyMade.getMessage());
			}
			if (counters.increment(SERIES) == 0) {
				throw new IllegalStateException("number_counter: the row " + SERIES + " could not be made");
			}
		}
		List<Object[]> state = counters.state(SERIES);
		Object[] row = state.get(0);
		if (!month.equals(row[0])) {
			counters.restart(SERIES, month);
			return 1;
		}
		return ((Number) row[1]).longValue();
	}

	/** The series' row (no number taken yet), unless another return made it a moment before. */
	private void createRow() {
		if (!counters.existsByCode(SERIES)) {
			counters.saveAndFlush(new NumberCounter(SERIES, "", 0));
		}
	}
}
