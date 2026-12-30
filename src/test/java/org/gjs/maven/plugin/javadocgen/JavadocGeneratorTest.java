package org.gjs.maven.plugin.javadocgen;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JavadocGeneratorTest {

    private final JavadocGenerator generator = new JavadocGenerator(true, false);

    @Test
    void addsOnlyMissingCommentsAndTags() {
        String source = String.join("\n",
                "package demo;",
                "",
                "public class Servicio<T> {",
                "    private final int limite = 10;",
                "    /** Documentacion original. */",
                "    public Servicio() {}",
                "    @Deprecated",
                "    public <R> R ejecutar(T entrada, R resultado) throws java.io.IOException {",
                "        return resultado;",
                "    }",
                "    private void privado() {}",
                "}",
                "");
        String expected = String.join("\n",
                "package demo;",
                "",
                "/**",
                " * TODO: Documentar Servicio.",
                " *",
                " * @param <T> TODO: Documentar el tipo.",
                " */",
                "public class Servicio<T> {",
                "    /**",
                "     * TODO: Documentar limite.",
                "     */",
                "    private final int limite = 10;",
                "    /** Documentacion original. */",
                "    public Servicio() {}",
                "    /**",
                "     * TODO: Documentar ejecutar.",
                "     *",
                "     * @param <R> TODO: Documentar el tipo.",
                "     * @param entrada TODO: Documentar el parametro.",
                "     * @param resultado TODO: Documentar el parametro.",
                "     * @return TODO: Documentar el resultado.",
                "     * @throws java.io.IOException TODO: Documentar la excepcion.",
                "     */",
                "    @Deprecated",
                "    public <R> R ejecutar(T entrada, R resultado) throws java.io.IOException {",
                "        return resultado;",
                "    }",
                "    private void privado() {}",
                "}",
                "");
        JavadocGenerator.Result result = generator.generate(source);
        assertEquals(3, result.addedComments);
        assertEquals(expected, result.source);
        assertIdempotent(result);
    }

    @Test
    void handlesNestedTypesInterfacesEnumsAndAnnotations() {
        String source = String.join("\n",
                "interface Api {",
                "    int VALOR = 1;",
                "    int obtener(String id);",
                "    default void reset() {}",
                "    private void oculto() {}",
                "    enum Estado { ACTIVO, INACTIVO }",
                "    @interface Config { String nombre() default \"x\"; }",
                "}",
                "");
        JavadocGenerator.Result result = generator.generate(source);
        assertEquals(9, result.addedComments);
        assertTrue(result.source.contains("@param id "));
        assertTrue(result.source.contains("TODO: Documentar ACTIVO."));
        assertTrue(result.source.contains("TODO: Documentar nombre."));
        assertFalse(result.source.contains("TODO: Documentar oculto."));
        assertIdempotent(result);
    }

    @Test
    void supportsPublicConstructorsAndRecords() {
        String source = String.join("\n",
                "public record Dato<T>(T valor) {",
                "    public Dato {",
                "        if (valor == null) throw new IllegalArgumentException();",
                "    }",
                "    public Dato(T valor, int unused) { this(valor); }",
                "    public void imprimir() {}",
                "}",
                "");
        JavadocGenerator.Result result = generator.generate(source);
        assertEquals(4, result.addedComments);
        assertTrue(result.source.contains("@param <T> "));
        assertTrue(result.source.contains("@param valor "));
        assertTrue(result.source.contains("@param unused "));
        assertFalse(result.source.contains("@return"));
        assertIdempotent(result);
    }

    @Test
    void preservesTabsCrLfBomAndExistingJavadoc() {
        String source = "\uFEFF/** Original. */\r\n@Deprecated\r\npublic class Ejemplo {\r\n"
                + "\t// Nota del desarrollador\r\n\tpublic void ejecutar() {}\r\n}\r\n";
        JavadocGenerator.Result result = generator.generate(source);
        assertEquals(1, result.addedComments);
        assertTrue(result.source.startsWith("\uFEFF/** Original. */\r\n@Deprecated\r\n"));
        assertTrue(result.source.contains("\t// Nota del desarrollador\r\n\t/**\r\n\t * TODO: Documentar ejecutar."));
        assertFalse(result.source.replace("\r\n", "").contains("\n"));
        assertIdempotent(result);
    }

    @Test
    void optionsRestrictFieldsAndIncludeNonPublicMethods() {
        String source = "class A { private int x; A() {} private void f() {} protected int g() {return x;} }";
        JavadocGenerator.Result result = new JavadocGenerator(false, true).generate(source);
        assertEquals(4, result.addedComments);
        assertFalse(result.source.contains("Documentar x."));
        assertTrue(result.source.contains("Documentar el constructor de A."));
        assertTrue(result.source.contains("Documentar f."));
        assertTrue(result.source.contains("Documentar g."));
        assertEquals(result.source, new JavadocGenerator(false, true).generate(result.source).source);
    }

    @Test
    void doesNotModifyExistingDocumentationOrInventMembers() {
        String source = "/** A */ class A { /** campo */ int x; /** metodo */ public int f(){return 1;} }";
        assertEquals(0, generator.generate(source).addedComments);
        assertEquals(source, generator.generate(source).source);
        String empty = "package a;\n";
        assertEquals(empty, generator.generate(empty).source);
    }

    @Test
    void leavesAnonymousAndLocalTypesAlone() {
        String source = "class A { public void f(){ class Local { public void x(){} } "
                + "Object x = new Object(){ public String toString(){return \"x\";} }; } }";
        JavadocGenerator.Result result = generator.generate(source);
        assertEquals(2, result.addedComments);
        assertFalse(result.source.contains("Documentar Local."));
        assertFalse(result.source.contains("Documentar toString."));
        assertIdempotent(result);
    }

    @Test
    void doesNotConfuseCommentsOrStringsWithDeclarations() {
        String source = "class A { String s = \"public int noEsMetodo() {}\"; "
                + "// class Falsa {}\n public void ejecutar() {} }";
        JavadocGenerator.Result result = generator.generate(source);
        assertEquals(3, result.addedComments);
        assertTrue(result.source.contains("\"public int noEsMetodo() {}\""));
        assertFalse(result.source.contains("Documentar Falsa."));
        assertIdempotent(result);
    }

    @Test
    void inlineDeclarationsUseTheFileIndentation() {
        String source = "class A {\n\tint x; public void f() {}\n}\n";
        String expected = String.join("\n",
                "/**",
                " * TODO: Documentar A.",
                " */",
                "class A {",
                "\t/**",
                "\t * TODO: Documentar x.",
                "\t */",
                "\tint x; ",
                "\t\t/**",
                "\t\t * TODO: Documentar f.",
                "\t\t */",
                "\t\tpublic void f() {}",
                "}",
                "");
        JavadocGenerator.Result result = generator.generate(source);
        assertEquals(3, result.addedComments);
        assertEquals(expected, result.source);
        assertIdempotent(result);
    }

    @Test
    void emptyBlockCommentIsNotJavadoc() {
        String source = "/**/ class A {}";
        JavadocGenerator.Result result = generator.generate(source);
        assertEquals(1, result.addedComments);
        assertEquals("/**/ \n    /**\n     * TODO: Documentar A.\n     */\n    class A {}", result.source);
    }

    @Test
    void rejectsMalformedSource() {
        assertThrows(IllegalArgumentException.class, () -> generator.generate("class R { public void "));
    }

    private void assertIdempotent(JavadocGenerator.Result result) {
        JavadocGenerator.Result second = generator.generate(result.source);
        assertEquals(result.source, second.source);
        assertEquals(0, second.addedComments);
    }
}
