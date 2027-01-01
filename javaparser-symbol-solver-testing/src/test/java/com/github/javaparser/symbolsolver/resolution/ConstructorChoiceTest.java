/*
 * Copyright (C) 2015-2016 Federico Tomassetti
 * Copyright (C) 2017-2026 The JavaParser Team.
 *
 * This file is part of JavaParser.
 *
 * JavaParser can be used either under the terms of
 * a) the GNU Lesser General Public License as published by
 *     the Free Software Foundation, either version 3 of the License, or
 *     (at your option) any later version.
 * b) the terms of the Apache License
 *
 * You should have received a copy of both licenses in LICENCE.LGPL and
 * LICENCE.APACHE. Please refer to those files for details.
 *
 * JavaParser is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 */

package com.github.javaparser.symbolsolver.resolution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.expr.VariableDeclarationExpr;
import com.github.javaparser.ast.stmt.ExplicitConstructorInvocationStmt;
import com.github.javaparser.resolution.MethodAmbiguityException;
import com.github.javaparser.resolution.declarations.ResolvedConstructorDeclaration;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The constructor that an instance creation, {@code this(...)}, {@code super(...)} or a constructor reference
 * invokes (JLS 15.9.3, 8.8.7.1, 15.13.1). The expectations are the choices of javac.
 */
class ConstructorChoiceTest extends AbstractResolutionTest {

    private static final String CODE = "import java.util.*; import java.util.function.*;\n"
            + "class G<T> {\n"
            + "  G(T t) {}\n"
            + "  G(List<T> l, Runnable r) {}\n"
            + "  G(Supplier<T> s, int... xs) {}\n"
            + "  G() { this(() -> null, 1); }\n"
            + "  static class H extends G<String> {\n"
            + "    H() { super(\"a\"); }\n"
            + "    H(int i) { super(new ArrayList<>(), () -> {}); }\n"
            + "  }\n"
            + "  static class K { K(long l) {} K(Integer i) {} K(Integer a, Object b) {} K(Object a, Integer b) {} }\n"
            + "  static void take(BiFunction<StringBuilder, StringBuilder, StringBuilder> f) {}\n"
            + "  void m() {\n"
            + "    Object a = new G<String>(\"a\");\n"
            + "    Object b = new G<>(Arrays.asList(1), () -> {});\n"
            + "    Object c = new G<Integer>(() -> 1);\n"
            + "    Object d = new G<String>(\"x\") {};\n"
            + "    Supplier<List<String>> e = ArrayList::new;\n"
            + "    Function<Integer, List<String>> f = ArrayList::new;\n"
            + "    Function<String, G<String>> g = G::new;\n"
            + "    Object k = new K(1);\n"
            + "    Object ambiguous = new K(1, 2);\n"
            + "    take(StringBuilder::append);\n"
            + "  }\n"
            + "}";

    private CompilationUnit cu;

    @BeforeEach
    void setup() {
        ParserConfiguration config = new ParserConfiguration();
        config.setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver(false)));
        StaticJavaParser.setConfiguration(config);
        cu = StaticJavaParser.parse(CODE);
    }

    /** @return the node of that class whose code starts in that way */
    private <N extends Node> N find(Class<N> nodeClass, String start) {
        return cu.findFirst(nodeClass, node -> withSingleSpaces(node.toString()).startsWith(start))
                .get();
    }

    private static String withSingleSpaces(String code) {
        return code.replaceAll("\\s+", " ");
    }

    private String created(String start) {
        return find(ObjectCreationExpr.class, start).resolve().getQualifiedSignature();
    }

    private String typeOf(String start) {
        return find(Expression.class, start).calculateResolvedType().describe();
    }

    @Test
    void theTypeArgumentsOfTheClassReplaceItsTypeParameters() {
        assertEquals("G.G(T)", created("new G<String>(\"a\")"));
        // a lambda cannot be passed for T, which is Integer here
        assertEquals("G.G(java.util.function.Supplier<T>, int...)", created("new G<Integer>(() -> 1)"));
        assertEquals("java.util.function.Supplier<java.lang.Integer>", typeOf("() -> 1"));
    }

    @Test
    void theDiamondInfersTheTypeArgumentsOfTheClass() {
        assertEquals("G.G(java.util.List<T>, java.lang.Runnable)", created("new G<>(Arrays.asList(1)"));
        assertEquals("G<java.lang.Integer>", typeOf("new G<>(Arrays.asList(1)"));
    }

    @Test
    void anAnonymousClassHasTheConstructorsOfItsSuperclass() {
        assertEquals("G.G(T)", created("new G<String>(\"x\")"));
    }

    @Test
    void aConstructorApplicableWithoutBoxingIsChosenFirst() {
        assertEquals("G.K.K(long)", created("new K(1)"));
    }

    @Test
    void aCreationWithoutMostSpecificConstructorIsAmbiguous() {
        assertThrows(MethodAmbiguityException.class, () -> created("new K(1, 2)"));
    }

    @Test
    void thisInvokesAConstructorOfTheClass() {
        ExplicitConstructorInvocationStmt invocation = find(ExplicitConstructorInvocationStmt.class, "this(");
        assertEquals(
                "G.G(java.util.function.Supplier<T>, int...)",
                invocation.resolve().getQualifiedSignature());
        assertEquals("java.util.function.Supplier<T>", typeOf("() -> null"));
    }

    @Test
    void superInvokesAConstructorOfTheSuperclassAsItIsExtended() {
        assertEquals(
                "G.G(T)",
                find(ExplicitConstructorInvocationStmt.class, "super(\"a\")")
                        .resolve()
                        .getQualifiedSignature());
        assertEquals(
                "G.G(java.util.List<T>, java.lang.Runnable)",
                find(ExplicitConstructorInvocationStmt.class, "super(new ArrayList")
                        .resolve()
                        .getQualifiedSignature());
        // T is String for H
        assertEquals("java.util.ArrayList<java.lang.String>", typeOf("new ArrayList<>()"));
        assertEquals("java.lang.Runnable", typeOf("() -> { }"));
    }

    @Test
    void aConstructorReferenceInvokesTheConstructorForTheParametersOfTheFunctionType() {
        assertEquals(
                "java.util.ArrayList.ArrayList()",
                constructorOf("Supplier<List<String>> e").getQualifiedSignature());
        assertEquals(
                "java.util.ArrayList.ArrayList(int)",
                constructorOf("Function<Integer, List<String>> f").getQualifiedSignature());
        assertEquals("G.G(T)", constructorOf("Function<String, G<String>> g").getQualifiedSignature());
    }

    private ResolvedConstructorDeclaration constructorOf(String startOfDeclaration) {
        return find(VariableDeclarationExpr.class, startOfDeclaration)
                .findFirst(MethodReferenceExpr.class)
                .get()
                .resolveInvokedConstructor();
    }

    @Test
    void aMethodReferenceDoesNotDenoteAMethodThatIsNotAccessible() {
        // AbstractStringBuilder, which is not public, declares append(AbstractStringBuilder)
        MethodReferenceExpr append = find(MethodReferenceExpr.class, "StringBuilder::append");
        assertEquals(
                "java.lang.StringBuilder.append(java.lang.CharSequence)",
                append.resolve().getQualifiedSignature());
    }
}
