package org.gjs.maven.plugin.javadocgen;

import com.github.javaparser.JavaParser;
import com.github.javaparser.JavaToken;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.Position;
import com.github.javaparser.Problem;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.AnnotationMemberDeclaration;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.CompactConstructorDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.nodeTypes.NodeWithTypeParameters;
import com.github.javaparser.ast.type.ReferenceType;
import com.github.javaparser.ast.type.TypeParameter;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/** Analiza el AST y solo inserta texto: no vuelve a imprimir el código. */
final class JavadocGenerator {
    private final JavaParser parser = new JavaParser(new ParserConfiguration()
            .setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE)
            .setTabSize(1)
            .setStoreTokens(true));
    private final boolean includeFields;
    private final boolean includeNonPublicMethods;

    JavadocGenerator(boolean includeFields, boolean includeNonPublicMethods) {
        this.includeFields = includeFields;
        this.includeNonPublicMethods = includeNonPublicMethods;
    }

    Result generate(String input) {
        // JavaParser no necesita la marca BOM para analizar el texto.
        String bom = input.startsWith("﻿") ? "﻿" : "";
        String source = input.substring(bom.length());
        CompilationUnit unit = parse(source);
        Context context = new Context(source);
        for (TypeDeclaration<?> type : unit.getTypes()) {
            visitType(type, context);
        }

        // Las posiciones originales siguen siendo válidas al insertar de atrás hacia delante.
        List<Edit> edits = context.edits;
        edits.sort(Comparator.comparingInt((Edit e) -> e.offset).reversed());
        StringBuilder output = new StringBuilder(source);
        int last = source.length() + 1;
        for (Edit edit : edits) {
            if (edit.offset >= last) {
                throw new IllegalArgumentException("Posiciones de declaraciones duplicadas o incorrectas");
            }
            output.insert(edit.offset, edit.text);
            last = edit.offset;
        }
        String changed = output.toString();
        if (!edits.isEmpty()) {
            // Evita guardar un archivo si la inserción deja el fuente sintácticamente inválido.
            parse(changed);
        }
        return new Result(bom + changed, edits.size());
    }

    private CompilationUnit parse(String source) {
        ParseResult<CompilationUnit> parsed = parser.parse(source);
        if (!parsed.isSuccessful() || !parsed.getResult().isPresent()) {
            throw new IllegalArgumentException("JavaParser no ha podido analizar el fuente: "
                    + parsed.getProblems().stream().map(Problem::getVerboseMessage)
                    .collect(Collectors.joining("; ")));
        }
        return parsed.getResult().get();
    }

    private void visitType(TypeDeclaration<?> type, Context context) {
        List<String> typeTags = new ArrayList<>();
        if (type instanceof NodeWithTypeParameters<?>) {
            addTypeParameters(typeTags, ((NodeWithTypeParameters<?>) type).getTypeParameters());
        }
        if (type instanceof RecordDeclaration) {
            addParameters(typeTags, ((RecordDeclaration) type).getParameters());
        }
        add(type, "Documentar " + type.getNameAsString(), typeTags, context);

        if (includeFields && type instanceof EnumDeclaration) {
            ((EnumDeclaration) type).getEntries().forEach(entry ->
                    add(entry, "Documentar " + entry.getNameAsString(), List.of(), context));
        }
        for (BodyDeclaration<?> member : type.getMembers()) {
            if (member instanceof TypeDeclaration<?>) {
                visitType((TypeDeclaration<?>) member, context);
            } else if (member instanceof FieldDeclaration && includeFields) {
                FieldDeclaration field = (FieldDeclaration) member;
                String names = field.getVariables().stream()
                        .map(variable -> variable.getNameAsString())
                        .collect(Collectors.joining(", "));
                add(field, "Documentar " + names, List.of(), context);
            } else if (member instanceof ConstructorDeclaration) {
                ConstructorDeclaration constructor = (ConstructorDeclaration) member;
                if (includeNonPublicMethods || constructor.isPublic()) {
                    List<String> tags = new ArrayList<>();
                    addTypeParameters(tags, constructor.getTypeParameters());
                    addParameters(tags, constructor.getParameters());
                    addThrows(tags, constructor.getThrownExceptions());
                    add(constructor, "Documentar el constructor de " + constructor.getNameAsString(),
                            tags, context);
                }
            } else if (member instanceof CompactConstructorDeclaration) {
                CompactConstructorDeclaration constructor = (CompactConstructorDeclaration) member;
                if (includeNonPublicMethods || constructor.isPublic()) {
                    List<String> tags = new ArrayList<>();
                    addTypeParameters(tags, constructor.getTypeParameters());
                    if (type instanceof RecordDeclaration) {
                        addParameters(tags, ((RecordDeclaration) type).getParameters());
                    }
                    addThrows(tags, constructor.getThrownExceptions());
                    add(constructor, "Documentar el constructor de " + constructor.getNameAsString(),
                            tags, context);
                }
            } else if (member instanceof MethodDeclaration) {
                MethodDeclaration method = (MethodDeclaration) member;
                boolean implicitPublic = type instanceof ClassOrInterfaceDeclaration
                        && ((ClassOrInterfaceDeclaration) type).isInterface() && !method.isPrivate();
                if (includeNonPublicMethods || method.isPublic() || implicitPublic) {
                    List<String> tags = new ArrayList<>();
                    addTypeParameters(tags, method.getTypeParameters());
                    addParameters(tags, method.getParameters());
                    if (!method.getType().isVoidType()) {
                        tags.add("@return TODO: Documentar el resultado.");
                    }
                    addThrows(tags, method.getThrownExceptions());
                    add(method, "Documentar " + method.getNameAsString(), tags, context);
                }
            } else if (member instanceof AnnotationMemberDeclaration) {
                AnnotationMemberDeclaration annotation = (AnnotationMemberDeclaration) member;
                add(annotation, "Documentar " + annotation.getNameAsString(),
                        List.of("@return TODO: Documentar el resultado."), context);
            }
        }
    }

    private static void addTypeParameters(List<String> tags, List<TypeParameter> parameters) {
        for (TypeParameter p : parameters) {
            tags.add("@param <" + p.getNameAsString() + "> TODO: Documentar el tipo.");
        }
    }

    private static void addParameters(List<String> tags, List<Parameter> parameters) {
        for (Parameter p : parameters) {
            tags.add("@param " + p.getNameAsString() + " TODO: Documentar el parametro.");
        }
    }

    private static void addThrows(List<String> tags, List<ReferenceType> exceptions) {
        for (ReferenceType exception : exceptions) {
            tags.add("@throws " + exception.asString() + " TODO: Documentar la excepcion.");
        }
    }

    private static void add(BodyDeclaration<?> declaration, String description, List<String> tags,
                            Context context) {
        if (declaration.getComment().map(c -> c.isJavadocComment()).orElse(false)) {
            return;
        }
        String source = context.source;
        List<Integer> starts = context.lineStarts;
        JavaToken first = declaration.getTokenRange()
                .orElseThrow(() -> new IllegalArgumentException("Declaracion sin tokens"))
                .getBegin();

        // Comprobación adicional de comentarios contiguos (incluye Javadoc Markdown ///).
        JavaToken previous = first.getPreviousToken().orElse(null);
        while (previous != null) {
            String token = previous.getText();
            if (isJavadoc(token)) {
                return;
            }
            if (!token.trim().isEmpty() && !token.startsWith("//") && !token.startsWith("/*")) {
                break;
            }
            previous = previous.getPreviousToken().orElse(null);
        }

        Position begin = first.getRange()
                .orElseThrow(() -> new IllegalArgumentException("Token sin posicion")).begin;
        if (begin.line < 1 || begin.line > starts.size()) {
            throw new IllegalArgumentException("Posicion de linea inesperada");
        }
        int startOfLine = starts.get(begin.line - 1);
        int offset = startOfLine + begin.column - 1;
        if (offset < startOfLine || offset > source.length()
                || !source.startsWith(first.getText(), offset)) {
            throw new IllegalArgumentException("No se pudo verificar la posicion del token: " + first.getText());
        }
        String prefix = source.substring(startOfLine, offset);
        int indentEnd = 0;
        while (indentEnd < prefix.length()
                && (prefix.charAt(indentEnd) == ' ' || prefix.charAt(indentEnd) == '\t')) {
            indentEnd++;
        }
        String indent = prefix.substring(0, indentEnd);
        boolean inline = indentEnd != prefix.length();
        // Cuando hay varias declaraciones en la misma línea, se conserva su texto
        // y el comentario baja a una línea nueva, un nivel más sangrado.
        if (inline) {
            indent += context.indentUnit;
        }
        String eol = context.defaultEol;
        if (begin.line < starts.size()) {
            int next = starts.get(begin.line);
            if (next >= 2 && source.charAt(next - 2) == '\r' && source.charAt(next - 1) == '\n') {
                eol = "\r\n";
            } else {
                eol = source.charAt(next - 1) == '\r' ? "\r" : "\n";
            }
        }

        StringBuilder comment = new StringBuilder();
        if (inline) {
            comment.append(eol).append(indent);
        }
        comment.append("/**").append(eol)
                .append(indent).append(" * TODO: ").append(safe(description)).append('.').append(eol);
        if (!tags.isEmpty()) {
            comment.append(indent).append(" *").append(eol);
            for (String tag : tags) {
                comment.append(indent).append(" * ").append(safe(tag)).append(eol);
            }
        }
        comment.append(indent).append(" */").append(eol).append(indent);
        context.edits.add(new Edit(offset, comment.toString()));
    }

    // Un comentario de bloque vacío (barra, dos asteriscos, barra) no es un Javadoc.
    private static boolean isJavadoc(String token) {
        return token.startsWith("///") || (token.startsWith("/**") && !token.equals("/**/"));
    }

    private static String safe(String value) {
        return value.replace("*/", "* /").replace('\n', ' ').replace('\r', ' ');
    }

    private static List<Integer> lineStarts(String source) {
        List<Integer> starts = new ArrayList<>();
        starts.add(0);
        for (int i = 0; i < source.length(); i++) {
            if (source.charAt(i) == '\r') {
                if (i + 1 < source.length() && source.charAt(i + 1) == '\n') {
                    i++;
                }
                starts.add(i + 1);
            } else if (source.charAt(i) == '\n') {
                starts.add(i + 1);
            }
        }
        return starts;
    }

    private static String firstLineSeparator(String source) {
        for (int i = 0; i < source.length(); i++) {
            if (source.charAt(i) == '\r') {
                return i + 1 < source.length() && source.charAt(i + 1) == '\n' ? "\r\n" : "\r";
            }
            if (source.charAt(i) == '\n') {
                return "\n";
            }
        }
        return "\n";
    }

    /**
     * Sangría que usa el fuente: un tabulador si la primera línea sangrada empieza por
     * tabulador; cuatro espacios en otro caso (también si no hay ninguna línea sangrada).
     */
    private static String indentUnit(String source, List<Integer> starts) {
        for (int start : starts) {
            if (start < source.length()) {
                char c = source.charAt(start);
                if (c == '\t') {
                    return "\t";
                }
                if (c == ' ') {
                    return "    ";
                }
            }
        }
        return "    ";
    }

    /** Lo que comparten todas las inserciones de un mismo fuente. */
    private static final class Context {
        final String source;
        final List<Integer> lineStarts;
        final String defaultEol;
        final String indentUnit;
        final List<Edit> edits = new ArrayList<>();

        Context(String source) {
            this.source = source;
            this.lineStarts = lineStarts(source);
            this.defaultEol = firstLineSeparator(source);
            this.indentUnit = indentUnit(source, lineStarts);
        }
    }

    private static final class Edit {
        final int offset;
        final String text;

        Edit(int offset, String text) {
            this.offset = offset;
            this.text = text;
        }
    }

    static final class Result {
        final String source;
        final int addedComments;

        Result(String source, int addedComments) {
            this.source = source;
            this.addedComments = addedComments;
        }
    }
}
