# Vault BELL Integration for Open Liberty

## Overview

This implementation integrates HashiCorp Vault with Open Liberty using the BELLS (Bundle Embedded Library Service) mechanism. Vault secrets are referenced in configuration using the `{vault}` password prefix and are automatically resolved when needed.

## Architecture

### Components

1. **BELL Library (com.ibm.ws.vault)**
   - Plain Java library loaded via META-INF/services
   - VaultPasswordEncryption - implements CustomPasswordEncryption
   - VaultClient - communicates with Vault server
   - Authentication methods: Token, JWT, AppRole
   - No OSGi dependencies

2. **Configuration Bundle (com.ibm.ws.config.vault)**
   - Handles `<vault>` elements from server.xml
   - Registers configured vault clients with the BELL
   - Supports multiple vaults with different IDs

3. **Wait Helper (com.ibm.ws.config)**
   - CustomEncryptionWaitHelper - waits for custom encryption availability
   - Placed in configuration layer to ensure passwords with custom encryption are only decrypted after the service registers

## Password Format

### Vault Reference Format
```
{vault}vaultId/secretPath.fieldName
```

### Examples
```xml
<keyStore id="myKeyStore"
          location="${server.config.dir}/myKeystore.jks"
          password="{vault}env/secret/liberty/config.keyPass"/>

<dataSource id="myDS"
            jndiName="jdbc/myDS">
    <jdbcDriver libraryRef="postgresLib"/>
    <properties.postgresql
        serverName="db.example.com"
        databaseName="mydb"
        user="postgres"
        password="{vault}env/secret/database/postgres.password"/>
</dataSource>
```

## Configuration

### Auto-Configuration via Environment Variables

The Vault integration automatically configures itself from environment variables when no `<vault>` element is present:

```bash
export VAULT_URL="http://vault.example.com:8200"
export VAULT_TOKEN="hvs.abcdefg..."
export VAULT_NAMESPACE="my-namespace"      # Optional
export VAULT_CONNECT_TIMEOUT="5000"        # Optional, milliseconds
export VAULT_READ_TIMEOUT="15000"          # Optional, milliseconds
```

This creates a vault with ID `env`.

### Explicit Configuration via server.xml

```xml
<vault id="myVault"
       url="http://vault.example.com:8200"
       authMethod="token"
       token="hvs.abcdefg..."/>

<!-- Or with JWT authentication -->
<vault id="jwtVault"
       url="http://vault.example.com:8200"
       authMethod="jwt"
       jwtToken="eyJhbGciOiJIUzI1NiIs..."
       jwtRole="my-role"/>

<!-- Or with AppRole authentication -->
<vault id="appRoleVault"
       url="http://vault.example.com:8200"
       authMethod="approle"
       roleId="my-role-id"
       secretId="my-secret-id"/>
```

## Integration with Config Elements

### How It Works

1. **Element Activation**: When a Liberty component (e.g., DataSource, KeyStore) activates:
   ```java
   @Activate
   protected void activate(Map<String, Object> properties) {
       // Element initialization
   }
   ```

2. **Password Detection**: If any property contains a `{vault}` password, the wait mechanism is triggered:
   ```java
   CustomEncryptionWaitHelper.waitForCustomEncryptionIfNeeded(passwordValue);
   ```

3. **Waiting**: If the custom encryption isn't yet available, the helper waits (up to 30 seconds) for it to register

4. **Decryption**: Once available, the password is decrypted:
   ```java
   String decrypted = PasswordUtil.decode(vaultPasswordString);
   ```

### Example Implementation

```java
package com.ibm.ws.example;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import com.ibm.ws.config.admin.internal.CustomEncryptionWaitHelper;
import com.ibm.websphere.crypto.PasswordUtil;

@Component(service = MyConfigService.class, immediate = true)
public class MyConfigService {
    
    private String resolvedPassword;
    
    @Activate
    protected void activate(Map<String, Object> properties) throws Exception {
        String password = (String) properties.get("password");
        
        // Wait for vault if needed
        CustomEncryptionWaitHelper.waitForCustomEncryptionIfNeeded(password);
        
        // Now safe to decode
        if (password != null && password.startsWith("{")) {
            resolvedPassword = PasswordUtil.decode(password);
        } else {
            resolvedPassword = password;
        }
        
        // Continue with initialization...
    }
}
```

## Vault Secret Structure

### KV v2 Engine Layout

```
vault/
├── secret/              # KV v2 mount
│   └── data/
│       └── env/
│           └── secret/
│               └── liberty/
│                   └── config
```

### Creating Secrets

```bash
# Create a secret for the "env" vault
vault kv put secret/env/secret/liberty/config \
    keyPass="MyKeyStorePassword" \
    dbPassword="MyDatabasePassword" \
    apiKey="MyAPIKey"

# Retrieve it
vault kv get secret/env/secret/liberty/config

# Output:
# ===== Data =====
# Key           Value
# ---           -----
# apiKey        MyAPIKey
# dbPassword    MyDatabasePassword
# keyPass       MyKeyStorePassword
```

## Troubleshooting

### Timeout Waiting for CustomPasswordEncryption

**Symptom**: Error message indicating timeout waiting for custom encryption

**Causes**:
- Vault BELL not loaded or failed to load
- BELL load path blocked
- System performance issues

**Solutions**:
- Check Liberty logs for BELL loading messages
- Increase timeout if needed (modify WAIT_TIMEOUT_MS in CustomEncryptionWaitHelper)
- Verify no runtime errors in vault integration

### Secret Not Found

**Symptom**: "Key not found at Vault path" error

**Causes**:
- Wrong secret path in `{vault}` reference
- Secret not created in Vault
- Wrong field name

**Solutions**:
- Verify path format: `{vault}vaultId/secretPath.fieldName`
- Verify secret exists: `vault kv get secret/secretPath`
- Check field name matches

### Connection Refused

**Symptom**: "Failed to communicate with Vault" error

**Causes**:
- Vault server not running
- Wrong URL or port
- Network connectivity issue
- Authentication token invalid

**Solutions**:
- Verify Vault is running: `vault status`
- Verify VAULT_URL environment variable
- Check network connectivity: `curl http://vault:8200/v1/sys/health`
- Verify token is valid

## Startup Sequence

1. **Framework Initialization** (0ms)
   - OSGi framework starts
   - BundleActivators run

2. **BELL Discovery** (10-50ms)
   - META-INF/services processed
   - VaultPasswordEncryption class loaded
   - Registered as CustomPasswordEncryption service
   - Auto-configuration from environment variables

3. **Configuration Processing** (100-500ms)
   - server.xml parsed
   - Elements with `{vault}` passwords detected

4. **Element Activation** (500-2000ms)
   - When element activates
   - CustomEncryptionWaitHelper waits (if needed) for custom encryption
   - Vault password decrypted
   - Element continues initialization

## Monitoring

### Trace Logging

Enable trace logging for Vault integration:

```properties
# server.env
com.ibm.ws.vault=all
com.ibm.ws.config.vault=all
```

### Expected Log Messages

```
[VaultPasswordEncryption] Constructor called - classloader: ... thread: ...
[VaultPasswordEncryption] configureFromEnvironment: VAULT_URL=... (token present)
[VaultPasswordEncryption] registerVault: id=env
CustomEncryptionWaitHelper: Found password with custom encryption algorithm: custom
CustomEncryptionWaitHelper: CustomPasswordEncryption service is now available after 150ms
[VaultClient] Authenticating using method=token
[VaultClient] readSecret: GET http://...
```

## Performance Considerations

- **Polling Interval**: 100ms balances responsiveness with CPU usage
- **Timeout**: 30 seconds allows for slow startup scenarios without hanging indefinitely
- **Caching**: Secrets are cached after first read to reduce Vault calls
- **Connection Reuse**: HTTP keep-alive used for efficiency

## Security Considerations

- **Token Management**: Use short-lived tokens when possible
- **Secret Rotation**: Implement monitoring and rotation policies in Vault
- **Network**: Use TLS for all Vault communication (`https://` URLs)
- **Audit**: Enable Vault audit logging for compliance
- **Cleanup**: Remove debug output in production (remove System.out.println calls)

## Future Enhancements

- [ ] WebSocket support for secret rotation notifications
- [ ] Polling-based secret refresh with optional reload
- [ ] Support for additional auth methods (Kubernetes, Cloud IAM)
- [ ] Metrics for Vault operations
- [ ] Secret versioning support
