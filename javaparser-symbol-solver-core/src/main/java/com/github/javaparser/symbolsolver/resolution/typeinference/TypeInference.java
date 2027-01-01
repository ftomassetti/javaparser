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
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.expr.*;
import com.github.javaparser.ast.stmt.ReturnStmt;
import com.github.javaparser.ast.type.Type;
import com.github.javaparser.resolution.MethodUsage;
import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.UnsolvedSymbolException;
import com.github.javaparser.resolution.declarations.ResolvedConstructorDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedInterfaceDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedMethodDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedMethodLikeDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedReferenceTypeDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedTypeParameterDeclaration;
import com.github.javaparser.resolution.model.SymbolReference;
import com.github.javaparser.resolution.model.typesystem.ReferenceTypeImpl;
import com.github.javaparser.resolution.types.ResolvedCapturedType;
import com.github.javaparser.resolution.types.ResolvedReferenceType;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.resolution.types.ResolvedTypeVariable;
import com.github.javaparser.symbolsolver.javaparsermodel.JavaParserFacade;
import com.github.javaparser.symbolsolver.javaparsermodel.TargetType;
import com.github.javaparser.symbolsolver.javaparsermodel.contexts.LambdaExprContext;
import com.github.javaparser.symbolsolver.resolution.promotion.IntegralConstantEvaluator;
import com.github.javaparser.symbolsolver.resolution.typeinference.bounds.SubtypeOfBound;
import com.github.javaparser.symbolsolver.resolution.typeinference.bounds.ThrowsBound;
import com.github.javaparser.symbolsolver.resolution.typeinference.constraintformulas.ExpressionCompatibleWithType;
import com.github.javaparser.symbolsolver.resolution.typeinference.constraintformulas.TypeCompatibleWithType;
import com.github.javaparser.symbolsolver.resolution.typeinference.constraintformulas.TypeSameAsType;
import com.github.javaparser.symbolsolver.resolution.typeinference.constraintformulas.TypeSubtypeOfType;
import java.util.*;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * The API exposed by the TypeInference subsystem.
 *
 * @author Federico Tomassetti
 */
public class TypeInference {

    private TypeSolver typeSolver;

    public TypeInference(TypeSolver typeSolver) {
        if (typeSolver == null) {
            throw new NullPointerException();
        }
        this.typeSolver = typeSolver;
    }

    ///
    /// Public static methods
    ///

    public static MethodUsage toMethodUsage(
            MethodCallExpr call, ResolvedMethodDeclaration methodDeclaration, TypeSolver typeSolver) {
        TypeInference typeInference = new TypeInference(typeSolver);
        Optional<InstantiationSet> instantiationSetOpt = typeInference.instantiationInference(call, methodDeclaration);
        if (instantiationSetOpt.isPresent()) {
            return instantiationSetToMethodUsage(methodDeclaration, instantiationSetOpt.get());
        }
        throw new IllegalArgumentException();
    }

    ///
    /// Public instance methods
    ///

    /** The types that the inference has given to the parameters of an implicitly typed lambda. */
    public static final DataKey<List<ResolvedType>> PARAMETER_TYPES_OF_LAMBDA = new DataKey<List<ResolvedType>>() {};

    /**
     * Infers the invocation type of a method call and of the method calls that are among its arguments or are
     * results of its lambda arguments: their types depend on each other (JLS §18.5.1, §18.5.2).
     *
     * <ul>
     * <li>There is no inference when the method of the call is not found.</li>
     * <li>The method of each call is the one that {@link JavaParserFacade#solve(MethodCallExpr, boolean)} chooses.</li>
     * <li>With functional arguments, the types of the parameters of the implicitly typed lambdas are stored in the
     * lambdas, under {@link #PARAMETER_TYPES_OF_LAMBDA}, before their bodies are typed.</li>
     * <li>Without functional arguments, lambdas and method references are ignored, as arguments that are not
     * pertinent to applicability (§15.12.2.2). Constructor references are not ignored.</li>
     * </ul>
     *
     * @param targetType gives the target type of the call, when it is a poly expression in an assignment context
     * @param hasUnknownTargetType whether the call has a target type that is not given: it is an argument of an
     *     invocation that is inferred later. The type parameters that the arguments do not determine then stay in
     *     the return type.
     * @return the invocation types by call, a map that compares its keys by identity; or empty when the bounds
     *     cannot be resolved
     */
    public Optional<Map<Expression, InvocationType>> invocationTypes(
            Expression call,
            Supplier<Optional<ResolvedType>> targetType,
            boolean withFunctionalArguments,
            boolean hasUnknownTargetType) {
        return new Inference().run(call, targetType, withFunctionalArguments, hasUnknownTargetType);
    }

    /**
     * Whether the method is applicable to the arguments of the call (§18.5.1): the bounds of its type parameters
     * and the constraints ‹argument → Fθ› do not contradict each other.
     * <ul>
     * <li>The lambdas and the method references are not looked at, but for the declared types of the parameters of
     * a lambda and for the method references that {@link Inference#isPertinentToApplicability} accepts.</li>
     * <li>The bounds are not resolved: a type parameter such as {@code U extends Comparable<? super U>} that only
     * a lambda determines has no resolution yet.</li>
     * </ul>
     *
     * @param typeArguments the type arguments that the invocation gives for the type parameters of the method
     */
    boolean isApplicable(
            List<Expression> arguments,
            Optional<NodeList<Type>> typeArguments,
            Candidate candidate,
            boolean variableArity) {
        return new Inference().isApplicable(arguments, typeArguments, candidate, variableArity);
    }

    /** Whether the method is applicable to arguments of the given types, as for a method reference (§15.13.1). */
    boolean isApplicable(List<ResolvedType> argumentTypes, Candidate candidate, boolean variableArity) {
        return new Inference().isApplicable(argumentTypes, candidate, variableArity);
    }

    /**
     * Whether m1 is more specific than m2 for an invocation with n arguments (§15.12.2.5, §18.5.4): each type of a
     * parameter of m1 is a subtype of the type of the parameter of m2, for some type arguments of m2.
     */
    boolean isMoreSpecific(Candidate m1, Candidate m2, int n, boolean variableArity) {
        return new Inference().isMoreSpecific(m1, m2, n, variableArity);
    }

    private ResolvedType object() {
        return new ReferenceTypeImpl(typeSolver.getSolvedJavaLangObject());
    }

    /** In a list of parameter types whose first one is the receiver, the index of the first argument. */
    private static final int RECEIVER_AND_FIRST_ARGUMENT = 1;

    /** One method call that takes part in an inference, with its types that mention inference variables. */
    private static class Site {
        final Expression call;
        final ResolvedMethodLikeDeclaration method;
        final List<InferenceVariable> alphas;
        final List<ResolvedType> parameterTypes = new ArrayList<>();
        final List<ResolvedType> formalParameterTypes = new ArrayList<>();
        final List<ResolvedType> typeArguments = new ArrayList<>();
        ResolvedType returnType;
        /** Whether an argument is of a raw type where a parameterized type is expected (§5.1.9). */
        boolean needsUncheckedConversion;

        Site(Expression call, ResolvedMethodLikeDeclaration method, List<InferenceVariable> alphas) {
            this.call = call;
            this.method = method;
            this.alphas = alphas;
        }
    }

    /** A lambda or a method reference, with the type that its context expects. */
    private static class FunctionalArgument {
        final Expression expression;
        final ResolvedType targetType;

        FunctionalArgument(Expression expression, ResolvedType targetType) {
            this.expression = expression;
            this.targetType = targetType;
        }
    }

    /** The state of one inference: the bounds found so far, on the inference variables of all its calls. */
    private class Inference {
        private final JavaParserFacade facade = JavaParserFacade.get(typeSolver);
        private final TargetType targetTypes = new TargetType(facade);
        private final List<Site> sites = new ArrayList<>();
        private final Deque<FunctionalArgument> functionalArguments = new ArrayDeque<>();
        private BoundSet bounds = BoundSet.empty();
        private final ThrownExceptions thrownExceptions = new ThrownExceptions(typeSolver);
        /** Whether the inference only says if a method is applicable: nothing is recorded on the lambdas. */
        private boolean forApplicability;

        Optional<Map<Expression, InvocationType>> run(
                Expression call,
                Supplier<Optional<ResolvedType>> targetTypeOfCall,
                boolean withFunctionalArguments,
                boolean hasUnknownTargetType) {
            Optional<Site> root = add(call);
            if (!root.isPresent()) {
                return Optional.empty();
            }
            ResolvedType returnType = root.get().returnType;
            // If the invocation is a poly expression, its return type is compatible with its target type. When
            // the return type is an inference variable and the target type is primitive, the variable is
            // resolved without the target type (§18.5.2.1).
            Optional<ResolvedType> targetType =
                    TypeHelper.isProperType(returnType) ? Optional.empty() : targetTypeOfCall.get();
            boolean returnsVariableToPrimitive = returnType.isInferenceVariable()
                    && targetType.filter(ResolvedType::isPrimitive).isPresent();
            if (targetType.isPresent() && !returnsVariableToPrimitive) {
                BoundSet withTargetType =
                        incorporated(new TypeCompatibleWithType(typeSolver, capture(returnType), targetType.get()));
                if (!withTargetType.containsFalse()) {
                    bounds = withTargetType;
                }
            }
            // The lambdas and the method references come last: the types of their parameters depend on the
            // bounds found so far (§18.5.2.2)
            while (!functionalArguments.isEmpty() && !bounds.containsFalse()) {
                FunctionalArgument argument = functionalArguments.poll();
                if (withFunctionalArguments || isConstructorReference(argument.expression)) {
                    constrain(argument);
                }
            }
            // When the target type is not known, a type parameter that only has upper bounds is not determined
            // yet: it stays in the result, for the invocation that this one is an argument of.
            BoundSet boundsBeforeResolution = bounds;
            UnaryOperator<ResolvedType> undetermined = variable -> {
                boolean isUndetermined = hasUnknownTargetType
                        && !targetType.isPresent()
                        && variable.isInferenceVariable()
                        && !boundsBeforeResolution.isDetermined((InferenceVariable) variable);
                return isUndetermined
                        ? new ResolvedTypeVariable(((InferenceVariable) variable).getTypeParameterDeclaration())
                        : variable;
            };
            List<InferenceVariable> all = new ArrayList<>();
            sites.forEach(site -> all.addAll(site.alphas));
            return bounds.resolve(all, typeSolver).map(resolved -> {
                // by identity: two calls written in the same way are equal as nodes
                Map<Expression, InvocationType> types = new IdentityHashMap<>();
                for (Site site : sites) {
                    types.put(
                            site.call,
                            new InvocationType(
                                    site.method,
                                    instantiated(site.parameterTypes, resolved),
                                    instantiated(site.formalParameterTypes, resolved),
                                    instantiated(site.typeArguments, resolved),
                                    instantiated(
                                            TypeHelper.replaceVariables(site.returnType, undetermined), resolved)));
                }
                return types;
            });
        }

        /** Whether S is a subtype of the raw type of the parameterized type F only, or an array of such types. */
        private boolean needsUncheckedConversion(ResolvedType S, ResolvedType F) {
            if (S.isArray() && F.isArray()) {
                return needsUncheckedConversion(
                        S.asArrayType().getComponentType(), F.asArrayType().getComponentType());
            }
            boolean isParameterized = F.isReferenceType()
                    && !F.asReferenceType().typeParametersValues().isEmpty()
                    && !F.asReferenceType().isRawType();
            return isParameterized
                    && S.isReferenceType()
                    && TypeHelper.findSupertype(S, F.asReferenceType().getQualifiedName())
                            .filter(ResolvedReferenceType::isRawType)
                            .isPresent();
        }

        /**
         * Adds the bounds that the declarations of the type parameters imply on their inference variables, and
         * throws α for the type parameters that are thrown (§18.1.3).
         */
        private void declare(
                List<ResolvedTypeParameterDeclaration> Ps,
                List<InferenceVariable> alphas,
                UnaryOperator<ResolvedType> theta,
                Predicate<ResolvedTypeParameterDeclaration> isThrown) {
            BoundSet boundsOfTypeParameters = BoundSet.empty();
            for (int i = 0; i < Ps.size(); i++) {
                InferenceVariable alpha = alphas.get(i);
                for (ResolvedTypeParameterDeclaration.Bound bound : Ps.get(i).getBounds()) {
                    boundsOfTypeParameters =
                            boundsOfTypeParameters.withBound(new SubtypeOfBound(alpha, theta.apply(bound.getType())));
                }
                if (boundsOfTypeParameters.getProperUpperBoundsFor(alpha).isEmpty()) {
                    boundsOfTypeParameters = boundsOfTypeParameters.withBound(new SubtypeOfBound(alpha, object()));
                }
                if (isThrown.test(Ps.get(i))) {
                    boundsOfTypeParameters = boundsOfTypeParameters.withBound(new ThrowsBound(alpha));
                }
            }
            bounds = bounds.incorporate(boundsOfTypeParameters, typeSolver);
        }

        /**
         * Adds a method call or an instance creation with the diamond: the bounds of its type parameters, and the
         * constraints that its arguments imply.
         */
        private Optional<Site> add(Expression invocation) {
            return invocation instanceof MethodCallExpr
                    ? add((MethodCallExpr) invocation)
                    : add((ObjectCreationExpr) invocation);
        }

        private Optional<Site> add(MethodCallExpr call) {
            SymbolReference<ResolvedMethodDeclaration> solved = facade.solve(call, false);
            if (!solved.isSolved()) {
                return Optional.empty();
            }
            ResolvedMethodDeclaration method = solved.getCorrespondingDeclaration();
            boolean variableArity =
                    call.findData(MethodChoice.BY_VARIABLE_ARITY).orElse(false);
            return Optional.of(add(call, method, receiverOf(method, call), variableArity));
        }

        /** Adds a method call that invokes the given method, by variable arity invocation or not. */
        private Site add(
                MethodCallExpr call,
                ResolvedMethodDeclaration method,
                Optional<ResolvedReferenceType> receiver,
                boolean variableArity) {
            Candidate candidate = new Candidate(method, receiver);
            Site site = new Site(call, method, alphasOf(candidate, call.getTypeArguments()));
            UnaryOperator<ResolvedType> theta = theta(candidate, call.getTypeArguments(), site.alphas);
            for (ResolvedTypeParameterDeclaration typeParameter : method.getTypeParameters()) {
                site.typeArguments.add(theta.apply(new ResolvedTypeVariable(typeParameter)));
            }
            // getClass() and the signature polymorphic methods do not return their declared type
            site.returnType =
                    facade.returnTypeGivenByTheCall(call, method).orElseGet(() -> theta.apply(method.getReturnType()));
            constrainArguments(site, call.getArguments(), theta, variableArity);
            if (site.needsUncheckedConversion) {
                // the return type is then the erasure of the one of the method (§15.12.2.6)
                ResolvedType declared = method.getReturnType();
                site.returnType = receiver.map(type -> TargetType.asMemberOf(declared, type))
                        .orElse(declared)
                        .erasure();
            }
            return site;
        }

        /** The inference variables α1, ..., αp of the type parameters to infer, with their bounds (§18.1.3). */
        private List<InferenceVariable> alphasOf(Candidate candidate, Optional<NodeList<Type>> typeArguments) {
            List<ResolvedTypeParameterDeclaration> Ps = candidate.typeParameters(!typeArguments.isPresent());
            List<InferenceVariable> alphas = InferenceVariable.instantiate(Ps);
            declare(
                    Ps,
                    alphas,
                    theta(Ps, alphas, candidate.receiver),
                    typeParameter -> appearInThrowsClause(typeParameter, candidate.method));
            return alphas;
        }

        /**
         * θ = [P1:=α1, ..., Pp:=αp], on types taken as members of the type the method is invoked on, and with the
         * type arguments that the invocation gives.
         */
        private UnaryOperator<ResolvedType> theta(
                Candidate candidate, Optional<NodeList<Type>> typeArguments, List<InferenceVariable> alphas) {
            UnaryOperator<ResolvedType> theta =
                    theta(candidate.typeParameters(!typeArguments.isPresent()), alphas, candidate.receiver);
            return typeArguments.isPresent()
                    ? type -> theta.apply(withExplicitTypeArguments(type, candidate.method, typeArguments.get()))
                    : theta;
        }

        /** θ = [P1:=α1, ..., Pp:=αp], on types taken as members of the type the method is invoked on. */
        private UnaryOperator<ResolvedType> theta(
                List<ResolvedTypeParameterDeclaration> Ps,
                List<InferenceVariable> alphas,
                Optional<ResolvedReferenceType> receiver) {
            return type -> {
                ResolvedType withVariables =
                        TypeHelper.replaceVariables(type, variable -> inferenceVariableOf(variable, Ps, alphas));
                return receiver.map(parameterization -> TargetType.asMemberOf(withVariables, parameterization))
                        .orElse(withVariables);
            };
        }

        /** The captured type that the method is invoked on, when the type that declares the method is generic. */
        private Optional<ResolvedReferenceType> receiverOf(ResolvedMethodDeclaration method, MethodCallExpr call) {
            boolean isMemberOfGenericType = !method.isStatic()
                    && !method.declaringType().getTypeParameters().isEmpty();
            return isMemberOfGenericType
                    ? targetTypes.receiverOf(method, call).map(type -> capture(type)
                            .asReferenceType())
                    : Optional.empty();
        }

        boolean isApplicable(
                List<Expression> arguments,
                Optional<NodeList<Type>> typeArguments,
                Candidate candidate,
                boolean variableArity) {
            forApplicability = true;
            UnaryOperator<ResolvedType> theta = theta(candidate, typeArguments, alphasOf(candidate, typeArguments));
            List<ResolvedType> Fs = formalParameterTypes(candidate.method, arguments.size(), variableArity)
                    .orElseThrow(() -> new IllegalArgumentException(candidate.method.getName()));
            for (int i = 0; i < arguments.size(); i++) {
                constrain(arguments.get(i), theta.apply(Fs.get(i)), false);
            }
            while (!functionalArguments.isEmpty() && !bounds.containsFalse()) {
                FunctionalArgument argument = functionalArguments.poll();
                if (isPertinentToApplicability(argument)) {
                    constrain(argument);
                }
            }
            return !bounds.containsFalse();
        }

        /**
         * The lambdas and the method references that are looked at to say whether a method is applicable
         * (§15.12.2.2), when their target type is not a type parameter of the method:
         * <ul>
         * <li>an explicitly typed lambda, also one without parameters: its results are compatible with the return
         * type of the function type;</li>
         * <li>a constructor reference, and a method reference whose function type has parameters of types that
         * the bounds found so far determine: this stands for the exact method references.</li>
         * </ul>
         */
        private boolean isPertinentToApplicability(FunctionalArgument argument) {
            if (argument.targetType.isInferenceVariable()) {
                return false;
            }
            if (argument.expression instanceof LambdaExpr) {
                return isExplicitlyTypedLambda(argument.expression);
            }
            if (isConstructorReference(argument.expression)) {
                return true;
            }
            Set<InferenceVariable> variables = new LinkedHashSet<>();
            FunctionType.of(groundType(argument.targetType)).ifPresent(function -> function.getParameterTypes()
                    .forEach(type -> variables.addAll(TypeHelper.usedInferenceVariables(type))));
            return variables.stream().allMatch(bounds::isDetermined)
                    && bounds.resolve(variables, typeSolver).isPresent();
        }

        boolean isApplicable(List<ResolvedType> argumentTypes, Candidate candidate, boolean variableArity) {
            Optional<List<ResolvedType>> Fs =
                    formalParameterTypes(candidate.method, argumentTypes.size(), variableArity);
            if (!Fs.isPresent()) {
                return false;
            }
            UnaryOperator<ResolvedType> theta =
                    theta(candidate, Optional.empty(), alphasOf(candidate, Optional.empty()));
            for (int i = 0; i < argumentTypes.size(); i++) {
                ResolvedType F = theta.apply(Fs.get().get(i));
                bounds = incorporated(new TypeCompatibleWithType(typeSolver, capture(argumentTypes.get(i)), F));
            }
            return !bounds.containsFalse();
        }

        boolean isMoreSpecific(Candidate m1, Candidate m2, int n, boolean variableArity) {
            // By variable arity invocation, the variable arity parameters are compared too when the invocation has
            // no argument for them (§15.12.2.5)
            int k = variableArity
                    ? Math.max(n, Math.max(m1.method.getNumberOfParams(), m2.method.getNumberOfParams()))
                    : n;
            List<ResolvedType> Ss =
                    formalParameterTypes(m1.method, k, variableArity).get();
            List<ResolvedType> Ts =
                    formalParameterTypes(m2.method, k, variableArity).get();
            UnaryOperator<ResolvedType> theta = theta(m2, Optional.empty(), alphasOf(m2, Optional.empty()));
            for (int i = 0; i < k; i++) {
                ResolvedType S =
                        m1.receiver.isPresent() ? TargetType.asMemberOf(Ss.get(i), m1.receiver.get()) : Ss.get(i);
                ResolvedType T = theta.apply(Ts.get(i));
                if (S.isPrimitive() || T.isPrimitive()) {
                    boolean isSubtype = S.isPrimitive() && T.isPrimitive() && T.isAssignableBy(S);
                    if (!isSubtype) {
                        return false;
                    }
                } else {
                    bounds = incorporated(new TypeSubtypeOfType(typeSolver, S, T));
                }
            }
            return !bounds.containsFalse();
        }

        /**
         * An instance creation with the diamond (§15.9.3): the constructor is taken as a generic method whose type
         * parameters are those of the class followed by those of the constructor, and whose return type is the
         * class type.
         */
        private Optional<Site> add(ObjectCreationExpr creation) {
            Optional<ResolvedConstructorDeclaration> constructor = constructorInvokedBy(creation);
            Optional<ResolvedReferenceTypeDeclaration> created =
                    facade.convertToUsage(creation.getType()).asReferenceType().getTypeDeclaration();
            if (!constructor.isPresent() || !created.isPresent()) {
                return Optional.empty();
            }
            Candidate candidate = new Candidate(
                    constructor.get(), Optional.empty(), created.get().getTypeParameters());
            Site site = new Site(creation, constructor.get(), alphasOf(candidate, Optional.empty()));
            UnaryOperator<ResolvedType> theta = theta(candidate, Optional.empty(), site.alphas);
            site.returnType = theta.apply(ReferenceTypeImpl.undeterminedParameters(created.get()));
            boolean variableArity =
                    creation.findData(MethodChoice.BY_VARIABLE_ARITY).orElse(false);
            constrainArguments(site, creation.getArguments(), theta, variableArity);
            return Optional.of(site);
        }

        private Optional<ResolvedConstructorDeclaration> constructorInvokedBy(ObjectCreationExpr creation) {
            SymbolReference<ResolvedConstructorDeclaration> constructor = facade.solve(creation);
            return constructor.isSolved() ? Optional.of(constructor.getCorrespondingDeclaration()) : Optional.empty();
        }

        /** ‹argument → Fθ› for each argument of the invocation (§18.5.1) */
        private void constrainArguments(
                Site site, List<Expression> arguments, UnaryOperator<ResolvedType> theta, boolean variableArity) {
            sites.add(site);
            for (int i = 0; i < site.method.getNumberOfParams(); i++) {
                site.parameterTypes.add(theta.apply(site.method.getParam(i).getType()));
            }
            List<ResolvedType> Fs = formalParameterTypes(site.method, arguments.size(), variableArity)
                    .orElseThrow(() -> new UnsolvedSymbolException(site.method.getName()));
            for (int i = 0; i < arguments.size(); i++) {
                ResolvedType F = theta.apply(Fs.get(i));
                site.formalParameterTypes.add(F);
                site.needsUncheckedConversion |= constrain(arguments.get(i), F, false);
            }
        }

        /**
         * ‹expression → T› (§18.2.1)
         *
         * @param isResultOfLambda a result of a lambda keeps its captured type when it is the lower bound of an
         *     inference variable, where an argument is taken by the upper bound of that type: see {@link #capture}
         * @return whether the expression is compatible with T by an unchecked conversion (§5.1.9)
         */
        private boolean constrain(Expression expression, ResolvedType T, boolean isResultOfLambda) {
            Expression e = withoutParentheses(expression);
            if (e instanceof LambdaExpr || e instanceof MethodReferenceExpr) {
                ResolvedType ground = groundTargetType(e, T);
                if (ground != T) {
                    // the ground target type of an explicitly typed lambda is a subtype of T (§18.2.1)
                    bounds = incorporated(new TypeSubtypeOfType(typeSolver, ground, T));
                }
                constrainByDeclaredParameters(e, ground);
                functionalArguments.add(new FunctionalArgument(e, ground));
                return false;
            }
            if (e instanceof ConditionalExpr) {
                boolean uncheckedThen = constrain(((ConditionalExpr) e).getThenExpr(), T, isResultOfLambda);
                boolean uncheckedElse = constrain(((ConditionalExpr) e).getElseExpr(), T, isResultOfLambda);
                return uncheckedThen || uncheckedElse;
            }
            Optional<Site> nested = TargetType.isInferredInvocation(e) ? add(e) : Optional.empty();
            ResolvedType S = nested.isPresent() ? nested.get().returnType : facade.getType(e);
            if (S.isVoid() && forApplicability) {
                bounds = bounds.withBound(Bound.falseBound());
            }
            boolean staysCaptured = isResultOfLambda
                    && T.isInferenceVariable()
                    && (S.isWildcard() || S instanceof ResolvedCapturedType);
            if (staysCaptured) {
                bounds = incorporated(new TypeSubtypeOfType(typeSolver, S, T));
            } else if (!S.isVoid()) {
                bounds = incorporated(new TypeCompatibleWithType(typeSolver, capture(S), T));
            }
            return needsUncheckedConversion(S, T);
        }

        /**
         * The declared types of the parameters of an explicitly typed lambda are the types of the parameters of
         * the function type (§18.2.1). This is known before the other lambdas are looked at: such a lambda is
         * pertinent to applicability (§15.12.2.2).
         */
        private void constrainByDeclaredParameters(Expression e, ResolvedType T) {
            Optional<FunctionType> function =
                    isExplicitlyTypedLambda(e) ? FunctionType.of(groundType(T)) : Optional.empty();
            if (!function.isPresent()) {
                return;
            }
            List<ResolvedType> Ps = function.get().getParameterTypes();
            LambdaExpr lambda = (LambdaExpr) e;
            for (int i = 0; i < Ps.size() && i < lambda.getParameters().size(); i++) {
                ResolvedType declared =
                        facade.convertToUsage(lambda.getParameter(i).getType());
                bounds = incorporated(new TypeSameAsType(typeSolver, declared, Ps.get(i)));
            }
        }

        /** ‹lambda → T› and ‹method reference → T›, once the other arguments have given their bounds. */
        private void constrain(FunctionalArgument argument) {
            Optional<FunctionType> function = FunctionType.of(groundType(argument.targetType));
            if (!function.isPresent()) {
                return;
            }
            List<ResolvedType> Ps = function.get().getParameterTypes();
            ResolvedType R = function.get().getReturnType();
            if (argument.expression instanceof LambdaExpr) {
                constrain((LambdaExpr) argument.expression, Ps, R);
            } else {
                constrain((MethodReferenceExpr) argument.expression, Ps, R);
            }
            if (!forApplicability) {
                constrainThrown(argument.expression, function.get());
            }
        }

        /**
         * ‹expression →throws T› (§18.2.5): each checked exception that the body of the lambda can throw, or that
         * the method of the reference declares, is a subtype of the inference variables of the throws clause of
         * the function type, unless a proper type of that clause allows it. Each of these variables gets the
         * bound throws α.
         */
        private void constrainThrown(Expression expression, FunctionType function) {
            List<ResolvedType> Es = function.getThrownTypes().stream()
                    .filter(type -> !TypeHelper.isProperType(type))
                    .collect(Collectors.toList());
            // the types of the parameters of the function type are known first
            Optional<List<ResolvedType>> parameterTypes =
                    Es.isEmpty() ? Optional.empty() : resolved(function.getParameterTypes());
            if (!parameterTypes.isPresent()) {
                return;
            }
            List<ResolvedType> thrown = expression instanceof LambdaExpr
                    ? thrownExceptions.of((LambdaExpr) expression)
                    : thrownExceptions.of((MethodReferenceExpr) expression, parameterTypes.get());
            for (ResolvedType X : thrown) {
                boolean isAllowed = function.getThrownTypes().stream()
                        .anyMatch(E -> TypeHelper.isProperType(E) && TypeHelper.isSubtype(X, E));
                if (!isAllowed) {
                    Es.forEach(E -> bounds = incorporated(new TypeSubtypeOfType(typeSolver, X, E)));
                }
            }
            Es.stream()
                    .filter(ResolvedType::isInferenceVariable)
                    .forEach(E -> bounds = bounds.withBound(new ThrowsBound((InferenceVariable) E)));
        }

        /** A lambda, for a function type with parameter types Ps and return type R (§18.2.1, §18.5.2.2). */
        private void constrain(LambdaExpr lambda, List<ResolvedType> Ps, ResolvedType R) {
            if (lambda.getParameters().size() != Ps.size()) {
                bounds = bounds.withBound(Bound.falseBound());
                return;
            }
            if (lambda.getParameters().stream().anyMatch(LambdaExprContext::isImplicitlyTyped)) {
                // the inference variables that the types of the parameters mention are resolved first
                Optional<List<ResolvedType>> parameterTypes = resolved(Ps);
                if (!parameterTypes.isPresent()) {
                    return;
                }
                lambda.setData(PARAMETER_TYPES_OF_LAMBDA, parameterTypes.get());
            }
            if (!R.isVoid()) {
                resultExpressions(lambda).forEach(result -> constrainResult(result, R));
            }
        }

        /**
         * ‹result → R› for a result of a lambda, which is in an assignment context (§15.27.3): an int constant can
         * be returned as a byte, a short or a char when its value fits (§5.2).
         */
        private void constrainResult(Expression result, ResolvedType R) {
            Expression e = withoutParentheses(result);
            boolean isUnknown = forApplicability
                    && e instanceof MethodCallExpr
                    && !facade.solve((MethodCallExpr) e, false).isSolved();
            if (isUnknown) {
                // an invocation that cannot be solved excludes no method
                return;
            }
            boolean isNarrowedConstant = R.isPrimitive()
                    && !(e instanceof LambdaExpr)
                    && !(e instanceof MethodReferenceExpr)
                    && !TargetType.isInferredInvocation(e)
                    && new IntegralConstantEvaluator(typeSolver)
                            .isIntConstantRepresentableIn(facade.getType(e, false), e, R.asPrimitive());
            if (!isNarrowedConstant) {
                constrain(result, R, true);
            }
        }

        /**
         * A method reference, for a function type with parameter types Ps and return type R: the method is searched
         * with the types of the parameters, once resolved, and its return type is compatible with R.
         */
        private void constrain(MethodReferenceExpr reference, List<ResolvedType> Ps, ResolvedType R) {
            if (R.isVoid()) {
                return;
            }
            Optional<ResolvedType> returned;
            if (reference.isConstructorReference()) {
                returned = typeCreatedBy(reference, Ps);
            } else {
                returned = resolved(Ps)
                        .map(parameterTypes -> returnTypeOf(
                                facade.toMethodUsage(reference, parameterTypes), reference, parameterTypes))
                        .filter(type -> !type.isVoid());
            }
            returned.ifPresent(type -> bounds = incorporated(new TypeCompatibleWithType(typeSolver, type, R)));
        }

        /**
         * The return type of the method that a reference denotes. The type parameters of a generic method, without
         * type arguments in the reference, are inference variables, that the types of the parameters of the
         * function type constrain as arguments would (§18.2.1).
         */
        private ResolvedType returnTypeOf(MethodUsage method, MethodReferenceExpr reference, List<ResolvedType> Ps) {
            List<ResolvedTypeParameterDeclaration> typeParameters =
                    method.getDeclaration().getTypeParameters();
            // with a type before ::, the first parameter of the function type may be the receiver
            int receivers = Ps.size() - method.getNoParams();
            UnaryOperator<ResolvedType> asMember = receivers == RECEIVER_AND_FIRST_ARGUMENT
                    ? asMemberOfReceiver(method.getDeclaration(), Ps.get(0))
                    : UnaryOperator.identity();
            if (typeParameters.isEmpty() || reference.getTypeArguments().isPresent()) {
                return asMember.apply(method.returnType());
            }
            List<InferenceVariable> alphas = InferenceVariable.instantiate(typeParameters);
            UnaryOperator<ResolvedType> theta = declared -> TypeHelper.replaceVariables(
                    asMember.apply(declared), variable -> inferenceVariableOf(variable, typeParameters, alphas));
            declare(typeParameters, alphas, theta, typeParameter -> false);
            boolean sameArity = receivers == 0 || receivers == RECEIVER_AND_FIRST_ARGUMENT;
            for (int i = 0; sameArity && i < method.getNoParams(); i++) {
                ResolvedType F = theta.apply(method.getParamType(i));
                // as the type of an argument expression (§15.13.1), which is captured
                ResolvedType P = capture(Ps.get(i + receivers));
                bounds = incorporated(new TypeCompatibleWithType(typeSolver, P, F));
            }
            return theta.apply(method.returnType());
        }

        /**
         * With a raw type before ::, the method is a member of the parameterization of that type that the first
         * parameter of the function type is a subtype of (§15.13.1): {@code Builder::combine} for a
         * {@code BinaryOperator<Builder<String>>} is a method of {@code Builder<String>}.
         */
        private UnaryOperator<ResolvedType> asMemberOfReceiver(ResolvedMethodDeclaration method, ResolvedType P1) {
            return TypeHelper.findSupertype(P1, method.declaringType().getQualifiedName())
                    .<UnaryOperator<ResolvedType>>map(
                            parameterization -> type -> TargetType.asMemberOf(type, parameterization))
                    .orElse(UnaryOperator.identity());
        }

        /**
         * The type of the objects that a constructor reference creates (§15.13.1). For a generic class without
         * type arguments, the type arguments are inference variables, that the constructor with as many
         * parameters as the function type constrains, when there is only one.
         */
        private Optional<ResolvedType> typeCreatedBy(MethodReferenceExpr reference, List<ResolvedType> Ps) {
            if (!(reference.getScope() instanceof TypeExpr)) {
                return Optional.empty();
            }
            ResolvedType type = facade.convertToUsage(((TypeExpr) reference.getScope()).getType());
            if (!type.isReferenceType() || !type.asReferenceType().isRawType()) {
                return Optional.of(type);
            }
            ResolvedReferenceTypeDeclaration declaration =
                    type.asReferenceType().getTypeDeclaration().get();
            List<ResolvedConstructorDeclaration> constructors = declaration.getConstructors().stream()
                    .filter(constructor ->
                            constructor.getNumberOfParams() == Ps.size() && !constructor.hasVariadicParameter())
                    .collect(Collectors.toList());
            if (constructors.size() != 1) {
                return Optional.empty();
            }
            List<ResolvedTypeParameterDeclaration> typeParameters = declaration.getTypeParameters();
            List<InferenceVariable> alphas = InferenceVariable.instantiate(typeParameters);
            UnaryOperator<ResolvedType> theta = declared -> TypeHelper.replaceVariables(
                    declared, variable -> inferenceVariableOf(variable, typeParameters, alphas));
            declare(typeParameters, alphas, theta, typeParameter -> false);
            for (int i = 0; i < Ps.size(); i++) {
                ResolvedType F = theta.apply(constructors.get(0).getParam(i).getType());
                bounds = incorporated(new TypeCompatibleWithType(typeSolver, Ps.get(i), F));
            }
            return Optional.of(theta.apply(ReferenceTypeImpl.undeterminedParameters(declaration)));
        }

        /** Resolves the inference variables that the types mention, and gives the types with their instantiations. */
        private Optional<List<ResolvedType>> resolved(List<ResolvedType> types) {
            Set<InferenceVariable> variables = new LinkedHashSet<>();
            types.forEach(type -> variables.addAll(TypeHelper.usedInferenceVariables(type)));
            Optional<BoundSet> resolved = bounds.resolve(variables, typeSolver);
            if (!resolved.isPresent()) {
                bounds = bounds.withBound(Bound.falseBound());
                return Optional.empty();
            }
            bounds = resolved.get();
            return Optional.of(types.stream()
                    .map(type -> instantiated(type, resolved.get()))
                    .collect(Collectors.toList()));
        }

        /**
         * Capture conversion (§5.1.10) of the type of an argument or of a receiver.
         * <ul>
         * <li>An expression whose type is a captured type variable is taken by its upper bound, as javac does
         * though the JLS does not say so: {@code tuple(t)} with {@code t} of type {@code capture of ? extends T}
         * is a {@code Tuple1<T>}.</li>
         * <li>A wildcard whose bound mentions an inference variable stays: its capture would need the bounds of
         * §18.3.2.</li>
         * </ul>
         */
        private ResolvedType capture(ResolvedType type) {
            if (type instanceof ResolvedCapturedType) {
                return capture(((ResolvedCapturedType) type).getUpperBound());
            }
            if (type.isWildcard()) {
                return capture(TypeHelper.upperBoundOfWildcard(type.asWildcard(), typeSolver));
            }
            boolean hasOnlyProperWildcards = type.isReferenceType()
                    && type.asReferenceType().typeParametersValues().stream()
                            .allMatch(typeArgument ->
                                    !typeArgument.isWildcard() || TypeHelper.isProperType(typeArgument));
            return hasOnlyProperWildcards ? type.capture() : type;
        }

        private List<ResolvedType> instantiated(List<ResolvedType> types, BoundSet resolved) {
            return types.stream().map(type -> instantiated(type, resolved)).collect(Collectors.toList());
        }

        private ResolvedType instantiated(ResolvedType type, BoundSet resolved) {
            return TypeHelper.replaceVariables(
                    type,
                    variable -> variable.isInferenceVariable()
                            ? resolved.instantiation((InferenceVariable) variable)
                                    .orElse(variable)
                            : variable);
        }

        private BoundSet incorporated(ConstraintFormula formula) {
            return bounds.incorporate(
                    ConstraintFormulaSet.empty().withConstraint(formula).reduce(typeSolver), typeSolver);
        }
    }

    /** A constructor reference says what it gives without the types of its parameters. */
    private static boolean isConstructorReference(Expression expression) {
        return expression instanceof MethodReferenceExpr && ((MethodReferenceExpr) expression).isConstructorReference();
    }

    private static Expression withoutParentheses(Expression expression) {
        return expression instanceof EnclosedExpr
                ? withoutParentheses(((EnclosedExpr) expression).getInner())
                : expression;
    }

    /** The expressions whose values a lambda returns: its body, or the expressions of its return statements. */
    private static List<Expression> resultExpressions(LambdaExpr lambda) {
        if (lambda.getExpressionBody().isPresent()) {
            return Collections.singletonList(lambda.getExpressionBody().get());
        }
        return lambda.getBody().findAll(ReturnStmt.class).stream()
                .filter(statement -> statement.findAncestor(LambdaExpr.class).get() == lambda)
                .filter(statement -> statement.getExpression().isPresent())
                .map(statement -> statement.getExpression().get())
                .collect(Collectors.toList());
    }

    private static boolean isExplicitlyTypedLambda(Expression expression) {
        return expression instanceof LambdaExpr
                && ((LambdaExpr) expression).getParameters().stream().noneMatch(LambdaExprContext::isImplicitlyTyped);
    }

    /**
     * The ground target type of a lambda or of a method reference whose target type is {@code target}
     * (§15.27.3).
     * <ul>
     * <li>For an explicitly typed lambda and a target type F&lt;A1, ..., An&gt; with wildcards, the type
     * arguments are inferred from the declared types of the parameters of the lambda (§18.5.3): these are the
     * types of the parameters of the function type of F&lt;α1, ..., αn&gt;, and αi = Ai where Ai is not a
     * wildcard. A wildcard stays where nothing is inferred for it.</li>
     * <li>The wildcards that remain are replaced by their bounds (§9.9).</li>
     * </ul>
     *
     * @return {@code target} itself when it has no wildcard
     */
    public ResolvedType groundTargetType(Expression functional, ResolvedType target) {
        boolean hasWildcards = target.isReferenceType()
                && target.asReferenceType().typeParametersValues().stream().anyMatch(ResolvedType::isWildcard);
        if (!hasWildcards) {
            return target;
        }
        Optional<ResolvedReferenceTypeDeclaration> declaration =
                target.asReferenceType().getTypeDeclaration();
        if (!isExplicitlyTypedLambda(functional) || !declaration.isPresent()) {
            return groundType(target);
        }
        LambdaExpr lambda = (LambdaExpr) functional;
        List<ResolvedTypeParameterDeclaration> Ps = declaration.get().getTypeParameters();
        List<ResolvedType> As = target.asReferenceType().typeParametersValues();
        List<InferenceVariable> alphas = InferenceVariable.instantiate(Ps);
        ResolvedType FofAlphas = TypeHelper.replaceVariables(
                ReferenceTypeImpl.undeterminedParameters(declaration.get()),
                variable -> inferenceVariableOf(variable, Ps, alphas));
        List<ResolvedType> Qs =
                FunctionType.of(FofAlphas).map(FunctionType::getParameterTypes).orElse(Collections.emptyList());
        if (Qs.size() != lambda.getParameters().size() || As.size() != alphas.size()) {
            return groundType(target);
        }
        JavaParserFacade facade = JavaParserFacade.get(typeSolver);
        ConstraintFormulaSet formulas = ConstraintFormulaSet.empty();
        for (int i = 0; i < Qs.size(); i++) {
            ResolvedType declared = facade.convertToUsage(lambda.getParameter(i).getType());
            formulas = formulas.withConstraint(new TypeSameAsType(typeSolver, declared, Qs.get(i)));
        }
        for (int i = 0; i < As.size(); i++) {
            if (!As.get(i).isWildcard()) {
                formulas = formulas.withConstraint(new TypeSameAsType(typeSolver, alphas.get(i), As.get(i)));
            }
        }
        BoundSet inferred = BoundSet.empty().incorporate(formulas.reduce(typeSolver), typeSolver);
        if (inferred.containsFalse()) {
            return groundType(target);
        }
        List<ResolvedType> typeArguments = new ArrayList<>();
        for (int i = 0; i < As.size(); i++) {
            typeArguments.add(inferred.instantiation(alphas.get(i)).orElse(As.get(i)));
        }
        return groundType(new ReferenceTypeImpl(declaration.get(), typeArguments));
    }

    /**
     * The type whose function type a lambda has to match, when the target type has wildcards (§9.9): each wildcard
     * is replaced by its bound, and an unbounded one by the bound of its type parameter.
     */
    public ResolvedType groundType(ResolvedType type) {
        if (!type.isReferenceType()) {
            return type;
        }
        List<ResolvedTypeParameterDeclaration> typeParameters = type.asReferenceType()
                .getTypeDeclaration()
                .map(ResolvedReferenceTypeDeclaration::getTypeParameters)
                .orElse(Collections.emptyList());
        List<ResolvedType> typeArguments = type.asReferenceType().typeParametersValues();
        if (typeArguments.size() != typeParameters.size()
                || typeArguments.stream().noneMatch(ResolvedType::isWildcard)) {
            return type;
        }
        List<ResolvedType> groundTypeArguments = new ArrayList<>();
        for (int i = 0; i < typeArguments.size(); i++) {
            ResolvedType typeArgument = typeArguments.get(i);
            if (!typeArgument.isWildcard()) {
                groundTypeArguments.add(typeArgument);
            } else if (typeArgument.asWildcard().isBounded()) {
                groundTypeArguments.add(typeArgument.asWildcard().getBoundedType());
            } else {
                groundTypeArguments.add(boundOf(typeParameters.get(i)));
            }
        }
        return new ReferenceTypeImpl(type.asReferenceType().getTypeDeclaration().get(), groundTypeArguments);
    }

    /** The bound of the type parameter when it is a proper type, {@code Object} otherwise. */
    private ResolvedType boundOf(ResolvedTypeParameterDeclaration typeParameter) {
        List<ResolvedTypeParameterDeclaration.Bound> bounds = typeParameter.getBounds();
        boolean hasOneProperBound = bounds.size() == 1
                && bounds.get(0).isExtends()
                && bounds.get(0).getType().isReferenceType()
                && bounds.get(0)
                        .getType()
                        .asReferenceType()
                        .typeParametersValues()
                        .isEmpty();
        return hasOneProperBound ? bounds.get(0).getType() : object();
    }

    /** The type with the type parameters of the method replaced by the type arguments that the call provides. */
    private ResolvedType withExplicitTypeArguments(
            ResolvedType type, ResolvedMethodLikeDeclaration method, NodeList<Type> explicitTypeArguments) {
        List<ResolvedTypeParameterDeclaration> Ps = method.getTypeParameters();
        List<ResolvedType> typeArguments = explicitTypeArguments.stream()
                .map(typeArgument -> JavaParserFacade.get(typeSolver).convertToUsage(typeArgument))
                .collect(Collectors.toList());
        if (typeArguments.size() != Ps.size()) {
            return type;
        }
        return TypeHelper.replaceVariables(type, variable -> inferenceVariableOf(variable, Ps, typeArguments));
    }

    /** @return αi for the type variable Pi, and the type itself otherwise */
    private static ResolvedType inferenceVariableOf(
            ResolvedType type, List<ResolvedTypeParameterDeclaration> Ps, List<? extends ResolvedType> alphas) {
        if (type.isTypeVariable()) {
            ResolvedTypeParameterDeclaration typeParameter = type.asTypeParameter();
            for (int i = 0; i < Ps.size(); i++) {
                if (isSameTypeParameter(Ps.get(i), typeParameter)) {
                    return alphas.get(i);
                }
            }
        }
        return type;
    }

    /**
     * Whether the two are the same type parameter. A type parameter of a constructor can have the name of one of the
     * class, and shadows it.
     */
    private static boolean isSameTypeParameter(
            ResolvedTypeParameterDeclaration first, ResolvedTypeParameterDeclaration second) {
        return first.getName().equals(second.getName())
                && first.declaredOnType() == second.declaredOnType()
                && (!first.declaredOnType()
                        || first.getContainerQualifiedName().equals(second.getContainerQualifiedName()));
    }

    /**
     * The types of the formal parameters that receive n arguments: F1, ..., Fn, or for a variable arity
     * invocation the first n variable arity parameter types (§15.12.2.4). Empty when the method cannot be invoked
     * with n arguments in this way.
     */
    static Optional<List<ResolvedType>> formalParameterTypes(
            ResolvedMethodLikeDeclaration method, int n, boolean variableArity) {
        int declared = method.getNumberOfParams();
        if (variableArity ? !method.hasVariadicParameter() || n < declared - 1 : n != declared) {
            return Optional.empty();
        }
        List<ResolvedType> types = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            ResolvedType declaredType =
                    method.getParam(Math.min(i, declared - 1)).getType();
            boolean isVariableArityArgument = variableArity && i >= declared - 1;
            types.add(isVariableArityArgument ? declaredType.asArrayType().getComponentType() : declaredType);
        }
        return Optional.of(types);
    }

    public Optional<InstantiationSet> instantiationInference(
            MethodCallExpr methodCallExpr, ResolvedMethodDeclaration methodDeclaration) {
        return instantiationInference(methodCallExpr.getArguments(), methodDeclaration);
    }

    public Optional<InstantiationSet> instantiationInference(
            List<Expression> argumentExpressions, ResolvedMethodDeclaration methodDeclaration) {
        //        if (methodCallExpr.getTypeArguments().isPresent()) {
        //            throw new IllegalArgumentException("Type inference unnecessary as type arguments have been
        // specified");
        //        }

        // Given a method invocation that provides no explicit type arguments, the process to determine whether a
        // potentially applicable generic method m is applicable is as follows:

        // - Where P1, ..., Pp (p ≥ 1) are the type parameters of m, let α1, ..., αp be inference variables, and
        //   let θ be the substitution [P1:=α1, ..., Pp:=αp].

        List<ResolvedTypeParameterDeclaration> Ps = methodDeclaration.getTypeParameters();
        List<InferenceVariable> alphas = InferenceVariable.instantiate(Ps);
        Substitution theta = Substitution.empty();
        for (int i = 0; i < Ps.size(); i++) {
            theta = theta.withPair(Ps.get(0), alphas.get(0));
        }

        // - An initial bound set, B0, is constructed from the declared bounds of P1, ..., Pp, as described in §18.1.3.

        BoundSet B0 = boundSetup(Ps, alphas);

        // - For all i (1 ≤ i ≤ p), if Pi appears in the throws clause of m, then the bound throws αi is implied.
        //   These bounds, if any, are incorporated with B0 to produce a new bound set, B1.

        BoundSet B1 = B0;
        for (int i = 0; i < Ps.size(); i++) {
            ResolvedTypeParameterDeclaration Pi = Ps.get(i);
            if (appearInThrowsClause(Pi, methodDeclaration)) {
                B1 = B1.withBound(new ThrowsBound(alphas.get(i)));
            }
        }

        // - A set of constraint formulas, C, is constructed as follows.
        //
        //   Let F1, ..., Fn be the formal parameter types of m, and let e1, ..., ek be the actual argument expressions
        //   of the invocation. Then:

        List<ResolvedType> Fs = formalParameterTypes(methodDeclaration);
        List<Expression> es = argumentExpressions;

        Optional<ConstraintFormulaSet> C = Optional.empty();

        //   - To test for applicability by strict invocation:

        if (!C.isPresent()) {
            C = testForApplicabilityByStrictInvocation(Fs, es, theta);
        }

        //   - To test for applicability by loose invocation:

        if (!C.isPresent()) {
            C = testForApplicabilityByLooseInvocation(Fs, es, theta);
        }

        //   - To test for applicability by variable arity invocation:

        if (!C.isPresent()) {
            C = testForApplicabilityByVariableArityInvocation(Fs, es, theta);
        }

        if (!C.isPresent()) {
            return Optional.empty();
        }

        // - C is reduced (§18.2) and the resulting bounds are incorporated with B1 to produce a new bound set, B2.

        BoundSet resultingBounds = C.get().reduce(typeSolver);
        BoundSet B2 = B1.incorporate(resultingBounds, typeSolver);

        // - Finally, the method m is applicable if B2 does not contain the bound false and resolution of all the
        //   inference variables in B2 succeeds (§18.4).

        if (B2.containsFalse()) {
            return Optional.empty();
        }

        Optional<InstantiationSet> instantiation = B2.performResolution(alphas, typeSolver);
        return instantiation;
    }

    /**
     * Determine whether a potentially applicable generic method m is applicable for a method invocation that
     * provides no explicit type arguments.
     */
    public boolean invocationApplicabilityInference(
            MethodCallExpr methodCallExpr, ResolvedMethodDeclaration methodDeclaration) {
        if (!methodCallExpr.getNameAsString().equals(methodDeclaration.getName())) {
            throw new IllegalArgumentException();
        }
        Optional<InstantiationSet> partial = instantiationInference(methodCallExpr, methodDeclaration);
        if (!partial.isPresent()) {
            return false;
        }
        int nActualParams = methodCallExpr.getArguments().size();
        int nFormalParams = methodDeclaration.getNumberOfParams();
        if (nActualParams != nFormalParams) {
            if (methodDeclaration.hasVariadicParameter()) {
                if (nActualParams < (nFormalParams - 1)) {
                    return false;
                }
            } else {
                return false;
            }
        }
        // MethodUsage methodUsage = instantiationSetToMethodUsage(methodDeclaration, partial.get());
        //        for (int i=0;i<nActualParams;i++) {
        //            int formalIndex = i >= nFormalParams ? nFormalParams - 1 : i;
        //            Type formalType = methodDeclaration.getParam(formalIndex).getType();
        //            Type actualType = JavaParserFacade.get(typeSolver).getType(methodCallExpr.getArgument(i));
        //            //if (!formalType.isAssignableBy(actualType)) {
        //            //    return false;
        //            //}
        //        }
        return true;
    }

    public BoundSet invocationTypeInferenceBoundsSetB3() {
        // Given a method invocation that provides no explicit type arguments, and a corresponding most specific
        // applicable generic method m, the process to infer the invocation type (§15.12.2.6) of the chosen method is
        // as follows:
        //
        // - Let θ be the substitution [P1:=α1, ..., Pp:=αp] defined in §18.5.1 to replace the type parameters of m with
        // inference variables.
        //
        // - Let B2 be the bound set produced by reduction in order to demonstrate that m is applicable in §18.5.1.
        // (While it was necessary in §18.5.1 to demonstrate that the inference variables in B2 could be resolved, in
        // order to establish applicability, the instantiations produced by this resolution step are not considered part
        // of B2.)
        //
        // - If the invocation is not a poly expression, let the bound set B3 be the same as B2.
        //
        //   If the invocation is a poly expression, let the bound set B3 be derived from B2 as follows. Let R be the
        //   return type of m, let T be the invocation's target type, and then:
        //
        //   - If unchecked conversion was necessary for the method to be applicable during constraint set reduction
        //     in §18.5.1, the constraint formula ‹|R| → T› is reduced and incorporated with B2.
        //
        //   - Otherwise, if R θ is a parameterized type, G<A1, ..., An>, and one of A1, ..., An is a wildcard, then,
        //     for fresh inference variables β1, ..., βn, the constraint formula ‹G<β1, ..., βn> → T› is reduced and
        //     incorporated, along with the bound G<β1, ..., βn> = capture(G<A1, ..., An>), with B2.
        //
        //   - Otherwise, if R θ is an inference variable α, and one of the following is true:
        //
        //     - T is a reference type, but is not a wildcard-parameterized type, and either i) B2 contains a bound of
        //       one of the forms α = S or S <: α, where S is a wildcard-parameterized type, or ii) B2 contains two
        //       bounds of the forms S1 <: α and S2 <: α, where S1 and S2 have supertypes that are two different
        //       parameterizations of the same generic class or interface.
        //
        //     - T is a parameterization of a generic class or interface, G, and B2 contains a bound of one of the
        //       forms α = S or S <: α, where there exists no type of the form G<...> that is a supertype of S, but the
        //       raw type |G<...>| is a supertype of S.
        //
        //     - T is a primitive type, and one of the primitive wrapper classes mentioned in §5.1.7 is an
        //       instantiation, upper bound, or lower bound for α in B2.
        //
        //     then α is resolved in B2, and where the capture of the resulting instantiation of α is U, the constraint
        //     formula ‹U → T› is reduced and incorporated with B2.
        //
        //   - Otherwise, the constraint formula ‹R θ → T› is reduced and incorporated with B2.
        throw new UnsupportedOperationException();
    }

    public void invocationTypeInference() {
        BoundSet B3 = invocationTypeInferenceBoundsSetB3();
        //
        // A set of constraint formulas, C, is constructed as follows.
        //
        //        Let e1, ..., ek be the actual argument expressions of the invocation. If m is applicable by strict or
        // loose invocation, let F1, ..., Fk be the formal parameter types of m; if m is applicable by variable arity
        // invocation, let F1, ..., Fk the first k variable arity parameter types of m (§15.12.2.4). Then:
        //
        // For all i (1 ≤ i ≤ k), if ei is not pertinent to applicability, C contains ‹ei → Fi θ›.
        //
        // For all i (1 ≤ i ≤ k), additional constraints may be included, depending on the form of ei:
        //
        // If ei is a LambdaExpression, C contains ‹LambdaExpression →throws Fi θ›.
        //
        // In addition, the lambda body is searched for additional constraints:
        //
        // For a block lambda body, the search is applied recursively to each result expression.
        //
        // For a poly class instance creation expression (§15.9) or a poly method invocation expression (§15.12), C
        // contains all the constraint formulas that would appear in the set C generated by §18.5.2 when inferring the
        // poly expression's invocation type.
        //
        // For a parenthesized expression, the search is applied recursively to the contained expression.
        //
        // For a conditional expression, the search is applied recursively to the second and third operands.
        //
        // For a lambda expression, the search is applied recursively to the lambda body.
        //
        // If ei is a MethodReference, C contains ‹MethodReference →throws Fi θ›.
        //
        // If ei is a poly class instance creation expression (§15.9) or a poly method invocation expression (§15.12), C
        // contains all the constraint formulas that would appear in the set C generated by §18.5.2 when inferring the
        // poly expression's invocation type.
        //
        // If ei is a parenthesized expression, these rules are applied recursively to the contained expression.
        //
        // If ei is a conditional expression, these rules are applied recursively to the second and third operands.
        //
        // While C is not empty, the following process is repeated, starting with the bound set B3 and accumulating new
        // bounds into a "current" bound set, ultimately producing a new bound set, B4:
        //
        // A subset of constraints is selected in C, satisfying the property that, for each constraint, no input
        // variable can influence an output variable of another constraint in C. The terms input variable and output
        // variable are defined below. An inference variable α can influence an inference variable β if α depends on the
        // resolution of β (§18.4), or vice versa; or if there exists a third inference variable γ such that α can
        // influence γ and γ can influence β.
        //
        // If this subset is empty, then there is a cycle (or cycles) in the graph of dependencies between constraints.
        // In this case, all constraints are considered that participate in a dependency cycle (or cycles) and do not
        // depend on any constraints outside of the cycle (or cycles). A single constraint is selected from the
        // considered constraints, as follows:
        //
        // If any of the considered constraints have the form ‹Expression → T›, then the selected constraint is the
        // considered constraint of this form that contains the expression to the left (§3.5) of the expression of every
        // other considered constraint of this form.
        //
        //        If no considered constraint has the form ‹Expression → T›, then the selected constraint is the
        // considered constraint that contains the expression to the left of the expression of every other considered
        // constraint.
        //
        //        The selected constraint(s) are removed from C.
        //
        //        The input variables α1, ..., αm of all the selected constraint(s) are resolved.
        //
        //        Where T1, ..., Tm are the instantiations of α1, ..., αm, the substitution [α1:=T1, ..., αm:=Tm] is
        // applied to every constraint.
        //
        //        The constraint(s) resulting from substitution are reduced and incorporated with the current bound set.
        //
        // Finally, if B4 does not contain the bound false, the inference variables in B4 are resolved.
        //
        // If resolution succeeds with instantiations T1, ..., Tp for inference variables α1, ..., αp, let θ' be the
        // substitution [P1:=T1, ..., Pp:=Tp]. Then:
        //
        // If unchecked conversion was necessary for the method to be applicable during constraint set reduction in
        // §18.5.1, then the parameter types of the invocation type of m are obtained by applying θ' to the parameter
        // types of m's type, and the return type and thrown types of the invocation type of m are given by the erasure
        // of the return type and thrown types of m's type.
        //
        // If unchecked conversion was not necessary for the method to be applicable, then the invocation type of m is
        // obtained by applying θ' to the type of m.
        //
        // If B4 contains the bound false, or if resolution fails, then a compile-time error occurs.
        //
        // Invocation type inference may require carefully sequencing the reduction of constraint formulas of the forms
        // ‹Expression → T›, ‹LambdaExpression →throws T›, and ‹MethodReference →throws T›. To facilitate this
        // sequencing, the input variables of these constraints are defined as follows:
        //
        // For ‹LambdaExpression → T›:
        //
        // If T is an inference variable, it is the (only) input variable.
        //
        //        If T is a functional interface type, and a function type can be derived from T (§15.27.3), then the
        // input variables include i) if the lambda expression is implicitly typed, the inference variables mentioned by
        // the function type's parameter types; and ii) if the function type's return type, R, is not void, then for
        // each result expression e in the lambda body (or for the body itself if it is an expression), the input
        // variables of ‹e → R›.
        //
        // Otherwise, there are no input variables.
        //
        // For ‹LambdaExpression →throws T›:
        //
        // If T is an inference variable, it is the (only) input variable.
        //
        //        If T is a functional interface type, and a function type can be derived, as described in §15.27.3, the
        // input variables include i) if the lambda expression is implicitly typed, the inference variables mentioned by
        // the function type's parameter types; and ii) the inference variables mentioned by the function type's return
        // type.
        //
        //        Otherwise, there are no input variables.
        //
        //        For ‹MethodReference → T›:
        //
        // If T is an inference variable, it is the (only) input variable.
        //
        //        If T is a functional interface type with a function type, and if the method reference is inexact
        // (§15.13.1), the input variables are the inference variables mentioned by the function type's parameter types.
        //
        // Otherwise, there are no input variables.
        //
        // For ‹MethodReference →throws T›:
        //
        // If T is an inference variable, it is the (only) input variable.
        //
        //        If T is a functional interface type with a function type, and if the method reference is inexact
        // (§15.13.1), the input variables are the inference variables mentioned by the function type's parameter types
        // and the function type's return type.
        //
        //        Otherwise, there are no input variables.
        //
        //        For ‹Expression → T›, if Expression is a parenthesized expression:
        //
        // Where the contained expression of Expression is Expression', the input variables are the input variables of
        // ‹Expression' → T›.
        //
        // For ‹ConditionalExpression → T›:
        //
        // Where the conditional expression has the form e1 ? e2 : e3, the input variables are the input variables of
        // ‹e2 → T› and ‹e3 → T›.
        //
        // For all other constraint formulas, there are no input variables.
        //
        // The output variables of these constraints are all inference variables mentioned by the type on the right-hand
        // side of the constraint, T, that are not input variables.

        throw new UnsupportedOperationException();
    }

    public void functionalInterfaceParameterizationInference(
            LambdaExpr lambdaExpr, ResolvedInterfaceDeclaration interfaceDeclaration) {
        // Where a lambda expression with explicit parameter types P1, ..., Pn targets a functional interface
        // type F<A1, ..., Am> with at least one wildcard type argument, then a parameterization of F may be derived
        // as the ground target type of the lambda expression as follows.

        int n = lambdaExpr.getParameters().size();

        if (interfaceDeclaration.getTypeParameters().isEmpty()) {
            throw new IllegalArgumentException("Functional Interface without type arguments");
        }

        // Let Q1, ..., Qk be the parameter types of the function type of the type F<α1, ..., αm>,
        // where α1, ..., αm are fresh inference variables.

        int k = interfaceDeclaration.getTypeParameters().size();
        List<InferenceVariable> alphas = InferenceVariable.instantiate(interfaceDeclaration.getTypeParameters());

        TypeInferenceCache.recordInferenceVariables(typeSolver, lambdaExpr, alphas);

        // If n ≠ k, no valid parameterization exists.

        if (n != k) {
            throw new IllegalArgumentException("No valida parameterization can exist has n=" + " and k=" + k);
        }

        // Otherwise, a set of constraint formulas is formed with, for
        // all i (1 ≤ i ≤ n), ‹Pi = Qi›. This constraint formula set is reduced to form the bound set B.

        ConstraintFormulaSet constraintFormulaSet = ConstraintFormulaSet.empty();
        for (int i = 0; i < n; i++) {
            throw new UnsupportedOperationException();
            // Type pi = JavaParserFacade.get(typeSolver).convertToUsage(lambdaExpr.getParameters().get(i).getType(),
            // lambdaExpr);
            // Type qi = JavaParserFacade.get(typeSolver).convertToUsage(interfaceDeclaration.getm.get(i).getType(),
            // lambdaExpr);
            // constraintFormulaSet = constraintFormulaSet.withConstraint(new TypeSameAsType(pi, qi));
        }
        BoundSet B = constraintFormulaSet.reduce(typeSolver);

        // If B contains the bound false, no valid parameterization exists. Otherwise, a new parameterization of the
        // functional interface type, F<A'1, ..., A'm>, is constructed as follows, for 1 ≤ i ≤ m:
        //
        // - If B contains an instantiation (§18.1.3) for αi, T, then A'i = T.
        //
        // - Otherwise, A'i = Ai.
        //
        // If F<A'1, ..., A'm> is not a well-formed type (that is, the type arguments are not within their bounds), or
        // if F<A'1, ..., A'm> is not a subtype of F<A1, ..., Am>, no valid parameterization exists. Otherwise, the
        // inferred parameterization is either F<A'1, ..., A'm>, if all the type arguments are types, or the
        // non-wildcard parameterization (§9.9) of F<A'1, ..., A'm>, if one or more type arguments are still wildcards.

        throw new UnsupportedOperationException();
    }

    /**
     * Return if m2 is more specific than m1
     * @param methodCall
     * @param m1
     * @param m2
     */
    public boolean moreSpecificMethodInference(
            MethodCallExpr methodCall, ResolvedMethodDeclaration m1, ResolvedMethodDeclaration m2) {
        // When testing that one applicable method is more specific than another (§15.12.2.5), where the second method
        // is generic, it is necessary to test whether some instantiation of the second method's type parameters can be
        // inferred to make the first method more specific than the second.

        if (!m2.isGeneric()) {
            throw new IllegalArgumentException("M2 is not generic (m2: " + m2 + ")");
        }

        // Let m1 be the first method and m2 be the second method. Where m2 has type parameters P1, ..., Pp,
        // let α1, ..., αp be inference variables, and let θ be the substitution [P1:=α1, ..., Pp:=αp].
        //
        // Let e1, ..., ek be the argument expressions of the corresponding invocation. Then:
        //
        // - If m1 and m2 are applicable by strict or loose invocation (§15.12.2.2, §15.12.2.3), then let S1, ..., Sk be
        // the formal parameter types of m1, and let T1, ..., Tk be the result of θ applied to the formal parameter
        // types of m2.
        //
        // - If m1 and m2 are applicable by variable arity invocation (§15.12.2.4), then let S1, ..., Sk be the first k
        // variable arity parameter types of m1, and let T1, ..., Tk be the result of θ applied to the first k variable
        // arity parameter types of m2.
        //
        // Note that no substitution is applied to S1, ..., Sk; even if m1 is generic, the type parameters of m1 are
        // treated as type variables, not inference variables.
        //
        // The process to determine if m1 is more specific than m2 is as follows:
        //
        // - First, an initial bound set, B, is constructed from the declared bounds of P1, ..., Pp, as specified in
        // §18.1.3.
        //
        // - Second, for all i (1 ≤ i ≤ k), a set of constraint formulas or bounds is generated.
        //
        //   If Ti is a proper type, the result is true if Si is more specific than Ti for ei (§15.12.2.5), and false
        // otherwise. (Note that Si is always a proper type.)
        //
        //   Otherwise, if Ti is not a functional interface type, the constraint formula ‹Si <: Ti› is generated.
        //
        //   Otherwise, Ti is a parameterization of a functional interface, I. It must be determined whether Si
        // satisfies the following five conditions:
        //
        //   1. Si is a functional interface type.
        //
        //   2. Si is not a superinterface of I, nor a parameterization of a superinterface of I.
        //
        //   3. Si is not a subinterface of I, nor a parameterization of a subinterface of I.
        //
        //   4. If Si is an intersection type, at least one element of the intersection is not a superinterface of I,
        // nor a parameterization of a superinterface of I.
        //
        //   5. If Si is an intersection type, no element of the intersection is a subinterface of I, nor a
        // parameterization of a subinterface of I.
        //
        //   If all five conditions are true, then the following constraint formulas or bounds are generated (where U1
        // ... Uk and R1 are the parameter types and return type of the function type of the capture of Si, and V1 ...
        // Vk and R2 are the parameter types and return type of the function type of Ti):
        //
        //   - If ei is an explicitly typed lambda expression:
        //
        //     - For all j (1 ≤ j ≤ k), ‹Uj = Vj›.
        //
        //     - If R2 is void, true.
        //
        //     - Otherwise, if R1 and R2 are functional interface types, and neither interface is a subinterface of the
        // other, and ei has at least one result expression, then these rules are applied recursively to R1 and R2, for
        // each result expression in ei.
        //
        //     - Otherwise, if R1 is a primitive type and R2 is not, and ei has at least one result expression, and each
        // result expression of ei is a standalone expression (§15.2) of a primitive type, true.
        //
        //     - Otherwise, if R2 is a primitive type and R1 is not, and ei has at least one result expression, and each
        // result expression of ei is either a standalone expression of a reference type or a poly expression, true.
        //
        //     - Otherwise, ‹R1 <: R2›.
        //
        //   - If ei is an exact method reference:
        //
        //     - For all j (1 ≤ j ≤ k), ‹Uj = Vj›.
        //
        //     - If R2 is void, true.
        //
        //     - Otherwise, if R1 is a primitive type and R2 is not, and the compile-time declaration for ei has a
        // primitive return type, true.
        //
        //     - Otherwise if R2 is a primitive type and R1 is not, and the compile-time declaration for ei has a
        // reference return type, true.
        //
        //     - Otherwise, ‹R1 <: R2›.
        //
        //   - If ei is a parenthesized expression, these rules are applied recursively to the contained expression.
        //
        //   - If ei is a conditional expression, these rules are applied recursively to each of the second and third
        // operands.
        //
        //   - Otherwise, false.
        //
        //   If the five constraints on Si are not satisfied, the constraint formula ‹Si <: Ti› is generated instead.
        //
        // - Third, if m2 is applicable by variable arity invocation and has k+1 parameters, then where Sk+1 is the
        // k+1'th variable arity parameter type of m1 and Tk+1 is the result of θ applied to the k+1'th variable arity
        // parameter type of m2, the constraint ‹Sk+1 <: Tk+1› is generated.
        //
        // - Fourth, the generated bounds and constraint formulas are reduced and incorporated with B to produce a bound
        // set B'.
        //
        //   If B' does not contain the bound false, and resolution of all the inference variables in B' succeeds, then
        // m1 is more specific than m2.
        //
        //   Otherwise, m1 is not more specific than m2.

        throw new UnsupportedOperationException();
    }

    ///
    /// Private static methods
    ///

    private static MethodUsage instantiationSetToMethodUsage(
            ResolvedMethodDeclaration methodDeclaration, InstantiationSet instantiationSet) {
        if (instantiationSet.isEmpty()) {
            return new MethodUsage(methodDeclaration);
        }
        List<ResolvedType> paramTypes = new LinkedList<>();
        for (int i = 0; i < methodDeclaration.getNumberOfParams(); i++) {
            paramTypes.add(instantiationSet.apply(methodDeclaration.getParam(i).getType()));
        }
        ResolvedType returnType = instantiationSet.apply(methodDeclaration.getReturnType());
        return new MethodUsage(methodDeclaration, paramTypes, returnType);
    }

    ///
    /// Private instance methods
    ///

    /**
     * When inference begins, a bound set is typically generated from a list of type parameter declarations P1, ..., Pp
     * and associated inference variables α1, ..., αp
     *
     * @param typeParameterDeclarations
     * @param inferenceVariables
     * @return
     */
    private BoundSet boundSetup(
            List<ResolvedTypeParameterDeclaration> typeParameterDeclarations,
            List<InferenceVariable> inferenceVariables) {
        if (typeParameterDeclarations.size() != inferenceVariables.size()) {
            throw new IllegalArgumentException();
        }

        // When inference begins, a bound set is typically generated from a list of
        // type parameter declarations P1, ..., Pp and associated inference variables α1, ..., αp.
        // Such a bound set is constructed as follows. For each l (1 ≤ l ≤ p):

        BoundSet boundSet = BoundSet.empty();

        for (int l = 0; l < typeParameterDeclarations.size(); l++) {
            ResolvedTypeParameterDeclaration Pl = typeParameterDeclarations.get(l);
            InferenceVariable alphaL = inferenceVariables.get(l);

            // - If Pl has no TypeBound, the bound αl <: Object appears in the set.

            if (Pl.getBounds().isEmpty()) {
                boundSet = boundSet.withBound(new SubtypeOfBound(alphaL, object()));
            } else {

                // - Otherwise, for each type T delimited by & in the TypeBound, the bound αl <: T[P1:=α1, ..., Pp:=αp]
                // appears
                // in the set; if this results in no proper upper bounds for αl (only dependencies), then the
                // bound αl <: Object also appears in the set.

                for (ResolvedTypeParameterDeclaration.Bound bound : Pl.getBounds()) {
                    ResolvedType T = bound.getType();
                    Substitution substitution = Substitution.empty();
                    for (int j = 0; j < typeParameterDeclarations.size(); j++) {
                        substitution =
                                substitution.withPair(typeParameterDeclarations.get(j), inferenceVariables.get(j));
                    }
                    ResolvedType TWithSubstitutions = substitution.apply(T);

                    boundSet = boundSet.withBound(new SubtypeOfBound(alphaL, TWithSubstitutions));

                    if (boundSet.getProperUpperBoundsFor(alphaL).isEmpty()) {
                        boundSet = boundSet.withBound(new SubtypeOfBound(alphaL, object()));
                    }
                }
            }
        }

        return boundSet;
    }

    private boolean appearInThrowsClause(
            ResolvedTypeParameterDeclaration p, ResolvedMethodLikeDeclaration methodDeclaration) {
        for (ResolvedType thrownType : methodDeclaration.getSpecifiedExceptions()) {
            if (thrownType.isTypeVariable()
                    && thrownType.asTypeVariable().asTypeParameter().equals(p)) {
                return true;
            }
        }
        return false;
    }

    private List<ResolvedType> formalParameterTypes(ResolvedMethodDeclaration methodDeclaration) {
        List<ResolvedType> types = new LinkedList<>();
        for (int i = 0; i < methodDeclaration.getNumberOfParams(); i++) {
            types.add(methodDeclaration.getParam(i).getType());
        }
        return types;
    }

    private boolean isImplicitlyTyped(LambdaExpr lambdaExpr) {
        return lambdaExpr.getParameters().stream().anyMatch(p -> p.getType().isUnknownType());
    }

    private boolean isInexact(MethodReferenceExpr methodReferenceExpr) {
        throw new UnsupportedOperationException();
    }

    private boolean isPertinentToApplicability(Expression argument) {
        // An argument expression is considered pertinent to applicability for a potentially applicable method m
        // unless it has one of the following forms:
        //
        // - An implicitly typed lambda expression (§15.27.1).

        if (argument.isLambdaExpr()) {
            LambdaExpr lambdaExpr = (LambdaExpr) argument;
            if (isImplicitlyTyped(lambdaExpr)) {
                return false;
            }
        }

        // - An inexact method reference expression (§15.13.1).

        if (argument.isMethodReferenceExpr()) {
            MethodReferenceExpr methodReferenceExpr = (MethodReferenceExpr) argument;
            if (isInexact(methodReferenceExpr)) {
                return false;
            }
        }

        // - If m is a generic method and the method invocation does not provide explicit type arguments, an
        //   explicitly typed lambda expression or an exact method reference expression for which the
        //   corresponding target type (as derived from the signature of m) is a type parameter of m.

        if (argument.isLambdaExpr()) {
            throw new UnsupportedOperationException();
        }

        if (argument.isMethodReferenceExpr()) {
            throw new UnsupportedOperationException();
        }

        // - An explicitly typed lambda expression whose body is an expression that is not pertinent to applicability.

        if (argument.isLambdaExpr()) {
            throw new UnsupportedOperationException();
        }

        // - An explicitly typed lambda expression whose body is a block, where at least one result expression is not
        //   pertinent to applicability.

        if (argument.isLambdaExpr()) {
            throw new UnsupportedOperationException();
        }

        // - A parenthesized expression (§15.8.5) whose contained expression is not pertinent to applicability.

        if (argument.isEnclosedExpr()) {
            EnclosedExpr enclosedExpr = (EnclosedExpr) argument;
            return isPertinentToApplicability(enclosedExpr.getInner());
        }

        // - A conditional expression (§15.25) whose second or third operand is not pertinent to applicability.

        if (argument.isConditionalExpr()) {
            ConditionalExpr conditionalExpr = (ConditionalExpr) argument;
            return isPertinentToApplicability(conditionalExpr.getThenExpr())
                    && isPertinentToApplicability(conditionalExpr.getElseExpr());
        }

        return true;
    }

    private Optional<ConstraintFormulaSet> testForApplicabilityByStrictInvocation(
            List<ResolvedType> Fs, List<Expression> es, Substitution theta) {
        int n = Fs.size();
        int k = es.size();

        // If k ≠ n, or if there exists an i (1 ≤ i ≤ n) such that ei is pertinent to applicability (§15.12.2.2)
        // and either:
        // i) ei is a standalone expression of a primitive type but Fi is a reference type, or
        // ii) Fi is a primitive type but ei is not a standalone expression of a primitive type;
        if (k != n) {
            return Optional.empty();
        }
        for (int i = 0; i < n; i++) {
            Expression ei = es.get(i);
            ResolvedType fi = Fs.get(i);
            if (isPertinentToApplicability(ei)) {
                if (ei.isStandaloneExpression()
                        && JavaParserFacade.get(typeSolver).getType(ei).isPrimitive()
                        && fi.isReferenceType()) {
                    return Optional.empty();
                }
                if (fi.isPrimitive()
                        && (!ei.isStandaloneExpression()
                                || !JavaParserFacade.get(typeSolver).getType(ei).isPrimitive())) {
                    return Optional.empty();
                }
            }
        }
        // then the method is not applicable and there is no need to proceed with inference.
        //
        // Otherwise, C includes, for all i (1 ≤ i ≤ k) where ei is pertinent to applicability, ‹ei → Fi θ›.

        return Optional.of(constraintSetFromArgumentsSubstitution(Fs, es, theta, k));
    }

    private ResolvedType typeWithSubstitution(ResolvedType originalType, Substitution substitution) {
        return substitution.apply(originalType);
    }

    private Optional<ConstraintFormulaSet> testForApplicabilityByLooseInvocation(
            List<ResolvedType> Fs, List<Expression> es, Substitution theta) {
        int n = Fs.size();
        int k = es.size();

        // If k ≠ n, the method is not applicable and there is no need to proceed with inference.

        if (k != n) {
            return Optional.empty();
        }

        // Otherwise, C includes, for all i (1 ≤ i ≤ k) where ei is pertinent to applicability, ‹ei → Fi θ›.
        return Optional.of(constraintSetFromArgumentsSubstitution(Fs, es, theta, k));
    }

    private ConstraintFormulaSet constraintSetFromArgumentsSubstitution(
            List<ResolvedType> Fs, List<Expression> es, Substitution theta, int k) {
        ConstraintFormulaSet constraintFormulaSet = ConstraintFormulaSet.empty();
        for (int i = 0; i < k; i++) {
            Expression ei = es.get(i);
            ResolvedType fi = Fs.get(i);
            ResolvedType fiTheta = typeWithSubstitution(fi, theta);
            constraintFormulaSet =
                    constraintFormulaSet.withConstraint(new ExpressionCompatibleWithType(typeSolver, ei, fiTheta));
        }
        return constraintFormulaSet;
    }

    private Optional<ConstraintFormulaSet> testForApplicabilityByVariableArityInvocation(
            List<ResolvedType> Fs, List<Expression> es, Substitution theta) {
        int k = es.size();

        // Let F'1, ..., F'k be the first k variable arity parameter types of m (§15.12.2.4). C includes,
        // for all i (1 ≤ i ≤ k) where ei is pertinent to applicability, ‹ei → F'i θ›.

        List<ResolvedType> FsFirst = new LinkedList<>();
        for (int i = 0; i < k; i++) {
            ResolvedType FFirstI = i < Fs.size() ? Fs.get(i) : Fs.get(Fs.size() - 1);
            FsFirst.add(FFirstI);
        }

        return Optional.of(constraintSetFromArgumentsSubstitution(FsFirst, es, theta, k));
    }
}
