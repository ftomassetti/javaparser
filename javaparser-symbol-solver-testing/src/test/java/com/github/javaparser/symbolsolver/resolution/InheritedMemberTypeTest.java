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
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** An inherited member type and a type of an enclosing scope with the same name (JLS 6.4.1, 8.5). */
class InheritedMemberTypeTest extends AbstractResolutionTest {

    @BeforeEach
    void setup() {
        ParserConfiguration config = new ParserConfiguration();
        config.setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver(false)));
        StaticJavaParser.setConfiguration(config);
    }

    @Test
    void theInheritedMemberTypeIsChosen() {
        assertEquals("p.Outer.Base.Keys", typeOfField("class Base { class Keys { } }", "Base"));
        assertEquals("p.Outer.Base.Keys", typeOfField("interface Base { class Keys { } }", "Base"));
    }

    @Test
    void aPrivateMemberTypeIsNotInherited() {
        assertEquals("p.Outer.Keys", typeOfField("class Base { private class Keys { } }", "Base"));
    }

    @Test
    void aMemberTypeWithPackageAccessIsNotInheritedInAnotherPackage() {
        // java.util.HashMap declares the types KeySet and Values with package access
        String code =
                "package p; class Outer { class KeySet { } class Sub extends java.util.HashMap { KeySet field; } }";
        assertEquals("p.Outer.KeySet", typeOfField(code));
    }

    private static String typeOfField(String base, String supertype) {
        return typeOfField("package p; class Outer { class Keys { } " + base + " class Sub extends "
                + (base.startsWith("interface") ? "Object implements " : "") + supertype + " { Keys field; } }");
    }

    private static String typeOfField(String code) {
        return StaticJavaParser.parse(code)
                .findFirst(FieldDeclaration.class)
                .get()
                .getElementType()
                .resolve()
                .describe();
    }
}
