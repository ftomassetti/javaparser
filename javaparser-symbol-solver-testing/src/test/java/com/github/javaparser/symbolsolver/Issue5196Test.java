/*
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

package com.github.javaparser.symbolsolver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.javaparser.JavaParserAdapter;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.symbolsolver.resolution.AbstractResolutionTest;
import org.junit.jupiter.api.Test;

/**
 * A type parameter that receives several arguments is inferred as the least upper bound of their types, whatever the
 * form of the call.
 */
class Issue5196Test extends AbstractResolutionTest {

    private static final String DECLARATIONS = "import java.util.*;\n"
            + "import static java.util.Arrays.asList;\n"
            + "import java.util.function.*;\n"
            + "import java.util.stream.Stream;\n"
            + "interface Base {}\n"
            + "class SubA implements Base {}\n"
            + "class SubB implements Base {}\n"
            + "class Example {\n"
            + "    static <T> T id(T a) { return null; }\n"
            + "    static <T> T two(T a, T b) { return null; }\n"
            + "    static <T> T three(T a, T b, T c) { return null; }\n"
            + "    static <T> List<T> of(T... a) { return null; }\n"
            + "    static <T> T max(T a, Comparator<? super T> c) { return null; }\n"
            + "    static <T> T both(Comparator<? super T> a, Comparator<? super T> b) { return null; }\n"
            + "    static <T> T first(List<T> a, T b) { return null; }\n"
            + "    static <T> T ofLists(Consumer<? super List<T>> c, T a) { return null; }\n"
            + "    static <T> T ofBoth(List<T> a, List<T> b) { return null; }\n"
            + "    static <T> List<T> empty() { return null; }\n"
            + "    static <T> T ofArrays(Consumer<? super T[]> c, T[] a) { return null; }\n";

    /** Returns the type of the given call, whose arguments may be the parameters declared here. */
    private String typeOf(String call) {
        String code = DECLARATIONS
                + "    <U> void caller(Integer i, Double d, Long l, SubA sa, SubB sb, U u, String s,\n"
                + "            Comparator<Object> co, Comparator<Integer> ci, Comparator<? super Integer> cs,\n"
                + "            List<? super Integer> ls, U[] us, String[] ss, int[] is,\n"
                + "            List<Integer> li, Comparator<? extends Number> cn, Consumer<List<Number>> cl,\n"
                + "            Consumer<Number[]> ca, Consumer<Object[]> co2, Comparator<U> cu) {\n"
                + "        " + call + ";\n"
                + "    }\n"
                + "}\n";
        return JavaParserAdapter.of(createParserWithResolver(defaultTypeSolver()))
                .parse(code)
                .findFirst(MethodCallExpr.class)
                .get()
                .calculateResolvedType()
                .describe();
    }

    @Test
    void qualifiedCallDoesNotDependOnTheArgumentOrder() {
        assertLubOfNumbers("", typeOf("Example.two(i, d)"));
        assertLubOfNumbers("", typeOf("Example.two(d, i)"));
    }

    @Test
    void unqualifiedCall() {
        assertLubOfNumbers("", typeOf("two(i, d)"));
        assertLubOfNumbers("", typeOf("two(d, i)"));
    }

    @Test
    void callOnThis() {
        assertLubOfNumbers("", typeOf("this.two(i, d)"));
    }

    @Test
    void threeArguments() {
        assertLubOfNumbers("", typeOf("Example.three(i, d, l)"));
        assertLubOfNumbers("", typeOf("three(l, d, i)"));
    }

    @Test
    void commonInterface() {
        assertEquals("Base", typeOf("Example.two(sa, sb)"));
        assertEquals("Base", typeOf("two(sb, sa)"));
    }

    @Test
    void variadicArguments() {
        assertLubOfNumbers("java.util.List<", typeOf("Arrays.asList(1, 2.0)"));
        assertLubOfNumbers("java.util.stream.Stream<", typeOf("Stream.of(i, d)"));
        assertLubOfNumbers("java.util.List<", typeOf("Example.of(i, d)"));
        assertLubOfNumbers("java.util.List<", typeOf("of(i, d)"));
    }

    @Test
    void variadicArgumentWhoseTypeIsATypeVariableOfTheCaller() {
        assertEquals("java.util.List<U>", typeOf("Arrays.asList(u)"));
        assertEquals("java.util.List<java.lang.Object>", typeOf("Arrays.asList(u, 1)"));
    }

    @Test
    void arrayGivenToAVariadicParameter() {
        assertEquals("java.util.List<U>", typeOf("of(us)"));
        assertEquals("java.util.List<U>", typeOf("Arrays.asList(us)"));
        assertEquals("java.util.List<java.lang.String>", typeOf("Example.of(ss)"));
        assertEquals("java.util.List<int[]>", typeOf("of(is)"));
    }

    @Test
    void nullDoesNotWidenTheOtherArgument() {
        assertEquals("java.lang.Integer", typeOf("Example.two(null, i)"));
        assertEquals("java.lang.Integer", typeOf("two(i, null)"));
        assertEquals("java.util.List<SubA>", typeOf("Example.of(sa, null)"));
        assertEquals("java.util.List<SubA>", typeOf("of(sa, null)"));
    }

    @Test
    void onlyNullArguments() {
        assertEquals("java.lang.Object", typeOf("Example.two(null, null)"));
        assertEquals("java.lang.Object", typeOf("two(null, null)"));
    }

    @Test
    void lowerBoundedWildcardDoesNotWidenTheOtherArgument() {
        assertEquals("java.lang.String", typeOf("Example.max(s, co)"));
        assertEquals("java.lang.String", typeOf("max(s, co)"));
    }

    @Test
    void lowerBoundedWildcardIsUsedWithoutAnyOtherInformation() {
        assertEquals("java.lang.Integer", typeOf("Example.max(null, ci)"));
        assertEquals("java.lang.Integer", typeOf("max(null, ci)"));
    }

    // The captured type of the wildcard, as for javac
    @Test
    void capturedTypeOfALowerBoundedWildcard() {
        assertEquals("? super java.lang.Integer", typeOf("Example.max(null, cs)"));
        assertEquals("? super java.lang.Integer", typeOf("max(null, cs)"));
    }

    @Test
    void elementOfALowerBoundedWildcardIsItsCapturedType() {
        assertEquals("? super java.lang.Integer", typeOf("Example.first(ls, null)"));
        assertEquals("? super java.lang.Integer", typeOf("first(ls, i)"));
    }

    @Test
    void lowerBoundedWildcardWithATypeVariableOfTheCaller() {
        assertEquals("U", typeOf("Example.max(u, cu)"));
        assertEquals("U", typeOf("max(u, cu)"));
        assertEquals("U", typeOf("max(null, cu)"));
    }

    @Test
    void argumentWhoseOwnTypeIsNotInferredGivesNoInformation() {
        assertEquals("java.lang.Integer", typeOf("Example.ofBoth(li, Collections.emptyList())"));
        assertEquals("java.lang.Integer", typeOf("ofBoth(Collections.emptyList(), li)"));
        assertEquals("java.lang.Integer", typeOf("Example.ofBoth(empty(), li)"));
        assertEquals("java.lang.Integer", typeOf("ofBoth(li, empty())"));
    }

    @Test
    void typeVariableOfTheCallerIsNotAnUninferredType() {
        assertEquals("java.lang.Object", typeOf("Example.two(u, i)"));
        assertEquals("java.lang.Object", typeOf("two(i, u)"));
        assertEquals("java.util.List<java.lang.Object>", typeOf("asList(i, u)"));
    }

    @Test
    void receiverWithoutTypeArguments() {
        assertEquals("java.lang.Object", typeOf("new HashMap<>().put(null, new Object())"));
    }

    @Test
    void mostSpecificOfTheLowerBoundedWildcards() {
        assertEquals("java.lang.Integer", typeOf("Example.both(co, ci)"));
        assertEquals("java.lang.Integer", typeOf("both(ci, co)"));
    }

    @Test
    void capturedTypeOfAnUpperBoundedWildcard() {
        assertEquals("? extends java.lang.Number", typeOf("Example.max(null, cn)"));
        assertEquals("? extends java.lang.Number", typeOf("max(null, cn)"));
    }

    @Test
    void typeArgumentInALowerBoundedWildcard() {
        assertEquals("java.lang.Number", typeOf("Example.ofLists(cl, null)"));
        assertEquals("java.lang.Number", typeOf("ofLists(cl, i)"));
    }

    @Test
    void arrayInALowerBoundedWildcard() {
        assertEquals("java.lang.Number", typeOf("ofArrays(ca, null)"));
        assertEquals("java.lang.String", typeOf("Example.ofArrays(co2, ss)"));
    }

    @Test
    void lambdaParameterAsArgument() {
        assertEquals("java.util.stream.Stream<java.lang.Integer>", typeOf("li.stream().map(x -> id(x))"));
        assertLubOfNumbers("java.util.stream.Stream<", typeOf("li.stream().map(x -> two(x, 2.0))"));
    }

    /**
     * Checks that the type starts with the given text followed by the lub of subclasses of Number: an intersection
     * type, with the interfaces that they share.
     */
    private static void assertLubOfNumbers(String before, String type) {
        String lub = "java.lang.Number & java.lang.Comparable<? extends java.lang.Number & java.lang.Comparable";
        assertTrue(type.startsWith(before + lub), type);
    }
}
