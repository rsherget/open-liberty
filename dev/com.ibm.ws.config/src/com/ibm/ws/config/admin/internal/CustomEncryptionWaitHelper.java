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
package com.ibm.ws.config.admin.internal;

import java.util.logging.Level;
import java.util.logging.Logger;

import com.ibm.websphere.crypto.PasswordUtil;

/**
 * Helper utility to wait for custom password encryption (e.g., Vault) to be available
 * before attempting to decrypt passwords during configuration element activation.
 *
 * <p>This solves the timing issue where elements reference {custom} passwords but
 * the custom encryption handler (e.g., Vault BELL) loads after password decryption
 * would normally occur.
 */
public class CustomEncryptionWaitHelper {

    private static final Logger logger = Logger.getLogger(CustomEncryptionWaitHelper.class.getName());

    // Configuration for waiting
    private static final long WAIT_TIMEOUT_MS = 30_000L;  // 30 seconds
    private static final long WAIT_POLL_MS = 100L;         // Poll every 100ms

    private CustomEncryptionWaitHelper() {
    }

    /**
     * Wait for custom encryption to become available if the given password uses it.
     *
     * <p>If the password uses a custom encryption format (e.g., {custom}...), this method will
     * wait for the CustomPasswordEncryption service to be registered before returning.
     *
     * @param passwordString the password string to check (e.g., {custom}vault-id/path.key or {xor}...)
     * @throws Exception if timeout occurs waiting for custom encryption
     */
    public static void waitForCustomEncryptionIfNeeded(String passwordString) throws Exception {
        if (passwordString == null) {
            return;
        }

        // Check if this uses a custom encryption password
        String algorithm = PasswordUtil.getCryptoAlgorithm(passwordString);
        if (algorithm == null) {
            // Not encrypted
            return;
        }

        // Check if it's a custom encryption that requires waiting
        if (isCustomEncryption(algorithm)) {
            logger.info("Found password with custom encryption algorithm: " + algorithm +
                    ". Waiting for CustomPasswordEncryption service...");
            waitForCustomEncryption(algorithm);
        }
    }

    /**
     * Check if an algorithm string represents a custom encryption.
     * Custom algorithms start with "custom" (e.g., "custom" or "custom:vault").
     */
    private static boolean isCustomEncryption(String algorithm) {
        return algorithm != null && (algorithm.equalsIgnoreCase("custom") || algorithm.toLowerCase().startsWith("custom:"));
    }

    /**
     * Wait for CustomPasswordEncryption service to be available.
     * This method polls the PasswordCipherUtil's custom encryption support until available or timeout.
     *
     * @param algorithm the algorithm name for logging purposes
     * @throws Exception if timeout occurs waiting for the service
     */
    private static void waitForCustomEncryption(String algorithm) throws Exception {
        long startTime = System.currentTimeMillis();
        long timeoutTime = startTime + WAIT_TIMEOUT_MS;

        while (System.currentTimeMillis() < timeoutTime) {
            // Check if custom encryption is now available
            if (isCustomEncryptionAvailable()) {
                long elapsedMs = System.currentTimeMillis() - startTime;
                logger.info("CustomPasswordEncryption service is now available after " + elapsedMs + "ms");
                return;
            }

            // Wait a bit before polling again
            try {
                Thread.sleep(WAIT_POLL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new Exception("Interrupted while waiting for CustomPasswordEncryption", e);
            }
        }

        // Timeout occurred
        long elapsedMs = System.currentTimeMillis() - startTime;
        String msg = "Timeout waiting for CustomPasswordEncryption service for algorithm '" + algorithm
                + "' after " + elapsedMs + "ms";
        logger.log(Level.SEVERE, msg);
        throw new Exception(msg);
    }

    /**
     * Check if custom encryption is currently available.
     * We detect this by checking if "custom" is in the list of supported algorithms.
     */
    private static boolean isCustomEncryptionAvailable() {
        try {
            String[] supportedAlgorithms = com.ibm.ws.crypto.util.PasswordCipherUtil.getSupportedCryptoAlgorithms();
            if (supportedAlgorithms != null) {
                for (String algo : supportedAlgorithms) {
                    if ("custom".equalsIgnoreCase(algo)) {
                        return true;
                    }
                }
            }
        } catch (Exception e) {
            logger.log(Level.FINE, "Error checking for custom encryption availability", e);
        }
        return false;
    }
}
