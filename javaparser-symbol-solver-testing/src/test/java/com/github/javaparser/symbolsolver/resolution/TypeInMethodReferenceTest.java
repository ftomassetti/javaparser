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
import com.github.javaparser.ast.expr.TypeExpr;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The type named before the {@code ::} of a method reference (JLS 15.13). */
class TypeInMethodReferenceTest extends AbstractResolutionTest {

    @BeforeEach
    void setup() {
        ParserConfiguration config = new ParserConfiguration();
        config.setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver(false)));
        StaticJavaParser.setConfiguration(config);
    }

    @Test
    void aGenericTypeWithoutTypeArgumentsIsRaw() {
        assertEquals("java.util.ArrayList", typeBeforeColons("Supplier<List<String>> s = ArrayList::new;"));
        assertEquals("java.util.List", typeBeforeColons("Function<List<String>, Integer> f = List::size;"));
    }

    @Test
    void theTypeArgumentsAreKept() {
        assertEquals(
                "java.util.ArrayList<java.lang.String>",
                typeBeforeColons("Supplier<List<String>> s = ArrayList<String>::new;"));
    }

    @Test
    void theTypeCanBeATypeVariable() {
        assertEquals("T", typeBeforeColons("Function<T, String> f = T::toString;"));
    }

    private static String typeBeforeColons(String statement) {
        String code = "import java.util.*; import java.util.function.*; class A<T> { void m() { " + statement + " } }";
        return StaticJavaParser.parse(code)
                .findFirst(TypeExpr.class)
                .get()
                .calculateResolvedType()
                .describe();
    }
}
