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
 * Token-based authentication for Vault.
 * The simplest authentication method — a pre-existing token is provided directly.
 */
public class TokenAuthMethod implements VaultAuthMethod {

    private final String token;

    public TokenAuthMethod(String token) {
        if (token == null || token.trim().isEmpty()) {
            throw new IllegalArgumentException("Vault token cannot be null or empty");
        }
        this.token = token;
    }

    @Override
    public String authenticate(String vaultUrl, String namespace) throws VaultException {
        // Token auth requires no API call — just return the token.
        return token;
    }

    @Override
    public String getMethodName() {
        return "token";
    }

    @Override
    public boolean requiresRenewal() {
        return false;
    }
}
