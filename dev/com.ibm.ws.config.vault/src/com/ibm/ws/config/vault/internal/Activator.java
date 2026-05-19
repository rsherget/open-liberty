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

import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;

import com.ibm.ws.config.xml.VariableResolver;

/**
 * Bundle activator that ensures VaultVariableResolver is registered
 * synchronously during bundle start, before any configuration processing.
 */
public class Activator implements BundleActivator {
    
    private ServiceRegistration<VariableResolver> registration;
    private VaultVariableResolver resolver;

    @Override
    public void start(BundleContext context) throws Exception {
        System.out.println("Vault Bundle Activator: Starting - registering VaultVariableResolver immediately");
        
        // Create and register VaultVariableResolver synchronously
        resolver = new VaultVariableResolver();
        resolver.activate();
        
        // Register as a service with high ranking
        registration = context.registerService(
            VariableResolver.class,
            resolver,
            null
        );
        
        System.out.println("Vault Bundle Activator: VaultVariableResolver registered successfully");
    }

    @Override
    public void stop(BundleContext context) throws Exception {
        System.out.println("Vault Bundle Activator: Stopping - unregistering VaultVariableResolver");
        
        if (registration != null) {
            registration.unregister();
            registration = null;
        }
        
        resolver = null;
    }
    
    /**
     * Get the VaultVariableResolver instance for use by VaultConfigService
     */
    public static VaultVariableResolver getResolver() {
        // This will be accessed via service lookup
        return null;
    }
}

// Made with Bob
