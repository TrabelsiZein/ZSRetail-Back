package com.digithink.zsretail.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.web.MockHttpServletResponse;

import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.config.PosPageNumber;
import com.digithink.zsretail.store.posmachine.model.PosMachine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.LoyaltyMemberRepository;
import com.digithink.zsretail.core.repository.LoyaltyProgramRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.store.posmachine.repository.PosMachineRepository;
import com.digithink.zsretail.core.security.ApiRightsLog;
import com.digithink.zsretail.core.security.SecurityParams;
import com.digithink.zsretail.core.security.SignInPath;
import com.digithink.zsretail.core.support.WholeContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0, the rights of the API, step 3, by the real path (WholeContext, its sign-in, its database): a whole day of a cashier
 * and of a responsible makes no line in the log and loses no action, on a store alone and on a store of a head office, in LOG
 * and in REFUSE. What a cashier must not change: one line in LOG, 403 and nothing changed in REFUSE.
 */
class ApiRightsDayTest {

	private static final String[] ALONE = { "ownership.catalogue=LOCAL", "ownership.supply=LOCAL", "ownership.promotions=LOCAL",
			"ownership.loyalty=LOCAL", "storeorders.enabled=false", "sales.upstream=", "rfid.enabled=true", "warranty.enabled=true",
			"eventlog.enabled=true", "convention.enabled=true", "seller.enabled=true", "communication.enabled=true",
			"pos.table-management.enabled=true" };

	private static final String[] OF_A_HEAD_OFFICE = { "eventlog.enabled=true" };

	@TempDir
	Path folder;

	@ParameterizedTest(name = "alone: {0}, apirights.mode={1}")
	@CsvSource({ "true, LOG", "true, REFUSE", "false, LOG", "false, REFUSE" })
	@DisplayName("A day of a cashier and of a responsible; what each one may not do")
	void day(boolean alone, String mode) {
		List<String> lines = new ArrayList<>(java.util.Arrays.asList(alone ? ALONE : OF_A_HEAD_OFFICE));
		lines.add("apirights.mode=" + mode);
		WholeContext.of(StoreApplication.class, "store", "zen-store.properties", folder, context -> {
			try (ApiRightsLog log = new ApiRightsLog(context)) {
				new Day(context, log, alone, "REFUSE".equals(mode)).run();
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		}, lines.toArray(new String[0]));
	}

	private final class Day {

		private final ConfigurableApplicationContext context;
		private final SignInPath path;
		private final ApiRightsLog log;
		private final boolean alone;
		private final boolean refuse;
		private final ObjectMapper json = new ObjectMapper();
		private final List<String> failed = new ArrayList<>();
		private String token;
		private long item, other, cash, card, customer;

		Day(ConfigurableApplicationContext context, ApiRightsLog log, boolean alone, boolean refuse) {
			this.context = context;
			this.log = log;
			this.alone = alone;
			this.refuse = refuse;
			this.path = new SignInPath(context, false, folder);
		}

		void run() throws Exception {
			prepare();
			long session = cashier();
			responsible(session);
			assertEquals(Collections.emptyList(), failed, "an action of the day was refused");
			assertEquals(Collections.emptyList(), log.said(), "a day of work says nothing");
			notHis();
			everyAddress();
		}

		// ─── The store ───────────────────────────────────────────────

		private void prepare() {
			path.headers.put(PosPageNumber.HEADER, "99");
			path.setting("PASSENGER_CUSTOMER", "PASS");
			path.setting("DEFAULT_LOCATION", "MAG");
			path.setting("CASH_DRAWER_OWNER", "POS_MACHINE");
			path.setting("PENDING_TICKETS_ENABLED", "true");
			path.setting("POS_MANAGEMENT_FOR_CASHIERS", "true");
			path.setting("POS_MANAGEMENT_BADGE", "true");
			path.setting("DRAWER_OPEN_BUTTON", "true");
			path.setting("ENABLE_SIMPLE_RETURN", "true");
			path.setting("EXCHANGE_ENABLED", "true");
			PosMachine machine = new PosMachine();
			machine.setName("Caisse 1");
			machine.setIpAddress("127.0.0.1");
			context.getBean(PosMachineRepository.class).save(machine);
			Customer passenger = new Customer();
			passenger.setCustomerCode("PASS");
			passenger.setName("Passager");
			passenger.setPhone("0");
			customer = context.getBean(CustomerRepository.class).save(passenger).getId();
			item = item("A1");
			other = item("A2");
			cash = method("CASH", PaymentMethodType.CLIENT_ESPECES);
			card = method("CARD", PaymentMethodType.CLIENT_TPE);
			method("BON", PaymentMethodType.RETURN_VOUCHER);
			LoyaltyProgram program = new LoyaltyProgram();
			program.setProgramCode("FID");
			program.setName("Fidélité");
			program.setStartDate(java.time.LocalDate.now().minusDays(1));
			context.getBean(LoyaltyProgramRepository.class).save(program);
			for (String login : new String[] { SignInPath.CASHIER, SignInPath.RESPONSIBLE }) {
				UserAccount user = path.account(login);
				user.setBadgeCode("BADGE-" + login);
				user.setBadgeRevoked(false);
				path.users.save(user);
			}
		}

		private long item(String code) {
			Item item = new Item();
			item.setItemCode(code);
			item.setName("Article " + code);
			item.setUnitPrice(100.0);
			item.setDefaultVAT(19);
			item.setStockQuantity(new BigDecimal(50));
			return context.getBean(ItemRepository.class).save(item).getId();
		}

		private long method(String code, PaymentMethodType type) {
			PaymentMethod method = new PaymentMethod();
			method.setCode(code);
			method.setName(code);
			method.setType(type);
			return context.getBean(PaymentMethodRepository.class).save(method).getId();
		}

		// ─── The calls ───────────────────────────────────────────────

		private void signIn(String login) {
			token = path.signIn(login, SignInPath.password(login));
			assertNotNull(token);
		}

		/** An action of the day: it must succeed. The body with ' for ". */
		private JsonNode ok(String address, String body) throws Exception {
			MockHttpServletResponse answer = path.call(address, token, body.replace('\'', '"'));
			if (answer.getStatus() >= 300) {
				failed.add(address + " -> " + SignInPath.text(answer));
			}
			return answer.getStatus() < 300 && !answer.getContentAsString().isEmpty() ? json.readTree(answer.getContentAsString())
					: json.createObjectNode();
		}

		/** An action whose end needs a machine or the head office: anything but a missing right. */
		private void passes(String address, String body) {
			MockHttpServletResponse answer = path.call(address, token, body.replace('\'', '"'));
			if (ApiRightsLog.missing(path, answer)) {
				failed.add(address + " -> " + SignInPath.text(answer));
			}
		}

		private String sale(int pieces, long method) {
			double ht = 100 * pieces, ttc = 119 * pieces;
			return "{'subtotal':" + ht + ",'taxAmount':" + (ttc - ht) + ",'totalAmount':" + ttc + ",'paidAmount':" + ttc
					+ ",'changeAmount':0,'lines':[" + line(item, pieces) + "],'payments':[{'paymentMethodId':" + method + ",'amount':"
					+ ttc + "}]}";
		}

		private String line(long of, int pieces) {
			return "{'itemId':" + of + ",'quantity':" + pieces + ",'unitPrice':100,'lineTotal':" + 100 * pieces
					+ ",'vatPercent':19,'vatAmount':" + 19 * pieces + ",'unitPriceIncludingVat':119,'lineTotalIncludingVat':" + 119 * pieces
					+ "}";
		}

		private String held() {
			return "{'subtotal':200,'taxAmount':38,'totalAmount':238,'lines':[" + line(item, 1) + "," + line(other, 1) + "]}";
		}

		// ─── The day of a cashier ────────────────────────────────────

		private long cashier() throws Exception {
			passes("POST /login/badge", "{'badgeCode':'BADGE-cash1'}"); // the badge at the login page: SignInPathTest
			signIn(SignInPath.CASHIER);
			passes("POST /cashier-session/drawer/opening", "{}");
			long session = ok("POST /cashier-session/open", "{'openingCash':100}").path("id").asLong();

			String cart = "{'customerId':" + customer + ",'cartTotal':119,'cartItems':[{'itemId':" + item
					+ ",'quantity':1,'unitPrice':119}]}";
			String one = "{'itemId':" + item + ",'quantity':1,'customerId':" + customer + "}";
			ok("POST /price-calculate", one);
			ok("POST /price-calculate/cart", cart);
			passes("POST /price-calculate/explain", one);
			passes("POST /price-calculate/failed", "{'itemId':" + item + "}");
			if (alone) {
				passes("POST /rfid/read", "{}");
				passes("POST /rfid/pos-read", "{}");
			}

			// sales, held tickets
			JsonNode first = ok("POST /sales-header/process-sale", sale(2, cash));
			ok("POST /sales-header/process-sale", sale(1, card));
			JsonNode waiting = ok("POST /sales-header/save-pending", held());
			ok("GET /sales-header/pending-sales", "{}");
			ok("POST /sales-header/update-pending/" + waiting.path("id").asLong(), sale(1, cash));
			ok("POST /sales-header/complete-pending/" + waiting.path("id").asLong(), sale(1, cash));
			JsonNode dropped = ok("POST /sales-header/save-pending", held());
			ok("POST /badge/scan", "{'badgeCode':'BADGE-resp1','permission':'EMPTY_CART','forRequest':true}");
			ok("POST /sales-header/cancel-pending/" + dropped.path("id").asLong(), "{}");
			if (alone) { // the tables
				String table = held().replace("{'subtotal'", "{'tableNumber':1,'subtotal'");
				long ticket = ok("POST /sales-header/save-pending", table).path("id").asLong();
				ok("PATCH /sales-header/" + ticket + "/table-number", "{'tableNumber':2}");
				long part = ok("GET /sales-header/" + ticket + "/details", "{}").path("salesLines").path(0).path("id").asLong();
				ok("POST /sales-header/split-preview/" + ticket, "{'selectedLineIds':[" + part + "]}");
				ok("POST /sales-header/split-and-pay/" + ticket, "{'selectedLineIds':[" + part
						+ "],'subtotal':100,'taxAmount':19,'totalAmount':119,'paidAmount':119,'changeAmount':0,'payments':[{'paymentMethodId':"
						+ cash + ",'amount':119}]}");
				ok("POST /sales-header/complete-pending/" + ticket, sale(1, cash));
			}

			// a return, an exchange
			String number = first.path("salesNumber").asText();
			ok("POST /badge/pass", "{'action':'MAKE_RETURN'}");
			JsonNode bought = ok("GET /return-header/ticket-details?ticketNumber=" + number, "{}");
			long line = bought.findPath("salesLines").path(0).path("id").asLong();
			String back = "'ticketNumber':'" + number + "','returnLines':[{'salesLineId':" + line + ",'lineNo':1,'quantity':1}]";
			ok("POST /return-header/process-return", "{'returnType':'SIMPLE_RETURN'," + back + "}");
			ok("POST /exchange", "{'returnRequest':{'returnType':'RETURN_VOUCHER'," + back + "},'saleRequest':"
					+ sale(2, cash).replace("'amount':238.0", "'amount':119.0") + "}"); // one piece back, two taken

			// the drawer, a cash movement with a responsible's badge, a member, the events, a visit of a responsible
			passes("POST /cashier-session/" + session + "/drawer-opening", "{'from':'CLOSING'}");
			passes("POST /cashier-session/drawer/take", "{}");
			passes("POST /cashier-session/drawer/leave", "{'sessionId':" + session + "}");
			String grant = ok("POST /badge/scan", "{'badgeCode':'BADGE-resp1','permission':'CASH_MOVEMENT'}").findPath("token").asText();
			ok("POST /cash-movement", "{'type':'APPORT','amount':10,'tillGrant':'" + grant + "'}");
			String member = "{'cardNumber':'C-1','firstName':'Ali','lastName':'Ben','phone':'20111222'}";
			if (alone) {
				ok("POST /loyalty/member", member);
			} else {
				passes("POST /loyalty/member", member); // the head office does not answer here
			}
			ok("POST /event-log/batch", "{'events':[]}");
			String till = token;
			String visit = ok("POST /pos-access", "{'mode':'BADGE','badgeCode':'BADGE-resp1'}").path("token").asText();
			token = SecurityParams.HEADER_PREFIX + visit;
			ok("GET /general-setup", "{}");
			passes("POST /pos-access/end", "{}");
			token = till;

			ok("GET /cashier-session/current", "{}");
			passes("POST /cashier-session/close", "{'notes':'','cashCountLines':[{'denominationValue':1,'quantity':1,'paymentMethodId':" + cash + "}]}");
			ok("POST /cashier-session/close", "{'notes':'','discrepancyConfirmed':true,'cashCountLines':[{'denominationValue':1,'quantity':1,'paymentMethodId':"
					+ cash + "}]}");
			passes("POST /logout", "{}");
			return session;
		}

		// ─── The day of a responsible ────────────────────────────────

		private void responsible(long session) throws Exception {
			signIn(SignInPath.RESPONSIBLE);
			long machine = context.getBean(PosMachineRepository.class).findAll().get(0).getId();
			passes("POST /cashier-session/open-machine", "{'posMachineId':" + machine + ",'openingCash':50}");
			passes("POST /cashier-session/" + session + "/drawer-opening", "{'from':'FINAL_CLOSING'}");
			ok("POST /cashier-session/verify", "{'sessionId':" + session
					+ ",'responsibleClosureCash':1,'verificationNotes':'','paymentDetails':[],'drawerWithdrawal':{'choice':'ALL'}}");

			// Tickets history
			long ticket = ok("GET /sales-header/history?page=0&size=50", "{}").path("content").path(0).path("id").asLong();
			passes("POST /sales-header/" + ticket + "/prepare-invoice", "{'fiscalRegistration':'1234567A','invoiceCustomerName':'Client'}");
			passes("POST /admin/invoices/from-ticket/" + ticket, "{}");
			if (alone) {
				passes("POST /warranty", "{}");
				passes("POST /loyalty/programs", "{}");
				ok("POST /item/" + item + "/adjust-stock", "{'delta':10,'reason':'Comptage','notes':'Comptage'}");
				JsonNode sheet = ok("GET /item/" + other, "{}");
				ok("PUT /item/" + other, json.writeValueAsString(((com.fasterxml.jackson.databind.node.ObjectNode) sheet).put("unitPrice", 110)));
				ok("POST /promotion", promotion());
				ok("POST /vendor", "{'vendorCode':'F1','name':'Fournisseur','phone':'1'}");
				passes("POST /purchase-header/process-purchase", "{'lines':[]}");
				passes("POST /member-function", "{'code':'M','name':'Moniteur'}");
				LoyaltyMember member = context.getBean(LoyaltyMemberRepository.class).findAll().get(0);
				ok("POST /loyalty/member/" + member.getId() + "/adjust", "{'delta':10,'reason':'Geste','notes':'Geste'}");
				passes("POST /item-barcode", "{'item':{'id':" + item + "},'barcode':'6190000000017'}");
			}
			ok("POST /customer", "{'customerCode':'C1','name':'Client 1','phone':'20'}");
			passes("POST /item-family", "{'code':'F','name':'Famille'}");

			// at the till too, with their own session
			ok("POST /cashier-session/open", "{'openingCash':0}");
			ok("POST /sales-header/process-sale", sale(1, cash));
			ok("POST /cash-movement", "{'type':'PRELEVEMENT','amount':5,'note':'x','authorisationNumber':'1'}");
			ok("POST /cashier-session/close", "{'notes':'','discrepancyConfirmed':true,'cashCountLines':[{'denominationValue':1,'quantity':114,'paymentMethodId':"
					+ cash + "}]}");
		}

		private String promotion() {
			return "{'code':'P1','name':'Promo','promotionType':'CART_DISCOUNT','scope':'CART','benefitType':'PERCENTAGE_DISCOUNT','discountPercentage':5,'active':true,'requiresCode':false,'priority':0}";
		}

		// ─── What a cashier may not do ───────────────────────────────

		private void notHis() throws Exception {
			signIn(SignInPath.CASHIER);
			log.newDay();
			ItemRepository items = context.getBean(ItemRepository.class);
			long setting = context.getBean(GeneralSetupRepository.class).findByCode("DEFAULT_LOCATION").map(GeneralSetup::getId).get();
			long before = items.count();
			String[][] calls = {
					{ "PUT /item/" + item, "{'id':" + item + ",'itemCode':'A1','name':'Article A1','unitPrice':1,'defaultVAT':19,'showInPos':true}",
							"PUT /item/{id}", "read:admin-item-management" },
					{ "POST /item", "{'itemCode':'A9','name':'A9'}", "POST /item", "read:admin-item-management" },
					{ "POST /promotion", promotion().replace("P1", "P9"), "POST /promotion", "read:admin-promotions" },
					{ "POST /item/" + item + "/adjust-stock", "{'delta':7,'reason':'x','notes':'x'}",
							"POST /item/{id}/adjust-stock", "read:admin-item-management" },
					{ "POST /loyalty/member/1/adjust", "{'delta':900,'reason':'x','notes':'x'}", "POST /loyalty/member/{id}/adjust",
							"read:admin-loyalty-members" },
					{ "PUT /general-setup/" + setting, "{'valeur':'X'}", "PUT /general-setup/{id}", "read:admin-general-setup" } };
			for (String[] call : calls) {
				String said = "Rights of the API: " + call[2] + " needs " + call[3] + "; user cash1, role POS_USER ("
						+ (refuse ? "refused)" : "it passed, apirights.mode=LOG)");
				MockHttpServletResponse answer = path.call(call[0], token, call[1].replace('\'', '"'));
				assertEquals(refuse, ApiRightsLog.missing(path, answer),
						call[0] + " -> " + SignInPath.text(answer));
				assertEquals(Collections.singletonList(said), log.said());
				path.call(call[0], token, call[1].replace('\'', '"'));
				assertEquals(Collections.emptyList(), log.said(), "once a day");
			}
			if (refuse) {
				assertEquals(100.0, items.findById(item).get().getUnitPrice(), "the price did not change");
				assertEquals(before, items.count(), "no item was created");
			} else if (alone) {
				assertEquals(1.0, items.findById(item).get().getUnitPrice(), "LOG refuses nothing: as before");
			}
		}

		/** The three roles on every address of this store: the log and the answers say what the list says. */
		private void everyAddress() {
			for (String login : new String[] { SignInPath.ADMIN, SignInPath.RESPONSIBLE, SignInPath.CASHIER }) {
				signIn(login);
				Set<String> wrong = log.differences(path, login, token, refuse);
				assertTrue(wrong.isEmpty(), login + ": " + String.join("\n", wrong));
			}
		}
	}
}
