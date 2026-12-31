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

import com.github.javaparser.resolution.TypeSolver;
import java.util.LinkedList;
import java.util.List;

/**
 * @author Federico Tomassetti
 */
public class ConstraintFormulaSet {
    private List<ConstraintFormula> constraintFormulas;

    public ConstraintFormulaSet withConstraint(ConstraintFormula constraintFormula) {
        ConstraintFormulaSet newInstance = new ConstraintFormulaSet();
        newInstance.constraintFormulas.addAll(this.constraintFormulas);
        newInstance.constraintFormulas.add(constraintFormula);
        return newInstance;
    }

    private static final ConstraintFormulaSet EMPTY = new ConstraintFormulaSet();

    public static ConstraintFormulaSet empty() {
        return EMPTY;
    }

    private ConstraintFormulaSet() {
        constraintFormulas = new LinkedList<>();
    }

    /**
     * Reduces the constraint formulas to bounds (JLS §18.2) and incorporates the bounds (JLS §18.3).
     */
    public BoundSet reduce(TypeSolver typeSolver) {
        BoundSet boundSet = BoundSet.empty();
        for (Bound bound : boundsOf(constraintFormulas)) {
            boundSet = boundSet.withBound(bound);
        }
        return BoundSet.empty().incorporate(boundSet, typeSolver);
    }

    /** The bounds that the constraint formulas reduce to, not incorporated. */
    static List<Bound> boundsOf(List<ConstraintFormula> constraintFormulas) {
        List<ConstraintFormula> constraints = new LinkedList<>(constraintFormulas);
        List<Bound> bounds = new LinkedList<>();
        while (!constraints.isEmpty()) {
            ConstraintFormula.ReductionResult reductionResult =
                    constraints.remove(0).reduce(BoundSet.empty());
            constraints.addAll(reductionResult.getConstraintFormulas());
            bounds.addAll(reductionResult.getBoundSet().getBounds());
        }
        return bounds;
    }

    public boolean isEmpty() {
        return constraintFormulas.isEmpty();
    }
}
