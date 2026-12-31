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
package com.github.javaparser.resolution.types.parametrization;

import com.github.javaparser.resolution.declarations.ResolvedTypeParameterDeclaration;
import com.github.javaparser.resolution.types.ResolvedArrayType;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.resolution.types.ResolvedTypeVariable;
import com.github.javaparser.resolution.types.ResolvedWildcard;
import java.util.*;
import java.util.function.UnaryOperator;

/**
 * A map of values associated to TypeParameters.
 *
 * @author Federico Tomassetti
 */
public class ResolvedTypeParametersMap {

    public static class Builder {

        private Map<String, ResolvedType> nameToValue;

        private Map<String, ResolvedTypeParameterDeclaration> nameToDeclaration;

        public Builder() {
            nameToValue = new LinkedHashMap<>();
            nameToDeclaration = new LinkedHashMap<>();
        }

        private Builder(
                Map<String, ResolvedType> nameToValue,
                Map<String, ResolvedTypeParameterDeclaration> nameToDeclaration) {
            this.nameToValue = new LinkedHashMap<>();
            this.nameToValue.putAll(nameToValue);
            this.nameToDeclaration = new LinkedHashMap<>();
            this.nameToDeclaration.putAll(nameToDeclaration);
        }

        public ResolvedTypeParametersMap build() {
            return new ResolvedTypeParametersMap(nameToValue, nameToDeclaration);
        }

        public Builder setValue(ResolvedTypeParameterDeclaration typeParameter, ResolvedType value) {
            // TODO: we shouldn't just silently overwrite existing types!
            String qualifiedName = typeParameter.getQualifiedName();
            nameToValue.put(qualifiedName, value);
            nameToDeclaration.put(qualifiedName, typeParameter);
            return this;
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ResolvedTypeParametersMap)) return false;
        ResolvedTypeParametersMap that = (ResolvedTypeParametersMap) o;
        return nameToValue.equals(that.nameToValue) && nameToDeclaration.equals(that.nameToDeclaration);
    }

    @Override
    public int hashCode() {
        return nameToValue.hashCode();
    }

    @Override
    public String toString() {
        return "TypeParametersMap{" + "nameToValue=" + nameToValue + '}';
    }

    private Map<String, ResolvedType> nameToValue;

    private Map<String, ResolvedTypeParameterDeclaration> nameToDeclaration;

    public static ResolvedTypeParametersMap empty() {
        return new Builder().build();
    }

    private ResolvedTypeParametersMap(
            Map<String, ResolvedType> nameToValue, Map<String, ResolvedTypeParameterDeclaration> nameToDeclaration) {
        this.nameToValue = new LinkedHashMap<>();
        this.nameToValue.putAll(nameToValue);
        this.nameToDeclaration = new LinkedHashMap<>();
        this.nameToDeclaration.putAll(nameToDeclaration);
    }

    public ResolvedType getValue(ResolvedTypeParameterDeclaration typeParameter) {
        String qualifiedName = typeParameter.getQualifiedName();
        if (nameToValue.containsKey(qualifiedName)) {
            return nameToValue.get(qualifiedName);
        }
        return new ResolvedTypeVariable(typeParameter);
    }

    public Optional<ResolvedType> getValueBySignature(String signature) {
        if (nameToValue.containsKey(signature)) {
            return Optional.of(nameToValue.get(signature));
        }
        return Optional.empty();
    }

    public List<String> getNames() {
        return new ArrayList<>(nameToValue.keySet());
    }

    public List<ResolvedType> getTypes() {
        return new ArrayList<>(nameToValue.values());
    }

    public Builder toBuilder() {
        return new Builder(nameToValue, nameToDeclaration);
    }

    public boolean isEmpty() {
        return nameToValue.isEmpty();
    }

    /**
     * Replaces the type parameters of this map all at once: on a {@code Pair<B, A>}, a {@code Map<A, B>} becomes a
     * {@code Map<B, A>}.
     */
    public ResolvedType replaceAll(ResolvedType type) {
        return replaceTypeVariables(type, typeVariable -> getValueBySignature(
                        typeVariable.asTypeParameter().getQualifiedName())
                .orElse(typeVariable));
    }

    /**
     * Replaces every type variable in the given type by its value. The values are not looked into: they can mention
     * the type variables that are being replaced.
     */
    static ResolvedType replaceTypeVariables(ResolvedType type, UnaryOperator<ResolvedType> valueOfTypeVariable) {
        if (type.isTypeVariable()) {
            return valueOfTypeVariable.apply(type);
        }
        if (type.isArray()) {
            return new ResolvedArrayType(
                    replaceTypeVariables(type.asArrayType().getComponentType(), valueOfTypeVariable));
        }
        if (type.isWildcard() && type.asWildcard().isBounded()) {
            ResolvedWildcard wildcard = type.asWildcard();
            ResolvedType bound = replaceTypeVariables(wildcard.getBoundedType(), valueOfTypeVariable);
            return wildcard.isExtends() ? ResolvedWildcard.extendsBound(bound) : ResolvedWildcard.superBound(bound);
        }
        if (type.isReferenceType()) {
            return type.asReferenceType()
                    .transformTypeParameters(argument -> replaceTypeVariables(argument, valueOfTypeVariable));
        }
        return type;
    }
}
