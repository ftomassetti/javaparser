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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AssignExpr;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.resolution.declarations.ResolvedTypeParameterDeclaration;
import com.github.javaparser.resolution.types.ResolvedCapturedType;
import com.github.javaparser.resolution.types.ResolvedReferenceType;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Capture conversion, JLS §5.1.10. */
class CaptureConversionTest extends AbstractResolutionTest {

    private static final String FIELDS = "import java.util.*;\n"
            + "class A<T> {\n"
            + "  Integer integer;\n"
            + "  Number number;\n"
            + "  Object object;\n"
            + "  List raw;\n"
            + "  List<String> noWildcard;\n"
            + "  List<List<?>> nestedWildcard;\n"
            + "  List<?> unbounded;\n"
            + "  List<? extends Number> upper;\n"
            + "  List<? super Integer> lower;\n"
            + "  Map<? extends T, ? super T> two;\n"
            + "  Map<?, ?> twoUnbounded;\n"
            + "  EnumSet<?> recursiveBound;\n"
            + "  EnumSet<? extends Comparable<?>> twoBounds;\n"
            + "  Numbers<? extends Integer> narrowerThanTheDeclaredBound;\n"
            + "}\n"
            + "class Numbers<N extends Number> {}\n";

    @Test
    void onlyTheTypeArgumentsThatAreWildcardsAreReplaced() {
        assertSameAfterCapture("integer");
        assertSameAfterCapture("raw");
        assertSameAfterCapture("noWildcard");
        assertSameAfterCapture("nestedWildcard");
        assertTrue(capturedArgument("unbounded", 0).isTypeVariable());
        assertFalse(capturedArgument("unbounded", 0).isWildcard());
    }

    @Test
    void aCapturedVariableIsDescribedAsItsWildcard() {
        assertEquals(
                "java.util.Map<? extends T, ? super T>",
                typeOfField("two").capture().describe());
        assertEquals(
                "?",
                ((ResolvedCapturedType) capturedArgument("unbounded", 0))
                        .getWildcard()
                        .describe());
    }

    @Test
    void theBoundsAreThoseOfTheWildcardAndOfTheTypeParameter() {
        assertEquals("[extends java.lang.Object]", boundsOf(capturedArgument("unbounded", 0)));
        assertEquals("[extends java.lang.Number]", boundsOf(capturedArgument("upper", 0)));
        assertEquals("[extends java.lang.Object, super java.lang.Integer]", boundsOf(capturedArgument("lower", 0)));
        assertEquals("[extends java.lang.Enum<?>]", boundsOf(capturedArgument("recursiveBound", 0)));
        assertEquals(
                "[extends java.lang.Comparable<?>, extends java.lang.Enum<? extends java.lang.Comparable<?>>]",
                boundsOf(capturedArgument("twoBounds", 0)));
        assertEquals("[extends java.lang.Integer]", boundsOf(capturedArgument("narrowerThanTheDeclaredBound", 0)));
    }

    @Test
    void aBoundOfTheTypeParameterRefersToTheCapturedVariable() {
        ResolvedType captured = capturedArgument("recursiveBound", 0);
        ResolvedType bound = captured.asTypeParameter()
                .getUpperBound()
                .asReferenceType()
                .typeParametersValues()
                .get(0);
        assertSame(captured, bound);
    }

    @Test
    void eachCaptureCreatesDifferentVariables() {
        ResolvedType type = typeOfField("unbounded");
        ResolvedType captured = type.capture();
        assertEquals(captured, captured.capture());
        assertNotEquals(captured, type.capture());
    }

    @Test
    void aCapturedVariableIsNotReplacedByATypeArgumentOfTheTypeThatDeclaresItsParameter() {
        ResolvedType captured = capturedArgument("upper", 0);
        ResolvedTypeParameterDeclaration declaration = captured.asTypeParameter();
        assertEquals("capture of java.util.List.E", declaration.getContainerId());
        assertEquals("capture of java.util.List.E.? extends java.lang.Number", declaration.getQualifiedName());
        assertFalse(declaration.declaredOnType());
        ResolvedReferenceType listOfStrings = typeOfField("noWildcard").asReferenceType();
        ResolvedType listOfCaptured = typeOfField("upper").capture();
        assertSame(captured, listOfStrings.useThisTypeParametersOnTheGivenType(captured));
        assertSame(captured, listOfStrings.typeParametersMap().replaceAll(captured));
        assertEquals(listOfCaptured, listOfStrings.useThisTypeParametersOnTheGivenType(listOfCaptured));
        assertEquals(listOfCaptured, listOfStrings.typeParametersMap().replaceAll(listOfCaptured));
    }

    @Test
    void theVariablesOfOneCaptureHaveDifferentQualifiedNames() {
        assertNotEquals(
                capturedArgument("twoUnbounded", 0).asTypeParameter().getQualifiedName(),
                capturedArgument("twoUnbounded", 1).asTypeParameter().getQualifiedName());
    }

    @Test
    void aCapturedVariableIsASubtypeOfItsUpperBounds() {
        ResolvedType captured = capturedArgument("upper", 0);
        assertTrue(typeOfField("number").isAssignableBy(captured));
        assertTrue(typeOfField("object").isAssignableBy(captured));
        assertFalse(typeOfField("integer").isAssignableBy(captured));
    }

    @Test
    void onlyTheSubtypesOfTheLowerBoundCanBeAssignedToACapturedVariable() {
        ResolvedType upper = capturedArgument("upper", 0);
        assertTrue(upper.isAssignableBy(upper));
        assertFalse(upper.isAssignableBy(typeOfField("number")));
        ResolvedType lower = capturedArgument("lower", 0);
        assertTrue(lower.isAssignableBy(typeOfField("integer")));
        assertFalse(lower.isAssignableBy(typeOfField("number")));
    }

    @Test
    void theTypeOfAVariableIsCaptured() {
        // names (JLS §6.5.6), field accesses (JLS §15.11.1) and array accesses (JLS §15.10.3)
        String code = "import java.util.*; class A { List<? extends Number> f; List<? extends Number>[] array;"
                + " void m(A a) { %s; } }";
        for (String expression : new String[] {"f", "a.f", "this.f", "array[0]"}) {
            String call = String.format(code, expression + ".size()");
            ResolvedType type = parse(call)
                    .findFirst(MethodCallExpr.class)
                    .get()
                    .getScope()
                    .get()
                    .calculateResolvedType();
            assertEquals("java.util.List<? extends java.lang.Number>", type.describe());
            assertTrue(type.asReferenceType().typeParametersValues().get(0) instanceof ResolvedCapturedType);
        }
    }

    @Test
    void theTargetOfAnAssignmentIsNotCaptured() {
        AssignExpr assignment = parse("import java.util.*; class A { List<?> f; void m(List<String> p) { (f) = p; } }")
                .findFirst(AssignExpr.class)
                .get();
        ResolvedType target = assignment.getTarget().calculateResolvedType();
        assertTrue(target.asReferenceType().typeParametersValues().get(0).isWildcard());
        assertTrue(target.isAssignableBy(assignment.getValue().calculateResolvedType()));
        ResolvedType typeOfAssignment = assignment.calculateResolvedType();
        assertFalse(
                typeOfAssignment.asReferenceType().typeParametersValues().get(0).isWildcard());
    }

    @Test
    void theTypeOfAMemberOfAWildcardParameterizedReceiverIsTheCapturedVariable() {
        // javac: the type of p.v is the capture of ? extends T, not the T of the class around
        String code = "class Pair<T> { T v; void m(Pair<? extends T> p) { Object o = p.v; } }";
        ResolvedType type = parse(code).findFirst(FieldAccessExpr.class).get().calculateResolvedType();
        assertTrue(type instanceof ResolvedCapturedType);
        assertEquals("? extends T", type.describe());
    }

    @Test
    void aFieldOfTheUpperBoundOfACapturedVariableCanBeAccessed() {
        String code = "import java.util.*; class Pair { String v;"
                + " void m(List<? extends Pair> l) { Object o = l.get(0).v; } }";
        assertEquals(
                "java.lang.String",
                parse(code)
                        .findFirst(FieldAccessExpr.class)
                        .get()
                        .calculateResolvedType()
                        .describe());
    }

    @Test
    void capturedArgumentsAreAcceptedByAParameterOfTheLowerBound() {
        // R apply(T1 a) of F<? super T, ?> takes the capture of ? extends T
        String code = "import java.util.*; interface F<T1, R> { R apply(T1 a); }"
                + " class A<T> { void m(Iterator<? extends T> i, F<? super T, String> f) { f.apply(i.next()); } }";
        assertEquals(
                "java.lang.String",
                parse(code)
                        .findFirst(MethodCallExpr.class)
                        .get()
                        .calculateResolvedType()
                        .describe());
    }

    private void assertSameAfterCapture(String field) {
        ResolvedType type = typeOfField(field);
        assertSame(type, type.capture());
    }

    private ResolvedType capturedArgument(String field, int index) {
        ResolvedReferenceType captured = typeOfField(field).capture().asReferenceType();
        return captured.typeParametersValues().get(index);
    }

    private static String boundsOf(ResolvedType captured) {
        List<ResolvedTypeParameterDeclaration.Bound> bounds =
                captured.asTypeParameter().getBounds();
        return bounds.stream()
                .map(bound -> (bound.isExtends() ? "extends " : "super ")
                        + bound.getType().describe())
                .collect(Collectors.toList())
                .toString();
    }

    private final CompilationUnit fields = parse(FIELDS);

    private ResolvedType typeOfField(String name) {
        return fields.findFirst(
                        VariableDeclarator.class, v -> v.getNameAsString().equals(name))
                .get()
                .getType()
                .resolve();
    }

    private CompilationUnit parse(String code) {
        JavaParser parser = createParserWithResolver(new ReflectionTypeSolver());
        return parser.parse(code).getResult().get();
    }
}
