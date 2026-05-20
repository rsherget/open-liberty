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

import com.ibm.websphere.ras.Tr;
import com.ibm.websphere.ras.TraceComponent;
import com.ibm.websphere.ras.annotation.Sensitive;
import com.ibm.websphere.ras.annotation.Trivial;
import com.ibm.wsspi.kernel.service.utils.SerializableProtectedString;

/**
 * Component that handles <vault> elements from server.xml.
 * Each <vault> element creates an instance of this component.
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

    @Activate
    protected void activate(Map<String, Object> properties) {
        System.out.println("VaultConfigService: Activating...");
        if (TraceComponent.isAnyTracingEnabled() && tc.isEventEnabled()) {
            Tr.event(tc, "Activating VaultConfigService");
        }

        try {
            vaultId = getRequiredProperty(properties, PROP_ID);
            String url = getRequiredProperty(properties, PROP_URL);
            String token = getToken(properties);
            String namespace = (String) properties.get(PROP_NAMESPACE);
            Integer connectTimeout = (Integer) properties.get(PROP_CONNECT_TIMEOUT);
            Integer readTimeout = (Integer) properties.get(PROP_READ_TIMEOUT);
            
            vaultClient = new VaultClient(
                url,
                token,
                namespace,
                connectTimeout != null ? connectTimeout : 5000,
                readTimeout != null ? readTimeout : 15000
            );
            
            // Register with VaultPasswordEncryption
            VaultPasswordEncryption passwordEncryption = VaultPasswordEncryption.getInstance();
            if (passwordEncryption != null) {
                passwordEncryption.registerVault(vaultId, vaultClient);
                System.out.println("VaultConfigService: Registered vault with VaultPasswordEncryption: " + vaultId);
                if (TraceComponent.isAnyTracingEnabled() && tc.isInfoEnabled()) {
                    Tr.info(tc, "VAULT_CONFIG_ACTIVATED", vaultId);
                }
            } else {
                Tr.warning(tc, "VaultPasswordEncryption not available, vault registration delayed");
                System.out.println("VaultConfigService: VaultPasswordEncryption not available yet");
            }
            
        } catch (Exception e) {
            System.out.println("VaultConfigService: ERROR - Activation failed: " + e.getMessage());
            e.printStackTrace();
            Tr.error(tc, "VAULT_CONFIG_ACTIVATION_FAILED", vaultId, e.getMessage());
            throw new RuntimeException("Failed to activate Vault configuration: " + e.getMessage(), e);
        }
    }

    @Modified
    protected void modified(Map<String, Object> properties) {
        System.out.println("VaultConfigService: Modifying configuration for vault: " + vaultId);
        if (TraceComponent.isAnyTracingEnabled() && tc.isEventEnabled()) {
            Tr.event(tc, "Modifying VaultConfigService configuration");
        }

        try {
            VaultPasswordEncryption passwordEncryption = VaultPasswordEncryption.getInstance();
            if (passwordEncryption != null && vaultId != null) {
                passwordEncryption.unregisterVault(vaultId);
            }
            
            vaultId = getRequiredProperty(properties, PROP_ID);
            String url = getRequiredProperty(properties, PROP_URL);
            String token = getToken(properties);
            String namespace = (String) properties.get(PROP_NAMESPACE);
            Integer connectTimeout = (Integer) properties.get(PROP_CONNECT_TIMEOUT);
            Integer readTimeout = (Integer) properties.get(PROP_READ_TIMEOUT);
            
            vaultClient = new VaultClient(
                url,
                token,
                namespace,
                connectTimeout != null ? connectTimeout : 5000,
                readTimeout != null ? readTimeout : 15000
            );
            
            if (passwordEncryption != null) {
                passwordEncryption.registerVault(vaultId, vaultClient);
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

    @Deactivate
    protected void deactivate() {
        System.out.println("VaultConfigService: Deactivating vault: " + vaultId);
        if (TraceComponent.isAnyTracingEnabled() && tc.isEventEnabled()) {
            Tr.event(tc, "Deactivating VaultConfigService");
        }

        VaultPasswordEncryption passwordEncryption = VaultPasswordEncryption.getInstance();
        if (passwordEncryption != null && vaultId != null) {
            passwordEncryption.unregisterVault(vaultId);
            System.out.println("VaultConfigService: Unregistered vault from VaultPasswordEncryption: " + vaultId);
            if (TraceComponent.isAnyTracingEnabled() && tc.isInfoEnabled()) {
                Tr.info(tc, "VAULT_CONFIG_DEACTIVATED", vaultId);
            }
        }
    }

    private String getToken(Map<String, Object> properties) throws VaultException {
        String token = getPasswordProperty(properties, PROP_TOKEN);
        if (token != null && !token.isEmpty()) {
            return token;
        } else {
            throw new VaultException("Property 'token' must be specified");
        }
    }
    
    @Sensitive
    @Trivial
    private String getPasswordProperty(Map<String, Object> properties, String key) {
        Object value = properties.get(key);
        if (value == null) {
            return null;
        }
        
        if (value instanceof SerializableProtectedString) {
            char[] passwordChars = ((SerializableProtectedString) value).getChars();
            if (passwordChars != null && passwordChars.length > 0) {
                return new String(passwordChars);
            }
        }
        
        if (value instanceof String) {
            String strValue = (String) value;
            if (!"*****".equals(strValue)) {
                return strValue;
            }
        }
        
        if (value instanceof char[]) {
            return new String((char[]) value);
        }
        
        return null;
    }
    
    @Trivial
    private String getRequiredProperty(Map<String, Object> properties, String key) throws VaultException {
        Object value = properties.get(key);
        if (value == null) {
            throw new VaultException("Required property '" + key + "' is missing");
        }
        return value.toString();
    }
}

// Made with Bob
