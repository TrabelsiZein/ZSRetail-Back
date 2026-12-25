package com.digithink.zsretail.headoffice;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.security.ApiRightsList;

/** 3.12.0: every address of the head office that is not a read is in the one list of rights (docs/modules/api-rights.md). */
class ApiRightsListTest {

	@Test
	@DisplayName("Every address that is not a read says who may call it")
	void everyAddress() {
		ApiRightsList.check(true);
	}
}
