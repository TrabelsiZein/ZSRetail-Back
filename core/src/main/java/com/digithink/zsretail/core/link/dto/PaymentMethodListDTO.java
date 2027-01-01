package com.digithink.zsretail.core.link.dto;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.model.AcceptedTicket;
import com.digithink.zsretail.core.model.BarcodeLayout;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodBehaviour;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.service.PaymentMethodOldCodes;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.12.0 (ZEN): the payment methods of a head office as its stores receive them: one record of the copies down
 * PAYMENT_METHODS, the whole list with the accepted tickets and the settings of the cards. Applied whole or not at all, so
 * "not in the list" always means "switched off". The version is computed from the content: the same list has the same version, a
 * list put back by a restored backup has its own. The type, the behaviour are texts: a store that does not know a value says
 * it instead of failing to read the page.
 */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class PaymentMethodListDTO {

	/** The code of the one record. */
	public static final String CODE = "ALL";

	private static final ObjectMapper MAPPER = JsonMapper.builder().enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
			.build();

	private String code = CODE;

	private String version;

	private List<Method> methods = new ArrayList<>();

	/** General setup's rows of the cards, by code (PaymentMethodService.settingCodes). */
	private Map<String, String> settings = new TreeMap<>();

	@Data
	@NoArgsConstructor
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class Method {
		private String code;
		/**
		 * 3.14.0: the codes a method without a type had before, the oldest first: a store finds its row by them. Absent when there
		 * is none, so the version of a list without old codes is the one of before. A store before 3.14.0 ignores them.
		 */
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private List<String> oldCodes;
		private String name;
		private String description;
		/** PaymentMethodType; null: a method added by the head office. */
		private String type;
		/** PaymentMethodBehaviour. */
		private String behaviour;
		private int displayOrder;
		private boolean active;
		private boolean sendToErp;
		private boolean givesLoyaltyPoints;
		private boolean showSystemAmountAtCount;
		private boolean requiresConfirmation;
		private Integer titleNumberLength;
		private boolean askTitleNumber;
		private boolean requireTitleNumber;
		private boolean requireDueDate;
		private boolean requireDrawerName;
		private boolean requireIssuingBank;
		private List<Ticket> tickets = new ArrayList<>();
	}

	/** An accepted ticket of a scanned-tickets method; known by its code and the length of its barcode. */
	@Data
	@NoArgsConstructor
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class Ticket {
		private String ticketCode;
		private String issuerName;
		/** Two decimals. */
		private String deductionPercent;
		private Integer validityMonths;
		private boolean active;
		private BarcodeLayout layout;
	}

	/** The list of these rows, sorted, with its version; an empty column has the value the application gives it. */
	public static PaymentMethodListDTO of(Collection<PaymentMethod> methods, Collection<AcceptedTicket> tickets,
			Map<String, String> settings) {
		PaymentMethodListDTO list = new PaymentMethodListDTO();
		for (PaymentMethod method : methods) {
			Method copy = copy(method, tickets.stream().filter(line -> method.getId().equals(line.getPaymentMethodId()))
					.map(PaymentMethodListDTO::copy).sorted(Comparator.comparing(Ticket::getTicketCode)
							.thenComparing(ticket -> String.valueOf(ticket.getLayout().getBarcodeLength())))
					.collect(Collectors.toList()));
			List<String> oldCodes = PaymentMethodOldCodes.of(method);
			copy.oldCodes = method.getType() != null || oldCodes.isEmpty() ? null : oldCodes;
			list.methods.add(copy);
		}
		list.methods.sort(Comparator.comparing(Method::getCode));
		settings.forEach((key, value) -> list.settings.put(key, value == null ? "" : value.trim()));
		list.version = list.versionOfContent();
		return list;
	}

	/** The method as it is, without its old codes ({@link #of} adds them): what a store compares and writes. */
	public static Method copy(PaymentMethod from, List<Ticket> tickets) {
		Method to = new Method();
		to.code = from.getCode();
		to.name = from.getName();
		to.description = from.getDescription();
		to.type = from.getType() == null ? null : from.getType().name();
		to.behaviour = (from.getBehaviour() == null ? PaymentMethodBehaviour.AMOUNT : from.getBehaviour()).name();
		to.displayOrder = from.getDisplayOrder() == null ? 0 : from.getDisplayOrder();
		to.active = !Boolean.FALSE.equals(from.getActive());
		to.sendToErp = !Boolean.FALSE.equals(from.getSendToErp()) && from.getType() != PaymentMethodType.RETURN_VOUCHER;
		to.givesLoyaltyPoints = !Boolean.FALSE.equals(from.getGivesLoyaltyPoints());
		to.showSystemAmountAtCount = from.showsSystemAmountAtCount();
		to.requiresConfirmation = Boolean.TRUE.equals(from.getRequiresConfirmation());
		to.titleNumberLength = from.getTitleNumberLength();
		to.askTitleNumber = Boolean.TRUE.equals(from.getAskTitleNumber());
		to.requireTitleNumber = Boolean.TRUE.equals(from.getRequireTitleNumber());
		to.requireDueDate = Boolean.TRUE.equals(from.getRequireDueDate());
		to.requireDrawerName = Boolean.TRUE.equals(from.getRequireDrawerName());
		to.requireIssuingBank = Boolean.TRUE.equals(from.getRequireIssuingBank());
		to.tickets = tickets;
		return to;
	}

	public static Ticket copy(AcceptedTicket from) {
		Ticket to = new Ticket();
		to.ticketCode = from.getTicketCode();
		to.issuerName = from.getIssuerName();
		BigDecimal deduction = from.getDeductionPercent() == null ? BigDecimal.ZERO : from.getDeductionPercent();
		to.deductionPercent = deduction.setScale(2, RoundingMode.HALF_UP).toPlainString();
		to.validityMonths = from.getValidityMonths();
		to.active = !Boolean.FALSE.equals(from.getActive());
		to.layout = from.getLayout() == null ? BarcodeLayout.standard() : from.getLayout();
		return to;
	}

	/** 16 characters of the SHA-256 of everything but the version. */
	private String versionOfContent() {
		try {
			Map<String, Object> content = new TreeMap<>();
			content.put("methods", methods);
			content.put("settings", settings);
			byte[] hash = MessageDigest.getInstance("SHA-256")
					.digest(MAPPER.writeValueAsString(content).getBytes(StandardCharsets.UTF_8));
			StringBuilder text = new StringBuilder();
			for (int i = 0; i < 8; i++) {
				text.append(String.format("%02x", hash[i]));
			}
			return text.toString();
		} catch (JsonProcessingException | NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
