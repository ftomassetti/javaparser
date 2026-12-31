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
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.github.javaparser.JavaParser;
import com.github.javaparser.JavaParserAdapter;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.stmt.ExplicitConstructorInvocationStmt;
import com.github.javaparser.resolution.UnsolvedSymbolException;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.Test;

/**
 * A constructor that is not accessible (JLS 6.6) is not a candidate (JLS 15.9.3, 15.12.2.1).
 */
class ConstructorAccessTest extends AbstractResolutionTest {

    private static CompilationUnit parse(String code) {
        ParserConfiguration config =
                new ParserConfiguration().setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver()));
        return JavaParserAdapter.of(new JavaParser(config)).parse(code);
    }

    private static String constructorOf(String expression) {
        return parse("class A { Object o = " + expression + "; }")
                .findFirst(ObjectCreationExpr.class)
                .get()
                .resolve()
                .getSignature();
    }

    @Test
    void aPrivateConstructorOfAnotherTopLevelClassIsNotACandidate() {
        assertEquals("AssertionError(java.lang.Object)", constructorOf("new AssertionError(\"message\")"));
    }

    @Test
    void aPackagePrivateConstructorOfAnotherPackageIsNotACandidate() {
        assertEquals(
                "URLClassLoader(java.net.URL[], java.lang.ClassLoader)",
                constructorOf("new java.net.URLClassLoader(new java.net.URL[0], null)"));
    }

    @Test
    void aProtectedConstructorOfAnotherPackageIsACandidateOnlyForASubclass() {
        assertEquals(
                "ExecutionException(java.lang.Throwable)",
                constructorOf("new java.util.concurrent.ExecutionException(null)"));
        assertEquals(
                "ExecutionException(java.lang.String)",
                constructorOf("new java.util.concurrent.ExecutionException(\"message\") { }"));
        assertEquals(
                "ExecutionException(java.lang.String)",
                parse("class A extends java.util.concurrent.ExecutionException { A() { super(\"message\"); } }")
                        .findFirst(ExplicitConstructorInvocationStmt.class)
                        .get()
                        .resolve()
                        .getSignature());
        assertThrows(
                UnsolvedSymbolException.class,
                () -> constructorOf("new java.util.concurrent.ExecutionException(\"message\")"));
    }

    @Test
    void aPrivateConstructorIsAccessibleInTheWholeTopLevelClass() {
        String code = "package p; class A { static class B { private B(int i) { } B(Object o) { } } "
                + "static class C { Object o = new B(1); } } class D { Object o = new A.B(1); }";
        CompilationUnit cu = parse(code);
        assertEquals(
                "B(int)",
                cu.getClassByName("A")
                        .get()
                        .findFirst(ObjectCreationExpr.class)
                        .get()
                        .resolve()
                        .getSignature());
        assertEquals(
                "B(java.lang.Object)",
                cu.getClassByName("D")
                        .get()
                        .findFirst(ObjectCreationExpr.class)
                        .get()
                        .resolve()
                        .getSignature());
    }

    @Test
    void theConstructorDenotedByAConstructorReferenceIsAccessible() {
        MethodReferenceExpr reference = parse(
                        "class A { java.util.function.Function<String, Error> f = AssertionError::new; }")
                .findFirst(MethodReferenceExpr.class)
                .get();
        assertEquals(
                "AssertionError(java.lang.Object)",
                reference.resolveInvokedConstructor().getSignature());
    }
}
