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
package com.ibm.ws.vault.auth;

import com.ibm.ws.vault.VaultException;

/**
 * Base interface for Vault authentication methods.
 */
public interface VaultAuthMethod {

    /**
     * Authenticate with Vault and return a client token.
     *
     * @param vaultUrl  The Vault server URL
     * @param namespace The Vault namespace (optional, may be null)
     * @return The client token to use for subsequent Vault API calls
     * @throws VaultException if authentication fails
     */
    String authenticate(String vaultUrl, String namespace) throws VaultException;

    /**
     * Get the name of this authentication method.
     */
    String getMethodName();

    /**
     * Check if this authentication method requires token renewal.
     */
    boolean requiresRenewal();

    /**
     * Get the token TTL (time to live) in seconds.
     * Only relevant if requiresRenewal() returns true.
     */
    default int getTokenTTL() {
        return -1;
    }
}
