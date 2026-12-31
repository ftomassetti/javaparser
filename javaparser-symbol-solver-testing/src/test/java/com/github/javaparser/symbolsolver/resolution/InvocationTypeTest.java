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
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.VariableDeclarationExpr;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The type of an invocation with raw arguments (JLS 15.12.2.6), with two arguments written in the same way, with a
 * lambda that returns a captured type, and with a type parameter bounded by itself (JLS 18.4). The expectations
 * are the types that javac gives.
 */
class InvocationTypeTest extends AbstractResolutionTest {

    private static final String CODE = "import java.util.*; import java.util.function.*;\n"
            + "class K<A, B> {\n"
            + "  static <C extends Comparable<?>> Comparator<C> natural() { return null; }\n"
            + "  static <T> Supplier<T> supplier(Supplier<? extends T> s) { return null; }\n"
            + "  static <A, B> K<A, B> of(Comparator<? super A> a, Comparator<? super B> b) { return null; }\n"
            + "  static <E extends Enum<E>> EnumSet<E> copy(EnumSet<E> s) { return null; }\n"
            + "  static <E extends Enum<E>> Set<E> immutable(EnumSet<E> s) { return null; }\n"
            + "  @SafeVarargs static <T> List<T> concat(List<? extends T>... ls) { return null; }\n"
            + "  Optional<A> min(Comparator<? super A> c) { return null; }\n"
            + "  <U> U cacheIf(boolean b, Supplier<? extends U> s) { return null; }\n"
            + "  static <X extends Comparable, Y extends Comparable> void create() {\n"
            + "    K<X, Y> twoEqualCalls = of(natural(), natural());\n"
            + "  }\n"
            + "  static <T, U, R> BiFunction<T, U, R> captured(BiFunction<? super T, ? super U, ? extends R> f) {\n"
            + "    return (t, u) -> { Object captured = supplier(() -> f.apply(t, u)); return null; };\n"
            + "  }\n"
            + "  void m(List<? extends A> other, EnumSet<?> enumSet, boolean b) {\n"
            + "    Object rawArgument = min((Comparator) natural());\n"
            + "    Object rawArray = concat(new List[] {other});\n"
            + "    Object rawEnumSet = copy((EnumSet) enumSet);\n"
            + "    Object rawNested = immutable(copy((EnumSet) enumSet));\n"
            + "    Object rawInLambda = cacheIf(b, () -> min((Comparator) natural()));\n"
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

    @Test
    void twoArgumentsWrittenInTheSameWayHaveEachTheirType() {
        List<String> types = initializerOf("twoEqualCalls").asMethodCallExpr().getArguments().stream()
                .map(argument -> argument.calculateResolvedType().describe())
                .collect(Collectors.toList());

        assertEquals("java.util.Comparator<X>", types.get(0));
        assertEquals("java.util.Comparator<Y>", types.get(1));
    }

    @Test
    void aResultOfALambdaKeepsItsCapturedType() {
        assertEquals("java.util.function.Supplier<? extends R>", typeOf("captured"));
    }

    @Test
    void aRawArgumentErasesTheReturnType() {
        assertEquals("java.util.Optional", typeOf("rawArgument"));
        assertEquals("java.util.List", typeOf("rawArray"));
    }

    @Test
    void aTypeParameterBoundedByItselfIsResolved() {
        assertEquals("java.util.EnumSet", typeOf("rawEnumSet"));
    }

    @Test
    void aRawNestedInvocationErasesTheReturnTypeOfTheEnclosingOne() {
        assertEquals("java.util.Set", typeOf("rawNested"));
        MethodCallExpr nested =
                initializerOf("rawNested").asMethodCallExpr().getArgument(0).asMethodCallExpr();
        assertEquals("java.util.EnumSet", nested.calculateResolvedType().describe());
    }

    @Test
    void aRawResultOfALambdaIsTheTypeOfTheInvocation() {
        assertEquals("java.util.Optional", typeOf("rawInLambda"));
    }

    /** JLS 4.10.4: the lub of two types with several minimal common supertypes is their intersection. */
    @Test
    void aTypeArgumentInferredFromTwoArgumentsIsAnIntersection() {
        cu = StaticJavaParser.parse("import java.util.*; import java.util.concurrent.*;\n"
                + "class U {\n"
                + "  static <T> T first(T a, T b) { return a; }\n"
                + "  static abstract class S<E> extends AbstractCollection<E> implements Set<E>, java.io.Serializable {}\n"
                + "  Set<String> m(CopyOnWriteArraySet<String> c, S<String> s) {\n"
                + "    Set<String> intersection = first(c, s);\n"
                + "    return intersection;\n"
                + "  }\n"
                + "}");

        assertEquals(
                "java.util.AbstractCollection<java.lang.String> & java.io.Serializable"
                        + " & java.util.Set<java.lang.String>",
                typeOf("intersection"));
    }
}
