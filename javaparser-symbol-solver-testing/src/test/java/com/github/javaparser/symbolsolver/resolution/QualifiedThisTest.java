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
import com.github.javaparser.ast.expr.ThisExpr;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The enclosing class that a qualified this denotes (JLS 15.8.4). */
class QualifiedThisTest extends AbstractResolutionTest {

    @BeforeEach
    void setup() {
        ParserConfiguration config = new ParserConfiguration();
        config.setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver(false)));
        StaticJavaParser.setConfiguration(config);
    }

    @Test
    void theNameOfAnotherEnclosingClassCanEndWithTheSameLetters() {
        assertEquals("Source", typeOfThis("class Source { class SlicedSource { Object o = Source.this; } }"));
    }

    @Test
    void theNameCanBeQualified() {
        assertEquals("p.A.B", typeOfThis("package p; class A { class B { class C { Object o = A.B.this; } } }"));
    }

    @Test
    void theClassCanBeLocal() {
        assertEquals(
                "A.EntrySet",
                typeOfThis("class A { void m() { class EntrySet { Object n = new Object() {"
                        + " Object o = EntrySet.this; }; } } }"));
    }

    @Test
    void anAnonymousClassIsNotTheClassItExtends() {
        assertEquals("A", typeOfThis("class A { Object n = new A() { Object o = A.this; }; }"));
    }

    private static String typeOfThis(String code) {
        return StaticJavaParser.parse(code)
                .findFirst(ThisExpr.class)
                .get()
                .calculateResolvedType()
                .describe();
    }
}
