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

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.ibm.websphere.ras.Tr;
import com.ibm.websphere.ras.TraceComponent;

/**
 * Variable resolver that fetches secrets from HashiCorp Vault.
 * This class is directly used by ConfigVariableRegistry for vault variable resolution.
 */
public class VaultVariableResolver {

    private static final TraceComponent tc = Tr.register(VaultVariableResolver.class);

    // Map of vault ID to VaultClient
    private final Map<String, VaultClient> vaultClients = new ConcurrentHashMap<>();
    
    // Map of vault ID to cached secrets (vaultId -> (path.key -> value))
    private final Map<String, Map<String, String>> cachedSecrets = new ConcurrentHashMap<>();

    /**
     * Checks if this resolver can resolve the given variable name.
     * 
     * @param variableName The variable name to check
     * @return true if the variable starts with a registered vault ID
     */
    public boolean canResolve(String variableName) {
        // Check if variable starts with any registered vault ID
        if (variableName == null || !variableName.contains("/")) {
            return false;
        }
        
        String vaultId = variableName.substring(0, variableName.indexOf('/'));
        return vaultClients.containsKey(vaultId);
    }

    /**
     * Resolves a vault variable to its secret value.
     * 
     * @param variableName The variable name in format: vaultId/path/to/secret.key
     * @return The secret value, or null if not found
     */
    public String resolve(String variableName) {
        if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
            Tr.debug(tc, "Resolving Vault variable: " + variableName);
        }

        // Extract vault ID
        int firstSlash = variableName.indexOf('/');
        if (firstSlash <= 0) {
            return null;
        }
        
        String vaultId = variableName.substring(0, firstSlash);
        VaultClient vaultClient = vaultClients.get(vaultId);
        
        if (vaultClient == null) {
            return null;
        }

        // Remove vault ID prefix
        String pathAndKey = variableName.substring(firstSlash + 1);

        // Variable format: path/to/secret.key
        int lastDot = pathAndKey.lastIndexOf('.');
        if (lastDot <= 0) {
            if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
                Tr.debug(tc, "Invalid Vault variable format (missing key): " + variableName);
            }
            return null;
        }

        String path = pathAndKey.substring(0, lastDot);
        String key = pathAndKey.substring(lastDot + 1);

        // Check cache first
        Map<String, String> vaultCache = cachedSecrets.computeIfAbsent(vaultId, k -> new ConcurrentHashMap<>());
        String cacheKey = pathAndKey;
        String cachedValue = vaultCache.get(cacheKey);
        if (cachedValue != null) {
            if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
                Tr.debug(tc, "Returning cached value for: " + variableName);
            }
            return cachedValue;
        }

        // Fetch from Vault
        try {
            Map<String, String> secrets = vaultClient.readSecret(path);
            
            // Cache all secrets from this path
            for (Map.Entry<String, String> entry : secrets.entrySet()) {
                vaultCache.put(path + "." + entry.getKey(), entry.getValue());
            }

            String value = secrets.get(key);
            if (value == null) {
                if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
                    Tr.debug(tc, "Secret key not found in Vault: " + key + " at path: " + path);
                }
            } else {
                if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
                    Tr.debug(tc, "Successfully retrieved value from Vault for: " + variableName);
                }
            }
            return value;

        } catch (VaultException e) {
            Tr.error(tc, "VAULT_SECRET_READ_FAILED", vaultId, variableName, e.getMessage());
            return null;
        }
    }

    /**
     * Registers a vault configuration with this resolver.
     * Called by VaultConfigService when a vault configuration is activated.
     * 
     * @param vaultId The unique ID of the vault
     * @param vaultClient The VaultClient instance for this vault
     */
    public void registerVault(String vaultId, VaultClient vaultClient) {
        vaultClients.put(vaultId, vaultClient);
        cachedSecrets.put(vaultId, new ConcurrentHashMap<>());
        
        if (TraceComponent.isAnyTracingEnabled() && tc.isInfoEnabled()) {
            Tr.info(tc, "VAULT_CONFIG_ACTIVATED", vaultId);
        }
    }

    /**
     * Unregisters a vault configuration from this resolver.
     * Called by VaultConfigService when a vault configuration is deactivated.
     * 
     * @param vaultId The unique ID of the vault to unregister
     */
    public void unregisterVault(String vaultId) {
        vaultClients.remove(vaultId);
        cachedSecrets.remove(vaultId);
        
        if (TraceComponent.isAnyTracingEnabled() && tc.isInfoEnabled()) {
            Tr.info(tc, "VAULT_CONFIG_DEACTIVATED", vaultId);
        }
    }
}

// Made with Bob
