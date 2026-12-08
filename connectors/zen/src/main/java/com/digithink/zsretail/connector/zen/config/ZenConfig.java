package com.digithink.zsretail.connector.zen.config;

import java.io.IOException;
import java.util.regex.Pattern;

import org.apache.http.auth.AuthScope;
import org.apache.http.auth.NTCredentials;
import org.apache.http.client.CredentialsProvider;
import org.apache.http.impl.client.BasicCredentialsProvider;
import org.apache.http.impl.client.HttpClientBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.erp.api.ErpCallRecorder;
import com.digithink.zsretail.connector.zen.ZenConnectorDescriptor;
import com.digithink.zsretail.connector.zen.client.ZenRestClient;
import com.digithink.zsretail.connector.zen.mapper.ZenOrderFields;
import com.digithink.zsretail.erp.api.ConditionalOnErpConnector;
import com.digithink.zsretail.erp.api.ErpConnectors;

/**
 * Item variants (ZEN), step 8: the HTTP client of ZEN's connector. NTLM, as the other NAV connectors, with the two
 * timeouts of the settings, and an interceptor that refuses any method other than GET before it leaves (3.1.1: but a
 * POST to the sales orders page commandesVente and to the lines of one of its orders, the stores' orders): this connector
 * writes nothing else to the ERP. Exists only with erp.connector=zen; its own bean name, so no other RestTemplate is
 * affected. 3.7.0, ZEN own stores (steps Z4 and Z5): on a ZEN own store only, also a POST to salesOrders (a ticket) and
 * to shipAndInvoice (its invoice), and a PATCH of one sales order by its id (its invoice fields); a short-timeout
 * RestTemplate for the calls someone waits for (ErpQuickCalls, the "invoice now" click). Steps Z6 and Z7: also a POST
 * to salesReturnOrders (a return) and to posClosings (a session's closing with its payments). Steps Z8 and Z9: a PATCH
 * of one transfer line by its ids (its qtyToReceive) and a POST to receiveTransfer (the receipt), through a receipt's
 * RestTemplate of its own, as ParaFendri's.
 */
@Configuration
@ConditionalOnErpConnector(ZenConnectorDescriptor.NAME)
public class ZenConfig {

	public static final String REST_TEMPLATE = "zenRestTemplate";

	@Bean(REST_TEMPLATE)
	public RestTemplate zenRestTemplate(ZenProperties properties, Environment environment) {
		return restTemplate(properties, ErpConnectors.isErpStore(environment));
	}

	/** 3.7.0, step Z5: the RestTemplate of a call someone waits for: the same login and guard, 5 s / 30 s. */
	public static final String QUICK_REST_TEMPLATE = "zenQuickRestTemplate";
	public static final int QUICK_CONNECT_SECONDS = 5;
	public static final int QUICK_READ_SECONDS = 30;

	@Bean(QUICK_REST_TEMPLATE)
	public RestTemplate zenQuickRestTemplate(ZenProperties properties, Environment environment) {
		return restTemplate(properties, ErpConnectors.isErpStore(environment), QUICK_CONNECT_SECONDS, QUICK_READ_SECONDS);
	}

	/**
	 * 3.7.0, step Z9: the RestTemplate of the receipt (POST receiveTransfer), whoever calls it, as ParaFendri's: the same
	 * login and guard, {@link #QUICK_CONNECT_SECONDS} s to connect (nothing sent when it fails) and {@link
	 * #RECEIPT_READ_SECONDS} s to answer (Business Central posts the whole receipt before it answers; someone waits).
	 */
	public static final String RECEIPT_REST_TEMPLATE = "zenReceiptRestTemplate";
	public static final int RECEIPT_READ_SECONDS = 120;

	@Bean(RECEIPT_REST_TEMPLATE)
	public RestTemplate zenReceiptRestTemplate(ZenProperties properties, Environment environment) {
		return restTemplate(properties, ErpConnectors.isErpStore(environment), QUICK_CONNECT_SECONDS, RECEIPT_READ_SECONDS);
	}

	/** The RestTemplate of these settings, the head office's guard (also used by the tests). */
	public static RestTemplate restTemplate(ZenProperties properties) {
		return restTemplate(properties, false);
	}

	/** The RestTemplate of these settings; storeWrites: a ZEN own store's (also used by the tests). */
	public static RestTemplate restTemplate(ZenProperties properties, boolean storeWrites) {
		return restTemplate(properties, storeWrites, properties.getConnectTimeoutSeconds(),
				properties.getReadTimeoutSeconds());
	}

	/** The RestTemplate of these settings with these timeouts, in seconds. */
	public static RestTemplate restTemplate(ZenProperties properties, boolean storeWrites, int connectSeconds,
			int readSeconds) {
		CredentialsProvider credentials = new BasicCredentialsProvider();
		credentials.setCredentials(AuthScope.ANY, new NTCredentials(properties.getUsername(), properties.getPassword(),
				null, properties.getDomain()));
		HttpComponentsClientHttpRequestFactory factory = new HttpComponentsClientHttpRequestFactory(
				HttpClientBuilder.create().setDefaultCredentialsProvider(credentials).build());
		factory.setConnectTimeout(connectSeconds * 1000);
		factory.setReadTimeout(readSeconds * 1000);
		RestTemplate template = new RestTemplate(factory);
		template.getInterceptors().add(new GetOnly(ZenOrderFields.SALES_ORDERS_PAGE, storeWrites));
		// 3.6.0: each call sent recorded in the communications log (inside an operation)
		template.getInterceptors().add(new ErpCallRecorder());
		return template;
	}

	/**
	 * Refuses every request that is not a GET, before it is sent. 3.1.1 (store orders): but a POST to the sales orders
	 * page (an address ending with /commandesVente) or to the lines of one of its orders (/commandesVente(id)/
	 * lignesCommande, when NAV refuses the lines nested in the order), the only writes of this connector.
	 */
	public static class GetOnly implements ClientHttpRequestInterceptor {

		/** The paths a POST may go to; null: none. */
		private final Pattern posts;
		/**
		 * 3.7.0: a ZEN own store's writes allowed too (salesOrders, shipAndInvoice, PATCH salesOrders(id); Z6 and Z7:
		 * salesReturnOrders, posClosings; Z9: PATCH transferOrders(id)/transferOrderLines(id), receiveTransfer).
		 */
		private final boolean storeWrites;

		/** GET only, no POST anywhere. */
		public GetOnly() {
			this(null);
		}

		/** GET, and POST to the page of this name (under the company) and to the lines of one of its orders. */
		public GetOnly(String salesOrdersPage) {
			this(salesOrdersPage, false);
		}

		/** As {@link #GetOnly(String)}, and with storeWrites a ZEN own store's writes. */
		public GetOnly(String salesOrdersPage, boolean storeWrites) {
			this.storeWrites = storeWrites;
			String name = salesOrdersPage == null ? "" : salesOrdersPage.trim();
			this.posts = name.isEmpty() ? null
					: Pattern.compile(".*/" + Pattern.quote(name) + "(\\([^/()]+\\)/"
							+ Pattern.quote(ZenOrderFields.ORDER_LINES) + ")?");
		}

		/** A POST to this path is allowed. */
		public boolean postAllowed(String path) {
			return posts != null && path != null && posts.matcher(path).matches();
		}

		@Override
		public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
				throws IOException {
			boolean salesOrder = request.getMethod() == HttpMethod.POST && postAllowed(request.getURI().getPath());
			if (request.getMethod() != HttpMethod.GET && !salesOrder && !storeWriteAllowed(request)) {
				throw new IllegalStateException("The zen connector only reads from the ERP (GET), apart from posting the"
						+ " stores' orders to their page" + (storeWrites ? ", a ZEN own store's tickets to " + ZenRestClient.SALES_ORDERS
								+ ", their invoices to " + ZenRestClient.SHIP_AND_INVOICE + ", its returns to "
								+ ZenRestClient.SALES_RETURN_ORDERS + ", its closings to " + ZenRestClient.POS_CLOSINGS
								+ ", its transfers' receipts to " + ZenRestClient.RECEIVE_TRANSFER
								+ ", the quantity to receive of one transfer line (PATCH " + ZenRestClient.TRANSFER_ORDERS
								+ "(id)/" + ZenRestClient.TRANSFER_ORDER_LINES + "(id))"
								+ " and the invoice fields of one"
								+ " sales order (PATCH " + ZenRestClient.SALES_ORDERS + "(id))" : "") + ": " + request.getMethod() + " " + request.getURI()
						+ " refused, nothing was sent.");
			}
			return execution.execute(request, body);
		}

		/**
		 * 3.7.0, steps Z4 to Z9, a ZEN own store only: a POST to salesOrders, shipAndInvoice, salesReturnOrders,
		 * posClosings or receiveTransfer (the address ends with the page, no query) or a PATCH of one sales order by its GUID (.../salesOrders(<guid>), no query).
		 */
		public boolean storeWriteAllowed(HttpRequest request) {
			String path = request.getURI().getPath();
			if (!storeWrites || path == null || request.getURI().getQuery() != null) {
				return false;
			}
			if (request.getMethod() == HttpMethod.POST) {
				return path.endsWith("/" + ZenRestClient.SALES_ORDERS) || path.endsWith("/" + ZenRestClient.SHIP_AND_INVOICE)
						|| path.endsWith("/" + ZenRestClient.SALES_RETURN_ORDERS)
						|| path.endsWith("/" + ZenRestClient.POS_CLOSINGS)
						|| path.endsWith("/" + ZenRestClient.RECEIVE_TRANSFER);
			}
			return request.getMethod() == HttpMethod.PATCH
					&& (ONE_SALES_ORDER.matcher(path).find() || ONE_TRANSFER_LINE.matcher(path).find());
		}
	}

	/** A GUID, as Business Central writes its ids. */
	static final String GUID = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";

	/** 3.7.0: the address of one sales order, .../salesOrders(<guid>) at its end. */
	static final Pattern ONE_SALES_ORDER = Pattern.compile("/" + ZenRestClient.SALES_ORDERS + "\\(" + GUID + "\\)$");

	/** 3.7.0, step Z9: the address of one line of one transfer, .../transferOrders(<guid>)/transferOrderLines(<guid>). */
	static final Pattern ONE_TRANSFER_LINE = Pattern.compile("/" + ZenRestClient.TRANSFER_ORDERS + "\\(" + GUID + "\\)/"
			+ ZenRestClient.TRANSFER_ORDER_LINES + "\\(" + GUID + "\\)$");

	/** 3.7.0, step Z9: true for a Business Central id (a GUID, trimmed). */
	public static boolean isGuid(String id) {
		return id != null && id.trim().matches(GUID);
	}
}
