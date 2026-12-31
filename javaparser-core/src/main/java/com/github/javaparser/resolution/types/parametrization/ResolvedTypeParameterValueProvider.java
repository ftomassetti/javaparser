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
import com.github.javaparser.resolution.types.ResolvedType;
import java.util.Optional;

/**
 * @author Federico Tomassetti
 */
public interface ResolvedTypeParameterValueProvider {

    /**
     * Calculate the value for the given type parameter.
     * It could be inherited.
     */
    Optional<ResolvedType> typeParamValue(ResolvedTypeParameterDeclaration typeParameterDeclaration);

    /**
     * Replace the type typeParametersValues present in the given type with the ones for which this type
     * has a value.
     */
    default ResolvedType useThisTypeParametersOnTheGivenType(ResolvedType type) {
        ResolvedType result = ResolvedTypeParametersMap.replaceTypeVariables(
                type,
                typeVariable -> typeVariable.asTypeParameter().declaredOnType()
                        ? typeParamValue(typeVariable.asTypeParameter()).orElse(typeVariable)
                        : typeVariable);
        // A member whose type is T itself, on a receiver whose T is "? extends T", has type T. It has to be the same
        // T: another type parameter can have the same name.
        boolean isWildcardOnTheTypeItself = type.isTypeVariable()
                && result.isWildcard()
                && result.asWildcard().isBounded()
                && result.asWildcard().getBoundedType().isTypeVariable()
                && result.asWildcard()
                        .getBoundedType()
                        .asTypeParameter()
                        .getQualifiedName()
                        .equals(type.asTypeParameter().getQualifiedName());
        return isWildcardOnTheTypeItself ? type : result;
    }

    Optional<ResolvedType> getGenericParameterByName(String name);
}
