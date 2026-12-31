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

package com.github.javaparser.symbolsolver.javaparsermodel.contexts;

import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.declarations.ResolvedConstructorDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedMethodDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedReferenceTypeDeclaration;
import com.github.javaparser.resolution.logic.ConstructorResolutionLogic;
import com.github.javaparser.resolution.logic.MethodResolutionLogic;
import com.github.javaparser.resolution.model.SymbolReference;
import com.github.javaparser.resolution.types.ResolvedReferenceType;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.symbolsolver.javaparsermodel.AccessControl;
import com.github.javaparser.symbolsolver.javaparsermodel.JavaParserFacade;
import com.github.javaparser.symbolsolver.javaparsermodel.declarations.ArrayCloneMethodDeclaration;
import com.github.javaparser.symbolsolver.resolution.typeinference.FunctionType;
import java.util.*;

public class MethodReferenceExprContext extends ExpressionContext<MethodReferenceExpr> {

    /** In a list of parameter types whose first one is the receiver, the index of the first argument. */
    private static final int RECEIVER_AND_FIRST_ARGUMENT = 1;

    ///
    /// Constructors
    ///

    public MethodReferenceExprContext(MethodReferenceExpr wrappedNode, TypeSolver typeSolver) {
        super(wrappedNode, typeSolver);
    }

    ///
    /// Public methods
    ///

    @Override
    public SymbolReference<ResolvedMethodDeclaration> solveMethod(
            String name, List<ResolvedType> argumentsTypes, boolean staticOnly) {
        // A constructor reference does not denote a method; it is resolved by solveConstructor().
        if (MethodReferenceExpr.CONSTRUCTOR_REFERENCE_IDENTIFIER.equals(name)) {
            return SymbolReference.unsolved();
        }

        argumentsTypes.addAll(inferArgumentTypes());

        Collection<ResolvedReferenceType> receiverTypes = findReceiverTypes(Optional.of(wrappedNode.getScope()));
        Collection<ResolvedReferenceTypeDeclaration> rrtds = toTypeDeclarations(receiverTypes);

        for (ResolvedReferenceTypeDeclaration rrtd : rrtds) {
            SymbolReference<ResolvedMethodDeclaration> firstResAttempt =
                    MethodResolutionLogic.solveMethodInType(rrtd, name, argumentsTypes, false);
            // The declarations of an interface look up the methods of Object too, the protected ones included
            if (firstResAttempt.isSolved()
                    && JavaParserFacade.isMemberOfReceivers(
                            firstResAttempt.getCorrespondingDeclaration(), receiverTypes)) {
                return toMemberOfScope(firstResAttempt);
            }
            // With a type before ::, the first parameter of the function type may be the receiver
            List<ResolvedType> withoutReceiver = argumentsTypes.isEmpty()
                    ? Collections.emptyList()
                    : argumentsTypes.subList(RECEIVER_AND_FIRST_ARGUMENT, argumentsTypes.size());
            SymbolReference<ResolvedMethodDeclaration> secondResAttempt =
                    MethodResolutionLogic.solveMethodInType(rrtd, name, withoutReceiver, false);
            if (secondResAttempt.isSolved()
                    && JavaParserFacade.isMemberOfReceivers(
                            secondResAttempt.getCorrespondingDeclaration(), receiverTypes)) {
                return toMemberOfScope(secondResAttempt);
            }
        }

        return SymbolReference.unsolved();
    }

    /**
     * On an array, {@code Object.clone()} stands for the clone() method of the array type (JLS 10.7).
     */
    private SymbolReference<ResolvedMethodDeclaration> toMemberOfScope(
            SymbolReference<ResolvedMethodDeclaration> solved) {
        return SymbolReference.solved(ArrayCloneMethodDeclaration.forReceiver(
                solved.getCorrespondingDeclaration(),
                () -> JavaParserFacade.get(typeSolver).getType(wrappedNode.getScope())));
    }

    /**
     * Given a constructor reference (e.g. {@code Foo::new}) find out to which constructor declaration it
     * corresponds. The candidate constructors are those of the scope type, and they are matched against the
     * parameter types of the functional interface method the reference is assigned to, so that
     * {@code Supplier<Foo>} selects {@code Foo()} while {@code Function<String, Foo>} selects
     * {@code Foo(String)}.
     *
     * @param argumentsTypes an empty, mutable list which is populated with the inferred argument types.
     * @return the referenced constructor, or an unsolved reference when this is not a constructor reference,
     *         when it is an array constructor reference, or when no constructor is applicable.
     */
    public SymbolReference<ResolvedConstructorDeclaration> solveConstructor(List<ResolvedType> argumentsTypes) {
        if (!wrappedNode.isConstructorReference()) {
            return SymbolReference.unsolved();
        }
        // JLS 15.13.1: an array constructor reference such as String[]::new denotes array creation, for
        // which no constructor declaration exists. It has to be rejected here because
        // findTypeDeclarations() maps an array scope to java.lang.Object, which would otherwise make
        // String[]::new resolve to a constructor of Object.
        if (isArrayConstructorReference()) {
            return SymbolReference.unsolved();
        }

        argumentsTypes.addAll(inferArgumentTypes());

        for (ResolvedReferenceTypeDeclaration rrtd : findTypeDeclarations(Optional.of(wrappedNode.getScope()))) {
            SymbolReference<ResolvedConstructorDeclaration> resAttempt = ConstructorResolutionLogic.findMostApplicable(
                    AccessControl.accessibleConstructors(rrtd.getConstructors(), wrappedNode),
                    argumentsTypes,
                    typeSolver);
            if (resAttempt.isSolved()) {
                return resAttempt;
            }
        }

        return SymbolReference.unsolved();
    }

    ///
    /// Private methods
    ///

    private boolean isArrayConstructorReference() {
        Expression scope = wrappedNode.getScope();
        return scope.isTypeExpr() && scope.asTypeExpr().getType().isArrayType();
    }

    /** The types of the parameters of the function type of the reference (JLS §15.13.1). */
    private List<ResolvedType> inferArgumentTypes() {
        ResolvedType typeOfReference = JavaParserFacade.get(typeSolver).getType(wrappedNode);
        return FunctionType.of(typeOfReference)
                .map(FunctionType::getParameterTypes)
                .orElseThrow(() -> new UnsupportedOperationException(
                        typeOfReference.describe() + " is not a functional interface"));
    }
}
