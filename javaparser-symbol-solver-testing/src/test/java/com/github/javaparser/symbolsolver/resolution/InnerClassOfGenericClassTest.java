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
import com.github.javaparser.ast.expr.VariableDeclarationExpr;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * An inner class of a generic class is a member of a parameterization of that class (JLS 4.5): the members of
 * {@code Outer<String>.Inner} have {@code String} for the type parameter of {@code Outer}. The expectations are
 * the types that javac gives.
 */
class InnerClassOfGenericClassTest extends AbstractResolutionTest {

    private static final String CODE = "import java.util.*;\n"
            + "class Outer<T> {\n"
            + "  class Inner {\n"
            + "    T field;\n"
            + "    T one() { return null; }\n"
            + "    Set<Class<? super T>> raws() { return null; }\n"
            + "  }\n"
            + "  class Sub extends Inner {}\n"
            + "  Inner inner() { return null; }\n"
            + "  Sub sub() { return null; }\n"
            + "  static <X> Outer<X> of(Class<X> c) { return null; }\n"
            + "  void m(Outer<String> s, Outer<? extends Number> w, Class<?> c) {\n"
            + "    Object ofMethod = s.inner().one();\n"
            + "    Object ofField = s.inner().field;\n"
            + "    Object ofInherited = s.sub().one();\n"
            + "    Outer<String>.Inner written = s.inner();\n"
            + "    Object ofWritten = written.one();\n"
            + "    Object inside = inner().one();\n"
            + "    Object ofWildcard = w.inner().one();\n"
            + "    Object ofCapture = of(c).inner().raws();\n"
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

    private String typeOfInitializer(String variable) {
        Expression initializer = cu.findAll(VariableDeclarationExpr.class).stream()
                .map(declaration -> declaration.getVariable(0))
                .filter(declarator -> declarator.getNameAsString().equals(variable))
                .findFirst()
                .get()
                .getInitializer()
                .get();
        return initializer.calculateResolvedType().describe();
    }

    @Test
    void aMethodOfTheInnerClassHasTheTypeArgumentOfTheEnclosingClass() {
        assertEquals("java.lang.String", typeOfInitializer("ofMethod"));
    }

    @Test
    void aFieldOfTheInnerClassHasTheTypeArgumentOfTheEnclosingClass() {
        assertEquals("java.lang.String", typeOfInitializer("ofField"));
    }

    @Test
    void anInheritedMethodHasTheTypeArgumentOfTheEnclosingClass() {
        assertEquals("java.lang.String", typeOfInitializer("ofInherited"));
    }

    @Test
    void theEnclosingTypeCanBeWritten() {
        assertEquals("java.lang.String", typeOfInitializer("ofWritten"));
    }

    @Test
    void insideTheEnclosingClassTheTypeParameterStaysItself() {
        assertEquals("T", typeOfInitializer("inside"));
    }

    @Test
    void aWildcardOfTheEnclosingTypeIsCaptured() {
        assertEquals("? extends java.lang.Number", typeOfInitializer("ofWildcard"));
    }

    @Test
    void aCapturedTypeArgumentOfTheEnclosingTypeIsKept() {
        assertEquals("java.util.Set<java.lang.Class<? super ?>>", typeOfInitializer("ofCapture"));
    }
}
