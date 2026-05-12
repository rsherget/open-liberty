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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Map;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ConfigurationPolicy;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;

import com.ibm.websphere.ras.Tr;
import com.ibm.websphere.ras.TraceComponent;
import com.ibm.websphere.ras.annotation.Sensitive;
import com.ibm.websphere.ras.annotation.Trivial;
import com.ibm.ws.config.xml.internal.variables.ConfigVariableRegistry;
import com.ibm.wsspi.kernel.service.utils.SerializableProtectedString;

/**
 * OSGi Declarative Services component that processes vault configurations.
 * Each <vault> element in server.xml creates an instance of this component.
 */
@Component(configurationPid = "com.ibm.ws.config.vault",
           configurationPolicy = ConfigurationPolicy.REQUIRE,
           immediate = true,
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
        if (TraceComponent.isAnyTracingEnabled() && tc.isEventEnabled()) {
            Tr.event(tc, "Activating VaultConfigService");
        }

        try {
            configure(properties);
            
            // Register this vault with the variable resolver
            VaultVariableResolver resolver = ConfigVariableRegistry.getVaultVariableResolver();
            if (resolver != null) {
                resolver.registerVault(vaultId, vaultClient);
                if (TraceComponent.isAnyTracingEnabled() && tc.isInfoEnabled()) {
                    Tr.info(tc, "VAULT_CONFIG_ACTIVATED", vaultId);
                }
            } else {
                Tr.error(tc, "VAULT_RESOLVER_NOT_AVAILABLE");
            }
        } catch (Exception e) {
            Tr.error(tc, "VAULT_CONFIG_ACTIVATION_FAILED", vaultId, e.getMessage());
            throw new RuntimeException("Failed to activate Vault configuration: " + e.getMessage(), e);
        }
    }

    /**
     * Modifies the component configuration.
     */
    @Modified
    protected void modified(Map<String, Object> properties) {
        if (TraceComponent.isAnyTracingEnabled() && tc.isEventEnabled()) {
            Tr.event(tc, "Modifying VaultConfigService configuration");
        }

        try {
            configure(properties);
            
            // Re-register with updated client
            VaultVariableResolver resolver = ConfigVariableRegistry.getVaultVariableResolver();
            if (resolver != null) {
                resolver.registerVault(vaultId, vaultClient);
                if (TraceComponent.isAnyTracingEnabled() && tc.isInfoEnabled()) {
                    Tr.info(tc, "VAULT_CONFIG_MODIFIED", vaultId);
                }
            }
        } catch (Exception e) {
            Tr.error(tc, "VAULT_CONFIG_MODIFICATION_FAILED", vaultId, e.getMessage());
            throw new RuntimeException("Failed to modify Vault configuration: " + e.getMessage(), e);
        }
    }

    /**
     * Deactivates the component.
     */
    @Deactivate
    protected void deactivate() {
        if (TraceComponent.isAnyTracingEnabled() && tc.isEventEnabled()) {
            Tr.event(tc, "Deactivating VaultConfigService");
        }

        // Unregister from variable resolver
        VaultVariableResolver resolver = ConfigVariableRegistry.getVaultVariableResolver();
        if (resolver != null && vaultId != null) {
            resolver.unregisterVault(vaultId);
            if (TraceComponent.isAnyTracingEnabled() && tc.isInfoEnabled()) {
                Tr.info(tc, "VAULT_CONFIG_DEACTIVATED", vaultId);
            }
        }
    }

    /**
     * Configures the Vault client based on properties.
     */
    private void configure(Map<String, Object> properties) throws VaultException {
        // Extract configuration properties
        vaultId = getRequiredProperty(properties, PROP_ID);
        String url = getRequiredProperty(properties, PROP_URL);
        String token = getToken(properties);
        String namespace = getProperty(properties, PROP_NAMESPACE, null);
        int connectTimeout = getIntProperty(properties, PROP_CONNECT_TIMEOUT, 5000);
        int readTimeout = getIntProperty(properties, PROP_READ_TIMEOUT, 15000);

        // Create Vault client
        vaultClient = new VaultClient(url, token, namespace, connectTimeout, readTimeout);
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
