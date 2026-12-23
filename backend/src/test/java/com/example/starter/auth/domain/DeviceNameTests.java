package com.example.starter.auth.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class DeviceNameTests {

	@ParameterizedTest
	@ValueSource(strings = { "iPhone 15", "x", "Teléfono 📱" })
	void acceptsDeviceModels(String name) {
		assertThat(new DeviceName(name).value()).isEqualTo(name);
	}

	@Test
	void countsCharactersLikeTheDatabase() {
		assertThat(new DeviceName("📱".repeat(60)).value()).hasSize(120);
		assertThatIllegalArgumentException().isThrownBy(() -> new DeviceName("📱".repeat(61)));
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", " iPhone", "iPhone\n15", "iPhone\u0000", "iPhone\u007F", "iPhone\uD83D" })
	void rejectsOtherNames(String name) {
		assertThatIllegalArgumentException().isThrownBy(() -> new DeviceName(name));
	}

}
