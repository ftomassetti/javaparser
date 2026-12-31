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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.resolution.UnsolvedSymbolException;
import com.github.javaparser.resolution.declarations.ResolvedDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedValueDeclaration;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.Test;

/**
 * A {@link FieldAccessExpr} that is the qualified name of a type, as {@code Map.Entry} in
 * {@code Map.Entry.comparingByKey()} (JLS 6.5).
 */
class QualifiedTypeNameTest {

    /** The field access expression of the code that is written as the given text. */
    private static FieldAccessExpr fieldAccess(String code, String text) {
        ParserConfiguration configuration =
                new ParserConfiguration().setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver()));
        CompilationUnit cu =
                new JavaParser(configuration).parse(code).getResult().get();
        return cu.findFirst(FieldAccessExpr.class, f -> f.toString().equals(text))
                .get();
    }

    private static ResolvedDeclaration resolve(FieldAccessExpr fieldAccessExpr) {
        return fieldAccessExpr.getSymbolResolver().resolveDeclaration(fieldAccessExpr, ResolvedDeclaration.class);
    }

    @Test
    void aTypeNestedInAnImportedType() {
        FieldAccessExpr name = fieldAccess(
                "import java.util.Map; class A { Object m() { return Map.Entry.comparingByKey(); } }", "Map.Entry");

        ResolvedDeclaration declaration = resolve(name);

        assertTrue(declaration.isType());
        assertEquals("java.util.Map.Entry", declaration.asType().getQualifiedName());
    }

    @Test
    void aTypeNestedInATypeOfTheSameFile() {
        FieldAccessExpr name =
                fieldAccess("class A { enum Color { RED } Object m() { return A.Color.RED; } }", "A.Color");

        ResolvedDeclaration declaration = resolve(name);

        assertTrue(declaration.isType());
        assertEquals("A.Color", declaration.asType().getQualifiedName());
    }

    @Test
    void aFullyQualifiedName() {
        FieldAccessExpr name = fieldAccess(
                "class A { Object m() { return java.util.Collections.emptyList(); } }", "java.util.Collections");

        ResolvedDeclaration declaration = resolve(name);

        assertTrue(declaration.isType());
        assertEquals("java.util.Collections", declaration.asType().getQualifiedName());
    }

    @Test
    void aFieldIsStillAField() {
        FieldAccessExpr name = fieldAccess("class A { Object m() { return System.out; } }", "System.out");

        ResolvedDeclaration declaration = resolve(name);

        assertTrue(declaration.isField());
        assertEquals("out", declaration.getName());
    }

    @Test
    void resolveStillGivesOnlyValues() {
        FieldAccessExpr name = fieldAccess(
                "import java.util.Map; class A { Object m() { return Map.Entry.comparingByKey(); } }", "Map.Entry");

        assertThrows(UnsolvedSymbolException.class, name::resolve);
        assertThrows(UnsolvedSymbolException.class, () -> name.getSymbolResolver()
                .resolveDeclaration(name, ResolvedValueDeclaration.class));
    }

    @Test
    void theNameOfAPackageIsUnsolved() {
        FieldAccessExpr name =
                fieldAccess("class A { Object m() { return java.util.Collections.emptyList(); } }", "java.util");

        assertThrows(UnsolvedSymbolException.class, () -> resolve(name));
    }
}
