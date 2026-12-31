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
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The type arguments that an anonymous class gives to the class or interface it extends or implements. */
class SupertypeOfAnonymousClassTest extends AbstractResolutionTest {

    private static final String BASE = "import java.util.*; class Base<T> { T field; T get() { return null; }"
            + " List<T> all() { return null; } } ";

    @BeforeEach
    void setup() {
        ParserConfiguration config = new ParserConfiguration();
        config.setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver(false)));
        StaticJavaParser.setConfiguration(config);
    }

    @Test
    void anInheritedMethodCalledWithoutReceiver() {
        assertEquals("java.lang.String", typeInAnonymousClass("Base<String>", "get()"));
        assertEquals("java.util.List<E>", typeInAnonymousClass("Base<E>", "all()"));
    }

    @Test
    void aMethodInheritedFromTheSupertypeOfTheSupertype() {
        assertEquals("java.util.Optional<E>", typeInAnonymousClass("Middle<E>", "get()"));
    }

    @Test
    void theTypeOfSuper() {
        assertEquals("Base<E>", typeInAnonymousClass("Base<E>", "super", "super.get()"));
        assertEquals("E", typeInAnonymousClass("Base<E>", "super.get()"));
    }

    @Test
    void theSupertypeCanBeRaw() {
        assertEquals("Base", typeInAnonymousClass("Base", "super", "super.get()"));
    }

    @Test
    void aTypeArgumentThatCannotBeResolvedDoesNotHideTheOtherTypes() {
        assertEquals("java.lang.String", typeInAnonymousClass("Base<Missing>", "String.valueOf(1)"));
    }

    @Test
    void anInheritedTypeIsPassedToAMethodThatExpectsIt() {
        assertEquals("int", typeInAnonymousClass("Base<E>", "sizeOf(all())"));
    }

    private static String typeInAnonymousClass(String supertype, String expression) {
        return typeInAnonymousClass(supertype, expression, expression);
    }

    /** The type of an expression, which is the call or its receiver, in the body of an anonymous class. */
    private static String typeInAnonymousClass(String supertype, String expression, String call) {
        String code = BASE
                + "class Middle<M> extends Base<Optional<M>> { } class A<E> { int sizeOf(List<E> list) { return 0; } Object o = new "
                + supertype + "() { void m() { " + call + "; } }; }";
        return StaticJavaParser.parse(code)
                .findFirst(MethodCallExpr.class)
                .get()
                .findFirst(Expression.class, e -> e.toString().equals(expression))
                .get()
                .calculateResolvedType()
                .describe();
    }
}
