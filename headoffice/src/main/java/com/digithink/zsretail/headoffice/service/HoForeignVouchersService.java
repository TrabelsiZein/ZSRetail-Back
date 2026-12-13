package com.digithink.zsretail.headoffice.service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.ForeignVoucherDTO;
import com.digithink.zsretail.core.link.dto.VoucherUseRequestDTO;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.headoffice.model.HoVoucher;
import com.digithink.zsretail.headoffice.model.HoVoucherUse;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoVoucherRepository;
import com.digithink.zsretail.headoffice.repository.HoVoucherUseRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, exchange step 3, part 3c (docs/roadmap/exchange.md "Part 3c"): the head office as the authority on what is left
 * of a voucher used outside its store. Three live calls of a store (its key, /ho/** chain); no store calls them before
 * part 3d.
 * <ul>
 * <li>{@link #voucher}: the voucher found by its number alone, with what is left now.</li>
 * <li>{@link #hold}: an amount of it held for a sale, keyed (using store, sale number, voucher): the voucher's row is
 * locked, what is left counted again under the lock, never more than that; sent again with the same key, the same hold.</li>
 * <li>{@link #release}: the sale's hold given back (its sale rolled back); repeated, or nothing held: no change.</li>
 * </ul>
 * Refused, each with its code ({error, code, params}): the asking store not taking part (403 {@value #STORE_OFF}); no
 * voucher with this number (404 {@value #UNKNOWN}), or a number with a store code of a store whose copy is not here yet
 * (404 {@value #NOT_ARRIVED}); the number open in more than one store (409 {@value #AMBIGUOUS}, never one picked); the
 * issuing store not taking part (403 {@value #ISSUER_OFF}) or offline, no heartbeat for two heartbeats (409
 * {@value #ISSUER_OFFLINE}; never for the asking store's own voucher); expired (409 {@value #EXPIRED}); nothing left (409
 * {@value #USED_UP}); a hold above what is left (409 {@value #OVER}); a release of a use already confirmed (409
 * {@value #USE_CONFIRMED}); a body without its sale number or amount (400 {@value #INVALID}).
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
@Log4j2
public class HoForeignVouchersService {

	public static final String STORE_OFF = "FOREIGN_VOUCHERS_OFF";
	public static final String UNKNOWN = "FOREIGN_VOUCHER_UNKNOWN";
	public static final String NOT_ARRIVED = "FOREIGN_VOUCHER_NOT_ARRIVED";
	public static final String AMBIGUOUS = "FOREIGN_VOUCHER_AMBIGUOUS";
	public static final String ISSUER_OFF = "FOREIGN_VOUCHER_STORE_OFF";
	public static final String ISSUER_OFFLINE = "FOREIGN_VOUCHER_STORE_OFFLINE";
	public static final String EXPIRED = "FOREIGN_VOUCHER_EXPIRED";
	public static final String USED_UP = "FOREIGN_VOUCHER_USED_UP";
	public static final String OVER = "FOREIGN_VOUCHER_OVER";
	public static final String USE_CONFIRMED = "FOREIGN_VOUCHER_USE_CONFIRMED";
	public static final String INVALID = "FOREIGN_VOUCHER_INVALID";
	/**
	 * 3.7.0, exchange 3f: the asking store takes part but reports no sales push to the head office: its holds could never
	 * be confirmed. Refused for another store's voucher (the GET and the hold), and for a hold of its own voucher (the
	 * store then takes it leniently, VOUCHER_NOT_CHECKED).
	 */
	public static final String NO_SALES_PUSH = "FOREIGN_VOUCHER_NO_SALES_PUSH";

	/** No use through the head office (the answer of a release with nothing held). */
	public static final String NONE = "NONE";

	/** Two heartbeats of 180 s (the store's default): the issuing store is offline after this. */
	public static final long DEFAULT_ISSUER_OFFLINE_SECONDS = 360;

	/** A number made while its store takes part (3.7.0 part 3b): VOU-<store code>-<yyyyMM>-<NNNNNN>. */
	static final Pattern WITH_STORE_CODE = Pattern.compile("^VOU-(.+)-(\\d{6})-(\\d{6})$");

	private static final List<String> COUNTED = Arrays.asList(HoVoucherUse.HOLD, HoVoucherUse.CONFIRMED);

	private final HoVoucherRepository vouchers;
	private final HoVoucherUseRepository uses;
	private final StoreRepository stores;
	private final long issuerOfflineSeconds;
	private final Supplier<LocalDateTime> clock;

	@Autowired
	public HoForeignVouchersService(HoVoucherRepository vouchers, HoVoucherUseRepository uses, StoreRepository stores,
			@Value("${headoffice.voucher-issuer-offline-after-seconds:" + DEFAULT_ISSUER_OFFLINE_SECONDS + "}")
			long issuerOfflineSeconds) {
		this(vouchers, uses, stores, issuerOfflineSeconds, LocalDateTime::now);
	}

	/** The tests' constructor: the clock given. */
	public HoForeignVouchersService(HoVoucherRepository vouchers, HoVoucherUseRepository uses, StoreRepository stores,
			long issuerOfflineSeconds, Supplier<LocalDateTime> clock) {
		this.vouchers = vouchers;
		this.uses = uses;
		this.stores = stores;
		this.issuerOfflineSeconds = issuerOfflineSeconds;
		this.clock = clock;
	}

	/** GET /ho/vouchers/{number}: the voucher, its store and what is left now. */
	@Transactional(readOnly = true)
	public ForeignVoucherDTO voucher(Store asking, String number) {
		takesPart(asking);
		HoVoucher voucher = resolve(asking, number);
		if (!own(asking, voucher)) {
			pushesSales(asking); // 3.7.0, exchange 3f
		}
		double rest = usable(asking, voucher, 0.0);
		return answer(voucher, rest);
	}

	/** POST /ho/vouchers/{number}/hold: the amount held for the sale, under the voucher's lock. */
	@Transactional
	public ForeignVoucherDTO hold(Store asking, String number, VoucherUseRequestDTO request) {
		String salesNumber = salesNumber(request);
		if (request.getAmount() == null || Quantities.roundAmount(request.getAmount()) <= 0) {
			throw new ForeignReturnRefusal(400, INVALID, "amount must be above 0");
		}
		double amount = Quantities.roundAmount(request.getAmount());
		takesPart(asking);
		pushesSales(asking); // 3.7.0, exchange 3f: a hold it could never confirm
		// The same key sent again (a retry after a lost answer): the same hold, whatever happened since
		for (HoVoucherUse use : uses.findBySale(trim(number), asking.getId(), salesNumber)) {
			if (COUNTED.contains(use.getStatus()) && same(use.getAmount(), amount)) {
				HoVoucher voucher = vouchers.lockById(use.getVoucher().getId()).orElse(use.getVoucher());
				return withUse(answer(voucher, rest(voucher)), use);
			}
		}
		HoVoucher found = resolve(asking, number);
		HoVoucher voucher = vouchers.lockById(found.getId()).orElseThrow(() -> unknown(number));
		HoVoucherUse use = uses.findByKey(voucher.getId(), asking.getId(), salesNumber).orElse(null);
		if (use != null && HoVoucherUse.CONFIRMED.equals(use.getStatus())) {
			throw new ForeignReturnRefusal(409, USE_CONFIRMED, "The use of voucher " + voucher.getVoucherNumber()
					+ " by sale " + salesNumber + " is already confirmed", params("salesNumber", salesNumber));
		}
		double heldByThisSale = use != null && HoVoucherUse.HOLD.equals(use.getStatus()) ? use.getAmount() : 0.0;
		double rest = usable(asking, voucher, heldByThisSale);
		if (amount > rest) {
			Map<String, Object> params = params("requested", amount);
			params.put("rest", rest);
			throw new ForeignReturnRefusal(409, OVER, "Voucher " + voucher.getVoucherNumber() + ": " + amount
					+ " asked, " + rest + " left", params);
		}
		if (use == null) {
			use = new HoVoucherUse();
			use.setVoucher(voucher);
			use.setStore(stores.getOne(asking.getId()));
			use.setSalesNumber(salesNumber);
		}
		use.setAmount(amount);
		use.setStatus(HoVoucherUse.HOLD);
		use.setHeldAt(clock.get());
		use.setReleasedAt(null);
		use.setUpdatedAt(clock.get());
		uses.save(use);
		log.info("Head office: voucher '{}' of store '{}': {} held for sale '{}' of store '{}'", voucher.getVoucherNumber(),
				voucher.getStore().getCode(), amount, salesNumber, asking.getCode());
		return withUse(answer(voucher, Quantities.roundAmount(rest - amount)), use);
	}

	/** POST /ho/vouchers/{number}/release: the sale's hold given back; nothing held or already released: no change. */
	@Transactional
	public ForeignVoucherDTO release(Store asking, String number, VoucherUseRequestDTO request) {
		String salesNumber = salesNumber(request);
		List<HoVoucherUse> found = uses.findBySale(trim(number), asking.getId(), salesNumber);
		for (HoVoucherUse use : found) {
			if (HoVoucherUse.CONFIRMED.equals(use.getStatus())) {
				throw new ForeignReturnRefusal(409, USE_CONFIRMED, "The use of voucher " + trim(number) + " by sale "
						+ salesNumber + " is already confirmed", params("salesNumber", salesNumber));
			}
		}
		if (found.isEmpty()) {
			ForeignVoucherDTO none = new ForeignVoucherDTO();
			none.setVoucherNumber(trim(number));
			none.setSalesNumber(salesNumber);
			none.setUseStatus(NONE);
			return none;
		}
		HoVoucherUse last = null;
		HoVoucher voucher = null;
		for (HoVoucherUse use : found) {
			voucher = vouchers.lockById(use.getVoucher().getId()).orElse(use.getVoucher());
			if (HoVoucherUse.HOLD.equals(use.getStatus())) {
				use.setStatus(HoVoucherUse.RELEASED);
				use.setReleasedAt(clock.get());
				use.setUpdatedAt(clock.get());
				uses.save(use);
				log.info("Head office: voucher '{}': the hold of sale '{}' of store '{}' released ({})",
						voucher.getVoucherNumber(), salesNumber, asking.getCode(), use.getAmount());
			}
			last = use;
		}
		return withUse(answer(voucher, rest(voucher)), last);
	}

	/**
	 * The voucher of this number: the only one, or the only one open (not closed, not expired) among several stores'.
	 * None: unknown, or not arrived yet when the number names a store of this head office. Several open: ambiguous.
	 */
	private HoVoucher resolve(Store asking, String number) {
		String voucherNumber = trim(number);
		List<HoVoucher> found = voucherNumber.isEmpty() ? new java.util.ArrayList<>() : vouchers.findAllByNumber(voucherNumber);
		if (found.isEmpty()) {
			Matcher withCode = WITH_STORE_CODE.matcher(voucherNumber);
			if (withCode.matches() && stores.findByCodeIgnoreCase(withCode.group(1)).isPresent()) {
				Map<String, Object> params = params("voucherNumber", voucherNumber);
				params.put("storeCode", withCode.group(1));
				throw new ForeignReturnRefusal(404, NOT_ARRIVED, "Voucher " + voucherNumber + " of store "
						+ withCode.group(1) + " is not at the head office yet", params);
			}
			throw unknown(voucherNumber);
		}
		if (found.size() == 1) {
			return found.get(0);
		}
		LocalDate today = clock.get().toLocalDate();
		List<HoVoucher> open = found.stream().filter(v -> HoVoucher.OPEN.equals(v.getStatus()) && !expired(v, today))
				.collect(Collectors.toList());
		if (open.size() == 1) {
			return open.get(0);
		}
		List<String> codes = found.stream().map(v -> v.getStore().getCode()).sorted().collect(Collectors.toList());
		Map<String, Object> params = params("voucherNumber", voucherNumber);
		params.put("stores", codes);
		throw new ForeignReturnRefusal(409, AMBIGUOUS, "Voucher " + voucherNumber + " is known in " + codes.size()
				+ " stores " + codes, params);
	}

	/**
	 * The checks of a voucher to be used now; what is left of it (the held amounts taken off, but {@code heldBack}: the
	 * asking sale's own hold, which it replaces).
	 */
	private double usable(Store asking, HoVoucher voucher, double heldBack) {
		Store issuer = voucher.getStore();
		boolean own = asking.getId() != null && asking.getId().equals(issuer.getId());
		if (!own) {
			if (!Boolean.TRUE.equals(issuer.getForeignVouchers())) {
				throw new ForeignReturnRefusal(403, ISSUER_OFF, "Store " + issuer.getCode()
						+ " does not take part in the vouchers between stores", params("storeCode", issuer.getCode()));
			}
			if (offline(issuer)) {
				Map<String, Object> params = params("storeCode", issuer.getCode());
				params.put("lastContact", issuer.getLastContact() == null ? null : issuer.getLastContact().toString());
				throw new ForeignReturnRefusal(409, ISSUER_OFFLINE, "Store " + issuer.getCode()
						+ " is offline: its vouchers are not accepted elsewhere until it is back", params);
			}
		}
		if (expired(voucher, clock.get().toLocalDate())) {
			throw new ForeignReturnRefusal(409, EXPIRED, "Voucher " + voucher.getVoucherNumber() + " expired on "
					+ voucher.getExpiryDate(), params("expiryDate", String.valueOf(voucher.getExpiryDate())));
		}
		double rest = Quantities.roundAmount(rest(voucher) + heldBack);
		if (HoVoucher.CLOSED.equals(voucher.getStatus()) || rest <= 0) {
			throw new ForeignReturnRefusal(409, USED_UP, "Nothing is left on voucher " + voucher.getVoucherNumber(),
					params("voucherNumber", voucher.getVoucherNumber()));
		}
		return rest;
	}

	/** The registry's rest less what the uses through the head office hold or confirmed (every store). */
	private double rest(HoVoucher voucher) {
		return Quantities.roundAmount(HoVoucherRegistry.rest(voucher) - held(voucher));
	}

	private double held(HoVoucher voucher) {
		Double sum = uses.sumByStatus(voucher.getId(), COUNTED);
		return sum == null ? 0.0 : Quantities.roundAmount(sum);
	}

	private boolean offline(Store issuer) {
		LocalDateTime last = issuer.getLastContact();
		return last == null || Duration.between(last, clock.get()).getSeconds() > issuerOfflineSeconds;
	}

	static boolean expired(HoVoucher voucher, LocalDate today) {
		return voucher.getExpiryDate() != null && today.isAfter(voucher.getExpiryDate());
	}

	private ForeignVoucherDTO answer(HoVoucher voucher, double rest) {
		ForeignVoucherDTO dto = new ForeignVoucherDTO();
		dto.setVoucherNumber(voucher.getVoucherNumber());
		dto.setStoreCode(voucher.getStore().getCode());
		dto.setStoreName(voucher.getStore().getName());
		dto.setAmount(voucher.getAmount());
		dto.setUsedAmount(voucher.getUsedAmount());
		dto.setForfeitedAmount(voucher.getForfeitedAmount());
		dto.setHeldAmount(held(voucher));
		dto.setRest(Math.max(0.0, rest));
		dto.setExpiryDate(voucher.getExpiryDate());
		dto.setStatus(voucher.getStatus());
		return dto;
	}

	private static ForeignVoucherDTO withUse(ForeignVoucherDTO dto, HoVoucherUse use) {
		if (use != null) {
			dto.setSalesNumber(use.getSalesNumber());
			dto.setUseAmount(use.getAmount());
			dto.setUseStatus(use.getStatus());
		}
		return dto;
	}

	private static String salesNumber(VoucherUseRequestDTO request) {
		if (request == null || request.getSalesNumber() == null || request.getSalesNumber().trim().isEmpty()) {
			throw new ForeignReturnRefusal(400, INVALID, "salesNumber is required");
		}
		return request.getSalesNumber().trim();
	}

	private static void takesPart(Store asking) {
		if (asking == null || !Boolean.TRUE.equals(asking.getForeignVouchers())) {
			throw new ForeignReturnRefusal(403, STORE_OFF, "This store does not take part in the vouchers between stores");
		}
	}

	/** 3.7.0, exchange 3f: 409 {@value #NO_SALES_PUSH} when the store reports no sales push to the head office. */
	private static void pushesSales(Store asking) {
		if (asking.isWithoutSalesPush()) {
			throw new ForeignReturnRefusal(409, NO_SALES_PUSH, "Store " + asking.getCode() + " pushes no copies of its"
					+ " sales to the head office: its voucher uses could never be confirmed", params("storeCode", asking.getCode()));
		}
	}

	private static boolean own(Store asking, HoVoucher voucher) {
		return asking.getId() != null && asking.getId().equals(voucher.getStore().getId());
	}

	private static ForeignReturnRefusal unknown(String number) {
		return new ForeignReturnRefusal(404, UNKNOWN, "No voucher " + trim(number) + " at the head office",
				params("voucherNumber", trim(number)));
	}

	private static boolean same(Double a, double b) {
		return a != null && Math.abs(Quantities.roundAmount(a) - b) < 0.0005;
	}

	private static String trim(String value) {
		return value == null ? "" : value.trim();
	}

	private static Map<String, Object> params(String key, Object value) {
		Map<String, Object> params = new LinkedHashMap<>();
		params.put(key, value);
		return params;
	}
}
