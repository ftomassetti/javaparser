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
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The type of a call to a signature polymorphic method (JLS 15.12.3). */
class SignaturePolymorphicMethodsTest extends AbstractResolutionTest {

    @BeforeEach
    void setup() {
        ParserConfiguration config = new ParserConfiguration();
        config.setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver(false)));
        StaticJavaParser.setConfiguration(config);
    }

    @Test
    void asAStatementItIsVoid() {
        assertEquals("void", typeOfCall("handle.invokeExact(1);"));
    }

    @Test
    void asTheOperandOfACastItHasTheErasureOfItsType() {
        assertEquals("int", typeOfCall("int i = (int) handle.invoke();"));
        assertEquals("java.util.List", typeOfCall("Object o = (List<String>) handle.invoke();"));
    }

    @Test
    void elsewhereItIsObject() {
        assertEquals("java.lang.Object", typeOfCall("Object o = handle.invoke();"));
        assertEquals("java.lang.Object", typeOfCall("Callable<Object> c = () -> handle.invoke();"));
    }

    @Test
    void theOtherMethodsKeepTheirType() {
        assertEquals("java.lang.Object", typeOfCall("handle.invokeWithArguments(1);"));
    }

    private static String typeOfCall(String statement) {
        String code = "import java.util.*; import java.util.concurrent.*; import java.lang.invoke.*;"
                + " class A { void m(MethodHandle handle) throws Throwable { " + statement + " } }";
        return StaticJavaParser.parse(code)
                .findFirst(MethodCallExpr.class)
                .get()
                .calculateResolvedType()
                .describe();
    }
}
