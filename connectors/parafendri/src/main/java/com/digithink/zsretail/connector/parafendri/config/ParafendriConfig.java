package com.digithink.zsretail.connector.parafendri.config;

import java.io.IOException;
import java.net.URI;

import org.apache.http.auth.AuthScope;
import org.apache.http.auth.NTCredentials;
import org.apache.http.client.CredentialsProvider;
import org.apache.http.impl.client.BasicCredentialsProvider;
import org.apache.http.impl.client.HttpClientBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.erp.api.ErpCallRecorder;
import com.digithink.zsretail.connector.parafendri.ParafendriConnectorDescriptor;
import com.digithink.zsretail.erp.api.ConditionalOnErpConnector;

/**
 * ParaFendri, step 0: the HTTP client of the connector. NTLM, as the other NAV connectors, with the two timeouts of the
 * settings, but the login given to the host of base-url only (its port when it names one), never to any host that asks
 * (a next link elsewhere gets no login). An interceptor refuses any method other than GET before it leaves, but a POST
 * to the page salesOrders (step 6, the tickets), to the page shipAndInvoice (step 7, a ticket's invoice) or to the page
 * salesReturnOrders (3.6.0, the returns) or to the page posClosings (3.6.0, a session and its payments), and 3.6.0,
 * Réception transfert, a POST to receiveTransfer and a PATCH of one line of one transfer: the connector writes nothing
 * else to the ERP. Exists only with erp.connector=parafendri; its own bean name, so no other RestTemplate
 * is affected.
 */
@Configuration
@ConditionalOnErpConnector(ParafendriConnectorDescriptor.NAME)
public class ParafendriConfig {

	public static final String REST_TEMPLATE = "parafendriRestTemplate";

	@Bean(REST_TEMPLATE)
	public RestTemplate parafendriRestTemplate(ParafendriProperties properties) {
		return restTemplate(properties);
	}

	/**
	 * 3.6.0: the RestTemplate of a call someone waits for (the "invoice now" click, ErpQuickCalls): the same login and
	 * guard, {@link #QUICK_CONNECT_SECONDS} s to connect and {@link #QUICK_READ_SECONDS} s to answer.
	 */
	public static final String QUICK_REST_TEMPLATE = "parafendriQuickRestTemplate";
	public static final int QUICK_CONNECT_SECONDS = 5;
	public static final int QUICK_READ_SECONDS = 30;

	@Bean(QUICK_REST_TEMPLATE)
	public RestTemplate parafendriQuickRestTemplate(ParafendriProperties properties) {
		return restTemplate(properties, QUICK_CONNECT_SECONDS, QUICK_READ_SECONDS);
	}

	/**
	 * 3.6.0, Réception transfert: the RestTemplate of the receipt (POST receiveTransfer), whoever calls it: the same login
	 * and guard, {@link #QUICK_CONNECT_SECONDS} s to connect (nothing sent when it fails) and {@link #RECEIPT_READ_SECONDS}
	 * s to answer. Longer than a quick call (Business Central posts the whole receipt before it answers, so a big transfer
	 * would often end "to verify"), far shorter than the job's 600 s (someone waits).
	 */
	public static final String RECEIPT_REST_TEMPLATE = "parafendriReceiptRestTemplate";
	public static final int RECEIPT_READ_SECONDS = 120;

	@Bean(RECEIPT_REST_TEMPLATE)
	public RestTemplate parafendriReceiptRestTemplate(ParafendriProperties properties) {
		return restTemplate(properties, QUICK_CONNECT_SECONDS, RECEIPT_READ_SECONDS);
	}

	/** The RestTemplate of these settings (also used by the tests). */
	public static RestTemplate restTemplate(ParafendriProperties properties) {
		return restTemplate(properties, properties.getConnectTimeoutSeconds(), properties.getReadTimeoutSeconds());
	}

	/** The RestTemplate of these settings with these timeouts, in seconds. */
	public static RestTemplate restTemplate(ParafendriProperties properties, int connectSeconds, int readSeconds) {
		HttpComponentsClientHttpRequestFactory factory = new HttpComponentsClientHttpRequestFactory(
				HttpClientBuilder.create().setDefaultCredentialsProvider(credentials(properties)).build());
		factory.setConnectTimeout(connectSeconds * 1000);
		factory.setReadTimeout(readSeconds * 1000);
		RestTemplate template = new RestTemplate(factory);
		template.getInterceptors().add(new GetOnly());
		// 3.6.0: each call sent recorded in the communications log (inside an operation)
		template.getInterceptors().add(new ErpCallRecorder());
		return template;
	}

	/** The NTLM login, for the host of base-url (and its port when it names one) only. */
	public static CredentialsProvider credentials(ParafendriProperties properties) {
		URI base = URI.create(properties.getBaseUrl().trim());
		CredentialsProvider credentials = new BasicCredentialsProvider();
		credentials.setCredentials(new AuthScope(base.getHost(), base.getPort()), new NTCredentials(
				properties.getUsername(), properties.getPassword(), null, properties.getDomain()));
		return credentials;
	}

	/** Refuses every request that is not a GET, before it is sent. */
	public static class GetOnly implements ClientHttpRequestInterceptor {

		@Override
		public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
				throws IOException {
			if (request.getMethod() != HttpMethod.GET && !postAllowed(request) && !patchAllowed(request)) {
				throw new IllegalStateException("The parafendri connector only reads from the ERP (GET), apart from"
						+ " posting the tickets to " + SALES_ORDERS + ", their invoices to " + SHIP_AND_INVOICE
						+ ", the returns to " + SALES_RETURN_ORDERS + ", the closings to " + POS_CLOSINGS
						+ " and the transfers' receipts to " + RECEIVE_TRANSFER
						+ ", the invoice fields of one sales order (PATCH " + SALES_ORDERS + "(id)) and the quantity to"
						+ " receive of one transfer line (PATCH " + TRANSFER_ORDERS + "(id)/" + TRANSFER_ORDER_LINES
						+ "(id)): " + request.getMethod() + " " + request.getURI() + " refused, nothing was sent.");
			}
			return execution.execute(request, body);
		}

		/**
		 * Step 6: a POST to the page salesOrders, step 7 to the page shipAndInvoice, 3.6.0 to the pages salesReturnOrders and posClosings
		 * (the address ends with /salesOrders, /shipAndInvoice, /salesReturnOrders or /posClosings, no query), the only writes.
		 * 3.6.0, Réception transfert: a POST to the page receiveTransfer too.
		 */
		static boolean postAllowed(HttpRequest request) {
			String path = request.getURI().getPath();
			return request.getMethod() == HttpMethod.POST && request.getURI().getQuery() == null && path != null
					&& (path.endsWith("/" + SALES_ORDERS) || path.endsWith("/" + SHIP_AND_INVOICE)
							|| path.endsWith("/" + SALES_RETURN_ORDERS) || path.endsWith("/" + POS_CLOSINGS)
							|| path.endsWith("/" + RECEIVE_TRANSFER));
		}

		/**
		 * 3.6.0, step 3 part 4b: a PATCH of one sales order by its id (the address ends with /salesOrders(<guid>), no
		 * query): its invoice name and fiscal registration (ParafendriRestClient.patchSalesOrderInvoiceFields). 3.6.0,
		 * Réception transfert: a PATCH of one line of one transfer by their GUIDs (the address ends with
		 * /transferOrders(<guid>)/transferOrderLines(<guid>), no query): its quantity to receive.
		 */
		static boolean patchAllowed(HttpRequest request) {
			String path = request.getURI().getPath();
			return request.getMethod() == HttpMethod.PATCH && request.getURI().getQuery() == null && path != null
					&& (ONE_SALES_ORDER.matcher(path).find() || ONE_TRANSFER_LINE.matcher(path).find());
		}
	}

	/** A GUID, as Business Central writes its ids. */
	static final String GUID = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";

	/** 3.6.0, Réception transfert: the address of one line of one transfer, .../transferOrders(<guid>)/transferOrderLines(<guid>) at its end. */
	static final java.util.regex.Pattern ONE_TRANSFER_LINE = java.util.regex.Pattern
			.compile("/" + "transferOrders" + "\\(" + GUID + "\\)/" + "transferOrderLines" + "\\(" + GUID + "\\)$");

	/** 3.6.0, Réception transfert: true for a Business Central id (a GUID, trimmed). */
	public static boolean isGuid(String id) {
		return id != null && id.trim().matches(GUID);
	}

	/** 3.6.0: the address of one sales order, .../salesOrders(<guid>) at its end. */
	static final java.util.regex.Pattern ONE_SALES_ORDER = java.util.regex.Pattern
			.compile("/" + "salesOrders" + "\\([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\)$");

	/** Step 6: the sales orders page, the tickets posted with their lines (one of the connector's two writes). */
	public static final String SALES_ORDERS = "salesOrders";

	/** Step 7: the page that ships and invoices a sales order ({ orderNo }), the connector's other write. */
	public static final String SHIP_AND_INVOICE = "shipAndInvoice";

	/** 3.6.0: the sales return orders page, the returns posted with their lines (deep insert, the third write). */
	public static final String SALES_RETURN_ORDERS = "salesReturnOrders";

	/** 3.6.0: the closings page, a cash session posted with its payments (the fourth write). */
	public static final String POS_CLOSINGS = "posClosings";

	/** 3.6.0, Réception transfert: the transfers shipped and not fully received (read only). */
	public static final String TRANSFER_ORDERS = "transferOrders";

	/** 3.6.0, Réception transfert: the lines of a transfer, under transferOrders(id) (read with $expand). */
	public static final String TRANSFER_ORDER_LINES = "transferOrderLines";

	/** 3.6.0, Réception transfert: the page that receives a transfer ({ transferOrderNo, postingDate }), a write. */
	public static final String RECEIVE_TRANSFER = "receiveTransfer";
}
