package com.example.starter.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.TreeSet;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.modulith.core.ApplicationModules;

class ArchitectureTests {

	private static final String APPLICATION = "com.example.starter";

	private static final String FIXTURES = "com.example.archfixtures.";

	private static final String MODULE_BOUNDARIES = "MODULE_BOUNDARIES";

	@ParameterizedTest
	@EnumSource
	void applicationFollows(ArchitectureRules rule) {
		JavaClasses classes = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
			.importPackages(APPLICATION);

		assertThat(classes).isNotEmpty();
		rule.forModulesOf(APPLICATION).check(classes);
	}

	@Test
	void applicationRespectsModuleBoundaries() {
		ApplicationModules.of(APPLICATION).verify();
	}

	@Test
	void validStructureBreaksNoRule() {
		assertThat(brokenRules("valid")).isEmpty();
	}

	/** Each fixture is a small application with one intentional violation. */
	@ParameterizedTest
	@CsvSource({ "domainusesspring, DOMAIN_IS_PLAIN_JAVA", //
			"domainusesapplication, DOMAIN_IS_PLAIN_JAVA", //
			"domainusesjpa, DOMAIN_IS_PLAIN_JAVA DATABASE_ACCESS_ONLY_IN_PERSISTENCE_ADAPTERS", //
			"applicationusesadapter, CORE_DOES_NOT_USE_TECHNOLOGY", //
			"applicationusesweb, CORE_DOES_NOT_USE_TECHNOLOGY", //
			"apiusesadapter, CORE_DOES_NOT_USE_TECHNOLOGY", //
			"webusesdatabase, DATABASE_ACCESS_ONLY_IN_PERSISTENCE_ADAPTERS", //
			"domainusesfiles, DOMAIN_IS_PLAIN_JAVA", //
			"applicationuseshttpclient, CORE_DOES_NOT_USE_TECHNOLOGY", //
			"webusespersistence, ADAPTERS_DO_NOT_BYPASS_THE_APPLICATION", //
			"rootclass, CLASSES_LIVE_IN_A_KNOWN_LAYER", //
			"namedinterface, MODULES_STAY_CLOSED", //
			"openmodule, MODULES_STAY_CLOSED", //
			"eventwithtext, EVENTS_CARRY_ONLY_IDENTIFIERS", //
			"listenerwithtext, LISTENERS_RECEIVE_PUBLIC_EVENTS", //
			"listenerwithinterface, LISTENERS_RECEIVE_PUBLIC_EVENTS", //
			"listenerwithsuperclass, LISTENERS_RECEIVE_PUBLIC_EVENTS", //
			"programmaticlistener, LISTENERS_ARE_DECLARED_WITH_ANNOTATIONS", //
			"scheduledtask, NOTHING_IS_SCHEDULED", //
			"scheduledannotation, NOTHING_IS_SCHEDULED CORE_DOES_NOT_USE_TECHNOLOGY", //
			"unknownlayer, CLASSES_LIVE_IN_A_KNOWN_LAYER", //
			"moduleinternals, MODULE_BOUNDARIES", //
			"modulecycle, MODULE_BOUNDARIES" })
	void violationBreaksExactly(String fixture, String rules) {
		assertThat(brokenRules(fixture)).containsExactlyInAnyOrder(rules.split(" "));
	}

	private static Set<String> brokenRules(String fixture) {
		String root = FIXTURES + fixture;
		JavaClasses classes = new ClassFileImporter().importPackages(root);
		assertThat(classes).isNotEmpty();

		Set<String> broken = new TreeSet<>();
		for (ArchitectureRules rule : ArchitectureRules.values()) {
			if (rule.forModulesOf(root).evaluate(classes).hasViolation()) {
				broken.add(rule.name());
			}
		}
		ImportOption includeTests = location -> true;
		ApplicationModules modules = ApplicationModules.of(root, includeTests);
		assertThat(modules.stream()).isNotEmpty();
		if (modules.detectViolations().hasViolations()) {
			broken.add(MODULE_BOUNDARIES);
		}
		return broken;
	}

}
