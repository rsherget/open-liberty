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
package com.ibm.ws.config.xml.internal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.StringReader;
import java.util.Dictionary;
import java.util.HashMap;
import java.util.Map;

import org.jmock.Expectations;
import org.jmock.Mockery;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.service.metatype.AttributeDefinition;

import com.ibm.ws.config.xml.VaultVariableException;
import com.ibm.ws.config.xml.VaultVariableProvider;
import com.ibm.ws.config.xml.internal.ConfigEvaluator.EvaluationResult;
import com.ibm.ws.config.xml.internal.MetaTypeRegistry.RegistryEntry;
import com.ibm.ws.config.xml.internal.variables.ConfigVariableRegistry;
import com.ibm.ws.kernel.service.location.internal.SymbolRegistry;
import com.ibm.ws.kernel.service.location.internal.VariableRegistryHelper;
import com.ibm.wsspi.kernel.service.location.WsLocationAdmin;

import test.common.SharedLocationManager;
import test.common.SharedOutputManager;
import test.utils.SharedConstants;

/**
 * Tests that {@code ${vault::...}} variables are resolved through a
 * {@link VaultVariableProvider}, that elements are held back while the variable is not
 * available, and that a resolved value is never recorded for persistence.
 */
public class VaultVariableEvaluationTest {

    private static final String PID = "com.ibm.ws.test.db";
    private static final String NAME = "vault::myVault/secret/db.password";
    private static final String SECRET = "s3cr3t-value";

    private static SharedOutputManager outputMgr;

    private WsLocationAdmin wsLocation;
    private XMLConfigParser configParser;
    private ConfigVariableRegistry variableRegistry;
    private TestProvider provider;

    @BeforeClass
    public static void setUpBeforeClass() throws Exception {
        outputMgr = SharedOutputManager.getInstance();
        outputMgr.captureStreams();
    }

    @AfterClass
    public static void tearDownAfterClass() throws Exception {
        outputMgr.restoreStreams();
        SharedLocationManager.resetWsLocationAdmin();
    }

    private static class TestProvider implements VaultVariableProvider {
        final Map<String, String> values = new HashMap<String, String>();
        final Map<String, String> failures = new HashMap<String, String>();
        boolean ready;

        @Override
        public boolean isAvailable(String variableName) {
            return ready;
        }

        @Override
        public String resolve(String variableName) throws VaultVariableException {
            String failure = failures.get(variableName);
            if (failure != null) {
                throw new VaultVariableException(failure);
            }
            return values.get(variableName);
        }
    }

    @Before
    public void setUp() throws Exception {
        SharedLocationManager.createDefaultLocations(SharedConstants.SERVER_XML_INSTALL_ROOT, "default");
        wsLocation = (WsLocationAdmin) SharedLocationManager.getLocationInstance();
        variableRegistry = new ConfigVariableRegistry(new VariableRegistryHelper(new SymbolRegistry()), new String[0], null, wsLocation);
        configParser = new XMLConfigParser(wsLocation, variableRegistry);

        provider = new TestProvider();
        provider.values.put(NAME, SECRET);
        variableRegistry.getVaultVariableSupport().addProvider(provider);
    }

    private MetaTypeRegistry createRegistry() {
        MockObjectClassDefinition ocd = new MockObjectClassDefinition("db");
        ocd.addAttributeDefinition(new MockAttributeDefinition("url", AttributeDefinition.STRING, 0, null));
        ocd.addAttributeDefinition(new MockAttributeDefinition("user", AttributeDefinition.STRING, 0, null));
        ocd.addAttributeDefinition(new MockAttributeDefinition("password", AttributeDefinition.STRING, 0, new String[] { "default" }));
        ocd.setAlias("db");

        MockBundle bundle = new MockBundle();
        MockMetaTypeInformation metatype = new MockMetaTypeInformation(bundle);
        metatype.add(PID, true, ocd);

        MetaTypeRegistry registry = new MetaTypeRegistry();
        assertFalse("The registry should be updated", registry.addMetaType(metatype).isEmpty());
        return registry;
    }

    private ConfigEvaluator createEvaluator(MetaTypeRegistry registry) {
        Mockery mock = new Mockery();
        final BundleContext ctx = mock.mock(BundleContext.class);
        mock.checking(new Expectations() {
            {
                allowing(ctx).getDataFile("configStamp");
                will(returnValue(null));
            }
        });
        ServerXMLConfiguration serverXMLConfiguration = new ServerXMLConfiguration(ctx, wsLocation, null);
        serverXMLConfiguration.setNewConfiguration(null);
        return new ConfigEvaluator(null, registry, variableRegistry, serverXMLConfiguration);
    }

    private EvaluationResult evaluate(String xml) throws Exception {
        MetaTypeRegistry registry = createRegistry();
        ServerConfiguration serverConfig = configParser.parseServerConfiguration(new StringReader(xml));
        variableRegistry.updateSystemVariables(serverConfig.getVariables());
        ConfigEvaluator evaluator = createEvaluator(registry);
        RegistryEntry entry = registry.getRegistryEntry(PID);
        return evaluator.evaluate(serverConfig.getFactoryInstance(PID, "db", "db1"), entry);
    }

    @Test
    public void testResolvesInNonPasswordAttribute() throws Exception {
        provider.ready = true;

        EvaluationResult result = evaluate("<server><db id=\"db1\" user=\"admin\" password=\"${" + NAME + "}\"/></server>");

        assertEquals(SECRET, result.getProperties().get("password"));
        assertTrue("A config with a resolved secret must be flagged so it is never persisted", result.usesVaultVariable());
        assertFalse("The secret must not be recorded as a defined variable", result.getVariables().containsKey(NAME));
    }

    @Test
    public void testResolvesInsideLargerString() throws Exception {
        provider.ready = true;

        EvaluationResult result = evaluate("<server><db id=\"db1\" url=\"jdbc:db://host/x?pw=${" + NAME + "}&amp;a=b\"/></server>");

        assertEquals("jdbc:db://host/x?pw=" + SECRET + "&a=b", result.getProperties().get("url"));
        assertTrue(result.usesVaultVariable());
    }

    @Test
    public void testSecretContainingVariableSyntaxIsNotResolvedAgain() throws Exception {
        provider.ready = true;
        provider.values.put(NAME, "p${user}w");

        EvaluationResult result = evaluate("<server><db id=\"db1\" user=\"admin\" password=\"${" + NAME + "}\"/></server>");

        assertEquals("p${user}w", result.getProperties().get("password"));
    }

    @Test
    public void testResolvesThroughVariableElement() throws Exception {
        provider.ready = true;

        EvaluationResult result = evaluate("<server><variable name=\"dbPassword\" value=\"${" + NAME + "}\"/>"
                                           + "<db id=\"db1\" password=\"${dbPassword}\"/></server>");

        assertEquals(SECRET, result.getProperties().get("password"));
        assertTrue("A secret that arrives through a <variable> must also prevent persistence", result.usesVaultVariable());
    }

    @Test
    public void testElementWithoutVaultVariableIsNotFlagged() throws Exception {
        provider.ready = true;

        EvaluationResult result = evaluate("<server><db id=\"db1\" user=\"admin\" password=\"plain\"/></server>");

        assertEquals("plain", result.getProperties().get("password"));
        assertFalse(result.usesVaultVariable());
    }

    @Test
    public void testHeldBackWhileUnavailable() throws Exception {
        provider.ready = false;

        try {
            evaluate("<server><db id=\"db1\" user=\"admin\" password=\"${" + NAME + "}\"/></server>");
            fail("The element must be held back while the variable is not available");
        } catch (VaultVariableEvaluationException e) {
            assertTrue(e.isUnavailable());
            assertEquals(NAME, e.getVariableName());
        }
    }

    @Test
    public void testHeldBackWhenNoProviderExists() throws Exception {
        variableRegistry.getVaultVariableSupport().removeProvider(provider);

        try {
            evaluate("<server><db id=\"db1\" password=\"${" + NAME + "}\"/></server>");
            fail("The element must be held back when no provider exists");
        } catch (VaultVariableEvaluationException e) {
            assertTrue(e.isUnavailable());
        }
    }

    @Test
    public void testUnavailableIsNotReplacedByTheDefaultValue() throws Exception {
        // The metatype default for 'password' must never be used in place of a missing secret
        provider.ready = false;

        try {
            evaluate("<server><db id=\"db1\" password=\"${" + NAME + "}\"/></server>");
            fail("Expected the element to be held back, not to fall back to a default");
        } catch (VaultVariableEvaluationException e) {
            assertTrue(e.isUnavailable());
        }
    }

    @Test
    public void testHeldBackThroughVariableElement() throws Exception {
        provider.ready = false;

        try {
            evaluate("<server><variable name=\"dbPassword\" value=\"${" + NAME + "}\"/>"
                     + "<db id=\"db1\" password=\"${dbPassword}\"/></server>");
            fail("The element must be held back when the variable it depends on is not available");
        } catch (VaultVariableEvaluationException e) {
            assertTrue(e.isUnavailable());
        }
    }

    @Test
    public void testResolveFailureIsAnErrorAndNeverLeaksTheValue() throws Exception {
        provider.ready = true;
        provider.failures.put(NAME, "secret not found");

        try {
            evaluate("<server><db id=\"db1\" password=\"${" + NAME + "}\"/></server>");
            fail("A resolve failure must reject the element");
        } catch (VaultVariableEvaluationException e) {
            assertFalse("A resolve failure is not the same as the variable being unavailable", e.isUnavailable());
            assertNotNull(e.getMessage());
            assertFalse(e.getMessage().contains(SECRET));
        }
    }

    @Test
    public void testVaultNameIsNotTreatedAsArithmetic() throws Exception {
        // The '/' in the secret path must not be taken as a division when the name is not available
        provider.ready = false;

        try {
            evaluate("<server><db id=\"db1\" password=\"${vault::myVault/secret/db.password}\"/></server>");
            fail("Expected the element to be held back");
        } catch (VaultVariableEvaluationException e) {
            assertEquals("vault::myVault/secret/db.password", e.getVariableName());
        }
    }

    @Test
    public void testNoDictionaryEntryContainsTheVariableReference() throws Exception {
        provider.ready = true;

        EvaluationResult result = evaluate("<server><db id=\"db1\" url=\"${" + NAME + "}\" password=\"${" + NAME + "}\"/></server>");

        Dictionary<String, Object> properties = result.getProperties();
        assertEquals(SECRET, properties.get("url"));
        assertEquals(SECRET, properties.get("password"));
    }
}
