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
package com.ibm.ws.vault;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.ibm.ws.vault.auth.TokenAuthMethod;
import com.ibm.wsspi.security.crypto.CustomPasswordEncryption;
import com.ibm.wsspi.security.crypto.EncryptedInfo;
import com.ibm.wsspi.security.crypto.PasswordDecryptException;
import com.ibm.wsspi.security.crypto.PasswordEncryptException;

/**
 * BELLS-based CustomPasswordEncryption that retrieves passwords from HashiCorp Vault.
 *
 * <p>This is a plain Java class (no OSGi DS annotations). It is loaded by Liberty's BELLS
 * mechanism via META-INF/services and registered as an OSGi service via a PrototypeServiceFactory,
 * meaning Liberty may instantiate this class multiple times. Vault client state is therefore held
 * on static fields so all instances share a single connection pool.
 *
 * <p>The value after the {@code {custom}} tag in server.xml must be the base64 encoding of
 * the vault reference string: {@code vaultId/path/to/secret.key}
 *
 * <p>Auto-configuration from environment variables:
 * <ul>
 *   <li>VAULT_URL — required</li>
 *   <li>VAULT_TOKEN — required</li>
 *   <li>VAULT_NAMESPACE — optional</li>
 *   <li>VAULT_CONNECT_TIMEOUT — optional, milliseconds, default 5000</li>
 *   <li>VAULT_READ_TIMEOUT — optional, milliseconds, default 15000</li>
 * </ul>
 *
 * <p>The auto-configured vault is registered with the ID {@code "env"}.
 */
public class VaultPasswordEncryption implements CustomPasswordEncryption {

    private static final Logger logger = Logger.getLogger(VaultPasswordEncryption.class.getName());

    /**
     * Shared vault client map — static so all BELL instances use the same clients.
     * The BELL PrototypeServiceFactory creates a new instance per consumer; static
     * state ensures vault connections and cache are not duplicated.
     */
    private static final Map<String, VaultClient> vaultClients = new ConcurrentHashMap<>();

    /** Shared secret cache: vaultId -> (path.key -> value) */
    private static final Map<String, Map<String, String>> cachedSecrets = new ConcurrentHashMap<>();

    /** Tracks whether env-var auto-configuration has already run. */
    private static volatile boolean envConfigured = false;

    /**
     * No-arg constructor — called by BELLS via META-INF/services (potentially more than once).
     * Auto-configuration runs only on the first instantiation.
     */
    public VaultPasswordEncryption() {
        configureFromEnvironmentOnce();
    }

    // -------------------------------------------------------------------------
    // VaultClient registration API — called by VaultConfigService OSGi component
    // -------------------------------------------------------------------------

    /**
     * Register a VaultClient for a specific vault ID.
     * Called by VaultConfigService when a {@code <vault>} element is processed.
     */
    public void registerVault(String vaultId, VaultClient client) {
        vaultClients.put(vaultId, client);
        cachedSecrets.remove(vaultId); // invalidate stale cache on re-register
        logger.info("Registered vault: " + vaultId);
    }

    /**
     * Unregister a VaultClient by ID.
     */
    public void unregisterVault(String vaultId) {
        vaultClients.remove(vaultId);
        cachedSecrets.remove(vaultId);
        logger.fine("Unregistered vault: " + vaultId);
    }

    // -------------------------------------------------------------------------
    // CustomPasswordEncryption
    // -------------------------------------------------------------------------

    @Override
    public EncryptedInfo encrypt(byte[] decryptedBytes) throws PasswordEncryptException {
        throw new PasswordEncryptException(
                "Vault password encryption is not supported. " +
                "Store a base64-encoded vault reference using the {custom} tag.");
    }

    @Override
    public byte[] decrypt(EncryptedInfo info) throws PasswordDecryptException {
        if (info == null || info.getEncryptedBytes() == null) {
            throw new PasswordDecryptException("EncryptedInfo or encrypted bytes is null");
        }
        String vaultReference = new String(info.getEncryptedBytes(), StandardCharsets.UTF_8);
        logger.fine("Resolving vault reference: " + vaultReference);
        try {
            String password = resolveVaultReference(vaultReference);
            if (password == null) {
                throw new PasswordDecryptException("Failed to resolve vault reference: " + vaultReference);
            }
            return password.getBytes(StandardCharsets.UTF_8);
        } catch (VaultException e) {
            logger.log(Level.WARNING, "Failed to decrypt vault reference: " + vaultReference, e);
            throw new PasswordDecryptException(
                    "Failed to decrypt vault reference: " + vaultReference + " - " + e.getMessage(), e);
        }
    }

    @Override
    @SuppressWarnings("rawtypes")
    public void initialize(Map initializationData) {
        // Not used
    }

    // -------------------------------------------------------------------------
    // Internal
    // -------------------------------------------------------------------------

    private String resolveVaultReference(String vaultReference) throws VaultException {
        int firstSlash = vaultReference.indexOf('/');
        if (firstSlash <= 0) {
            throw new VaultException("Invalid vault reference format. Expected vaultId/path/to/secret.key, got: " + vaultReference);
        }
        String vaultId    = vaultReference.substring(0, firstSlash);
        String pathAndKey = vaultReference.substring(firstSlash + 1);

        VaultClient client = vaultClients.get(vaultId);
        if (client == null) {
            throw new VaultException("No vault client registered for ID: '" + vaultId
                    + "'. Available: " + vaultClients.keySet());
        }

        // Check cache
        Map<String, String> vaultCache = cachedSecrets.get(vaultId);
        if (vaultCache != null) {
            String cached = vaultCache.get(pathAndKey);
            if (cached != null) {
                logger.fine("Cache hit for vault reference: " + pathAndKey);
                return cached;
            }
        }

        // Parse path.key — last dot separates path from field name
        int lastDot = pathAndKey.lastIndexOf('.');
        if (lastDot <= 0) {
            throw new VaultException("Invalid vault reference format (missing key after dot). Got: " + vaultReference);
        }
        String path = pathAndKey.substring(0, lastDot);
        String key  = pathAndKey.substring(lastDot + 1);

        Map<String, String> secrets = client.readSecret(path);

        // Cache all keys from this path for future lookups
        if (vaultCache == null) {
            vaultCache = cachedSecrets.computeIfAbsent(vaultId, k -> new ConcurrentHashMap<>());
        }
        for (Map.Entry<String, String> entry : secrets.entrySet()) {
            vaultCache.put(path + "." + entry.getKey(), entry.getValue());
        }

        String value = secrets.get(key);
        if (value == null) {
            throw new VaultException("Key '" + key + "' not found at Vault path: " + path
                    + ". Available keys: " + secrets.keySet());
        }
        return value;
    }

    /**
     * Auto-configure a vault client from environment variables, running only once.
     */
    private static synchronized void configureFromEnvironmentOnce() {
        if (envConfigured) {
            return;
        }
        envConfigured = true;

        String url   = System.getenv("VAULT_URL");
        String token = System.getenv("VAULT_TOKEN");

        if (url == null || url.trim().isEmpty() || token == null || token.trim().isEmpty()) {
            logger.fine("VAULT_URL or VAULT_TOKEN not set; skipping env-based vault auto-configuration");
            return;
        }

        try {
            String namespace   = System.getenv("VAULT_NAMESPACE");
            int connectTimeout = getEnvInt("VAULT_CONNECT_TIMEOUT", 5000);
            int readTimeout    = getEnvInt("VAULT_READ_TIMEOUT", 15000);

            VaultClient client = new VaultClient(url, new TokenAuthMethod(token),
                                                 namespace, connectTimeout, readTimeout);
            vaultClients.put("env", client);
            logger.info("Auto-configured vault from environment variables: id=env, url=" + url);
        } catch (Exception e) {
            logger.log(Level.WARNING, "Failed to auto-configure vault from environment variables: " + e.getMessage(), e);
        }
    }

    private static int getEnvInt(String name, int defaultValue) {
        String v = System.getenv(name);
        if (v != null && !v.trim().isEmpty()) {
            try { return Integer.parseInt(v.trim()); } catch (NumberFormatException ignored) {}
        }
        return defaultValue;
    }
}
