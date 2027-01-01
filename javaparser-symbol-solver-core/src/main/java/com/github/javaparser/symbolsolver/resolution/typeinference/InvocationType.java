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

import com.github.javaparser.ast.DataKey;
import com.github.javaparser.resolution.declarations.ResolvedMethodLikeDeclaration;
import com.github.javaparser.resolution.types.ResolvedType;
import java.util.List;
import java.util.Optional;

/**
 * The type of one invocation of a method or of a constructor (JLS §15.12.2.6): the method, with the types of its
 * parameters and its return type as they are for this invocation, after type inference. For a constructor the
 * return type is the type of the object created.
 */
public class InvocationType {

    /** The invocation type of a method call or of an instance creation, once inferred: empty when there is none. */
    public static final DataKey<Optional<InvocationType>> OF_CALL = new DataKey<Optional<InvocationType>>() {};

    private final ResolvedMethodLikeDeclaration method;
    private final List<ResolvedType> parameterTypes;
    private final List<ResolvedType> targetTypesOfArguments;
    private final List<ResolvedType> typeArguments;
    private final ResolvedType returnType;

    public InvocationType(
            ResolvedMethodLikeDeclaration method,
            List<ResolvedType> parameterTypes,
            List<ResolvedType> targetTypesOfArguments,
            List<ResolvedType> typeArguments,
            ResolvedType returnType) {
        this.method = method;
        this.parameterTypes = parameterTypes;
        this.targetTypesOfArguments = targetTypesOfArguments;
        this.typeArguments = typeArguments;
        this.returnType = returnType;
    }

    public ResolvedMethodLikeDeclaration getMethod() {
        return method;
    }

    /** The types of the parameters of the method, in this invocation. */
    public List<ResolvedType> getParameterTypes() {
        return parameterTypes;
    }

    /** For each argument, the type of the parameter that receives it. */
    public List<ResolvedType> getTargetTypesOfArguments() {
        return targetTypesOfArguments;
    }

    /**
     * The type arguments of a generic method, given or inferred, in the order of its type parameters. Empty for a
     * constructor.
     */
    public List<ResolvedType> getTypeArguments() {
        return typeArguments;
    }

    public ResolvedType getReturnType() {
        return returnType;
    }
}
