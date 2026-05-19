/*******************************************************************************
 * Copyright (c) 2026, 2026 IBM Corporation and others.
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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyManagementException;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.HashMap;
import java.util.Map;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

import com.ibm.websphere.ras.Tr;
import com.ibm.websphere.ras.TraceComponent;
import com.ibm.websphere.ras.annotation.Trivial;

/**
 * Client for communicating with HashiCorp Vault server.
 */
public class VaultClient {
    private static final TraceComponent tc = Tr.register(VaultClient.class);

    private final String vaultUrl;
    private final String token;
    private final String namespace;
    private final int connectTimeout;
    private final int readTimeout;

    /**
     * Creates a new VaultClient instance.
     *
     * @param vaultUrl       The Vault server URL
     * @param token          The authentication token
     * @param namespace      The Vault namespace (optional)
     * @param connectTimeout Connection timeout in milliseconds
     * @param readTimeout    Read timeout in milliseconds
     */
    public VaultClient(String vaultUrl, String token, String namespace,
                       int connectTimeout, int readTimeout) {
        this.vaultUrl = vaultUrl.endsWith("/") ? vaultUrl.substring(0, vaultUrl.length() - 1) : vaultUrl;
        this.token = token;
        this.namespace = namespace;
        this.connectTimeout = connectTimeout;
        this.readTimeout = readTimeout;
    }

    /**
     * Reads a secret from Vault using KV v2 API.
     *
     * @param path The path to the secret (e.g., "secret/liberty/config")
     * @return Map of secret key-value pairs
     * @throws VaultException if the secret cannot be read
     */
    public Map<String, String> readSecret(String path) throws VaultException {
        String apiPath = buildApiPath(path);
        String url = vaultUrl + apiPath;

        if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
            Tr.debug(tc, "Reading secret from Vault: " + url);
        }

        try {
            HttpURLConnection conn = createConnection(url, "GET");
            int responseCode = conn.getResponseCode();

            if (responseCode == 200) {
                String response = readResponse(conn.getInputStream());
                return parseSecretResponse(response);
            } else if (responseCode == 404) {
                if (TraceComponent.isAnyTracingEnabled() && tc.isDebugEnabled()) {
                    Tr.debug(tc, "Secret not found at path: " + path);
                }
                return new HashMap<>();
            } else {
                String errorResponse = readResponse(conn.getErrorStream());
                throw new VaultException("Failed to read secret from Vault. Response code: " + responseCode + ", Error: " + errorResponse);
            }
        } catch (IOException e) {
            throw new VaultException("Failed to communicate with Vault: " + e.getMessage(), e);
        }
    }

    /**
     * Builds the API path for KV v2.
     */
    @Trivial
    private String buildApiPath(String path) {
        // Remove leading slash if present
        if (path.startsWith("/")) {
            path = path.substring(1);
        }

        // For KV v2, insert "/data/" after the mount point
        // Example: "secret/myapp/config" becomes "/v1/secret/data/myapp/config"
        String[] parts = path.split("/", 2);
        if (parts.length == 2) {
            return "/v1/" + parts[0] + "/data/" + parts[1];
        } else {
            return "/v1/" + path + "/data";
        }
    }

    /**
     * Creates an HTTP connection with appropriate headers.
     * Enables HTTP keep-alive for connection reuse.
     */
    private HttpURLConnection createConnection(String urlString, String method) throws IOException {
        URL url = new URL(urlString);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();

        conn.setRequestMethod(method);
        conn.setConnectTimeout(connectTimeout);
        conn.setReadTimeout(readTimeout);
        conn.setRequestProperty("X-Vault-Token", token);
        if (namespace != null && !namespace.isEmpty()) {
            conn.setRequestProperty("X-Vault-Namespace", namespace);
        }
        conn.setRequestProperty("Accept", "application/json");
        // Enable HTTP keep-alive for connection reuse (reduces TCP handshake overhead)
        conn.setRequestProperty("Connection", "keep-alive");

        return conn;
    }

    /**
     * Reads the response from an input stream.
     */
    @Trivial
    private String readResponse(InputStream is) throws IOException {
        if (is == null) {
            return "";
        }
        // Pre-allocate capacity for typical Vault responses (reduces array reallocations)
        StringBuilder response = new StringBuilder(512);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                response.append(line);
            }
        }
        return response.toString();
    }

    /**
     * Parses the JSON response from Vault and extracts secret data.
     * For KV v2, the data is nested: {"data": {"data": {"key": "value"}}}
     */
    private Map<String, String> parseSecretResponse(String jsonResponse) throws VaultException {
        Map<String, String> secrets = new HashMap<>();

        try {
            // Extract outer data section
            String dataSection = extractJsonValue(jsonResponse, "data");
            if (dataSection == null) {
                return secrets;
            }

            // Extract nested data section for KV v2
            dataSection = extractJsonValue(dataSection, "data");
            if (dataSection == null) {
                return secrets;
            }

            // Parse key-value pairs from the data section
            secrets = parseJsonObject(dataSection);

        } catch (Exception e) {
            throw new VaultException("Failed to parse Vault response: " + e.getMessage(), e);
        }

        return secrets;
    }

    /**
     * Extracts a JSON value for a given key from a JSON string.
     */
    @Trivial
    private String extractJsonValue(String json, String key) {
        String searchKey = "\"" + key + "\":";
        int startIndex = json.indexOf(searchKey);
        if (startIndex == -1) {
            return null;
        }

        startIndex += searchKey.length();
        // Skip whitespace
        while (startIndex < json.length() && Character.isWhitespace(json.charAt(startIndex))) {
            startIndex++;
        }

        if (startIndex >= json.length()) {
            return null;
        }

        char firstChar = json.charAt(startIndex);
        if (firstChar == '{') {
            // Object value
            int braceCount = 1;
            int endIndex = startIndex + 1;
            while (endIndex < json.length() && braceCount > 0) {
                char c = json.charAt(endIndex);
                if (c == '{') braceCount++;
                else if (c == '}') braceCount--;
                endIndex++;
            }
            return json.substring(startIndex, endIndex);
        } else if (firstChar == '"') {
            // String value
            int endIndex = startIndex + 1;
            while (endIndex < json.length()) {
                char c = json.charAt(endIndex);
                if (c == '"' && json.charAt(endIndex - 1) != '\\') {
                    break;
                }
                endIndex++;
            }
            return json.substring(startIndex + 1, endIndex);
        } else {
            // Number, boolean, or null
            int endIndex = startIndex;
            while (endIndex < json.length()) {
                char c = json.charAt(endIndex);
                if (c == ',' || c == '}' || c == ']' || Character.isWhitespace(c)) {
                    break;
                }
                endIndex++;
            }
            return json.substring(startIndex, endIndex);
        }
    }

    /**
     * Parses a JSON object into a map of key-value pairs.
     */
    @Trivial
    private Map<String, String> parseJsonObject(String jsonObject) {
        Map<String, String> result = new HashMap<>();

        // Remove outer braces - optimize by checking length first
        String content = jsonObject.trim();
        int contentLength = content.length();
        if (contentLength < 2) {
            return result;
        }
        
        int startIdx = content.charAt(0) == '{' ? 1 : 0;
        int endIdx = content.charAt(contentLength - 1) == '}' ? contentLength - 1 : contentLength;
        
        if (startIdx > 0 || endIdx < contentLength) {
            content = content.substring(startIdx, endIdx);
        }

        // Parse key-value pairs
        int index = 0;
        while (index < content.length()) {
            // Skip whitespace
            while (index < content.length() && Character.isWhitespace(content.charAt(index))) {
                index++;
            }
            if (index >= content.length()) break;

            // Find key
            if (content.charAt(index) != '"') break;
            int keyStart = index + 1;
            int keyEnd = content.indexOf('"', keyStart);
            if (keyEnd == -1) break;
            String key = content.substring(keyStart, keyEnd);

            // Find colon
            index = keyEnd + 1;
            while (index < content.length() && content.charAt(index) != ':') {
                index++;
            }
            if (index >= content.length()) break;
            index++; // Skip colon

            // Skip whitespace
            while (index < content.length() && Character.isWhitespace(content.charAt(index))) {
                index++;
            }
            if (index >= content.length()) break;

            // Find value - optimize by caching length and reducing charAt calls
            String value;
            char currentChar = content.charAt(index);
            if (currentChar == '"') {
                int valueStart = index + 1;
                int valueEnd = valueStart;
                int contentLen = content.length();
                while (valueEnd < contentLen) {
                    char c = content.charAt(valueEnd);
                    if (c == '"' && content.charAt(valueEnd - 1) != '\\') {
                        break;
                    }
                    valueEnd++;
                }
                value = content.substring(valueStart, valueEnd);
                index = valueEnd + 1;
            } else {
                int valueStart = index;
                int contentLen = content.length();
                while (index < contentLen) {
                    char c = content.charAt(index);
                    if (c == ',' || c == '}') {
                        break;
                    }
                    index++;
                }
                value = content.substring(valueStart, index).trim();
            }

            result.put(key, value);

            // Skip comma
            while (index < content.length() && (content.charAt(index) == ',' || Character.isWhitespace(content.charAt(index)))) {
                index++;
            }
        }

        return result;
    }
}

// Made with Bob
