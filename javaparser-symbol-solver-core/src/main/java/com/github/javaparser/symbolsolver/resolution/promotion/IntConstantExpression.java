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

import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.CharLiteralExpr;
import com.github.javaparser.ast.expr.EnclosedExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.IntegerLiteralExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.UnaryExpr;
import com.github.javaparser.resolution.declarations.ResolvedValueDeclaration;
import com.github.javaparser.resolution.model.SymbolReference;
import com.github.javaparser.resolution.types.ResolvedPrimitiveType;
import com.github.javaparser.symbolsolver.javaparsermodel.JavaParserFacade;
import com.github.javaparser.symbolsolver.javaparsermodel.declarations.JavaParserFieldDeclaration;
import com.github.javaparser.symbolsolver.javaparsermodel.declarations.JavaParserVariableDeclaration;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

/**
 * Computes the value of a constant expression of type int (JLS 15.29).
 * <p>
 * Limitations: an expression with a cast, a comparison, a conditional, or a constant of a class that is not available
 * as source code is taken for one that is not constant.
 */
public class IntConstantExpression {

    private final JavaParserFacade facade;
    /** A constant that depends on itself is not constant. */
    private final Set<VariableDeclarator> variablesInProgress = new HashSet<>();

    public IntConstantExpression(JavaParserFacade facade) {
        this.facade = facade;
    }

    /** Whether the expression is constant and its value can be represented in byte, short or char. */
    public boolean isRepresentableIn(ResolvedPrimitiveType type, Expression expression) {
        return valueOf(expression).filter(value -> value == narrow(value, type)).isPresent();
    }

    private static int narrow(int value, ResolvedPrimitiveType type) {
        switch (type) {
            case BYTE:
                return (byte) value;
            case SHORT:
                return (short) value;
            case CHAR:
                return (char) value;
            default:
                throw new IllegalArgumentException(type.describe());
        }
    }

    /** @return the value of the expression, or empty when it is not constant */
    public Optional<Integer> valueOf(Expression expression) {
        if (expression instanceof EnclosedExpr) {
            return valueOf(((EnclosedExpr) expression).getInner());
        }
        if (expression instanceof IntegerLiteralExpr) {
            return Optional.of(((IntegerLiteralExpr) expression).asNumber().intValue());
        }
        if (expression instanceof CharLiteralExpr) {
            return Optional.of((int) ((CharLiteralExpr) expression).asChar());
        }
        if (expression instanceof UnaryExpr) {
            UnaryExpr unary = (UnaryExpr) expression;
            return valueOf(unary.getExpression()).flatMap(operand -> apply(unary.getOperator(), operand));
        }
        if (expression instanceof BinaryExpr) {
            BinaryExpr binary = (BinaryExpr) expression;
            return valueOf(binary.getLeft()).flatMap(left -> valueOf(binary.getRight())
                    .flatMap(right -> apply(binary.getOperator(), left, right)));
        }
        if (expression instanceof NameExpr || expression instanceof FieldAccessExpr) {
            return constantVariable(expression).flatMap(this::valueOfInitializer);
        }
        return Optional.empty();
    }

    private Optional<Integer> valueOfInitializer(VariableDeclarator variable) {
        if (!variable.getInitializer().isPresent() || !variablesInProgress.add(variable)) {
            return Optional.empty();
        }
        try {
            return valueOf(variable.getInitializer().get());
        } finally {
            variablesInProgress.remove(variable);
        }
    }

    /** The variable that the name denotes, if it is final and of a primitive type (JLS 4.12.4). */
    private Optional<VariableDeclarator> constantVariable(Expression name) {
        SymbolReference<? extends ResolvedValueDeclaration> reference =
                name instanceof NameExpr ? facade.solve((NameExpr) name) : facade.solve((FieldAccessExpr) name);
        if (!reference.isSolved()) {
            return Optional.empty();
        }
        ResolvedValueDeclaration declaration = reference.getCorrespondingDeclaration();
        if (declaration instanceof JavaParserFieldDeclaration) {
            JavaParserFieldDeclaration field = (JavaParserFieldDeclaration) declaration;
            FieldDeclaration node = field.getWrappedNode();
            boolean isFinal = node.isFinal() || field.declaringType().isInterface();
            return Optional.of(field.getVariableDeclarator())
                    .filter(variable -> isFinal && variable.getType().isPrimitiveType());
        }
        if (declaration instanceof JavaParserVariableDeclaration) {
            JavaParserVariableDeclaration local = (JavaParserVariableDeclaration) declaration;
            return Optional.of(local.getVariableDeclarator())
                    .filter(variable -> local.getWrappedNode().isFinal()
                            && variable.getType().isPrimitiveType());
        }
        return Optional.empty();
    }

    private static Optional<Integer> apply(UnaryExpr.Operator operator, int operand) {
        switch (operator) {
            case PLUS:
                return Optional.of(operand);
            case MINUS:
                return Optional.of(-operand);
            case BITWISE_COMPLEMENT:
                return Optional.of(~operand);
            default:
                return Optional.empty();
        }
    }

    private static Optional<Integer> apply(BinaryExpr.Operator operator, int left, int right) {
        switch (operator) {
            case PLUS:
                return Optional.of(left + right);
            case MINUS:
                return Optional.of(left - right);
            case MULTIPLY:
                return Optional.of(left * right);
            case DIVIDE:
                return right == 0 ? Optional.empty() : Optional.of(left / right);
            case REMAINDER:
                return right == 0 ? Optional.empty() : Optional.of(left % right);
            case LEFT_SHIFT:
                return Optional.of(left << right);
            case SIGNED_RIGHT_SHIFT:
                return Optional.of(left >> right);
            case UNSIGNED_RIGHT_SHIFT:
                return Optional.of(left >>> right);
            case BINARY_AND:
                return Optional.of(left & right);
            case BINARY_OR:
                return Optional.of(left | right);
            case XOR:
                return Optional.of(left ^ right);
            default:
                return Optional.empty();
        }
    }
}
