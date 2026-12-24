package com.digithink.zsretail.store.posmachine.controller;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import com.digithink.zsretail.store.controller.ExchangeAPI;
import com.digithink.zsretail.store.controller.SalesHeaderAPI;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.log4j.Log4j2;

/**
 * 3.12.0: a POS page left open across an update computes its totals with the old rules (it loses a "buy A, get B" when a
 * code is typed at the payment: 200 paid instead of 150). The POS page says its version with each sale, hold and update
 * (header {@link #HEADER}, ZSRetail-Front src/libs/page-version.js); a page without a version, or of another one, is
 * answered 409 {"error", "code": POS_PAGE_OLD, "params": {"page", "server"}} before the controller runs, nothing written.
 * <p>
 * The page of before 3.12.0 does not know the code and shows "error" as it is: the text is therefore in the three
 * languages. The new page shows serverErrors.POS_PAGE_OLD. No query. docs/deploy-note.md.
 */
@Component
@Log4j2
public class PosPageVersionGuard implements HandlerInterceptor {

	public static final String HEADER = "X-Pos-Page-Version";
	public static final String CODE = "POS_PAGE_OLD";

	/** What a page can only see in its own language of today: French, English, Arabic. */
	static final String MESSAGE = "Page de caisse à recharger : appuyez sur F5, puis scannez à nouveau les articles."
			+ " / POS page to reload: press F5, then scan the items again."
			+ " / يجب إعادة تحميل صفحة الصندوق: اضغط على F5 ثم امسح المواد من جديد.";

	/** Where the totals computed by the page are saved. */
	static final Map<Class<?>, Set<String>> CHECKED = checked();

	private final String version;
	private final ObjectMapper json = new ObjectMapper();

	public PosPageVersionGuard(@Value("${app.version:unknown}") String version) {
		this.version = version == null ? "" : version.trim();
	}

	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
		if (!isChecked(handler) || !versionKnown()) {
			return true;
		}
		String page = request.getHeader(HEADER);
		if (page != null && version.equals(page.trim())) {
			return true;
		}
		log.warn("Refused from {}: the POS page's version is {}, the back end's {} ({} {})", request.getRemoteAddr(),
				page == null ? "not said" : page, version, request.getMethod(), request.getRequestURI());
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("page", page);
		params.put("server", version);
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

	/** A back end that does not know its own version (a class folder started without the build's filter) refuses nobody. */
	private boolean versionKnown() {
		return !version.isEmpty() && Character.isDigit(version.charAt(0));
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
