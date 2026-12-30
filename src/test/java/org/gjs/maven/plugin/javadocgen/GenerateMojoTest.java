package org.gjs.maven.plugin.javadocgen;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.apache.maven.plugin.MojoExecutionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GenerateMojoTest {
	@TempDir
	Path temp;

	@Test
	void dryRunDoesNotWriteAndGenerationIsIdempotent() throws Exception {
		Path main = Files.createDirectories(temp.resolve("src/main/java"));
		Path tests = Files.createDirectories(temp.resolve("src/test/java"));
		Path java = main.resolve("A.java");
		Path test = tests.resolve("ATest.java");
		String source = "public class A { public int f(){return 1;} }\r\n";
		String testSource = "class ATest { }";
		Files.writeString(java, source);
		Files.writeString(test, testSource);
		Files.writeString(main.resolve("package-info.java"), "package demo;");

		GenerateMojo mojo = mojo(main, tests);
		set(mojo, "dryRun", true);
		mojo.execute();
		assertEquals(source, Files.readString(java));
		assertEquals(testSource, Files.readString(test));

		set(mojo, "dryRun", false);
		mojo.execute();
		String changed = Files.readString(java);
		assertTrue(changed.contains("TODO: Documentar A."));
		assertTrue(changed.contains("@return"));
		assertEquals(testSource, Files.readString(test));
		assertEquals("package demo;", Files.readString(main.resolve("package-info.java")));

		mojo.execute();
		assertEquals(changed, Files.readString(java));

		set(mojo, "includeTests", true);
		mojo.execute();
		assertTrue(Files.readString(test).contains("TODO: Documentar ATest."));
	}

	@Test
	void parseErrorPreventsWritesInModuleUnlessExplicitlySkipped() throws Exception {
		Path main = Files.createDirectories(temp.resolve("src/main/java"));
		Path good = main.resolve("A.java");
		Path bad = main.resolve("Z.java");
		String goodSource = "class A {}";
		String badSource = "class Z { public void ";
		Files.writeString(good, goodSource);
		Files.writeString(bad, badSource);
		GenerateMojo mojo = mojo(main, null);
		assertThrows(MojoExecutionException.class, mojo::execute);
		assertEquals(goodSource, Files.readString(good));
		assertEquals(badSource, Files.readString(bad));

		set(mojo, "failOnParseError", false);
		mojo.execute();
		assertTrue(Files.readString(good).contains("TODO: Documentar A."));
		assertEquals(badSource, Files.readString(bad));
	}

	@Test
	void preservesConfiguredEncoding() throws Exception {
		Path main = Files.createDirectories(temp.resolve("src/main/java"));
		Path java = main.resolve("Ejemplo.java");
		String source = "class Ejemplo { String valor = \"áéíóú\"; }";
		Files.writeString(java, source, StandardCharsets.ISO_8859_1);
		GenerateMojo mojo = mojo(main, null);
		set(mojo, "encoding", "ISO-8859-1");
		mojo.execute();
		assertTrue(Files.readString(java, StandardCharsets.ISO_8859_1).contains("\"áéíóú\""));
	}

	@Test
	void wrongEncodingFailsTheBuild() throws Exception {
		Path main = Files.createDirectories(temp.resolve("src/main/java"));
		Path java = main.resolve("Ejemplo.java");
		byte[] original = "class Ejemplo { String valor = \"áéíóú\"; }".getBytes(StandardCharsets.ISO_8859_1);
		Files.write(java, original);
		GenerateMojo mojo = mojo(main, null);
		set(mojo, "encoding", "UTF-8");
		// No es un error de análisis: falla aunque failOnParseError sea false.
		set(mojo, "failOnParseError", false);
		assertThrows(MojoExecutionException.class, mojo::execute);
		assertArrayEquals(original, Files.readAllBytes(java));
	}

	@Test
	void readOnlySourceFailsWithoutChangingIt() throws Exception {
		Path main = Files.createDirectories(temp.resolve("src/main/java"));
		Path java = main.resolve("A.java");
		Files.writeString(java, "class A {}");
		assertTrue(java.toFile().setReadOnly());
		try {
			assertThrows(MojoExecutionException.class, mojo(main, null)::execute);
			assertEquals("class A {}", Files.readString(java));
			try (Stream<Path> files = Files.list(main)) {
				assertEquals(1, files.count(), "No debe quedar el temporal");
			}
		} finally {
			assertTrue(java.toFile().setWritable(true));
		}
	}

	@Test
	void leftoverTemporaryFilesAreNeitherProcessedNorDeleted() throws Exception {
		Path main = Files.createDirectories(temp.resolve("src/main/java"));
		Path leftover = main.resolve(GenerateMojo.TEMP_PREFIX + "123" + GenerateMojo.TEMP_SUFFIX);
		Files.writeString(leftover, "class Resto {}");
		Files.writeString(main.resolve("A.java"), "class A {}");
		mojo(main, null).execute();
		assertEquals("class Resto {}", Files.readString(leftover));
		assertTrue(Files.readString(main.resolve("A.java")).contains("TODO: Documentar A."));
	}

	@Test
	void skipLeavesAllFilesUnchanged() throws Exception {
		Path main = Files.createDirectories(temp.resolve("src/main/java"));
		Path java = main.resolve("A.java");
		Files.writeString(java, "class A {}");
		GenerateMojo mojo = mojo(main, null);
		set(mojo, "skip", true);
		mojo.execute();
		assertEquals("class A {}", Files.readString(java));
	}

	private static GenerateMojo mojo(Path main, Path tests) throws Exception {
		GenerateMojo mojo = new GenerateMojo();
		set(mojo, "sourceDirectory", main.toFile());
		set(mojo, "testSourceDirectory", tests == null ? null : tests.toFile());
		set(mojo, "includeFields", true);
		set(mojo, "failOnParseError", true);
		return mojo;
	}

	private static void set(GenerateMojo mojo, String field, Object value) throws Exception {
		Field f = GenerateMojo.class.getDeclaredField(field);
		f.setAccessible(true);
		f.set(mojo, value);
	}
}
