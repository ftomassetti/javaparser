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
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.resolution.UnsolvedSymbolException;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.Test;

/**
 * Method references whose left part is the name of a variable, e.g. {@code list::size} (JLS 15.13: ExpressionName ::
 * Identifier). The parser gives to the name the nodes of a type.
 */
class MethodReferenceExpressionNameScopeTest {

    private static final String IMPORTS = "import java.util.*; import java.util.function.*; ";

    /** The type node that is the left part of the first method reference of the code. */
    private static ClassOrInterfaceType scopeOfMethodReference(String code) {
        ParserConfiguration configuration =
                new ParserConfiguration().setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver()));
        CompilationUnit cu =
                new JavaParser(configuration).parse(IMPORTS + code).getResult().get();
        MethodReferenceExpr methodReference =
                cu.findFirst(MethodReferenceExpr.class).get();
        return methodReference.getScope().asTypeExpr().getType().asClassOrInterfaceType();
    }

    @Test
    void theNameOfAParameterHasTheTypeOfTheParameter() {
        ClassOrInterfaceType scope =
                scopeOfMethodReference("class A { Supplier<Integer> m(List<String> list) { return list::size; } }");

        assertEquals("java.util.List<java.lang.String>", scope.resolve().describe());
    }

    @Test
    void theNameOfAFieldHasTheTypeOfTheField() {
        ClassOrInterfaceType scope =
                scopeOfMethodReference("class A { String text; Supplier<Integer> m() { return text::length; } }");

        assertEquals("java.lang.String", scope.resolve().describe());
    }

    @Test
    void aQualifiedNameThatIsAnEnumConstantHasTheTypeOfTheEnum() {
        ClassOrInterfaceType scope =
                scopeOfMethodReference("class A { enum Version { CURRENT; String label() { return null; } }"
                        + " Supplier<String> m() { return Version.CURRENT::label; } }");

        assertEquals("A.Version", scope.resolve().describe());
    }

    @Test
    void aQualifiedNameThatIsAFieldOfAFieldHasTheTypeOfTheLastField() {
        ClassOrInterfaceType scope = scopeOfMethodReference("class A { static class B { String text; } static B b;"
                + " Supplier<Integer> m() { return A.b.text::length; } }");

        assertEquals("java.lang.String", scope.resolve().describe());
    }

    @Test
    void aQualifiedNameThatIsAFieldOfAVariableHasTheTypeOfTheField() {
        ClassOrInterfaceType scope = scopeOfMethodReference(
                "class A { List<String> names; Supplier<Integer> m(A other) { return other.names::size; } }");

        assertEquals("java.util.List<java.lang.String>", scope.resolve().describe());
    }

    @Test
    void theNameOfATypeIsStillAType() {
        ClassOrInterfaceType scope =
                scopeOfMethodReference("class A { Function<String, Integer> m() { return String::length; } }");

        assertEquals("java.lang.String", scope.resolve().describe());
    }

    @Test
    void aNameThatIsNeitherAVariableNorATypeIsUnsolved() {
        ClassOrInterfaceType scope =
                scopeOfMethodReference("class A { Supplier<Integer> m() { return unknown::size; } }");

        assertThrows(UnsolvedSymbolException.class, scope::resolve);
    }
}
