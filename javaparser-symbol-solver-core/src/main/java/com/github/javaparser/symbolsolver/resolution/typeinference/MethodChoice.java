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

import com.github.javaparser.ast.DataKey;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.expr.ConditionalExpr;
import com.github.javaparser.ast.expr.EnclosedExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.LambdaExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.stmt.ExplicitConstructorInvocationStmt;
import com.github.javaparser.ast.stmt.ReturnStmt;
import com.github.javaparser.ast.type.Type;
import com.github.javaparser.resolution.MethodAmbiguityException;
import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.declarations.ResolvedConstructorDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedMethodDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedMethodLikeDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedReferenceTypeDeclaration;
import com.github.javaparser.resolution.types.ResolvedReferenceType;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.symbolsolver.javaparsermodel.JavaParserFacade;
import com.github.javaparser.symbolsolver.javaparsermodel.TargetType;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Chooses the method that an invocation invokes among the member methods with its name (JLS §15.12.2.1 to
 * §15.12.2.5).
 *
 * <ul>
 * <li>The methods that are not potentially applicable are left out (§15.12.2.1).</li>
 * <li>The applicable methods are searched in three phases: by strict invocation, by loose invocation, and by
 * variable arity invocation (§15.12.2.2 to §15.12.2.4). A method is applicable when the type inference of
 * {@link TypeInference} finds no contradiction for it (§18.5.1).</li>
 * <li>Among the applicable methods of the first phase that has some, the most specific one is chosen
 * (§15.12.2.5).</li>
 * </ul>
 *
 * The arguments are the expressions of a method call, or the types of the parameters of the function type of a
 * method reference (§15.13.1).
 */
public class MethodChoice {

    /** Whether the method chosen for a call is invoked by variable arity invocation. */
    public static final DataKey<Boolean> BY_VARIABLE_ARITY = new DataKey<Boolean>() {};

    private enum Phase {
        STRICT,
        LOOSE,
        VARIABLE_ARITY
    }

    private final TypeSolver typeSolver;
    private final JavaParserFacade facade;

    public MethodChoice(TypeSolver typeSolver) {
        this.typeSolver = typeSolver;
        this.facade = JavaParserFacade.get(typeSolver);
    }

    /**
     * @param candidates the member methods with the name of the call, in the order of the search: the methods of a
     *     type come before those of its supertypes
     * @return the method that the call invokes, or empty when no candidate is applicable
     * @throws MethodAmbiguityException when several applicable methods are maximally specific and they do not have
     *     the same signature
     */
    public Optional<ResolvedMethodDeclaration> of(MethodCallExpr call, List<ResolvedMethodDeclaration> candidates) {
        Members members = new Members(() -> {
            ResolvedType receiver =
                    call.getScope().isPresent() ? facade.getType(call.getScope().get()) : facade.getTypeOfThisIn(call);
            return facade.findReceiverTypes(receiver);
        });
        Arguments arguments = new ArgumentExpressions(call, call.getArguments(), call.getTypeArguments());
        return methodAmong(maximallySpecific(candidates, arguments, members), members);
    }

    /**
     * The method that is invoked with arguments of the given types, as for a method reference.
     *
     * @param receiverTypes the types that the method is invoked on: their type arguments replace the type
     *     parameters of the types that declare the candidates
     * @see #of(MethodCallExpr, List)
     */
    public Optional<ResolvedMethodDeclaration> of(
            List<ResolvedType> argumentTypes,
            Collection<ResolvedReferenceType> receiverTypes,
            List<ResolvedMethodDeclaration> candidates) {
        Members members = new Members(() -> receiverTypes);
        return methodAmong(maximallySpecific(candidates, new ArgumentTypes(argumentTypes), members), members);
    }

    /**
     * The constructor that an instance creation invokes (§15.9.3).
     *
     * @param created the type of the object created: its type arguments replace the type parameters of the class.
     *     With the diamond they are inferred, together with those of the constructor.
     * @param candidates the accessible constructors of the class
     * @return empty when no constructor is applicable
     * @throws MethodAmbiguityException when several applicable constructors are maximally specific
     */
    public Optional<ResolvedConstructorDeclaration> ofConstructor(
            ObjectCreationExpr creation,
            ResolvedReferenceType created,
            List<ResolvedConstructorDeclaration> candidates) {
        Arguments arguments = new ArgumentExpressions(creation, creation.getArguments(), creation.getTypeArguments());
        boolean isDiamond = creation.getType().isUsingDiamondOperator();
        return constructorAmong(maximallySpecific(
                candidates, arguments, constructor -> constructorOf(created, constructor, isDiamond)));
    }

    /**
     * The constructor that {@code this(...)} or {@code super(...)} invokes (§8.8.7.1).
     *
     * @param created the superclass as the class extends it, for {@code super(...)}; empty for {@code this(...)}
     * @see #ofConstructor(ObjectCreationExpr, ResolvedReferenceType, List)
     */
    public Optional<ResolvedConstructorDeclaration> ofConstructor(
            ExplicitConstructorInvocationStmt invocation,
            Optional<ResolvedReferenceType> created,
            List<ResolvedConstructorDeclaration> candidates) {
        Arguments arguments =
                new ArgumentExpressions(invocation, invocation.getArguments(), invocation.getTypeArguments());
        return constructorAmong(
                maximallySpecific(candidates, arguments, constructor -> new Candidate(constructor, created)));
    }

    /**
     * The constructor that is invoked with arguments of the given types, as for a constructor reference
     * (§15.13.1).
     *
     * @param inferTypeArguments whether the type arguments of the class are inferred, because the reference gives
     *     none
     * @see #ofConstructor(ObjectCreationExpr, ResolvedReferenceType, List)
     */
    public Optional<ResolvedConstructorDeclaration> ofConstructor(
            List<ResolvedType> argumentTypes,
            ResolvedReferenceType created,
            boolean inferTypeArguments,
            List<ResolvedConstructorDeclaration> candidates) {
        return constructorAmong(maximallySpecific(
                candidates,
                new ArgumentTypes(argumentTypes),
                constructor -> constructorOf(created, constructor, inferTypeArguments)));
    }

    private static Candidate constructorOf(
            ResolvedReferenceType created, ResolvedConstructorDeclaration constructor, boolean inferTypeArguments) {
        return inferTypeArguments
                ? new Candidate(
                        constructor,
                        Optional.empty(),
                        constructor.declaringType().getTypeParameters())
                : new Candidate(constructor, Optional.of(created));
    }

    /**
     * The applicable methods of the first phase that has some, without those that another one is strictly more
     * specific than (§15.12.2.2 to §15.12.2.5).
     *
     * @param asMember each method as a member of the type it is invoked on
     */
    private <M extends ResolvedMethodLikeDeclaration> List<M> maximallySpecific(
            List<M> candidates, Arguments arguments, Function<M, Candidate> asMember) {
        for (Phase phase : Phase.values()) {
            boolean variableArity = phase == Phase.VARIABLE_ARITY;
            List<M> applicable = candidates.stream()
                    .filter(method -> isPotentiallyApplicable(asMember.apply(method), arguments, phase))
                    .filter(method -> arguments.isApplicable(asMember.apply(method), variableArity))
                    .collect(Collectors.toList());
            if (!applicable.isEmpty()) {
                arguments.chosenBy(variableArity);
                return applicable.stream()
                        .filter(method -> applicable.stream()
                                .noneMatch(other -> other != method
                                        && isStrictlyMoreSpecific(
                                                asMember.apply(other),
                                                asMember.apply(method),
                                                arguments.size(),
                                                variableArity)))
                        .collect(Collectors.toList());
            }
        }
        return Collections.emptyList();
    }

    private boolean isStrictlyMoreSpecific(Candidate m1, Candidate m2, int n, boolean variableArity) {
        return new TypeInference(typeSolver).isMoreSpecific(m1, m2, n, variableArity)
                && !new TypeInference(typeSolver).isMoreSpecific(m2, m1, n, variableArity);
    }

    private static Optional<ResolvedConstructorDeclaration> constructorAmong(
            List<ResolvedConstructorDeclaration> maximallySpecific) {
        if (maximallySpecific.size() > 1) {
            throw ambiguityBetween(maximallySpecific.get(0), maximallySpecific.get(1));
        }
        return maximallySpecific.stream().findFirst();
    }

    private static MethodAmbiguityException ambiguityBetween(
            ResolvedMethodLikeDeclaration first, ResolvedMethodLikeDeclaration second) {
        return new MethodAmbiguityException("Ambiguous method call: cannot find a most applicable method: "
                + first.getQualifiedSignature() + ", " + second.getQualifiedSignature());
    }

    /**
     * The methods as members of the types they are invoked on (§15.12.3). The types are captured once (§5.1.10):
     * the candidates are compared as members of the same types.
     */
    private static class Members implements Function<ResolvedMethodDeclaration, Candidate> {
        private final Supplier<Collection<ResolvedReferenceType>> receiverTypes;
        private List<ResolvedReferenceType> capturedReceiverTypes;

        Members(Supplier<Collection<ResolvedReferenceType>> receiverTypes) {
            this.receiverTypes = receiverTypes;
        }

        /**
         * The receiver is empty for a static method, for a method of a type that is not generic, and for a method
         * of an enclosing class.
         */
        @Override
        public Candidate apply(ResolvedMethodDeclaration method) {
            if (!TargetType.isMemberOfGenericType(method)) {
                return new Candidate(method, Optional.empty());
            }
            if (capturedReceiverTypes == null) {
                capturedReceiverTypes = receiverTypes.get().stream()
                        .map(type -> type.capture().asReferenceType())
                        .collect(Collectors.toList());
            }
            String declaringType = method.declaringType().getQualifiedName();
            return new Candidate(
                    method,
                    capturedReceiverTypes.stream()
                            .map(type -> TypeHelper.findSupertype(type, declaringType))
                            .filter(Optional::isPresent)
                            .map(Optional::get)
                            .filter(TargetType::givesTypeArguments)
                            .findFirst());
        }
    }

    /** The arguments of an invocation. */
    private abstract static class Arguments {
        abstract int size();

        /** Whether the invocation gives type arguments that the method cannot take (§15.12.2.1). */
        abstract boolean hasOtherTypeArgumentsThan(ResolvedMethodLikeDeclaration method);

        /** Whether the argument can be passed for a parameter of type F in the phase, before any inference. */
        abstract boolean isPotentiallyCompatible(int index, ResolvedType F, Phase phase);

        abstract boolean isApplicable(Candidate candidate, boolean variableArity);

        /** Called once with the phase of the methods among which the choice is made. */
        void chosenBy(boolean variableArity) {}
    }

    /** The argument expressions of a method call, of an instance creation or of {@code this(...)}. */
    private class ArgumentExpressions extends Arguments {
        private final Node invocation;
        private final List<Expression> arguments;
        private final Optional<NodeList<Type>> typeArguments;

        ArgumentExpressions(Node invocation, List<Expression> arguments, Optional<NodeList<Type>> typeArguments) {
            this.invocation = invocation;
            this.arguments = arguments;
            this.typeArguments = typeArguments;
        }

        @Override
        int size() {
            return arguments.size();
        }

        @Override
        boolean hasOtherTypeArgumentsThan(ResolvedMethodLikeDeclaration method) {
            return typeArguments
                    .filter(given -> !method.getTypeParameters().isEmpty()
                            && given.size() != method.getTypeParameters().size())
                    .isPresent();
        }

        @Override
        boolean isPotentiallyCompatible(int index, ResolvedType F, Phase phase) {
            return isPotentiallyCompatible(arguments.get(index), F, phase);
        }

        private boolean isPotentiallyCompatible(Expression expression, ResolvedType F, Phase phase) {
            Expression argument = withoutParentheses(expression);
            if (argument instanceof LambdaExpr || argument instanceof MethodReferenceExpr) {
                return isPotentiallyCompatibleWith(argument, F);
            }
            if (argument instanceof ConditionalExpr && hasFunctionalOperand((ConditionalExpr) argument)) {
                // such a conditional has no type of its own: its operands are looked at (§15.12.2.1)
                ConditionalExpr conditional = (ConditionalExpr) argument;
                return isPotentiallyCompatible(conditional.getThenExpr(), F, phase)
                        && isPotentiallyCompatible(conditional.getElseExpr(), F, phase);
            }
            // a strict invocation context allows no boxing and no unboxing conversion (§5.3)
            return phase != Phase.STRICT || !needsBoxingOrUnboxing(facade.getType(argument, false), F);
        }

        @Override
        boolean isApplicable(Candidate candidate, boolean variableArity) {
            return new TypeInference(typeSolver).isApplicable(arguments, typeArguments, candidate, variableArity);
        }

        @Override
        void chosenBy(boolean variableArity) {
            invocation.setData(BY_VARIABLE_ARITY, variableArity);
        }
    }

    /** The types of the arguments, as a method reference has them from its function type. */
    private class ArgumentTypes extends Arguments {
        private final List<ResolvedType> types;

        ArgumentTypes(List<ResolvedType> types) {
            this.types = types;
        }

        @Override
        int size() {
            return types.size();
        }

        @Override
        boolean hasOtherTypeArgumentsThan(ResolvedMethodLikeDeclaration method) {
            return false;
        }

        @Override
        boolean isPotentiallyCompatible(int index, ResolvedType F, Phase phase) {
            return phase != Phase.STRICT || !needsBoxingOrUnboxing(types.get(index), F);
        }

        @Override
        boolean isApplicable(Candidate candidate, boolean variableArity) {
            return new TypeInference(typeSolver).isApplicable(types, candidate, variableArity);
        }
    }

    /**
     * Whether the method can be applicable in the phase, before any inference: by the number of its parameters, by
     * the shape of the lambdas and, by strict invocation, without boxing or unboxing (§15.12.2.1, §15.12.2.2).
     */
    private static boolean isPotentiallyApplicable(Candidate candidate, Arguments arguments, Phase phase) {
        Optional<List<ResolvedType>> Fs =
                TypeInference.formalParameterTypes(candidate.method, arguments.size(), phase == Phase.VARIABLE_ARITY);
        if (!Fs.isPresent() || arguments.hasOtherTypeArgumentsThan(candidate.method)) {
            return false;
        }
        for (int i = 0; i < arguments.size(); i++) {
            ResolvedType F = Fs.get().get(i);
            // a type parameter that is inferred stays: a lambda can be passed for it (§15.12.2.1)
            if (!arguments.isPotentiallyCompatible(i, candidate.infers(F) ? F : candidate.asMember(F), phase)) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasFunctionalOperand(ConditionalExpr conditional) {
        return Stream.of(conditional.getThenExpr(), conditional.getElseExpr())
                .map(MethodChoice::withoutParentheses)
                .anyMatch(operand -> operand instanceof LambdaExpr
                        || operand instanceof MethodReferenceExpr
                        || (operand instanceof ConditionalExpr && hasFunctionalOperand((ConditionalExpr) operand)));
    }

    private static boolean needsBoxingOrUnboxing(ResolvedType type, ResolvedType F) {
        return !type.isNull() && type.isPrimitive() != F.isPrimitive();
    }

    /** A lambda or a method reference is potentially compatible with a functional interface type (§15.12.2.1). */
    private boolean isPotentiallyCompatibleWith(Expression argument, ResolvedType F) {
        if (F.isTypeVariable()) {
            return true;
        }
        Optional<FunctionType> function = FunctionType.of(F);
        if (!function.isPresent()) {
            return false;
        }
        int n = function.get().getParameterTypes().size();
        if (argument instanceof MethodReferenceExpr) {
            return hasMethodWithParameters((MethodReferenceExpr) argument, n);
        }
        LambdaExpr lambda = (LambdaExpr) argument;
        if (lambda.getParameters().size() != n) {
            return false;
        }
        return function.get().getReturnType().isVoid() ? isVoidCompatible(lambda) : isValueCompatible(lambda);
    }

    /**
     * Whether the reference has a method for a function type of n parameters (§15.12.2.1): after a type, a static
     * method that can take n arguments or an instance method that can take n - 1, invoked on the first one; after
     * an expression, an instance method that can take n arguments. For a constructor reference, a constructor that
     * can take n arguments, and an array creation takes its size.
     */
    private boolean hasMethodWithParameters(MethodReferenceExpr reference, int n) {
        if (!reference.isConstructorReference()) {
            boolean hasTypeBeforeColons = reference.getScope().isTypeExpr() && !reference.isScopePrimaryExpr();
            return facade.memberMethodsOf(reference).stream()
                    .anyMatch(method -> hasTypeBeforeColons
                            ? takes(method, method.isStatic() ? n : n - 1)
                            : !method.isStatic() && takes(method, n));
        }
        ResolvedType created = facade.getType(reference.getScope());
        if (created.isArray()) {
            return n == ARRAY_SIZE_ONLY;
        }
        List<ResolvedConstructorDeclaration> constructors = created.isReferenceType()
                ? created.asReferenceType()
                        .getTypeDeclaration()
                        .map(ResolvedReferenceTypeDeclaration::getConstructors)
                        .orElse(Collections.emptyList())
                : Collections.emptyList();
        return constructors.isEmpty() || constructors.stream().anyMatch(constructor -> takes(constructor, n));
    }

    /** The number of parameters of the function type of an array constructor reference. */
    private static final int ARRAY_SIZE_ONLY = 1;

    private static boolean takes(ResolvedMethodLikeDeclaration method, int n) {
        return method.getNumberOfParams() == n
                || (method.hasVariadicParameter() && n >= method.getNumberOfParams() - 1);
    }

    /** The body is a statement expression, or a block where no return statement has an expression (§15.27.2). */
    private static boolean isVoidCompatible(LambdaExpr lambda) {
        Optional<Expression> body = lambda.getExpressionBody();
        if (body.isPresent()) {
            Expression expression = withoutParentheses(body.get());
            return expression == body.get()
                    && (expression.isMethodCallExpr()
                            || expression.isAssignExpr()
                            || expression.isObjectCreationExpr()
                            || (expression.isUnaryExpr()
                                    && expression
                                            .asUnaryExpr()
                                            .getOperator()
                                            .name()
                                            .contains("CREMENT")));
        }
        return returnStatementsOf(lambda).stream()
                .noneMatch(statement -> statement.getExpression().isPresent());
    }

    /**
     * The body is an expression, or a block where every return statement has an expression. A block without return
     * statements is taken as one that cannot complete normally when it ends with a throw statement.
     */
    private static boolean isValueCompatible(LambdaExpr lambda) {
        if (lambda.getExpressionBody().isPresent()) {
            return true;
        }
        List<ReturnStmt> returnStatements = returnStatementsOf(lambda);
        if (returnStatements.isEmpty()) {
            return lambda.getBody()
                    .asBlockStmt()
                    .getStatements()
                    .getLast()
                    .filter(statement -> statement.isThrowStmt())
                    .isPresent();
        }
        return returnStatements.stream()
                .allMatch(statement -> statement.getExpression().isPresent());
    }

    /** The return statements of the body of the lambda, not those of the lambdas and classes inside it. */
    private static List<ReturnStmt> returnStatementsOf(LambdaExpr lambda) {
        return lambda.getBody().findAll(ReturnStmt.class).stream()
                .filter(statement -> statement
                        .findAncestor(
                                node -> node instanceof LambdaExpr
                                        || node instanceof com.github.javaparser.ast.body.BodyDeclaration,
                                com.github.javaparser.ast.Node.class)
                        .filter(lambda::equals)
                        .isPresent())
                .collect(Collectors.toList());
    }

    private static Expression withoutParentheses(Expression expression) {
        return expression instanceof EnclosedExpr
                ? withoutParentheses(((EnclosedExpr) expression).getInner())
                : expression;
    }

    /**
     * Several methods can be maximally specific when they have the same signature for this receiver: the one that
     * overrides the others, or that a class implements, is chosen as in {@link #isPreferredTo}.
     */
    private static Optional<ResolvedMethodDeclaration> methodAmong(
            List<ResolvedMethodDeclaration> maximallySpecific, Members members) {
        if (maximallySpecific.isEmpty()) {
            return Optional.empty();
        }
        ResolvedMethodDeclaration chosen = maximallySpecific.get(0);
        for (ResolvedMethodDeclaration other : maximallySpecific.subList(1, maximallySpecific.size())) {
            if (!haveSameSignature(members.apply(chosen), members.apply(other))) {
                throw ambiguityBetween(chosen, other);
            }
            if (isPreferredTo(other, chosen, maximallySpecific)) {
                chosen = other;
            }
        }
        return Optional.of(chosen);
    }

    /**
     * Whether the two methods have the same signature as members of the type they are invoked on: the erasures of
     * the types of their parameters are the same.
     */
    private static boolean haveSameSignature(Candidate m1, Candidate m2) {
        if (m1.method.getNumberOfParams() != m2.method.getNumberOfParams()) {
            return false;
        }
        for (int i = 0; i < m1.method.getNumberOfParams(); i++) {
            ResolvedType S = asMemberOf(m1.method.getParam(i).getType(), m1.receiver);
            ResolvedType T = asMemberOf(m2.method.getParam(i).getType(), m2.receiver);
            if (!S.erasure().describe().equals(T.erasure().describe())) {
                return false;
            }
        }
        return true;
    }

    private static ResolvedType asMemberOf(ResolvedType type, Optional<ResolvedReferenceType> receiver) {
        return receiver.map(parameterization -> TargetType.asMemberOf(type, parameterization))
                .orElse(type);
    }

    /**
     * Whether {@code other} is chosen instead of {@code current}, which comes before it in the hierarchy, when a
     * type inherits both with the same signature (JLS §8.4.8, §15.12.2.5):
     * <ul>
     *   <li>a method that overrides the other one is chosen;</li>
     *   <li>then a method of a class that is not abstract;</li>
     *   <li>then the method with the most specific return type;</li>
     *   <li>the JLS leaves the choice open between the methods that remain: as javac, take the last one, but not
     *   the method of an interface instead of an abstract method of a class when a superclass implements it.</li>
     * </ul>
     * The methods of {@code Object} are left to the order of the candidates, because an interface has them as
     * members without inheriting them (JLS §9.2).
     *
     * @param equivalentMethods all the candidates with the same signature
     */
    private static boolean isPreferredTo(
            ResolvedMethodDeclaration other,
            ResolvedMethodDeclaration current,
            List<ResolvedMethodDeclaration> equivalentMethods) {
        ResolvedReferenceTypeDeclaration typeOfOther = other.declaringType();
        ResolvedReferenceTypeDeclaration typeOfCurrent = current.declaringType();
        if (typeOfOther.isJavaLangObject() || typeOfCurrent.isJavaLangObject()) {
            return false;
        }
        if (hasAncestor(typeOfOther, typeOfCurrent.getId(), new LinkedHashSet<>())) {
            return true;
        }
        if (hasAncestor(typeOfCurrent, typeOfOther.getId(), new LinkedHashSet<>()) || isConcrete(current)) {
            return false;
        }
        if (isConcrete(other)) {
            return true;
        }
        boolean isImplementedByClass =
                !typeOfCurrent.isInterface() && equivalentMethods.stream().anyMatch(MethodChoice::isConcrete);
        if (typeOfOther.isInterface() && isImplementedByClass) {
            return false;
        }
        ResolvedType returnTypeOfOther = other.getReturnType().erasure();
        ResolvedType returnTypeOfCurrent = current.getReturnType().erasure();
        return returnTypeOfOther.equals(returnTypeOfCurrent) || returnTypeOfCurrent.isAssignableBy(returnTypeOfOther);
    }

    private static boolean isConcrete(ResolvedMethodDeclaration method) {
        return !method.isAbstract() && !method.isDefaultMethod();
    }

    /** The types already visited guard against a cyclic hierarchy, which invalid sources can declare. */
    private static boolean hasAncestor(
            ResolvedReferenceTypeDeclaration type, String idOfAncestor, Set<String> visitedTypeIds) {
        if (type.isJavaLangObject() || !visitedTypeIds.add(type.getId())) {
            return false;
        }
        return type.getAncestors(true).stream()
                .anyMatch(ancestor -> ancestor.getId().equals(idOfAncestor)
                        || ancestor.getTypeDeclaration()
                                .filter(declaration -> hasAncestor(declaration, idOfAncestor, visitedTypeIds))
                                .isPresent());
    }
}
