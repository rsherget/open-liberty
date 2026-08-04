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
package com.ibm.ws.vault.auth;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import com.ibm.ws.vault.VaultException;

/**
 * AppRole authentication for Vault.
 * Uses a role ID and secret ID to obtain a client token.
 */
public class AppRoleAuthMethod implements VaultAuthMethod {

    private final String roleId;
    private final String secretId;
    private final String mountPath;
    private final int connectTimeout;
    private final int readTimeout;

    public AppRoleAuthMethod(String roleId, String secretId,
                             String mountPath, int connectTimeout, int readTimeout) {
        if (roleId == null || roleId.trim().isEmpty()) {
            throw new IllegalArgumentException("Role ID cannot be null or empty");
        }
        if (secretId == null || secretId.trim().isEmpty()) {
            throw new IllegalArgumentException("Secret ID cannot be null or empty");
        }
        this.roleId = roleId;
        this.secretId = secretId;
        this.mountPath = (mountPath != null && !mountPath.trim().isEmpty()) ? mountPath : "approle";
        this.connectTimeout = connectTimeout;
        this.readTimeout = readTimeout;
    }

    @Override
    public String authenticate(String vaultUrl, String namespace) throws VaultException {
        String url = vaultUrl + "/v1/auth/" + mountPath + "/login";
        try {
            HttpURLConnection conn = createConnection(url, namespace);
            String body = "{\"role_id\":\"" + escapeJson(roleId) + "\",\"secret_id\":\"" + escapeJson(secretId) + "\"}";
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            if (code == 200) {
                return extractToken(readStream(conn.getInputStream()));
            }
            String err = readErrorStream(conn);
            throw new VaultException("AppRole auth failed (HTTP " + code + "): " + err);
        } catch (IOException e) {
            throw new VaultException("AppRole auth IO error: " + e.getMessage(), e);
        }
    }

    @Override
    public String getMethodName() { return "approle"; }

    @Override
    public boolean requiresRenewal() { return true; }

    @Override
    public int getTokenTTL() { return 3600; }

    private HttpURLConnection createConnection(String urlString, String namespace) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(connectTimeout);
        conn.setReadTimeout(readTimeout);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Accept", "application/json");
        if (namespace != null && !namespace.isEmpty()) {
            conn.setRequestProperty("X-Vault-Namespace", namespace);
        }
        return conn;
    }

    private String readStream(java.io.InputStream is) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    private String readErrorStream(HttpURLConnection conn) {
        try {
            if (conn.getErrorStream() != null) return readStream(conn.getErrorStream());
        } catch (IOException ignored) {}
        return "unknown error";
    }

    private String extractToken(String json) throws VaultException {
        String auth = extractJsonObject(json, "auth");
        if (auth == null) throw new VaultException("No 'auth' in AppRole response");
        String token = extractJsonString(auth, "client_token");
        if (token == null || token.isEmpty()) throw new VaultException("No 'client_token' in AppRole response");
        return token;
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

    private String extractJsonString(String json, String key) {
        String search = "\"" + key + "\":\"";
        int i = json.indexOf(search);
        if (i == -1) return null;
        i += search.length();
        int end = i;
        while (end < json.length() && !(json.charAt(end) == '"' && json.charAt(end - 1) != '\\')) end++;
        return json.substring(i, end);
    }

    private String escapeJson(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                    .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }
}
