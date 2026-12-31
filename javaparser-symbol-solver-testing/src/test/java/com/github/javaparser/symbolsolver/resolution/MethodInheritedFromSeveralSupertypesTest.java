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

/** The method called when a type inherits several methods with the same signature. */
class MethodInheritedFromSeveralSupertypesTest extends AbstractResolutionTest {

    @BeforeEach
    void setup() {
        ParserConfiguration config = new ParserConfiguration();
        config.setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver(false)));
        StaticJavaParser.setConfiguration(config);
    }

    @Test
    void theOverridingMethodIsChosen() {
        // Base inherits m() from General; Special overrides it
        assertEquals(
                "Special.m",
                methodCalled("interface General { void m(); } interface Special extends General { void m(); }"
                        + " abstract class Base implements General { }"
                        + " abstract class A extends Base implements Special { void caller() { this.m(); } }"));
    }

    @Test
    void theMethodOfAClassThatIsNotAbstractIsChosen() {
        assertEquals(
                "Base.m",
                methodCalled("interface I { void m(); } class Base { public void m() { } }"
                        + " class A extends Base implements I { void caller() { this.m(); } }"));
    }

    @Test
    void theMethodWithTheMostSpecificReturnTypeIsChosen() {
        assertEquals(
                "I.m",
                methodCalled("interface I { String m(); } interface J { Object m(); }"
                        + " interface A extends I, J { default void caller() { this.m(); } }"));
        assertEquals(
                "J.m",
                methodCalled("interface I { Object m(); } interface J { String m(); }"
                        + " interface A extends I, J { default void caller() { this.m(); } }"));
    }

    @Test
    void betweenEquivalentAbstractMethodsTheLastOneIsChosen() {
        assertEquals(
                "J.m",
                methodCalled("interface I { void m(); } interface J { void m(); }"
                        + " interface A extends I, J { default void caller() { this.m(); } }"));
    }

    @Test
    void betweenAnAbstractClassAndAnInterfaceTheInterfaceIsChosen() {
        assertEquals(
                "java.util.List.size",
                methodCalled("abstract class A<E> extends java.util.AbstractCollection<E> implements java.util.List<E>"
                        + " { void caller() { this.size(); } }"));
    }

    @Test
    void anAbstractMethodOfAClassIsChosenWhenASuperclassImplementsIt() {
        assertEquals(
                "Middle.m",
                methodCalled("interface I { void m(); } class Base { public void m() { } }"
                        + " abstract class Middle extends Base { public abstract void m(); }"
                        + " abstract class A extends Middle implements I { void caller() { this.m(); } }"));
    }

    @Test
    void aMethodOfObjectIsNotReplacedByTheOneOfAnInterface() {
        assertEquals(
                "java.lang.Object.equals",
                methodCalled("abstract class A implements java.util.Comparator<A>"
                        + " { void caller() { this.equals(null); } }"));
    }

    private static String methodCalled(String code) {
        return StaticJavaParser.parse(code)
                .findFirst(MethodCallExpr.class)
                .get()
                .resolve()
                .getQualifiedName();
    }
}
