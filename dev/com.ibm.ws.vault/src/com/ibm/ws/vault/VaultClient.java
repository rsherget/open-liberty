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
package com.ibm.ws.vault;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.ibm.ws.vault.auth.VaultAuthMethod;

/**
 * Client for communicating with HashiCorp Vault KV v2.
 * Plain Java — no OSGi or Liberty-specific dependencies.
 */
public class VaultClient {

    private static final Logger logger = Logger.getLogger(VaultClient.class.getName());

    private final String vaultUrl;
    private String token;
    private final String namespace;
    private final int connectTimeout;
    private final int readTimeout;

    /**
     * Create a VaultClient and immediately authenticate.
     */
    public VaultClient(String vaultUrl, VaultAuthMethod authMethod, String namespace,
                       int connectTimeout, int readTimeout) throws VaultException {
        this.vaultUrl = vaultUrl.endsWith("/") ? vaultUrl.substring(0, vaultUrl.length() - 1) : vaultUrl;
        this.namespace = namespace;
        this.connectTimeout = connectTimeout;
        this.readTimeout = readTimeout;
        this.token = authMethod.authenticate(this.vaultUrl, namespace);
        logger.fine("VaultClient authenticated using " + authMethod.getMethodName());
    }

    /**
     * Read a secret from Vault KV v2.
     *
     * @param path e.g. "secret/liberty/config"
     * @return map of key-value pairs from the secret
     */
    public Map<String, String> readSecret(String path) throws VaultException {
        String apiPath = buildApiPath(path);
        String url = vaultUrl + apiPath;
        logger.fine("readSecret: GET " + url);
        try {
            HttpURLConnection conn = openConnection(url);
            int code = conn.getResponseCode();
            if (code == 200) {
                return parseSecretResponse(readStream(conn.getInputStream()));
            } else if (code == 404) {
                logger.fine("readSecret: 404 - secret not found at path='" + path + "'");
                return new HashMap<>();
            }
            String err = readStream(conn.getErrorStream());
            throw new VaultException("Failed to read Vault secret (HTTP " + code + "): " + err);
        } catch (IOException e) {
            throw new VaultException("IO error communicating with Vault: " + e.getMessage(), e);
        }
    }

    private String buildApiPath(String path) {
        if (path.startsWith("/")) path = path.substring(1);
        String[] parts = path.split("/", 2);
        return parts.length == 2 ? "/v1/" + parts[0] + "/data/" + parts[1]
                                 : "/v1/" + path + "/data";
    }

    private HttpURLConnection openConnection(String urlString) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(connectTimeout);
        conn.setReadTimeout(readTimeout);
        conn.setRequestProperty("X-Vault-Token", token);
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("Connection", "keep-alive");
        if (namespace != null && !namespace.isEmpty()) {
            conn.setRequestProperty("X-Vault-Namespace", namespace);
        }
        return conn;
    }

    private String readStream(InputStream is) throws IOException {
        if (is == null) return "";
        StringBuilder sb = new StringBuilder(512);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    private Map<String, String> parseSecretResponse(String json) throws VaultException {
        try {
            String outer = extractJsonObject(json, "data");
            if (outer == null) return new HashMap<>();
            String inner = extractJsonObject(outer, "data");
            if (inner == null) return new HashMap<>();
            return parseJsonObject(inner);
        } catch (Exception e) {
            throw new VaultException("Failed to parse Vault response: " + e.getMessage(), e);
        }
    }

    private String extractJsonObject(String json, String key) {
        String search = "\"" + key + "\":";
        int i = json.indexOf(search);
        if (i == -1) return null;
        i += search.length();
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        if (i >= json.length() || json.charAt(i) != '{') return null;
        int depth = 1, end = i + 1;
        while (end < json.length() && depth > 0) {
            char c = json.charAt(end++);
            if (c == '{') depth++;
            else if (c == '}') depth--;
        }
        return json.substring(i, end);
    }

    private Map<String, String> parseJsonObject(String jsonObject) {
        Map<String, String> result = new HashMap<>();
        String content = jsonObject.trim();
        int len = content.length();
        if (len < 2) return result;
        int start = content.charAt(0) == '{' ? 1 : 0;
        int end = content.charAt(len - 1) == '}' ? len - 1 : len;
        content = content.substring(start, end);

        int i = 0;
        while (i < content.length()) {
            while (i < content.length() && Character.isWhitespace(content.charAt(i))) i++;
            if (i >= content.length() || content.charAt(i) != '"') break;
            int ks = i + 1, ke = content.indexOf('"', ks);
            if (ke == -1) break;
            String k = content.substring(ks, ke);
            i = ke + 1;
            while (i < content.length() && content.charAt(i) != ':') i++;
            if (i >= content.length()) break;
            i++;
            while (i < content.length() && Character.isWhitespace(content.charAt(i))) i++;
            if (i >= content.length()) break;
            String v;
            if (content.charAt(i) == '"') {
                int vs = i + 1, ve = vs;
                while (ve < content.length() && !(content.charAt(ve) == '"' && content.charAt(ve - 1) != '\\')) ve++;
                v = content.substring(vs, ve);
                i = ve + 1;
            } else {
                int vs = i;
                while (i < content.length() && content.charAt(i) != ',' && content.charAt(i) != '}') i++;
                v = content.substring(vs, i).trim();
            }
            result.put(k, v);
            while (i < content.length() && (content.charAt(i) == ',' || Character.isWhitespace(content.charAt(i)))) i++;
        }
        return result;
    }
}
