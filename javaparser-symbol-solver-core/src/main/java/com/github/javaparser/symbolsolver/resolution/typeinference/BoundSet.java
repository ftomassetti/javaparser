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

import static com.github.javaparser.symbolsolver.resolution.typeinference.TypeHelper.isProperType;

import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.model.typesystem.ReferenceTypeImpl;
import com.github.javaparser.resolution.types.ResolvedReferenceType;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.resolution.types.ResolvedTypeVariable;
import com.github.javaparser.symbolsolver.resolution.typeinference.bounds.FalseBound;
import com.github.javaparser.symbolsolver.resolution.typeinference.bounds.SameAsBound;
import com.github.javaparser.symbolsolver.resolution.typeinference.bounds.SubtypeOfBound;
import com.github.javaparser.symbolsolver.resolution.typeinference.constraintformulas.TypeSameAsType;
import com.github.javaparser.symbolsolver.resolution.typeinference.constraintformulas.TypeSubtypeOfType;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A set of bounds on inference variables (JLS §18.1.3), with the two operations that the specification defines on
 * it: incorporation (§18.3), which makes explicit what the bounds imply together, and resolution (§18.4), which
 * chooses an instantiation for the inference variables.
 *
 * <p>Capture conversion is not modelled: bounds of the form {@code G<α1, ..., αn> = capture(G<A1, ..., An>)} are
 * kept in the set, and nothing is derived from them.
 *
 * @author Federico Tomassetti
 */
public class BoundSet {

    private static final String JAVA_LANG_RUNTIME_EXCEPTION = RuntimeException.class.getCanonicalName();

    private static final List<String> EXCEPTION_THROWABLE_AND_OBJECT = Arrays.asList(
            Exception.class.getCanonicalName(), Throwable.class.getCanonicalName(), Object.class.getCanonicalName());

    /**
     * Incorporation stops with a failure when the set grows beyond this size: some sets of bounds, such as
     * {@code α <: List<β>, β <: List<α>}, imply new bounds without end.
     */
    private static final int MAXIMUM_NUMBER_OF_BOUNDS = 500;

    private static final BoundSet EMPTY = new BoundSet(Collections.emptyList(), 0);

    private final List<Bound> bounds;

    /** The first bounds, in this number, are incorporated: they have been compared with each other. */
    private final int incorporatedBounds;

    private BoundSet(List<Bound> bounds, int incorporatedBounds) {
        this.bounds = bounds;
        this.incorporatedBounds = incorporatedBounds;
    }

    public static BoundSet empty() {
        return EMPTY;
    }

    /** Adds a bound, without incorporating it. */
    public BoundSet withBound(Bound bound) {
        if (bounds.contains(bound)) {
            return this;
        }
        List<Bound> newBounds = new ArrayList<>(bounds);
        newBounds.add(bound);
        return new BoundSet(newBounds, incorporatedBounds);
    }

    public List<Bound> getBounds() {
        return Collections.unmodifiableList(bounds);
    }

    /**
     * It is sometimes convenient to refer to an empty bound set with the symbol true; this is merely out of
     * convenience, and the two are interchangeable.
     */
    public boolean isTrue() {
        return bounds.isEmpty();
    }

    public boolean isEmpty() {
        return bounds.isEmpty();
    }

    public boolean containsFalse() {
        return bounds.stream().anyMatch(it -> it instanceof FalseBound);
    }

    public List<Bound> getProperUpperBoundsFor(InferenceVariable inferenceVariable) {
        return bounds.stream()
                .filter(b -> b.isProperUpperBoundFor(inferenceVariable).isPresent())
                .collect(Collectors.toList());
    }

    /**
     * Whether the bounds say what the variable is, and not only what it has to be a subtype of: it is the same as
     * a type, or a supertype of a type.
     */
    public boolean isDetermined(InferenceVariable inferenceVariable) {
        return bounds.stream()
                .flatMap(bound -> statementsOf(bound).stream())
                .anyMatch(statement -> statement.variable.equals(inferenceVariable)
                        && statement.relation != Relation.SUBTYPE
                        && !statement.type.isInferenceVariable());
    }

    ///
    /// Incorporation (JLS §18.3)
    ///

    /**
     * Adds the other bounds to this set and incorporates them: the result also contains every bound that the bounds
     * of the two sets imply. It contains the bound false when the bounds contradict each other.
     */
    public BoundSet incorporate(BoundSet otherBounds, TypeSolver typeSolver) {
        List<Bound> all = new ArrayList<>(bounds);
        otherBounds.bounds.stream().filter(bound -> !all.contains(bound)).forEach(all::add);
        // the bounds from this index on have not been compared yet with the ones before them
        int firstNewBound = incorporatedBounds;
        while (firstNewBound < all.size()) {
            if (all.size() > MAXIMUM_NUMBER_OF_BOUNDS || all.stream().anyMatch(it -> it instanceof FalseBound)) {
                return new BoundSet(all, all.size()).withBound(Bound.falseBound());
            }
            List<ConstraintFormula> implied = new LinkedList<>();
            int end = all.size();
            InstantiationSet instantiations = instantiationsIn(all);
            for (int i = firstNewBound; i < end; i++) {
                for (int j = 0; j < end; j++) {
                    if (j < firstNewBound || i < j) {
                        implied.addAll(constraintsImpliedBy(all.get(i), all.get(j), instantiations, typeSolver));
                        implied.addAll(constraintsImpliedBy(all.get(j), all.get(i), instantiations, typeSolver));
                    }
                }
            }
            firstNewBound = end;
            ConstraintFormulaSet.boundsOf(implied).stream()
                    .filter(bound -> !all.contains(bound))
                    .forEach(all::add);
        }
        return new BoundSet(all, all.size());
    }

    /** What a bound says about an inference variable: that it is the same as, a subtype or a supertype of a type. */
    private enum Relation {
        SAME,
        SUBTYPE,
        SUPERTYPE
    }

    private static class Statement {
        final InferenceVariable variable;
        final Relation relation;
        final ResolvedType type;

        Statement(ResolvedType variable, Relation relation, ResolvedType type) {
            this.variable = (InferenceVariable) variable;
            this.relation = relation;
            this.type = type;
        }
    }

    /** A bound between two inference variables is a statement about each of them. */
    private static List<Statement> statementsOf(Bound bound) {
        List<Statement> statements = new ArrayList<>(2);
        if (bound instanceof SameAsBound) {
            SameAsBound sameAs = (SameAsBound) bound;
            if (sameAs.getS().isInferenceVariable()) {
                statements.add(new Statement(sameAs.getS(), Relation.SAME, sameAs.getT()));
            }
            if (sameAs.getT().isInferenceVariable()) {
                statements.add(new Statement(sameAs.getT(), Relation.SAME, sameAs.getS()));
            }
        }
        if (bound instanceof SubtypeOfBound) {
            SubtypeOfBound subtypeOf = (SubtypeOfBound) bound;
            if (subtypeOf.getS().isInferenceVariable()) {
                statements.add(new Statement(subtypeOf.getS(), Relation.SUBTYPE, subtypeOf.getT()));
            }
            if (subtypeOf.getT().isInferenceVariable()) {
                statements.add(new Statement(subtypeOf.getT(), Relation.SUPERTYPE, subtypeOf.getS()));
            }
        }
        return statements;
    }

    /** The instantiations α = U, with U a proper type, that the bounds contain: the first one of each variable. */
    private static InstantiationSet instantiationsIn(List<Bound> bounds) {
        InstantiationSet instantiations = InstantiationSet.empty();
        Set<InferenceVariable> instantiated = new HashSet<>();
        for (Bound bound : bounds) {
            for (Statement statement : statementsOf(bound)) {
                boolean isInstantiation = statement.relation == Relation.SAME && isProperType(statement.type);
                if (isInstantiation && instantiated.add(statement.variable)) {
                    instantiations =
                            instantiations.withInstantiation(new Instantiation(statement.variable, statement.type));
                }
            }
        }
        return instantiations;
    }

    /**
     * The constraint formulas implied by a pair of bounds, taken in this order (JLS §18.3.1).
     *
     * @param instantiations the instantiations that the bounds contain. A bound that mentions α, with α = U, implies
     *     the bound where all the instantiated variables are replaced, and not only α: replacing them one at a time
     *     gives the same bounds in the end, after a number of intermediate ones that doubles with each variable.
     */
    private static List<ConstraintFormula> constraintsImpliedBy(
            Bound first, Bound second, InstantiationSet instantiations, TypeSolver typeSolver) {
        List<ConstraintFormula> implied = new LinkedList<>();
        for (Statement a : statementsOf(first)) {
            for (Statement b : statementsOf(second)) {
                if (a.variable.equals(b.variable)) {
                    implied.addAll(constraintsImpliedBy(a, b, typeSolver));
                }
            }
            // α = U and S = T imply ‹S[α:=U] = T[α:=U]›
            // α = U and S <: T imply ‹S[α:=U] <: T[α:=U]›
            if (a.relation == Relation.SAME && isProperType(a.type)) {
                Instantiation instantiation = new Instantiation(a.variable, a.type);
                InstantiationSet substitution = instantiations;
                if (second instanceof SameAsBound && !second.equals(first)) {
                    SameAsBound sameAs = (SameAsBound) second;
                    if (sameAs.usedInferenceVariables().contains(a.variable)
                            && !sameAs.isAnInstantiation()
                                    .filter(instantiation::equals)
                                    .isPresent()) {
                        implied.add(new TypeSameAsType(
                                typeSolver, substitution.apply(sameAs.getS()), substitution.apply(sameAs.getT())));
                    }
                }
                if (second instanceof SubtypeOfBound
                        && second.usedInferenceVariables().contains(a.variable)) {
                    SubtypeOfBound subtypeOf = (SubtypeOfBound) second;
                    implied.add(new TypeSubtypeOfType(
                            typeSolver, substitution.apply(subtypeOf.getS()), substitution.apply(subtypeOf.getT())));
                }
            }
        }
        return implied;
    }

    private static List<ConstraintFormula> constraintsImpliedBy(Statement a, Statement b, TypeSolver typeSolver) {
        if (a.relation == Relation.SAME) {
            switch (b.relation) {
                case SAME:
                    // α = S and α = T imply ‹S = T›
                    return Collections.singletonList(new TypeSameAsType(typeSolver, a.type, b.type));
                case SUBTYPE:
                    // α = S and α <: T imply ‹S <: T›
                    return Collections.singletonList(new TypeSubtypeOfType(typeSolver, a.type, b.type));
                default:
                    // α = S and T <: α imply ‹T <: S›
                    return Collections.singletonList(new TypeSubtypeOfType(typeSolver, b.type, a.type));
            }
        }
        if (a.relation == Relation.SUPERTYPE && b.relation == Relation.SUBTYPE) {
            // S <: α and α <: T imply ‹S <: T›
            return Collections.singletonList(new TypeSubtypeOfType(typeSolver, a.type, b.type));
        }
        if (a.relation == Relation.SUBTYPE && b.relation == Relation.SUBTYPE) {
            return sameTypeArgumentsOfCommonSupertypes(a.type, b.type, typeSolver);
        }
        return Collections.emptyList();
    }

    /**
     * When a bound set contains α <: S and α <: T, and there exists a supertype of S of the form G<S1, ..., Sn> and
     * a supertype of T of the form G<T1, ..., Tn> (for some generic class or interface, G), then for all i
     * (1 ≤ i ≤ n), if Si and Ti are types (not wildcards), the constraint formula ‹Si = Ti› is implied.
     */
    private static List<ConstraintFormula> sameTypeArgumentsOfCommonSupertypes(
            ResolvedType s, ResolvedType t, TypeSolver typeSolver) {
        if (!s.isReferenceType() || !t.isReferenceType()) {
            return Collections.emptyList();
        }
        List<ConstraintFormula> implied = new LinkedList<>();
        Stream.concat(Stream.of(s.asReferenceType()), s.asReferenceType().getAllAncestors().stream())
                .filter(supertypeOfS -> !supertypeOfS.typeParametersValues().isEmpty())
                .forEach(supertypeOfS -> {
                    Optional<ResolvedReferenceType> supertypeOfT =
                            TypeHelper.findSupertype(t, supertypeOfS.getQualifiedName());
                    List<ResolvedType> argumentsOfS = supertypeOfS.typeParametersValues();
                    List<ResolvedType> argumentsOfT = supertypeOfT
                            .map(ResolvedReferenceType::typeParametersValues)
                            .orElse(Collections.emptyList());
                    for (int i = 0; i < argumentsOfS.size() && i < argumentsOfT.size(); i++) {
                        if (!argumentsOfS.get(i).isWildcard()
                                && !argumentsOfT.get(i).isWildcard()) {
                            implied.add(new TypeSameAsType(typeSolver, argumentsOfS.get(i), argumentsOfT.get(i)));
                        }
                    }
                });
        return implied;
    }

    ///
    /// Resolution (JLS §18.4)
    ///

    /**
     * Examines the bounds on the inference variables and determines an instantiation that is compatible with those
     * bounds, for each of the given variables and for the variables they depend on.
     *
     * @return the instantiations, or empty when the bounds cannot be satisfied or their resolution needs what is not
     *     implemented: capture conversion and the fresh type variables of the second attempt of §18.4.
     */
    public Optional<InstantiationSet> performResolution(
            List<InferenceVariable> variablesToResolve, TypeSolver typeSolver) {
        return resolve(variablesToResolve, typeSolver).map(resolved -> {
            InstantiationSet instantiations = InstantiationSet.empty();
            for (InferenceVariable variable : variablesToResolve) {
                instantiations = instantiations.withInstantiation(
                        resolved.instantiationOf(variable).get());
            }
            return instantiations;
        });
    }

    /**
     * Resolution, as {@link #performResolution(List, TypeSolver)}.
     *
     * @return this bound set with the instantiations of the given variables and of the variables they depend on
     */
    public Optional<BoundSet> resolve(Collection<InferenceVariable> variablesToResolve, TypeSolver typeSolver) {
        BoundSet current = this;
        while (!current.containsFalse()) {
            Set<InferenceVariable> unresolved =
                    current.withoutInstantiation(current.dependenciesOf(variablesToResolve));
            if (unresolved.isEmpty()) {
                return Optional.of(current);
            }
            // The variables to resolve next are a smallest set of uninstantiated variables that depend only on
            // each other and on instantiated variables: the variables that one of them depends on.
            BoundSet boundsBefore = current;
            Set<InferenceVariable> next = unresolved.stream()
                    .map(variable -> boundsBefore.withoutInstantiation(
                            boundsBefore.dependenciesOf(Collections.singletonList(variable))))
                    .min(Comparator.comparingInt(Set::size))
                    .get();
            BoundSet candidates = BoundSet.empty();
            for (InferenceVariable variable : next) {
                Optional<ResolvedType> candidate = current.candidateInstantiationOf(variable, typeSolver);
                if (!candidate.isPresent()) {
                    return Optional.empty();
                }
                candidates = candidates.withBound(new SameAsBound(variable, candidate.get()));
            }
            BoundSet withCandidates = current.incorporate(candidates, typeSolver);
            current = withCandidates.containsFalse()
                    ? current.incorporate(current.freshTypeVariablesFor(next), typeSolver)
                    : withCandidates;
        }
        return Optional.empty();
    }

    /** The type the bounds instantiate the variable to, if they do. */
    public Optional<ResolvedType> instantiation(InferenceVariable variable) {
        return instantiationOf(variable).map(Instantiation::getProperType);
    }

    /**
     * The candidate instantiation Ti of an inference variable αi:
     * <ul>
     * <li>If αi has one or more proper lower bounds, L1, ..., Lk, then Ti = lub(L1, ..., Lk) (§4.10.4).</li>
     * <li>Otherwise, if the bound set contains throws αi, and the proper upper bounds of αi are, at most,
     * Exception, Throwable, and Object, then Ti = RuntimeException.</li>
     * <li>Otherwise, where αi has proper upper bounds U1, ..., Uk, Ti = glb(U1, ..., Uk) (§5.1.10).</li>
     * </ul>
     */
    private Optional<ResolvedType> candidateInstantiationOf(InferenceVariable variable, TypeSolver typeSolver) {
        Set<ResolvedType> properLowerBounds = bounds.stream()
                .map(bound -> bound.isProperLowerBoundFor(variable))
                .filter(Optional::isPresent)
                .map(lowerBound -> lowerBound.get().getProperType())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (!properLowerBounds.isEmpty()) {
            // lub(L1, ..., Lk): a bound that is a subtype of another one does not change it
            Set<ResolvedType> maximalLowerBounds = properLowerBounds.stream()
                    .filter(bound -> properLowerBounds.stream()
                            .noneMatch(other -> !other.equals(bound)
                                    && TypeHelper.isSubtype(bound, other)
                                    && !TypeHelper.isSubtype(other, bound)))
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            return Optional.ofNullable(
                    maximalLowerBounds.size() == 1
                            ? maximalLowerBounds.iterator().next()
                            : TypeHelper.leastUpperBound(maximalLowerBounds, typeSolver));
        }
        Set<ResolvedType> properUpperBounds = bounds.stream()
                .map(bound -> bound.isProperUpperBoundFor(variable))
                .filter(Optional::isPresent)
                .map(upperBound -> upperBound.get().getProperType())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        boolean isThrown = bounds.stream().anyMatch(bound -> bound.isThrowsBoundOn(variable));
        if (isThrown && properUpperBounds.stream().allMatch(BoundSet::isExceptionThrowableOrObject)) {
            return Optional.of(new ReferenceTypeImpl(typeSolver.solveType(JAVA_LANG_RUNTIME_EXCEPTION)));
        }
        return properUpperBounds.isEmpty() ? Optional.empty() : Optional.of(TypeHelper.glb(properUpperBounds));
    }

    /**
     * The second way of §18.4, when the candidate instantiations contradict the bounds, as Object for α in
     * {@code α <: Enum<α>}: each variable is a fresh type variable with the bounds of the variable.
     *
     * <p>The type parameter that α stands for is taken as that type variable: its bounds are those that the
     * declaration gives to α. The other bounds of α are not given to it.
     */
    private BoundSet freshTypeVariablesFor(Set<InferenceVariable> variables) {
        BoundSet instantiations = BoundSet.empty();
        for (InferenceVariable variable : variables) {
            instantiations = instantiations.withBound(
                    new SameAsBound(variable, new ResolvedTypeVariable(variable.getTypeParameterDeclaration())));
        }
        return instantiations;
    }

    private static boolean isExceptionThrowableOrObject(ResolvedType type) {
        return type.isReferenceType()
                && EXCEPTION_THROWABLE_AND_OBJECT.contains(
                        type.asReferenceType().getQualifiedName());
    }

    private Optional<Instantiation> instantiationOf(InferenceVariable variable) {
        return bounds.stream()
                .map(Bound::isAnInstantiation)
                .filter(Optional::isPresent)
                .map(Optional::get)
                .filter(instantiation -> instantiation.getInferenceVariable().equals(variable))
                .findFirst();
    }

    private Set<InferenceVariable> withoutInstantiation(Set<InferenceVariable> variables) {
        return variables.stream()
                .filter(variable -> !instantiationOf(variable).isPresent())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * The given variables and the variables on whose resolution they depend. Given a bound α = T, T = α, T <: α or
     * α <: T, where T is an inference variable β or a type that mentions β, α depends on the resolution of β. An
     * inference variable also depends on the variables that the ones it depends on depend on.
     */
    private Set<InferenceVariable> dependenciesOf(Collection<InferenceVariable> variables) {
        Set<InferenceVariable> dependencies = new LinkedHashSet<>(variables);
        Deque<InferenceVariable> toVisit = new ArrayDeque<>(variables);
        while (!toVisit.isEmpty()) {
            InferenceVariable variable = toVisit.pop();
            bounds.stream()
                    .flatMap(bound -> statementsOf(bound).stream())
                    .filter(statement -> statement.variable.equals(variable))
                    .flatMap(statement -> TypeHelper.usedInferenceVariables(statement.type).stream())
                    .filter(dependencies::add)
                    .forEach(toVisit::push);
        }
        return dependencies;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        BoundSet boundSet = (BoundSet) o;
        return new HashSet<>(bounds).equals(new HashSet<>(boundSet.bounds));
    }

    @Override
    public int hashCode() {
        return new HashSet<>(bounds).hashCode();
    }

    @Override
    public String toString() {
        return "BoundSet{" + "bounds=" + bounds + '}';
    }
}
