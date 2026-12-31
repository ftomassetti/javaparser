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
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.VariableDeclarationExpr;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The type of class literals (JLS 15.8.2) and of calls to getClass() (JLS 4.3.2). */
class ClassObjectsTest extends AbstractResolutionTest {

    @BeforeEach
    void setup() {
        ParserConfiguration config = new ParserConfiguration();
        config.setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver(false)));
        StaticJavaParser.setConfiguration(config);
    }

    @Test
    void theClassLiteralOfAPrimitiveTypeIsBoxed() {
        assertEquals("java.lang.Class<java.lang.Integer>", typeOf("int.class"));
        assertEquals("java.lang.Class<java.lang.Void>", typeOf("void.class"));
        assertEquals("java.lang.Class<int[]>", typeOf("int[].class"));
    }

    @Test
    void getClassGivesTheErasureOfTheReceiver() {
        assertEquals("java.lang.Class<? extends java.lang.String>", typeOf("s.getClass()"));
        assertEquals("java.lang.Class<? extends java.util.List>", typeOf("list.getClass()"));
        assertEquals("java.lang.Class<? extends A>", typeOf("getClass()"));
        assertEquals("java.lang.Class<? extends A>", typeOf("this.getClass()"));
    }

    @Test
    void getClassOnATypeVariableGivesTheErasureOfItsBound() {
        assertEquals("java.lang.Class<? extends java.lang.Comparable>", typeOf("t.getClass()"));
        assertEquals("java.lang.Class<? extends java.lang.Object>", typeOf("u.getClass()"));
    }

    @Test
    void getClassOnAnArray() {
        assertEquals("java.lang.Class<? extends java.lang.Comparable[]>", typeOf("ts.getClass()"));
        assertEquals("java.lang.Class<? extends int[]>", typeOf("ints.getClass()"));
    }

    private static String typeOf(String expression) {
        String code = "class A<T extends Comparable<T>, U> { void m(String s, java.util.List<String> list, T t, U u,"
                + " T[] ts, int[] ints) { Object o = " + expression + "; } }";
        Expression initializer = StaticJavaParser.parse(code)
                .findFirst(VariableDeclarationExpr.class)
                .get()
                .getVariable(0)
                .getInitializer()
                .get();
        return initializer.calculateResolvedType().describe();
    }
}
