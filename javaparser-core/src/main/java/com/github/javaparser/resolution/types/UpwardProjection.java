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

import com.github.javaparser.resolution.declarations.ResolvedTypeParameterDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedTypeParameterDeclaration.Bound;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The upward projection of a type (JLS §4.10.5): a supertype of it that mentions no captured type variable. It is
 * the type of a variable declared with {@code var}.
 */
public final class UpwardProjection {

    /** The captured variables being projected: a bound may mention the variable it belongs to. */
    private final Set<ResolvedType> variablesInProgress = Collections.newSetFromMap(new IdentityHashMap<>());

    private UpwardProjection() {}

    public static ResolvedType of(ResolvedType type) {
        return new UpwardProjection()
                .upward(type)
                .orElseThrow(() -> new IllegalStateException("No upward projection for " + type));
    }

    /** Empty only for a captured variable that is mentioned by its own bound. */
    private Optional<ResolvedType> upward(ResolvedType type) {
        if (type instanceof ResolvedCapturedType) {
            if (!variablesInProgress.add(type)) {
                return Optional.empty();
            }
            Optional<ResolvedType> projection = upward(((ResolvedCapturedType) type).getUpperBound());
            variablesInProgress.remove(type);
            return projection;
        }
        if (type instanceof ResolvedIntersectionType) {
            List<ResolvedType> elements = new ArrayList<>();
            for (ResolvedType element : ((ResolvedIntersectionType) type).getElements()) {
                upward(element).ifPresent(elements::add);
            }
            return Optional.of(new ResolvedIntersectionType(elements));
        }
        if (type.isArray()) {
            return upward(type.asArrayType().getComponentType()).map(ResolvedArrayType::new);
        }
        if (type.isReferenceType()) {
            return Optional.of(upwardParameterization(type.asReferenceType()));
        }
        return Optional.of(type);
    }

    private ResolvedType upwardParameterization(ResolvedReferenceType type) {
        List<ResolvedType> typeArguments = type.typeParametersValues();
        if (typeArguments.stream().noneMatch(UpwardProjection::mentionsCapturedVariable)) {
            return type;
        }
        List<ResolvedTypeParameterDeclaration> typeParameters =
                type.getTypeDeclaration().get().getTypeParameters();
        for (int i = 0; i < typeArguments.size(); i++) {
            ResolvedType typeArgument = typeArguments.get(i);
            if (mentionsCapturedVariable(typeArgument)) {
                typeArguments.set(
                        i,
                        typeArgument.isWildcard()
                                ? upwardWildcard(typeArgument.asWildcard())
                                : wildcardContaining(typeArgument, typeParameters.get(i), typeParameters));
            }
        }
        return type.create(type.getTypeDeclaration().get(), typeArguments);
    }

    private ResolvedWildcard upwardWildcard(ResolvedWildcard wildcard) {
        ResolvedType bound = wildcard.getBoundedType();
        return (wildcard.isExtends()
                        ? upward(bound).map(ResolvedWildcard::extendsBound)
                        : downward(bound).map(ResolvedWildcard::superBound))
                .orElse(ResolvedWildcard.UNBOUNDED);
    }

    /** The upper bound is used unless the declaration of the type parameter already implies it. */
    private ResolvedWildcard wildcardContaining(
            ResolvedType typeArgument,
            ResolvedTypeParameterDeclaration typeParameter,
            List<ResolvedTypeParameterDeclaration> typeParameters) {
        Optional<ResolvedType> upperBound = upward(typeArgument)
                .filter(bound -> !isObject(bound))
                .filter(bound -> !isImpliedByDeclaration(bound, typeParameter, typeParameters));
        if (upperBound.isPresent()) {
            return ResolvedWildcard.extendsBound(upperBound.get());
        }
        return downward(typeArgument).map(ResolvedWildcard::superBound).orElse(ResolvedWildcard.UNBOUNDED);
    }

    private static boolean isImpliedByDeclaration(
            ResolvedType upperBound,
            ResolvedTypeParameterDeclaration typeParameter,
            List<ResolvedTypeParameterDeclaration> typeParameters) {
        List<Bound> declaredBounds = typeParameter.getBounds();
        return declaredBounds.stream().noneMatch(bound -> bound.getType().mention(typeParameters))
                && declaredBounds.stream().anyMatch(bound -> isSubtype(bound.getType(), upperBound));
    }

    /** {@link ResolvedTypeVariable#isAssignableBy} accepts any reference type, so it says nothing here. */
    private static boolean isSubtype(ResolvedType type, ResolvedType supertype) {
        return type.equals(supertype) || (supertype.isReferenceType() && supertype.isAssignableBy(type));
    }

    /** The downward projection: a subtype that mentions no captured variable. Not every type has one. */
    private Optional<ResolvedType> downward(ResolvedType type) {
        if (!mentionsCapturedVariable(type)) {
            return Optional.of(type);
        }
        if (type instanceof ResolvedCapturedType) {
            ResolvedWildcard wildcard = ((ResolvedCapturedType) type).getWildcard();
            return wildcard.isSuper() ? downward(wildcard.getBoundedType()) : Optional.empty();
        }
        if (type.isArray()) {
            return downward(type.asArrayType().getComponentType()).map(ResolvedArrayType::new);
        }
        if (type.isReferenceType()) {
            return downwardParameterization(type.asReferenceType());
        }
        return Optional.empty();
    }

    private Optional<ResolvedType> downwardParameterization(ResolvedReferenceType type) {
        List<ResolvedType> typeArguments = type.typeParametersValues();
        for (int i = 0; i < typeArguments.size(); i++) {
            ResolvedType typeArgument = typeArguments.get(i);
            if (mentionsCapturedVariable(typeArgument)) {
                Optional<ResolvedWildcard> projection =
                        typeArgument.isWildcard() ? downwardWildcard(typeArgument.asWildcard()) : Optional.empty();
                if (!projection.isPresent()) {
                    return Optional.empty();
                }
                typeArguments.set(i, projection.get());
            }
        }
        return Optional.of(type.create(type.getTypeDeclaration().get(), typeArguments));
    }

    private Optional<ResolvedWildcard> downwardWildcard(ResolvedWildcard wildcard) {
        ResolvedType bound = wildcard.getBoundedType();
        return wildcard.isExtends()
                ? downward(bound).map(ResolvedWildcard::extendsBound)
                : upward(bound).map(ResolvedWildcard::superBound);
    }

    private static boolean mentionsCapturedVariable(ResolvedType type) {
        if (type instanceof ResolvedCapturedType) {
            return true;
        }
        if (type instanceof ResolvedIntersectionType) {
            return ((ResolvedIntersectionType) type)
                    .getElements().stream().anyMatch(UpwardProjection::mentionsCapturedVariable);
        }
        if (type.isWildcard()) {
            return type.asWildcard().isBounded()
                    && mentionsCapturedVariable(type.asWildcard().getBoundedType());
        }
        if (type.isArray()) {
            return mentionsCapturedVariable(type.asArrayType().getComponentType());
        }
        return type.isReferenceType()
                && type.asReferenceType().typeParametersValues().stream()
                        .anyMatch(UpwardProjection::mentionsCapturedVariable);
    }

    private static boolean isObject(ResolvedType type) {
        return type.isReferenceType() && type.asReferenceType().isJavaLangObject();
    }
}
