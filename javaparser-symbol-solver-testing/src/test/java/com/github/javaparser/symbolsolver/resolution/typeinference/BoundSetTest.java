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

package com.github.javaparser.symbolsolver.resolution.typeinference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.declarations.ResolvedTypeParameterDeclaration;
import com.github.javaparser.resolution.model.typesystem.ReferenceTypeImpl;
import com.github.javaparser.resolution.types.ResolvedArrayType;
import com.github.javaparser.resolution.types.ResolvedPrimitiveType;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.resolution.types.ResolvedTypeVariable;
import com.github.javaparser.resolution.types.ResolvedWildcard;
import com.github.javaparser.symbolsolver.resolution.typeinference.bounds.SameAsBound;
import com.github.javaparser.symbolsolver.resolution.typeinference.bounds.SubtypeOfBound;
import com.github.javaparser.symbolsolver.resolution.typeinference.bounds.ThrowsBound;
import com.github.javaparser.symbolsolver.resolution.typeinference.constraintformulas.TypeCompatibleWithType;
import com.github.javaparser.symbolsolver.resolution.typeinference.constraintformulas.TypeSubtypeOfType;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Reduction (JLS 18.2), incorporation (JLS 18.3) and resolution (JLS 18.4), on types written by hand.
 */
class BoundSetTest {

    private final TypeSolver typeSolver = new ReflectionTypeSolver();
    private final ResolvedType object = type(Object.class);
    private final ResolvedType string = type(String.class);
    private final ResolvedType integer = type(Integer.class);
    private final ResolvedType number = type(Number.class);
    private final InferenceVariable alpha = inferenceVariable("α");
    private final InferenceVariable beta = inferenceVariable("β");

    private ResolvedType type(Class<?> clazz, ResolvedType... typeArguments) {
        return new ReferenceTypeImpl(typeSolver.solveType(clazz.getCanonicalName()), Arrays.asList(typeArguments));
    }

    private static InferenceVariable inferenceVariable(String name) {
        return new InferenceVariable(name, mock(ResolvedTypeParameterDeclaration.class));
    }

    private BoundSet reduce(ConstraintFormula... formulas) {
        ConstraintFormulaSet set = ConstraintFormulaSet.empty();
        for (ConstraintFormula formula : formulas) {
            set = set.withConstraint(formula);
        }
        return set.reduce(typeSolver);
    }

    private BoundSet incorporate(Bound... bounds) {
        BoundSet set = BoundSet.empty();
        for (Bound bound : bounds) {
            set = set.withBound(bound);
        }
        return BoundSet.empty().incorporate(set, typeSolver);
    }

    private ConstraintFormula subtype(ResolvedType s, ResolvedType t) {
        return new TypeSubtypeOfType(typeSolver, s, t);
    }

    private Optional<InstantiationSet> resolve(BoundSet bounds, InferenceVariable... variables) {
        return bounds.performResolution(Arrays.asList(variables), typeSolver);
    }

    private static InstantiationSet instantiations(InferenceVariable variable, ResolvedType type) {
        return InstantiationSet.empty().withInstantiation(new Instantiation(variable, type));
    }

    // Reduction

    @Test
    void aSubtypeConstraintOnProperTypesReducesToTrueOrFalse() {
        assertTrue(reduce(subtype(integer, number)).isTrue());
        assertTrue(reduce(subtype(number, integer)).containsFalse());
    }

    @Test
    void theTypeArgumentsOfTheCorrespondingSupertypeAreConstrained() {
        // ‹ArrayList<α> <: Collection<String>› reduces to ‹α <= String› and then to α = String
        assertEquals(
                BoundSet.empty().withBound(new SameAsBound(alpha, string)),
                reduce(subtype(type(ArrayList.class, alpha), type(Collection.class, string))));
        assertTrue(reduce(subtype(type(ArrayList.class, alpha), type(Map.class, string, string)))
                .containsFalse());
    }

    @Test
    void aTypeArgumentContainedByAWildcardIsBoundedByTheBoundOfTheWildcard() {
        assertEquals(
                BoundSet.empty().withBound(new SubtypeOfBound(alpha, number)),
                reduce(subtype(type(List.class, alpha), type(List.class, ResolvedWildcard.extendsBound(number)))));
        assertEquals(
                BoundSet.empty().withBound(new SubtypeOfBound(number, alpha)),
                reduce(subtype(type(List.class, alpha), type(List.class, ResolvedWildcard.superBound(number)))));
        assertEquals(
                BoundSet.empty().withBound(new SubtypeOfBound(number, alpha)),
                reduce(subtype(
                        type(List.class, ResolvedWildcard.extendsBound(number)),
                        type(List.class, ResolvedWildcard.extendsBound(alpha)))));
        assertTrue(reduce(subtype(type(List.class, alpha), type(List.class, ResolvedWildcard.UNBOUNDED)))
                .isTrue());
        assertTrue(reduce(subtype(type(List.class, ResolvedWildcard.UNBOUNDED), type(List.class, alpha)))
                .containsFalse());
    }

    @Test
    void arraysAreConstrainedThroughTheirComponentTypes() {
        assertEquals(
                BoundSet.empty().withBound(new SubtypeOfBound(string, alpha)),
                reduce(subtype(new ResolvedArrayType(string), new ResolvedArrayType(alpha))));
        assertTrue(reduce(subtype(string, new ResolvedArrayType(alpha))).containsFalse());
    }

    @Test
    void aRawSubtypeIsCompatibleByAnUncheckedConversion() {
        assertTrue(reduce(new TypeCompatibleWithType(typeSolver, type(ArrayList.class), type(List.class, alpha)))
                .isTrue());
    }

    @Test
    void aPrimitiveTypeIsBoxedToBeCompatibleWithAnInferenceVariable() {
        // JLS 18.1.2: ‹int → α› becomes ‹Integer <: α›
        assertEquals(
                BoundSet.empty().withBound(new SubtypeOfBound(integer, alpha)),
                reduce(new TypeCompatibleWithType(typeSolver, ResolvedPrimitiveType.INT, alpha)));
        assertEquals(
                BoundSet.empty().withBound(new SameAsBound(alpha, integer)),
                reduce(new TypeCompatibleWithType(typeSolver, alpha, ResolvedPrimitiveType.INT)));
    }

    // Incorporation

    @Test
    void twoTypesThatAreTheSameAsAVariableAreTheSame() {
        assertTrue(incorporate(new SameAsBound(alpha, string), new SameAsBound(alpha, string))
                .getBounds()
                .contains(new SameAsBound(alpha, string)));
        assertTrue(incorporate(new SameAsBound(alpha, string), new SameAsBound(integer, alpha))
                .containsFalse());
    }

    @Test
    void aLowerBoundIsASubtypeOfAnUpperBound() {
        assertFalse(incorporate(new SubtypeOfBound(integer, alpha), new SubtypeOfBound(alpha, number))
                .containsFalse());
        assertTrue(incorporate(new SubtypeOfBound(string, alpha), new SubtypeOfBound(alpha, number))
                .containsFalse());
    }

    @Test
    void anInstantiationIsCheckedAgainstTheOtherBoundsOfTheVariable() {
        assertTrue(incorporate(new SameAsBound(alpha, string), new SubtypeOfBound(alpha, number))
                .containsFalse());
        assertTrue(incorporate(new SameAsBound(alpha, number), new SubtypeOfBound(integer, alpha))
                .getBounds()
                .contains(new SameAsBound(alpha, number)));
    }

    @Test
    void anInstantiationReplacesTheVariableInTheOtherBounds() {
        // α = String and β = List<α> imply β = List<String>
        BoundSet bounds = incorporate(new SameAsBound(alpha, string), new SameAsBound(beta, type(List.class, alpha)));
        assertTrue(bounds.getBounds().contains(new SameAsBound(beta, type(List.class, string))));
        // α = String and List<α> <: β imply List<String> <: β
        bounds = incorporate(new SameAsBound(alpha, string), new SubtypeOfBound(type(List.class, alpha), beta));
        assertTrue(bounds.getBounds().contains(new SubtypeOfBound(type(List.class, string), beta)));
    }

    @Test
    void twoUpperBoundsThatParameterizeTheSameTypeHaveTheSameTypeArguments() {
        // α <: List<β> and α <: ArrayList<String> imply β = String
        BoundSet bounds = incorporate(
                new SubtypeOfBound(alpha, type(List.class, beta)),
                new SubtypeOfBound(alpha, type(ArrayList.class, string)));
        assertTrue(bounds.getBounds().contains(new SameAsBound(beta, string)));
    }

    // Resolution

    @Test
    void aVariableWithOneLowerBoundIsInstantiatedToIt() {
        BoundSet bounds = incorporate(new SubtypeOfBound(string, alpha), new SubtypeOfBound(alpha, object));
        assertEquals(Optional.of(instantiations(alpha, string)), resolve(bounds, alpha));
    }

    @Test
    void aVariableWithSeveralLowerBoundsIsInstantiatedToTheirLeastUpperBound() {
        BoundSet bounds = incorporate(
                new SubtypeOfBound(type(StringBuilder.class), alpha),
                new SubtypeOfBound(type(StringBuffer.class), alpha));
        // with Comparable<...> too since Java 11
        String lub = resolve(bounds, alpha).get().apply(alpha).describe();
        assertTrue(lub.startsWith("java.lang.AbstractStringBuilder & java.io.Serializable"), lub);
    }

    @Test
    void aVariableWithoutLowerBoundsIsInstantiatedToTheGreatestLowerBoundOfItsUpperBounds() {
        BoundSet bounds = incorporate(new SubtypeOfBound(alpha, object), new SubtypeOfBound(alpha, number));
        assertEquals(Optional.of(instantiations(alpha, number)), resolve(bounds, alpha));
    }

    @Test
    void aThrownVariableWithoutOtherBoundsIsInstantiatedToRuntimeException() {
        BoundSet bounds = incorporate(new ThrowsBound(alpha), new SubtypeOfBound(alpha, type(Exception.class)));
        assertEquals(Optional.of(instantiations(alpha, type(RuntimeException.class))), resolve(bounds, alpha));
    }

    @Test
    void theVariablesAVariableDependsOnAreResolvedFirst() {
        // α <: List<β> and String <: β: β = String, then α = List<String>
        BoundSet bounds =
                incorporate(new SubtypeOfBound(alpha, type(List.class, beta)), new SubtypeOfBound(string, beta));
        assertEquals(Optional.of(instantiations(alpha, type(List.class, string))), resolve(bounds, alpha));
        assertEquals(
                Optional.of(instantiations(alpha, type(List.class, string))
                        .withInstantiation(new Instantiation(beta, string))),
                resolve(bounds, alpha, beta));
    }

    @Test
    void boundsThatCannotBeSatisfiedHaveNoResolution() {
        BoundSet bounds = incorporate(new SubtypeOfBound(string, alpha), new SubtypeOfBound(alpha, number));
        assertEquals(Optional.empty(), resolve(bounds, alpha));
    }

    @Test
    void aVariableWithoutProperBoundsHasNoResolution() {
        assertEquals(Optional.empty(), resolve(BoundSet.empty(), alpha));
    }

    // Types that mention variables

    @Test
    void aTypeVariableIsAProperType() {
        ResolvedType typeVariable = new ResolvedTypeVariable(type(List.class)
                .asReferenceType()
                .getTypeDeclaration()
                .get()
                .getTypeParameters()
                .get(0));
        assertTrue(TypeHelper.isProperType(type(List.class, typeVariable)));
        assertFalse(TypeHelper.isProperType(type(List.class, ResolvedWildcard.extendsBound(alpha))));
        assertFalse(TypeHelper.isProperType(new ResolvedArrayType(alpha)));
    }

    @Test
    void anInstantiationSetReplacesTheInferenceVariablesOfAType() {
        ResolvedType mapOfVariables = type(Map.class, alpha, type(List.class, ResolvedWildcard.superBound(beta)));
        assertEquals(
                type(Map.class, string, type(List.class, ResolvedWildcard.superBound(beta))),
                instantiations(alpha, string).apply(mapOfVariables));
        assertEquals(
                new LinkedHashSet<>(Arrays.asList(alpha, beta)), TypeHelper.usedInferenceVariables(mapOfVariables));
    }

    @Test
    void theGreatestLowerBoundLeavesOutTheSupertypesOfTheOtherTypes() {
        assertEquals(integer, TypeHelper.glb(new LinkedHashSet<>(Arrays.asList(object, number, integer))));
        assertEquals(
                "java.lang.Number & java.lang.Comparable<java.lang.String>",
                TypeHelper.glb(new LinkedHashSet<>(Arrays.asList(number, type(Comparable.class, string))))
                        .describe());
        assertEquals(object, TypeHelper.glb(Collections.singleton(object)));
    }
}
