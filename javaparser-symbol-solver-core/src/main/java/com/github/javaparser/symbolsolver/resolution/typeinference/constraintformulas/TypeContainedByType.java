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

import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.symbolsolver.resolution.typeinference.BoundSet;
import com.github.javaparser.symbolsolver.resolution.typeinference.ConstraintFormula;
import com.github.javaparser.symbolsolver.resolution.typeinference.TypeHelper;

/**
 * A type argument S is contained by a type argument T
 *
 * @author Federico Tomassetti
 */
public class TypeContainedByType extends ConstraintFormula {
    private ResolvedType S;
    private ResolvedType T;
    private TypeSolver typeSolver;

    public TypeContainedByType(TypeSolver typeSolver, ResolvedType S, ResolvedType T) {
        this.typeSolver = typeSolver;
        this.S = S;
        this.T = T;
    }

    @Override
    public ReductionResult reduce(BoundSet currentBoundSet) {
        // A constraint formula of the form ‹S <= T›, where S and T are type arguments (§4.5.1), is reduced as follows:
        //
        // - If T is a type:
        if (!T.isWildcard()) {
            //   - If S is a type, the constraint reduces to ‹S = T›.
            //
            //   - If S is a wildcard, the constraint reduces to false.
            if (S.isWildcard()) {
                return ReductionResult.falseResult();
            }
            return ReductionResult.oneConstraint(new TypeSameAsType(typeSolver, S, T));
        }

        // - If T is a wildcard of the form ?, the constraint reduces to true.
        if (!T.asWildcard().isBounded()) {
            return ReductionResult.trueResult();
        }

        ResolvedType boundOfT = T.asWildcard().getBoundedType();

        // - If T is a wildcard of the form ? extends T':
        if (T.asWildcard().isExtends()) {
            //   - If S is a type, the constraint reduces to ‹S <: T'›.
            //
            //   - If S is a wildcard of the form ?, the constraint reduces to ‹Object <: T'›.
            //
            //   - If S is a wildcard of the form ? extends S', the constraint reduces to ‹S' <: T'›.
            //
            //   - If S is a wildcard of the form ? super S', the constraint reduces to ‹Object = T'›.
            if (!S.isWildcard()) {
                return ReductionResult.oneConstraint(new TypeSubtypeOfType(typeSolver, S, boundOfT));
            }
            ResolvedType upperBoundOfS = TypeHelper.upperBoundOfWildcard(S.asWildcard(), typeSolver);
            return ReductionResult.oneConstraint(
                    S.asWildcard().isSuper()
                            ? new TypeSameAsType(typeSolver, upperBoundOfS, boundOfT)
                            : new TypeSubtypeOfType(typeSolver, upperBoundOfS, boundOfT));
        }

        // - If T is a wildcard of the form ? super T':
        //
        //   - If S is a type, the constraint reduces to ‹T' <: S›.
        //
        //   - If S is a wildcard of the form ? super S', the constraint reduces to ‹T' <: S'›.
        //
        //   - Otherwise, the constraint reduces to false.
        if (!S.isWildcard()) {
            return ReductionResult.oneConstraint(new TypeSubtypeOfType(typeSolver, boundOfT, S));
        }
        return S.asWildcard().isSuper()
                ? ReductionResult.oneConstraint(new TypeSubtypeOfType(
                        typeSolver, boundOfT, S.asWildcard().getBoundedType()))
                : ReductionResult.falseResult();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;

        TypeContainedByType that = (TypeContainedByType) o;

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
        return "TypeContainedByType{" + "S=" + S + ", T=" + T + '}';
    }
}
