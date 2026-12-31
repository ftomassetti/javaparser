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

package com.github.javaparser.symbolsolver.javaparsermodel;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithName;
import com.github.javaparser.ast.stmt.ExplicitConstructorInvocationStmt;
import com.github.javaparser.resolution.declarations.ResolvedConstructorDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedMethodDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedReferenceTypeDeclaration;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Access control (JLS §6.6): where a declaration can be used.
 */
public final class AccessControl {

    private static final String UNNAMED_PACKAGE = "";

    private AccessControl() {}

    /**
     * @param invocation the expression, the statement or the constructor reference that invokes one of the
     *     constructors
     */
    public static List<ResolvedConstructorDeclaration> accessibleConstructors(
            List<ResolvedConstructorDeclaration> constructors, Node invocation) {
        return constructors.stream()
                .filter(constructor -> isAccessible(constructor, invocation))
                .collect(Collectors.toList());
    }

    /**
     * Whether the method can be invoked from the given place (JLS §6.6.1).
     * <ul>
     * <li>A method of an interface is accessible unless it is private.</li>
     * <li>A protected method is taken as accessible: the rule of JLS §6.6.2.1 on the type of the expression it is
     * invoked on is not checked.</li>
     * </ul>
     */
    public static boolean isAccessible(ResolvedMethodDeclaration method, Node invocation) {
        ResolvedReferenceTypeDeclaration declaringType = method.declaringType();
        switch (method.accessSpecifier()) {
            case PUBLIC:
            case PROTECTED:
                return true;
            case PRIVATE:
                return outermostType(declaringType).equals(outermostType(invocation));
            default:
                return declaringType.isInterface() || isInSamePackage(declaringType, invocation);
        }
    }

    private static boolean isAccessible(ResolvedConstructorDeclaration constructor, Node invocation) {
        ResolvedReferenceTypeDeclaration declaringType = constructor.declaringType();
        switch (constructor.accessSpecifier()) {
            case PUBLIC:
                return true;
            case PRIVATE:
                return outermostType(declaringType).equals(outermostType(invocation));
            case PROTECTED:
                return isInSamePackage(declaringType, invocation) || isInvokedAsSuperclassConstructor(invocation);
            default:
                return isInSamePackage(declaringType, invocation);
        }
    }

    /**
     * A protected constructor is accessible outside its package only by {@code super(...)} and by the creation of an
     * instance of an anonymous class (JLS §6.6.2.2).
     */
    private static boolean isInvokedAsSuperclassConstructor(Node invocation) {
        return invocation instanceof ExplicitConstructorInvocationStmt
                || (invocation instanceof ObjectCreationExpr
                        && ((ObjectCreationExpr) invocation)
                                .getAnonymousClassBody()
                                .isPresent());
    }

    private static boolean isInSamePackage(ResolvedReferenceTypeDeclaration type, Node node) {
        String packageOfNode = node.findCompilationUnit()
                .flatMap(CompilationUnit::getPackageDeclaration)
                .map(NodeWithName::getNameAsString)
                .orElse(UNNAMED_PACKAGE);
        return packageOfNode.equals(type.getPackageName());
    }

    private static Optional<String> outermostType(ResolvedReferenceTypeDeclaration type) {
        Optional<Node> ast = type.toAst();
        if (ast.isPresent()) {
            return outermostType(ast.get());
        }
        Optional<ResolvedReferenceTypeDeclaration> container = type.containerType();
        return container.isPresent() ? outermostType(container.get()) : Optional.of(type.getQualifiedName());
    }

    /** Compared by name: the solver can parse again a file that is already parsed. */
    private static Optional<String> outermostType(Node node) {
        if (node instanceof TypeDeclaration && ((TypeDeclaration<?>) node).isTopLevelType()) {
            return ((TypeDeclaration<?>) node).getFullyQualifiedName();
        }
        return node.getParentNode().flatMap(AccessControl::outermostType);
    }
}
