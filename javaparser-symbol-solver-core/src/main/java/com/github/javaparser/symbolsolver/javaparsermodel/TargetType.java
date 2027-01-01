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

package com.github.javaparser.symbolsolver.javaparsermodel;

import static com.github.javaparser.resolution.Navigator.demandParentNode;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AssignExpr;
import com.github.javaparser.ast.expr.ConditionalExpr;
import com.github.javaparser.ast.expr.EnclosedExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.LambdaExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.stmt.ReturnStmt;
import com.github.javaparser.resolution.MethodUsage;
import com.github.javaparser.resolution.declarations.ResolvedMethodDeclaration;
import com.github.javaparser.resolution.types.ResolvedReferenceType;
import com.github.javaparser.resolution.types.ResolvedType;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Finds the target type of an expression: the type that the context of the expression expects (JLS §5). The type
 * of a poly expression (JLS §15.2) depends on it.
 */
class TargetType {

    private final JavaParserFacade facade;

    TargetType(JavaParserFacade facade) {
        this.facade = facade;
    }

    /**
     * @return the target type of the expression, or empty when the expression is not in an assignment context or an
     *     invocation context (JLS §5.2, §5.3), or when its context is one of those not supported yet: the argument
     *     of a constructor, a variable arity argument, the body of a lambda and a variable declared with
     *     {@code var}
     */
    Optional<ResolvedType> of(Expression expression) {
        Node parent = demandParentNode(expression);
        if (parent instanceof EnclosedExpr) {
            return of((Expression) parent);
        }
        if (parent instanceof ConditionalExpr) {
            boolean isOperand = ((ConditionalExpr) parent).getCondition() != expression;
            return isOperand ? of((Expression) parent) : Optional.empty();
        }
        if (parent instanceof VariableDeclarator) {
            VariableDeclarator variable = (VariableDeclarator) parent;
            return variable.getType().isVarType()
                    ? Optional.empty()
                    : Optional.of(facade.convertToUsage(variable.getType()));
        }
        if (parent instanceof AssignExpr) {
            AssignExpr assignment = (AssignExpr) parent;
            boolean isAssignedValue =
                    assignment.getValue() == expression && assignment.getOperator() == AssignExpr.Operator.ASSIGN;
            return isAssignedValue ? Optional.of(facade.getType(assignment.getTarget())) : Optional.empty();
        }
        if (parent instanceof ReturnStmt) {
            return returnTypeOfEnclosingMethod((ReturnStmt) parent);
        }
        if (parent instanceof MethodCallExpr) {
            return typeOfParameter((MethodCallExpr) parent, expression);
        }
        return Optional.empty();
    }

    private Optional<ResolvedType> returnTypeOfEnclosingMethod(ReturnStmt returnStmt) {
        return returnStmt
                .findAncestor(node -> node instanceof MethodDeclaration || node instanceof LambdaExpr, Node.class)
                .filter(node -> node instanceof MethodDeclaration)
                .map(node -> facade.convertToUsage(((MethodDeclaration) node).getType()))
                // a value returned by a void method: the code is not valid, and there is no target type
                .filter(returnType -> !returnType.isVoid());
    }

    /** The type of the parameter that receives the argument, in the method that the call invokes. */
    private Optional<ResolvedType> typeOfParameter(MethodCallExpr call, Expression argument) {
        int index = indexOfArgument(call, argument);
        if (index < 0) {
            return Optional.empty();
        }
        MethodUsage method = facade.solveMethodAsUsage(call);
        ResolvedMethodDeclaration declaration = method.getDeclaration();
        if (declaration.hasVariadicParameter() && index >= declaration.getNumberOfParams() - 1) {
            return Optional.empty();
        }
        if (declaration.isGeneric()) {
            // the types of its parameters depend on the type arguments inferred for the invocation
            return Optional.of(method.getParamType(index));
        }
        ResolvedType declaredType = declaration.getParam(index).getType();
        return Optional.of(declaration.isStatic() ? declaredType : asMemberOfReceiver(declaredType, declaration, call));
    }

    /**
     * The type of a parameter of the method as a member of the type the method is invoked on: the type parameters
     * of the class or interface that declares the method are replaced by the type arguments of the receiver. A
     * wildcard stays as it is, because the solver has no capture conversion (JLS §5.1.10).
     */
    private ResolvedType asMemberOfReceiver(ResolvedType type, ResolvedMethodDeclaration method, MethodCallExpr call) {
        ResolvedType receiver =
                call.getScope().isPresent() ? facade.getType(call.getScope().get()) : facade.getTypeOfThisIn(call);
        String declaringType = method.declaringType().getQualifiedName();
        for (ResolvedReferenceType receiverType : facade.findReceiverTypes(receiver)) {
            Optional<ResolvedReferenceType> parameterization = Stream.concat(
                            Stream.of(receiverType), receiverType.getAllAncestors().stream())
                    .filter(supertype -> supertype.getQualifiedName().equals(declaringType))
                    .findFirst();
            if (parameterization.isPresent()) {
                return parameterization.get().isRawType()
                        ? type.erasure()
                        : parameterization.get().useThisTypeParametersOnTheGivenType(type);
            }
        }
        // a method of an enclosing class: its type parameters are in scope
        return type;
    }

    /** @return the position of the argument in the call, or -1 when the expression is the scope of the call */
    private static int indexOfArgument(MethodCallExpr call, Expression argument) {
        for (int i = 0; i < call.getArguments().size(); i++) {
            if (call.getArgument(i) == argument) {
                return i;
            }
        }
        return -1;
    }
}
