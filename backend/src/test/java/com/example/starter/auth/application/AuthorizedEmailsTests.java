package com.example.starter.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Gmail does not allow underscores, so these addresses cannot belong to anyone. */
class AuthorizedEmailsTests {

	private static final String EMAIL = "kim_inventada@gmail.com";

	@ParameterizedTest
	@ValueSource(strings = { EMAIL, " Kim_Inventada@GMAIL.com ", "otra_persona@gmail.com," + EMAIL,
			"otra_persona@gmail.com ,\n" + EMAIL + "," + EMAIL })
	void theListIgnoresCaseSpacesAndRepetitions(String list) {
		assertThat(AuthorizedEmails.parse(list).include(EMAIL)).isTrue();
		assertThat(AuthorizedEmails.parse(list).include("KIM_inventada@Gmail.com")).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "  ", "\n" })
	void anEmptyListLetsNobodyIn(String list) {
		assertThat(AuthorizedEmails.parse(list).include(EMAIL)).isFalse();
		assertThat(AuthorizedEmails.parse(list).include("")).isFalse();
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "kim_inventada", "@gmail.com", "im_inventada@gmail.com", EMAIL + ".example.com",
			"kim_inventada@example.com", " " + EMAIL, EMAIL + "\n", "kim.inventada@gmail.com",
			// The Kelvin sign becomes a plain k in lowercase.
			"\u212Aim_inventada@gmail.com", "k\u0130m_inventada@gmail.com" })
	void onlyTheExactAddressEnters(String email) {
		assertThat(AuthorizedEmails.parse(EMAIL).include(email)).isFalse();
	}

	@ParameterizedTest
	@ValueSource(strings = { "private-text", "private-text@", "@gmail.com", "*@gmail.com", "private-text@example.com",
			"private-text@googlemail.com", "private-text@gmail.com.example.com", "private-text@gmailxcom",
			"private-text@gmail.com,", ",private-text@gmail.com", "private-text@gmail.com;" + EMAIL,
			"private-text+x@gmail.com", "\"private-text@gmail.com\"", "\u212Aprivate-text@gmail.com",
			EMAIL + ",private-text" })
	void aWrongListIsRejectedWithoutRepeatingIt(String list) {
		assertThatIllegalStateException().isThrownBy(() -> AuthorizedEmails.parse(list))
			.withMessageContaining("AUTH_ALLOWED_EMAILS")
			.withMessageNotContaining("private-text");
	}

	@Test
	void theListIsNotPrinted() {
		assertThat(AuthorizedEmails.parse(EMAIL).toString()).doesNotContain("kim");
	}

}
