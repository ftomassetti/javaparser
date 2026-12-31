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
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The type of a class instance creation expression that uses the diamond (JLS 15.9.3).
 */
class DiamondTest extends AbstractResolutionTest {

    @BeforeEach
    void setup() {
        ParserConfiguration config = new ParserConfiguration();
        config.setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver(false)));
        StaticJavaParser.setConfiguration(config);
    }

    /** @return the last expression of the method m that creates an instance */
    private static ObjectCreationExpr creationIn(String m) {
        String code = "import java.util.*; import java.util.function.*; class A {"
                + " static class Box<T> { Box() { } Box(T t) { } Box(Supplier<T> s, int i) { } T get() { return null; } }"
                + " static class Sorted<C extends Comparable<C>> { }"
                + " static class Tagged<T> { <T extends Number> Tagged(T tag, List<T> tags) { } }"
                + " static class Many<T> { Many(T... ts) { } }"
                + " static class Names { Names(List<String> names) { } }"
                + " static class MoreNames extends Names { MoreNames() { super(new ArrayList<>()); } }"
                + " static void take(Map<String, Integer> map) { }"
                + " static <T> T id(T t) { return t; }"
                + " List<String> strings; "
                + m + " }";
        List<ObjectCreationExpr> creations = StaticJavaParser.parse(code)
                .getClassByName("A")
                .get()
                .getMethodsByName("m")
                .get(0)
                .findAll(ObjectCreationExpr.class);
        return creations.get(creations.size() - 1);
    }

    private static String typeOfCreationIn(String m) {
        return creationIn(m).calculateResolvedType().describe();
    }

    @Test
    void theTypeArgumentsAreInferredFromTheTargetType() {
        assertEquals(
                "java.util.ArrayList<java.lang.String>",
                typeOfCreationIn("void m() { List<String> l = new ArrayList<>(); }"));
        assertEquals(
                "java.util.ArrayList<java.lang.String>", typeOfCreationIn("void m() { strings = new ArrayList<>(); }"));
        assertEquals(
                "java.util.HashMap<K, java.util.List<V>>",
                typeOfCreationIn("<K, V> Map<K, List<V>> m() { return new HashMap<>(); }"));
        assertEquals(
                "java.util.ArrayList<java.lang.String>",
                typeOfCreationIn("List<String> m(boolean b) { return b ? strings : (new ArrayList<>()); }"));
    }

    @Test
    void theTypeArgumentsAreInferredFromTheArguments() {
        assertEquals("A.Box<java.lang.Integer>", typeOfCreationIn("void m() { new Box<>(1).get(); }"));
        assertEquals(
                "java.util.ArrayList<java.lang.String>",
                typeOfCreationIn("void m() { new ArrayList<>(strings).size(); }"));
        assertEquals("A.Many<java.lang.Integer>", typeOfCreationIn("void m() { new Many<>(1, 2).hashCode(); }"));
    }

    @Test
    void theTargetTypeAndTheArgumentsAreUsedTogether() {
        assertEquals("A.Box<java.lang.Number>", typeOfCreationIn("void m() { Box<Number> b = new Box<>(1); }"));
    }

    @Test
    void aTypeArgumentWithoutConstraintsIsTheBoundOfTheTypeParameter() {
        assertEquals(
                "java.util.ArrayList<java.lang.Object>", typeOfCreationIn("void m() { new ArrayList<>().size(); }"));
        assertEquals(
                "java.util.ArrayList<java.lang.Object>",
                typeOfCreationIn("void m() { Object o = new ArrayList<>(); }"));
    }

    @Test
    void aTypeParameterOfTheConstructorIsNotTheOneOfTheClassWithTheSameName() {
        assertEquals(
                "A.Tagged<java.lang.String>",
                typeOfCreationIn("void m(List<Integer> tags) { Tagged<String> t = new Tagged<>(1, tags); }"));
    }

    @Test
    void theTargetTypeOfAnArgumentIsTheTypeOfTheParameter() {
        assertEquals(
                "java.util.HashMap<java.lang.String, java.lang.Integer>",
                typeOfCreationIn("void m() { take(new HashMap<>()); }"));
        assertEquals(
                "java.util.ArrayList<java.lang.String>",
                typeOfCreationIn("void m() { new Names(new ArrayList<>()); }"));
        assertEquals(
                "java.util.ArrayList<java.lang.Integer>",
                typeOfCreationIn("void m() { new Box<List<Integer>>(new ArrayList<>()); }"));
    }

    @Test
    void theTargetTypeOfAnArgumentOfAnExplicitConstructorInvocationIsTheTypeOfTheParameter() {
        ObjectCreationExpr creation = creationIn("void m() { new Names(null); }")
                .findCompilationUnit()
                .get()
                .findFirst(ObjectCreationExpr.class, it -> it.toString().equals("new ArrayList<>()"))
                .get();
        assertEquals(
                "java.util.ArrayList<java.lang.String>",
                creation.calculateResolvedType().describe());
    }

    @Test
    void aLambdaWithoutATypeDoesNotTakePart() {
        assertEquals(
                "A.Box<java.lang.String>", typeOfCreationIn("void m() { Box<String> b = new Box<>(() -> \"\", 1); }"));
    }

    @Test
    void theTypeNodeHasTheTypeOfTheExpression() {
        ObjectCreationExpr creation = creationIn("void m() { List<String> l = new ArrayList<>(); }");
        assertEquals(
                "java.util.ArrayList<java.lang.String>",
                creation.getType().resolve().describe());
    }

    @Test
    void theInterfaceOfAnAnonymousClassIsInferredFromTheTargetType() {
        assertEquals(
                "java.util.Comparator<java.lang.String>",
                typeOfCreationIn("void m() { Comparator<String> c = new Comparator<>() {"
                        + " public int compare(String a, String b) { return 0; } }; }"));
    }

    @Test
    void aMethodCalledOnTheExpressionHasTheInferredTypeArguments() {
        ObjectCreationExpr creation = creationIn("void m() { new Box<>(\"\").get(); }");
        MethodCallExpr call = (MethodCallExpr) creation.getParentNode().get();
        assertEquals("java.lang.String", call.calculateResolvedType().describe());
    }
}
