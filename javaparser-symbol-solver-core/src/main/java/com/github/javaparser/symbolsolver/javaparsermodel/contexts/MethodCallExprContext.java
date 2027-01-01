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

package com.github.javaparser.symbolsolver.javaparsermodel.contexts;

import static com.github.javaparser.resolution.Navigator.demandParentNode;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.EnumConstantDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.Name;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.resolution.MethodUsage;
import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.UnsolvedSymbolException;
import com.github.javaparser.resolution.declarations.*;
import com.github.javaparser.resolution.logic.MethodResolutionLogic;
import com.github.javaparser.resolution.model.SymbolReference;
import com.github.javaparser.resolution.types.*;
import com.github.javaparser.symbolsolver.core.resolution.TypeVariableResolutionCapability;
import com.github.javaparser.symbolsolver.javaparsermodel.AccessControl;
import com.github.javaparser.symbolsolver.javaparsermodel.JavaParserFacade;
import com.github.javaparser.symbolsolver.javaparsermodel.JavaParserFactory;
import com.github.javaparser.symbolsolver.javaparsermodel.declarations.ArrayCloneMethodDeclaration;
import com.github.javaparser.symbolsolver.logic.MemberResolutionLogic;
import java.util.*;

public class MethodCallExprContext extends ExpressionContext<MethodCallExpr> {

    ///
    /// Constructors
    ///

    public MethodCallExprContext(MethodCallExpr wrappedNode, TypeSolver typeSolver) {
        super(wrappedNode, typeSolver);
    }

    ///
    /// Public methods
    ///

    @Override
    public Optional<ResolvedType> solveGenericType(String name) {
        Optional<Expression> nodeScope = wrappedNode.getScope();
        if (!nodeScope.isPresent()) {
            return Optional.empty();
        }

        // Method calls can have generic types defined, for example: {@code expr.<T1, T2>method(x, y, z);} or {@code
        // super.<T, E>check2(val1, val2).}
        ResolvedType typeOfScope = JavaParserFacade.get(typeSolver).getType(nodeScope.get());
        Optional<ResolvedType> resolvedType = typeOfScope.asReferenceType().getGenericParameterByName(name);

        // TODO/FIXME: Consider if we should check if the result is present, else delegate "up" the context chain (e.g.
        // {@code solveGenericTypeInParent()})
        return resolvedType;
    }

    @Override
    public String toString() {
        return "MethodCallExprContext{wrapped=" + wrappedNode + "}";
    }

    /**
     * @deprecated use {@link JavaParserFacade#solveMethodAsUsage(MethodCallExpr)}, which this method calls for the
     *     call of this context: the types of the arguments are not enough to infer the type arguments of a call.
     *     It will be removed in 4.0.
     */
    @Deprecated
    @Override
    public Optional<MethodUsage> solveMethodAsUsage(String name, List<ResolvedType> argumentsTypes) {
        boolean isTheCallOfThisContext = name.equals(wrappedNode.getNameAsString())
                && argumentsTypes.size() == wrappedNode.getArguments().size();
        if (!isTheCallOfThisContext) {
            return super.solveMethodAsUsage(name, argumentsTypes);
        }
        try {
            return Optional.of(JavaParserFacade.get(typeSolver).solveMethodAsUsage(wrappedNode));
        } catch (UnsolvedSymbolException e) {
            // no method is applicable, or its type arguments cannot be inferred: this method answers with empty
            return Optional.empty();
        }
    }

    /**
     * The node whose type provides {@code this} for a call written at {@code node}: the type declaration
     * enclosing it, or the anonymous class body it is written in. The compilation unit acts as the stop
     * condition for a call written outside any type.
     */
    private static Node enclosingTypeOf(Node node) {
        Node parent = demandParentNode(node);
        if (parent instanceof ClassOrInterfaceDeclaration
                || parent instanceof RecordDeclaration
                || parent instanceof EnumDeclaration
                || parent instanceof CompilationUnit
                || (parent instanceof ObjectCreationExpr
                        && ((ObjectCreationExpr) parent).getAnonymousClassBody().isPresent())
                // a member of the class body of an enum constant: its arguments are outside that class
                || (parent instanceof EnumConstantDeclaration && node instanceof BodyDeclaration)) {
            return parent;
        }
        return enclosingTypeOf(parent);
    }

    @Override
    public SymbolReference<ResolvedMethodDeclaration> solveMethod(
            String name, List<ResolvedType> argumentsTypes, boolean staticOnly) {
        // A call without a receiver is a lexical lookup, not a member lookup: besides the members of the
        // type it is written in, it can reach the enclosing types and that file's static imports. Start it
        // at the enclosing type, whose context searches exactly those, rather than at the parent context:
        // the expressions a call is nested in resolve calls of their own and do not relay such a lookup.
        // Limitation: the protected methods of Object are not filtered out of this lookup, so an unqualified
        // clone() in an interface resolves to Object.clone(), while this.clone() does not (JLS 9.2). The
        // enclosing type's context falls back to Object for an interface (JavaParserTypeDeclarationAdapter).
        if (!wrappedNode.hasScope()) {
            return JavaParserFactory.getContext(enclosingTypeOf(wrappedNode), typeSolver)
                    .solveMethod(name, argumentsTypes, staticOnly);
        }

        // The receiver is kept with its type arguments, not reduced to its declaration: on a Box<String>, they tell
        // set(T) apart from an overload set(U) once T and U are bound to different types.
        // Limitation: only the JavaParser declarations use them. A receiver whose type comes from Reflection or
        // Javassist (a JDK or library class) is still resolved on its declared signatures.
        Collection<ResolvedReferenceType> receiverTypes = findReceiverTypes(wrappedNode.getScope());

        for (ResolvedReferenceType receiverType : receiverTypes) {
            SymbolReference<ResolvedMethodDeclaration> res =
                    MethodResolutionLogic.solveMethodInType(receiverType, name, argumentsTypes, false);
            // The declarations of an interface look up the methods of Object too, the protected ones included
            if (res.isSolved()
                    && JavaParserFacade.isMemberOfReceivers(res.getCorrespondingDeclaration(), receiverTypes)) {
                // On an array, Object.clone() stands for the clone() method of the array type (JLS 10.7)
                return SymbolReference.solved(ArrayCloneMethodDeclaration.forReceiver(
                        res.getCorrespondingDeclaration(), () -> JavaParserFacade.get(typeSolver)
                                .getType(wrappedNode.getScope().get())));
            }
        }

        return SymbolReference.unsolved();
    }

    /**
     * The member methods with the name of the call, among which the method invoked is chosen (JLS §15.12.1,
     * §15.12.2.1).
     * <ul>
     * <li>With a scope, the members of the type of the scope, or of the type that the scope names.</li>
     * <li>Without, the members of the innermost enclosing type that has a member method with that name, or the
     * methods that the static imports of the file give.</li>
     * </ul>
     * The methods of a type come before those of its supertypes. The methods that are not accessible from the call
     * are left out (JLS §6.6).
     */
    public List<ResolvedMethodDeclaration> candidateMethods() {
        String name = wrappedNode.getNameAsString();
        if (wrappedNode.hasScope()) {
            Collection<ResolvedReferenceType> receiverTypes = findReceiverTypes(wrappedNode.getScope());
            Map<String, ResolvedMethodDeclaration> candidates = new LinkedHashMap<>();
            // The members of an anonymous class come before the ones of the type it extends, which is its type
            JavaParserFacade.get(typeSolver)
                    .anonymousClassDeclaredBy(wrappedNode.getScope().get())
                    .ifPresent(anonymousClass -> anonymousClass.getDeclaredMethods().stream()
                            .filter(method -> method.getName().equals(name))
                            .forEach(method -> candidates.putIfAbsent(idOf(method), method)));
            for (ResolvedReferenceType receiverType : receiverTypes) {
                receiverType
                        .getTypeDeclaration()
                        .ifPresent(declaration -> membersNamed(declaration, name, false).stream()
                                // An interface has the public methods of Object as members, not the protected ones
                                .filter(method -> JavaParserFacade.isMemberOfReceivers(method, receiverTypes))
                                .forEach(method -> candidates.putIfAbsent(idOf(method), method)));
            }
            return new ArrayList<>(candidates.values());
        }
        Node enclosingType = enclosingTypeOf(wrappedNode);
        while (!(enclosingType instanceof CompilationUnit)) {
            List<ResolvedMethodDeclaration> members =
                    membersNamed(JavaParserFacade.get(typeSolver).getTypeDeclaration(enclosingType), name, false);
            if (!members.isEmpty()) {
                return members;
            }
            enclosingType = enclosingTypeOf(enclosingType);
        }
        return staticallyImportedMethods(name, (CompilationUnit) enclosingType);
    }

    /** The methods with that name that the type declares or inherits, each one once. */
    private List<ResolvedMethodDeclaration> membersNamed(
            ResolvedReferenceTypeDeclaration type, String name, boolean staticOnly) {
        List<ResolvedMethodDeclaration> members =
                MemberResolutionLogic.collectCandidateMembers(type, name, Collections.emptyList(), staticOnly);
        if (members.isEmpty() && type.isInterface() && !staticOnly) {
            // an interface has the public methods of Object as members (JLS §9.2)
            members = MemberResolutionLogic.collectCandidateMembers(
                    typeSolver.getSolvedJavaLangObject(), name, Collections.emptyList(), false);
        }
        Map<String, ResolvedMethodDeclaration> distinct = new LinkedHashMap<>();
        members.stream()
                .filter(method -> isInheritedBy(type, method))
                .filter(method -> AccessControl.isAccessible(method, wrappedNode))
                .forEach(method -> distinct.putIfAbsent(idOf(method), method));
        return new ArrayList<>(distinct.values());
    }

    /** A static method of an interface is a member of that interface only (JLS §8.4.8, §9.4.1). */
    private static boolean isInheritedBy(ResolvedReferenceTypeDeclaration type, ResolvedMethodDeclaration method) {
        boolean isStaticMethodOfInterface =
                method.isStatic() && method.declaringType().isInterface();
        return !isStaticMethodOfInterface || method.declaringType().getId().equals(type.getId());
    }

    /**
     * Identifies a method among those of a hierarchy: two methods of a type cannot have the same erasure
     * (JLS §8.4.2).
     */
    private static String idOf(ResolvedMethodDeclaration method) {
        StringBuilder id = new StringBuilder(method.declaringType().getId());
        for (int i = 0; i < method.getNumberOfParams(); i++) {
            id.append(PARAMETER_SEPARATOR)
                    .append(method.getParam(i).getType().erasure().describe());
        }
        return id.toString();
    }

    private static final char PARAMETER_SEPARATOR = ',';

    /** The static methods with that name that the static imports of the file give (JLS §7.5.3, §7.5.4). */
    private List<ResolvedMethodDeclaration> staticallyImportedMethods(String name, CompilationUnit compilationUnit) {
        List<ResolvedMethodDeclaration> methods = new ArrayList<>();
        for (ImportDeclaration importDeclaration : compilationUnit.getImports()) {
            if (!importDeclaration.isStatic()) {
                continue;
            }
            Name imported = importDeclaration.getName();
            boolean importsTheName =
                    importDeclaration.isAsterisk() || imported.getIdentifier().equals(name);
            if (importsTheName) {
                Name type = importDeclaration.isAsterisk()
                        ? imported
                        : imported.getQualifier().get();
                methods.addAll(membersNamed(typeSolver.solveType(type.asString()), name, true));
            }
        }
        return methods;
    }

    ///
    /// Private methods
    ///
}
