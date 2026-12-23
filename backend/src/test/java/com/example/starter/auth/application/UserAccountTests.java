package com.example.starter.auth.application;

import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class UserAccountTests {

	private static final PrivacyNotice NOTICE = PrivacyNotice
		.parse("Versión 1 · Vigente desde el 1 de enero de 2030\n{{correo_de_contacto}}", "contacto_inventado@example.com", true);

	/** The mocked store finds nobody, as if the account had been deleted right after checking the session. */
	@Test
	void aUserDeletedMeanwhileDoesNotLookAccepted() {
		UserAccount account = new UserAccount(mock(UserSessions.class), mock(UserStore.class), NOTICE,
				Clock.systemUTC());
		UUID user = UUID.randomUUID();
		UUID session = UUID.randomUUID();

		assertThatExceptionOfType(SessionClosedException.class)
			.isThrownBy(() -> account.acceptPrivacyNotice(user, session, "1"));
	}

}
