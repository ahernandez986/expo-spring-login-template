package com.example.starter;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/** The image trains its AOT cache against a database; it must be the same PostgreSQL as everywhere else. */
class DockerImagesTests {

	private static final Path DOCKERFILE = Path.of(System.getProperty("basedir", ".")).resolve("Dockerfile");

	@Test
	void dockerfileTrainsWithTheComposePostgresImage() throws IOException {
		assertThat(Files.readString(DOCKERFILE).lines())
			.contains("FROM " + PostgresImage.REFERENCE + " AS train");
	}

	/** Render offers every variable as a build argument, so an ARG could leave the signing key in the image. */
	@Test
	void onlyTheTrainingUsesATemporarySigningKey() throws IOException {
		String dockerfile = Files.readString(DOCKERFILE);

		assertThat(dockerfile.lines().map(String::strip)).noneMatch(line -> line.matches("(?i)(ARG|ENV)\\s.*"));
		assertThat(dockerfile).containsOnlyOnce("AUTH_");
		assertThat(dockerfile.substring(0, dockerfile.indexOf("-XX:AOTCacheOutput")))
			.contains("AUTH_TEMPORARY_KEY_ALLOWED=true");
	}

	/** Compose replaces a missing variable with its default without a warning, so the example lists those of the login. */
	@Test
	void exampleOfTheEnvironmentHasEveryVariableOfTheLogin() throws IOException {
		Path root = DOCKERFILE.resolveSibling("..");
		String example = Files.readString(root.resolve(".env.example"));
		List<String> variables = Pattern.compile("\\$\\{((?:AUTH|PRIVACY)_\\w+)")
			.matcher(Files.readString(root.resolve("docker-compose.yml")))
			.results()
			.map(match -> match.group(1))
			.distinct()
			.toList();

		assertThat(variables).contains("AUTH_GOOGLE_CLIENT_ID")
			.allSatisfy(variable -> assertThat(example).containsPattern("(?m)^(# )?" + variable + "="));
	}

	/** The JVM refuses an AOT cache recorded with other heap or compiler options. */
	@Test
	void cacheIsRecordedWithTheOptionsTheImageRunsWith() throws IOException {
		String dockerfile = Files.readString(DOCKERFILE);
		Matcher training = Pattern.compile("-XX:AOTCacheOutput=app\\.aot(.*?)-jar app\\.jar", Pattern.DOTALL)
			.matcher(dockerfile);
		Matcher entrypoint = Pattern.compile("ENTRYPOINT \\[\"java\", ((?:\"-[^\"]+\",\\s*\\\\?\\s*)+)").matcher(dockerfile);
		assertThat(training.find()).as("training command").isTrue();
		assertThat(entrypoint.find()).as("entrypoint").isTrue();

		// Every JVM option of the training command, across its continued lines; system properties do not matter.
		List<String> trained = Pattern.compile("\\s+")
			.splitAsStream(training.group(1).replace("\\", " "))
			.filter(option -> option.startsWith("-X"))
			.toList();
		List<String> run = Pattern.compile("\"(-[^\"]+)\"")
			.matcher(entrypoint.group(1))
			.results()
			.map(m -> m.group(1))
			.takeWhile(option -> !option.equals("-jar"))
			.filter(option -> option.startsWith("-X"))
			.toList();
		assertThat(run).contains("-XX:AOTCache=app.aot");
		assertThat(run.stream().filter(option -> !option.equals("-XX:AOTCache=app.aot")).toList())
			.containsExactlyInAnyOrderElementsOf(trained);
		assertThat(trained).anyMatch(option -> option.startsWith("-Xmx")).noneMatch(option -> option.contains("RAMPercentage"));
	}

}
