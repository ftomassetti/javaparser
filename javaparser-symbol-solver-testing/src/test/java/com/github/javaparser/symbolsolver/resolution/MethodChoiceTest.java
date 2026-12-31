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
/**
 * The types of an invocation with lambdas, method references and other invocations among its arguments, which are
 * inferred together (JLS 18.5.2).
 */
package com.github.javaparser.symbolsolver.resolution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.resolution.MethodAmbiguityException;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The method that a call invokes, among the overloads (JLS 15.12.2). The expectations are the choices of javac.
 */
class MethodChoiceTest extends AbstractResolutionTest {

    private static final String IMPORTS = "import java.util.*; import java.util.function.*; ";

    @BeforeEach
    void setup() {
        ParserConfiguration config = new ParserConfiguration();
        config.setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver(false)));
        StaticJavaParser.setConfiguration(config);
    }

    /** @return the signature of the method invoked by the call written in that way in the method test of A */
    private static String chosen(String members, String call) {
        return chosenIn(IMPORTS + "class A { " + members + " void test() { " + call + "; } }", call);
    }

    private static String chosenIn(String code, String call) {
        return find(StaticJavaParser.parse(code), call).resolve().getQualifiedSignature();
    }

    private static MethodCallExpr find(CompilationUnit cu, String call) {
        return cu.findFirst(MethodCallExpr.class, c -> withSingleSpaces(c.toString())
                        .equals(withSingleSpaces(call)))
                .get();
    }

    private static String withSingleSpaces(String code) {
        return code.replaceAll("\\s+", " ");
    }

    @Test
    void aMethodIsApplicableWhenTheBoundsOfItsTypeParametersHold() {
        String members = "<U extends Comparable<? super U>> void s(U u) {} void s(Object o) {}";
        assertEquals("A.s(U)", chosen(members, "s(\"a\")"));
        assertEquals("A.s(java.lang.Object)", chosen(members, "s(new Object())"));
    }

    @Test
    void aMethodApplicableWithoutBoxingIsChosenFirst() {
        assertEquals("A.p(long)", chosen("void p(long l) {} void p(Integer i) {}", "p(1)"));
    }

    @Test
    void aMethodApplicableWithBoxingIsChosenBeforeOneOfVariableArity() {
        assertEquals("A.q(java.lang.Object)", chosen("void q(Object o) {} void q(int... i) {}", "q(1)"));
    }

    @Test
    void theMostSpecificOfTwoGenericMethodsIsChosen() {
        String members = "<T> void n(T t, String m, Object... v) {} <T> void n(T t, CharSequence m) {}"
                + " <T> void n(T t, String m) {}";
        assertEquals("A.n(T, java.lang.String)", chosen(members, "n(1, \"b\")"));
    }

    @Test
    void methodsOfVariableArityAreComparedOnTheirVariableArityParametersToo() {
        String members = "void v(String s, Object... o) {} void v(String s, Runnable... r) {}";
        assertEquals("A.v(java.lang.String, java.lang.Runnable...)", chosen(members, "v(\"a\")"));
    }

    @Test
    void aCallWithoutMostSpecificMethodIsAmbiguous() {
        String members = "void w(Integer a, Object b) {} void w(Object a, Integer b) {}";
        assertThrows(MethodAmbiguityException.class, () -> chosen(members, "w(1, 2)"));
    }

    @Test
    void theBodyOfALambdaTellsVoidFromValue() {
        String members = "void r(Runnable r) {} void r(Supplier<String> s) {}";
        assertEquals(
                "A.r(java.util.function.Supplier<java.lang.String>)", chosen(members, "r(() -> { return \"a\"; })"));
        assertEquals("A.r(java.lang.Runnable)", chosen(members, "r(() -> { })"));
    }

    @Test
    void theNumberOfParametersOfALambdaIsCompared() {
        String members = "void f(Function<String, Integer> f) {} void f(BiFunction<String, String, Integer> f) {}";
        assertEquals(
                "A.f(java.util.function.BiFunction<java.lang.String, java.lang.String, java.lang.Integer>)",
                chosen(members, "f((a, b) -> 1)"));
    }

    @Test
    void anExplicitlyTypedLambdaIsCheckedAgainstAWildcardParameterizedType() {
        String members = "void e(Predicate<? super String> p) {} void e(Object o, Object... os) {}";
        assertEquals(
                "A.e(java.util.function.Predicate<? super java.lang.String>)",
                chosen(members, "e((String s) -> s.isEmpty())"));
    }

    @Test
    void theNumberOfParametersOfTheMethodsOfAMethodReferenceIsCompared() {
        String members = "void c(Supplier<Integer> f) {} void c(Function<String, Integer> f) {}";
        assertEquals(
                "A.c(java.util.function.Function<java.lang.String, java.lang.Integer>)",
                chosen(members, "c(String::length)"));
    }

    @Test
    void anArrayConstructorReferenceTakesTheSizeOnly() {
        String members = "void g(IntFunction<int[]> f) {} void g(Supplier<int[]> f) {}";
        assertEquals("A.g(java.util.function.IntFunction<int[]>)", chosen(members, "g(int[]::new)"));
    }

    @Test
    void aConditionalWithAMethodReferenceIsAnArgument() {
        String members = "void k(Runnable r, Runnable... rs) {} void x() {}";
        assertEquals(
                "A.k(java.lang.Runnable, java.lang.Runnable...)",
                chosen(members, "k(hashCode() > 0 ? this::x : null)"));
    }

    @Test
    void aMethodThatIsNotAccessibleIsNotACandidate() {
        // AbstractStringBuilder, which is not public, declares append(StringBuffer) and append(CharSequence) too
        assertEquals(
                "java.lang.StringBuilder.append(java.lang.String)", chosen("StringBuilder sb;", "sb.append(\"a\")"));
    }

    @Test
    void aStaticMethodOfAnInterfaceIsNotInherited() {
        String code = "interface I { static void z(String s) {} }"
                + " class B implements I { void z(Object o) {} void test() { z(\"a\"); } }";
        assertEquals("B.z(java.lang.Object)", chosenIn(code, "z(\"a\")"));
    }

    @Test
    void anEnumHasTheMethodValues() {
        String code = "enum E { ONE } class A { void test() { E.values(); E.valueOf(\"ONE\"); } }";
        assertEquals("E.values()", chosenIn(code, "E.values()"));
        assertEquals("E.valueOf(java.lang.String)", chosenIn(code, "E.valueOf(\"ONE\")"));
    }

    @Test
    void aMethodOfAnAnonymousClassIsInvokedOnItsCreation() {
        String call = "new Object() {\n\n    void hello() {\n    }\n}.hello()";
        MethodCallExpr hello = StaticJavaParser.parse("class A { void test() { " + call + "; } }")
                .findFirst(MethodCallExpr.class)
                .get();
        assertEquals("hello", hello.resolve().getName());
        assertEquals("void", hello.calculateResolvedType().describe());
    }

    @Test
    void anUnboundedWildcardIsWithinTheBoundOfItsTypeParameter() {
        String members = "interface FR<E extends Throwable> { void run() throws E; }"
                + " static void t(FR<? extends Throwable> action, FR<? extends Throwable>[] rs) {}"
                + " static void t(Object action, Object rs) {}"
                + " FR<?>[] all; FR<Exception> one;";
        assertEquals(
                "A.t(A.FR<? extends java.lang.Throwable>, A.FR<? extends java.lang.Throwable>[])",
                chosen(members, "t(one, all)"));
    }

    @Test
    void aClassOfATypeVariableIsAClassOfASubtypeOfItsBound() {
        String code = "class A { static void h(Class<? extends Number> c) {} static void h(Object o, Object... os) {}"
                + " <T extends Number> void test(Class<T> c) { h(c); } }";
        assertEquals("A.h(java.lang.Class<? extends java.lang.Number>)", chosenIn(code, "h(c)"));
    }

    @Test
    void theTypeOfACallIsGivenByTheMethodChosen() {
        String code = IMPORTS + "class A { static String o(Object o) { return null; }"
                + " static <T extends Number> T o(T t) { return t; }"
                + " void test() { o(1); o(\"a\"); } }";
        CompilationUnit cu = StaticJavaParser.parse(code);
        assertEquals("java.lang.Integer", typeOf(find(cu, "o(1)")));
        assertEquals("java.lang.String", typeOf(find(cu, "o(\"a\")")));
    }

    private static String typeOf(Expression expression) {
        return expression.calculateResolvedType().describe();
    }
}
