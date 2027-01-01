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

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.expr.LambdaExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.stmt.CatchClause;
import com.github.javaparser.ast.stmt.ThrowStmt;
import com.github.javaparser.ast.stmt.TryStmt;
import com.github.javaparser.resolution.MethodUsage;
import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.declarations.ResolvedConstructorDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedMethodDeclaration;
import com.github.javaparser.resolution.model.SymbolReference;
import com.github.javaparser.resolution.model.typesystem.ReferenceTypeImpl;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.resolution.types.ResolvedUnionType;
import com.github.javaparser.symbolsolver.javaparsermodel.JavaParserFacade;
import com.github.javaparser.symbolsolver.javaparsermodel.TargetType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The checked exception types that the body of a lambda can throw, or that the method of a method reference
 * declares (JLS §11.2, §18.2.5).
 */
final class ThrownExceptions {
    private final TypeSolver typeSolver;
    private final JavaParserFacade facade;

    ThrownExceptions(TypeSolver typeSolver) {
        this.typeSolver = typeSolver;
        this.facade = JavaParserFacade.get(typeSolver);
    }

    /**
     * The exceptions of the methods and of the constructors that the body invokes and of its throw statements,
     * without those that a try statement of the body catches. The lambdas and the classes declared in the body are
     * not part of it.
     */
    List<ResolvedType> of(LambdaExpr lambda) {
        List<ResolvedType> thrown = new ArrayList<>();
        for (Node node : lambda.getBody().findAll(Node.class, node -> isInBodyOf(lambda, node))) {
            thrownBy(node).stream()
                    .filter(this::isChecked)
                    .filter(type -> !isCaught(type, node, lambda))
                    .forEach(thrown::add);
        }
        return thrown;
    }

    /**
     * The exceptions that the method denoted by the reference declares.
     *
     * @param parameterTypes the types of the parameters of the function type
     * @return empty for a constructor reference: its constructor is not searched
     */
    List<ResolvedType> of(MethodReferenceExpr reference, List<ResolvedType> parameterTypes) {
        if (reference.isConstructorReference()) {
            return Collections.emptyList();
        }
        return facade
                .findMethodUsage(reference, parameterTypes)
                .map(MethodUsage::exceptionTypes)
                .orElse(Collections.emptyList())
                .stream()
                .filter(this::isChecked)
                .collect(Collectors.toList());
    }

    private static boolean isInBodyOf(LambdaExpr lambda, Node node) {
        return node.findAncestor(
                        ancestor -> ancestor instanceof LambdaExpr || ancestor instanceof BodyDeclaration, Node.class)
                .filter(lambda::equals)
                .isPresent();
    }

    private List<ResolvedType> thrownBy(Node node) {
        if (node instanceof ThrowStmt) {
            return Collections.singletonList(facade.getType(((ThrowStmt) node).getExpression()));
        }
        if (node instanceof MethodCallExpr) {
            MethodCallExpr call = (MethodCallExpr) node;
            SymbolReference<ResolvedMethodDeclaration> method = facade.solve(call, false);
            if (!method.isSolved()) {
                return Collections.emptyList();
            }
            TargetType targetType = new TargetType(facade);
            return method.getCorrespondingDeclaration().getSpecifiedExceptions().stream()
                    .map(type -> targetType.asMemberOfReceiver(type, method.getCorrespondingDeclaration(), call))
                    .collect(Collectors.toList());
        }
        if (node instanceof ObjectCreationExpr) {
            SymbolReference<ResolvedConstructorDeclaration> constructor = facade.solve((ObjectCreationExpr) node);
            return constructor.isSolved()
                    ? constructor.getCorrespondingDeclaration().getSpecifiedExceptions()
                    : Collections.emptyList();
        }
        return Collections.emptyList();
    }

    /** An exception type is checked unless it is a subtype of RuntimeException or of Error (JLS §11.1.1). */
    private boolean isChecked(ResolvedType type) {
        return !TypeHelper.isSubtype(type, typeOf(RuntimeException.class))
                && !TypeHelper.isSubtype(type, typeOf(Error.class));
    }

    private ResolvedType typeOf(Class<?> exceptionClass) {
        return new ReferenceTypeImpl(typeSolver.solveType(exceptionClass.getCanonicalName()));
    }

    /** Whether a try statement of the body, with the node in its block, has a catch clause for the type. */
    private boolean isCaught(ResolvedType thrown, Node node, LambdaExpr lambda) {
        Optional<TryStmt> tryStatement = node.findAncestor(TryStmt.class);
        while (tryStatement.isPresent() && isInBodyOf(lambda, tryStatement.get())) {
            TryStmt statement = tryStatement.get();
            boolean isInTryBlock = statement.getTryBlock().isAncestorOf(node);
            if (isInTryBlock && statement.getCatchClauses().stream().anyMatch(clause -> catches(clause, thrown))) {
                return true;
            }
            tryStatement = statement.findAncestor(TryStmt.class);
        }
        return false;
    }

    private boolean catches(CatchClause clause, ResolvedType thrown) {
        ResolvedType caught = facade.convertToUsage(clause.getParameter().getType());
        List<ResolvedType> alternatives =
                caught.isUnionType() ? ((ResolvedUnionType) caught).getElements() : Collections.singletonList(caught);
        return alternatives.stream().anyMatch(alternative -> TypeHelper.isSubtype(thrown, alternative));
    }
}
