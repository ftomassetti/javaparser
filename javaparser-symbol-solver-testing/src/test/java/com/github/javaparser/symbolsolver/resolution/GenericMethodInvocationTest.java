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
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The type of the invocation of a generic method without explicit type arguments (JLS 18.5.2).
 */
class GenericMethodInvocationTest extends AbstractResolutionTest {

    @BeforeEach
    void setup() {
        ParserConfiguration config = new ParserConfiguration();
        config.setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver(false)));
        StaticJavaParser.setConfiguration(config);
    }

    /** @return the type of the innermost method call of the method m of a class with some generic methods */
    private static String typeOfCallIn(String bodyOfM) {
        String code = "import java.util.*; class A<E> {"
                + " static <T> T id(T t) { return t; }"
                + " static <T> List<T> empty() { return null; }"
                + " static <T extends Comparable<T>> T max(T a, T b) { return a; }"
                + " <K> Map<K, E> index(K key) { return null; }"
                + " void m(A<String> a, List<? extends Number> numbers, StringBuilder builder, StringBuffer buffer) {"
                + bodyOfM + " } }";
        List<MethodCallExpr> calls = StaticJavaParser.parse(code)
                .getClassByName("A")
                .get()
                .getMethodsByName("m")
                .get(0)
                .findAll(MethodCallExpr.class);
        return calls.get(calls.size() - 1).calculateResolvedType().describe();
    }

    @Test
    void aTypeArgumentIsInferredFromTheTypeOfTheArgument() {
        assertEquals("java.lang.String", typeOfCallIn("id(\"x\").length();"));
        assertEquals("java.util.List<java.lang.Integer>", typeOfCallIn("Arrays.asList(1, 2).size();"));
        assertEquals("java.lang.String", typeOfCallIn("max(\"a\", \"b\").length();"));
    }

    @Test
    void aTypeArgumentInferredFromSeveralArgumentsIsTheirLeastUpperBound() {
        // with Comparable<...> too since Java 11
        String type = typeOfCallIn("Arrays.asList(builder, buffer).size();");
        assertTrue(type.startsWith("java.util.List<java.lang.AbstractStringBuilder & java.io.Serializable"), type);
    }

    @Test
    void theTypeParametersOfTheClassAreReplacedByTheTypeArgumentsOfTheReceiver() {
        assertEquals("java.util.Map<java.lang.Integer, java.lang.String>", typeOfCallIn("a.index(3).size();"));
    }

    @Test
    void aTypeArgumentIsInferredFromTheTargetTypeOfTheInvocation() {
        assertEquals("java.util.List<java.lang.String>", typeOfCallIn("List<String> l = empty();"));
        assertEquals("java.util.List<java.lang.String>", typeOfCallIn("List<String> l; l = Collections.emptyList();"));
        assertEquals(
                "java.util.List<java.lang.Number>", typeOfCallIn("List<Number> l = Collections.singletonList(1);"));
    }

    @Test
    void aTypeArgumentWithoutConstraintsIsTheBoundOfTheTypeParameter() {
        assertEquals("java.util.List<java.lang.Object>", typeOfCallIn("empty().size();"));
        assertEquals("java.util.Optional<java.lang.Object>", typeOfCallIn("Optional.ofNullable(null).isPresent();"));
    }

    @Test
    void aTypeArgumentCanBeAParameterizedTypeWithAWildcard() {
        assertEquals(
                "java.util.List<java.util.List<? extends java.lang.Number>>",
                typeOfCallIn("Collections.singletonList(numbers).size();"));
    }

    @Test
    void aPrimitiveTargetTypeDoesNotConstrainAnInferenceVariable() {
        assertEquals("java.lang.Integer", typeOfCallIn("long l = id(3);"));
    }
}
