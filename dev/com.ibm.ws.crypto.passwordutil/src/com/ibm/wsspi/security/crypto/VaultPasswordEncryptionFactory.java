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

package com.ibm.wsspi.security.crypto;

/**
 * Bridge SPI between Liberty's password-decryption infrastructure and the
 * WS-CD-Open vault implementation.
 *
 * <p>Liberty's {@code PasswordCipherUtil} tracks exactly one implementation of
 * this interface via an optional dynamic OSGi {@code @Reference}. When a service
 * is present, the {@code {vault}} algorithm is added to the list of supported
 * crypto algorithms. When none is present the algorithm is unavailable.
 *
 * <p>The canonical implementation ({@code VaultPasswordEncryptionFactoryImpl})
 * lives in WS-CD-Open and is responsible for all vault-specific logic. It in
 * turn delegates to a {@code VaultProvider} OSGi service, which may be IBM's
 * built-in implementation or a user-supplied replacement.
 *
 * @ibm-spi
 */
public interface VaultPasswordEncryptionFactory {

    /**
     * Resolve a {@code {vault}} reference to the plaintext secret bytes.
     *
     * <p>Called by {@code PasswordCipherUtil.decipher()} whenever a password of
     * the form {@code {vault}someReference} is encountered in server configuration.
     * The {@code EncryptedInfo} argument carries the UTF-8 encoding of
     * {@code someReference} — everything after the {@code {vault}} tag — as a raw
     * byte array (not base64-encoded).
     *
     * @param info carries the vault reference as raw UTF-8 bytes via
     *             {@link EncryptedInfo#getEncryptedBytes()}
     * @return the resolved plaintext secret as UTF-8 bytes; must not be {@code null}
     * @throws PasswordDecryptException if the reference cannot be resolved
     */
    byte[] decrypt(EncryptedInfo info) throws PasswordDecryptException;

    /**
     * Returns {@code true} if a vault provider is currently available and able to
     * serve requests.
     *
     * <p>Called by {@code PasswordCipherUtil.initializeCustomEncryption()} to decide
     * whether to include {@code vault} in the supported-algorithm list. The factory
     * implementation checks whether its inner {@code VaultProvider} OSGi service
     * reference is satisfied; if the provider is absent or not yet ready this method
     * must return {@code false}.
     *
     * @return {@code true} if a {@code VaultProvider} is wired and ready
     */
    boolean isVaultProviderAvailable();
}
