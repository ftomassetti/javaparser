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
import com.github.javaparser.symbolsolver.resolution.typeinference.FunctionType;
import com.github.javaparser.symbolsolver.resolution.typeinference.TypeHelper;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Finds the target type of an expression: the type that the context of the expression expects (JLS §5). The type
 * of a poly expression (JLS §15.2) depends on it.
 */
public class TargetType {

    private final JavaParserFacade facade;

    public TargetType(JavaParserFacade facade) {
        this.facade = facade;
    }

    /**
     * @return the target type of the expression, or empty when the expression is not in an assignment context or an
     *     invocation context (JLS §5.2, §5.3), or when its context is one of those not supported yet: an argument
     *     whose parameter depends on the inference made for the enclosing invocation, a variable arity argument
     *     and a variable declared with {@code var}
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
        if (!expression.getParentNode().isPresent()) {
            return Optional.empty();
        }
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
            return returnTypeOfEnclosingMethodOrLambda((ReturnStmt) parent);
        }
        boolean isBodyOfLambda = parent instanceof ExpressionStmt
                && parent.getParentNode().filter(LambdaExpr.class::isInstance).isPresent();
        return isBodyOfLambda ? returnTypeOf((LambdaExpr) demandParentNode(parent)) : Optional.empty();
    }

    /**
     * Whether the expression is an argument of a method or of a constructor, or what a lambda returns, directly or
     * as an operand of a conditional expression that is. Its target type then depends on the inference made for
     * the enclosing invocation.
     */
    boolean isArgumentOrResultOfLambda(Expression expression) {
        if (!expression.getParentNode().isPresent()) {
            return false;
        }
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

    /**
     * The invocation whose inference decides the type of this one: the one it is an argument of, or the one with
     * a lambda argument that returns it.
     */
    Optional<Expression> enclosingInvocation(Expression call) {
        Optional<Node> parent = parentOutsideParentheses(call);
        Optional<Node> argument = Optional.of(call);
        boolean isResultOfExpressionLambda = parent.filter(ExpressionStmt.class::isInstance)
                .flatMap(Node::getParentNode)
                .filter(LambdaExpr.class::isInstance)
                .isPresent();
        if (isResultOfExpressionLambda) {
            argument = parent.flatMap(Node::getParentNode);
        } else if (parent.filter(ReturnStmt.class::isInstance).isPresent()) {
            argument = parent.get()
                    .findAncestor(node -> node instanceof MethodDeclaration || node instanceof LambdaExpr, Node.class)
                    .filter(LambdaExpr.class::isInstance);
        } else {
            argument = argument.flatMap(TargetType::outermostParentheses);
        }
        Optional<Node> lambdaOrCall = argument.flatMap(TargetType::outermostParentheses);
        return lambdaOrCall
                .flatMap(Node::getParentNode)
                .filter(Expression.class::isInstance)
                .map(Expression.class::cast)
                .filter(TargetType::isInferredInvocation)
                .filter(enclosing ->
                        ((NodeWithArguments<?>) enclosing).getArguments().contains(lambdaOrCall.get()));
    }

    /**
     * Whether the types of the expression come from the inference of an invocation (JLS §18.5.2): a method call,
     * or an instance creation with the diamond.
     */
    public static boolean isInferredInvocation(Expression expression) {
        return expression instanceof MethodCallExpr
                || (expression instanceof ObjectCreationExpr
                        && ((ObjectCreationExpr) expression).getType().isUsingDiamondOperator());
    }

    /** The node, or the outermost parenthesized expression that only contains it. */
    private static Optional<Node> outermostParentheses(Node node) {
        Node outermost = node;
        while (outermost.getParentNode().filter(EnclosedExpr.class::isInstance).isPresent()) {
            outermost = outermost.getParentNode().get();
        }
        return Optional.of(outermost);
    }

    private static Optional<Node> parentOutsideParentheses(Node node) {
        return outermostParentheses(node).flatMap(Node::getParentNode);
    }

    private static boolean isParenthesesOrConditionalAround(Node parent, Expression expression) {
        return parent instanceof EnclosedExpr
                || (parent instanceof ConditionalExpr && ((ConditionalExpr) parent).getCondition() != expression);
    }

    private Optional<ResolvedType> returnTypeOfEnclosingMethodOrLambda(ReturnStmt returnStmt) {
        Node enclosing = returnStmt
                .findAncestor(node -> node instanceof MethodDeclaration || node instanceof LambdaExpr, Node.class)
                .orElseThrow(() -> new IllegalStateException("A return statement is in a method or in a lambda"));
        return enclosing instanceof LambdaExpr
                ? returnTypeOf((LambdaExpr) enclosing)
                : Optional.of(facade.convertToUsage(((MethodDeclaration) enclosing).getType()))
                        // a value returned by a void method: the code is not valid, and there is no target type
                        .filter(returnType -> !returnType.isVoid());
    }

    /** The return type of the function type of the lambda: what its body is assigned to (JLS §15.27.3). */
    private Optional<ResolvedType> returnTypeOf(LambdaExpr lambda) {
        return FunctionType.of(facade.getType(lambda))
                .map(FunctionType::getReturnType)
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
        return Optional.of(asMemberOf(declaredType, instantiatedType.asReferenceType()))
                .filter(type -> !TypeHelper.mentionsAny(type, declaration.getTypeParameters()));
    }

    private static boolean isVariableArityArgument(ResolvedMethodLikeDeclaration method, int index) {
        return method.hasVariadicParameter() && index >= method.getNumberOfParams() - 1;
    }

    /**
     * The type that a method call is invoked on, as a parameterization of the type that declares the method
     * (JLS §15.12.3): a supertype of the type of the scope, or of the enclosing class when there is no scope.
     *
     * @return empty for a method of an enclosing class
     */
    public Optional<ResolvedReferenceType> receiverOf(ResolvedMethodDeclaration method, MethodCallExpr call) {
        ResolvedType receiver =
                call.getScope().isPresent() ? facade.getType(call.getScope().get()) : facade.getTypeOfThisIn(call);
        String declaringType = method.declaringType().getQualifiedName();
        for (ResolvedReferenceType receiverType : facade.findReceiverTypes(receiver)) {
            Optional<ResolvedReferenceType> parameterization = Stream.concat(
                            Stream.of(receiverType), receiverType.getAllAncestors().stream())
                    .filter(supertype -> supertype.getQualifiedName().equals(declaringType))
                    .findFirst();
            if (parameterization.isPresent()) {
                return parameterization;
            }
        }
        return Optional.empty();
    }

    /**
     * A type that appears in the declaration of a member, as it is for a parameterization of the type that
     * declares the member: with the type arguments in place of the type parameters, or erased for a raw type.
     */
    public static ResolvedType asMemberOf(ResolvedType type, ResolvedReferenceType parameterization) {
        if (parameterization.isRawType()) {
            return type.erasure();
        }
        ResolvedType asMember =
                TypeHelper.replaceVariables(type, variable -> valueOfTypeParameter(variable, parameterization));
        // the type parameters of the class that an inner class is a member of
        return parameterization
                .getEnclosingType()
                .map(enclosing -> asMemberOf(asMember, enclosing))
                .orElse(asMember);
    }

    /**
     * Whether the types of the method can depend on the type it is invoked on: it is a member of a generic type,
     * or of an inner class of a generic class.
     */
    public static boolean isMemberOfGenericType(ResolvedMethodDeclaration method) {
        if (method.isStatic()) {
            return false;
        }
        Optional<ResolvedReferenceTypeDeclaration> type = Optional.of(method.declaringType());
        while (type.isPresent()) {
            if (!type.get().getTypeParameters().isEmpty()) {
                return true;
            }
            // only a class can be an inner class; an anonymous class is not a member of a type
            boolean canBeInnerClass = type.get().isClass() && !type.get().isAnonymousClass();
            type = canBeInnerClass ? type.get().containerType() : Optional.empty();
        }
        return false;
    }

    /**
     * Whether the types of the members of the type depend on it: it is a generic type, or an inner class of a
     * parameterization of a generic class.
     */
    public static boolean givesTypeArguments(ResolvedReferenceType type) {
        boolean isGeneric = type.getTypeDeclaration()
                .filter(declaration -> !declaration.getTypeParameters().isEmpty())
                .isPresent();
        return isGeneric || type.getEnclosingType().isPresent();
    }

    /** A type that appears in the declaration of a method, as it is for the type the method is invoked on. */
    public ResolvedType asMemberOfReceiver(ResolvedType type, ResolvedMethodDeclaration method, MethodCallExpr call) {
        // a method of an enclosing class has no receiver here: its type parameters are in scope
        return receiverOf(method, call)
                .map(receiver -> asMemberOf(type, receiver))
                .orElse(type);
    }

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
