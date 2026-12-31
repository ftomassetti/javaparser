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

import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TypeParameterSubstitutionTest extends AbstractResolutionTest {

    @BeforeEach
    void setup() {
        ParserConfiguration config = new ParserConfiguration();
        config.setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver(false)));
        StaticJavaParser.setConfiguration(config);
    }

    @Test
    void aTypeArgumentCanMentionTheTypeParameterItReplaces() {
        // inside Box<T>, the T of the receiver is Optional<T>: the T of that value is not replaced again
        String code = "import java.util.*; class Box<T> { T get() { return null; }"
                + " void m(Box<Optional<T>> other) { other.get(); } }";
        assertEquals(
                "java.util.Optional<T>",
                StaticJavaParser.parse(code)
                        .findFirst(MethodCallExpr.class)
                        .get()
                        .calculateResolvedType()
                        .describe());
    }

    @Test
    void theTypeParametersAreReplacedAllAtOnce() {
        // Pair<B, A> gives B to A and A to B
        assertEquals("Base<B, A>", typeOfFirstCall("Pair<B, A> p", "p.self()"));
        assertEquals("java.util.List<B>", typeOfFirstCall("Pair<B, A> p", "p.list()"));
    }

    @Test
    void aTypeArgumentCanBeAWildcardOnTheTypeParameterItReplaces() {
        assertEquals("java.util.List<? extends A>", typeOfFirstCall("Pair<? extends A, B> p", "p.list()"));
    }

    @Test
    void theComponentTypeOfAnArrayIsReplaced() {
        assertEquals("java.lang.String[]", typeOfFirstCall("Pair<String, B> p", "p.array()"));
    }

    @Test
    void anInheritedArrayIsPassedToAMethodThatExpectsIt() {
        assertEquals("int", typeOfFirstCall("int i", "size(lists())"));
    }

    @Test
    void theReceiverCanHaveAWildcardOnAnotherTypeParameterWithTheSameName() {
        String code = "import java.util.*; class Builder<N> { List<N> order; N first; }"
                + " class Network<N> { Network(Builder<? super N> builder) { Object o = %s; } }";
        assertEquals("java.util.List<? super N>", typeOfFirstFieldAccess(String.format(code, "builder.order")));
        assertEquals("? super N", typeOfFirstFieldAccess(String.format(code, "builder.first")));
    }

    @Test
    void theTypeParametersOfTheSupertypeAreSwapped() {
        String code = "class Base<K, V> { Base<K, V> self; } class Inverse<K, V> extends Base<V, K> {"
                + " Object o = this.self; }";
        assertEquals("Base<V, K>", typeOfFirstFieldAccess(code));
    }

    @Test
    void theFieldOfARawTypeIsErased() {
        String code =
                "import java.util.*; class Box<T extends Number> { T value; List<T> list; static List<String> names;"
                        + " void m(Box raw) { Object o = %s; } }";
        assertEquals("java.lang.Number", typeOfFirstFieldAccess(String.format(code, "raw.value")));
        assertEquals("java.util.List", typeOfFirstFieldAccess(String.format(code, "raw.list")));
        assertEquals("java.util.List<java.lang.String>", typeOfFirstFieldAccess(String.format(code, "raw.names")));
    }

    private static String typeOfFirstFieldAccess(String code) {
        return StaticJavaParser.parse(code)
                .findFirst(FieldAccessExpr.class)
                .get()
                .calculateResolvedType()
                .describe();
    }

    private static String typeOfFirstCall(String parameter, String call) {
        String code = "import java.util.*; class Base<X, Y> { Base<X, Y> self() { return this; }"
                + " List<X> list() { return null; } X[] array() { return null; } List<X>[] lists() { return null; } }"
                + " class Pair<A, B> extends Base<A, B> { int size(List<A>[] lists) { return 0; } void m(" + parameter
                + ") { " + call + "; } }";
        return StaticJavaParser.parse(code)
                .findFirst(MethodCallExpr.class)
                .get()
                .calculateResolvedType()
                .describe();
    }
}
