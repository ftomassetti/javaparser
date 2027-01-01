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

import static com.github.javaparser.StaticJavaParser.parse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseStart;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.StringProvider;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.expr.ArrayInitializerExpr;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.resolution.declarations.ResolvedValueDeclaration;
import com.github.javaparser.resolution.types.ResolvedPrimitiveType;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.javaparsermodel.JavaParserFacade;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * See issue #17
 */
class ArrayExprTest {

    @Test
    void verifyAnArrayAccessExprTypeIsCalculatedProperly() {
        String code = "class A { String[] arrSQL; String toExamine = arrSQL[1]; }";
        FieldDeclaration field = parse(code)
                .getClassByName("A")
                .get()
                .getFieldByName("toExamine")
                .get();

        ResolvedType type = JavaParserFacade.get(new ReflectionTypeSolver())
                .getType(field.getVariables().get(0).getInitializer().get());
        assertTrue(type.isReferenceType());
        assertEquals("java.lang.String", type.asReferenceType().getQualifiedName());
    }

    @Test
    void arrayLengthValueDeclaration() {
        String code = "class A { String[] arrSQL; int l = arrSQL.length; }";
        ParserConfiguration parserConfiguration = new ParserConfiguration();
        parserConfiguration.setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver()));
        CompilationUnit cu = new JavaParser(parserConfiguration)
                .parse(ParseStart.COMPILATION_UNIT, new StringProvider(code))
                .getResult()
                .get();
        FieldDeclaration field =
                cu.getClassByName("A").get().getFieldByName("l").get();

        ResolvedValueDeclaration resolvedValueDeclaration =
                ((FieldAccessExpr) field.getVariables().get(0).getInitializer().get()).resolve();
        assertEquals("length", resolvedValueDeclaration.getName());
        assertEquals(ResolvedPrimitiveType.INT, resolvedValueDeclaration.getType());
        assertTrue(resolvedValueDeclaration.isArrayLength());
    }

    @Test
    void anArrayInitializerHasTheTypeOfTheVariableItInitializes() {
        assertEquals(Arrays.asList("int[]"), typesOfArrayInitializers("class A { int[] a = {1, 2}; }"));
        assertEquals(Arrays.asList("int[]"), typesOfArrayInitializers("class A { void m() { int a[] = {1}; } }"));
        assertEquals(
                Arrays.asList("java.util.List<java.lang.String>[]"),
                typesOfArrayInitializers("class A { java.util.List<String>[] a = {null}; }"));
    }

    @Test
    void anArrayInitializerHasTheTypeOfTheArrayCreationExpressionItBelongsTo() {
        assertEquals(Arrays.asList("long[]"), typesOfArrayInitializers("class A { Object a = new long[] {1L}; }"));
    }

    @Test
    void aNestedArrayInitializerHasTheComponentTypeOfTheEnclosingOne() {
        assertEquals(
                Arrays.asList("java.lang.String[][]", "java.lang.String[]", "java.lang.String[]"),
                typesOfArrayInitializers("class A { String[][] a = {{\"a\"}, {}}; }"));
        assertEquals(
                Arrays.asList("int[][]", "int[]"),
                typesOfArrayInitializers("class A { Object a = new int[][] {{1}}; }"));
    }

    @Test
    void anArrayInitializerHasTheTypeOfTheAnnotationElementItIsTheValueOf() {
        assertEquals(
                Arrays.asList("java.lang.String[]"),
                typesOfArrayInitializers("@SuppressWarnings({\"unchecked\"}) class A { }"));
        assertEquals(
                Arrays.asList("java.lang.annotation.ElementType[]"),
                typesOfArrayInitializers(
                        "@java.lang.annotation.Target(value = {java.lang.annotation.ElementType.TYPE}) @interface A { }"));
        assertEquals(
                Arrays.asList("int[]"),
                typesOfArrayInitializers("@interface Ids { int[] ids(); } @Ids(ids = {1, 2}) class A { }"));
    }

    /** The types of the array initializers of the code, in the order of the source. */
    private static List<String> typesOfArrayInitializers(String code) {
        ParserConfiguration parserConfiguration = new ParserConfiguration();
        parserConfiguration.setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver()));
        CompilationUnit cu = new JavaParser(parserConfiguration)
                .parse(ParseStart.COMPILATION_UNIT, new StringProvider(code))
                .getResult()
                .get();
        return cu.findAll(ArrayInitializerExpr.class).stream()
                .map(initializer -> initializer.calculateResolvedType().describe())
                .collect(Collectors.toList());
    }
}
