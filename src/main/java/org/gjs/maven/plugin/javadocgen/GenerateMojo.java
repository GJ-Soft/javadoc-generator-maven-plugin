package org.gjs.maven.plugin.javadocgen;

import org.gjs.java.maven.common.GjsAbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.logging.Log;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Añade plantillas Javadoc a declaraciones que no las tienen. No se enlaza automáticamente
 * a ninguna fase del ciclo Maven: ejecutar el objetivo de manera explícita.
 */
@Mojo(name = "generate", requiresProject = true, threadSafe = true)
public final class GenerateMojo extends GjsAbstractMojo {
    /** Prefijo de los temporales que se crean junto a cada fuente antes de reemplazarlo. */
    static final String TEMP_PREFIX = ".javadocgen-";

    /** Sufijo de los temporales que se crean junto a cada fuente antes de reemplazarlo. */
    static final String TEMP_SUFFIX = ".tmp";

    /** Directorio de fuentes principal del módulo. */
    @Parameter(defaultValue = "${project.build.sourceDirectory}", property = "javadocgen.sourceDirectory")
    private File sourceDirectory;

    /** Directorio de fuentes de pruebas del módulo. */
    @Parameter(defaultValue = "${project.build.testSourceDirectory}", property = "javadocgen.testSourceDirectory")
    private File testSourceDirectory;

    /** Simula la generación sin escribir archivos. */
    @Parameter(property = "javadocgen.dryRun", defaultValue = "false")
    private boolean dryRun;

    /** Incluye campos (también privados) y constantes de enumeraciones. */
    @Parameter(property = "javadocgen.includeFields", defaultValue = "true")
    private boolean includeFields;

    /** Incluye métodos y constructores no públicos además de los públicos. */
    @Parameter(property = "javadocgen.includeNonPublicMethods", defaultValue = "false")
    private boolean includeNonPublicMethods;

    /** Incluye también los fuentes de pruebas. */
    @Parameter(property = "javadocgen.includeTests", defaultValue = "false")
    private boolean includeTests;

    /** Falla si hay un fuente que JavaParser no puede analizar. */
    @Parameter(property = "javadocgen.failOnParseError", defaultValue = "true")
    private boolean failOnParseError;

    /** Evita ejecutar el objetivo en este módulo. */
    @Parameter(property = "javadocgen.skip", defaultValue = "false")
    private boolean skip;

    /** Codificación de los fuentes; UTF-8 si no se ha configurado. */
    @Parameter(property = "javadocgen.encoding", defaultValue = "${project.build.sourceEncoding}")
    private String encoding;


    /** Constructor que usa Maven para instanciar el Mojo. */
    public GenerateMojo() {
        super();
    }

	@Override
	protected boolean getSkip() {
		return skip;
	}

	/**
	 * Cualquier error del goal hace fallar el build. Los fuentes no analizables con
	 * failOnParseError=false no llegan aquí: se omiten con un aviso dentro del goal.
	 */
	@Override
	protected boolean getFail() {
		return true;
	}

	@Override
	protected String getGoalName() {
		return "generate";
	}

	@Override
	protected void goalExecution(Log log, List<String> errorMessages) throws Exception {
       Charset charset = encoding == null || encoding.trim().isEmpty()
                ? StandardCharsets.UTF_8 : Charset.forName(encoding);
        Set<Path> files = new LinkedHashSet<>();
        collectJavaFiles(sourceDirectory, files, log);
        if (includeTests) {
            collectJavaFiles(testSourceDirectory, files, log);
        }
        JavadocGenerator generator = new JavadocGenerator(includeFields, includeNonPublicMethods);
        List<Plan> changes = new ArrayList<>();
        int comments = 0;
        int skipped = 0;
        // Planifica primero para no escribir nada en este módulo si hay errores de análisis.
        for (Path file : files) {
            byte[] original = Files.readAllBytes(file);
            String source = charset.newDecoder().decode(ByteBuffer.wrap(original)).toString();
            JavadocGenerator.Result result;
            try {
                result = generator.generate(source);
            } catch (IllegalArgumentException ex) {
                if (failOnParseError) {
                    throw new MojoExecutionException("No se pudo procesar " + file, ex);
                }
                skipped++;
                getLog().warn("Omitido " + file + ": " + ex.getMessage());
                continue;
            }
            if (result.addedComments > 0) {
                if (!Arrays.equals(original, encode(source, charset))) {
                    throw new MojoExecutionException("La codificacion " + charset
                            + " no preserva los bytes originales de " + file
                            + ". Configure javadocgen.encoding de forma explicita.");
                }
                changes.add(new Plan(file, original, encode(result.source, charset), result.addedComments));
                comments += result.addedComments;
            }
        }
        for (Plan change : changes) {
            if (!dryRun) {
                writeSafely(change);
            }
            getLog().info((dryRun ? "[SIMULACION] " : "[MODIFICADO] ") + change.file
                    + " (" + change.comments + " Javadocs)");
        }
        getLog().info("Archivos Java analizados: " + files.size()
                + "; archivos " + (dryRun ? "a modificar" : "modificados") + ": " + changes.size()
                + "; comentarios " + (dryRun ? "a insertar" : "insertados") + ": " + comments
                + "; archivos omitidos: " + skipped);
   }

    private static byte[] encode(String text, Charset charset) throws IOException {
        ByteBuffer buffer = charset.newEncoder().encode(CharBuffer.wrap(text));
        byte[] bytes = new byte[buffer.remaining()];
        buffer.get(bytes);
        return bytes;
    }

    private static void collectJavaFiles(File directory, Set<Path> files, Log log) throws IOException {
        if (directory == null) {
            return;
        }
        Path root = directory.toPath().toAbsolutePath().normalize();
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("No es un directorio de fuentes: " + root);
        }
        // Files.walk no sigue enlaces simbólicos de directorios por defecto.
        List<Path> regular;
        try (Stream<Path> paths = Files.walk(root)) {
            regular = paths.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .sorted()
                    .collect(Collectors.toList());
        }
        for (Path path : regular) {
            String name = path.getFileName().toString();
            if (name.startsWith(TEMP_PREFIX) && name.endsWith(TEMP_SUFFIX)) {
                // Resto de una ejecución interrumpida. No se borra: lo decide el usuario.
                log.warn("Temporal abandonado por una ejecucion anterior: " + path);
            } else if (name.endsWith(".java")
                    && !name.equals("module-info.java")
                    && !name.equals("package-info.java")) {
                files.add(path);
            }
        }
    }

    private static void writeSafely(Plan change) throws IOException {
        if (!Files.isRegularFile(change.file, LinkOption.NOFOLLOW_LINKS)
                || !Arrays.equals(change.original, Files.readAllBytes(change.file))) {
            throw new IOException("El archivo ha cambiado durante la ejecucion: " + change.file);
        }
        if (!Files.isWritable(change.file)) {
            throw new IOException("El archivo es de solo lectura: " + change.file);
        }
        Path temp = Files.createTempFile(change.file.getParent(), TEMP_PREFIX, TEMP_SUFFIX);
        try {
            Files.write(temp, change.modified);
            // El temporal nace con permisos restrictivos (0600 en POSIX): se le dan los del original
            // después de escribirlo, para que un original de solo lectura no impida la escritura.
            if (Files.getFileStore(temp).supportsFileAttributeView(PosixFileAttributeView.class)) {
                Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(change.file));
            }
            try {
                Files.move(temp, change.file, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, change.file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static final class Plan {
        final Path file;
        final byte[] original;
        final byte[] modified;
        final int comments;

        Plan(Path file, byte[] original, byte[] modified, int comments) {
            this.file = file;
            this.original = original;
            this.modified = modified;
            this.comments = comments;
        }
    }
}
