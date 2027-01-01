/*
 * Copyright (C) 2013-2026 The JavaParser Team.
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

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.type.VarType;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.Test;

/** The type of {@code var}: upward projection (JLS §4.10.5) of the type of the initializer or of the elements. */
class VarOfCapturedTypeTest extends AbstractResolutionTest {

    @Test
    void theElementsOfAnEnhancedForAreThoseOfTheIterableSupertype() {
        assertEquals("java.lang.String", typeOfElements("Path2<Integer, String>"));
        assertEquals("java.lang.String", typeOfElements("Strings"));
        assertEquals("java.lang.Integer", typeOfElements("Iterable<Integer>"));
        assertEquals("java.lang.Number", typeOfElements("N"));
        assertEquals("java.util.Map.Entry<T, java.lang.String>", typeOfElements("Set<Map.Entry<T, String>>"));
    }

    @Test
    void theElementsOfARawIterableAreObjects() {
        assertEquals("java.lang.Object", typeOfElements("List"));
    }

    @Test
    void theElementsOfAnIterableWithAWildcardHaveItsUpperBound() {
        assertEquals("T", typeOfElements("List<? extends T>"));
        assertEquals("java.lang.Object", typeOfElements("List<?>"));
        assertEquals("java.lang.Object", typeOfElements("List<? super T>"));
        assertEquals("java.lang.Number", typeOfElements("Numbers<?>"));
    }

    @Test
    void theElementsOfAnArrayHaveItsComponentType() {
        assertEquals("java.util.List<? extends T>", typeOfElements("List<? extends T>[]"));
    }

    @Test
    void aVariableInitializedWithANameHasWildcardsInPlaceOfTheCapturedVariables() {
        assertEquals("java.util.List<? extends T>", typeOfCopy("List<? extends T>"));
        assertEquals("java.util.List<? super T>", typeOfCopy("List<? super T>"));
        assertEquals("java.util.List<?>", typeOfCopy("List<?>"));
        assertEquals("java.util.List<java.lang.String>", typeOfCopy("List<String>"));
    }

    @Test
    void anUpperBoundImpliedByTheTypeParameterIsLeftOut() {
        assertEquals("Numbers<?>", typeOfCopy("Numbers<?>"));
        assertEquals("Numbers<? extends java.lang.Integer>", typeOfCopy("Numbers<? extends Integer>"));
    }

    @Test
    void aBoundThatMentionsItsVariableEndsWithAnUnboundedWildcard() {
        assertEquals("Self<? extends Self<?>>", typeOfCopy("Self<?>"));
    }

    @Test
    void aCapturedVariableNestedInATypeArgumentIsProjected() {
        assertEquals("java.util.Iterator<? extends T>", typeOfVar("List<? extends T> x", "var y = x.iterator();"));
        assertEquals(
                "java.util.Set<? extends java.util.Map.Entry<? extends T, ?>>",
                typeOfVar("Map<? extends T, ?> x", "var y = x.entrySet();"));
    }

    private String typeOfElements(String type) {
        return typeOfVar(type + " x", "for (var y : x) {}");
    }

    private String typeOfCopy(String type) {
        return typeOfVar(type + " x", "var y = x;");
    }

    private String typeOfVar(String parameter, String statement) {
        ParserConfiguration configuration = new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_10)
                .setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver()));
        CompilationUnit cu = new JavaParser(configuration)
                .parse("import java.util.*;\n"
                        + "class A<T, N extends List<Number>> { void m(" + parameter + ") { " + statement + " } }\n"
                        + "interface Path2<X, Y> extends Iterable<Y> {}\n"
                        + "interface Strings extends List<String> {}\n"
                        + "interface Numbers<E extends Number> extends List<E> {}\n"
                        + "interface Self<S extends Self<S>> {}\n")
                .getResult()
                .get();
        return cu.findFirst(VarType.class).get().resolve().describe();
    }
}
