package com.digithink.zsretail.store.posmachine.controller;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import com.digithink.zsretail.core.config.PosPageNumber;
import com.digithink.zsretail.store.controller.ExchangeAPI;
import com.digithink.zsretail.store.controller.SalesHeaderAPI;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.log4j.Log4j2;

/**
 * 3.12.0: a POS page left open across an update computes its totals with the old rules (it loses a "buy A, get B" when a
 * code is typed at the payment: 200 paid instead of 150). The POS page says its number with each sale, hold and update
 * (header {@link PosPageNumber#HEADER}); a page without a number, or below {@link PosPageNumber#MINIMUM}, is answered 409
 * {"error", "code": POS_PAGE_OLD, "params": {"page", "minimum"}} before the controller runs, nothing written. The minimum
 * itself and any higher number go on, whatever the versions of the front and of the back end.
 * <p>
 * The page of before 3.12.0 does not know the code and shows "error" as it is: the text is therefore in the three
 * languages. The new page shows serverErrors.POS_PAGE_OLD. No query. docs/deploy-note.md.
 */
@Component
@Log4j2
public class PosPageGuard implements HandlerInterceptor {

	public static final String CODE = "POS_PAGE_OLD";

	/**
	 * What a page can only see in its own language of today: French, English, Arabic. Short: the page of 3.11.0 shows it for
	 * 3 seconds, and nothing here can change that.
	 */
	static final String MESSAGE = "Rechargez la page (F5), puis scannez à nouveau."
			+ " / Reload the page (F5), then scan again."
			+ " / أعد تحميل الصفحة (F5) ثم امسح من جديد.";

	/** Where the totals computed by the page are saved. */
	static final Map<Class<?>, Set<String>> CHECKED = checked();

	private final int minimum;
	private final ObjectMapper json = new ObjectMapper();

	public PosPageGuard() {
		this(PosPageNumber.MINIMUM);
	}

	/** For the tests: another minimum. */
	PosPageGuard(int minimum) {
		this.minimum = minimum;
	}

	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
		if (!isChecked(handler)) {
			return true;
		}
		int page = PosPageNumber.read(request.getHeader(PosPageNumber.HEADER));
		if (page >= minimum) {
			return true;
		}
		log.warn("Refused from {}: the POS page's number is {}, the minimum {} ({} {})", request.getRemoteAddr(),
				page == 0 ? "not said" : page, minimum, request.getMethod(), request.getRequestURI());
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("page", page);
		params.put("minimum", minimum);
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", MESSAGE);
		body.put("code", CODE);
		body.put("params", params);
		response.setStatus(HttpStatus.CONFLICT.value());
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.setCharacterEncoding("UTF-8");
		json.writeValue(response.getWriter(), body);
		return false;
	}

	private static boolean isChecked(Object handler) {
		if (!(handler instanceof HandlerMethod)) {
			return false;
		}
		HandlerMethod method = (HandlerMethod) handler;
		Set<String> names = CHECKED.get(method.getBeanType());
		return names != null && names.contains(method.getMethod().getName());
	}

	private static Map<Class<?>, Set<String>> checked() {
		Map<Class<?>, Set<String>> map = new LinkedHashMap<>();
		map.put(SalesHeaderAPI.class, new HashSet<>(Arrays.asList("processSale", "completePendingSale", "savePendingSale",
				"updatePendingSale", "splitAndPay")));
		map.put(ExchangeAPI.class, Collections.singleton("exchange"));
		return Collections.unmodifiableMap(map);
	}
}
