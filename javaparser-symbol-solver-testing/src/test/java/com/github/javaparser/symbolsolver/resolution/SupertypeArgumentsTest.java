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

import com.github.javaparser.JavaParser;
import com.github.javaparser.JavaParserAdapter;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.resolution.types.ResolvedReferenceType;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.Test;

/**
 * The type arguments in the extends and implements clauses.
 */
class SupertypeArgumentsTest extends AbstractResolutionTest {

    private static CompilationUnit parse(String code) {
        ParserConfiguration config =
                new ParserConfiguration().setSymbolResolver(new JavaSymbolSolver(new ReflectionTypeSolver()));
        return JavaParserAdapter.of(new JavaParser(config)).parse("import java.util.*; " + code);
    }

    private static ResolvedReferenceType superclassOf(CompilationUnit cu, String name) {
        return cu.getClassByName(name).get().resolve().getAncestors().get(0);
    }

    @Test
    void theTypeOfAnInheritedFieldIsTheSameAsThatOfADeclaredField() {
        CompilationUnit cu = parse("class Base<E> { List<E> inherited; } "
                + "class A<F> extends Base<F> { List<F> declared; "
                + "static class Pair<T> { Pair(List<T> first, List<T> second) { } } "
                + "Object o = new Pair<>(inherited, declared); }");
        ObjectCreationExpr creation = cu.findFirst(ObjectCreationExpr.class).get();
        ResolvedType inherited = creation.getArgument(0).calculateResolvedType();
        ResolvedType declared = creation.getArgument(1).calculateResolvedType();
        assertEquals(declared, inherited);
        assertEquals(inherited, declared);
        assertEquals(declared.hashCode(), inherited.hashCode());
        assertEquals("A.Pair<F>", creation.calculateResolvedType().describe());
    }

    @Test
    void aTypeArgumentCanMentionTheDeclarationAndItsMembers() {
        CompilationUnit cu = parse("class Base<E> { } class A extends Base<A.Member> { static class Member { } } "
                + "class B<T extends B<T>> extends Base<B<T>> { }");
        assertEquals("Base<A.Member>", superclassOf(cu, "A").describe());
        assertEquals("Base<B<T>>", superclassOf(cu, "B").describe());
    }

    @Test
    void aTypeArgumentThatCannotBeResolvedDoesNotHideTheSupertype() {
        CompilationUnit cu = parse("class Base<E> { } class A extends Base<Missing> { }");
        assertEquals("Base", superclassOf(cu, "A").getQualifiedName());
    }
}
