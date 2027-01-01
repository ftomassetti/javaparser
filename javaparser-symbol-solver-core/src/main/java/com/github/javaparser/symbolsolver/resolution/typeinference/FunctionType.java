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

import com.github.javaparser.resolution.logic.FunctionalInterfaceLogic;
import com.github.javaparser.resolution.types.ResolvedReferenceType;
import com.github.javaparser.resolution.types.ResolvedType;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * The function type of a functional interface type (JLS §9.9): the types of the parameters and the return type of
 * its functional method, as a member of the type.
 */
public class FunctionType {

    private final List<ResolvedType> parameterTypes;
    private final ResolvedType returnType;
    private final List<ResolvedType> thrownTypes;

    private FunctionType(List<ResolvedType> parameterTypes, ResolvedType returnType, List<ResolvedType> thrownTypes) {
        this.parameterTypes = parameterTypes;
        this.returnType = returnType;
        this.thrownTypes = thrownTypes;
    }

    /** @return empty when the type is not a functional interface type */
    public static Optional<FunctionType> of(ResolvedType type) {
        if (!type.isReferenceType()) {
            return Optional.empty();
        }
        ResolvedReferenceType functionalInterface = type.asReferenceType();
        // the function type of a raw type is the erasure of the function type of the generic interface (§9.9)
        UnaryOperator<ResolvedType> asMember = functionalInterface.isRawType()
                ? ResolvedType::erasure
                : functionalInterface::useThisTypeParametersOnTheGivenType;
        return FunctionalInterfaceLogic.getFunctionalMethod(type)
                .map(method -> new FunctionType(
                        method.getParamTypes().stream().map(asMember).collect(Collectors.toList()),
                        asMember.apply(method.returnType()),
                        method.exceptionTypes().stream().map(asMember).collect(Collectors.toList())));
    }

    public List<ResolvedType> getParameterTypes() {
        return parameterTypes;
    }

    public ResolvedType getReturnType() {
        return returnType;
    }

    /** The types of the throws clause of the function type. */
    public List<ResolvedType> getThrownTypes() {
        return thrownTypes;
    }
}
