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

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.CastExpr;
import com.github.javaparser.ast.expr.CharLiteralExpr;
import com.github.javaparser.ast.expr.EnclosedExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.IntegerLiteralExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.UnaryExpr;
import com.github.javaparser.ast.type.PrimitiveType;
import com.github.javaparser.ast.type.Type;
import com.github.javaparser.ast.visitor.GenericVisitorWithDefaults;
import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.declarations.ResolvedValueDeclaration;
import com.github.javaparser.resolution.model.SymbolReference;
import com.github.javaparser.resolution.types.ResolvedPrimitiveType;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.symbolsolver.javaparsermodel.JavaParserFacade;
import com.github.javaparser.symbolsolver.javaparsermodel.declarations.JavaParserFieldDeclaration;
import com.github.javaparser.symbolsolver.javaparsermodel.declarations.JavaParserVariableDeclaration;
import java.util.Optional;

/**
 * Computes the value of a constant expression (JLS 15.29) of type int, short, byte or char.
 * <p>
 * It gives no value for an expression that is not constant, and for what it does not know:
 * <ul>
 *     <li>the constants of the other types, and what is computed from them;</li>
 *     <li>the constant variables that are not declared in the sources, as {@code Integer.MAX_VALUE}.</li>
 * </ul>
 */
public class IntegralConstantEvaluator extends GenericVisitorWithDefaults<Optional<Integer>, Void> {

    private final TypeSolver typeSolver;

    /**
     * @param typeSolver used to find the declaration of the variables, may be null: no variable has a value then
     */
    public IntegralConstantEvaluator(TypeSolver typeSolver) {
        this.typeSolver = typeSolver;
    }

    Optional<Integer> evaluate(Expression expression) {
        return expression.accept(this, null);
    }

    @Override
    public Optional<Integer> defaultAction(Node n, Void arg) {
        return Optional.empty();
    }

    @Override
    public Optional<Integer> defaultAction(NodeList n, Void arg) {
        return Optional.empty();
    }

    @Override
    public Optional<Integer> visit(IntegerLiteralExpr n, Void arg) {
        Number value = n.asNumber();
        // 2147483648, the operand of the unary minus in -2147483648, is not an int
        return value instanceof Integer ? Optional.of((Integer) value) : Optional.empty();
    }

    @Override
    public Optional<Integer> visit(CharLiteralExpr n, Void arg) {
        return Optional.of((int) n.asChar());
    }

    @Override
    public Optional<Integer> visit(EnclosedExpr n, Void arg) {
        return evaluate(n.getInner());
    }

    @Override
    public Optional<Integer> visit(CastExpr n, Void arg) {
        return evaluate(n.getExpression()).flatMap(value -> convert(value, n.getType()));
    }

    @Override
    public Optional<Integer> visit(UnaryExpr n, Void arg) {
        Optional<Integer> operand = evaluate(n.getExpression());
        switch (n.getOperator()) {
            case PLUS:
                return operand;
            case MINUS:
                return operand.map(value -> -value);
            case BITWISE_COMPLEMENT:
                return operand.map(value -> ~value);
            default:
                return Optional.empty();
        }
    }

    @Override
    public Optional<Integer> visit(BinaryExpr n, Void arg) {
        Optional<Integer> left = evaluate(n.getLeft());
        Optional<Integer> right = evaluate(n.getRight());
        if (!left.isPresent() || !right.isPresent()) {
            return Optional.empty();
        }
        return apply(n.getOperator(), left.get(), right.get());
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
                // a division by zero is not a constant expression: it completes abruptly
                return right == 0 ? Optional.empty() : Optional.of(left / right);
            case REMAINDER:
                return right == 0 ? Optional.empty() : Optional.of(left % right);
            case BINARY_AND:
                return Optional.of(left & right);
            case BINARY_OR:
                return Optional.of(left | right);
            case XOR:
                return Optional.of(left ^ right);
            case LEFT_SHIFT:
                return Optional.of(left << right);
            case SIGNED_RIGHT_SHIFT:
                return Optional.of(left >> right);
            case UNSIGNED_RIGHT_SHIFT:
                return Optional.of(left >>> right);
            default:
                return Optional.empty();
        }
    }

    @Override
    public Optional<Integer> visit(NameExpr n, Void arg) {
        if (typeSolver == null) {
            return Optional.empty();
        }
        return valueOfConstantVariable(JavaParserFacade.get(typeSolver).solve(n));
    }

    @Override
    public Optional<Integer> visit(FieldAccessExpr n, Void arg) {
        if (typeSolver == null) {
            return Optional.empty();
        }
        return valueOfConstantVariable(JavaParserFacade.get(typeSolver).solve(n));
    }

    /**
     * JLS 4.12.4: a constant variable is a final variable of primitive type or type String that is initialized with
     * a constant expression.
     */
    private Optional<Integer> valueOfConstantVariable(SymbolReference<? extends ResolvedValueDeclaration> variable) {
        if (!variable.isSolved()) {
            return Optional.empty();
        }
        ResolvedValueDeclaration declaration = variable.getCorrespondingDeclaration();
        if (declaration instanceof JavaParserFieldDeclaration) {
            JavaParserFieldDeclaration field = (JavaParserFieldDeclaration) declaration;
            return valueOfInitializer(
                    field.getVariableDeclarator(), field.getWrappedNode().isFinal());
        }
        if (declaration instanceof JavaParserVariableDeclaration) {
            JavaParserVariableDeclaration localVariable = (JavaParserVariableDeclaration) declaration;
            return valueOfInitializer(
                    localVariable.getVariableDeclarator(),
                    localVariable.getWrappedNode().isFinal());
        }
        return Optional.empty();
    }

    private Optional<Integer> valueOfInitializer(VariableDeclarator variable, boolean isFinal) {
        if (!isFinal || !variable.getInitializer().isPresent()) {
            return Optional.empty();
        }
        return evaluate(variable.getInitializer().get()).flatMap(value -> convert(value, variable.getType()));
    }

    /**
     * The value converted to a type, if the type is int, short, byte or char.
     */
    private static Optional<Integer> convert(int value, Type type) {
        if (!type.isPrimitiveType()) {
            return Optional.empty();
        }
        PrimitiveType.Primitive primitive = type.asPrimitiveType().getType();
        switch (primitive) {
            case INT:
                return Optional.of(value);
            case SHORT:
                return Optional.of((int) (short) value);
            case BYTE:
                return Optional.of((int) (byte) value);
            case CHAR:
                return Optional.of((int) (char) value);
            default:
                return Optional.empty();
        }
    }

    /**
     * @param type byte, short or char
     * @return true if the expression is a constant expression of type int whose value is representable in the type
     *     (JLS §5.2)
     */
    public boolean isIntConstantRepresentableIn(
            ResolvedType typeOfExpression, Expression expression, ResolvedPrimitiveType type) {
        if (!ResolvedPrimitiveType.INT.equals(typeOfExpression)) {
            return false;
        }
        Optional<Integer> value = evaluate(expression);
        return value.isPresent() && isRepresentableIn(value.get(), type);
    }

    private static boolean isRepresentableIn(int value, ResolvedPrimitiveType type) {
        switch (type) {
            case BYTE:
                return Byte.MIN_VALUE <= value && value <= Byte.MAX_VALUE;
            case SHORT:
                return Short.MIN_VALUE <= value && value <= Short.MAX_VALUE;
            case CHAR:
                return Character.MIN_VALUE <= value && value <= Character.MAX_VALUE;
            default:
                return false;
        }
    }
}
