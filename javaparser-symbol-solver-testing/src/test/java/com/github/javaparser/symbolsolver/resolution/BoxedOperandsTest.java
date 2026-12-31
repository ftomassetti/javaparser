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
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The type of a binary expression whose operands are boxed (JLS 5.1.8, 5.6). */
class BoxedOperandsTest extends AbstractResolutionTest {

    @BeforeEach
    void setup() {
        ParserConfiguration config = new ParserConfiguration();
        config.setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver(false)));
        StaticJavaParser.setConfiguration(config);
    }

    @Test
    void numericOperandsAreUnboxedAndPromoted() {
        assertEquals("long", typeOf("l - l"));
        assertEquals("int", typeOf("s + s"));
        assertEquals("int", typeOf("s * 1"));
        assertEquals("double", typeOf("l / 2.0"));
    }

    @Test
    void booleanOperandsAreUnboxed() {
        assertEquals("boolean", typeOf("b & b"));
        assertEquals("boolean", typeOf("b ^ true"));
    }

    @Test
    void aConcatenationIsAString() {
        assertEquals("java.lang.String", typeOf("l + \"\""));
    }

    private static String typeOf(String expression) {
        String code = "class A { void m(Long l, Short s, Boolean b) { Object o = " + expression + "; } }";
        return StaticJavaParser.parse(code)
                .findFirst(BinaryExpr.class)
                .get()
                .calculateResolvedType()
                .describe();
    }
}
