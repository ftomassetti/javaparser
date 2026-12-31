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

package com.github.javaparser.symbolsolver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.EnumConstantDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.declarations.ResolvedMethodDeclaration;
import com.github.javaparser.symbolsolver.javaparsermodel.declarations.JavaParserAnonymousClassDeclaration;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.junit.jupiter.api.Test;

public class Issue2284Test extends AbstractSymbolResolutionTest {

    @Test
    public void test() {

        TypeSolver typeSolver = new ReflectionTypeSolver(false);
        ParserConfiguration config = new ParserConfiguration();
        config.setSymbolResolver(new JavaSymbolSolver(typeSolver));
        StaticJavaParser.setConfiguration(config);

        String s = "public enum Enum {\n" + "    CONSTANT_ENUM() {\n"
                + "        @Override\n"
                + "        String getEnumName() {\n"
                + "            return \"CONSTANT_ENUM\";\n"
                + "        }\n"
                + "    };\n"
                + "  \n"
                + "    String getEnumName() {\n"
                + "        return \"default\";\n"
                + "    }\n"
                + "}";

        CompilationUnit cu = StaticJavaParser.parse(s);
        MethodDeclaration ofConstant = cu.findFirst(EnumConstantDeclaration.class)
                .get()
                .getClassBody()
                .get(0)
                .asMethodDeclaration();
        MethodDeclaration ofEnum = cu.findFirst(EnumDeclaration.class)
                .get()
                .getMethodsByName("getEnumName")
                .get(0);

        // the method of the body of the constant is declared by the anonymous class of that body (JLS 8.9.1)
        ResolvedMethodDeclaration methodOfConstant = ofConstant.resolve();
        assertEquals("getEnumName()", methodOfConstant.getSignature());
        assertTrue(methodOfConstant.declaringType() instanceof JavaParserAnonymousClassDeclaration);
        assertEquals("Enum.getEnumName()", ofEnum.resolve().getQualifiedSignature());
    }
}
