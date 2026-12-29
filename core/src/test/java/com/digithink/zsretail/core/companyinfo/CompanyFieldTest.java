package com.digithink.zsretail.core.companyinfo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import javax.persistence.Column;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.dto.CompanyInformationDTO;
import com.digithink.zsretail.core.model.CompanyInformation;

/** 3.13.0: the fields of the company information, against the row a store really has. */
class CompanyFieldTest {

	private static String text(int length) {
		return String.join("", Collections.nCopies(length, "x"));
	}

	private static String refusal(CompanyField field, String value) {
		return assertThrows(CompanyFieldRefusal.class, () -> field.checked(value)).getCode();
	}

	@Test
	@DisplayName("Every column of company_information, read and written by its code, in the entity and in the DTO; its length")
	void everyColumn() throws Exception {
		List<String> columns = Arrays.stream(CompanyInformation.class.getDeclaredFields()).map(Field::getName)
				.collect(Collectors.toList());
		assertEquals(columns, columns.stream().filter(name -> CompanyField.find(name).isPresent()).collect(Collectors.toList()));
		assertEquals(columns.size(), CompanyField.values().length);
		for (CompanyField field : CompanyField.values()) {
			for (Object bean : new Object[] { new CompanyInformation(), new CompanyInformationDTO() }) {
				field.set(bean, "v");
				assertEquals("v", field.of(bean), field.getCode());
			}
			if (field != CompanyField.LOGO) {
				assertEquals(CompanyInformation.class.getDeclaredField(field.getCode()).getAnnotation(Column.class).length(),
						field.getMaxLength(), field.getCode());
			}
		}
	}

	@Test
	@DisplayName("Sent: nine fields; the address, the city, the postal code, the phone, the fax and the e-mail never")
	void sent() {
		assertEquals(Arrays.asList("companyName", "logoBase64", "matriculeFiscal", "website", "country", "bankName", "bankAccount",
				"rib", "invoiceFooterNote"), CompanyField.sentFields().stream().map(CompanyField::getCode).collect(Collectors.toList()));
		for (String own : new String[] { "address", "city", "postalCode", "phone", "fax", "email", "id", "nothing", null }) {
			assertEquals(CompanyFieldRefusal.UNKNOWN_FIELD,
					assertThrows(CompanyFieldRefusal.class, () -> CompanyField.sentField(own)).getCode(), own);
		}
	}

	@Test
	@DisplayName("The values: the name and the matricule are never empty, a length, an image of 2 MB, no character lost")
	void values() {
		assertEquals("Société Étoile & Cœur €", CompanyField.COMPANY_NAME.checked("  Société Étoile & Cœur € "));
		assertEquals("a\nb", CompanyField.INVOICE_FOOTER_NOTE.checked("a\r\nb"));
		assertEquals("", CompanyField.WEBSITE.checked(null));
		assertEquals(CompanyFieldRefusal.REQUIRED, refusal(CompanyField.COMPANY_NAME, "  "));
		assertEquals(CompanyFieldRefusal.REQUIRED, refusal(CompanyField.MATRICULE_FISCAL, null));
		assertEquals(100, CompanyField.RIB.checked(text(100)).length());
		assertEquals(CompanyFieldRefusal.TOO_LONG, refusal(CompanyField.RIB, text(101)));
		CompanyFieldRefusal arabic = assertThrows(CompanyFieldRefusal.class, () -> CompanyField.COUNTRY.checked("Tunisie تونس"));
		assertEquals(CompanyFieldRefusal.CHARACTERS_NOT_KEPT, arabic.getCode());
		assertEquals("تونس", arabic.getParams().get("characters"));
		String image = "data:image/png;base64," + text((2 * 1024 * 1024 + 2) / 3 * 4);
		assertEquals(image, CompanyField.LOGO.checked(image));
		assertEquals(CompanyFieldRefusal.TOO_LONG, refusal(CompanyField.LOGO, image + text(100)));
		assertEquals(CompanyFieldRefusal.NOT_AN_IMAGE, refusal(CompanyField.LOGO, "data:text/html;base64,xx"));
		assertEquals("", CompanyField.LOGO.checked(""));
	}

	@Test
	@DisplayName("Told: the value itself, the logo by a mark of 16 characters that changes with it, \"\" without one")
	void told() {
		assertEquals("BIAT", CompanyField.BANK_NAME.told(" BIAT "));
		assertEquals("", CompanyField.LOGO.told(null));
		String one = CompanyField.LOGO.told("data:image/png;base64,AAAA");
		assertTrue(one.matches("[0-9a-f]{16}"), one);
		assertNotEquals(one, CompanyField.LOGO.told("data:image/png;base64,AAAB"));
	}
}
