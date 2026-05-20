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

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;

import com.ibm.websphere.ras.Tr;
import com.ibm.websphere.ras.TraceComponent;
import com.ibm.wsspi.security.crypto.CustomPasswordEncryption;
import com.ibm.wsspi.security.crypto.EncryptedInfo;
import com.ibm.wsspi.security.crypto.PasswordDecryptException;
import com.ibm.wsspi.security.crypto.PasswordEncryptException;

/**
 * Custom password encryption implementation that retrieves passwords from HashiCorp Vault.
 * 
 * Password format: {vault}vaultId/path/to/secret.key
 * Example: {vault}env/secret/liberty/config.keyPass
 * 
 * This implementation is registered as a CustomPasswordEncryption service and is automatically
 * discovered by Liberty's PasswordUtil when passwords with the {vault} tag are encountered.
 */
@Component(service = CustomPasswordEncryption.class,
           immediate = true,
           configurationPolicy = ConfigurationPolicy.OPTIONAL,
           property = { "service.vendor=IBM", "service.ranking:Integer=100" })
public class VaultPasswordEncryption implements CustomPasswordEncryption {

    private static final TraceComponent tc = Tr.register(VaultPasswordEncryption.class);
    
    // Static instance for access from inner VaultConfigService
    private static volatile VaultPasswordEncryption instance;
    
    // Map of vault ID to VaultClient
    private final Map<String, VaultClient> vaultClients = new ConcurrentHashMap<>();
    
    // Map of vault ID to cached secrets (vaultId -> (path.key -> value))
    private final Map<String, Map<String, String>> cachedSecrets = new ConcurrentHashMap<>();
    
    public VaultPasswordEncryption() {
        System.out.println("VaultPasswordEncryption: Constructor called");
    }
    
    @Activate
    protected void activate() {
        System.out.println("VaultPasswordEncryption: @Activate method called - Component is activating!");
        instance = this;
        if (TraceComponent.isAnyTracingEnabled() && tc.isInfoEnabled()) {
            Tr.info(tc, "VaultPasswordEncryption component activated");
        }
        
        // Auto-configure vault from environment variables if present
        configureFromEnvironment();
    }
    
    @Deactivate
    protected void deactivate() {
        System.out.println("VaultPasswordEncryption: @Deactivate method called");
        instance = null;
        vaultClients.clear();
        cachedSecrets.clear();
        if (TraceComponent.isAnyTracingEnabled() && tc.isInfoEnabled()) {
            Tr.info(tc, "VaultPasswordEncryption component deactivated");
        }
    }
    
    /**
     * Automatically configure a vault client from environment variables.
     * This allows vault configuration without any server.xml configuration.
     * 
     * Required environment variables:
     * - VAULT_URL: The URL of the HashiCorp Vault server
     * - VAULT_TOKEN: The authentication token
     * 
     * Optional environment variables:
     * - VAULT_NAMESPACE: Vault namespace (for Vault Enterprise)
     * - VAULT_CONNECT_TIMEOUT: Connection timeout in milliseconds (default: 5000)
     * - VAULT_READ_TIMEOUT: Read timeout in milliseconds (default: 15000)
     */
    private void configureFromEnvironment() {
        try {
            String url = System.getenv("VAULT_URL");
            String token = System.getenv("VAULT_TOKEN");
            
            if (url == null || url.trim().isEmpty()) {
                if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
                    Tr.debug(tc, "VAULT_URL environment variable not set, skipping automatic vault configuration");
                }
                return;
            }
            
            if (token == null || token.trim().isEmpty()) {
                if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
                    Tr.debug(tc, "VAULT_TOKEN environment variable not set, skipping automatic vault configuration");
                }
                return;
            }
            
            String namespace = System.getenv("VAULT_NAMESPACE");
            int connectTimeout = getEnvInt("VAULT_CONNECT_TIMEOUT", 5000);
            int readTimeout = getEnvInt("VAULT_READ_TIMEOUT", 15000);
            
            VaultClient client = new VaultClient(url, token, namespace, connectTimeout, readTimeout);
            registerVault("env", client);
            
            if (TraceComponent.isAnyTracingEnabled() && tc.isInfoEnabled()) {
                Tr.info(tc, "Auto-configured vault from environment variables: id=env, url=" + url);
            }
            System.out.println("VaultPasswordEncryption: Auto-configured vault from environment: id=env, url=" + url);
            
        } catch (Exception e) {
            Tr.error(tc, "VAULT_AUTO_CONFIG_FAILED", e.getMessage());
            if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
                Tr.debug(tc, "Failed to auto-configure vault from environment", e);
            }
        }
    }
    
    /**
     * Helper to get integer from environment variable with default value.
     */
    private int getEnvInt(String name, int defaultValue) {
        String value = System.getenv(name);
        if (value != null && !value.trim().isEmpty()) {
            try {
                return Integer.parseInt(value.trim());
            } catch (NumberFormatException e) {
                if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
                    Tr.debug(tc, "Invalid integer value for " + name + ": " + value + ", using default: " + defaultValue);
                }
            }
        }
        return defaultValue;
    }
    
    /**
     * Get the singleton instance of VaultPasswordEncryption.
     */
    public static VaultPasswordEncryption getInstance() {
        return instance;
    }
    
    /**
     * Register a vault client. Called when a vault is configured.
     */
    public void registerVault(String vaultId, VaultClient client) {
        System.out.println("VaultPasswordEncryption: Registering vault: " + vaultId);
        vaultClients.put(vaultId, client);
        if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
            Tr.debug(tc, "Registered vault client for ID: " + vaultId);
        }
    }
    
    /**
     * Unregister a vault client.
     */
    public void unregisterVault(String vaultId) {
        System.out.println("VaultPasswordEncryption: Unregistering vault: " + vaultId);
        vaultClients.remove(vaultId);
        cachedSecrets.remove(vaultId);
        if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
            Tr.debug(tc, "Unregistered vault client for ID: " + vaultId);
        }
    }

    @Override
    public EncryptedInfo encrypt(byte[] decrypted_bytes) throws PasswordEncryptException {
        // Encryption is not supported - vault passwords are references, not encrypted values
        throw new PasswordEncryptException("Vault password encryption is not supported. " +
                                          "Use {vault}vaultId/path/to/secret.key format to reference vault secrets.");
    }

    @Override
    public byte[] decrypt(EncryptedInfo info) throws PasswordDecryptException {
        System.out.println("VaultPasswordEncryption: decrypt called");
        
        if (info == null || info.getEncryptedBytes() == null) {
            throw new PasswordDecryptException("EncryptedInfo or encrypted bytes is null");
        }
        
        // The encrypted bytes contain the vault reference: vaultId/path/to/secret.key
        String vaultReference = new String(info.getEncryptedBytes(), StandardCharsets.UTF_8);
        System.out.println("VaultPasswordEncryption: Decrypting vault reference: " + vaultReference);
        
        if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
            Tr.debug(tc, "Decrypting vault reference: " + vaultReference);
        }
        
        try {
            String password = resolveVaultReference(vaultReference);
            if (password == null) {
                throw new PasswordDecryptException("Failed to resolve vault reference: " + vaultReference);
            }
            return password.getBytes(StandardCharsets.UTF_8);
        } catch (VaultException e) {
            Tr.error(tc, "VAULT_PASSWORD_DECRYPT_FAILED", vaultReference, e.getMessage());
            throw new PasswordDecryptException("Failed to decrypt vault reference: " + vaultReference + " - " + e.getMessage(), e);
        }
    }
    
    /**
     * Resolves a vault reference to its actual password value.
     * 
     * @param vaultReference Format: vaultId/path/to/secret.key
     * @return The password from vault
     * @throws VaultException if resolution fails
     */
    private String resolveVaultReference(String vaultReference) throws VaultException {
        if (vaultReference == null || vaultReference.trim().isEmpty()) {
            throw new VaultException("Vault reference is null or empty");
        }
        
        // Parse: vaultId/path/to/secret.key
        int firstSlash = vaultReference.indexOf('/');
        if (firstSlash <= 0) {
            throw new VaultException("Invalid vault reference format. Expected: vaultId/path/to/secret.key, got: " + vaultReference);
        }
        
        String vaultId = vaultReference.substring(0, firstSlash);
        String pathAndKey = vaultReference.substring(firstSlash + 1);
        
        VaultClient vaultClient = vaultClients.get(vaultId);
        if (vaultClient == null) {
            throw new VaultException("No vault client registered for ID: " + vaultId + ". Available vaults: " + vaultClients.keySet());
        }
        
        // Check cache
        Map<String, String> vaultCache = cachedSecrets.get(vaultId);
        if (vaultCache != null) {
            String cachedValue = vaultCache.get(pathAndKey);
            if (cachedValue != null) {
                if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
                    Tr.debug(tc, "Returning cached value for: " + vaultReference);
                }
                return cachedValue;
            }
        }
        
        // Parse path and key: path/to/secret.key
        int lastDot = pathAndKey.lastIndexOf('.');
        if (lastDot <= 0) {
            throw new VaultException("Invalid vault reference format (missing key). Expected: vaultId/path/to/secret.key, got: " + vaultReference);
        }
        
        String path = pathAndKey.substring(0, lastDot);
        String key = pathAndKey.substring(lastDot + 1);
        
        // Fetch from Vault
        Map<String, String> secrets = vaultClient.readSecret(path);
        
        if (vaultCache == null) {
            vaultCache = cachedSecrets.computeIfAbsent(vaultId, k -> new ConcurrentHashMap<>());
        }
        
        // Cache all secrets from this path
        for (Map.Entry<String, String> entry : secrets.entrySet()) {
            vaultCache.put(path + "." + entry.getKey(), entry.getValue());
        }
        
        String value = secrets.get(key);
        if (value == null) {
            throw new VaultException("Secret key not found in Vault: " + key + " at path: " + path);
        }
        
        if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
            Tr.debug(tc, "Successfully retrieved password from Vault for: " + vaultReference);
        }
        
        return value;
    }

    @Override
    public void initialize(Map initialization_data) {
        // Reserved for future use - not currently called by Liberty
        if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
            Tr.debug(tc, "initialize called with data: " + initialization_data);
        }
    }
}

// Made with Bob
