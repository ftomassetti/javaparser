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

import static com.github.javaparser.resolution.Navigator.demandParentNode;
import static com.github.javaparser.resolution.model.SymbolReference.solved;
import static com.github.javaparser.resolution.model.SymbolReference.unsolved;

import com.github.javaparser.ast.AccessSpecifier;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.DataKey;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.*;
import com.github.javaparser.ast.expr.*;
import com.github.javaparser.ast.stmt.ExplicitConstructorInvocationStmt;
import com.github.javaparser.ast.stmt.ExpressionStmt;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.Type;
import com.github.javaparser.resolution.*;
import com.github.javaparser.resolution.declarations.*;
import com.github.javaparser.resolution.model.SymbolReference;
import com.github.javaparser.resolution.model.typesystem.ReferenceTypeImpl;
import com.github.javaparser.resolution.types.ResolvedPrimitiveType;
import com.github.javaparser.resolution.types.ResolvedReferenceType;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.resolution.types.ResolvedVoidType;
import com.github.javaparser.resolution.types.ResolvedWildcard;
import com.github.javaparser.resolution.types.parametrization.ResolvedTypeParametersMap;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.javaparsermodel.contexts.FieldAccessContext;
import com.github.javaparser.symbolsolver.javaparsermodel.contexts.MethodCallExprContext;
import com.github.javaparser.symbolsolver.javaparsermodel.contexts.MethodReferenceExprContext;
import com.github.javaparser.symbolsolver.javaparsermodel.declarations.ArrayCloneMethodDeclaration;
import com.github.javaparser.symbolsolver.javaparsermodel.declarations.JavaParserAnonymousClassDeclaration;
import com.github.javaparser.symbolsolver.javaparsermodel.declarations.JavaParserEnumDeclaration;
import com.github.javaparser.symbolsolver.resolution.SymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typeinference.InvocationType;
import com.github.javaparser.symbolsolver.resolution.typeinference.MethodChoice;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import com.github.javaparser.utils.Log;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Class to be used by final users to solve symbols for JavaParser ASTs.
 *
 * @author Federico Tomassetti
 */
public class JavaParserFacade {

    // Start of static class

    private static final DataKey<ResolvedType> TYPE_WITH_LAMBDAS_RESOLVED = new DataKey<ResolvedType>() {};
    private static final DataKey<ResolvedType> TYPE_WITHOUT_LAMBDAS_RESOLVED = new DataKey<ResolvedType>() {};

    private static final Map<TypeSolver, JavaParserFacade> instances = new WeakHashMap<>();

    private static final String JAVA_LANG_STRING = String.class.getCanonicalName();
    private static final String GET_CLASS = "getClass";
    private static final String METHOD_HANDLE = "java.lang.invoke.MethodHandle";
    private static final String VAR_HANDLE = "java.lang.invoke.VarHandle";
    private static final List<String> SIGNATURE_POLYMORPHIC_METHODS_OF_METHOD_HANDLE =
            Arrays.asList("invoke", "invokeExact");

    /**
     * Note that the addition of the modifier {@code synchronized} is specific and directly in response to issue #2668.
     * <br>This <strong>MUST NOT</strong> be misinterpreted as a signal that JavaParser is safe to use within a multi-threaded environment.
     * <br>
     * <br>Additional discussion and context from a user attempting multithreading can be found within issue #2671 .
     * <br>
     *
     * @see <a href="https://github.com/javaparser/javaparser/issues/2668">https://github.com/javaparser/javaparser/issues/2668</a>
     * @see <a href="https://github.com/javaparser/javaparser/issues/2671">https://github.com/javaparser/javaparser/issues/2671</a>
     */
    public static synchronized JavaParserFacade get(TypeSolver typeSolver) {
        return instances.computeIfAbsent(typeSolver.getRoot(), JavaParserFacade::new);
    }

    /**
     * This method is used to clear internal caches for the sake of releasing memory.
     * <p>
     * Synchronization only protects the instances registry; it does not make JavaParser thread-safe.
     * Each thread must use its own type solver and AST.
     *
     * @see #get(TypeSolver)
     */
    public static synchronized void clearInstances() {
        instances.clear();
    }

    // End of static class

    private final TypeSolver typeSolver;
    private final TypeExtractor typeExtractor;
    private final Solver symbolSolver;
    private final SymbolResolver symbolResolver;

    private FailureHandler failureHandler;

    private JavaParserFacade(TypeSolver typeSolver) {
        this.typeSolver = typeSolver.getRoot();
        this.symbolSolver = new SymbolSolver(typeSolver);
        this.typeExtractor = new TypeExtractor(this.typeSolver, this);
        this.failureHandler = new FailureHandler();
        this.symbolResolver = new JavaSymbolSolver(this.typeSolver);
    }

    public TypeSolver getTypeSolver() {
        return typeSolver;
    }

    public Solver getSymbolSolver() {
        return symbolSolver;
    }

    public SymbolReference<? extends ResolvedValueDeclaration> solve(NameExpr nameExpr) {
        return symbolSolver.solveSymbol(nameExpr.getName().getId(), nameExpr);
    }

    public SymbolReference<? extends ResolvedValueDeclaration> solve(SimpleName nameExpr) {
        return symbolSolver.solveSymbol(nameExpr.getId(), nameExpr);
    }

    public SymbolReference<? extends ResolvedValueDeclaration> solve(Expression expr) {
        return expr.toNameExpr()
                .map(this::solve)
                .orElseThrow(() -> new IllegalArgumentException(expr.getClass().getCanonicalName()));
    }

    public SymbolReference<ResolvedMethodDeclaration> solve(MethodCallExpr methodCallExpr) {
        return solve(methodCallExpr, true);
    }

    public SymbolReference<ResolvedMethodDeclaration> solve(MethodReferenceExpr methodReferenceExpr) {
        return solve(methodReferenceExpr, true);
    }

    public SymbolReference<ResolvedConstructorDeclaration> solve(ObjectCreationExpr objectCreationExpr) {
        return solve(objectCreationExpr, true);
    }

    public SymbolReference<ResolvedConstructorDeclaration> solve(
            ExplicitConstructorInvocationStmt explicitConstructorInvocationStmt) {
        return solve(explicitConstructorInvocationStmt, true);
    }

    public SymbolReference<ResolvedConstructorDeclaration> solve(
            ExplicitConstructorInvocationStmt explicitConstructorInvocationStmt, boolean solveLambdas) {
        // Constructor invocation must exist within a class (not interface).
        Optional<ClassOrInterfaceDeclaration> optAncestorClassOrInterfaceNode =
                explicitConstructorInvocationStmt.findAncestor(ClassOrInterfaceDeclaration.class);
        if (!optAncestorClassOrInterfaceNode.isPresent()) {
            return unsolved();
        }

        ClassOrInterfaceDeclaration classOrInterfaceNode = optAncestorClassOrInterfaceNode.get();
        ResolvedReferenceTypeDeclaration resolvedClassNode = classOrInterfaceNode.resolve();
        if (!resolvedClassNode.isClass()) {
            throw new IllegalStateException(
                    "Expected to be a class -- cannot call this() or super() within an interface.");
        }

        Optional<ResolvedReferenceType> superClass = superClassInvokedBy(explicitConstructorInvocationStmt);
        Optional<ResolvedReferenceTypeDeclaration> typeDecl = explicitConstructorInvocationStmt.isThis()
                ? Optional.of(resolvedClassNode)
                : superClass.flatMap(ResolvedReferenceType::getTypeDeclaration);
        if (!typeDecl.isPresent()) {
            return unsolved();
        }
        return new MethodChoice(typeSolver)
                .ofConstructor(
                        explicitConstructorInvocationStmt,
                        superClass,
                        AccessControl.accessibleConstructors(
                                typeDecl.get().getConstructors(), explicitConstructorInvocationStmt))
                .map(SymbolReference::solved)
                .orElseGet(SymbolReference::unsolved);
    }

    /**
     * The superclass whose constructor {@code super(...)} invokes, as the class extends it: with its type
     * arguments.
     *
     * @return empty for {@code this(...)}, which invokes a constructor of the class itself
     */
    public Optional<ResolvedReferenceType> superClassInvokedBy(ExplicitConstructorInvocationStmt invocation) {
        if (invocation.isThis()) {
            return Optional.empty();
        }
        return invocation
                .findAncestor(ClassOrInterfaceDeclaration.class)
                .map(ClassOrInterfaceDeclaration::resolve)
                .filter(ResolvedReferenceTypeDeclaration::isClass)
                .flatMap(declaration -> declaration.asClass().getSuperClass());
    }

    public SymbolReference<ResolvedTypeDeclaration> solve(ThisExpr node) {
        // If 'this' is prefixed by a class eg. MyClass.this
        if (node.getTypeName().isPresent()) {
            // Get the class name
            String className = node.getTypeName().get().asString();
            // Attempt to resolve using a typeSolver
            SymbolReference<ResolvedReferenceTypeDeclaration> clazz = typeSolver.tryToSolveType(className);
            if (clazz.isSolved()) {
                return solved(clazz.getCorrespondingDeclaration());
            }
            // Attempt to resolve locally in Compilation unit
            Optional<CompilationUnit> cu = node.findAncestor(CompilationUnit.class);
            if (cu.isPresent()) {
                Optional<ClassOrInterfaceDeclaration> classByName = cu.get().getClassByName(className);
                if (classByName.isPresent()) {
                    return solved(getTypeDeclaration(classByName.get()));
                }
            }
        }
        return solved(getTypeDeclaration(findContainingTypeDeclOrObjectCreationExpr(node)));
    }

    /**
     * The constructor that the instance creation invokes: it is chosen among the accessible constructors of the
     * class as in JLS §15.9.3 ({@link MethodChoice}).
     *
     * @param solveLambdas not used: the bodies of the lambdas do not take part in the choice
     */
    public SymbolReference<ResolvedConstructorDeclaration> solve(
            ObjectCreationExpr objectCreationExpr, boolean solveLambdas) {
        ResolvedType created = convert(objectCreationExpr.getType(), objectCreationExpr);
        if (!created.isReferenceType()) {
            return unsolved();
        }
        // an anonymous class has the constructors of its superclass (JLS §15.9.5.1)
        Optional<ResolvedReferenceTypeDeclaration> typeDecl =
                objectCreationExpr.getAnonymousClassBody().isPresent()
                        ? Optional.of(new JavaParserAnonymousClassDeclaration(objectCreationExpr, typeSolver))
                        : created.asReferenceType().getTypeDeclaration();
        if (!typeDecl.isPresent()) {
            return unsolved();
        }
        return new MethodChoice(typeSolver)
                .ofConstructor(
                        objectCreationExpr,
                        created.asReferenceType(),
                        AccessControl.accessibleConstructors(typeDecl.get().getConstructors(), objectCreationExpr))
                .map(SymbolReference::solved)
                .orElseGet(SymbolReference::unsolved);
    }

    /**
     * The method that the call invokes: it is chosen among the member methods with the name of the call, as in
     * JLS §15.12.2 ({@link MethodChoice}).
     *
     * @param solveLambdas not used: the bodies of the lambdas do not take part in the choice
     */
    public SymbolReference<ResolvedMethodDeclaration> solve(MethodCallExpr methodCallExpr, boolean solveLambdas) {
        if (methodCallExpr.containsData(METHOD_OF_CALL)) {
            return methodCallExpr.getData(METHOD_OF_CALL);
        }
        MethodCallExprContext context =
                (MethodCallExprContext) JavaParserFactory.getContext(methodCallExpr, typeSolver);
        SymbolReference<ResolvedMethodDeclaration> method = new MethodChoice(typeSolver)
                .of(methodCallExpr, context.candidateMethods())
                // On an array, Object.clone() stands for the clone() method of the array type (JLS §10.7)
                .map(chosen -> methodCallExpr.hasScope()
                        ? ArrayCloneMethodDeclaration.forReceiver(
                                chosen, () -> getType(methodCallExpr.getScope().get()))
                        : chosen)
                .map(SymbolReference::solved)
                .orElseGet(SymbolReference::unsolved);
        methodCallExpr.setData(METHOD_OF_CALL, method);
        return method;
    }

    private static final DataKey<SymbolReference<ResolvedMethodDeclaration>> METHOD_OF_CALL =
            new DataKey<SymbolReference<ResolvedMethodDeclaration>>() {};

    /**
     * Given a method reference find out to which method declaration it corresponds.
     */
    public SymbolReference<ResolvedMethodDeclaration> solve(
            MethodReferenceExpr methodReferenceExpr, boolean solveLambdas) {
        // pass empty argument list to be populated
        List<ResolvedType> argumentTypes = new LinkedList<>();
        return JavaParserFactory.getContext(methodReferenceExpr, typeSolver)
                .solveMethod(methodReferenceExpr.getIdentifier(), argumentTypes, false);
    }

    /**
     * Given a constructor reference (e.g. {@code Foo::new}) find out to which constructor declaration it
     * corresponds.
     */
    public SymbolReference<ResolvedConstructorDeclaration> solveConstructorReference(
            MethodReferenceExpr methodReferenceExpr) {
        // pass empty argument list to be populated
        List<ResolvedType> argumentTypes = new LinkedList<>();
        return ((MethodReferenceExprContext) JavaParserFactory.getContext(methodReferenceExpr, typeSolver))
                .solveConstructor(argumentTypes);
    }

    public SymbolReference<ResolvedAnnotationDeclaration> solve(AnnotationExpr annotationExpr) {
        Context context = JavaParserFactory.getContext(annotationExpr, typeSolver);
        SymbolReference<ResolvedTypeDeclaration> typeDeclarationSymbolReference =
                context.solveType(annotationExpr.getNameAsString());
        if (typeDeclarationSymbolReference.isSolved()) {
            ResolvedAnnotationDeclaration annotationDeclaration =
                    (ResolvedAnnotationDeclaration) typeDeclarationSymbolReference.getCorrespondingDeclaration();
            return solved(annotationDeclaration);
        }
        return unsolved();
    }

    public SymbolReference<ResolvedValueDeclaration> solve(FieldAccessExpr fieldAccessExpr) {
        return ((FieldAccessContext) JavaParserFactory.getContext(fieldAccessExpr, typeSolver))
                .solveField(fieldAccessExpr.getName().getId());
    }

    /**
     * Get the type associated with the node.
     * <p>
     * This method was originally intended to get the type of a value: any value has a type.
     * <p>
     * For example:
     * <pre>
     * int foo(int a) {
     *     return a; // when getType is invoked on "a" it returns the type "int"
     * }
     * </pre>
     * <p>
     * Now, users started using also of names of types itself, which do not have a type.
     * <p>
     * For example:
     * <pre>
     * class A {
     *     int foo(int a) {
     *         return A.someStaticField; // when getType is invoked on "A", which represents a class, it returns
     *             // the type "A" itself while it used to throw UnsolvedSymbolException
     * }
     * </pre>
     * <p>
     * To accommodate this usage and avoid confusion this method return
     * the type itself when used on the name of type.
     */
    public ResolvedType getType(Node node) {
        try {
            return getType(node, true);
        } catch (UnsolvedSymbolException e) {
            if (node instanceof NameExpr) {
                NameExpr nameExpr = (NameExpr) node;
                SymbolReference<ResolvedTypeDeclaration> typeDeclaration =
                        JavaParserFactory.getContext(node, typeSolver).solveType(nameExpr.getNameAsString());
                if (typeDeclaration.isSolved()
                        && typeDeclaration.getCorrespondingDeclaration() instanceof ResolvedReferenceTypeDeclaration) {
                    ResolvedReferenceTypeDeclaration resolvedReferenceTypeDeclaration =
                            (ResolvedReferenceTypeDeclaration) typeDeclaration.getCorrespondingDeclaration();
                    return ReferenceTypeImpl.undeterminedParameters(resolvedReferenceTypeDeclaration);
                }
            }
            throw failureHandler.handle(e);
        }
    }

    /*
     * Returns the resolved Type of the {@code Node}. If the node is a method call
     * expression and the flag activates lambda expression resolution, the type
     * of the arguments to the expression are looked up beforehand so that the type
     * resolution is as relevant as possible.
     */
    public ResolvedType getType(Node node, boolean solveLambdas) {
        if (solveLambdas) {
            if (!node.containsData(TYPE_WITH_LAMBDAS_RESOLVED)) {

                if (node instanceof MethodCallExpr) {
                    MethodCallExpr methodCallExpr = (MethodCallExpr) node;
                    for (Node arg : methodCallExpr.getArguments()) {
                        if (!arg.containsData(TYPE_WITH_LAMBDAS_RESOLVED)) {
                            getType(arg, true);
                        }
                    }
                }
                ResolvedType res = getTypeConcrete(node, solveLambdas);
                if (res == null) {
                    throw new IllegalStateException("Resolved type is null for node: " + node);
                }
                node.setData(TYPE_WITH_LAMBDAS_RESOLVED, res);
                Log.trace("getType on %s  -> %s", () -> node, () -> res);
            }
            return node.getData(TYPE_WITH_LAMBDAS_RESOLVED);
        }

        // Try to return a value from the cache of resolved types using lambda expressions
        Optional<ResolvedType> res = node.findData(TYPE_WITH_LAMBDAS_RESOLVED);
        if (res.isPresent()) {
            return res.get();
        }

        // else try to return a value from the cache of resolved types without lambda expressions
        // Or resolves the node type without resolving the lambda expressions
        return node.findData(TYPE_WITHOUT_LAMBDAS_RESOLVED).orElseGet(() -> {
            ResolvedType resType = getTypeConcrete(node, solveLambdas);
            node.setData(TYPE_WITHOUT_LAMBDAS_RESOLVED, resType);
            Log.trace("getType on %s (no solveLambdas) -> %s", () -> node, () -> res);
            return resType;
        });
    }

    /**
     * The types whose members a call, access or method reference on a scope of type {@code type} looks up.
     * <p>
     * The type is reduced to the type(s) carrying the members: the bound of a wildcard, of a type variable (followed
     * through type variables bounding type variables) or of a lambda parameter constraint, {@code Object} for an
     * array, an unbounded wildcard or an unbounded type variable, and the common ancestor of a union type. The type
     * arguments are kept, e.g. {@code Box<String>} for {@code ? extends Box<String>}. Several types are returned for
     * a type variable bounded by an intersection (JLS §4.4).
     * <p>
     * When none of these types is a class, i.e. when they are only interfaces, {@code Object} is added to them: an
     * interface has the public instance methods of {@code Object} as members (JLS §9.2). Its other methods, e.g. the
     * protected {@code clone()}, are not members then; callers drop them with
     * {@link #isMemberOfReceivers(ResolvedMethodDeclaration, Collection)}. The result is therefore never empty.
     * <p>
     * Approximation: a wildcard {@code ? super X} is reduced to {@code X}, which is lenient. The type of an
     * expression is captured (JLS §5.1.10) and has a type variable in its place, whose members are only those of its
     * upper bounds.
     */
    public Collection<ResolvedReferenceType> findReceiverTypes(ResolvedType type) {
        Collection<ResolvedReferenceType> result = collectReceiverTypes(type);
        // An interface has the public instance methods of Object as members (JLS §9.2), and Object is the bound
        // of a type variable declared without one (JLS §4.4). A class receiver already inherits them from its
        // superclass. With no receiver, or only interfaces, add Object explicitly. Object then brings its
        // protected methods too: the callers drop them with isMemberOfReceivers().
        if (result.stream().noneMatch(JavaParserFacade::isClassReceiver)) {
            result = new ArrayList<>(result);
            result.add(new ReferenceTypeImpl(typeSolver.getSolvedJavaLangObject()));
        }
        return result;
    }

    private Collection<ResolvedReferenceType> collectReceiverTypes(ResolvedType type) {
        if (type.isReferenceType()) {
            return Collections.singletonList(type.asReferenceType());
        }
        if (type.isWildcard()) {
            if (type.asWildcard().isExtends() || type.asWildcard().isSuper()) {
                return collectReceiverTypes(type.asWildcard().getBoundedType());
            }
            return Collections.singletonList(new ReferenceTypeImpl(typeSolver.getSolvedJavaLangObject()));
        }
        if (type.isArray()) {
            // members of an array are those of Object
            return Collections.singletonList(new ReferenceTypeImpl(typeSolver.getSolvedJavaLangObject()));
        }
        if (type.isTypeVariable()) {
            Collection<ResolvedReferenceType> result = new ArrayList<>();
            for (ResolvedTypeParameterDeclaration.Bound bound :
                    type.asTypeParameter().getBounds()) {
                if (bound.isExtends()) {
                    result.addAll(collectReceiverTypes(bound.getType().capture()));
                }
            }
            return result;
        }
        if (type.isConstraint()) {
            // A ResolvedLambdaConstraintType wraps the inferred bound of an implicit lambda parameter, e.g. `a`
            // in `Comparator.comparing(a -> a.getName())`; the bound may be `? super A` or a type variable.
            return collectReceiverTypes(type.asConstraintType().getBound());
        }
        if (type.isUnionType()) {
            return type.asUnionType()
                    .getCommonAncestor()
                    .filter(commonAncestor ->
                            commonAncestor.getTypeDeclaration().isPresent())
                    .map(Collections::singletonList)
                    .orElseThrow(() -> new UnsolvedSymbolException(
                            "No common ancestor available for UnionType" + type.describe()));
        }
        throw new UnsupportedOperationException("Cannot resolve members of non-reference type: "
                + type.getClass().getCanonicalName());
    }

    /**
     * The member methods of the type to search for a method reference (JLS §15.13.1): the declared and inherited
     * methods of {@link #findReceiverTypes(ResolvedType)}, where for an array clone() is public and returns the
     * array type (JLS §10.7). When the receivers are only interfaces, the methods of Object are restricted to its
     * public instance methods (JLS §9.2), so that e.g. {@code Runnable::clone} is not resolved.
     */
    private Set<MethodUsage> getMethodsOfScopeType(ResolvedType type) {
        Collection<ResolvedReferenceType> receivers = findReceiverTypes(type);
        Set<MethodUsage> methods = new LinkedHashSet<>();
        for (ResolvedReferenceType receiver : receivers) {
            for (MethodUsage method : receiver.getAllMethodsAsUsages()) {
                if (isMemberOfReceivers(method.getDeclaration(), receivers)) {
                    methods.add(method);
                }
            }
        }
        if (type.isArray()) {
            Set<MethodUsage> arrayMethods = new LinkedHashSet<>();
            for (MethodUsage method : methods) {
                arrayMethods.add(ArrayCloneMethodDeclaration.forReceiver(method, type));
            }
            return arrayMethods;
        }
        return methods;
    }

    /**
     * Whether {@code method}, found by looking up a member of {@code receivers} (as returned by
     * {@link #findReceiverTypes(ResolvedType)}), is a member of the type they stand for.
     * <p>
     * When the receivers are only interfaces, besides {@code Object}, the type has the methods of {@code Object}
     * only if they are public instance methods (JLS §9.2). This is also the case for a type variable bounded by
     * interfaces only, whose members are those of a notional interface (JLS §4.4, §4.9). The protected methods of
     * {@code Object}, e.g. {@code clone()}, are then not members, while they are for a class, an array (JLS §10.7)
     * or a type variable without a bound. Access control (JLS §6.6) is not checked.
     */
    public static boolean isMemberOfReceivers(
            ResolvedMethodDeclaration method, Collection<ResolvedReferenceType> receivers) {
        if (!method.declaringType().isJavaLangObject()
                || (method.accessSpecifier() == AccessSpecifier.PUBLIC && !method.isStatic())) {
            return true;
        }
        boolean onlyInterfaces = receivers.stream().anyMatch(receiver -> !receiver.isJavaLangObject())
                && receivers.stream()
                        .filter(receiver -> !receiver.isJavaLangObject())
                        .noneMatch(JavaParserFacade::isClassReceiver);
        return !onlyInterfaces;
    }

    /**
     * Whether a receiver is known to be a class, which inherits the methods of {@code Object} from its superclass.
     * A receiver without a type declaration is handled as an interface.
     */
    private static boolean isClassReceiver(ResolvedReferenceType receiver) {
        return receiver.getTypeDeclaration()
                .map(declaration -> !declaration.isInterface())
                .orElse(false);
    }

    /**
     * Whether the scope of a method reference, which the parser always reads as a type when it is a name, is really a
     * type and not a variable (JLS §15.13). A type is looked up first, as for the type of the scope in
     * {@link TypeExtractor#visit(TypeExpr, Boolean)}.
     */
    public boolean hasTypeBeforeColons(MethodReferenceExpr methodReference) {
        Expression scope = methodReference.getScope();
        return scope.isTypeExpr() && isTypeName(scope.asTypeExpr().getType());
    }

    private boolean isTypeName(Type scope) {
        // Only a class type can be written like a variable: int[] is always a type
        return !scope.isClassOrInterfaceType()
                || JavaParserFactory.getContext(scope, typeSolver)
                        .solveType(scope.asClassOrInterfaceType().getNameWithScope())
                        .isSolved();
    }

    /**
     * The type to search for the method or constructor that a method reference denotes. The type arguments of a raw
     * type, as in {@code ArrayList::new}, are inferred (JLS §15.13.1): until then its type parameters stand for them.
     */
    public ResolvedType getTypeToSearch(MethodReferenceExpr methodReference) {
        ResolvedType type = getType(methodReference.getScope());
        if (methodReference.getScope().isTypeExpr()
                && type.isReferenceType()
                && type.asReferenceType().isRawType()) {
            return type.asReferenceType()
                    .getTypeDeclaration()
                    .<ResolvedType>map(ReferenceTypeImpl::new)
                    .orElse(type);
        }
        return type;
    }

    /**
     * The accessible member methods of the type to search of a method reference that have its name
     * (JLS §15.13.1).
     */
    public List<ResolvedMethodDeclaration> memberMethodsOf(MethodReferenceExpr methodReferenceExpr) {
        return memberMethodUsagesOf(methodReferenceExpr).stream()
                .map(MethodUsage::getDeclaration)
                .collect(Collectors.toList());
    }

    private List<MethodUsage> memberMethodUsagesOf(MethodReferenceExpr methodReferenceExpr) {
        String name = methodReferenceExpr.getIdentifier();
        return getMethodsOfScopeType(getTypeToSearch(methodReferenceExpr)).stream()
                .filter(method -> method.getName().equals(name))
                .filter(method -> AccessControl.isAccessible(method.getDeclaration(), methodReferenceExpr))
                .collect(Collectors.toList());
    }

    /**
     * The method that a method reference denotes, for a function type with parameters of the given types.
     *
     * @throws UnsolvedSymbolException when the type to search has no member method with that name
     * @throws UnsupportedOperationException when none of them is applicable
     * @see #findMethodUsage(MethodReferenceExpr, List)
     */
    public MethodUsage toMethodUsage(MethodReferenceExpr methodReferenceExpr, List<ResolvedType> paramTypes) {
        return findMethodUsage(methodReferenceExpr, paramTypes).orElseThrow(() -> {
            String name = methodReferenceExpr.getIdentifier();
            ResolvedType typeToSearch = getTypeToSearch(methodReferenceExpr);
            boolean hasMember = getMethodsOfScopeType(typeToSearch).stream()
                    .anyMatch(method -> method.getName().equals(name));
            return hasMember
                    ? new UnsupportedOperationException("Unable to resolve method reference " + methodReferenceExpr
                            + " with param types " + paramTypes)
                    : new UnsolvedSymbolException("Cannot find method '" + name + "' in type " + typeToSearch);
        });
    }

    /**
     * The compile-time declaration of a method reference (JLS §15.13.1), for a function type with parameters of
     * types P1, ..., Pn. It is chosen as for a method invocation ({@link MethodChoice}) among the member methods of
     * the type to search with the name of the reference.
     * <ul>
     * <li>{@code Primary :: name}: the arguments have the types P1, ..., Pn and the method is not static.</li>
     * <li>{@code ReferenceType :: name}: a first search with P1, ..., Pn for a static method, then a second one
     * with P2, ..., Pn for a method that is not static, invoked on P1.</li>
     * </ul>
     *
     * @return the method as a member of the type to search, or empty when no method is applicable
     */
    public Optional<MethodUsage> findMethodUsage(
            MethodReferenceExpr methodReferenceExpr, List<ResolvedType> paramTypes) {
        ResolvedType typeToSearch = getTypeToSearch(methodReferenceExpr);
        Map<Boolean, List<MethodUsage>> candidatesByStatic = memberMethodUsagesOf(methodReferenceExpr).stream()
                .collect(Collectors.partitioningBy(
                        method -> method.getDeclaration().isStatic()));
        List<MethodUsage> staticMethods = candidatesByStatic.get(true);
        List<MethodUsage> instanceMethods = candidatesByStatic.get(false);
        Collection<ResolvedReferenceType> receiverTypes = findReceiverTypes(typeToSearch);
        boolean hasTypeBeforeColons = hasTypeBeforeColons(methodReferenceExpr);
        if (!hasTypeBeforeColons) {
            return chooseUsage(instanceMethods, paramTypes, receiverTypes);
        }
        Optional<MethodUsage> staticMethod = chooseUsage(staticMethods, paramTypes, receiverTypes);
        if (staticMethod.isPresent() || paramTypes.isEmpty()) {
            return staticMethod;
        }
        // The method is invoked on P1. For a raw type before ::, P1 gives the type arguments (§15.13.1)
        ResolvedType P1 = paramTypes.get(0);
        boolean isReceiver = !P1.isPrimitive() && !P1.isNull() && !P1.isVoid();
        return chooseUsage(
                instanceMethods,
                paramTypes.subList(1, paramTypes.size()),
                isReceiver ? findReceiverTypes(P1) : receiverTypes);
    }

    private Optional<MethodUsage> chooseUsage(
            List<MethodUsage> candidates,
            List<ResolvedType> argumentTypes,
            Collection<ResolvedReferenceType> receiverTypes) {
        List<ResolvedMethodDeclaration> declarations =
                candidates.stream().map(MethodUsage::getDeclaration).collect(Collectors.toList());
        return new MethodChoice(typeSolver)
                .of(argumentTypes, receiverTypes, declarations)
                .map(chosen -> candidates.get(declarations.indexOf(chosen)));
    }

    protected ResolvedType getBinaryTypeConcrete(
            Node left, Node right, boolean solveLambdas, BinaryExpr.Operator operator) {
        ResolvedType leftType = getTypeConcrete(left, solveLambdas);
        ResolvedType rightType = getTypeConcrete(right, solveLambdas);

        // JLS 15.18.1. String Concatenation Operator +
        // If only one operand expression is of type String, then string conversion (§5.1.11) is performed on the other
        // operand to produce a string at run time.
        //
        // The result of string concatenation is a reference to a String object that is the concatenation of the two
        // operand strings. The characters of the left-hand operand precede the characters of the right-hand operand in
        // the newly created string.

        if (operator == BinaryExpr.Operator.PLUS) {
            boolean isLeftString = leftType.isReferenceType()
                    && leftType.asReferenceType().getQualifiedName().equals(JAVA_LANG_STRING);
            boolean isRightString = rightType.isReferenceType()
                    && rightType.asReferenceType().getQualifiedName().equals(JAVA_LANG_STRING);
            if (isLeftString || isRightString) {
                return isLeftString ? leftType : rightType;
            }
        }

        // JLS 5.6.2. Binary Numeric Promotion
        //
        // Widening primitive conversion (§5.1.2) is applied to convert either or both operands as specified by the
        // following rules:
        //
        // * If either operand is of type double, the other is converted to double.
        // * Otherwise, if either operand is of type float, the other is converted to float.
        // * Otherwise, if either operand is of type long, the other is converted to long.
        // * Otherwise, both operands are converted to type int.

        // Both promotions, and the logical operators on booleans (JLS 15.22.2), unbox their operands first (JLS 5.1.8).
        ResolvedType leftOperand = unboxed(leftType);
        ResolvedType rightOperand = unboxed(rightType);

        boolean isLeftNumeric =
                leftOperand.isPrimitive() && leftOperand.asPrimitive().isNumeric();
        boolean isRightNumeric =
                rightOperand.isPrimitive() && rightOperand.asPrimitive().isNumeric();

        if (isLeftNumeric && isRightNumeric) {
            return leftOperand.asPrimitive().bnp(rightOperand.asPrimitive());
        }
        if (leftOperand.equals(ResolvedPrimitiveType.BOOLEAN) && rightOperand.equals(ResolvedPrimitiveType.BOOLEAN)) {
            return ResolvedPrimitiveType.BOOLEAN;
        }

        if (rightType.isAssignableBy(leftType)) {
            return rightType;
        }
        return leftType;
    }

    private static ResolvedType unboxed(ResolvedType type) {
        return type.isReferenceType() && type.asReferenceType().isUnboxable()
                ? type.asReferenceType().toUnboxedType().get()
                : type;
    }

    /**
     * Should return more like a TypeApplication: a TypeDeclaration and possible typeParametersValues or array
     * modifiers.
     */
    private ResolvedType getTypeConcrete(Node node, boolean solveLambdas) {
        if (node == null) throw new IllegalArgumentException();
        return node.accept(typeExtractor, solveLambdas);
    }

    /**
     * Where a node has an interface/class/enum declaration as its ancestor, return the nearest one.
     * <p>
     * NOTE: See {@link #findContainingTypeDeclOrObjectCreationExpr} if wanting to include anonymous inner classes.
     * <p>
     * For example, these all return X:
     * {@code public interface X { ... node here ... }}
     * {@code public class X { ... node here ... }}
     * {@code public enum X { ... node here ... }}
     *
     * @param node The Node whose ancestors will be traversed,
     * @return The first class/interface/enum declaration in the Node's ancestry.
     */
    protected TypeDeclaration<?> findContainingTypeDecl(Node node) {
        Node parent = node;
        while (true) {
            parent = demandParentNode(parent);
            if (parent instanceof TypeDeclaration) {
                return (TypeDeclaration<?>) parent;
            }
        }
    }

    /**
     * Where a node has an interface/class/enum declaration -- or an object creation expression (anonymous inner class)
     * -- as its ancestor, return the nearest one.
     * <p>
     * NOTE: See {@link #findContainingTypeDecl} if wanting to not include anonymous inner classes.
     * <p>
     * For example, these all return X:
     * <ul>
     *     <li>{@code public interface X { ... node here ... }}</li>
     *     <li>{@code public class X { ... node here ... }}</li>
     *     <li>{@code public enum X { ... node here ... }}</li>
     *     <li><pre>{@code
     *     new ActionListener() {
     *          ... node here ...
     *          public void actionPerformed(ActionEvent e) {
     *               ... or node here ...
     *          }
     *     }
     *     }</pre></li>
     * </ul>
     * <p>
     *
     * @param node The Node whose ancestors will be traversed,
     * @return The first class/interface/enum declaration -- or object creation expression (anonymous inner class) -- in
     * the Node's ancestry.
     */
    protected Node findContainingTypeDeclOrObjectCreationExpr(Node node) {
        Node parent = node;
        boolean detachFlag = false;
        while (true) {
            parent = demandParentNode(parent);
            if (parent instanceof BodyDeclaration) {
                if (parent instanceof TypeDeclaration) {
                    return parent;
                }
                detachFlag = true;
            }
            if (parent instanceof ObjectCreationExpr) {
                if (detachFlag) {
                    return parent;
                }
            }
        }
    }

    /**
     * Where a node has an interface/class/enum declaration -- or an object creation expression in an inner class
     * references an outer class -- as its ancestor, return the declaration corresponding to the class name specified.
     *
     * @deprecated use {@link #findContainingTypeDecl(Node, String)}: an anonymous class has no name, so a qualified
     *     {@code this} never denotes it (JLS 15.8.4). This method is no longer used and will be removed in 4.0.
     */
    @Deprecated
    protected Node findContainingTypeDeclOrObjectCreationExpr(Node node, String className) {
        Node parent = node;
        boolean detachFlag = false;
        while (true) {
            parent = demandParentNode(parent);
            if (parent instanceof BodyDeclaration) {
                if (parent instanceof TypeDeclaration
                        && ((TypeDeclaration<?>) parent)
                                .getFullyQualifiedName()
                                .orElse("")
                                .endsWith(className)) {
                    return parent;
                }
                detachFlag = true;
            }
            if (parent instanceof ObjectCreationExpr
                    && ((ObjectCreationExpr) parent)
                            .getType()
                            .getName()
                            .asString()
                            .equals(className)) {
                if (detachFlag) {
                    return parent;
                }
            }
        }
    }

    /**
     * The declaration of the class or interface with the given name, simple or qualified, that encloses the node, as
     * in {@code MyClass.this} (JLS §15.8.4). An anonymous class has no name, so it is never the one denoted.
     */
    protected TypeDeclaration<?> findContainingTypeDecl(Node node, String className) {
        TypeDeclaration<?> parent = findContainingTypeDecl(node);
        while (!isNamed(parent, className)) {
            parent = findContainingTypeDecl(parent);
        }
        return parent;
    }

    private static boolean isNamed(TypeDeclaration<?> type, String name) {
        // a local class has a simple name only
        return type.getNameAsString().equals(name)
                || type.getFullyQualifiedName()
                        .filter(qualifiedName -> qualifiedName.equals(name) || qualifiedName.endsWith("." + name))
                        .isPresent();
    }

    /**
     * Convert a {@link Type} into the corresponding {@link ResolvedType}.
     *
     * @param type      The type to be converted.
     * @param context   The current context.
     *
     * @return The type resolved.
     */
    protected ResolvedType convertToUsage(Type type, Context context) {
        if (context == null) {
            throw new NullPointerException("Context should not be null");
        }
        return type.convertToUsage(context);
    }

    /**
     * Convert a {@link Type} into the corresponding {@link ResolvedType}.
     *
     * @param type The type to be converted.
     *
     * @return The type resolved.
     */
    public ResolvedType convertToUsage(Type type) {
        Context context = JavaParserFactory.getContext(type, typeSolver);
        if (isExpressionNameOfMethodReference(type, context)) {
            return getType(demandParentNode(type));
        }
        return convertToUsage(type, context);
    }

    /**
     * In {@code list::size} the parser cannot know that {@code list} is a variable, and it gives it the nodes of
     * a type (JLS 15.13: both {@code ExpressionName :: Identifier} and {@code ReferenceType :: Identifier}).
     *
     * @return true if the type is the left part of a method reference and it is not the name of a type
     */
    private boolean isExpressionNameOfMethodReference(Type type, Context context) {
        if (!(type instanceof ClassOrInterfaceType)) {
            return false;
        }
        Optional<Node> parent = type.getParentNode();
        if (!parent.isPresent() || !(parent.get() instanceof TypeExpr)) {
            return false;
        }
        Optional<Node> grandParent = parent.get().getParentNode();
        if (!grandParent.isPresent() || !(grandParent.get() instanceof MethodReferenceExpr)) {
            return false;
        }
        return !context.solveType(((ClassOrInterfaceType) type).getNameWithScope())
                .isSolved();
    }

    public ResolvedType convert(Type type, Node node) {
        return convert(type, JavaParserFactory.getContext(node, typeSolver));
    }

    public ResolvedType convert(Type type, Context context) {
        return convertToUsage(type, context);
    }

    /**
     * The method that the call invokes, with the types of its parameters and its return type in this invocation
     * (JLS §15.12.2.6).
     *
     * @throws UnsolvedSymbolException when the method is not found, or when its type arguments cannot be inferred
     */
    public MethodUsage solveMethodAsUsage(MethodCallExpr call) {
        return solveMethodAsUsage(call, true);
    }

    MethodUsage solveMethodAsUsage(MethodCallExpr call, boolean solveLambdas) {
        InvocationType invocation = typeExtractor
                .invocationType(call, solveLambdas)
                .orElseThrow(() -> new UnsolvedSymbolException("Method '" + call.getName()
                        + "' cannot be resolved in context " + call + " (line: "
                        + call.getRange().map(range -> "" + range.begin.line).orElse("??") + ")"));
        ResolvedMethodDeclaration method = (ResolvedMethodDeclaration) invocation.getMethod();
        ResolvedTypeParametersMap.Builder typeArguments = new ResolvedTypeParametersMap.Builder();
        List<ResolvedTypeParameterDeclaration> typeParameters = method.getTypeParameters();
        for (int i = 0; i < typeParameters.size(); i++) {
            typeArguments.setValue(
                    typeParameters.get(i), invocation.getTypeArguments().get(i));
        }
        return new MethodUsage(
                method,
                invocation.getParameterTypes(),
                returnTypeGivenByTheCall(call, method).orElse(invocation.getReturnType()),
                method.getSpecifiedExceptions(),
                typeArguments.build());
    }

    /**
     * The return type of the two kinds of method whose return type does not come from their declaration, but from
     * the call: {@code getClass()} (JLS §4.3.2) and the signature polymorphic methods (JLS §15.12.3).
     *
     * @return empty for the other methods
     */
    public Optional<ResolvedType> returnTypeGivenByTheCall(MethodCallExpr call, ResolvedMethodDeclaration method) {
        if (isGetClass(method)) {
            return Optional.of(typeOfGetClass(call));
        }
        if (isSignaturePolymorphic(method)) {
            return Optional.of(typeOfSignaturePolymorphicCall(call, method));
        }
        return Optional.empty();
    }

    private static boolean isGetClass(ResolvedMethodDeclaration method) {
        return GET_CLASS.equals(method.getName())
                && method.getNumberOfParams() == 0
                && method.declaringType().isJavaLangObject();
    }

    /**
     * The type of a call to {@code getClass()} is {@code Class<? extends |T|>}, where {@code |T|} is the erasure of
     * the type of the receiver (JLS §4.3.2).
     */
    private ResolvedType typeOfGetClass(MethodCallExpr call) {
        Optional<ResolvedReferenceTypeDeclaration> anonymousClass =
                call.getScope().flatMap(this::anonymousClassDeclaredBy);
        ResolvedType receiver =
                call.getScope().isPresent() ? getType(call.getScope().get()) : getTypeOfThisIn(call);
        ResolvedType erasure;
        if (anonymousClass.isPresent()) {
            // the type of the creation of an anonymous class is that class, which is not generic
            erasure = new ReferenceTypeImpl(anonymousClass.get());
        } else if (receiver.isArray()) {
            erasure = receiver.erasure();
        } else {
            erasure = findReceiverTypes(receiver).iterator().next().erasure();
        }
        return new ReferenceTypeImpl(
                typeSolver.solveType(Class.class.getCanonicalName()),
                Collections.singletonList(ResolvedWildcard.extendsBound(erasure)));
    }

    /** The anonymous class that the expression declares, when it is an instance creation with a class body. */
    public Optional<ResolvedReferenceTypeDeclaration> anonymousClassDeclaredBy(Expression expression) {
        Expression inner = expression;
        while (inner instanceof EnclosedExpr) {
            inner = ((EnclosedExpr) inner).getInner();
        }
        boolean isAnonymousClass = inner instanceof ObjectCreationExpr
                && ((ObjectCreationExpr) inner).getAnonymousClassBody().isPresent();
        return isAnonymousClass
                ? Optional.of(new JavaParserAnonymousClassDeclaration((ObjectCreationExpr) inner, typeSolver))
                : Optional.empty();
    }

    /**
     * The methods of {@code MethodHandle} and {@code VarHandle} that are native and take a single {@code Object...}
     * parameter (JLS §15.12.3). The declaration does not tell whether a method is native: all the methods of
     * {@code VarHandle} with that parameter are, and only two of {@code MethodHandle}.
     */
    private static boolean isSignaturePolymorphic(ResolvedMethodDeclaration method) {
        if (method.getNumberOfParams() != 1 || !method.hasVariadicParameter()) {
            return false;
        }
        String declaringType = method.declaringType().getQualifiedName();
        return VAR_HANDLE.equals(declaringType)
                || (METHOD_HANDLE.equals(declaringType)
                        && SIGNATURE_POLYMORPHIC_METHODS_OF_METHOD_HANDLE.contains(method.getName()));
    }

    /**
     * The type of a call to a signature polymorphic method that is declared to return {@code Object} depends on
     * where the call is: void as a statement, the erasure of the type of the cast as the operand of a cast
     * (JLS §15.12.3).
     */
    private ResolvedType typeOfSignaturePolymorphicCall(MethodCallExpr call, ResolvedMethodDeclaration method) {
        ResolvedType declaredType = method.getReturnType();
        if (!declaredType.isReferenceType() || !declaredType.asReferenceType().isJavaLangObject()) {
            return declaredType;
        }
        Node parent = demandParentNode(call);
        if (parent instanceof CastExpr) {
            return convertToUsage(((CastExpr) parent).getType()).erasure();
        }
        // the body of a lambda is represented by a statement too, even when it is an expression
        boolean isStatement = parent instanceof ExpressionStmt && !(demandParentNode(parent) instanceof LambdaExpr);
        return isStatement ? ResolvedVoidType.INSTANCE : declaredType;
    }

    public ResolvedReferenceTypeDeclaration getTypeDeclaration(Node node) {
        if (node instanceof TypeDeclaration) {
            return getTypeDeclaration((TypeDeclaration) node);
        }
        if (node instanceof ObjectCreationExpr) {
            return new JavaParserAnonymousClassDeclaration((ObjectCreationExpr) node, typeSolver);
        }
        if (node instanceof EnumConstantDeclaration) {
            return new JavaParserAnonymousClassDeclaration((EnumConstantDeclaration) node, typeSolver);
        }
        throw new IllegalArgumentException();
    }

    public ResolvedReferenceTypeDeclaration getTypeDeclaration(
            ClassOrInterfaceDeclaration classOrInterfaceDeclaration) {
        return symbolResolver.toTypeDeclaration(classOrInterfaceDeclaration);
    }

    /**
     * "this" inserted in the given point, which type would have?
     */
    public ResolvedType getTypeOfThisIn(Node node) {
        // TODO consider static methods
        if (node instanceof ClassOrInterfaceDeclaration) {
            return new ReferenceTypeImpl(getTypeDeclaration((ClassOrInterfaceDeclaration) node));
        }
        if (node instanceof RecordDeclaration) {
            return new ReferenceTypeImpl(getTypeDeclaration((RecordDeclaration) node));
        }
        if (node instanceof EnumDeclaration) {
            JavaParserEnumDeclaration enumDeclaration =
                    new JavaParserEnumDeclaration((EnumDeclaration) node, typeSolver);
            return new ReferenceTypeImpl(enumDeclaration);
        }
        if (node instanceof ObjectCreationExpr
                && ((ObjectCreationExpr) node).getAnonymousClassBody().isPresent()) {
            JavaParserAnonymousClassDeclaration anonymousDeclaration =
                    new JavaParserAnonymousClassDeclaration((ObjectCreationExpr) node, typeSolver);
            return new ReferenceTypeImpl(anonymousDeclaration);
        }
        Node parent = demandParentNode(node);
        if (parent instanceof EnumConstantDeclaration && node instanceof BodyDeclaration) {
            // in the class body of an enum constant, not in its arguments
            return new ReferenceTypeImpl(
                    new JavaParserAnonymousClassDeclaration((EnumConstantDeclaration) parent, typeSolver));
        }
        return getTypeOfThisIn(parent);
    }

    public ResolvedReferenceTypeDeclaration getTypeDeclaration(TypeDeclaration<?> typeDeclaration) {
        return symbolResolver.toTypeDeclaration(typeDeclaration);
    }

    /**
     * Convert a {@link Class} into the corresponding {@link ResolvedType}.
     *
     * @param clazz The class to be converted.
     *
     * @return The class resolved.
     *
     * @deprecated instead consider SymbolSolver.classToResolvedType(Class<?> clazz)
     */
    @Deprecated
    public ResolvedType classToResolvedType(Class<?> clazz) {
        Solver symbolSolver = new SymbolSolver(new ReflectionTypeSolver());
        return symbolSolver.classToResolvedType(clazz);
    }
}
