/*
 * Copyright (C) 2013-2026 The JavaParser Team.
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

package com.github.javaparser.symbolsolver.resolution.promotion;

import com.github.javaparser.ast.expr.ConditionalExpr;
import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.promotion.ConditionalExprHandler;
import com.github.javaparser.resolution.types.ResolvedPrimitiveType;
import com.github.javaparser.resolution.types.ResolvedType;

/*
 * The conditional operator has three operand expressions.
 * ? appears between the first and second expressions,
 * and : appears between the second and third expressions.
 * There are three kinds of conditional expressions, classified according to the second and third operand expressions: boolean conditional expressions, numeric conditional expressions, and reference conditional expressions.
 * The classification rules are as follows:
 * 1/ If both the second and the third operand expressions are boolean expressions, the conditional expression is a boolean conditional expression.
 * 2/ If both the second and the third operand expressions are numeric expressions, the conditional expression is a numeric conditional expression.
 * 3/ Otherwise, the conditional expression is a reference conditional expression
 */
public class ConditionalExprResolver {
    private static final ResolvedPrimitiveType TYPE_BOOLEAN = ResolvedPrimitiveType.BOOLEAN;

    public static ConditionalExprHandler getConditionExprHandler(ResolvedType thenExpr, ResolvedType elseExpr) {
        return getConditionExprHandler(thenExpr, elseExpr, null);
    }

    /**
     * @param typeSolver used to compute the type of reference conditional expressions, may be null
     */
    public static ConditionalExprHandler getConditionExprHandler(
            ResolvedType thenExpr, ResolvedType elseExpr, TypeSolver typeSolver) {
        return getConditionExprHandler(null, thenExpr, elseExpr, typeSolver);
    }

    /**
     * @param conditional the conditional expression, used to know if an operand of a numeric conditional
     *                    expression is a constant expression. It may be null: no operand is taken as a constant
     * @param typeSolver  used to compute the type of reference conditional expressions, may be null
     */
    public static ConditionalExprHandler getConditionExprHandler(
            ConditionalExpr conditional, ResolvedType thenOperand, ResolvedType elseOperand, TypeSolver typeSolver) {
        ResolvedType thenExpr = boundOfLambdaParameter(thenOperand);
        ResolvedType elseExpr = boundOfLambdaParameter(elseOperand);
        // boolean conditional expressions
        if (isBoolean(thenExpr) && isBoolean(elseExpr)) {
            return new BooleanConditionalExprHandler(thenExpr, elseExpr);
            // numeric conditional expressions
        }
        if (thenExpr.isNumericType() && elseExpr.isNumericType()) {
            return new NumericConditionalExprHandler(conditional, thenExpr, elseExpr, typeSolver);
        }
        // reference conditional expressions
        return new ReferenceConditionalExprHandler(thenExpr, elseExpr, typeSolver);
    }

    /** Whether the type is boolean or Boolean: that a boolean can be assigned to it is not enough (JLS 15.25). */
    private static boolean isBoolean(ResolvedType type) {
        return type.equals(TYPE_BOOLEAN)
                || (type.isReferenceType() && type.asReferenceType().isUnboxableTo(TYPE_BOOLEAN));
    }

    /** The type of an implicitly typed lambda parameter is represented by a constraint around its bound. */
    private static ResolvedType boundOfLambdaParameter(ResolvedType operand) {
        return operand.isConstraint() ? operand.asConstraintType().getBound() : operand;
    }
}
