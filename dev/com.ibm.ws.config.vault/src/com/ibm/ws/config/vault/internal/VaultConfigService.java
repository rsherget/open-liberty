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

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;

import com.ibm.websphere.ras.Tr;
import com.ibm.websphere.ras.TraceComponent;
import com.ibm.websphere.ras.annotation.Sensitive;
import com.ibm.websphere.ras.annotation.Trivial;
import com.ibm.wsspi.kernel.service.utils.SerializableProtectedString;

/**
 * OSGi Declarative Services component that processes vault configurations.
 * Each <vault> element in server.xml creates an instance of this component.
 */
@Component(configurationPid = "com.ibm.ws.config.vault",
           configurationPolicy = ConfigurationPolicy.REQUIRE,
           immediate = false,
           property = { "service.vendor=IBM" })
public class VaultConfigService {

    private static final TraceComponent tc = Tr.register(VaultConfigService.class);

    private static final String PROP_ID = "id";
    private static final String PROP_URL = "url";
    private static final String PROP_TOKEN = "token";
    private static final String PROP_NAMESPACE = "namespace";
    private static final String PROP_CONNECT_TIMEOUT = "connectTimeout";
    private static final String PROP_READ_TIMEOUT = "readTimeout";

    private String vaultId;
    private VaultClient vaultClient;

    /**
     * Activates the component when configuration is available.
     */
    @Activate
    protected void activate(Map<String, Object> properties) {
        System.out.println("VaultConfigService: Activating...");
        if (TraceComponent.isAnyTracingEnabled() && tc.isEventEnabled()) {
            Tr.event(tc, "Activating VaultConfigService");
        }

        try {
            // Extract configuration
            vaultId = getRequiredProperty(properties, PROP_ID);
            String url = getRequiredProperty(properties, PROP_URL);
            String token = getToken(properties);
            String namespace = (String) properties.get(PROP_NAMESPACE);
            Integer connectTimeout = (Integer) properties.get(PROP_CONNECT_TIMEOUT);
            Integer readTimeout = (Integer) properties.get(PROP_READ_TIMEOUT);
            
            // Create VaultClient
            vaultClient = new VaultClient(
                url,
                token,
                namespace,
                connectTimeout != null ? connectTimeout : 5000,
                readTimeout != null ? readTimeout : 15000
            );
            
            // Start background thread to wait for VaultVariableResolver and register vault
            // This prevents blocking OSGi component activation
            final String finalVaultId = vaultId;
            final VaultClient finalVaultClient = vaultClient;
            
            Thread registrationThread = new Thread(() -> {
                System.out.println("VaultConfigService: Background thread started, waiting for VaultVariableResolver...");
                
                // Poll for VaultVariableResolver to become available (with timeout)
                VaultVariableResolver resolver = null;
                int attempts = 0;
                int maxAttempts = 300; // 30 seconds total (300 * 100ms)
                
                while (resolver == null && attempts < maxAttempts) {
                    resolver = VaultVariableResolver.getInstance();
                    if (resolver == null) {
                        attempts++;
                        try {
                            Thread.sleep(100); // Wait 100ms between attempts
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            System.out.println("VaultConfigService: Interrupted while waiting for VaultVariableResolver");
                            return;
                        }
                    }
                }
                
                if (resolver == null) {
                    System.out.println("VaultConfigService: VaultVariableResolver not available after " + (maxAttempts * 100) + "ms timeout");
                    return;
                }
                
                System.out.println("VaultConfigService: VaultVariableResolver found after " + (attempts * 100) + "ms");
                System.out.println("VaultConfigService: Registering vault with VaultVariableResolver");
                Runnable refreshCallback = resolver.registerVault(finalVaultId, finalVaultClient);
                System.out.println("VaultConfigService: Configuration validated for vault ID: " + finalVaultId);
                if (TraceComponent.isAnyTracingEnabled() && tc.isInfoEnabled()) {
                    Tr.info(tc, "VAULT_CONFIG_ACTIVATED", finalVaultId);
                }
                
                // Now trigger configuration refresh so variables can be re-evaluated with the vault client
                if (refreshCallback != null) {
                    System.out.println("VaultConfigService: Triggering configuration refresh after vault registration");
                    refreshCallback.run();
                } else {
                    System.out.println("VaultConfigService: No refresh callback available");
                }
            }, "VaultConfigService-Registration");
            
            registrationThread.setDaemon(true);
            registrationThread.start();
            
            System.out.println("VaultConfigService: Activation complete, vault registration will happen in background");
            
        } catch (Exception e) {
            System.out.println("VaultConfigService: ERROR - Activation failed: " + e.getMessage());
            e.printStackTrace();
            Tr.error(tc, "VAULT_CONFIG_ACTIVATION_FAILED", vaultId, e.getMessage());
            throw new RuntimeException("Failed to activate Vault configuration: " + e.getMessage(), e);
        }
    }

    /**
     * Modifies the component configuration.
     */
    @Modified
    protected void modified(Map<String, Object> properties) {
        System.out.println("VaultConfigService: Modifying configuration for vault: " + vaultId);
        if (TraceComponent.isAnyTracingEnabled() && tc.isEventEnabled()) {
            Tr.event(tc, "Modifying VaultConfigService configuration");
        }

        try {
            // Unregister old vault client
            VaultVariableResolver resolver = VaultVariableResolver.getInstance();
            if (resolver != null && vaultId != null) {
                resolver.unregisterVault(vaultId);
            }
            
            // Extract and validate configuration
            vaultId = getRequiredProperty(properties, PROP_ID);
            String url = getRequiredProperty(properties, PROP_URL);
            String token = getToken(properties);
            String namespace = (String) properties.get(PROP_NAMESPACE);
            Integer connectTimeout = (Integer) properties.get(PROP_CONNECT_TIMEOUT);
            Integer readTimeout = (Integer) properties.get(PROP_READ_TIMEOUT);
            
            // Create new VaultClient
            vaultClient = new VaultClient(
                url,
                token,
                namespace,
                connectTimeout != null ? connectTimeout : 5000,
                readTimeout != null ? readTimeout : 15000
            );
            
            // Register new vault client
            resolver = VaultVariableResolver.getInstance();
            if (resolver != null) {
                resolver.registerVault(vaultId, vaultClient);
            }
            
            System.out.println("VaultConfigService: Configuration modified for vault ID: " + vaultId);
            if (TraceComponent.isAnyTracingEnabled() && tc.isInfoEnabled()) {
                Tr.info(tc, "VAULT_CONFIG_MODIFIED", vaultId);
            }
        } catch (Exception e) {
            System.out.println("VaultConfigService: ERROR - Modification failed: " + e.getMessage());
            Tr.error(tc, "VAULT_CONFIG_MODIFICATION_FAILED", vaultId, e.getMessage());
            throw new RuntimeException("Failed to modify Vault configuration: " + e.getMessage(), e);
        }
    }

    /**
     * Deactivates the component.
     */
    @Deactivate
    protected void deactivate() {
        System.out.println("VaultConfigService: Deactivating vault: " + vaultId);
        if (TraceComponent.isAnyTracingEnabled() && tc.isEventEnabled()) {
            Tr.event(tc, "Deactivating VaultConfigService");
        }

        VaultVariableResolver resolver = VaultVariableResolver.getInstance();
        if (resolver != null && vaultId != null) {
            resolver.unregisterVault(vaultId);
            if (TraceComponent.isAnyTracingEnabled() && tc.isInfoEnabled()) {
                Tr.info(tc, "VAULT_CONFIG_DEACTIVATED", vaultId);
            }
            System.out.println("VaultConfigService: Vault deactivated: " + vaultId);
        }
    }

    /**
     * Gets the authentication token from the token property.
     */
    private String getToken(Map<String, Object> properties) throws VaultException {
        String token = getPasswordProperty(properties, PROP_TOKEN);

        if (token != null && !token.isEmpty()) {
            return token;
        } else {
            throw new VaultException("Property 'token' must be specified");
        }
    }
    
    /**
     * Gets a password property, handling SerializableProtectedString.
     */
    @Sensitive
    @Trivial
    private String getPasswordProperty(Map<String, Object> properties, String key) {
        Object value = properties.get(key);
        if (value == null) {
            return null;
        }
        
        // Handle SerializableProtectedString (Liberty's password wrapper)
        if (value instanceof SerializableProtectedString) {
            char[] passwordChars = ((SerializableProtectedString) value).getChars();
            if (passwordChars != null && passwordChars.length > 0) {
                return new String(passwordChars);
            }
        }
        
        // Handle String
        if (value instanceof String) {
            String strValue = (String) value;
            // Skip obfuscated values
            if (!"*****".equals(strValue)) {
                return strValue;
            }
        }
        
        // Handle char array
        if (value instanceof char[]) {
            return new String((char[]) value);
        }
        
        return null;
    }

    // Utility methods for extracting configuration properties

    @Trivial
    private String getRequiredProperty(Map<String, Object> properties, String key) throws VaultException {
        String value = getProperty(properties, key, null);
        if (value == null || value.isEmpty()) {
            throw new VaultException("Required property '" + key + "' is missing");
        }
        return value;
    }

    @Trivial
    private String getProperty(Map<String, Object> properties, String key, String defaultValue) {
        Object value = properties.get(key);
        if (value instanceof String) {
            return (String) value;
        }
        return defaultValue;
    }

    @Trivial
    private int getIntProperty(Map<String, Object> properties, String key, int defaultValue) {
        Object value = properties.get(key);
        if (value instanceof Integer) {
            return (Integer) value;
        } else if (value instanceof String) {
            try {
                return Integer.parseInt((String) value);
            } catch (NumberFormatException e) {
                return defaultValue;
            }
        }
        return defaultValue;
    }
}

// Made with Bob
