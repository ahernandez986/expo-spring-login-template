package com.example.starter.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import java.util.List;
import java.util.UUID;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchRule;
import org.springframework.modulith.ApplicationModule;
import org.springframework.modulith.NamedInterface;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Hexagonal rules for every module under a root package.
 *
 * <pre>
 * module                      public API for other modules
 * module.domain               business rules in plain Java
 * module.application          use cases and ports
 * module.adapter              web, messaging and other technology
 * module.adapter.persistence  the only place with database access
 * </pre>
 *
 * Spring Modulith checks the boundaries between modules.
 */
enum ArchitectureRules {

	DOMAIN_IS_PLAIN_JAVA {
		@Override
		ArchRule in(String root) {
			return classes().that()
				.resideInAPackage(root + ".*.domain..")
				.should()
				.onlyDependOnClassesThat(resideInAPackage(root + ".*.domain..").or(PLAIN_JAVA));
		}
	},

	/** An allowlist, so a new technology is rejected until someone decides where it belongs. */
	CORE_DOES_NOT_USE_TECHNOLOGY {
		@Override
		ArchRule in(String root) {
			return classes().that()
				.resideInAnyPackage(root + ".*", root + ".*.application..")
				.should()
				.onlyDependOnClassesThat(
						resideInAnyPackage(root + ".*", root + ".*.domain..", root + ".*.application..", "org.slf4j..",
								"org.springframework.stereotype..", "org.springframework.transaction..",
								"org.springframework.context..", "org.springframework.modulith..")
							.or(PLAIN_JAVA));
		}
	},

	ADAPTERS_DO_NOT_BYPASS_THE_APPLICATION {
		@Override
		ArchRule in(String root) {
			return noClasses().that()
				.resideInAPackage(root + ".*.adapter..")
				.and()
				.resideOutsideOfPackage(root + ".*.adapter.persistence..")
				.should()
				.dependOnClassesThat()
				.resideInAPackage(root + ".*.adapter.persistence..");
		}
	},

	DATABASE_ACCESS_ONLY_IN_PERSISTENCE_ADAPTERS {
		@Override
		ArchRule in(String root) {
			return noClasses().that()
				.resideInAPackage(root + "..")
				.and()
				.resideOutsideOfPackage(root + ".*.adapter.persistence..")
				.should()
				.dependOnClassesThat()
				.resideInAnyPackage("java.sql..", "javax.sql..", "jakarta.persistence..", "org.hibernate..",
						"org.springframework.data..", "org.springframework.jdbc..", "org.springframework.orm..",
						"org.springframework.boot.jdbc..", "org.flywaydb..", "org.postgresql..", "com.zaxxer.hikari..");
		}
	},

	CLASSES_LIVE_IN_A_KNOWN_LAYER {
		@Override
		ArchRule in(String root) {
			return classes().that()
				.resideInAPackage(root + "..")
				.should()
				.resideInAnyPackage(root + ".*", root + ".*.domain..", root + ".*.application..",
						root + ".*.adapter..")
				.orShould()
				.beAnnotatedWith("org.springframework.boot.autoconfigure.SpringBootApplication");
		}
	},

	/** Events are stored, so text in them would outlive its deletion date. */
	EVENTS_CARRY_ONLY_IDENTIFIERS {
		@Override
		ArchRule in(String root) {
			return fields().that()
				.areDeclaredInClassesThat()
				.resideInAPackage(root + "..")
				.and()
				.areDeclaredInClassesThat()
				.haveSimpleNameEndingWith("Event")
				.should()
				.haveRawType(UUID.class);
		}
	},

	/**
	 * Keeps every stored event under the convention that the previous rule checks. A record is final
	 * and inherits no fields, so no other type can be delivered in its place.
	 */
	LISTENERS_RECEIVE_PUBLIC_EVENTS {
		@Override
		ArchRule in(String root) {
			return methods().that()
				.areDeclaredInClassesThat()
				.resideInAPackage(root + "..")
				.and()
				.areMetaAnnotatedWith(TransactionalEventListener.class)
				.should()
				.haveRawParameterTypes(describe("one event record from the public API of a module",
						(List<JavaClass> types) -> types.size() == 1 && types.getFirst().isRecord()
								&& types.getFirst().getSimpleName().endsWith("Event")
								&& resideInAPackage(root + ".*").test(types.getFirst())));
		}
	},

	/** Listeners registered in code are also stored, but the previous rule cannot see their event type. */
	LISTENERS_ARE_DECLARED_WITH_ANNOTATIONS {
		@Override
		ArchRule in(String root) {
			return noClasses().that()
				.resideInAPackage(root + "..")
				.should()
				.dependOnClassesThat()
				.haveNameMatching("org\\.springframework\\.transaction\\.event\\.TransactionalApplicationListener.*");
		}
	},

	/** Polling would keep the serverless database awake (docs/adr/0009-purga-sin-sondeo.md). */
	NOTHING_IS_SCHEDULED {
		@Override
		ArchRule in(String root) {
			return noClasses().that()
				.resideInAPackage(root + "..")
				.should()
				.dependOnClassesThat()
				.haveNameMatching("java\\.util\\.(Timer|concurrent\\.Scheduled.*)|org\\.quartz\\..*"
						+ "|org\\.springframework\\.scheduling\\.(TaskScheduler|(annotation|concurrent)\\..*Schedul.*)");
		}
	},

	/** Opening a module or a package would hide violations from Spring Modulith. */
	MODULES_STAY_CLOSED {
		@Override
		ArchRule in(String root) {
			return noClasses().that()
				.resideInAPackage(root + "..")
				.should()
				.beAnnotatedWith(describe("@NamedInterface or an open @ApplicationModule",
						annotation -> annotation.getRawType().isEquivalentTo(NamedInterface.class)
								|| annotation.getRawType().isEquivalentTo(ApplicationModule.class)
										&& annotation.get("type").toString().contains("OPEN")));
		}
	};

	private static final DescribedPredicate<JavaClass> PLAIN_JAVA = resideInAPackage("java..")
		.and(not(resideInAnyPackage("java.sql..", "java.net..", "java.io..", "java.nio..")));

	/** The rule for the modules under the root package. Modules may still be empty. */
	abstract ArchRule in(String root);

	ArchRule forModulesOf(String root) {
		return in(root).allowEmptyShould(true).as(name());
	}

}
