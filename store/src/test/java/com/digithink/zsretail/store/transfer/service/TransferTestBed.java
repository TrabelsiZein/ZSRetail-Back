package com.digithink.zsretail.store.transfer.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

import javax.persistence.Entity;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import com.digithink.zsretail.core.erp.model.ErpCommunication;
import com.digithink.zsretail.core.erp.repository.ErpCommunicationRepository;
import com.digithink.zsretail.core.erp.service.ErpCommunicationService;
import com.digithink.zsretail.core.erp.service.ErpSynchronizationManager;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemBarcode;
import com.digithink.zsretail.core.repository.ItemBarcodeRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.erp.api.ErpConnector;
import com.digithink.zsretail.erp.api.ErpStoreLocation;
import com.digithink.zsretail.store.transfer.repository.TransferItemLookup;
import com.digithink.zsretail.store.transfer.repository.TransferReceptionLineRepository;
import com.digithink.zsretail.store.transfer.repository.TransferReceptionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * 3.6.0, Réception transfert, steps B3 and B4: the real TransferReceptionService and TransferReceptionValidation over the real
 * repositories (their JPQL as it is), Hibernate over an in-memory H2 database (no Spring context; core's entities and
 * the transfer tables), the real ErpSynchronizationManager and communications log (its rows kept in {@link #log}) over a
 * fake Business Central ({@link FakeBc}: no network). One session per bed; {@link #tx} is one transaction, as the
 * service's TransactionTemplate. The store's date: {@link #TODAY}.
 */
public final class TransferTestBed implements AutoCloseable {

	public static final LocalDate TODAY = LocalDate.of(2026, 12, 3);
	public static final String LOCATION = "GREMDA";

	private static SessionFactory sessions;

	public final Session session;
	public final TransferReceptionRepository receptions;
	public final TransferReceptionLineRepository lines;
	public final TransferItemLookup items;
	public final ItemBarcodeRepository barcodes;
	public final FakeBc bc;
	public final List<ErpCommunication> log;
	public final ErpConnector connector = mock(ErpConnector.class);
	public final TransferReceptionService service;
	public final TransferReceptionValidation validation;
	public String location = LOCATION;

	private static synchronized SessionFactory sessions() {
		if (sessions == null) {
			Configuration configuration = new Configuration();
			ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
			scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
			for (String base : new String[] { "com.digithink.zsretail.core.model",
					"com.digithink.zsretail.store.transfer.model" }) {
				for (BeanDefinition entity : scan.findCandidateComponents(base)) {
					try {
						configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
					} catch (ClassNotFoundException e) {
						throw new IllegalStateException(e);
					}
				}
			}
			configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
			configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
			sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
					.setProperty("hibernate.connection.url",
							"jdbc:h2:mem:transferservice;DB_CLOSE_DELAY=-1;MODE=MSSQLServer;LOCK_TIMEOUT=20000")
					.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
					.setProperty("hibernate.connection.pool_size", "8")
					.setProperty("hibernate.generate_statistics", "true") // F3: what a scan reads (TransferReceptionServiceTest)
					.setProperty("hibernate.hbm2ddl.auto", "create").buildSessionFactory();
		}
		return sessions;
	}

	public TransferTestBed() {
		this(true, new FakeBc(), Collections.synchronizedList(new ArrayList<>()));
	}

	/** A second bed on the same database, BC and log (another user, another session); nothing emptied. */
	public TransferTestBed second() {
		return new TransferTestBed(false, bc, log);
	}

	private TransferTestBed(boolean clean, FakeBc bc, List<ErpCommunication> log) {
		this.bc = bc;
		this.log = log;
		session = sessions().openSession();
		JpaRepositoryFactory repositories = new JpaRepositoryFactory(session);
		receptions = repositories.getRepository(TransferReceptionRepository.class);
		lines = repositories.getRepository(TransferReceptionLineRepository.class);
		items = repositories.getRepository(TransferItemLookup.class);
		barcodes = repositories.getRepository(ItemBarcodeRepository.class);

		when(connector.fetchTransfersInTransit()).thenAnswer(call -> bc.headers(location));
		when(connector.fetchTransferInTransit(anyString())).thenAnswer(call -> bc.transfer(location, call.getArgument(0)));
		when(connector.setTransferLineQuantityToReceive(anyString(), anyString(), any()))
				.thenAnswer(call -> bc.patch(call.getArgument(0), call.getArgument(1), call.getArgument(2)));
		when(connector.receiveTransfer(anyString(), any()))
				.thenAnswer(call -> bc.receive(location, call.getArgument(0), call.getArgument(1)));
		ErpCommunicationRepository rows = mock(ErpCommunicationRepository.class);
		when(rows.save(any())).thenAnswer(call -> {
			log.add(call.getArgument(0));
			return call.getArgument(0);
		});
		GeneralSetupService setup = mock(GeneralSetupService.class);
		when(setup.findValueByCode(ErpCommunicationService.GENERAL_SETUP_TRACKING_KEY)).thenReturn("ALL");
		ErpCommunicationService communications = new ErpCommunicationService(rows, setup,
				new ObjectMapper().registerModule(new JavaTimeModule()));
		ErpSynchronizationManager manager = new ErpSynchronizationManager(connector, communications);
		ErpStoreLocation store = new ErpStoreLocation() {
			@Override
			public String defaultLocationCode() {
				return location;
			}

			@Override
			public List<String> defaultResponsibilityCenters() {
				return Collections.emptyList();
			}
		};
		TransactionOperations operations = new TransactionOperations() {
			@Override
			public <T> T execute(TransactionCallback<T> action) throws TransactionException {
				return tx(() -> action.doInTransaction(new SimpleTransactionStatus()));
			}
		};
		service = new TransferReceptionService(receptions, lines, items, barcodes, manager, store, operations);
		service.clock = Clock.fixed(TODAY.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant(),
				ZoneId.systemDefault());
		validation = new TransferReceptionValidation(service);
		if (clean) {
			tx(() -> {
				for (String entity : new String[] { "TransferReceptionLine", "TransferReception", "ItemBarcode",
						"Item" }) {
					session.createQuery("delete from " + entity).executeUpdate();
				}
				return null;
			});
		}
	}

	/** One transaction: committed, or rolled back when the work throws; the session cleared after (rows read again). */
	public <T> T tx(Supplier<T> work) {
		session.beginTransaction();
		try {
			T result = work.get();
			session.getTransaction().commit();
			return result;
		} catch (RuntimeException e) {
			session.getTransaction().rollback();
			throw e;
		} finally {
			session.clear();
		}
	}

	/** A local item (code = ERP item number, as ParaFendri), its unit, and its barcode when given. */
	public Item item(String code, String unit, String barcode) {
		return tx(() -> {
			Item item = new Item();
			item.setItemCode(code);
			item.setErpExternalId(code);
			item.setName("Article " + code);
			item.setUnitOfMeasure(unit);
			session.persist(item);
			if (barcode != null) {
				ItemBarcode row = new ItemBarcode();
				row.setItem(item);
				row.setBarcode(barcode);
				session.persist(row);
			}
			return item;
		});
	}

	/** A ZEN-style item: its NAV item number and variant, its own item code. */
	public Item variantItem(String code, String navItemNo, String variant, String barcode) {
		return tx(() -> {
			Item item = new Item();
			item.setItemCode(code);
			item.setNavItemNo(navItemNo);
			item.setVariantCode(variant);
			item.setName("Variante " + code);
			item.setUnitOfMeasure("PCS");
			session.persist(item);
			if (barcode != null) {
				ItemBarcode row = new ItemBarcode();
				row.setItem(item);
				row.setBarcode(barcode);
				session.persist(row);
			}
			return item;
		});
	}

	/** The communications log rows of an operation. */
	public long logged(com.digithink.zsretail.core.erp.enumeration.ErpSyncOperation operation) {
		synchronized (log) {
			return log.stream().filter(row -> row.getOperation() == operation).count();
		}
	}

	static BigDecimal q(String value) {
		return new BigDecimal(value);
	}

	@Override
	public void close() {
		session.close();
	}
}
