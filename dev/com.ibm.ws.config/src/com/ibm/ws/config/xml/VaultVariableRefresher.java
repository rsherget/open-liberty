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

import java.util.Collection;

/**
 * Service published by the configuration service so that a {@link VaultVariableProvider}
 * can ask for configuration to be re-evaluated.
 *
 * <p>Call {@link #refresh} when a vault variable becomes available for the first time
 * (releasing held-back configuration) and whenever its value changes (for example, secret
 * rotation). Every configuration element that references one of the names, directly or
 * through a {@code <variable>} element, is re-evaluated and re-delivered.
 *
 * <p>This service is registered only after the configuration service has finished starting.
 * A provider should therefore track it dynamically and, when it is bound, refresh every name
 * that is already available.
 *
 * @ibm-spi
 */
public interface VaultVariableRefresher {

    /**
     * Re-evaluates configuration that references any of the given variables. Returns after
     * the new configuration has been delivered, so do not call it from a thread that
     * configuration delivery may wait on.
     *
     * @param variableNames full variable names, including prefix
     */
    void refresh(Collection<String> variableNames);
}
