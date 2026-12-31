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
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithArguments;
import com.github.javaparser.ast.stmt.ExplicitConstructorInvocationStmt;
import com.github.javaparser.ast.stmt.ExpressionStmt;
import com.github.javaparser.ast.stmt.ReturnStmt;
import com.github.javaparser.resolution.declarations.ResolvedConstructorDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedMethodDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedMethodLikeDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedReferenceTypeDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedTypeParameterDeclaration;
import com.github.javaparser.resolution.model.SymbolReference;
import com.github.javaparser.resolution.types.ResolvedReferenceType;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.symbolsolver.resolution.typeinference.TypeHelper;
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
     *     invocation context (JLS §5.2, §5.3), or when its context is one of those not supported yet: an argument
     *     whose parameter depends on the inference made for the enclosing invocation, a variable arity argument,
     *     the body of a lambda and a variable declared with {@code var}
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
        if (parent instanceof MethodCallExpr) {
            return typeOfParameter((MethodCallExpr) parent, expression);
        }
        if (parent instanceof ObjectCreationExpr) {
            return typeOfParameter((ObjectCreationExpr) parent, expression);
        }
        if (parent instanceof ExplicitConstructorInvocationStmt) {
            return typeOfParameter((ExplicitConstructorInvocationStmt) parent, expression);
        }
        return inAssignmentContext(expression);
    }

    /**
     * @return the target type of the expression, when it is in an assignment context (JLS §5.2), directly or as an
     *     operand of a conditional expression that is
     */
    Optional<ResolvedType> inAssignmentContext(Expression expression) {
        Node parent = demandParentNode(expression);
        if (isParenthesesOrConditionalAround(parent, expression)) {
            return inAssignmentContext((Expression) parent);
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
        return Optional.empty();
    }

    /**
     * Whether the expression is an argument of a method or of a constructor, or what a lambda returns, directly or
     * as an operand of a conditional expression that is. Its target type then depends on the inference made for
     * the enclosing invocation.
     */
    boolean isArgumentOrResultOfLambda(Expression expression) {
        Node parent = demandParentNode(expression);
        if (isParenthesesOrConditionalAround(parent, expression)) {
            return isArgumentOrResultOfLambda((Expression) parent);
        }
        if (parent instanceof ReturnStmt) {
            return parent.findAncestor(
                            node -> node instanceof MethodDeclaration || node instanceof LambdaExpr, Node.class)
                    .filter(node -> node instanceof LambdaExpr)
                    .isPresent();
        }
        if (parent instanceof ExpressionStmt) {
            return parent.getParentNode()
                    .filter(node -> node instanceof LambdaExpr)
                    .isPresent();
        }
        return parent instanceof NodeWithArguments
                && ((NodeWithArguments<?>) parent).getArguments().contains(expression);
    }

    private static boolean isParenthesesOrConditionalAround(Node parent, Expression expression) {
        return parent instanceof EnclosedExpr
                || (parent instanceof ConditionalExpr && ((ConditionalExpr) parent).getCondition() != expression);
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
        SymbolReference<ResolvedMethodDeclaration> method = facade.solve(call, false);
        if (!method.isSolved() || isVariableArityArgument(method.getCorrespondingDeclaration(), index)) {
            return Optional.empty();
        }
        ResolvedMethodDeclaration declaration = method.getCorrespondingDeclaration();
        if (declaration.isGeneric()) {
            // the types of its parameters depend on the type arguments inferred for the invocation
            return Optional.of(facade.solveMethodAsUsage(call).getParamType(index))
                    .filter(type -> !TypeHelper.mentionsAny(type, declaration.getTypeParameters()));
        }
        ResolvedType declaredType = declaration.getParam(index).getType();
        return Optional.of(declaration.isStatic() ? declaredType : asMemberOfReceiver(declaredType, declaration, call));
    }

    /** The type of the parameter that receives the argument, in the constructor that the expression invokes. */
    private Optional<ResolvedType> typeOfParameter(ObjectCreationExpr creation, Expression argument) {
        if (creation.getType().isUsingDiamondOperator()) {
            // depends on the type arguments inferred for the enclosing expression
            return Optional.empty();
        }
        return typeOfParameter(
                facade.solve(creation), facade.convertToUsage(creation.getType()), indexOfArgument(creation, argument));
    }

    /** The type of the parameter that receives the argument, in the constructor of the class or of its superclass. */
    private Optional<ResolvedType> typeOfParameter(ExplicitConstructorInvocationStmt invocation, Expression argument) {
        ResolvedType instantiatedType = facade.getTypeOfThisIn(invocation);
        if (!invocation.isThis()) {
            Optional<ResolvedReferenceType> superclass = instantiatedType
                    .asReferenceType()
                    .getTypeDeclaration()
                    .filter(ResolvedReferenceTypeDeclaration::isClass)
                    .flatMap(declaration -> declaration.asClass().getSuperClass());
            if (!superclass.isPresent()) {
                return Optional.empty();
            }
            instantiatedType = superclass.get();
        }
        return typeOfParameter(facade.solve(invocation), instantiatedType, indexOfArgument(invocation, argument));
    }

    private static Optional<ResolvedType> typeOfParameter(
            SymbolReference<ResolvedConstructorDeclaration> constructor, ResolvedType instantiatedType, int index) {
        if (index < 0 || !constructor.isSolved()) {
            return Optional.empty();
        }
        ResolvedConstructorDeclaration declaration = constructor.getCorrespondingDeclaration();
        if (isVariableArityArgument(declaration, index)) {
            return Optional.empty();
        }
        ResolvedType declaredType = declaration.getParam(index).getType();
        return Optional.of(asMemberOf(instantiatedType.asReferenceType(), declaredType))
                .filter(type -> !TypeHelper.mentionsAny(type, declaration.getTypeParameters()));
    }

    private static boolean isVariableArityArgument(ResolvedMethodLikeDeclaration method, int index) {
        return method.hasVariadicParameter() && index >= method.getNumberOfParams() - 1;
    }

    /**
     * The type of a parameter of the method as a member of the type the method is invoked on: the type parameters
     * of the class or interface that declares the method are replaced by the type arguments of the receiver. A
     * wildcard stays as it is, because the solver has no capture conversion (JLS §5.1.10).
     */
    ResolvedType asMemberOfReceiver(ResolvedType type, ResolvedMethodDeclaration method, MethodCallExpr call) {
        ResolvedType receiver =
                call.getScope().isPresent() ? facade.getType(call.getScope().get()) : facade.getTypeOfThisIn(call);
        String declaringType = method.declaringType().getQualifiedName();
        for (ResolvedReferenceType receiverType : facade.findReceiverTypes(receiver)) {
            Optional<ResolvedReferenceType> parameterization = Stream.concat(
                            Stream.of(receiverType), receiverType.getAllAncestors().stream())
                    .filter(supertype -> supertype.getQualifiedName().equals(declaringType))
                    .findFirst();
            if (parameterization.isPresent()) {
                return asMemberOf(parameterization.get(), type);
            }
        }
        // a method of an enclosing class: its type parameters are in scope
        return type;
    }

    /** The type used in the declaration of the class or interface, as a member of a parameterization of it. */
    private static ResolvedType asMemberOf(ResolvedReferenceType parameterized, ResolvedType type) {
        return parameterized.isRawType()
                ? type.erasure()
                : TypeHelper.replaceVariables(type, variable -> valueOfTypeParameter(variable, parameterized));
    }

    /**
     * @return the type argument that the parameterized type gives to the type variable, when the variable is a
     *     type parameter of its class or interface, and the variable itself otherwise
     */
    private static ResolvedType valueOfTypeParameter(ResolvedType variable, ResolvedReferenceType parameterized) {
        if (!variable.isTypeVariable()) {
            return variable;
        }
        ResolvedTypeParameterDeclaration typeParameter = variable.asTypeParameter();
        boolean isOfTheClass = typeParameter.declaredOnType()
                && typeParameter.getContainerQualifiedName().equals(parameterized.getQualifiedName());
        return isOfTheClass
                ? parameterized
                        .getGenericParameterByName(typeParameter.getName())
                        .orElse(variable)
                : variable;
    }

    /** @return the position of the argument in the call, or -1 when the expression is the scope of the call */
    private static int indexOfArgument(NodeWithArguments<?> call, Expression argument) {
        for (int i = 0; i < call.getArguments().size(); i++) {
            if (call.getArgument(i) == argument) {
                return i;
            }
        }
        return -1;
    }
}
