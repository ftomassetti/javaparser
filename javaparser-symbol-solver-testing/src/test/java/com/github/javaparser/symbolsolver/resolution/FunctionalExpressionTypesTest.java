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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.expr.ConditionalExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.VariableDeclarationExpr;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Types that depend on a lambda or on a method reference: the parameter types that a method reference receives are
 * captured as the types of arguments are (JLS 15.13.1), and a conditional that a lambda returns has the return
 * type of the lambda as target type (JLS 15.25.3, 15.27.3). The expectations are the types that javac gives.
 */
class FunctionalExpressionTypesTest extends AbstractResolutionTest {

    private static final String CODE = "import java.util.*; import java.util.function.*; import java.util.stream.*;\n"
            + "class Q<T> {\n"
            + "  interface Strategy {}\n"
            + "  static abstract class Pattern implements Strategy {}\n"
            + "  static class A extends Pattern {}\n"
            + "  static class B extends Pattern {}\n"
            + "  static <T> Q<T> one(T value) { return null; }\n"
            + "  static <T> Q<T> seq(Stream<? extends T> s) { return null; }\n"
            + "  static <T> Q<T> empty() { return null; }\n"
            + "  <R> Q<R> map(Function<? super T, ? extends R> f) { return null; }\n"
            + "  static <T, V> void m(Optional<? extends T> optional, Q<Stream<? extends T>> q, boolean b,\n"
            + "      Map<String, Strategy> cache, BiFunction<String, ? super V, ? extends V> f) {\n"
            + "    Object capturedVariable = optional.map(Q::one);\n"
            + "    Object capturedVariableOfLambda = optional.map(v -> Q.one(v));\n"
            + "    Object chained = optional.map(Q::one).orElseGet(Q::empty);\n"
            + "    Object capturedArgument = q.map(Q::seq);\n"
            + "    Object inferred = cache.computeIfAbsent(\"k\", k -> b ? new A() : new B());\n"
            + "    Supplier<Collection<String>> expression = () -> b ? new TreeSet<>() : new ArrayList<>();\n"
            + "    Supplier<Collection<String>> block = () -> { return b ? new TreeSet<>() : new ArrayList<>(); };\n"
            + "    BiFunction<String, V, V> wildcard = (k, old) -> old == null ? null : f.apply(k, old);\n"
            + "    Object anonymous = new ArrayList<String>() {}.getClass();\n"
            + "  }\n"
            + "}";

    private CompilationUnit cu;

    @BeforeEach
    void parse() {
        ParserConfiguration configuration = new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_17)
                .setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver()));
        StaticJavaParser.setConfiguration(configuration);
        cu = StaticJavaParser.parse(CODE);
    }

    private Expression initializerOf(String variable) {
        return cu.findAll(VariableDeclarationExpr.class).stream()
                .map(declaration -> declaration.getVariable(0))
                .filter(declarator -> declarator.getNameAsString().equals(variable))
                .findFirst()
                .get()
                .getInitializer()
                .get();
    }

    private String typeOf(String variable) {
        return initializerOf(variable).calculateResolvedType().describe();
    }

    private String typeOfConditionalIn(String variable) {
        return initializerOf(variable)
                .findFirst(ConditionalExpr.class)
                .get()
                .calculateResolvedType()
                .describe();
    }

    @Test
    void aParameterTypeThatIsACapturedVariableIsTakenByItsBound() {
        assertEquals("java.util.Optional<Q<T>>", typeOf("capturedVariable"));
        assertEquals("java.util.Optional<Q<T>>", typeOf("capturedVariableOfLambda"));
        assertEquals("Q<T>", typeOf("chained"));
    }

    @Test
    void aParameterTypeWithAWildcardIsCaptured() {
        assertEquals("Q<Q<? extends T>>", typeOf("capturedArgument"));
    }

    @Test
    void aConditionalThatALambdaReturnsHasTheReturnTypeOfTheLambda() {
        assertEquals("Q.Strategy", typeOfConditionalIn("inferred"));
        assertEquals("java.util.Collection<java.lang.String>", typeOfConditionalIn("expression"));
        assertEquals("java.util.Collection<java.lang.String>", typeOfConditionalIn("block"));
        assertEquals("V", typeOfConditionalIn("wildcard"));
    }

    @Test
    void getClassOfAnAnonymousClassIsBoundedByThatClass() {
        String type = typeOf("anonymous");

        assertTrue(type.startsWith("java.lang.Class<? extends Q.Anonymous-"), type);
    }
}
