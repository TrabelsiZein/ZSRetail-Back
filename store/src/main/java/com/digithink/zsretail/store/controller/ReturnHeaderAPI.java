package com.digithink.zsretail.store.controller;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.controller._BaseController;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.store.seller.service.SellerNames;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.QuantityPolicy;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.ProcessReturnRequestDTO;
import com.digithink.zsretail.store.exception.TillRightRequiredException;
import com.digithink.zsretail.store.service.ReturnHeaderService;
import com.digithink.zsretail.store.posmachine.service.SessionPosMachineService;

import lombok.extern.log4j.Log4j2;

@RestController
@RequestMapping("return-header")
@Log4j2
public class ReturnHeaderAPI extends _BaseController<ReturnHeader, Long, ReturnHeaderService> {

	/** 3.4.0, event log step 3: a request refused 403 TILL_RIGHT_REQUIRED writes TILL_RIGHT_REFUSED. */
	@Autowired(required = false)
	private com.digithink.zsretail.store.eventlog.TillEvents tillEvents;

	@Autowired
	private CurrentUserProvider currentUserProvider;

	@Autowired
	private SalesHeaderRepository salesHeaderRepository;

	@Autowired
	private SalesLineRepository salesLineRepository;

	@Autowired
	private ReturnLineRepository returnLineRepository;

	@Autowired
	private ReturnHeaderRepository returnHeaderRepository;

	@Autowired
	private QuantityPolicy quantityPolicy;

	/** 3.2.0, POS machines step 2: the POS machine of each return's session (the history's column). */
	@Autowired
	private SessionPosMachineService sessionPosMachineService;

	/** 3.7.0, sellers B5: the sellers' code and name of the sold lines (absent only in tests built by hand). */
	@Autowired(required = false)
	private com.digithink.zsretail.store.seller.service.SellerNames sellerNames;

	/** 3.7.0, sellers B5 (decision 5): a return line's seller is its sold line's, filled here; no column of its own. */
	private void fillSellers(java.util.List<ReturnLine> returnLines) {
		if (sellerNames != null) {
			java.util.List<com.digithink.zsretail.core.model.SalesLine> sold = new java.util.ArrayList<>();
			returnLines.forEach(l -> sold.add(l.getOriginalSalesLine()));
			sellerNames.fill(sold);
		}
	}

	/** 3.6.0, conventions B5: the original ticket's convention on the return's detail. */
	@Autowired(required = false)
	private com.digithink.zsretail.store.service.ConventionResolver conventionResolver;

	/** 3.7.0, exchange step 2, part 2c: a ticket of another store (absent on a store without a head office). */
	@Autowired(required = false)
	private com.digithink.zsretail.store.service.ForeignReturnService foreignReturnService;

	/** 3.7.0, exchange 2d: what the other stores returned of an own ticket (absent without a sales push). */
	@Autowired(required = false)
	private com.digithink.zsretail.store.service.OwnReturnGuard ownReturnGuard;

	/**
	 * 3.6.0, conventions L5: a return is never deleted. The generic DELETE of _BaseController answers 405 here and touches
	 * nothing: a return gives back stock, money, loyalty points and a convention's use (option B), none of which a delete
	 * would take back. The other generic endpoints are unchanged (docs/modules/conventions.md, L5).
	 */
	@Override
	@org.springframework.web.bind.annotation.DeleteMapping("/{id}")
	public ResponseEntity<?> deleteById(@org.springframework.web.bind.annotation.PathVariable Long id) {
		log.warn("ReturnHeaderAPI: refused DELETE /return-header/" + id + " (a return is never deleted)");
		return ResponseEntity.status(org.springframework.http.HttpStatus.METHOD_NOT_ALLOWED)
				.body(createErrorResponse("A return is never deleted"));
	}

	/**
	 * List all return headers as summary maps to avoid Jackson circular reference
	 * when serializing entity graph (ReturnHeader -> SalesHeader -> ...).
	 */
	@Override
	@GetMapping
	public ResponseEntity<?> getAll() {
		try {
			log.info("ReturnHeaderAPI::getAll");
			List<ReturnHeader> headers = returnHeaderRepository.findAll();
			List<Map<String, Object>> list = new ArrayList<>();
			for (ReturnHeader h : headers) {
				list.add(toListMap(h));
			}
			return ResponseEntity.ok(list);
		} catch (Exception e) {
			String detailedMessage = getDetailedMessage(e);
			log.error("ReturnHeaderAPI::getAll:error: " + detailedMessage, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(detailedMessage));
		}
	}

	/**
	 * 2.2.2: a line sold with decimals (0.2 L of a bulk item) while the store no longer allows decimal quantities, in the
	 * ticket details of a return: listed with its quantity, returnable false and the reason (the refusal of the return
	 * service), nothing remaining to return.
	 */
	private static Map<String, Object> notReturnable(com.digithink.zsretail.core.model.SalesLine salesLine,
			BigDecimal returnedQuantity) {
		Map<String, Object> lineData = new HashMap<>();
		lineData.put("id", salesLine.getId());
		lineData.put("item", itemData(salesLine.getItem()));
		lineData.put("quantity", salesLine.getQuantity());
		lineData.put("unitPrice", salesLine.getUnitPrice());
		lineData.put("lineTotal", salesLine.getLineTotal());
		lineData.put("vatPercent", salesLine.getVatPercent());
		lineData.put("unitPriceIncludingVat", salesLine.getUnitPriceIncludingVat());
		lineData.put("lineTotalIncludingVat", salesLine.getLineTotalIncludingVat());
		lineData.put("returnedQuantity", returnedQuantity);
		lineData.put("remainingQuantity", 0);
		lineData.put("returnable", false);
		SellerNames.put(lineData, salesLine); // 3.7.0, sellers B5
		lineData.put("notReturnableReason", Quantities.notAllowedInStore(
				salesLine.getItem() == null ? null : salesLine.getItem().getItemCode(),
				salesLine.getItem() == null ? null : salesLine.getItem().getName(), salesLine.getQuantity()));
		return lineData;
	}

	/**
	 * 3.7.0, exchange 2d: a line of an own ticket that the other stores took back entirely (or with this store's returns):
	 * listed with what they returned, returnable false and the reason, nothing remaining.
	 */
	private static Map<String, Object> returnedElsewhere(com.digithink.zsretail.core.model.SalesLine salesLine,
			BigDecimal returnedQuantity,
			java.util.List<com.digithink.zsretail.core.link.dto.ForeignTicketDTO.Returned> others) {
		Map<String, Object> lineData = new HashMap<>();
		lineData.put("id", salesLine.getId());
		lineData.put("item", itemData(salesLine.getItem()));
		lineData.put("quantity", salesLine.getQuantity());
		lineData.put("unitPrice", salesLine.getUnitPrice());
		lineData.put("lineTotal", salesLine.getLineTotal());
		lineData.put("vatPercent", salesLine.getVatPercent());
		lineData.put("unitPriceIncludingVat", salesLine.getUnitPriceIncludingVat());
		lineData.put("lineTotalIncludingVat", salesLine.getLineTotalIncludingVat());
		lineData.put("returnedQuantity", returnedQuantity);
		lineData.put("remainingQuantity", 0);
		lineData.put("returnable", false);
		lineData.put("returnedElsewhere", elsewhereData(others));
		SellerNames.put(lineData, salesLine);
		lineData.put("notReturnableReason", "Déjà repris par " + others.stream()
				.map(by -> "le magasin " + (by.getStoreName() == null || by.getStoreName().trim().isEmpty()
						? by.getStoreCode() : by.getStoreName() + " (" + by.getStoreCode() + ")"))
				.collect(java.util.stream.Collectors.joining(", ")));
		return lineData;
	}

	/** 3.7.0, exchange 2d: [{storeCode, storeName, quantity}] of the other stores that returned a line. */
	private static java.util.List<Map<String, Object>> elsewhereData(
			java.util.List<com.digithink.zsretail.core.link.dto.ForeignTicketDTO.Returned> others) {
		java.util.List<Map<String, Object>> list = new java.util.ArrayList<>();
		for (com.digithink.zsretail.core.link.dto.ForeignTicketDTO.Returned by : others) {
			Map<String, Object> row = new HashMap<>();
			row.put("storeCode", by.getStoreCode());
			row.put("storeName", by.getStoreName());
			row.put("quantity", by.getQuantity());
			list.add(row);
		}
		return list;
	}

	private Map<String, Object> toListMap(ReturnHeader h) {
		Map<String, Object> map = new HashMap<>();
		map.put("id", h.getId());
		map.put("returnNumber", h.getReturnNumber());
		map.put("returnDate", h.getReturnDate());
		map.put("returnType", h.getReturnType());
		map.put("totalReturnAmount", h.getTotalReturnAmount());
		map.put("notes", h.getNotes());
		map.put("status", h.getStatus());
		map.put("synchronizationStatus", h.getSynchronizationStatus());
		map.put("erpNo", h.getErpNo());
		map.put("erpConflictAmount", h.getErpConflictAmount()); // 3.6.0: the ERP's total when its return is not ours
		map.put("discountPercentage", h.getDiscountPercentage());
		map.put("createdByUser", cashierOf(h)); // 3.5.0, ticket templates step 3: the voucher reprint's cashier
		Map<String, Object> sales = originalInfo(h);
		if (sales != null) {
			map.put("originalSalesHeader", sales);
		}
		putExchange(map, h);
		if (h.getReturnVoucher() != null) {
			Map<String, Object> v = new HashMap<>();
			v.put("id", h.getReturnVoucher().getId());
			v.put("voucherNumber", h.getReturnVoucher().getVoucherNumber());
			v.put("voucherDate", h.getReturnVoucher().getVoucherDate());
			v.put("voucherAmount", h.getReturnVoucher().getVoucherAmount());
			v.put("expiryDate", h.getReturnVoucher().getExpiryDate());
			v.put("status", h.getReturnVoucher().getStatus());
			v.put("usedAmount", h.getReturnVoucher().getUsedAmount());
			if (h.getReturnVoucher().getForfeitedAmount() != null) { // 3.7.0, exchange: the rest the customer gave up
				v.put("forfeitedAmount", h.getReturnVoucher().getForfeitedAmount());
			}
			v.put("notes", h.getReturnVoucher().getNotes());
			if (h.getReturnVoucher().getCustomer() != null) {
				v.put("customerId", h.getReturnVoucher().getCustomer().getId());
				v.put("customerName", h.getReturnVoucher().getCustomer().getName());
			}
			map.put("returnVoucher", v);
		}
		return map;
	}

	/**
	 * The ticket given back as the return screens and prints read it: {id, salesNumber, salesDate, totalAmount}. 3.7.0,
	 * exchange 2c: a ticket of another store from the return's snapshot, {id: null, salesNumber, salesDate, totalAmount:
	 * null, storeCode, storeName}. Null when the return has neither.
	 */
	static Map<String, Object> originalInfo(ReturnHeader h) {
		SalesHeader sh = h.getOriginalSalesHeader();
		if (sh == null && !h.foreignOriginal()) {
			return null;
		}
		Map<String, Object> info = new HashMap<>();
		if (sh != null) {
			info.put("id", sh.getId());
			info.put("salesNumber", sh.getSalesNumber());
			info.put("salesDate", sh.getSalesDate());
			info.put("totalAmount", sh.getTotalAmount());
		} else {
			info.put("id", null);
			info.put("salesNumber", h.getOriginalSalesNumber());
			info.put("salesDate", h.getOriginalSalesDate());
			info.put("totalAmount", null);
			info.put("storeCode", h.getOriginalStoreCode());
			info.put("storeName", h.getOriginalStoreName());
		}
		return info;
	}

	/**
	 * 3.7.0, exchange part 1d: on an exchange's return, {@code exchangeSalesHeaderId} and {@code exchangeSalesNumber}
	 * (the new ticket, one query); nothing on any other return.
	 */
	private void putExchange(Map<String, Object> map, ReturnHeader h) {
		if (h.getExchangeSalesHeaderId() == null) {
			return;
		}
		map.put("exchangeSalesHeaderId", h.getExchangeSalesHeaderId());
		map.put("exchangeSalesNumber", salesHeaderRepository.findById(h.getExchangeSalesHeaderId())
				.map(SalesHeader::getSalesNumber).orElse(null));
	}

	/**
	 * Paginated, filtered list for the Returns History admin page.
	 */
	@GetMapping("/history")
	public ResponseEntity<?> getHistory(
			@RequestParam(required = false) String search,
			@RequestParam(required = false) String dateFrom,
			@RequestParam(required = false) String dateTo,
			@RequestParam(required = false) String returnType,
			@RequestParam(required = false) String voucherStatus,
			@RequestParam(required = false) String syncStatus,
			@RequestParam(required = false) String sessionNumber,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "10") int size) {
		try {
			// Parse dates (supports yyyy-MM-dd'T'HH:mm and yyyy-MM-dd)
			java.time.LocalDateTime from = null;
			if (dateFrom != null && !dateFrom.trim().isEmpty()) {
				try { from = java.time.LocalDateTime.parse(dateFrom.trim(), java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")); }
				catch (Exception e1) { try { from = java.time.LocalDate.parse(dateFrom.trim()).atStartOfDay(); } catch (Exception e2) {} }
			}
			java.time.LocalDateTime to = null;
			if (dateTo != null && !dateTo.trim().isEmpty()) {
				try { to = java.time.LocalDateTime.parse(dateTo.trim(), java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")); }
				catch (Exception e1) { try { to = java.time.LocalDate.parse(dateTo.trim()).atTime(23, 59, 59); } catch (Exception e2) {} }
			}

			final java.time.LocalDateTime finalFrom = from;
			final java.time.LocalDateTime finalTo = to;
			final String finalSearch = search;
			final String finalReturnType = returnType;
			final String finalVoucherStatus = voucherStatus;
			final String finalSyncStatus = syncStatus;
			final String finalSessionNumber = sessionNumber != null && !sessionNumber.trim().isEmpty() ? sessionNumber.trim() : null;

			org.springframework.data.jpa.domain.Specification<ReturnHeader> spec = (root, query, cb) -> {
				List<javax.persistence.criteria.Predicate> predicates = new ArrayList<>();

				// Pre-create LEFT JOINs (reused for both filtering and search)
				javax.persistence.criteria.Join<?, ?> shJoin = root.join("originalSalesHeader", javax.persistence.criteria.JoinType.LEFT);
				javax.persistence.criteria.Join<?, ?> vJoin  = root.join("returnVoucher",         javax.persistence.criteria.JoinType.LEFT);

				if (finalFrom != null) predicates.add(cb.greaterThanOrEqualTo(root.get("returnDate"), finalFrom));
				if (finalTo   != null) predicates.add(cb.lessThanOrEqualTo(root.get("returnDate"), finalTo));

				if (finalReturnType != null && !finalReturnType.trim().isEmpty())
					predicates.add(cb.equal(root.get("returnType"), finalReturnType));

				if (finalSyncStatus != null && !finalSyncStatus.equalsIgnoreCase("all") && !finalSyncStatus.trim().isEmpty()) {
					try {
						predicates.add(cb.equal(root.get("synchronizationStatus"),
								com.digithink.zsretail.core.model.enumeration.SynchronizationStatus.valueOf(finalSyncStatus.toUpperCase())));
					} catch (Exception ignored) {}
				}

				if (finalVoucherStatus != null && !finalVoucherStatus.trim().isEmpty()) {
					predicates.add(cb.isNotNull(vJoin.get("id")));
					predicates.add(cb.equal(vJoin.get("status"), finalVoucherStatus));
				}

				if (finalSearch != null && !finalSearch.trim().isEmpty()) {
					query.distinct(true);
					String p = "%" + finalSearch.trim().toLowerCase() + "%";
					predicates.add(cb.or(
							cb.like(cb.lower(root.get("returnNumber")), p),
							cb.like(cb.lower(shJoin.get("salesNumber")), p),
							cb.like(cb.lower(root.get("originalSalesNumber")), p), // 3.7.0, exchange 2c: another store's
							cb.like(cb.lower(vJoin.get("voucherNumber")), p)));
				}

				if (finalSessionNumber != null) {
					predicates.add(cb.equal(root.get("cashierSession").get("sessionNumber"), finalSessionNumber));
				}

				return cb.and(predicates.toArray(new javax.persistence.criteria.Predicate[0]));
			};

			org.springframework.data.domain.Page<ReturnHeader> resultPage = returnHeaderRepository.findAll(
					spec, org.springframework.data.domain.PageRequest.of(page, size,
							org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "returnDate")));

			// 3.2.0, POS machines step 2: the POS machine of each return's session, one query for the page
			Map<Long, String> machineNames = sessionPosMachineService.namesBySession(resultPage.getContent().stream()
					.filter(h -> h.getCashierSession() != null).map(h -> h.getCashierSession().getId())
					.collect(java.util.stream.Collectors.toSet()));
			// after the step 3 screen test: the vouchers used in other stores, one query for the page (none without a voucher)
			Map<Long, Map<String, Object>> elsewhere = voucherUsesList == null ? java.util.Collections.emptyMap()
					: voucherUsesList.elsewhereByVoucher(resultPage.getContent().stream()
							.filter(h -> h.getReturnVoucher() != null && h.getReturnVoucher().getId() != null)
							.map(h -> h.getReturnVoucher().getId()).collect(java.util.stream.Collectors.toSet()));
			List<Map<String, Object>> content = new ArrayList<>();
			for (ReturnHeader h : resultPage.getContent()) {
				Map<String, Object> row = toListMap(h);
				row.put("posMachineName", h.getCashierSession() == null ? null
						: machineNames.get(h.getCashierSession().getId()));
				Object voucher = row.get("returnVoucher");
				if (voucher instanceof Map && elsewhere.containsKey(h.getReturnVoucher().getId())) {
					@SuppressWarnings("unchecked")
					Map<String, Object> voucherMap = (Map<String, Object>) voucher;
					voucherMap.putAll(elsewhere.get(h.getReturnVoucher().getId()));
				}
				content.add(row);
			}

			Map<String, Object> response = new HashMap<>();
			response.put("content", content);
			response.put("totalElements", resultPage.getTotalElements());
			response.put("totalPages", resultPage.getTotalPages());
			response.put("number", resultPage.getNumber());
			response.put("size", resultPage.getSize());
			return ResponseEntity.ok(response);
		} catch (Exception e) {
			log.error("ReturnHeaderAPI::getHistory:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Get ticket details by ticket number (for return processing)
	 */
	@GetMapping("/ticket-details")
	public ResponseEntity<?> getTicketDetails(@RequestParam String ticketNumber) {
		try {
			log.info("ReturnHeaderAPI::getTicketDetails: ticketNumber=" + ticketNumber);

			java.util.Optional<SalesHeader> found = salesHeaderRepository.findBySalesNumber(ticketNumber);
			// 3.7.0, exchange step 2, part 2c: not this store's while the store takes part in the exchanges between
			// stores (the switch read now, not the front's /config): the head office is asked (call 1). Switch off: the
			// 400 of before, no call.
			if (!found.isPresent() && foreignReturnService != null && foreignReturnService.on()) {
				return ResponseEntity.ok(foreignReturnService.ticketDetails(ticketNumber));
			}
			SalesHeader salesHeader = found
					.orElseThrow(() -> new IllegalArgumentException("Ticket not found: " + ticketNumber));

			// 3.1.0: as the return itself (ReturnHeaderService.processReturn): a pending or cancelled ticket is refused when it
			// is looked up, not only when the return is sent
			if (salesHeader.getStatus() != TransactionStatus.COMPLETED) {
				return ResponseEntity.badRequest().body(createErrorResponse("Only completed tickets can be returned"));
			}

			// Check if ticket can be returned
			boolean canReturn = service.canReturnTicket(salesHeader);
			if (!canReturn) {
				return ResponseEntity.badRequest().body(createErrorResponse("This ticket is too old to be returned"));
			}

			// 3.7.0, exchange part 1a: the modes the store allows; a ticket paid with scanned tickets is never refunded in
			// cash, so with the voucher off nothing is left for it (refused when it is looked up, as by processReturn).
			// Part 1b: unless the exchange is on (it is let through for the exchange only)
			boolean simpleReturnEnabled = service.isSimpleReturnEnabled();
			boolean voucherEnabled = service.isReturnVoucherEnabled();
			boolean exchangeEnabled = service.isExchangeEnabled();
			boolean paidByScannedTickets = service.paidByScannedTickets(salesHeader);
			if (paidByScannedTickets && !voucherEnabled && !exchangeEnabled) {
				return ResponseEntity.badRequest().body(createErrorResponse(ReturnHeaderService.SCANNED_TICKETS_NO_MODE));
			}

			// Get sales lines
			java.util.List<com.digithink.zsretail.core.model.SalesLine> salesLines = salesLineRepository
					.findBySalesHeader(salesHeader);
			if (sellerNames != null) {
				sellerNames.fill(salesLines); // 3.7.0, sellers B5
			}

			// Get all return headers for this sales header (there can be multiple returns
			// for the same ticket)
			java.util.List<com.digithink.zsretail.core.model.ReturnHeader> returnHeaders = returnHeaderRepository
					.findAllByOriginalSalesHeader(salesHeader);

			// Calculate returned quantities (and amounts) for each sales line
			ReturnHeaderService.Returned returned = ReturnHeaderService.Returned.of(returnHeaders, returnLineRepository);
			boolean decimalAllowed = quantityPolicy.decimalAllowed();
			// 3.7.0, exchange 2d: switch on, what the other stores returned of each line (one call to the head office);
			// null when off or not answered: the local figures only
			Map<Long, java.util.List<com.digithink.zsretail.core.link.dto.ForeignTicketDTO.Returned>> elsewhere = ownReturnGuard == null
					? null : ownReturnGuard.elsewhere(salesHeader, salesLines);

			// Build sales lines with remaining quantities (only include lines with
			// remaining > 0)
			java.util.List<Map<String, Object>> salesLinesWithRemaining = new java.util.ArrayList<>();

			for (com.digithink.zsretail.core.model.SalesLine salesLine : salesLines) {
				BigDecimal originalQuantity = salesLine.getQuantity() == null ? BigDecimal.ZERO : salesLine.getQuantity();
				BigDecimal returnedQuantity = returned.quantity(salesLine.getId());
				BigDecimal remainingQuantity = Quantities.normalize(originalQuantity.subtract(returnedQuantity));
				java.util.List<com.digithink.zsretail.core.link.dto.ForeignTicketDTO.Returned> others = elsewhere == null
						? null : elsewhere.get(salesLine.getId());
				BigDecimal othersQuantity = com.digithink.zsretail.store.service.OwnReturnGuard.total(others);
				if (others != null && remainingQuantity.signum() > 0) {
					// 2d: what the other stores took back is no longer returnable here
					BigDecimal left = Quantities.normalize(remainingQuantity.subtract(othersQuantity).max(BigDecimal.ZERO));
					if (left.signum() == 0) {
						salesLinesWithRemaining.add(returnedElsewhere(salesLine, returnedQuantity, others));
						continue;
					}
					remainingQuantity = left;
				}

				// Only include lines that still have remaining quantity to return
				if (remainingQuantity.signum() > 0) {
					// 2.2.2: a line sold with decimals while the store no longer allows them: listed, not returnable
					if (!Quantities.isWhole(originalQuantity) && !decimalAllowed) {
						salesLinesWithRemaining.add(notReturnable(salesLine, returnedQuantity));
						continue;
					}
					Map<String, Object> lineData = new HashMap<>();
					lineData.put("id", salesLine.getId());
					lineData.put("item", itemData(salesLine.getItem()));
					lineData.put("quantity", originalQuantity); // Original purchased quantity
					lineData.put("unitPrice", salesLine.getUnitPrice());
					lineData.put("lineTotal", salesLine.getLineTotal());
					lineData.put("discountPercentage", salesLine.getDiscountPercentage());
					lineData.put("discountAmount", salesLine.getDiscountAmount());
					lineData.put("vatAmount", salesLine.getVatAmount());
					lineData.put("vatPercent", salesLine.getVatPercent());
					lineData.put("unitPriceIncludingVat", salesLine.getUnitPriceIncludingVat());
					lineData.put("lineTotalIncludingVat", salesLine.getLineTotalIncludingVat());
					lineData.put("returnedQuantity", returnedQuantity); // Already returned
					lineData.put("remainingQuantity", remainingQuantity); // Can still be returned
					// 2.2.2: what is left of the line's amount including VAT, and whether an earlier return had decimals:
					// the return screen computes the amounts of a decimal return as processReturn does
					if (salesLine.getLineTotalIncludingVat() != null) {
						lineData.put("remainingLineTotalIncludingVat",
								salesLine.getLineTotalIncludingVat() - returned.lineTotalIncludingVat(salesLine.getId())
										- (others == null ? 0.0 : Quantities.shareOf(salesLine.getLineTotalIncludingVat(),
												originalQuantity, othersQuantity)));
					}
					if (others != null) {
						lineData.put("returnedElsewhere", elsewhereData(others)); // 3.7.0, exchange 2d
					}
					lineData.put("decimalReturned", returned.withDecimals(salesLine.getId()));
					SellerNames.put(lineData, salesLine); // 3.7.0, sellers B5: the sold line's seller
					lineData.put("discountSource", salesLine.getDiscountSource());
					if (salesLine.getPromotion() != null) {
						Map<String, Object> promoData = new HashMap<>();
						promoData.put("id", salesLine.getPromotion().getId());
						promoData.put("code", salesLine.getPromotion().getCode());
						promoData.put("name", salesLine.getPromotion().getName());
						lineData.put("promotion", promoData);
					}

					salesLinesWithRemaining.add(lineData);
				}
			}

			// Create response (ticket as summary map to avoid Jackson circular reference)
			Map<String, Object> ticketSummary = new HashMap<>();
			ticketSummary.put("id", salesHeader.getId());
			ticketSummary.put("salesNumber", salesHeader.getSalesNumber());
			ticketSummary.put("salesDate", salesHeader.getSalesDate());
			ticketSummary.put("totalAmount", salesHeader.getTotalAmount());
			ticketSummary.put("discountAmount", salesHeader.getDiscountAmount());
			ticketSummary.put("discountPercentage", salesHeader.getDiscountPercentage());
			ticketSummary.put("discountSource", salesHeader.getDiscountSource());
			// Loyalty points paid on the ticket: the return screen uses the same refund factors as processReturn
			ticketSummary.put("loyaltyPointsRedeemed", salesHeader.getLoyaltyPointsRedeemed());
			ticketSummary.put("loyaltyDeductionAmount", salesHeader.getLoyaltyDeductionAmount());
			ticketSummary.put("loyaltyRefundFactor", ReturnHeaderService.loyaltyRefundFactor(salesHeader, salesLines));
			ticketSummary.put("loyaltyHeaderFactor", ReturnHeaderService.loyaltyHeaderFactor(salesHeader, salesLines));
			ticketSummary.put("status", salesHeader.getStatus());
			if (salesHeader.getCustomer() != null) {
				ticketSummary.put("customerId", salesHeader.getCustomer().getId());
				ticketSummary.put("customerName", salesHeader.getCustomer().getName());
				ticketSummary.put("customerCode", salesHeader.getCustomer().getCustomerCode());
			}
			// 3.7.0, exchange part 1c: the ticket's loyalty member, shown and locked on the exchange's new ticket (the
			// server forces it at POST /exchange)
			if (salesHeader.getLoyaltyMember() != null) {
				com.digithink.zsretail.core.model.LoyaltyMember member = salesHeader.getLoyaltyMember();
				Map<String, Object> memberSummary = new HashMap<>();
				memberSummary.put("id", member.getId());
				memberSummary.put("cardNumber", member.getCardNumber());
				memberSummary.put("firstName", member.getFirstName());
				memberSummary.put("lastName", member.getLastName());
				memberSummary.put("loyaltyPoints", member.getLoyaltyPoints());
				ticketSummary.put("loyaltyMember", memberSummary);
			}
			Map<String, Object> response = new HashMap<>();
			response.put("ticket", ticketSummary);
			response.put("salesLines", salesLinesWithRemaining);
			response.put("canReturn", canReturn);
			response.put("isSimpleReturnEnabled", simpleReturnEnabled);
			response.put("isReturnVoucherEnabled", voucherEnabled); // 3.7.0, exchange part 1a
			response.put("isExchangeEnabled", exchangeEnabled); // 3.7.0, exchange part 1a
			response.put("paidByScannedTickets", paidByScannedTickets); // 3.2.0 rule: no cash refund for this ticket
			response.put("blockReturnForPromotion", service.isBlockReturnForPromotion());

			return ResponseEntity.ok(response);

		} catch (com.digithink.zsretail.store.exception.ExchangeRefusal e) { // 3.7.0, exchange 2c: another store's ticket
			log.warn("ReturnHeaderAPI::getTicketDetails: refusal {}: {}", e.getCode(), e.getMessage());
			if (tillEvents != null) tillEvents.foreignReturnRefused(ticketNumber, e, "Recherche du ticket"); // 3.7.0
			return ResponseEntity.status(e.getStatus()).body(e.body());
		} catch (IllegalStateException e) { // 3.7.0, exchange 2c: another store's ticket not completed or too old
			log.warn("ReturnHeaderAPI::getTicketDetails: " + e.getMessage());
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (IllegalArgumentException e) {
			log.error("ReturnHeaderAPI::getTicketDetails:validation error: " + e.getMessage(), e);
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			String detailedMessage = getDetailedMessage(e);
			log.error("ReturnHeaderAPI::getTicketDetails:error: " + detailedMessage, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(detailedMessage));
		}
	}

	/**
	 * Process return
	 */
	@PostMapping("/process-return")
	public ResponseEntity<?> processReturn(@RequestBody ProcessReturnRequestDTO request) {
		try {
			log.info("ReturnHeaderAPI::processReturn");
			UserAccount currentUser = currentUserProvider.getCurrentUser();

			// Validate request
			if (request.getTicketNumber() == null || request.getTicketNumber().trim().isEmpty()) {
				return ResponseEntity.badRequest().body(createErrorResponse("Ticket number is required"));
			}

			if (request.getReturnType() == null) {
				return ResponseEntity.badRequest().body(createErrorResponse("Return type is required"));
			}

			if (request.getReturnLines() == null || request.getReturnLines().isEmpty()) {
				return ResponseEntity.badRequest().body(createErrorResponse("At least one return line is required"));
			}

			// Validate return type
			if (request.getReturnType() == com.digithink.zsretail.core.model.enumeration.ReturnType.SIMPLE_RETURN
					&& !service.isSimpleReturnEnabled()) {
				return ResponseEntity.badRequest().body(createErrorResponse("Simple return is not enabled"));
			}

			// 3.7.0, exchange 2c: a ticket of another store is given back in an exchange only
			if (foreignReturnService != null && foreignReturnService.handles(request.getTicketNumber().trim())) {
				com.digithink.zsretail.store.exception.ExchangeRefusal refusal = new com.digithink.zsretail.store.exception.ExchangeRefusal(
						409, com.digithink.zsretail.store.service.ForeignReturnService.EXCHANGE_ONLY,
						"A ticket of another store is given back in an exchange only");
				if (tillEvents != null) tillEvents.foreignReturnRefused(request.getTicketNumber(), refusal, "Retour"); // 3.7.0
				return ResponseEntity.status(refusal.getStatus()).body(refusal.body());
			}

			ReturnHeader returnHeader = service.processReturn(request, currentUser);
			Map<String, Object> returnResponse = returnAnswer(returnHeader);

			return ResponseEntity.ok(returnResponse);

		} catch (com.digithink.zsretail.store.exception.ExchangeRefusal e) { // 3.7.0, exchange 2d: another store took it back
			log.warn("ReturnHeaderAPI::processReturn: refusal {}: {}", e.getCode(), e.getMessage());
			if (tillEvents != null) tillEvents.foreignReturnRefused(request.getTicketNumber(), e, "Retour"); // 3.7.0
			return ResponseEntity.status(e.getStatus()).body(e.body());
		} catch (TillRightRequiredException e) {
			log.warn("ReturnHeaderAPI::processReturn:till right required: " + e.getMessage());
			if (tillEvents != null) tillEvents.tillRightRefused(e, "Retour");
			return e.response();
		} catch (IllegalArgumentException e) {
			log.error("ReturnHeaderAPI::processReturn:validation error: " + e.getMessage(), e);
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (IllegalStateException e) {
			log.error("ReturnHeaderAPI::processReturn:state error: " + e.getMessage(), e);
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			String detailedMessage = getDetailedMessage(e);
			log.error("ReturnHeaderAPI::processReturn:error: " + detailedMessage, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(detailedMessage));
		}
	}

	/**
	 * The answer of process-return: the return, the ticket given back, the lines (with their sellers), the voucher.
	 * 3.7.0, exchange part 1b: also the return of POST /exchange (ExchangeAPI).
	 */
	public Map<String, Object> returnAnswer(ReturnHeader returnHeader) {
		// Fetch full return data including lines
		java.util.List<ReturnLine> returnLines = returnLineRepository.findByReturnHeader(returnHeader);
		fillSellers(returnLines); // 3.7.0, sellers B5

		// Create response map with all return data (avoiding circular references)
		Map<String, Object> returnResponse = new HashMap<>();
		returnResponse.put("id", returnHeader.getId());
		returnResponse.put("returnNumber", returnHeader.getReturnNumber());
		returnResponse.put("returnDate", returnHeader.getReturnDate());
		returnResponse.put("returnType", returnHeader.getReturnType());
		returnResponse.put("totalReturnAmount", returnHeader.getTotalReturnAmount());
		returnResponse.put("notes", returnHeader.getNotes());
		returnResponse.put("status", returnHeader.getStatus());
		returnResponse.put("discountPercentage", returnHeader.getDiscountPercentage());

		// Add original sales header info (avoiding circular references); 3.7.0, exchange 2c: or the snapshot
		Map<String, Object> originalSalesHeaderInfo = originalInfo(returnHeader);
		if (originalSalesHeaderInfo != null) {
			returnResponse.put("originalSalesHeader", originalSalesHeaderInfo);
		}

		// Convert return lines to maps with item details (avoiding circular references)
		java.util.List<Map<String, Object>> returnLinesData = new java.util.ArrayList<>();
		for (ReturnLine line : returnLines) {
			returnLinesData.add(returnLineData(line));
		}
		returnResponse.put("returnLines", returnLinesData);

		// Add return voucher info if exists (avoiding circular references)
		if (returnHeader.getReturnVoucher() != null) {
			Map<String, Object> voucherInfo = new HashMap<>();
			voucherInfo.put("id", returnHeader.getReturnVoucher().getId());
			voucherInfo.put("voucherNumber", returnHeader.getReturnVoucher().getVoucherNumber());
			voucherInfo.put("voucherDate", returnHeader.getReturnVoucher().getVoucherDate());
			voucherInfo.put("voucherAmount", returnHeader.getReturnVoucher().getVoucherAmount());
			voucherInfo.put("expiryDate", returnHeader.getReturnVoucher().getExpiryDate());
			voucherInfo.put("status", returnHeader.getReturnVoucher().getStatus());
			voucherInfo.put("usedAmount", returnHeader.getReturnVoucher().getUsedAmount());
			voucherInfo.put("notes", returnHeader.getReturnVoucher().getNotes());
			if (returnHeader.getReturnVoucher().getCustomer() != null) {
				voucherInfo.put("customerId", returnHeader.getReturnVoucher().getCustomer().getId());
				voucherInfo.put("customerName", returnHeader.getReturnVoucher().getCustomer().getName());
			}
			returnResponse.put("returnVoucher", voucherInfo);
		}

		return returnResponse;
	}

	/** 3.7.0, exchange part 3g: the voucher's uses in the return's detail. */
	@org.springframework.beans.factory.annotation.Autowired(required = false)
	private com.digithink.zsretail.store.service.VoucherUsesList voucherUsesList;

	/**
	 * Get return details by ID
	 */
	@GetMapping("/{id}/details")
	public ResponseEntity<?> getReturnDetails(@PathVariable Long id) {
		try {
			log.info("ReturnHeaderAPI::getReturnDetails: id=" + id);

			ReturnHeader returnHeader = service.getReturnDetails(id);

			// Get return lines
			java.util.List<ReturnLine> returnLines = returnLineRepository.findByReturnHeader(returnHeader);
			fillSellers(returnLines); // 3.7.0, sellers B5

			// Create response (avoiding circular references)
			Map<String, Object> response = new HashMap<>();

			// Build return header info without circular references
			Map<String, Object> returnHeaderInfo = new HashMap<>();
			returnHeaderInfo.put("id", returnHeader.getId());
			returnHeaderInfo.put("returnNumber", returnHeader.getReturnNumber());
			returnHeaderInfo.put("returnDate", returnHeader.getReturnDate());
			returnHeaderInfo.put("returnType", returnHeader.getReturnType());
			putExchange(returnHeaderInfo, returnHeader);
			returnHeaderInfo.put("totalReturnAmount", returnHeader.getTotalReturnAmount());
			returnHeaderInfo.put("notes", returnHeader.getNotes());
			returnHeaderInfo.put("status", returnHeader.getStatus());
			returnHeaderInfo.put("synchronizationStatus", returnHeader.getSynchronizationStatus());
			returnHeaderInfo.put("erpNo", returnHeader.getErpNo());
			returnHeaderInfo.put("erpConflictAmount", returnHeader.getErpConflictAmount()); // 3.6.0
			returnHeaderInfo.put("discountPercentage", returnHeader.getDiscountPercentage());
			returnHeaderInfo.put("createdByUser", cashierOf(returnHeader)); // 3.5.0, ticket templates step 3

			Map<String, Object> originalSalesHeaderInfo = originalInfo(returnHeader); // 3.7.0, exchange 2c: or the snapshot
			if (originalSalesHeaderInfo != null) {
				returnHeaderInfo.put("originalSalesHeader", originalSalesHeaderInfo);
			}
			if (returnHeader.getOriginalSalesHeader() != null) {
				// 3.6.0, conventions B5: the original ticket's convention and card, masked (nothing without a card)
				if (conventionResolver != null && returnHeader.getOriginalSalesHeader().getConventionCardId() != null) {
					conventionResolver.putTicketConvention(returnHeaderInfo,
							returnHeader.getOriginalSalesHeader().getConventionCardId());
				}
			}

			if (returnHeader.getReturnVoucher() != null) {
				Map<String, Object> voucherInfo = new HashMap<>();
				voucherInfo.put("id", returnHeader.getReturnVoucher().getId());
				voucherInfo.put("voucherNumber", returnHeader.getReturnVoucher().getVoucherNumber());
				voucherInfo.put("voucherDate", returnHeader.getReturnVoucher().getVoucherDate());
				voucherInfo.put("voucherAmount", returnHeader.getReturnVoucher().getVoucherAmount());
				voucherInfo.put("expiryDate", returnHeader.getReturnVoucher().getExpiryDate());
				voucherInfo.put("status", returnHeader.getReturnVoucher().getStatus());
				voucherInfo.put("usedAmount", returnHeader.getReturnVoucher().getUsedAmount());
				if (returnHeader.getReturnVoucher().getForfeitedAmount() != null) { // 3.7.0, exchange
					voucherInfo.put("forfeitedAmount", returnHeader.getReturnVoucher().getForfeitedAmount());
				}
				// after the step 3 screen test: used above its amount (a use copied down after one here not checked)
				voucherInfo.put("overUsedAmount",
						com.digithink.zsretail.store.service.VoucherUsesList.overUsed(returnHeader.getReturnVoucher()));
				if (voucherUsesList != null) { // 3.7.0, exchange part 3g: where it was used, here and in other stores
					voucherInfo.put("uses", voucherUsesList.of(returnHeader.getReturnVoucher()));
				}
				returnHeaderInfo.put("returnVoucher", voucherInfo);
			}

			// Convert return lines to maps with item details (avoiding circular references)
			java.util.List<Map<String, Object>> returnLinesData = new java.util.ArrayList<>();
			for (ReturnLine line : returnLines) {
				returnLinesData.add(returnLineData(line));
			}

			response.put("returnHeader", returnHeaderInfo);
			response.put("returnLines", returnLinesData);

			return ResponseEntity.ok(response);

		} catch (IllegalArgumentException e) {
			log.error("ReturnHeaderAPI::getReturnDetails:validation error: " + e.getMessage(), e);
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			String detailedMessage = getDetailedMessage(e);
			log.error("ReturnHeaderAPI::getReturnDetails:error: " + detailedMessage, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(detailedMessage));
		}
	}

	/**
	 * A return line as the return and its reprint send it (avoiding circular references). 2.2.2: with vatPercent, the rate
	 * of the sold line (the item's default rate when the sold line has none), so the voucher prints 19%, never a rate
	 * worked back from rounded amounts (0.2 of an item: 19.02%).
	 */
	/**
	 * 3.5.0, ticket templates step 3: the return's cashier as the voucher's reprint prints it, {id, username, fullName}:
	 * the user who made the return (created_by_user), else the cashier of its session; null when neither is stored (the
	 * reprint then prints no cashier row, never "System"). Not the whole user: no password, no badge, no role.
	 */
	static Map<String, Object> cashierOf(ReturnHeader h) {
		UserAccount user = h.getCreatedByUser();
		if (user == null && h.getCashierSession() != null) {
			user = h.getCashierSession().getCashier();
		}
		if (user == null) {
			return null;
		}
		Map<String, Object> cashier = new HashMap<>();
		cashier.put("id", user.getId());
		cashier.put("username", user.getUsername());
		cashier.put("fullName", user.getFullName());
		return cashier;
	}

	static Map<String, Object> returnLineData(ReturnLine line) {
		Map<String, Object> lineData = new HashMap<>();
		lineData.put("id", line.getId());
		lineData.put("quantity", line.getQuantity());
		lineData.put("unitPrice", line.getUnitPrice());
		lineData.put("unitPriceIncludingVat", line.getUnitPriceIncludingVat());
		lineData.put("lineTotal", line.getLineTotal());
		lineData.put("lineTotalIncludingVat", line.getLineTotalIncludingVat());
		lineData.put("notes", line.getNotes());
		lineData.put("synched", line.getSynched());
		Integer vatPercent = line.getOriginalSalesLine() != null ? line.getOriginalSalesLine().getVatPercent()
				: line.getOriginalVatPercent(); // 3.7.0, exchange 2c: the snapshot of another store's line
		if (vatPercent == null && line.getItem() != null) {
			vatPercent = line.getItem().getDefaultVAT();
		}
		lineData.put("vatPercent", vatPercent);
		SellerNames.put(lineData, line.getOriginalSalesLine()); // 3.7.0, sellers B5 (decision 5): the sold line's

		// Add item details (absent, not null, when the line has no item, as before)
		if (line.getItem() != null) {
			lineData.put("item", itemData(line.getItem()));
		}
		return lineData;
	}

	/**
	 * The item of a return screen or voucher line: id, name, code and, item variants (ZEN) step 11c, the variant
	 * description the screens and the tickets add to the name (null for an item without variant). Null without an item.
	 */
	private static Map<String, Object> itemData(Item item) {
		if (item == null) {
			return null;
		}
		Map<String, Object> itemData = new HashMap<>();
		itemData.put("id", item.getId());
		itemData.put("name", item.getName());
		itemData.put("itemCode", item.getItemCode());
		itemData.put("variantDescription", item.getVariantDescription());
		return itemData;
	}
}
