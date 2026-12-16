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
 * Supplies the values of <i>vault</i> configuration variables.
 *
 * <p>A vault variable is a server configuration variable whose name starts with a
 * namespace prefix reserved by the configuration service (currently {@code vault::}, as in
 * {@code ${vault::myVault/secret/app.password}}). Such a variable is never looked up in the
 * normal variable registry and its value is never cached or written to disk by the
 * configuration service.
 *
 * <p>The provider is usually supplied by an optional feature, so it may not exist yet when
 * {@code server.xml} is first processed. While no registered provider reports a name as
 * available, the configuration service holds back every configuration element that
 * references it. The provider then calls {@link VaultVariableRefresher#refresh} once the
 * name becomes available, or whenever its value changes.
 *
 * <p>Neither method may block.
 *
 * @ibm-spi
 */
public interface VaultVariableProvider {

    /**
     * Returns {@code true} if this provider can currently resolve the given variable.
     *
     * <p>This must be cheap and must not perform I/O. The provider should answer
     * {@code false} only while it is not yet ready (for example, not yet authenticated), and
     * should keep answering {@code true} afterwards. A transient failure after the provider
     * has been ready should be reported by {@link #resolve} throwing, not by this method
     * switching back to {@code false}, which would cause running configuration to be
     * withdrawn.
     *
     * <p>Implementations should also remember every name they are asked about, including
     * names answered with {@code false}. That is the set of names to pass to
     * {@link VaultVariableRefresher#refresh} later. A provider that registers after the
     * first evaluation of {@code server.xml} is asked about every name that was asked before
     * it registered, so it does not miss any.
     *
     * @param variableName the full variable name, including prefix
     */
    boolean isAvailable(String variableName);

    /**
     * Resolves the variable. Only called after {@link #isAvailable} returned {@code true}.
     * The value is never cached by the caller.
     *
     * @param variableName the full variable name, including prefix
     * @return the value, never {@code null}
     * @throws VaultVariableException if the value cannot be resolved (for example, the
     *                                       secret does not exist). The configuration element
     *                                       that references the variable is then rejected with
     *                                       an error.
     */
    @Sensitive
    String resolve(String variableName) throws VaultVariableException;
}
