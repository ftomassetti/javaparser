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

import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.LambdaExpr;
import com.github.javaparser.resolution.MethodUsage;
import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.declarations.ResolvedReferenceTypeDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedTypeParameterDeclaration;
import com.github.javaparser.resolution.logic.FunctionalInterfaceLogic;
import com.github.javaparser.resolution.model.SymbolReference;
import com.github.javaparser.resolution.model.typesystem.LazyType;
import com.github.javaparser.resolution.model.typesystem.ReferenceTypeImpl;
import com.github.javaparser.resolution.types.*;
import com.github.javaparser.symbolsolver.javaparsermodel.JavaParserFacade;
import com.github.javaparser.utils.Pair;
import java.util.*;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The term "type" is used loosely in this chapter to include type-like syntax that contains inference variables.
 *
 * Assertions that involve inference
 * variables are assertions about every proper type that can be produced by replacing each inference variable with
 * a proper type.
 *
 * @author Federico Tomassetti
 */
public class TypeHelper {

    /**
     * The term proper type excludes such "types" that mention inference variables.
     */
    public static boolean isProperType(ResolvedType type) {
        return usedInferenceVariables(type).isEmpty();
    }

    /** Whether the type mentions a type variable or an inference variable. */
    public static boolean mentionsTypeVariables(ResolvedType type) {
        boolean[] found = new boolean[1];
        replaceVariables(type, variable -> {
            found[0] = true;
            return variable;
        });
        return found[0];
    }

    /** The type that a lazy type stands for: the reduction of the constraints looks at the classes of the types. */
    private static ResolvedType concrete(ResolvedType type) {
        return type instanceof LazyType ? ((LazyType) type).getType() : type;
    }

    /**
     * Rebuilds a type, replacing the type variables and the inference variables it mentions by what the function
     * gives for them. The function returns the variable itself to leave it as it is.
     */
    public static ResolvedType replaceVariables(ResolvedType type, UnaryOperator<ResolvedType> replacement) {
        if (type instanceof LazyType) {
            return replaceVariables(((LazyType) type).getType(), replacement);
        }
        if (type.isInferenceVariable() || type.isTypeVariable()) {
            return concrete(replacement.apply(type));
        }
        if (type.isArray()) {
            return new ResolvedArrayType(replaceVariables(type.asArrayType().getComponentType(), replacement));
        }
        if (type.isWildcard()) {
            ResolvedWildcard wildcard = type.asWildcard();
            if (!wildcard.isBounded()) {
                return wildcard;
            }
            ResolvedType bound = replaceVariables(wildcard.getBoundedType(), replacement);
            return wildcard.isExtends() ? ResolvedWildcard.extendsBound(bound) : ResolvedWildcard.superBound(bound);
        }
        if (type instanceof ResolvedIntersectionType) {
            return new ResolvedIntersectionType(((ResolvedIntersectionType) type)
                    .getElements().stream()
                            .map(element -> replaceVariables(element, replacement))
                            .collect(Collectors.toList()));
        }
        if (type.isReferenceType()) {
            return type.asReferenceType()
                    .transformTypeParameters(typeArgument -> replaceVariables(typeArgument, replacement));
        }
        return type;
    }

    /**
     * Among the supertypes of the type, itself included, the parameterization of the generic class or interface
     * with the given qualified name (JLS §4.10.2). A wildcard stands for the type variable that capture conversion
     * would give, whose supertypes are those of its upper bound.
     */
    public static Optional<ResolvedReferenceType> findSupertype(ResolvedType type, String qualifiedName) {
        if (type.isTypeVariable()) {
            return findSupertypeAmong(
                    type.asTypeParameter().getBounds().stream()
                            .filter(ResolvedTypeParameterDeclaration.Bound::isExtends)
                            .map(ResolvedTypeParameterDeclaration.Bound::getType),
                    qualifiedName);
        }
        if (type.isWildcard()) {
            return type.asWildcard().isExtends()
                    ? findSupertype(type.asWildcard().getBoundedType(), qualifiedName)
                    : Optional.empty();
        }
        if (type instanceof ResolvedIntersectionType) {
            return findSupertypeAmong(((ResolvedIntersectionType) type).getElements().stream(), qualifiedName);
        }
        if (!type.isReferenceType()) {
            return Optional.empty();
        }
        ResolvedReferenceType referenceType = type.asReferenceType();
        if (referenceType.getQualifiedName().equals(qualifiedName)) {
            return Optional.of(referenceType);
        }
        // the supertypes of a raw type are raw types
        return referenceType.getAllAncestors().stream()
                .filter(ancestor -> ancestor.getQualifiedName().equals(qualifiedName))
                .map(ancestor ->
                        referenceType.isRawType() ? ancestor.toRawType().asReferenceType() : ancestor)
                .findFirst();
    }

    private static Optional<ResolvedReferenceType> findSupertypeAmong(
            Stream<ResolvedType> types, String qualifiedName) {
        return types.map(type -> findSupertype(type, qualifiedName))
                .filter(Optional::isPresent)
                .map(Optional::get)
                .findFirst();
    }

    /**
     * Whether the proper type S is a subtype of the proper type T (JLS §4.10). Type variables are dealt with here:
     * a type variable is a subtype of itself and of the supertypes of its bounds, and only a type variable or the
     * null type can be a subtype of a type variable, unless it is a captured one with a lower bound: the subtypes of
     * that bound are its subtypes too (JLS §4.10.2). The other types are left to
     * {@link ResolvedType#isAssignableBy(ResolvedType)}.
     */
    public static boolean isSubtype(ResolvedType s, ResolvedType t) {
        if (s instanceof LazyType || t instanceof LazyType) {
            return isSubtype(concrete(s), concrete(t));
        }
        if (s.isNull() || s.equals(t)) {
            return true;
        }
        boolean areArraysOfReferences = s.isArray()
                && t.isArray()
                && !s.asArrayType().getComponentType().isPrimitive()
                && !t.asArrayType().getComponentType().isPrimitive();
        if (areArraysOfReferences) {
            // S[] is a subtype of T[] when S is a subtype of T (JLS §4.10.3)
            return isSubtype(s.asArrayType().getComponentType(), t.asArrayType().getComponentType());
        }
        if (t instanceof ResolvedIntersectionType) {
            return ((ResolvedIntersectionType) t).getElements().stream().allMatch(element -> isSubtype(s, element));
        }
        if (s instanceof ResolvedIntersectionType) {
            return ((ResolvedIntersectionType) s).getElements().stream().anyMatch(element -> isSubtype(element, t));
        }
        // a type variable has a lower bound when it comes from the capture of ? super B
        if (t.isTypeVariable()
                && t.asTypeParameter().hasLowerBound()
                && isSubtype(s, t.asTypeParameter().getLowerBound())) {
            return true;
        }
        if (s.isTypeVariable()) {
            boolean isObject = t.isReferenceType() && t.asReferenceType().isJavaLangObject();
            return isObject
                    || s.asTypeParameter().getBounds().stream()
                            .anyMatch(bound -> bound.isExtends() && isSubtype(bound.getType(), t));
        }
        if (t.isTypeVariable()) {
            return false;
        }
        boolean isParameterized = t.isReferenceType()
                && !t.asReferenceType().typeParametersValues().isEmpty()
                && !t.asReferenceType().isRawType();
        Optional<ResolvedReferenceType> supertypeOfS =
                isParameterized ? findSupertype(s, t.asReferenceType().getQualifiedName()) : Optional.empty();
        if (supertypeOfS.isPresent() && !supertypeOfS.get().isRawType()) {
            // by the type arguments, with the bounds of the type variables: Class<T> is a subtype of
            // Class<? extends B> when T extends B
            List<ResolvedType> As = t.asReferenceType().typeParametersValues();
            List<ResolvedType> Bs = supertypeOfS.get().typeParametersValues();
            List<ResolvedTypeParameterDeclaration> typeParameters = supertypeOfS
                    .get()
                    .getTypeDeclaration()
                    .map(ResolvedReferenceTypeDeclaration::getTypeParameters)
                    .orElse(Collections.emptyList());
            for (int i = 0; i < As.size() && i < Bs.size(); i++) {
                Optional<ResolvedTypeParameterDeclaration> typeParameter =
                        i < typeParameters.size() ? Optional.of(typeParameters.get(i)) : Optional.empty();
                if (!isContainedBy(Bs.get(i), As.get(i), typeParameter)) {
                    return false;
                }
            }
            return true;
        }
        return t.isAssignableBy(s);
    }

    /**
     * Whether the type argument S is contained by the type argument T, both proper (JLS §4.5.1).
     *
     * @param typeParameter the type parameter they are arguments of: an unbounded wildcard stands for the types
     *     within the bound of the type parameter, as for javac
     */
    private static boolean isContainedBy(
            ResolvedType s, ResolvedType t, Optional<ResolvedTypeParameterDeclaration> typeParameter) {
        if (s instanceof LazyType || t instanceof LazyType) {
            return isContainedBy(concrete(s), concrete(t), typeParameter);
        }
        if (!t.isWildcard()) {
            return !s.isWildcard() && (s.equals(t) || (isSubtype(s, t) && isSubtype(t, s)));
        }
        ResolvedWildcard wildcardT = t.asWildcard();
        if (!wildcardT.isBounded()) {
            return true;
        }
        ResolvedType boundOfT = wildcardT.getBoundedType();
        if (!s.isWildcard()) {
            return wildcardT.isExtends() ? isSubtype(s, boundOfT) : isSubtype(boundOfT, s);
        }
        ResolvedWildcard wildcardS = s.asWildcard();
        if (!wildcardS.isBounded()) {
            return wildcardT.isExtends()
                    && ((boundOfT.isReferenceType()
                                    && boundOfT.asReferenceType().isJavaLangObject())
                            || typeParameter
                                    .filter(parameter -> parameter.getBounds().stream()
                                            .anyMatch(bound ->
                                                    isSubtype(bound.getType().erasure(), boundOfT)))
                                    .isPresent());
        }
        if (wildcardT.isExtends()) {
            return wildcardS.isExtends() && isSubtype(wildcardS.getBoundedType(), boundOfT);
        }
        return wildcardS.isSuper() && isSubtype(boundOfT, wildcardS.getBoundedType());
    }

    /**
     * Whether a value of the proper type S can be passed where the proper type T is expected, in a loose invocation
     * context (JLS §5.3): by an identity conversion, a widening primitive conversion, a widening reference
     * conversion, a boxing conversion followed by a widening reference conversion, or an unboxing conversion
     * followed by a widening primitive conversion.
     */
    public static boolean isCompatibleInALooseInvocationContext(TypeSolver typeSolver, ResolvedType s, ResolvedType t) {
        if (s.isNull()) {
            return !t.isPrimitive();
        }
        if (s.isPrimitive()) {
            return t.isPrimitive() ? t.isAssignableBy(s) : isSubtype(toBoxedType(s.asPrimitive(), typeSolver), t);
        }
        if (t.isPrimitive()) {
            return s.isReferenceType()
                    && s.asReferenceType()
                            .toUnboxedType()
                            .map(t::isAssignableBy)
                            .orElse(false);
        }
        return isSubtype(s, t);
    }

    public static boolean isCompatibleInALooseInvocationContext(
            TypeSolver typeSolver, Expression expression, ResolvedType t) {
        return isCompatibleInALooseInvocationContext(
                typeSolver, JavaParserFacade.get(typeSolver).getType(expression), t);
    }

    /** The upper bound of the type variable that capture conversion gives for the wildcard (JLS §5.1.10). */
    public static ResolvedType upperBoundOfWildcard(ResolvedWildcard wildcard, TypeSolver typeSolver) {
        return wildcard.isExtends()
                ? wildcard.getBoundedType()
                : new ReferenceTypeImpl(typeSolver.getSolvedJavaLangObject());
    }

    // get the resolved boxed type of the specified primitive type
    public static ResolvedType toBoxedType(ResolvedPrimitiveType primitiveType, TypeSolver typeSolver) {
        SymbolReference<ResolvedReferenceTypeDeclaration> typeDeclaration =
                typeSolver.tryToSolveType(primitiveType.getBoxTypeQName());
        return new ReferenceTypeImpl(typeDeclaration.getCorrespondingDeclaration());
    }

    /** Whether the type is one of the type parameters, or mentions one of them. */
    public static boolean mentionsAny(ResolvedType type, List<ResolvedTypeParameterDeclaration> typeParameters) {
        List<ResolvedTypeParameterDeclaration> mentioned = new ArrayList<>();
        replaceVariables(type, variable -> {
            if (variable.isTypeVariable() && typeParameters.contains(variable.asTypeParameter())) {
                mentioned.add(variable.asTypeParameter());
            }
            return variable;
        });
        return !mentioned.isEmpty();
    }

    public static Set<InferenceVariable> usedInferenceVariables(ResolvedType type) {
        Set<InferenceVariable> variables = new LinkedHashSet<>();
        replaceVariables(type, variable -> {
            if (variable.isInferenceVariable()) {
                variables.add((InferenceVariable) variable);
            }
            return variable;
        });
        return variables;
    }

    /**
     * See JLS 4.10.4. Least Upper Bound.
     * The least upper bound, or "lub", of a set of reference types is a shared supertype that is more specific than
     * any other shared supertype (that is, no other shared supertype is a subtype of the least upper bound).
     */
    public static ResolvedType leastUpperBound(Set<ResolvedType> types) {
        LeastUpperBoundLogic logic = LeastUpperBoundLogic.of();
        return logic.lub(types);
    }

    /**
     * See JLS 4.10.4. Least Upper Bound.
     * Unlike {@link #leastUpperBound(Set)}, java.lang.Object is solved with the type solver and taken into account
     * as a supertype of interfaces.
     */
    public static ResolvedType leastUpperBound(Set<ResolvedType> types, TypeSolver typeSolver) {
        return LeastUpperBoundLogic.of(typeSolver).lub(types);
    }

    /**
     * See JLS 15.27.3. Type of a Lambda Expression
     * @return
     */
    public static Pair<ResolvedType, Boolean> groundTargetTypeOfLambda(
            LambdaExpr lambdaExpr, ResolvedType T, TypeSolver typeSolver) {
        // The ground target type is derived from T as follows:
        //
        boolean used18_5_3 = false;

        boolean wildcardParameterized =
                T.asReferenceType().typeParametersValues().stream().anyMatch(tp -> tp.isWildcard());
        if (wildcardParameterized) {
            // - If T is a wildcard-parameterized functional interface type and the lambda expression is explicitly
            // typed,
            //   then the ground target type is inferred as described in §18.5.3.

            if (lambdaExpr.isExplicitlyTyped()) {
                used18_5_3 = true;
                throw new UnsupportedOperationException();
            }
            return new Pair<>(nonWildcardParameterizationOf(T.asReferenceType(), typeSolver), used18_5_3);
        }

        // - Otherwise, the ground target type is T.
        return new Pair<>(T, used18_5_3);
    }

    /**
     * See JLS 9.9
     */
    private static ResolvedReferenceType nonWildcardParameterizationOf(
            ResolvedReferenceType originalType, TypeSolver typeSolver) {
        ResolvedReferenceTypeDeclaration originalTypeDeclaration = originalType
                .getTypeDeclaration()
                .orElseThrow(() -> new RuntimeException("TypeDeclaration unexpectedly empty."));

        List<ResolvedType> TIs = new LinkedList<>();
        List<ResolvedType> AIs = originalType.typeParametersValues();
        List<ResolvedTypeParameterDeclaration> TPs = originalTypeDeclaration.getTypeParameters();

        // Let P1...Pn be the type parameters of I with corresponding bounds B1...Bn. For all i (1 ≤ i ≤ n),
        // Ti is derived according to the form of Ai:

        ResolvedReferenceType object = new ReferenceTypeImpl(typeSolver.getSolvedJavaLangObject());

        for (int i = 0; i < AIs.size(); i++) {
            ResolvedType Ai = AIs.get(i);
            ResolvedType Ti = null;

            // - If Ai is a type, then Ti = Ai.

            if (!Ai.isWildcard()) {
                Ti = Ai;
            }

            // - If Ai is a wildcard, and the corresponding type parameter's bound, Bi, mentions one of P1...Pn, then
            //   Ti is undefined and there is no function type.

            if (Ti == null && Ai.isWildcard() && Ai.asWildcard().mention(originalTypeDeclaration.getTypeParameters())) {
                throw new IllegalArgumentException();
            }

            // - Otherwise:

            if (Ti == null) {

                ResolvedType Bi = TPs.get(i).hasLowerBound() ? TPs.get(i).getLowerBound() : object;

                //   - If Ai is an unbound wildcard ?, then Ti = Bi.

                if (Ai.isWildcard() && !Ai.asWildcard().isBounded()) {
                    Ti = Bi;
                }

                //   - If Ai is a upper-bounded wildcard ? extends Ui, then Ti = glb(Ui, Bi) (§5.1.10).

                else if (Ai.isWildcard() && Ai.asWildcard().isUpperBounded()) {
                    ResolvedType Ui = Ai.asWildcard().getBoundedType();
                    Ti = glb(new LinkedHashSet<>(Arrays.asList(Ui, Bi)));
                }

                //   - If Ai is a lower-bounded wildcard ? super Li, then Ti = Li.

                else if (Ai.isWildcard() && Ai.asWildcard().isLowerBounded()) {
                    Ti = Ai.asWildcard().getBoundedType();
                } else {
                    throw new RuntimeException("This should not happen");
                }
            }

            TIs.add(Ti);
        }

        return new ReferenceTypeImpl(originalTypeDeclaration, TIs);
    }

    public static MethodType getFunctionType(ResolvedType type) {
        Optional<MethodUsage> mu = FunctionalInterfaceLogic.getFunctionalMethod(type);
        if (mu.isPresent()) {
            return MethodType.fromMethodUsage(mu.get());
        }
        throw new IllegalArgumentException();
    }

    /**
     * See JLS 5.1.10. Capture Conversion. A type that is a supertype of another one adds nothing to the
     * intersection and is left out.
     */
    public static ResolvedType glb(Set<ResolvedType> types) {
        if (types.isEmpty()) {
            throw new IllegalArgumentException();
        }
        List<ResolvedType> minimalTypes = types.stream()
                .filter(type -> types.stream().noneMatch(other -> isProperSubtype(other, type)))
                .collect(Collectors.toList());
        if (minimalTypes.isEmpty()) {
            return types.iterator().next();
        }
        return minimalTypes.size() == 1 ? minimalTypes.get(0) : new ResolvedIntersectionType(minimalTypes);
    }

    private static boolean isProperSubtype(ResolvedType s, ResolvedType t) {
        return !s.equals(t) && isProperType(s) && isProperType(t) && isSubtype(s, t) && !isSubtype(t, s);
    }
}
