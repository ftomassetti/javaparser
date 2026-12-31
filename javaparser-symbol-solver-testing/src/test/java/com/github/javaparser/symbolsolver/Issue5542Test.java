/*
 * Copyright (C) 2013-2026 The JavaParser Team.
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

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.expr.ConditionalExpr;
import com.github.javaparser.symbolsolver.resolution.AbstractResolutionTest;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.Test;

/** The expected types are those computed by javac, one interface being kept when it computes an intersection. */
class Issue5542Test extends AbstractResolutionTest {

    /** Returns the type of the first conditional expression of the given statement. */
    private static String typeOf(String statement) {
        ParserConfiguration configuration =
                new ParserConfiguration().setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver()));
        CompilationUnit cu = new JavaParser(configuration)
                .parse("import java.io.Serializable;\n"
                        + "import java.util.function.*;\n"
                        + "class Test {\n"
                        + "    <X, Y extends X, N extends Number, M extends Number> void m(\n"
                        + "            boolean c, boolean b, Boolean bool, int i, Integer integer, Object o, Number number,\n"
                        + "            Serializable s, String str, X x, Y y, N n, M m,\n"
                        + "            Supplier<? extends X> xs, Supplier<? extends Integer> integers,\n"
                        + "            Supplier<? extends Boolean> bools) {\n"
                        + "        " + statement + "\n"
                        + "    }\n"
                        + "}")
                .getResult()
                .get();
        return cu.findFirst(ConditionalExpr.class).get().calculateResolvedType().describe();
    }

    @Test
    void booleanWrapperAndObject() {
        assertEquals("java.lang.Object", typeOf("var r = c ? bool : o;"));
    }

    @Test
    void booleanAndObject() {
        assertEquals("java.lang.Object", typeOf("var r = c ? b : o;"));
    }

    @Test
    void objectAndTypeVariable() {
        assertEquals("java.lang.Object", typeOf("var r = c ? o : x;"));
    }

    @Test
    void typeVariableAndBoolean() {
        assertEquals("java.lang.Object", typeOf("var r = c ? x : b;"));
    }

    @Test
    void typeVariablesWithTheSameBound() {
        assertEquals("java.lang.Number", typeOf("var r = c ? n : m;"));
    }

    @Test
    void typeVariableAndTheOneItBounds() {
        assertEquals("X", typeOf("var r = c ? x : y;"));
    }

    @Test
    void typeVariableAndItsBound() {
        assertEquals("X", typeOf("var r = c ? y : x;"));
    }

    @Test
    void interfaceAndBoolean() {
        assertEquals("java.io.Serializable", typeOf("var r = c ? s : b;"));
    }

    @Test
    void intAndString() {
        // an intersection type: Integer and String share other interfaces too
        assertTrue(typeOf("var r = c ? i : str;").startsWith("java.io.Serializable & java.lang.Comparable<"));
    }

    @Test
    void numberAndInt() {
        assertEquals("java.lang.Number", typeOf("var r = c ? number : i;"));
    }

    @Test
    void intAndNull() {
        assertEquals("java.lang.Integer", typeOf("var r = c ? i : null;"));
    }

    @Test
    void nullAndBoolean() {
        assertEquals("java.lang.Boolean", typeOf("var r = c ? null : b;"));
    }

    @Test
    void booleanAndBooleanWrapper() {
        assertEquals("boolean", typeOf("var r = c ? b : bool;"));
    }

    @Test
    void objectAndLambdaParameter() {
        assertEquals("java.lang.Object", typeOf("Function<Boolean, Object> f = p -> c ? o : p;"));
    }

    // The body of the lambda has a target type, the result of the function: the conditional expression takes it
    @Test
    void lambdaParameterAndString() {
        assertEquals("java.lang.Object", typeOf("Function<String, Object> f = p -> c ? p : str;"));
    }

    @Test
    void lambdaParameterAndInt() {
        assertEquals("int", typeOf("Function<Integer, Object> f = p -> c ? p : 1;"));
    }

    @Test
    void wildcardAndItsBound() {
        assertEquals("X", typeOf("var r = c ? xs.get() : x;"));
    }

    @Test
    void wildcardOfANumberAndInt() {
        assertEquals("int", typeOf("var r = c ? integers.get() : i;"));
    }

    @Test
    void wildcardOfABooleanAndBoolean() {
        assertEquals("boolean", typeOf("var r = c ? bools.get() : b;"));
    }

    @Test
    void wildcardAndNull() {
        assertEquals("? extends X", typeOf("var r = c ? xs.get() : null;"));
    }
}
