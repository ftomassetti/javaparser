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

import com.github.javaparser.resolution.declarations.ResolvedMethodLikeDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedTypeParameterDeclaration;
import com.github.javaparser.resolution.types.ResolvedReferenceType;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.symbolsolver.javaparsermodel.TargetType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/** A method or a constructor that an invocation can invoke, as a member of the type it is invoked on. */
final class Candidate {
    final ResolvedMethodLikeDeclaration method;

    /**
     * The type that the method is invoked on, or the type that the constructor creates, as a parameterization of
     * the type that declares it. Empty when the type parameters of that type stay as they are: for a static method,
     * for a member of a type that is not generic or of an enclosing type, and for {@code this(...)}.
     */
    final Optional<ResolvedReferenceType> receiver;

    /**
     * The type parameters of the class that are inferred together with those of its constructor, when the class is
     * created with the diamond (JLS §15.9.3). Empty otherwise.
     */
    final List<ResolvedTypeParameterDeclaration> inferredTypeParametersOfTheClass;

    Candidate(ResolvedMethodLikeDeclaration method, Optional<ResolvedReferenceType> receiver) {
        this(method, receiver, Collections.emptyList());
    }

    Candidate(
            ResolvedMethodLikeDeclaration method,
            Optional<ResolvedReferenceType> receiver,
            List<ResolvedTypeParameterDeclaration> inferredTypeParametersOfTheClass) {
        this.method = method;
        this.receiver = receiver;
        this.inferredTypeParametersOfTheClass = inferredTypeParametersOfTheClass;
    }

    /**
     * The type parameters to infer.
     *
     * @param withThoseOfTheMethod false when the invocation gives the type arguments of the method
     */
    List<ResolvedTypeParameterDeclaration> typeParameters(boolean withThoseOfTheMethod) {
        List<ResolvedTypeParameterDeclaration> typeParameters = new ArrayList<>(inferredTypeParametersOfTheClass);
        if (withThoseOfTheMethod) {
            typeParameters.addAll(method.getTypeParameters());
        }
        return typeParameters;
    }

    /** Whether the type is one of the type parameters to infer: those of the method and {@link #inferredTypeParametersOfTheClass}. */
    boolean infers(ResolvedType type) {
        if (!type.isTypeVariable()) {
            return false;
        }
        ResolvedTypeParameterDeclaration typeParameter = type.asTypeParameter();
        return typeParameter.declaredOnMethod()
                || typeParameter.declaredOnConstructor()
                || inferredTypeParametersOfTheClass.stream()
                        .anyMatch(inferred -> inferred.getQualifiedName().equals(typeParameter.getQualifiedName()));
    }

    /** A type of the declaration of the method, with the type arguments of the receiver. */
    ResolvedType asMember(ResolvedType type) {
        return receiver.map(parameterization -> TargetType.asMemberOf(type, parameterization))
                .orElse(type);
    }
}
