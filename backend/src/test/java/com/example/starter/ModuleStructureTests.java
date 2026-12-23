package com.example.starter;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

class ModuleStructureTests {

	/** Add each new module here. */
	@Test
	void hasOnlyTheKnownModules() {
		ApplicationModules modules = ApplicationModules.of(StarterApplication.class);

		assertThat(modules.stream().map(module -> module.getIdentifier().toString()))
			.containsExactlyInAnyOrder("auth");
		modules.verify();
	}

	/** So that the login can start another application (docs/adr/0013-valores-propios-de-cada-app.md). */
	@Test
	void theLoginDependsOnNoOtherModule() {
		ApplicationModules modules = ApplicationModules.of(StarterApplication.class);

		assertThat(modules.getModuleByName("auth").orElseThrow().getDirectDependencies(modules).stream()).isEmpty();
	}

}
