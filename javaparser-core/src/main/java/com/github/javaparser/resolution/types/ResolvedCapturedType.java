/*
 * Copyright (C) 2007-2010 Júlio Vilmar Gesser.
 * Copyright (C) 2011, 2013-2026 The JavaParser Team.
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
package com.github.javaparser.resolution.types;

import com.github.javaparser.resolution.Context;
import com.github.javaparser.resolution.declarations.ResolvedReferenceTypeDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedTypeParameterDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedTypeParametrizable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The fresh type variable that capture conversion puts in the place of a wildcard (JLS §5.1.10). It is created by
 * {@link ResolvedType#capture()}.
 * <ul>
 *     <li>Its bounds are those of {@link #asTypeParameter()}: the upper bounds are the one of the wildcard, if any,
 *         and those of the type parameter the wildcard is an argument for; the lower bound is the one of the
 *         wildcard, if any.</li>
 *     <li>It is equal only to itself: each capture creates different variables.</li>
 *     <li>It has no name in the source code, so it is described as the wildcard it captures.</li>
 * </ul>
 */
public class ResolvedCapturedType extends ResolvedTypeVariable {

    private final ResolvedWildcard wildcard;

    ResolvedCapturedType(ResolvedWildcard wildcard, ResolvedTypeParameterDeclaration typeParameter) {
        super(new CapturedTypeParameter(wildcard, typeParameter));
        this.wildcard = wildcard;
    }

    /** Sets the result of the capture conversion, which the bounds of the type parameter may refer to. */
    void setCapturedParameterization(ResolvedReferenceType capturedParameterization) {
        ((CapturedTypeParameter) asTypeParameter()).capturedParameterization = capturedParameterization;
    }

    /** The wildcard that this type variable captures. */
    public ResolvedWildcard getWildcard() {
        return wildcard;
    }

    /** The greatest lower bound of its upper bounds: Object, the only bound or their intersection (JLS §5.1.10). */
    public ResolvedType getUpperBound() {
        List<ResolvedType> upperBounds = asTypeParameter().getBounds().stream()
                .filter(ResolvedTypeParameterDeclaration.Bound::isExtends)
                .map(ResolvedTypeParameterDeclaration.Bound::getType)
                .collect(Collectors.toList());
        if (upperBounds.isEmpty()) {
            return asTypeParameter().object();
        }
        return upperBounds.size() == 1 ? upperBounds.get(0) : new ResolvedIntersectionType(upperBounds);
    }

    @Override
    public String toString() {
        return "CapturedType{" + wildcard + '}';
    }

    @Override
    public boolean equals(Object o) {
        return this == o;
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(this);
    }

    /** A captured type variable is not declared, so nothing in the source code can give it a value. */
    @Override
    public ResolvedType replaceTypeVariables(
            ResolvedTypeParameterDeclaration tpToBeReplaced,
            ResolvedType replaced,
            Map<ResolvedTypeParameterDeclaration, ResolvedType> inferredTypes) {
        return this;
    }

    @Override
    public ResolvedType solveGenericTypes(Context context) {
        return this;
    }

    /** Only itself, the null type and the subtypes of its lower bound can be assigned to it (JLS §4.10.2). */
    @Override
    public boolean isAssignableBy(ResolvedType other) {
        return equals(other)
                || other.isNull()
                || (wildcard.isSuper() && wildcard.getBoundedType().isAssignableBy(other));
    }

    private static class CapturedTypeParameter implements ResolvedTypeParameterDeclaration {

        private final ResolvedWildcard wildcard;

        private final ResolvedTypeParameterDeclaration typeParameter;

        private ResolvedReferenceType capturedParameterization;

        /** Computed on demand: they may refer to the result of the capture conversion. */
        private List<Bound> bounds;

        private CapturedTypeParameter(ResolvedWildcard wildcard, ResolvedTypeParameterDeclaration typeParameter) {
            this.wildcard = wildcard;
            this.typeParameter = typeParameter;
        }

        @Override
        public String getName() {
            return wildcard.describe();
        }

        @Override
        public String getContainerQualifiedName() {
            return getContainerId();
        }

        /**
         * Not the id of a declaration, so that the variable is never taken for a declared type parameter and given
         * a value. It mentions the type parameter to tell apart the two variables of {@code Map<?, ?>}.
         */
        @Override
        public String getContainerId() {
            return "capture of " + typeParameter.getQualifiedName();
        }

        /** Nothing declares a captured type variable. */
        @Override
        public ResolvedTypeParametrizable getContainer() {
            return null;
        }

        @Override
        public Optional<ResolvedReferenceTypeDeclaration> containerType() {
            return Optional.empty();
        }

        @Override
        public ResolvedReferenceType object() {
            return typeParameter.object();
        }

        /**
         * The upper bounds come first. A bound of the type parameter that is a supertype of the bound of the
         * wildcard adds nothing to it and is left out, as in the greatest lower bound.
         */
        @Override
        public List<Bound> getBounds() {
            if (bounds == null) {
                bounds = computeBounds();
            }
            return bounds;
        }

        private List<Bound> computeBounds() {
            List<Bound> bounds = new ArrayList<>();
            if (wildcard.isExtends()) {
                bounds.add(Bound.extendsBound(wildcard.getBoundedType()));
            }
            for (Bound declaredBound : typeParameter.getBounds()) {
                if (!wildcard.isExtends()
                        || !declaredBound
                                .getType()
                                .erasure()
                                .isAssignableBy(wildcard.getBoundedType().erasure())) {
                    bounds.add(Bound.extendsBound(
                            capturedParameterization.useThisTypeParametersOnTheGivenType(declaredBound.getType())));
                }
            }
            if (wildcard.isSuper()) {
                if (bounds.isEmpty()) {
                    bounds.add(Bound.extendsBound(object()));
                }
                bounds.add(Bound.superBound(wildcard.getBoundedType()));
            }
            return bounds;
        }

        @Override
        public String toString() {
            return "CapturedTypeParameter{" + wildcard + '}';
        }
    }
}
