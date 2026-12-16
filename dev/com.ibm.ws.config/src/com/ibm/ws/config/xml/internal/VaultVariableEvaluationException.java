/*******************************************************************************
 * Copyright (c) 2026 IBM Corporation and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * http://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *     IBM Corporation - initial API and implementation
 *******************************************************************************/
package com.ibm.ws.config.xml.internal;

import com.ibm.websphere.config.ConfigEvaluatorException;

/**
 * Thrown while evaluating a configuration element that references a vault variable
 * ({@code ${vault::...}}) that cannot be used.
 *
 * <p>Either no provider can supply the variable yet ({@link #isUnavailable()}), in which case
 * the element is held back until the provider asks for a refresh, or the provider failed to
 * resolve it, in which case the element is rejected. The message never contains a value.
 */
class VaultVariableEvaluationException extends ConfigEvaluatorException {

    private static final long serialVersionUID = 1L;

    private final String variableName;
    private final boolean unavailable;

    VaultVariableEvaluationException(String message, String variableName, boolean unavailable, Throwable cause) {
        super(message, cause);
        this.variableName = variableName;
        this.unavailable = unavailable;
    }

    String getVariableName() {
        return variableName;
    }

    /** True if no provider has the variable yet, false if resolving it failed. */
    boolean isUnavailable() {
        return unavailable;
    }
}
