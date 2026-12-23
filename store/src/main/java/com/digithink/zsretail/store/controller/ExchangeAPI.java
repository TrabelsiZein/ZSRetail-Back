package com.digithink.zsretail.store.controller;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.exception.LoyaltyRedeemRefusal;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.store.dto.ExchangeRequestDTO;
import com.digithink.zsretail.store.eventlog.TillEvents;
import com.digithink.zsretail.store.exception.ConventionSaleRefusal;
import com.digithink.zsretail.store.exception.ExchangeRefusal;
import com.digithink.zsretail.store.exception.ItemDiscountChangedRefusal;
import com.digithink.zsretail.store.exception.MemberSaleRefusal;
import com.digithink.zsretail.store.exception.TillRightRequiredException;
import com.digithink.zsretail.store.service.ExchangeService;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, exchange part 1b (docs/roadmap/exchange.md): POST /exchange, the goods given back and the new ticket in one
 * transaction (ExchangeService). A store only (the store's WAR). The right is the return's: MAKE_RETURN, the role's or a
 * badge's grant (returnRequest.tillGrant); 3.9.1: ISSUE_RETURN_VOUCHER too when the rest is kept as a voucher
 * (returnRequest.typeGrant, or the same badge); the new ticket's discounts ask theirs as at a sale (saleRequest's grants).
 * <p>
 * The answer: {@code exchange} (credit, creditUsed, newTotal, differencePaid, rest, restMode NONE / KEPT_AS_VOUCHER /
 * FORFEITED, voucherNumber, forfeitedAmount), {@code returnHeader} (as process-return answers, its voucher with the
 * amount used by the new ticket), {@code sale} (as process-sale answers: the receipt's data). Refusals: ExchangeRefusal's
 * codes, and the return's and the sale's as process-return and process-sale answer them; nothing saved.
 */
@RestController
@RequestMapping("exchange")
@Log4j2
public class ExchangeAPI {

	@Autowired
	private ExchangeService exchangeService;

	@Autowired
	private CurrentUserProvider currentUserProvider;

	@Autowired
	private SalesHeaderAPI salesHeaderAPI;

	@Autowired
	private ReturnHeaderAPI returnHeaderAPI;

	@Autowired(required = false)
	private TillEvents tillEvents;

	@PostMapping
	public ResponseEntity<?> exchange(@RequestBody ExchangeRequestDTO request) {
		try {
			UserAccount currentUser = currentUserProvider.getCurrentUser();
			ExchangeService.Result result = exchangeService.exchange(request, currentUser);
			Map<String, Object> answer = new LinkedHashMap<>();
			answer.put("exchange", summary(result));
			answer.put("returnHeader", returnHeaderAPI.returnAnswer(result.getReturnHeader()));
			answer.put("sale", salesHeaderAPI.saleAnswer(result.getSale()));
			return ResponseEntity.ok(answer);
		} catch (ExchangeRefusal e) {
			log.warn("ExchangeAPI: refusal {}: {}", e.getCode(), e.getMessage());
			if (tillEvents != null) { // 3.7.0: a refusal between stores (FOREIGN_*), at once
				tillEvents.foreignReturnRefused(request.getReturnRequest() == null ? null
						: request.getReturnRequest().getTicketNumber(), e, "Échange");
			}
			return ResponseEntity.status(e.getStatus()).body(e.body());
		} catch (com.digithink.zsretail.store.seller.SellerRefusal e) {
			log.warn("ExchangeAPI: seller refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.getStatus()).body(e.body());
		} catch (ConventionSaleRefusal e) {
			log.warn("ExchangeAPI: convention refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.status()).body(e.body());
		} catch (MemberSaleRefusal e) { // 3.10.0, B4: the new ticket's member price, the whole exchange rolled back
			log.warn("ExchangeAPI: member price refusal {}: {}", e.getCode(), e.getMessage());
			if (tillEvents != null) {
				tillEvents.memberPriceRefused(e, "Échange", request.getSaleRequest() == null ? null
						: request.getSaleRequest().getCartId());
			}
			return ResponseEntity.status(MemberSaleRefusal.STATUS).body(e.body());
		} catch (ItemDiscountChangedRefusal e) { // 3.12.0: {error, code, params}, the whole exchange rolled back
			log.warn("ExchangeAPI: item discount refusal: {} {}", e.getMessage(), e.getParams());
			if (tillEvents != null) {
				tillEvents.itemDiscountRefused(e, "Échange", request.getSaleRequest() == null ? null
						: request.getSaleRequest().getCartId());
			}
			return ResponseEntity.status(ItemDiscountChangedRefusal.STATUS).body(e.body());
		} catch (TillRightRequiredException e) {
			log.warn("ExchangeAPI: till right required: " + e.getMessage());
			if (tillEvents != null) tillEvents.tillRightRefused(e, "Échange");
			return e.response();
		} catch (LoyaltyRedeemRefusal e) {
			log.warn("ExchangeAPI: loyalty refusal {}: {}", e.getCode(), e.getMessage());
			return ResponseEntity.badRequest().body(e.body());
		} catch (IllegalArgumentException e) {
			log.error("ExchangeAPI: validation error: " + e.getMessage(), e);
			return ResponseEntity.badRequest().body(error(e.getMessage()));
		} catch (com.digithink.zsretail.core.exception.InsufficientStockException e) {
			log.warn("ExchangeAPI: insufficient stock: itemId={}", e.getItemId());
			return ResponseEntity.badRequest().body(error(e.getMessage()));
		} catch (IllegalStateException e) {
			log.error("ExchangeAPI: state error: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.CONFLICT).body(error(e.getMessage()));
		} catch (Exception e) {
			log.error("ExchangeAPI: error: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(error(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
		}
	}

	/** The figures of the exchange, for the till's screen and its prints. */
	static Map<String, Object> summary(ExchangeService.Result result) {
		Map<String, Object> exchange = new LinkedHashMap<>();
		exchange.put("credit", result.getCredit());
		exchange.put("creditUsed", result.getCreditUsed());
		exchange.put("newTotal", result.getSale().getTotalAmount());
		exchange.put("differencePaid", result.getDifferencePaid());
		exchange.put("rest", result.getRest());
		exchange.put("restMode", result.getRestMode().name());
		ReturnVoucher voucher = result.getVoucher();
		exchange.put("voucherNumber", voucher == null ? null : voucher.getVoucherNumber());
		exchange.put("forfeitedAmount", voucher == null ? null : voucher.getForfeitedAmount());
		exchange.put("returnId", result.getReturnHeader().getId());
		exchange.put("salesHeaderId", result.getSale().getId());
		return exchange;
	}

	/** As process-sale and process-return answer an error that has no code: the bare message (_BaseController). */
	private static String error(String message) {
		return message;
	}
}
