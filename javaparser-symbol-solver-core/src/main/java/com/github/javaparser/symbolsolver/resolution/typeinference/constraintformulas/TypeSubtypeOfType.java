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

package com.github.javaparser.symbolsolver.resolution.typeinference.constraintformulas;

import static com.github.javaparser.symbolsolver.resolution.typeinference.TypeHelper.isProperType;

import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.declarations.ResolvedTypeParameterDeclaration;
import com.github.javaparser.resolution.types.ResolvedIntersectionType;
import com.github.javaparser.resolution.types.ResolvedReferenceType;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.symbolsolver.resolution.typeinference.BoundSet;
import com.github.javaparser.symbolsolver.resolution.typeinference.ConstraintFormula;
import com.github.javaparser.symbolsolver.resolution.typeinference.TypeHelper;
import com.github.javaparser.symbolsolver.resolution.typeinference.bounds.SubtypeOfBound;
import java.util.LinkedList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * A reference type S is a subtype of a reference type T
 *
 * @author Federico Tomassetti
 */
public class TypeSubtypeOfType extends ConstraintFormula {
    private ResolvedType S;
    private ResolvedType T;
    private TypeSolver typeSolver;

    public TypeSubtypeOfType(TypeSolver typeSolver, ResolvedType S, ResolvedType T) {
        this.typeSolver = typeSolver;
        this.S = S;
        this.T = T;
    }

    @Override
    public ReductionResult reduce(BoundSet currentBoundSet) {
        // A wildcard stands for the type variable that capture conversion would give (§5.1.10). It can be the
        // lower bound of an inference variable; as a subtype of another type it is known by its upper bound.
        if (S.isWildcard()) {
            return T.isInferenceVariable()
                    ? ReductionResult.oneBound(new SubtypeOfBound(S, T))
                    : ReductionResult.oneConstraint(new TypeSubtypeOfType(
                            typeSolver, TypeHelper.upperBoundOfWildcard(S.asWildcard(), typeSolver), T));
        }

        // A constraint formula of the form ‹S <: T› is reduced as follows:
        //
        // - If S and T are proper types, the constraint reduces to true if S is a subtype of T (§4.10), and false
        // otherwise.
        if (isProperType(S) && isProperType(T)) {
            return ReductionResult.of(TypeHelper.isSubtype(S, T));
        }

        // - Otherwise, if S is the null type, the constraint reduces to true.
        if (S.isNull()) {
            return ReductionResult.trueResult();
        }

        // - Otherwise, if T is the null type, the constraint reduces to false.
        if (T.isNull()) {
            return ReductionResult.falseResult();
        }

        // - Otherwise, if S is an inference variable, α, the constraint reduces to the bound α <: T.
        // - Otherwise, if T is an inference variable, α, the constraint reduces to the bound S <: α.
        if (S.isInferenceVariable() || T.isInferenceVariable()) {
            return ReductionResult.oneBound(new SubtypeOfBound(S, T));
        }

        // - Otherwise, the constraint is reduced according to the form of T:
        //
        //   - If T is a parameterized class or interface type, or an inner class type of a parameterized class or
        // interface type (directly or indirectly), let A1, ..., An be the type arguments of T. Among the supertypes of
        // S, a corresponding class or interface type is identified, with type arguments B1, ..., Bn. If no such type
        // exists, the constraint reduces to false. Otherwise, the constraint reduces to the following new constraints:
        // for all i (1 ≤ i ≤ n), ‹Bi <= Ai›.
        //
        //   - If T is any other class or interface type, then the constraint reduces to true if T is among the
        // supertypes of S, and false otherwise.
        if (T.isReferenceType()) {
            if (T.asReferenceType().isJavaLangObject()) {
                // every reference type is a subtype of Object, also the interfaces, that have no superclass
                return ReductionResult.of(!S.isPrimitive() && !S.isVoid());
            }
            Optional<ResolvedReferenceType> supertypeOfS =
                    TypeHelper.findSupertype(S, T.asReferenceType().getQualifiedName());
            if (!supertypeOfS.isPresent()) {
                return ReductionResult.falseResult();
            }
            if (supertypeOfS.get().isRawType() || T.asReferenceType().isRawType()) {
                // S is a subtype of T, by an unchecked conversion (§5.1.9) if T is not a raw type
                return ReductionResult.trueResult();
            }
            List<ResolvedType> As = T.asReferenceType().typeParametersValues();
            List<ResolvedType> Bs = supertypeOfS.get().typeParametersValues();
            List<ConstraintFormula> constraints = new LinkedList<>();
            for (int i = 0; i < As.size(); i++) {
                constraints.add(new TypeContainedByType(typeSolver, Bs.get(i), As.get(i)));
            }
            return ReductionResult.withConstraints(constraints);
        }

        //   - If T is an array type, T'[], then among the supertypes of S that are array types, a most specific type is
        // identified, S'[] (this may be S itself). If no such array type exists, the constraint reduces to false.
        // Otherwise:
        //
        //     - If neither S' nor T' is a primitive type, the constraint reduces to ‹S' <: T'›.
        //
        //     - Otherwise, the constraint reduces to true if S' and T' are the same primitive type, and false
        // otherwise.
        if (T.isArray()) {
            // a type variable has the array types of its bounds as supertypes: the capture of ? extends T[]
            ResolvedType arrayS = S.isTypeVariable()
                    ? S.asTypeParameter().getBounds().stream()
                            .filter(ResolvedTypeParameterDeclaration.Bound::isExtends)
                            .map(ResolvedTypeParameterDeclaration.Bound::getType)
                            .filter(ResolvedType::isArray)
                            .findFirst()
                            .orElse(S)
                    : S;
            if (!arrayS.isArray()) {
                return ReductionResult.falseResult();
            }
            ResolvedType componentOfS = arrayS.asArrayType().getComponentType();
            ResolvedType componentOfT = T.asArrayType().getComponentType();
            if (componentOfS.isPrimitive() || componentOfT.isPrimitive()) {
                return ReductionResult.of(componentOfS.equals(componentOfT));
            }
            return ReductionResult.oneConstraint(new TypeSubtypeOfType(typeSolver, componentOfS, componentOfT));
        }

        //   - If T is a type variable, there are three cases:
        if (T.isTypeVariable()) {
            //     - If S is an intersection type of which T is an element, the constraint reduces to true.
            if (S instanceof ResolvedIntersectionType) {
                return ReductionResult.of(
                        ((ResolvedIntersectionType) S).getElements().contains(T));
            }
            //     - Otherwise, if T has a lower bound, B, the constraint reduces to ‹S <: B›.
            if (T.asTypeVariable().asTypeParameter().hasLowerBound()) {
                return ReductionResult.oneConstraint(new TypeSubtypeOfType(
                        typeSolver, S, T.asTypeVariable().asTypeParameter().getLowerBound()));
            }
            //     - Otherwise, the constraint reduces to false.
            return ReductionResult.falseResult();
        }

        // A wildcard stands for the type variable that capture conversion would give: its lower bound is the bound
        // of a wildcard ? super B
        if (T.isWildcard()) {
            return T.asWildcard().isSuper()
                    ? ReductionResult.oneConstraint(
                            new TypeSubtypeOfType(typeSolver, S, T.asWildcard().getBoundedType()))
                    : ReductionResult.falseResult();
        }

        //   - If T is an intersection type, I1 & ... & In, the constraint reduces to the following new constraints: for
        // all i (1 ≤ i ≤ n), ‹S <: Ii›.
        if (T instanceof ResolvedIntersectionType) {
            return ReductionResult.withConstraints(((ResolvedIntersectionType) T)
                    .getElements().stream()
                            .map(element -> new TypeSubtypeOfType(typeSolver, S, element))
                            .collect(Collectors.toList()));
        }

        return ReductionResult.falseResult();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;

        TypeSubtypeOfType that = (TypeSubtypeOfType) o;

        if (!S.equals(that.S)) return false;
        return T.equals(that.T);
    }

    @Override
    public int hashCode() {
        int result = S.hashCode();
        result = 31 * result + T.hashCode();
        return result;
    }

    @Override
    public String toString() {
        return "TypeSubtypeOfType{" + "S=" + S + ", T=" + T + '}';
    }
}
