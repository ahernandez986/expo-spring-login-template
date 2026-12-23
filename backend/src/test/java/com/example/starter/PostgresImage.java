package com.example.starter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.testcontainers.utility.DockerImageName;

/** The PostgreSQL image of docker-compose.yml, so tests use the same pinned version as everything else. */
final class PostgresImage {

	/** Maven sets basedir to backend/, wherever it was started from. */
	private static final Path COMPOSE_FILE = Path.of(System.getProperty("basedir", ".")).resolve("../docker-compose.yml");

	/** The image as written in docker-compose.yml, such as {@code postgres:18@sha256:...}. */
	static final String REFERENCE = read();

	/** Testcontainers does not recognise a tag with a digest as the official image, so it is declared here. */
	static final DockerImageName NAME = DockerImageName.parse(REFERENCE).asCompatibleSubstituteFor("postgres");

	private PostgresImage() {
	}

	private static String read() {
		try {
			Matcher image = Pattern.compile("(?m)^\\s*image:\\s*(postgres:\\S+)(\\s+#.*)?$")
				.matcher(Files.readString(COMPOSE_FILE));
			if (!image.find()) {
				throw new IllegalStateException("docker-compose.yml has no postgres image");
			}
			return image.group(1);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
