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
package com.ibm.ws.config.xml;

/**
 * Thrown by {@link VaultVariableProvider#resolve} when an available variable cannot be
 * resolved. The message must not contain the variable's value.
 *
 * @ibm-spi
 */
public class VaultVariableException extends Exception {

    private static final long serialVersionUID = 1L;

    public VaultVariableException(String message) {
        super(message);
    }

    public VaultVariableException(String message, Throwable cause) {
        super(message, cause);
    }
}
