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

import static com.github.javaparser.ast.expr.Expression.EXCLUDE_ENCLOSED_EXPR;
import static com.github.javaparser.ast.expr.Expression.IS_NOT_ENCLOSED_EXPR;
import static com.github.javaparser.ast.stmt.SwitchEntry.Type.THROWS_STATEMENT;
import static com.github.javaparser.resolution.Navigator.demandParentNode;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.DataKey;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.EnumConstantDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.*;
import com.github.javaparser.ast.stmt.ExplicitConstructorInvocationStmt;
import com.github.javaparser.ast.stmt.ExpressionStmt;
import com.github.javaparser.ast.stmt.ReturnStmt;
import com.github.javaparser.ast.stmt.SwitchEntry;
import com.github.javaparser.ast.stmt.YieldStmt;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.resolution.*;
import com.github.javaparser.resolution.declarations.*;
import com.github.javaparser.resolution.declarations.ResolvedMethodDeclaration;
import com.github.javaparser.resolution.logic.InferenceContext;
import com.github.javaparser.resolution.logic.MethodResolutionLogic;
import com.github.javaparser.resolution.model.SymbolReference;
import com.github.javaparser.resolution.model.Value;
import com.github.javaparser.resolution.model.typesystem.LazyType;
import com.github.javaparser.resolution.model.typesystem.NullType;
import com.github.javaparser.resolution.model.typesystem.ReferenceTypeImpl;
import com.github.javaparser.resolution.promotion.ConditionalExprHandler;
import com.github.javaparser.resolution.types.ResolvedArrayType;
import com.github.javaparser.resolution.types.ResolvedPrimitiveType;
import com.github.javaparser.resolution.types.ResolvedReferenceType;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.symbolsolver.resolution.SymbolSolver;
import com.github.javaparser.symbolsolver.resolution.promotion.ConditionalExprResolver;
import com.github.javaparser.symbolsolver.resolution.promotion.ReferenceConditionalExprHandler;
import com.github.javaparser.symbolsolver.resolution.typeinference.FunctionType;
import com.github.javaparser.symbolsolver.resolution.typeinference.InvocationType;
import com.github.javaparser.symbolsolver.resolution.typeinference.LeastUpperBoundLogic;
import com.github.javaparser.symbolsolver.resolution.typeinference.TypeHelper;
import com.github.javaparser.symbolsolver.resolution.typeinference.TypeInference;
import com.github.javaparser.utils.Log;
import com.google.common.collect.ImmutableList;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

public class TypeExtractor extends DefaultVisitorAdapter {

    private static final String JAVA_LANG_STRING = String.class.getCanonicalName();
    /** Marks a poly expression while its target type is computed. */
    private static final DataKey<Boolean> TARGET_TYPE_BEING_COMPUTED = new DataKey<Boolean>() {};
    /** The element that an annotation with a single value sets, as in {@code @Target({TYPE})} (JLS §9.7.3). */
    private static final String SINGLE_ELEMENT_OF_ANNOTATION = "value";

    private final ResolvedType stringReferenceType;

    private TypeSolver typeSolver;
    private JavaParserFacade facade;
    private final TargetType targetType;

    public TypeExtractor(TypeSolver typeSolver, JavaParserFacade facade) {
        this.typeSolver = typeSolver;
        this.facade = facade;
        this.targetType = new TargetType(facade);
        // pre-calculate the String reference (optimization)
        // consider a LazyType to avoid having to systematically declare a ReflectionTypeSolver
        stringReferenceType = new LazyType(v -> new ReferenceTypeImpl(typeSolver.solveType(JAVA_LANG_STRING)));
    }

    @Override
    public ResolvedType visit(VariableDeclarator node, Boolean solveLambdas) {
        if (demandParentNode(node) instanceof FieldDeclaration) {
            return facade.convertToUsage(node.getType());
        }
        if (demandParentNode(node) instanceof VariableDeclarationExpr) {
            return facade.convertToUsage(node.getType());
        }
        throw new UnsupportedOperationException(
                demandParentNode(node).getClass().getCanonicalName());
    }

    @Override
    public ResolvedType visit(Parameter node, Boolean solveLambdas) {
        if (node.getType().isUnknownType()) {
            throw new IllegalStateException("Parameter has unknown type: " + node);
        }
        return facade.convertToUsage(node.getType());
    }

    @Override
    public ResolvedType visit(ArrayAccessExpr node, Boolean solveLambdas) {
        ResolvedType arrayUsageType = node.getName().accept(this, solveLambdas);
        if (arrayUsageType.isArray()) {
            return typeOfVariable(node, arrayUsageType.asArrayType().getComponentType());
        }
        return arrayUsageType;
    }

    @Override
    public ResolvedType visit(ArrayCreationExpr node, Boolean solveLambdas) {
        ResolvedType res = facade.convertToUsage(node.getElementType(), JavaParserFactory.getContext(node, typeSolver));
        for (int i = 0; i < node.getLevels().size(); i++) {
            res = new ResolvedArrayType(res);
        }
        return res;
    }

    /**
     * An array initializer has no type of its own: it has the type of the array it initializes (JLS §10.6), which
     * is the type of the variable, of the array creation expression or of the annotation element (JLS §9.6.1) or,
     * for a nested initializer, the component type of the enclosing one.
     */
    @Override
    public ResolvedType visit(ArrayInitializerExpr node, Boolean solveLambdas) {
        Node parent = demandParentNode(node);
        if (parent instanceof VariableDeclarator) {
            return facade.convertToUsage(((VariableDeclarator) parent).getType());
        }
        if (parent instanceof ArrayCreationExpr) {
            return parent.accept(this, solveLambdas);
        }
        if (parent instanceof ArrayInitializerExpr) {
            ResolvedType typeOfEnclosingInitializer = parent.accept(this, solveLambdas);
            if (typeOfEnclosingInitializer.isArray()) {
                return typeOfEnclosingInitializer.asArrayType().getComponentType();
            }
        }
        if (parent instanceof SingleMemberAnnotationExpr) {
            return typeOfAnnotationElement((AnnotationExpr) parent, SINGLE_ELEMENT_OF_ANNOTATION);
        }
        if (parent instanceof MemberValuePair) {
            return typeOfAnnotationElement(
                    (AnnotationExpr) demandParentNode(parent), ((MemberValuePair) parent).getNameAsString());
        }
        throw new UnsupportedOperationException(
                "Array initializer in " + parent.getClass().getCanonicalName());
    }

    private ResolvedType typeOfAnnotationElement(AnnotationExpr annotation, String elementName) {
        return annotation.resolve().getAnnotationMembers().stream()
                .filter(element -> element.getName().equals(elementName))
                .findFirst()
                .orElseThrow(() -> new UnsolvedSymbolException(elementName))
                .getType();
    }

    @Override
    public ResolvedType visit(AssignExpr node, Boolean solveLambdas) {
        return node.getTarget().accept(this, solveLambdas).capture();
    }

    /**
     * The type of an expression that denotes a variable is the type of the variable after capture conversion
     * (JLS §6.5.6, §15.10.3, §15.11.1), except on the left-hand side of an assignment, where the value assigned must
     * be compatible with the type of the variable itself (JLS §15.26).
     */
    private static ResolvedType typeOfVariable(Expression expression, ResolvedType typeOfVariable) {
        return isTargetOfAssignment(expression) ? typeOfVariable : typeOfVariable.capture();
    }

    private static boolean isTargetOfAssignment(Expression expression) {
        Node parent = demandParentNode(expression, IS_NOT_ENCLOSED_EXPR);
        return parent instanceof AssignExpr
                && EXCLUDE_ENCLOSED_EXPR.apply(((AssignExpr) parent).getTarget()) == expression;
    }

    @Override
    public ResolvedType visit(BinaryExpr node, Boolean solveLambdas) {
        switch (node.getOperator()) {
            case PLUS:
            case MINUS:
            case DIVIDE:
            case MULTIPLY:
            case REMAINDER:
            case BINARY_AND:
            case BINARY_OR:
            case XOR:
                return facade.getBinaryTypeConcrete(node.getLeft(), node.getRight(), solveLambdas, node.getOperator());
            case LESS_EQUALS:
            case LESS:
            case GREATER:
            case GREATER_EQUALS:
            case EQUALS:
            case NOT_EQUALS:
            case OR:
            case AND:
                return ResolvedPrimitiveType.BOOLEAN;
            case SIGNED_RIGHT_SHIFT:
            case UNSIGNED_RIGHT_SHIFT:
            case LEFT_SHIFT:
                ResolvedType rt = node.getLeft().accept(this, solveLambdas);
                // apply unary primitive promotion
                return ResolvedPrimitiveType.unp(rt);
            default:
                throw new UnsupportedOperationException(
                        "Operator " + node.getOperator().name());
        }
    }

    @Override
    public ResolvedType visit(CastExpr node, Boolean solveLambdas) {
        return facade.convertToUsage(node.getType(), JavaParserFactory.getContext(node, typeSolver));
    }

    @Override
    public ResolvedType visit(ClassExpr node, Boolean solveLambdas) {
        // JLS 15.8.2: the type argument is the type itself, boxed if it is primitive, and Void for void.class
        ResolvedType type = facade.convertToUsage(node.getType());
        if (type.isPrimitive()) {
            type = TypeHelper.toBoxedType(type.asPrimitive(), typeSolver);
        } else if (type.isVoid()) {
            type = new ReferenceTypeImpl(typeSolver.solveType(Void.class.getCanonicalName()));
        }
        return new ReferenceTypeImpl(typeSolver.solveType(Class.class.getCanonicalName()), ImmutableList.of(type));
    }

    /*
     * The conditional operator has three operand expressions. ? appears between the first and second expressions, and
     * : appears between the second and third expressions.
     * There are three kinds of conditional expressions, classified according to the second and third operand
     * expressions: boolean conditional expressions, numeric conditional expressions, and reference conditional
     * expressions.
     * The classification rules are as follows:
     * 1/ If both the second and the third operand expressions are boolean expressions, the conditional expression is a
     * boolean conditional expression.
     * 2/ If both the second and the third operand expressions are numeric expressions, the conditional expression is a
     * numeric conditional expression.
     * 3/ Otherwise, the conditional expression is a reference conditional expression
     */
    @Override
    public ResolvedType visit(ConditionalExpr node, Boolean solveLambdas) {
        ResolvedType thenExpr = node.getThenExpr().accept(this, solveLambdas);
        ResolvedType elseExpr = node.getElseExpr().accept(this, solveLambdas);

        ConditionalExprHandler rce =
                ConditionalExprResolver.getConditionExprHandler(node, thenExpr, elseExpr, typeSolver);
        if (rce instanceof ReferenceConditionalExprHandler) {
            // In an assignment or invocation context a reference conditional expression is a poly expression,
            // and its type is its target type (JLS §15.25.3)
            Optional<ResolvedType> targetType = targetTypeOf(node);
            if (targetType.isPresent()) {
                return targetType.get();
            }
        }
        try {
            return rce.resolveType();
        } catch (UnsupportedOperationException e) {
            // There is nothing to do because, for the moment, we want to run actual implementation
        }
        return node.getThenExpr().accept(this, solveLambdas);
    }

    /**
     * The target type of a poly expression, or empty when it has none or when it is being asked again while it is
     * computed. That happens for an argument: its target type is the type of a parameter of the method invoked,
     * and choosing that method takes the types of the arguments. The argument is then typed as a standalone
     * expression, as JLS §15.12.2.1 does to choose the method.
     */
    private Optional<ResolvedType> targetTypeOf(Expression polyExpression) {
        if (polyExpression.containsData(TARGET_TYPE_BEING_COMPUTED)) {
            return Optional.empty();
        }
        polyExpression.setData(TARGET_TYPE_BEING_COMPUTED, true);
        try {
            return targetType.of(polyExpression);
        } finally {
            polyExpression.removeData(TARGET_TYPE_BEING_COMPUTED);
        }
    }

    private boolean isCompatible(ResolvedType resolvedType, ResolvedPrimitiveType primitiveType) {
        return (resolvedType.isPrimitive() && resolvedType.asPrimitive().equals(primitiveType))
                || (resolvedType.isReferenceType()
                        && resolvedType.asReferenceType().isUnboxableTo(primitiveType));
    }

    @Override
    public ResolvedType visit(EnclosedExpr node, Boolean solveLambdas) {
        return node.getInner().accept(this, solveLambdas);
    }

    /**
     * Java Parser can't differentiate between packages, internal types, and fields.
     * All three are lumped together into FieldAccessExpr. We need to differentiate them.
     */
    private ResolvedType solveDotExpressionType(ResolvedReferenceTypeDeclaration parentType, FieldAccessExpr node) {
        // Fields and internal type declarations cannot have the same name.

        if (parentType.isEnum()
                && parentType.asEnum().hasEnumConstant(node.getName().getId())) {
            return parentType.asEnum().getEnumConstant(node.getName().getId()).getType();
        }
        if (parentType.hasField(node.getName().getId())) {
            return typeOfVariable(
                    node, parentType.getField(node.getName().getId()).getType());
        }
        if (parentType.hasInternalType(node.getName().getId())) {
            return new ReferenceTypeImpl(
                    parentType.getInternalType(node.getName().getId()));
        }
        throw new UnsolvedSymbolException(node.getName().getId());
    }

    @Override
    public ResolvedType visit(FieldAccessExpr node, Boolean solveLambdas) {
        // We should understand if this is a static access
        if (node.getScope() instanceof NameExpr || node.getScope() instanceof FieldAccessExpr) {
            Expression staticValue = node.getScope();
            SymbolReference<ResolvedTypeDeclaration> typeAccessedStatically =
                    JavaParserFactory.getContext(node, typeSolver).solveType(staticValue.toString());
            if (typeAccessedStatically.isSolved()) {
                // TODO here maybe we have to substitute type typeParametersValues
                return solveDotExpressionType(
                        typeAccessedStatically.getCorrespondingDeclaration().asReferenceType(), node);
            }
        } else if (node.getScope() instanceof ThisExpr) {
            // If we are accessing through a 'this' expression, first resolve the type
            // corresponding to 'this'
            SymbolReference<ResolvedTypeDeclaration> solve = facade.solve((ThisExpr) node.getScope());
            // If found get it's declaration and get the field in there
            if (solve.isSolved()) {
                ResolvedTypeDeclaration correspondingDeclaration = solve.getCorrespondingDeclaration();
                if (correspondingDeclaration instanceof ResolvedReferenceTypeDeclaration) {
                    return solveDotExpressionType(correspondingDeclaration.asReferenceType(), node);
                }
            }

        } else if (node.getScope().toString().indexOf('.') > 0) {
            // try to find fully qualified name
            SymbolReference<ResolvedReferenceTypeDeclaration> sr =
                    typeSolver.tryToSolveType(node.getScope().toString());
            if (sr.isSolved()) {
                return solveDotExpressionType(sr.getCorrespondingDeclaration(), node);
            }
        }
        Optional<Value> value = Optional.empty();
        try {
            value = createSolver().solveSymbolAsValue(node.getName().getId(), node);
        } catch (UnsolvedSymbolException use) {
            // This node may have a package name as part of its fully qualified name.
            // We should solve for the type declaration inside this package.
            SymbolReference<ResolvedReferenceTypeDeclaration> sref = typeSolver.tryToSolveType(node.toString());
            if (sref.isSolved()) {
                return new ReferenceTypeImpl(sref.getCorrespondingDeclaration());
            }
        }
        if (value.isPresent()) {
            return typeOfVariable(node, value.get().getType());
        }
        throw new UnsolvedSymbolException(node.getName().getId());
    }

    @Override
    public ResolvedType visit(InstanceOfExpr node, Boolean solveLambdas) {
        return ResolvedPrimitiveType.BOOLEAN;
    }

    @Override
    public ResolvedType visit(StringLiteralExpr node, Boolean solveLambdas) {
        return stringReferenceType;
    }

    @Override
    public ResolvedType visit(TextBlockLiteralExpr node, Boolean solveLambdas) {
        return stringReferenceType;
    }

    @Override
    public ResolvedType visit(IntegerLiteralExpr node, Boolean solveLambdas) {
        return ResolvedPrimitiveType.INT;
    }

    @Override
    public ResolvedType visit(LongLiteralExpr node, Boolean solveLambdas) {
        return ResolvedPrimitiveType.LONG;
    }

    @Override
    public ResolvedType visit(CharLiteralExpr node, Boolean solveLambdas) {
        return ResolvedPrimitiveType.CHAR;
    }

    @Override
    public ResolvedType visit(DoubleLiteralExpr node, Boolean solveLambdas) {
        if (node.getValue().toLowerCase(Locale.ROOT).endsWith("f")) {
            return ResolvedPrimitiveType.FLOAT;
        }
        return ResolvedPrimitiveType.DOUBLE;
    }

    @Override
    public ResolvedType visit(BooleanLiteralExpr node, Boolean solveLambdas) {
        return ResolvedPrimitiveType.BOOLEAN;
    }

    @Override
    public ResolvedType visit(NullLiteralExpr node, Boolean solveLambdas) {
        return NullType.INSTANCE;
    }

    @Override
    public ResolvedType visit(MethodCallExpr node, Boolean solveLambdas) {
        // the type of the invocation is its return type after capture conversion (JLS §15.12.3)
        Optional<InvocationType> invocationType = invocationType(node, solveLambdas);
        if (invocationType.isPresent()) {
            ResolvedMethodDeclaration method =
                    (ResolvedMethodDeclaration) invocationType.get().getMethod();
            return facade.returnTypeGivenByTheCall(node, method)
                    .orElse(invocationType.get().getReturnType())
                    .capture();
        }
        return facade.solveMethodAsUsage(node).returnType().capture();
    }

    /** Marks a method call while the inference that starts from it is running. */
    private static final DataKey<Boolean> INFERENCE_IN_PROGRESS = new DataKey<Boolean>() {};

    /**
     * The invocation type of a method call (JLS §15.12.2.6), from the type inference of the JLS.
     *
     * <ul>
     * <li>With lambdas solved, the inference starts from the outermost call that this one depends on, and the
     * result is stored in every call that took part.</li>
     * <li>Without, the call is taken alone and its lambda arguments are ignored: this is the type used to choose
     * the method of an enclosing call.</li>
     * </ul>
     *
     * @return empty when the bounds cannot be resolved
     */
    Optional<InvocationType> invocationType(Expression call, boolean solveLambdas) {
        if (call.containsData(InvocationType.OF_CALL)) {
            return call.getData(InvocationType.OF_CALL);
        }
        Expression root = solveLambdas ? outermostInvocation(call) : call;
        TypeInference typeInference = new TypeInference(typeSolver);
        if (!solveLambdas || root.containsData(INFERENCE_IN_PROGRESS) || root.containsData(InvocationType.OF_CALL)) {
            return invocationTypeAlone(call);
        }
        root.setData(INFERENCE_IN_PROGRESS, true);
        try {
            Optional<Map<Expression, InvocationType>> types = typeInference.invocationTypes(
                    root, () -> targetType.of(root), true, targetType.isArgumentOrResultOfLambda(root));
            root.setData(InvocationType.OF_CALL, Optional.empty());
            types.ifPresent(inferred -> inferred.forEach(
                    (invocation, type) -> invocation.setData(InvocationType.OF_CALL, Optional.of(type))));
        } catch (UnsolvedSymbolException e) {
            // A symbol of an enclosing invocation is not found, as unknown in unknown.use(names.size()), when
            // the class of unknown is not available: names.size() is typed alone
            if (root == call) {
                throw e;
            }
            root.setData(InvocationType.OF_CALL, Optional.empty());
            return invocationTypeAlone(call);
        } finally {
            root.removeData(INFERENCE_IN_PROGRESS);
        }
        return call.findData(InvocationType.OF_CALL).orElse(Optional.empty());
    }

    /** The invocation type of a call without its context and without its lambda arguments. */
    private Optional<InvocationType> invocationTypeAlone(Expression call) {
        return new TypeInference(typeSolver)
                .invocationTypes(call, Optional::empty, false, true)
                .map(types -> types.get(call));
    }

    /** The call whose inference decides the type of this one: itself, when it is not nested in another call. */
    private Expression outermostInvocation(Expression call) {
        return targetType
                .enclosingInvocation(call)
                .map(this::outermostInvocation)
                .orElse(call);
    }

    @Override
    public ResolvedType visit(NameExpr node, Boolean solveLambdas) {
        Log.trace("getType on name expr %s", () -> node);
        Optional<Value> value = createSolver().solveSymbolAsValue(node.getName().getId(), node);
        if (!value.isPresent()) {
            throw new UnsolvedSymbolException("Solving " + node, node.getName().getId());
        }
        return typeOfVariable(node, value.get().getType());
    }

    @Override
    public ResolvedType visit(TypeExpr node, Boolean solveLambdas) {
        Log.trace("getType on type expr %s", () -> node);
        if (node.getType() instanceof ClassOrInterfaceType) {
            ClassOrInterfaceType classOrInterfaceType = (ClassOrInterfaceType) node.getType();
            String nameWithScope = classOrInterfaceType.getNameWithScope();

            // JLS 15.13 - ReferenceType :: [TypeArguments] Identifier
            // The type can be a type variable, as in T::compareTo, and without type arguments it is a raw type
            Context context = JavaParserFactory.getContext(classOrInterfaceType, typeSolver);
            if (context.solveType(nameWithScope).isSolved()) {
                return facade.convertToUsage(classOrInterfaceType, context);
            }

            // JLS 15.13 - ExpressionName :: [TypeArguments] Identifier
            Optional<ResolvedType> typeOfExpressionName = typeOfExpressionName(classOrInterfaceType, node);
            if (typeOfExpressionName.isPresent()) {
                return typeOfExpressionName.get().capture();
            }

            throw new UnsolvedSymbolException(
                    "Solving " + node, classOrInterfaceType.getName().getId());
        } else if (node.getType().isArrayType()) {
            // JLS 15.13 - ArrayType :: new, and ReferenceType :: Identifier with an array type (e.g. int[]::clone)
            return facade.convertToUsage(node.getType(), JavaParserFactory.getContext(node, typeSolver));
        } else {
            throw new UnsupportedOperationException(node.getType().getClass().getCanonicalName());
        }
    }

    /**
     * The type of an expression name that the parser gave as a type, as {@code a} or {@code A.b.c} in
     * {@code a::m} and {@code A.b.c::m}. JLS 6.5.6:
     * <ul>
     *     <li>a simple name is a variable in scope;</li>
     *     <li>a qualified name {@code Q.Id} is the field {@code Id} of the type that Q is, or that Q has.</li>
     * </ul>
     *
     * @param name the name
     * @param node the node where the name is used
     */
    private Optional<ResolvedType> typeOfExpressionName(ClassOrInterfaceType name, Node node) {
        if (!name.getScope().isPresent()) {
            return createSolver()
                    .solveSymbolAsValue(name.getNameAsString(), node)
                    .map(Value::getType);
        }
        ClassOrInterfaceType qualifier = name.getScope().get();
        SymbolReference<ResolvedTypeDeclaration> typeOfQualifier =
                JavaParserFactory.getContext(node, typeSolver).solveType(qualifier.getNameWithScope());
        Optional<ResolvedType> qualifierType = typeOfQualifier.isSolved()
                ? Optional.of(new ReferenceTypeImpl(
                        typeOfQualifier.getCorrespondingDeclaration().asReferenceType()))
                : typeOfExpressionName(qualifier, node);
        return qualifierType
                .filter(ResolvedType::isReferenceType)
                .flatMap(type -> typeOfField(type.asReferenceType(), name.getNameAsString()));
    }

    private static Optional<ResolvedType> typeOfField(ResolvedReferenceType type, String name) {
        Optional<ResolvedReferenceTypeDeclaration> declaration = type.getTypeDeclaration();
        if (declaration.isPresent()
                && declaration.get().isEnum()
                && declaration.get().asEnum().hasEnumConstant(name)) {
            return Optional.of(declaration.get().asEnum().getEnumConstant(name).getType());
        }
        return type.getFieldType(name);
    }

    @Override
    public ResolvedType visit(SwitchExpr node, Boolean solveLambdas) {
        NodeList<SwitchEntry> entries = node.getEntries();

        Set<ResolvedType> resolvedEntryTypes = entries.stream()
                .map(entry -> {
                    switch (entry.getType()) {
                        case EXPRESSION:
                            // "case L -> e;" - the result is the expression value.
                            // The expression is wrapped in a single ExpressionStmt
                            return entry.getStatements()
                                    .getFirst()
                                    .map(statement -> statement.accept(this, solveLambdas))
                                    .orElseThrow(() -> new IllegalStateException("Empty switch entry"));
                        case BLOCK:
                            // "case L -> { ... yield e; }" - the result is the yielded value
                            // The block is wrapped in a single BlockStmt, search within it for yield
                            // Blocks may not have a yield if they throw, so return null in that case
                            return entry.getStatements()
                                    .getFirst()
                                    .flatMap(block -> findYieldForSwitch(block, node))
                                    .map(YieldStmt::getExpression)
                                    .map(expr -> expr.accept(this, solveLambdas))
                                    .orElse(null);
                        case STATEMENT_GROUP:
                            // "case L: ... yield e;" - colon-style with yield
                            // Search all of them for yield
                            // Some groups may not have yield (e.g., fall-through or throw), so return null
                            return entry.getStatements().stream()
                                    .map(stmt -> findYieldForSwitch(stmt, node))
                                    .filter(Optional::isPresent)
                                    .map(Optional::get)
                                    .findFirst()
                                    .map(YieldStmt::getExpression)
                                    .map(expr -> expr.accept(this, solveLambdas))
                                    .orElse(null);
                        case THROWS_STATEMENT:
                            // Throwing statements do not contribute to the computation of the type of the switch
                            // expression
                            return null;
                        default:
                            throw new IllegalStateException("Unsupported switch entry type: " + entry.getType());
                    }
                })
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));

        if (resolvedEntryTypes.isEmpty()) {
            // Should not happen because of prior validation
            throw new IllegalStateException("Invalid switch expression with no result expressions");
        }

        // JLS 15.28.1 - Determine the type of the switch expression

        if (resolvedEntryTypes.size() == 1) {
            // If the result expressions all have the same type then that is the type of the switch expression
            return resolvedEntryTypes.iterator().next();
        }

        if (resolvedEntryTypes.stream()
                .allMatch(type -> type.isPrimitive() && type.asPrimitive().isBoolean()
                        || type.isReferenceType()
                                && type.asReferenceType().isUnboxableTo(ResolvedPrimitiveType.BOOLEAN))) {
            // If the type of each result expression is boolean or Boolean the switch expression has type boolean.
            return ResolvedPrimitiveType.BOOLEAN;
        }

        if (resolvedEntryTypes.stream().allMatch(ResolvedType::isNumericType)) {
            // If the type of each result expression is convertible to a numeric type,
            // then the switch type is determined by applying numeric promotion
            return resolvedEntryTypes.stream()
                    .map(type -> type.isReferenceType()
                                    && type.asReferenceType().isUnboxable()
                            ? type.asReferenceType().toUnboxedType().get().asPrimitive()
                            : type.asPrimitive())
                    .reduce(ResolvedPrimitiveType::bnp)
                    .orElseThrow(() -> new IllegalStateException("Unexpected error in numeric promotion"));
        }

        // Otherwise, boxing conversion is applied to each result expression that has a primitive type,
        // after which the type is the least upper bound of the types of the result expressions.
        Set<ResolvedType> boxedTypes = resolvedEntryTypes.stream()
                .map(type -> type.isPrimitive() ? TypeHelper.toBoxedType(type.asPrimitive(), typeSolver) : type)
                .collect(Collectors.toCollection(LinkedHashSet::new));

        return LeastUpperBoundLogic.of(typeSolver).lub(boxedTypes);
    }

    /**
     * Finds the first YieldStmt that belongs to the given SwitchExpr (not to a nested switch).
     */
    private Optional<YieldStmt> findYieldForSwitch(Node searchRoot, SwitchExpr targetSwitch) {
        return searchRoot.findFirst(YieldStmt.class, yieldStmt -> yieldStmt
                .findAncestor(SwitchExpr.class)
                .map(ancestor -> ancestor == targetSwitch)
                .orElse(false));
    }

    @Override
    public ResolvedType visit(ExpressionStmt node, Boolean solveLambdas) {
        return node.getExpression().accept(this, solveLambdas);
    }

    @Override
    public ResolvedType visit(ObjectCreationExpr node, Boolean solveLambdas) {
        ResolvedType type = facade.convertToUsage(node.getType());
        if (!node.getType().isUsingDiamondOperator()) {
            return type;
        }
        // The type arguments are inferred (JLS §15.9.3). The type stays the raw class when they are not known:
        // the constructor is not found, or the bounds cannot be resolved.
        return invocationType(node, solveLambdas)
                .map(InvocationType::getReturnType)
                .orElse(type);
    }

    @Override
    public ResolvedType visit(ThisExpr node, Boolean solveLambdas) {
        // If 'this' is prefixed by a class eg. MyClass.this
        if (node.getTypeName().isPresent()) {
            // Get the class name
            String className = node.getTypeName().get().asString();
            // Attempt to resolve locally in Compilation unit
            // first try a buttom/up approach
            try {
                return new ReferenceTypeImpl(facade.getTypeDeclaration(facade.findContainingTypeDecl(node, className)));
            } catch (IllegalStateException e) {
                // trying another approach from type solver
                Optional<CompilationUnit> cu = node.findAncestor(CompilationUnit.class);
                SymbolReference<ResolvedReferenceTypeDeclaration> clazz = typeSolver.tryToSolveType(className);
                if (clazz.isSolved()) {
                    return new ReferenceTypeImpl(clazz.getCorrespondingDeclaration());
                }
            }
        }
        return new ReferenceTypeImpl(
                facade.getTypeDeclaration(facade.findContainingTypeDeclOrObjectCreationExpr(node)));
    }

    @Override
    public ResolvedType visit(SuperExpr node, Boolean solveLambdas) {
        // If 'super' is prefixed by a class eg. MyClass.this
        if (node.getTypeName().isPresent()) {
            String className = node.getTypeName().get().asString();
            SymbolReference<ResolvedTypeDeclaration> resolvedTypeNameRef =
                    JavaParserFactory.getContext(node, typeSolver).solveType(className);
            if (resolvedTypeNameRef.isSolved()) {
                // Cfr JLS $15.12.1
                ResolvedTypeDeclaration resolvedTypeName = resolvedTypeNameRef.getCorrespondingDeclaration();
                if (resolvedTypeName.isInterface()) {
                    return new ReferenceTypeImpl(resolvedTypeName.asInterface());
                }
                if (resolvedTypeName.isClass()) {
                    // TODO: Maybe include a presence check? e.g. in the case of `java.lang.Object` there will be no
                    // superclass.
                    return resolvedTypeName
                            .asClass()
                            .getSuperClass()
                            .orElseThrow(() -> new RuntimeException("super class unexpectedly empty"));
                }
                throw new UnsupportedOperationException(node.getClass().getCanonicalName());
            }
            throw new UnsolvedSymbolException(className);
        }

        Node containingType = facade.findContainingTypeDeclOrObjectCreationExpr(node);
        ResolvedReferenceTypeDeclaration typeOfNode = facade.getTypeDeclaration(containingType);
        if (typeOfNode instanceof ResolvedClassDeclaration) {
            // TODO: Maybe include a presence check? e.g. in the case of `java.lang.Object` there will be no superclass.
            return ((ResolvedClassDeclaration) typeOfNode)
                    .getSuperClass()
                    .orElseThrow(() -> new RuntimeException("super class unexpectedly empty"));
        }
        if (typeOfNode.isEnum()) {
            if (isInBodyOfEnumConstant(node, containingType)) {
                // JLS 8.9.1: the body of an enum constant is an anonymous class that extends the enum
                return new ReferenceTypeImpl(typeOfNode);
            }
            // JLS 8.9: the superclass of an enum E is Enum<E>
            return typeOfNode.getAncestors().stream()
                    .filter(ResolvedReferenceType::isJavaLangEnum)
                    .findFirst()
                    .orElseThrow(() -> new UnsolvedSymbolException(Enum.class.getCanonicalName()));
        }
        throw new UnsupportedOperationException(node.getClass().getCanonicalName());
    }

    /**
     * @param containingType the closest type declaration or anonymous class that contains the node
     * @return true if the node is in the body of an enum constant of that type, and not in a type declared there
     */
    private static boolean isInBodyOfEnumConstant(Node node, Node containingType) {
        return node.findAncestor(EnumConstantDeclaration.class)
                .filter(constant -> constant.getParentNode().orElse(null) == containingType)
                .isPresent();
    }

    @Override
    public ResolvedType visit(UnaryExpr node, Boolean solveLambdas) {
        switch (node.getOperator()) {
            case MINUS:
            case PLUS:
            case BITWISE_COMPLEMENT:
                return ResolvedPrimitiveType.unp(node.getExpression().accept(this, solveLambdas));
            case LOGICAL_COMPLEMENT:
                return ResolvedPrimitiveType.BOOLEAN;
            case POSTFIX_DECREMENT:
            case PREFIX_DECREMENT:
            case POSTFIX_INCREMENT:
            case PREFIX_INCREMENT:
                return node.getExpression().accept(this, solveLambdas);
            default:
                throw new UnsupportedOperationException(node.getOperator().name());
        }
    }

    @Override
    public ResolvedType visit(VariableDeclarationExpr node, Boolean solveLambdas) {
        if (node.getVariables().size() != 1) {
            throw new UnsupportedOperationException(
                    "TypeExtractor supports only one variable declaration in a variable declaration expression");
        }
        return facade.convertToUsage(node.getVariables().get(0).getType());
    }

    @Override
    public ResolvedType visit(LambdaExpr node, Boolean solveLambdas) {
        return typeOfFunctionalExpression(node, solveLambdas);
    }

    /**
     * Returns the resolved type of a method or constructor reference expression.
     *
     * <p>Per JLS §15.13, a method/constructor reference is a <em>poly expression</em>: its type
     * is the functional interface it satisfies in context, not a standalone type.  The result
     * therefore depends on where the reference appears:
     *
     * <ul>
     *   <li><b>Argument to a method call</b> – the formal parameter type of the enclosing call at
     *       the reference's position (e.g. {@code Function<String,String>} for {@code String::new}
     *       passed where a {@code Function} is expected).  When {@code solveLambdas=true}, the type
     *       is further refined via {@link InferenceContext} using the functional method's return
     *       type.</li>
     *   <li><b>Variable initializer</b> – the declared type of the variable.</li>
     *   <li><b>Assignment target</b> – the type of the left-hand side expression.</li>
     * </ul>
     *
     * <h3>Constructor references ({@code ::new})</h3>
     * <p>Constructor references were previously short-circuited to return the constructed type
     * directly (e.g. {@code String} for {@code String::new}).  This was wrong: the constructed
     * type is the <em>return type</em> of the referenced constructor, not the type of the
     * reference expression itself.  Constructor references now fall through to the same
     * context-based logic used for ordinary method references.
     *
     * <p>One special case remains: when {@code solveLambdas=true}, the inference step that calls
     * {@link JavaParserFacade#toMethodUsage} to obtain the actual return type of the referenced
     * callable is <em>skipped</em> for {@code ::new}.  {@code toMethodUsage} looks up methods by
     * name via {@code getAllMethods()}, which never contains constructors.  Skipping is safe
     * because a constructor always returns the constructed type, which equals the functional
     * interface's return type — so the inference pair {@code (formal, actual)} would carry no new
     * information.
     *
     * @param node        the method/constructor reference expression to type-check
     * @param solveLambdas when {@code true}, perform full inference; when {@code false}, return
     *                     the raw formal parameter type from the enclosing declaration
     * @return the resolved type of the reference expression in its context
     * @throws UnsolvedSymbolException      if the enclosing method call cannot be resolved
     * @throws UnsupportedOperationException if the reference appears in an unsupported context
     */
    @Override
    public ResolvedType visit(MethodReferenceExpr node, Boolean solveLambdas) {
        return typeOfFunctionalExpression(node, solveLambdas);
    }

    /**
     * The type of a lambda or of a method reference: the ground type of its target type (JLS §15.27.3, §15.13.2).
     * Without solving lambdas, it is the target type as declared.
     */
    private ResolvedType typeOfFunctionalExpression(Expression node, boolean solveLambdas) {
        ResolvedType target = targetTypeOfFunctionalExpression(node, solveLambdas);
        return solveLambdas ? new TypeInference(typeSolver).groundTargetType(node, target) : target;
    }

    /** What is not found when this(...) or super(...) has no applicable constructor. */
    private static final String CONSTRUCTOR = "constructor";

    private ResolvedType targetTypeOfFunctionalExpression(Expression node, boolean solveLambdas) {
        Node parentNode = demandParentNode(node, IS_NOT_ENCLOSED_EXPR);
        if (parentNode instanceof MethodCallExpr) {
            MethodCallExpr call = (MethodCallExpr) parentNode;
            int position = getParamPos(node);
            Optional<InvocationType> invocationType = solveLambdas ? invocationType(call, true) : Optional.empty();
            if (invocationType.isPresent()) {
                return invocationType.get().getTargetTypesOfArguments().get(position);
            }
            SymbolReference<ResolvedMethodDeclaration> method = facade.solve(call, false);
            if (!method.isSolved()) {
                throw new UnsolvedSymbolException(
                        parentNode.toString(), call.getName().getId());
            }
            ResolvedMethodDeclaration declaration = method.getCorrespondingDeclaration();
            ResolvedType declared = typeOfParameterReceiving(declaration, position);
            return declaration.isStatic() || !solveLambdas
                    ? declared
                    : targetType.asMemberOfReceiver(declared, declaration, call);
        }
        if (parentNode instanceof ObjectCreationExpr) {
            ObjectCreationExpr creation = (ObjectCreationExpr) parentNode;
            Optional<InvocationType> invocationType = solveLambdas && TargetType.isInferredInvocation(creation)
                    ? invocationType(creation, true)
                    : Optional.empty();
            int position = creation.getArgumentPosition(node, EXCLUDE_ENCLOSED_EXPR);
            if (invocationType.isPresent()) {
                return invocationType.get().getTargetTypesOfArguments().get(position);
            }
            SymbolReference<ResolvedConstructorDeclaration> constructor = facade.solve(creation);
            if (!constructor.isSolved()) {
                throw new UnsolvedSymbolException(
                        parentNode.toString(), creation.getType().getName().getId());
            }
            ResolvedType declared = typeOfParameterReceiving(constructor.getCorrespondingDeclaration(), position);
            ResolvedType created = facade.convertToUsage(creation.getType());
            boolean givesTypeArguments =
                    created.isReferenceType() && !creation.getType().isUsingDiamondOperator();
            return givesTypeArguments ? TargetType.asMemberOf(declared, created.asReferenceType()) : declared;
        }
        if (parentNode instanceof ExplicitConstructorInvocationStmt) {
            ExplicitConstructorInvocationStmt invocation = (ExplicitConstructorInvocationStmt) parentNode;
            SymbolReference<ResolvedConstructorDeclaration> constructor = facade.solve(invocation);
            if (!constructor.isSolved()) {
                throw new UnsolvedSymbolException(parentNode.toString(), CONSTRUCTOR);
            }
            ResolvedType declared = typeOfParameterReceiving(
                    constructor.getCorrespondingDeclaration(),
                    invocation.getArgumentPosition(node, EXCLUDE_ENCLOSED_EXPR));
            return facade.superClassInvokedBy(invocation)
                    .map(superClass -> TargetType.asMemberOf(declared, superClass))
                    .orElse(declared);
        }
        if (parentNode instanceof VariableDeclarator) {
            return facade.convertToUsage(((VariableDeclarator) parentNode).getType());
        }
        if (parentNode instanceof AssignExpr) {
            return facade.getType(((AssignExpr) parentNode).getTarget());
        }
        if (parentNode instanceof CastExpr) {
            return facade.convertToUsage(((CastExpr) parentNode).getType());
        }
        if (parentNode instanceof ConditionalExpr) {
            return targetTypeOfFunctionalExpression((Expression) parentNode, solveLambdas);
        }
        // the result of a method, or of a lambda
        boolean isLambdaBody = parentNode instanceof ExpressionStmt
                && parentNode
                        .getParentNode()
                        .filter(LambdaExpr.class::isInstance)
                        .isPresent();
        if (parentNode instanceof ReturnStmt || isLambdaBody) {
            Optional<Node> enclosing = parentNode.findAncestor(
                    ancestor -> ancestor instanceof MethodDeclaration || ancestor instanceof LambdaExpr, Node.class);
            if (enclosing.filter(MethodDeclaration.class::isInstance).isPresent()) {
                return facade.convertToUsage(((MethodDeclaration) enclosing.get()).getType());
            }
            Optional<FunctionType> function =
                    enclosing.flatMap(lambda -> FunctionType.of(facade.getType(lambda, solveLambdas)));
            if (function.isPresent()) {
                return function.get().getReturnType();
            }
        }
        throw new UnsupportedOperationException(
                "The type of a lambda or of a method reference depends on the position and its return value");
    }

    /** The type of the parameter that receives an argument: for a variable arity parameter, its component type. */
    private static ResolvedType typeOfParameterReceiving(ResolvedMethodLikeDeclaration method, int position) {
        ResolvedType type = MethodResolutionLogic.getMethodsExplicitAndVariadicParameterType(method, position);
        return type.isArray() && method.hasVariadicParameter() && position >= method.getNumberOfParams() - 1
                ? type.asArrayType().getComponentType()
                : type;
    }

    @Override
    public ResolvedType visit(FieldDeclaration node, Boolean solveLambdas) {
        if (node.getVariables().size() == 1) {
            return node.getVariables().get(0).accept(this, solveLambdas);
        }
        throw new IllegalArgumentException(
                "Cannot resolve the type of a field with multiple variable declarations. Pick one");
    }

    private static int getParamPos(Expression node) {
        Node parentNode = demandParentNode(node, IS_NOT_ENCLOSED_EXPR);
        if (parentNode instanceof MethodCallExpr) {
            MethodCallExpr call = (MethodCallExpr) parentNode;
            return call.getArgumentPosition(node, EXCLUDE_ENCLOSED_EXPR);
        }
        throw new IllegalArgumentException();
    }

    protected Solver createSolver() {
        return new SymbolSolver(typeSolver);
    }
}
