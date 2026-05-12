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
package com.ibm.ws.config.xml.internal.vault;

/**
 * Exception thrown when Vault operations fail.
 */
public class VaultException extends Exception {

    private static final long serialVersionUID = 1L;

    /**
     * Creates a new VaultException with the specified message.
     *
     * @param message The exception message
     */
    public VaultException(String message) {
        super(message);
    }

    /**
     * Creates a new VaultException with the specified message and cause.
     *
     * @param message The exception message
     * @param cause   The underlying cause
     */
    public VaultException(String message, Throwable cause) {
        super(message, cause);
    }
}

// Made with Bob
