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
package com.ibm.ws.config.xml;

import com.ibm.websphere.ras.annotation.Sensitive;

/**
 * Service interface for pluggable variable resolvers.
 * Implementations can provide custom variable resolution logic for specific variable patterns.
 * 
 * <p>Variable resolvers are called when a variable is not found in the standard variable registry.
 * They can resolve variables on-demand from external sources like HashiCorp Vault, AWS Secrets Manager, etc.
 * 
 * <p>Example usage:
 * <pre>
 * &#64;Component(service = VariableResolver.class)
 * public class VaultVariableResolver implements VariableResolver {
 *     &#64;Override
 *     public boolean canResolve(String variableName) {
 *         return variableName.startsWith("myVault/");
 *     }
 *     
 *     &#64;Override
 *     public String resolve(String variableName) {
 *         // Fetch from Vault
 *         return fetchFromVault(variableName);
 *     }
 * }
 * </pre>
 */
public interface VariableResolver {
    
    /**
     * Determines if this resolver can resolve the given variable.
     * 
     * @param variableName The name of the variable (without ${ } delimiters)
     * @return true if this resolver can resolve the variable, false otherwise
     */
    boolean canResolve(String variableName);
    
    /**
     * Resolves the given variable to its value.
     * This method is only called if {@link #canResolve(String)} returns true.
     * 
     * @param variableName The name of the variable (without ${ } delimiters)
     * @return The resolved value, or null if the variable cannot be resolved
     */
    @Sensitive
    String resolve(String variableName);
    
    /**
     * Returns the priority of this resolver. Resolvers with higher priority are called first.
     * Default priority is 0.
     * 
     * @return The priority value (higher values = higher priority)
     */
    default int getPriority() {
        return 0;
    }
}

// Made with Bob
