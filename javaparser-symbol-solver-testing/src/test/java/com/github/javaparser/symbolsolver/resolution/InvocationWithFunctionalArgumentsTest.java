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
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The types of an invocation with lambdas, method references and other invocations among its arguments, which are
 * inferred together (JLS 18.5.2).
 */
class InvocationWithFunctionalArgumentsTest extends AbstractResolutionTest {

    @BeforeEach
    void setup() {
        ParserConfiguration config = new ParserConfiguration();
        config.setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver(false)));
        StaticJavaParser.setConfiguration(config);
    }

    /** @return the type of the expression that is written in that way, on one line, in the method m */
    private static String typeOf(String expression, String bodyOfM) {
        String code = "import java.util.*; import java.util.function.*; import java.util.stream.*; class A {"
                + " static <T, R> List<R> mapAll(List<T> list, Function<? super T, ? extends R> f) { return null; }"
                + " static <T> List<T> listOf(T t) { return null; }"
                + " void m(List<String> names, List<? extends Number> numbers, Map<String, List<Integer>> map) {"
                + bodyOfM + " } }";
        MethodDeclaration m = StaticJavaParser.parse(code)
                .getClassByName("A")
                .get()
                .getMethodsByName("m")
                .get(0);
        return m.findAll(Expression.class).stream()
                .filter(e -> e.toString().replaceAll("\\s+", " ").equals(expression))
                .findFirst()
                .get()
                .calculateResolvedType()
                .describe();
    }

    @Test
    void theParameterOfALambdaHasTheTypeInferredFromTheOtherArguments() {
        String body = "mapAll(names, s -> s.length());";
        assertEquals("java.lang.String", typeOf("s", body));
        assertEquals("int", typeOf("s.length()", body));
    }

    @Test
    void theResultOfALambdaDeterminesTheTypeOfTheInvocation() {
        String body = "Object o = mapAll(names, s -> s.length());";
        assertEquals("java.util.List<java.lang.Integer>", typeOf("mapAll(names, s -> s.length())", body));
        assertEquals(
                "java.util.List<java.lang.Integer>",
                typeOf(
                        "mapAll(names, s -> { if (s.isEmpty()) { return 1; } return 2; })",
                        "Object o = mapAll(names, s -> { if (s.isEmpty()) { return 1; } return 2; });"));
    }

    @Test
    void theTypeOfALambdaIsTheGroundTypeOfItsTargetType() {
        assertEquals(
                "java.util.function.Function<java.lang.String, java.lang.Integer>",
                typeOf("s -> s.length()", "mapAll(names, s -> s.length());"));
        assertEquals(
                "java.util.function.Predicate<java.lang.String>",
                typeOf("s -> s.isEmpty()", "names.stream().filter(s -> s.isEmpty());"));
        assertEquals(
                "java.util.function.Consumer<java.lang.String>",
                typeOf("s -> System.out.println(s)", "names.forEach(s -> System.out.println(s));"));
    }

    @Test
    void aMethodReferenceDeterminesTheTypeOfTheInvocation() {
        String body = "Object o = names.stream().map(String::length).collect(Collectors.toSet());";
        assertEquals(
                "java.util.function.Function<java.lang.String, java.lang.Integer>", typeOf("String::length", body));
        assertEquals("java.util.stream.Stream<java.lang.Integer>", typeOf("names.stream().map(String::length)", body));
    }

    @Test
    void anInvocationThatIsAnArgumentIsInferredWithTheInvocationThatReceivesIt() {
        String body = "Object o = names.stream().map(s -> s.length()).collect(Collectors.toList());";
        assertEquals(
                "java.util.stream.Collector<java.lang.Integer, ?, java.util.List<java.lang.Integer>>",
                typeOf("Collectors.toList()", body));
        assertEquals(
                "java.util.List<java.lang.Integer>",
                typeOf("names.stream().map(s -> s.length()).collect(Collectors.toList())", body));
    }

    @Test
    void lambdasThatAreArgumentsOfANestedInvocationAreInferredWithTheOutermostInvocation() {
        String body = "Object o = names.stream().collect(Collectors.toMap(s -> s, s -> s.length()));";
        assertEquals(
                "java.util.Map<java.lang.String, java.lang.Integer>",
                typeOf("names.stream().collect(Collectors.toMap(s -> s, s -> s.length()))", body));
        assertEquals(
                "java.util.function.Function<java.lang.String, java.lang.Integer>", typeOf("s -> s.length()", body));
    }

    @Test
    void theTargetTypeOfTheInvocationDeterminesTheParameterOfALambda() {
        String body = "Comparator<String> c = Comparator.comparing(s -> s.length());";
        assertEquals("java.lang.String", typeOf("s", body));
        assertEquals("java.util.Comparator<java.lang.String>", typeOf("Comparator.comparing(s -> s.length())", body));
    }

    @Test
    void aLambdaThatIsTheResultOfALambdaIsTypedByTheReturnTypeOfTheFunction() {
        String body = "Function<String, Supplier<Integer>> f = s -> () -> s.length();";
        assertEquals("java.util.function.Supplier<java.lang.Integer>", typeOf("() -> s.length()", body));
    }

    @Test
    void theParameterOfALambdaOnAWildcardReceiverHasTheCapturedType() {
        String body = "Object o = numbers.stream().map(n -> listOf(n));";
        assertEquals("? extends java.lang.Number", typeOf("n", body));
        // as javac does, the argument has the upper bound of its captured type
        assertEquals("java.util.List<java.lang.Number>", typeOf("listOf(n)", body));
    }

    @Test
    void aConstructorReferenceGivesTheTypeItCreates() {
        String body = "Object o = names.stream().collect(Collector.of(StringBuilder::new, (b, s) -> b.append(s),"
                + " (b1, b2) -> b1.append(b2)));";
        assertEquals("java.lang.StringBuilder", typeOf("b", body));
    }

    @Test
    void aReferenceToAGenericConstructorInfersTheTypeArgumentsOfTheClass() {
        String body = "Object o = Optional.of(\"a\").map(java.util.concurrent.atomic.AtomicReference::new);";
        assertEquals(
                "java.util.Optional<java.util.concurrent.atomic.AtomicReference<java.lang.String>>",
                typeOf("Optional.of(\"a\").map(java.util.concurrent.atomic.AtomicReference::new)", body));
    }

    @Test
    void aReferenceToAGenericMethodInfersItsTypeArguments() {
        String body = "Object o = names.stream().flatMap(Stream::of);";
        assertEquals("java.util.stream.Stream<java.lang.String>", typeOf("names.stream().flatMap(Stream::of)", body));
    }

    @Test
    void theDeclaredParametersOfALambdaAreKnownBeforeTheOtherLambdasAreTyped() {
        String body = "Object o = Collector.of(ArrayList::new, (list, s) -> list.add(s), (a, b) -> a,"
                + " (List<String> l) -> l.size());";
        assertEquals("java.util.List<java.lang.String>", typeOf("list", body));
    }

    @Test
    void aMethodReferenceIsResolvedWithTheParametersOfItsFunctionType() {
        String code = "import java.util.function.*; class A {"
                + " BiFunction<String, String, Integer> unbound = String::compareTo;"
                + " Function<String, Integer> statik = Integer::valueOf; }";
        List<MethodReferenceExpr> references = StaticJavaParser.parse(code).findAll(MethodReferenceExpr.class);
        assertEquals(
                "java.lang.String.compareTo(java.lang.String)",
                references.get(0).resolve().getQualifiedSignature());
        assertEquals(
                "java.lang.Integer.valueOf(java.lang.String)",
                references.get(1).resolve().getQualifiedSignature());
    }

    @Test
    void superInTheBodyOfAnEnumConstantIsTheEnum() {
        String code = "enum E { A { String name(int i) { return super.name(i); } };"
                + " String name(int i) { return \"\"; } }";
        MethodCallExpr call =
                StaticJavaParser.parse(code).findFirst(MethodCallExpr.class).get();
        assertEquals("E", call.getScope().get().calculateResolvedType().describe());
        assertEquals("java.lang.String", call.calculateResolvedType().describe());
        assertEquals("E.name(int)", call.resolve().getQualifiedSignature());
    }

    @Test
    void anArgumentOfAnInvocationThatIsNotSolvedIsTypedAlone() {
        assertEquals("int", typeOf("names.size()", "unknown.use(names.size());"));
    }

    @Test
    void aDiamondThatIsAnArgumentIsInferredWithTheInvocationThatReceivesIt() {
        String body = "Object o = Optional.of(new ArrayList<>(names));";
        assertEquals("java.util.ArrayList<java.lang.String>", typeOf("new ArrayList<>(names)", body));
        assertEquals(
                "java.util.Optional<java.util.ArrayList<java.lang.String>>",
                typeOf("Optional.of(new ArrayList<>(names))", body));
    }

    @Test
    void anInvocationThatIsAnArgumentOfADiamondIsInferredWithIt() {
        String body = "Map<String, List<Integer>> copy = new HashMap<>(Collections.emptyMap());";
        assertEquals(
                "java.util.Map<java.lang.String, java.util.List<java.lang.Integer>>",
                typeOf("Collections.emptyMap()", body));
    }

    @Test
    void theParameterOfALambdaThatIsAnArgumentOfADiamondIsInferredFromTheTargetType() {
        String body = "TreeMap<String, Integer> sorted = new TreeMap<>((a, b) -> a.length() - b.length());";
        assertEquals("java.lang.String", typeOf("a", body));
        assertEquals(
                "java.util.TreeMap<java.lang.String, java.lang.Integer>",
                typeOf("new TreeMap<>((a, b) -> a.length() - b.length())", body));
    }
}
