package com.digithink.zsretail.headoffice.itemdiscount;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.Map;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemBarcode;
import com.digithink.zsretail.core.model.ItemCategory;
import com.digithink.zsretail.core.model.ItemDiscount;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.ItemSection;
import com.digithink.zsretail.core.model.ItemSubFamily;
import com.digithink.zsretail.core.model.enumeration.ItemType;
import com.digithink.zsretail.core.repository.ItemDiscountRepository;
import com.digithink.zsretail.core.service.ItemDiscountRows;
import com.digithink.zsretail.core.service.ItemDiscounts;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountChanges.User;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountChanges.Written;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountPlan.Options;
import com.digithink.zsretail.headoffice.itemdiscount.model.HoItemDiscountChange;
import com.digithink.zsretail.headoffice.itemdiscount.model.HoItemDiscountChangeLine;
import com.digithink.zsretail.headoffice.itemdiscount.model.HoItemDiscountChangeRow;
import com.digithink.zsretail.headoffice.model.HoStockPoint;
import com.digithink.zsretail.headoffice.model.HoStockPointItem;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.service.InMemoryDownTables;

/** A head office's items, discounts per item and their history in an in-memory H2 database, and the .xlsx files of the tests. */
final class ItemDiscountBed implements AutoCloseable {

	static final LocalDate TODAY = LocalDate.now();
	static final User ZEN = new User("zen", "Responsable ZEN");

	final SessionFactory sessions;
	final JdbcTemplate jdbc;
	final ItemDiscountChanges changes;
	/** The copies down to the stores, their tables in memory. */
	final CopiesDownFeed feed;

	ItemDiscountBed(String name) {
		String url = "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1;MODE=MSSQLServer";
		Configuration configuration = new Configuration();
		configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
		configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
		sessions = configuration.addAnnotatedClass(ItemFamily.class).addAnnotatedClass(ItemSubFamily.class)
				.addAnnotatedClass(Item.class).addAnnotatedClass(ItemBarcode.class).addAnnotatedClass(HoStockPoint.class)
				.addAnnotatedClass(ItemCategory.class).addAnnotatedClass(ItemSection.class)
				.addAnnotatedClass(HoStockPointItem.class).addAnnotatedClass(ItemDiscount.class)
				.addAnnotatedClass(HoItemDiscountChange.class).addAnnotatedClass(HoItemDiscountChangeLine.class)
				.addAnnotatedClass(HoItemDiscountChangeRow.class).addAnnotatedClass(Store.class)
				.setProperty("hibernate.connection.driver_class", "org.h2.Driver").setProperty("hibernate.connection.url", url)
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
		DriverManagerDataSource source = new DriverManagerDataSource(url);
		jdbc = new JdbcTemplate(source);
		feed = new InMemoryDownTables().feed(Collections.singletonList(new ItemDiscountDownProvider(jdbc)));
		changes = new ItemDiscountChanges(jdbc, new DataSourceTransactionManager(source), feed);
	}

	@Override
	public void close() {
		sessions.close();
	}

	// ─── The items ───────────────────────────────────────────────────

	/** An active item without VAT at this price (null: none). */
	long item(String code, String number, String price) {
		return item(code, number, price, 0, true);
	}

	long item(String code, String number, String price, int vat, boolean active) {
		return in(session -> {
			Item item = new Item();
			item.setItemCode(code);
			item.setNavItemNo(number);
			item.setName("Article " + (number == null ? code : number));
			item.setVariantDescription(number == null ? null : "Taille " + code);
			item.setUnitPrice(price == null ? null : Double.valueOf(price));
			item.setDefaultVAT(vat);
			item.setActive(active);
			session.persist(item);
			return item.getId();
		});
	}

	/** Active items P0, P1, ... at 100, without VAT. */
	void items(int count) {
		in(session -> {
			for (int i = 0; i < count; i++) {
				Item item = new Item();
				item.setItemCode("P" + i);
				item.setName("Article P" + i);
				item.setUnitPrice(100.0);
				item.setDefaultVAT(0);
				item.setActive(true);
				session.persist(item);
			}
			return null;
		});
	}

	void pack(String code) {
		long id = item(code, null, "10");
		in(session -> {
			session.get(Item.class, id).setType(ItemType.PACKAGE);
			return null;
		});
	}

	void barcode(String code, String barcode) {
		in(session -> {
			ItemBarcode row = new ItemBarcode();
			row.setBarcode(barcode);
			row.setItem(session.createQuery("from Item i where i.itemCode = :code", Item.class).setParameter("code", code)
					.getSingleResult());
			session.persist(row);
			return null;
		});
	}

	void price(String code, String price) {
		jdbc.update("update item set unit_price = ? where item_code = ?", Double.valueOf(price), code);
	}

	private <T> T in(java.util.function.Function<Session, T> work) {
		try (Session session = sessions.openSession()) {
			session.beginTransaction();
			T result = work.apply(session);
			session.getTransaction().commit();
			return result;
		}
	}

	// ─── What the prices read ────────────────────────────────────────

	/** The percentage of the item that day, as the prices read it (ItemDiscounts); null: none. */
	BigDecimal percentage(String code, LocalDate day) {
		return in(session -> {
			Item item = session.createQuery("from Item i where i.itemCode = :code", Item.class).setParameter("code", code)
					.getSingleResult();
			ItemDiscount found = new ItemDiscounts(new JpaRepositoryFactory(session).getRepository(ItemDiscountRepository.class))
					.on(day).of(item);
			return found == null ? null : found.getPercentage();
		});
	}

	/** One piece of the item that day, VAT included. */
	String pays(String code, LocalDate day) {
		BigDecimal percentage = percentage(code, day);
		Item item = in(session -> session.createQuery("from Item i where i.itemCode = :code", Item.class)
				.setParameter("code", code).getSingleResult());
		BigDecimal price = PricingService.priceWithVat(item, item.getUnitPrice());
		return (percentage == null ? price : price.multiply(BigDecimal.valueOf(100).subtract(percentage))
				.divide(BigDecimal.valueOf(100), 3, java.math.RoundingMode.HALF_UP)).toPlainString();
	}

	String pays(String code) {
		return pays(code, TODAY);
	}

	/** Every row of the table: "code percentage start..end", the start and the end in days from today. */
	java.util.List<String> rows() {
		return jdbc.query("select code, percentage, start_date, end_date from item_discount order by code, start_date",
				(rs, i) -> rs.getString(1) + " " + ItemDiscountRows.plain(rs.getBigDecimal(2)).toPlainString() + " "
						+ days(rs.getDate(3)) + ".." + (rs.getDate(4) == null ? "" : days(rs.getDate(4))));
	}

	private static long days(java.sql.Date day) {
		return java.time.temporal.ChronoUnit.DAYS.between(TODAY, day.toLocalDate());
	}

	// ─── The imports ─────────────────────────────────────────────────

	/** Lines of [item number, percentage, new price]: a text, a number, or {@link #percent} (a cell of a percentage format). */
	static byte[] file(Object[]... lines) {
		try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
			CellStyle percent = workbook.createCellStyle();
			percent.setDataFormat(workbook.createDataFormat().getFormat("0.00%"));
			Sheet sheet = workbook.createSheet();
			row(sheet.createRow(0), percent, "Numéro d'article", "Remise %", "Nouveau prix TTC");
			for (int r = 0; r < lines.length; r++) {
				row(sheet.createRow(r + 1), percent, lines[r]);
			}
			workbook.write(out);
			return out.toByteArray();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	static void row(Row row, CellStyle percent, Object... values) {
		for (int c = 0; c < values.length; c++) {
			if (values[c] instanceof Formula) {
				row.createCell(c).setCellFormula("Z1*2");
				if (((Formula) values[c]).value != null) {
					row.getCell(c).setCellValue(((Formula) values[c]).value);
				}
			} else if (values[c] instanceof Percent) {
				row.createCell(c).setCellValue(((Percent) values[c]).value);
				row.getCell(c).setCellStyle(percent);
			} else if (values[c] instanceof Number) {
				row.createCell(c).setCellValue(((Number) values[c]).doubleValue());
			} else if (values[c] != null) {
				row.createCell(c).setCellValue(values[c].toString());
			}
		}
	}

	static final class Percent {
		final double value;

		Percent(double value) {
			this.value = value;
		}
	}

	/** A formula with the value Excel gave it; null: never calculated. */
	static final class Formula {
		final Double value;

		Formula(Double value) {
			this.value = value;
		}
	}

	static Object[] line(Object... values) {
		return values;
	}

	static Options add() {
		return new Options(TODAY, null, false);
	}

	static Options replace() {
		return new Options(TODAY, null, true);
	}

	static Options add(int from, Integer to) {
		return new Options(TODAY.plusDays(from), to == null ? null : TODAY.plusDays(to), false);
	}

	static Options replace(int from, Integer to) {
		return new Options(TODAY.plusDays(from), to == null ? null : TODAY.plusDays(to), true);
	}

	/** The preview, then its confirmation. */
	Written imports(Options options, Object[]... lines) {
		byte[] file = file(lines);
		return changes.confirm(file, "remises.xlsx", options, changes.preview(file, options).fingerprint(), false, ZEN);
	}

	ItemDiscountPlan preview(Options options, Object[]... lines) {
		return changes.preview(file(lines), options);
	}

	Map<String, Object> lastChange() {
		return jdbc.queryForMap("select * from ho_item_discount_change where id = (select max(id) from ho_item_discount_change)");
	}
}
