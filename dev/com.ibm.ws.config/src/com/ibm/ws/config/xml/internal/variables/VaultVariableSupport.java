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
package com.ibm.ws.config.xml.internal.variables;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;

import com.ibm.websphere.ras.annotation.Sensitive;
import com.ibm.ws.config.xml.VaultVariableException;
import com.ibm.ws.config.xml.VaultVariableProvider;
import com.ibm.ws.config.xml.LibertyVariable;
import com.ibm.ws.config.xml.internal.ConfigComparator.DeltaType;
import com.ibm.ws.config.xml.internal.XMLConfigConstants;

/**
 * Tracks {@link VaultVariableProvider}s and answers the questions the configuration
 * evaluator asks about vault variables ({@code ${vault::...}}).
 *
 * <p>Values obtained from a provider are never stored here.
 */
public class VaultVariableSupport {

    /** Variable name prefix handled by vault providers. */
    public static final String PREFIX = "vault::";

    private final CopyOnWriteArrayList<VaultVariableProvider> providers = new CopyOnWriteArrayList<VaultVariableProvider>();

    /**
     * Every vault name that has been asked about. Only names are kept, never values. A provider
     * is usually registered after the first evaluation of server.xml, so it could not have been
     * told about these names at the time; they are replayed to it when it registers.
     */
    private final Set<String> askedNames = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    public void addProvider(VaultVariableProvider provider) {
        if (providers.addIfAbsent(provider)) {
            for (String name : askedNames) {
                provider.isAvailable(name);
            }
        }
    }

    public void removeProvider(VaultVariableProvider provider) {
        providers.remove(provider);
    }

    /** True if the name belongs to the vault namespace, whether or not a provider exists. */
    public static boolean isVaultName(String variableName) {
        return variableName != null && variableName.startsWith(PREFIX);
    }

    /** True if the value contains at least one {@code ${vault::...}} reference. */
    public static boolean containsVaultReference(String value) {
        if (value == null || value.indexOf(PREFIX) < 0) {
            return false;
        }
        Matcher matcher = XMLConfigConstants.VAR_PATTERN.matcher(value);
        while (matcher.find()) {
            if (isVaultName(matcher.group(1))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Adds to {@code names} every vault name that the value refers to, directly or through
     * the given variables. Ordinary names are not looked up anywhere else.
     *
     * @param visited the variables already followed, so a variable is expanded once and loops end
     */
    public static void collectVaultNames(@Sensitive String value, @Sensitive Map<String, LibertyVariable> variables, Set<String> names, Set<String> visited) {
        if (value == null || value.indexOf("${") < 0) {
            return;
        }
        Matcher matcher = XMLConfigConstants.VAR_PATTERN.matcher(value);
        while (matcher.find()) {
            String name = matcher.group(1);
            if (name.startsWith("list(") && name.endsWith(")")) {
                name = name.substring(5, name.length() - 1);
            }
            if (isVaultName(name)) {
                names.add(name);
                continue;
            }
            LibertyVariable variable = variables.get(name);
            if (variable != null && visited.add(name)) {
                collectVaultNames(variable.getValue(), variables, names, visited);
                collectVaultNames(variable.getDefaultValue(), variables, names, visited);
            }
        }
    }

    /**
     * Elements that must never refer to a vault variable: the kernel and bootstrap elements
     * (which are evaluated before a provider can be running) and the elements that configure
     * the provider itself. Only {@code <variable>} may hold a vault reference.
     */
    private static final Set<String> RESTRICTED_ELEMENTS = Collections.unmodifiableSet(new HashSet<String>(java.util.Arrays.asList("featureManager", "executor",
                                                                                                                                  "config", "fileset", "include",
                                                                                                                                  "fileMonitor", "logging", "library",
                                                                                                                                  "bell", "vault")));

    /** True if the element, by alias or name, may not refer to a vault variable. */
    public static boolean isRestrictedElement(String elementName) {
        return elementName != null && RESTRICTED_ELEMENTS.contains(elementName);
    }

    /**
     * True if some provider can currently resolve the name. This is also what makes
     * providers record the name, so call it for every vault name that is encountered.
     */
    public boolean isAvailable(String variableName) {
        askedNames.add(variableName);
        for (VaultVariableProvider provider : providers) {
            if (provider.isAvailable(variableName)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Resolves the name using the first provider that reports it as available.
     *
     * @throws VaultVariableException if resolution fails or no provider has it available
     */
    @Sensitive
    public String resolve(String variableName) throws VaultVariableException {
        for (VaultVariableProvider provider : providers) {
            if (provider.isAvailable(variableName)) {
                return provider.resolve(variableName);
            }
        }
        throw new VaultVariableException("No provider is available for variable " + variableName);
    }

    /**
     * Builds the variable delta that causes configuration referencing the given vault
     * names to be re-evaluated. Includes every {@code <variable>} whose value refers,
     * directly or through other variables, to one of the names.
     */
    public static Map<String, DeltaType> buildDelta(Collection<String> names, @Sensitive Map<String, LibertyVariable> configVariables) {
        Map<String, DeltaType> delta = new HashMap<String, DeltaType>();
        Set<String> affected = new HashSet<String>(names);
        for (String name : names) {
            delta.put(name, DeltaType.MODIFIED);
        }

        boolean grew = true;
        while (grew) {
            grew = false;
            for (LibertyVariable variable : configVariables.values()) {
                String variableName = variable.getName();
                if (affected.contains(variableName)) {
                    continue;
                }
                if (refersToAny(variable.getValue(), affected) || refersToAny(variable.getDefaultValue(), affected)) {
                    affected.add(variableName);
                    delta.put(variableName, DeltaType.MODIFIED);
                    grew = true;
                }
            }
        }
        return delta;
    }

    private static boolean refersToAny(@Sensitive String value, Set<String> names) {
        if (value == null || value.indexOf("${") < 0) {
            return false;
        }
        Matcher matcher = XMLConfigConstants.VAR_PATTERN.matcher(value);
        while (matcher.find()) {
            if (names.contains(matcher.group(1))) {
                return true;
            }
        }
        return false;
    }
}
