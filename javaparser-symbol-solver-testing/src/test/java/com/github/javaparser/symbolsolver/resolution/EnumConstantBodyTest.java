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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.resolution.declarations.ResolvedMethodDeclaration;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.javaparsermodel.declarations.JavaParserAnonymousClassDeclaration;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The class body of an enum constant declares an anonymous class that extends the enum (JLS 8.9.1). The methods
 * invoked are those that javac invokes.
 */
class EnumConstantBodyTest extends AbstractResolutionTest {

    private static final String CODE = "enum E {\n"
            + "  A(helper(1)) {\n"
            + "    @Override long put(byte[] bytes) { return lower(bytes) + shared(2); }\n"
            + "    private long lower(byte[] b) { return 0; }\n"
            + "  },\n"
            + "  B(2) {\n"
            + "    @Override long put(byte[] bytes) { return shared(3); }\n"
            + "  };\n"
            + "  E(int i) {}\n"
            + "  static int helper(int i) { return i; }\n"
            + "  long shared(int i) { return i; }\n"
            + "  abstract long put(byte[] bytes);\n"
            + "}\n"
            + "abstract class Outer<T> { class Inner { T first() { return null; } } }\n"
            + "class Sub<T> extends Outer<T> {\n"
            + "  class Inner extends Outer<T>.Inner { void m() { first(); } }\n"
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

    private MethodCallExpr call(String text) {
        return cu.findAll(MethodCallExpr.class).stream()
                .filter(call -> call.toString().equals(text))
                .findFirst()
                .get();
    }

    @Test
    void aMethodDeclaredInTheBodyIsAMemberOfTheAnonymousClass() {
        ResolvedMethodDeclaration method = call("lower(bytes)").resolve();

        assertEquals("lower(byte[])", method.getSignature());
        assertTrue(method.declaringType() instanceof JavaParserAnonymousClassDeclaration);
        assertEquals("long", call("lower(bytes)").calculateResolvedType().describe());
    }

    @Test
    void theAnonymousClassExtendsTheEnum() {
        ResolvedMethodDeclaration method = call("lower(bytes)").resolve();

        assertEquals("E", method.declaringType().asClass().getSuperClass().get().getQualifiedName());
    }

    @Test
    void aMethodOfTheEnumIsInheritedByTheBody() {
        assertEquals("E.shared(int)", call("shared(2)").resolve().getQualifiedSignature());
        assertEquals("E.shared(int)", call("shared(3)").resolve().getQualifiedSignature());
    }

    @Test
    void theArgumentsOfTheConstantAreNotInItsBody() {
        assertEquals("E.helper(int)", call("helper(1)").resolve().getQualifiedSignature());
    }

    /** {@code Outer<T>.Inner}: the scope of the superclass has type arguments. */
    @Test
    void theSuperclassIsQualifiedByAParameterizedType() {
        assertEquals("Outer.Inner.first()", call("first()").resolve().getQualifiedSignature());
        assertEquals("T", call("first()").calculateResolvedType().describe());
    }
}
