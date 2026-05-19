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
package com.ibm.ws.config.vault.internal;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;

import com.ibm.websphere.ras.Tr;
import com.ibm.websphere.ras.TraceComponent;
import com.ibm.websphere.ras.annotation.Sensitive;
import com.ibm.wsspi.kernel.service.utils.SerializableProtectedString;
import com.ibm.ws.config.xml.VariableResolver;

/**
 * Variable resolver that fetches secrets from HashiCorp Vault.
 * Registered as a Declarative Services component with immediate=true
 * to ensure it's available before configuration processing begins.
 */
@Component(service = {VariableResolver.class, VaultVariableResolver.class},
           immediate = true,
           property = { "service.vendor=IBM", "service.ranking:Integer=100" })
public class VaultVariableResolver implements VariableResolver {

    private static final TraceComponent tc = Tr.register(VaultVariableResolver.class);
    
    // Static instance for direct access by VaultConfigService
    private static volatile VaultVariableResolver instance;
    
    // Readiness tracking
    private volatile boolean ready = false;
    private volatile Runnable readyCallback;
    
    public VaultVariableResolver() {
        System.out.println("VaultVariableResolver: Constructor called");
    }
    
    @Activate
    protected void activate() {
        System.out.println("VaultVariableResolver: @Activate method called - Component is activating!");
        instance = this;
        if (TraceComponent.isAnyTracingEnabled() && tc.isInfoEnabled()) {
            Tr.info(tc, "VaultVariableResolver component activated");
        }
    }
    
    /**
     * Get the singleton instance of VaultVariableResolver.
     * This allows VaultConfigService to access it directly without DS injection.
     */
    public static VaultVariableResolver getInstance() {
        return instance;
    }

    // Map of vault ID to VaultClient (registered by VaultConfigService)
    private final Map<String, VaultClient> vaultClients = new ConcurrentHashMap<>();
    
    // Map of vault ID to cached secrets (vaultId -> (path.key -> value))
    private final Map<String, Map<String, String>> cachedSecrets = new ConcurrentHashMap<>();
    
    /**
     * Register a vault client. Called by VaultConfigService when a vault is configured.
     * Returns a Runnable that can be used to trigger a configuration refresh.
     */
    public Runnable registerVault(String vaultId, VaultClient client) {
        System.out.println("VaultVariableResolver: Registering vault: " + vaultId);
        vaultClients.put(vaultId, client);
        if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
            Tr.debug(tc, "Registered vault client for ID: " + vaultId);
        }
        
        // Mark as ready when first vault is registered
        if (!ready) {
            markReady();
        }
        
        // Return the refresh callback so VaultConfigService can trigger it after registration
        return configRefreshCallback;
    }
    
    /**
     * Marks this resolver as ready and notifies the callback.
     */
    private void markReady() {
        System.out.println("VaultVariableResolver: Marking resolver as ready");
        ready = true;
        if (readyCallback != null) {
            System.out.println("VaultVariableResolver: Invoking ready callback");
            readyCallback.run();
        }
        if (TraceComponent.isAnyTracingEnabled() && tc.isInfoEnabled()) {
            Tr.info(tc, "VaultVariableResolver is now ready");
        }
    }
    
    private volatile Runnable configRefreshCallback;
    
    /**
     * Set the configuration refresh callback. Called by ConfigVariableRegistry.
     */
    public void setConfigRefreshCallback(Runnable callback) {
        this.configRefreshCallback = callback;
    }
    
    /**
     * Unregister a vault client. Called by VaultConfigService when a vault is removed.
     */
    public void unregisterVault(String vaultId) {
        System.out.println("VaultVariableResolver: Unregistering vault: " + vaultId);
        vaultClients.remove(vaultId);
        cachedSecrets.remove(vaultId);
        if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
            Tr.debug(tc, "Unregistered vault client for ID: " + vaultId);
        }
    }
    
    // ThreadLocal to share indexOf result between canResolve() and resolve()
    // This optimization avoids scanning the string twice for the same variable
    private static final ThreadLocal<Integer> lastSlashIndex = new ThreadLocal<>();

    /**
     * Returns the priority of this resolver.
     * Vault resolver has high priority (100) to be checked early in the resolution chain.
     *
     * @return The priority value (higher = checked first)
     */
    @Override
    public int getPriority() {
        return 100;
    }
    
    /**
     * Indicates whether this resolver is ready to resolve variables.
     * The resolver is ready once at least one vault client has been registered.
     *
     * @return true if ready, false otherwise
     */
    @Override
    public boolean isReady() {
        return ready;
    }
    
    /**
     * Sets a callback to be invoked when this resolver becomes ready.
     *
     * @param readyCallback The callback to invoke when ready
     */
    @Override
    public void setReadyCallback(Runnable readyCallback) {
        System.out.println("VaultVariableResolver: setReadyCallback called");
        this.readyCallback = readyCallback;
        // If already ready, invoke callback immediately
        if (ready && readyCallback != null) {
            System.out.println("VaultVariableResolver: Already ready, invoking callback immediately");
            readyCallback.run();
        }
    }

    /**
     * Checks if this resolver can resolve the given variable name.
     *
     * @param variableName The variable name to check
     * @return true if the variable starts with a registered vault ID
     */
    @Override
    public boolean canResolve(String variableName) {
        System.out.println("VaultVariableResolver: canResolve called for: " + variableName);
        // Check if variable starts with any registered vault ID
        if (variableName == null) {
            lastSlashIndex.remove();
            System.out.println("VaultVariableResolver: canResolve returning false (null variable)");
            return false;
        }
        
        // Optimize: use indexOf directly and cache result for resolve()
        int slashIndex = variableName.indexOf('/');
        lastSlashIndex.set(slashIndex);
        
        if (slashIndex <= 0) {
            System.out.println("VaultVariableResolver: canResolve returning false (no slash or slash at start)");
            return false;
        }
        
        String vaultId = variableName.substring(0, slashIndex);
        
        // Check if we have a registered vault client
        boolean canResolve = vaultClients.containsKey(vaultId);
        System.out.println("VaultVariableResolver: canResolve for vaultId '" + vaultId + "' = " + canResolve + " (registered vaults: " + vaultClients.keySet() + ")");
        return canResolve;
    }

    /**
     * Resolves a vault variable to its secret value.
     *
     * @param variableName The variable name in format: vaultId/path/to/secret.key
     * @return The secret value, or null if not found
     */
    @Override
    public String resolve(String variableName) {
        System.out.println("VaultVariableResolver: resolve called for: " + variableName);
        if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
            Tr.debug(tc, "Resolving Vault variable: " + variableName);
        }

        // Extract vault ID - reuse indexOf result from canResolve() if available
        Integer cachedIndex = lastSlashIndex.get();
        int firstSlash = (cachedIndex != null && cachedIndex > 0) ? cachedIndex : variableName.indexOf('/');
        lastSlashIndex.remove(); // Clean up ThreadLocal
        
        if (firstSlash <= 0) {
            return null;
        }
        
        String vaultId = variableName.substring(0, firstSlash);
        
        // Get registered VaultClient
        VaultClient vaultClient = vaultClients.get(vaultId);
        
        if (vaultClient == null) {
            if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
                Tr.debug(tc, "No vault client registered for ID: " + vaultId);
            }
            return null;
        }

        // Remove vault ID prefix
        String pathAndKey = variableName.substring(firstSlash + 1);

        // Check cache BEFORE parsing path/key (optimization: avoid string operations if cached)
        Map<String, String> vaultCache = cachedSecrets.get(vaultId);
        if (vaultCache != null) {
            String cachedValue = vaultCache.get(pathAndKey);
            if (cachedValue != null) {
                if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
                    Tr.debug(tc, "Returning cached value for: " + variableName);
                }
                return cachedValue;
            }
        }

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

        // Fetch from Vault
        try {
            Map<String, String> secrets = vaultClient.readSecret(path);
            
            // Ensure cache exists (use computeIfAbsent only when needed)
            if (vaultCache == null) {
                vaultCache = cachedSecrets.computeIfAbsent(vaultId, k -> new ConcurrentHashMap<>());
            }
            
            // Cache all secrets from this path - optimize by pre-sizing if needed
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

}

// Made with Bob
