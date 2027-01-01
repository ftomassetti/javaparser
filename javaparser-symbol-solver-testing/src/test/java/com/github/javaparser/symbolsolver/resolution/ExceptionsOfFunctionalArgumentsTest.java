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
 * The type parameters that a functional interface throws are inferred from the checked exceptions of the lambda
 * body or of the referenced method (JLS 18.2.5, 18.1.3, 18.4). The expectations are the types that javac infers.
 */
class ExceptionsOfFunctionalArgumentsTest extends AbstractResolutionTest {

    private static final String CODE = "import java.io.IOException;\n"
            + "class I {\n"
            + "  interface FR<E extends Throwable> { void run() throws E; }\n"
            + "  interface FC<A, E extends Throwable> { void accept(A a) throws E; }\n"
            + "  interface FB<A, B, E extends Throwable> { void accept(A a, B b) throws E; }\n"
            + "  static <T extends Throwable> T run(FR<T> r) { return null; }\n"
            + "  static <T extends Throwable> T acc(FB<Long, Integer, T> c) { return null; }\n"
            + "  static void io() throws IOException {}\n"
            + "  static <O, T extends Throwable> void m(FC<O, T> consumer, O o, Object obj, FR<?>[] fr) {\n"
            + "    Object typeVariable = run(() -> consumer.accept(o));\n"
            + "    Object call = run(() -> io());\n"
            + "    Object caught = run(() -> { try { io(); } catch (IOException e) { } });\n"
            + "    Object thrown = run(() -> { throw new InterruptedException(); });\n"
            + "    Object nothing = run(() -> { });\n"
            + "    Object reference = run(I::io);\n"
            + "    Object boundReference = acc(obj::wait);\n"
            + "    Object nested = run(() -> { new Object() { void x() throws IOException { io(); } }; });\n"
            + "    Object notCaught = run(() -> { try { io(); } catch (RuntimeException x) { } });\n"
            + "    Object two = run(() -> { io(); throw new InterruptedException(); });\n"
            + "    FR<?> unbounded = () -> io();\n"
            + "    FC<? super String, ?> bounded = s -> io();\n"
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

    private String typeOf(String variable) {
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
    void theExceptionOfTheInvokedMethodIsATypeVariable() {
        assertEquals("T", typeOf("typeVariable"));
    }

    @Test
    void theBodyInvokesAMethodThatThrows() {
        assertEquals("java.io.IOException", typeOf("call"));
    }

    @Test
    void anExceptionThatTheBodyCatchesIsNotThrown() {
        assertEquals("java.lang.RuntimeException", typeOf("caught"));
    }

    @Test
    void theBodyHasAThrowStatement() {
        assertEquals("java.lang.InterruptedException", typeOf("thrown"));
    }

    @Test
    void aBodyThatThrowsNothingGivesRuntimeException() {
        assertEquals("java.lang.RuntimeException", typeOf("nothing"));
    }

    @Test
    void aMethodReferenceThrowsWhatItsMethodDeclares() {
        assertEquals("java.io.IOException", typeOf("reference"));
        assertEquals("java.lang.InterruptedException", typeOf("boundReference"));
    }

    @Test
    void theClassesDeclaredInTheBodyAreNotPartOfIt() {
        assertEquals("java.lang.RuntimeException", typeOf("nested"));
    }

    @Test
    void aCatchClauseOfAnotherTypeDoesNotCatch() {
        assertEquals("java.io.IOException", typeOf("notCaught"));
    }

    @Test
    void twoExceptionsGiveTheirLeastUpperBound() {
        assertEquals("java.lang.Exception", typeOf("two"));
    }

    /** JLS 9.9: an unbounded wildcard is replaced by the bound of its type parameter. */
    @Test
    void theGroundTypeOfAnUnboundedWildcardIsTheBoundOfTheTypeParameter() {
        assertEquals("I.FR<java.lang.Throwable>", typeOf("unbounded"));
        assertEquals("I.FC<java.lang.String, java.lang.Throwable>", typeOf("bounded"));
    }
}
