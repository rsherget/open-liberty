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

import com.ibm.websphere.config.ConfigEvaluatorException;
import com.ibm.websphere.config.ConfigParserException;
import com.ibm.ws.config.xml.VaultVariableException;
import com.ibm.ws.config.xml.VaultVariableProvider;
import com.ibm.ws.config.xml.internal.ConfigEvaluator.EvaluationResult;
import com.ibm.ws.config.xml.internal.MetaTypeRegistry.RegistryEntry;
import com.ibm.ws.config.xml.internal.variables.ConfigVariableRegistry;
import com.ibm.ws.config.xml.internal.variables.VaultVariableSupport;
import com.ibm.ws.kernel.service.location.internal.SymbolRegistry;
import com.ibm.ws.kernel.service.location.internal.VariableRegistryHelper;
import com.ibm.wsspi.kernel.service.location.WsLocationAdmin;

import test.common.SharedLocationManager;
import test.common.SharedOutputManager;
import test.utils.SharedConstants;

/**
 * Tests the places where a {@code ${vault::...}} variable is not allowed: element IDs, include
 * locations, the elements read before a provider can run, the elements that configure the
 * provider, and every variable source other than XML configuration.
 */
public class VaultVariableRestrictionsTest {

    private static final String NAME = "vault::myVault/secret/db.password";
    private static final String SECRET = "s3cr3t-value";

    private static SharedOutputManager outputMgr;

    private WsLocationAdmin wsLocation;
    private XMLConfigParser configParser;
    private SymbolRegistry symbolRegistry;
    private ConfigVariableRegistry variableRegistry;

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

        @Override
        public boolean isAvailable(String variableName) {
            return true;
        }

        @Override
        public String resolve(String variableName) throws VaultVariableException {
            return values.get(variableName);
        }
    }

    @Before
    public void setUp() throws Exception {
        SharedLocationManager.createDefaultLocations(SharedConstants.SERVER_XML_INSTALL_ROOT, "default");
        wsLocation = (WsLocationAdmin) SharedLocationManager.getLocationInstance();
        symbolRegistry = new SymbolRegistry();
        variableRegistry = new ConfigVariableRegistry(new VariableRegistryHelper(symbolRegistry), new String[0], null, wsLocation);
        configParser = new XMLConfigParser(wsLocation, variableRegistry);

        TestProvider provider = new TestProvider();
        provider.values.put(NAME, SECRET);
        variableRegistry.getVaultVariableSupport().addProvider(provider);
    }

    private MetaTypeRegistry createRegistry() {
        MockBundle bundle = new MockBundle();
        MockMetaTypeInformation metatype = new MockMetaTypeInformation(bundle);

        metatype.add("com.ibm.ws.test.db", true, ocd("db", "user", "password"));
        metatype.add("com.ibm.ws.test.executor", false, ocd("executor", "coreThreads"));
        metatype.add("com.ibm.ws.test.vault", false, ocd("vault", "url"));
        metatype.add("com.ibm.ws.test.bell", true, ocd("bell", "libraryRef"));

        MetaTypeRegistry registry = new MetaTypeRegistry();
        assertFalse("The registry should be updated", registry.addMetaType(metatype).isEmpty());
        return registry;
    }

    private MockObjectClassDefinition ocd(String alias, String... attributes) {
        MockObjectClassDefinition ocd = new MockObjectClassDefinition(alias);
        for (String attribute : attributes) {
            ocd.addAttributeDefinition(new MockAttributeDefinition(attribute, AttributeDefinition.STRING, 0, null));
        }
        ocd.setAlias(alias);
        return ocd;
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

    /** Parses the document and evaluates the element that has the pid, expecting no id for a singleton. */
    private EvaluationResult evaluateSingleton(String xml, String pid, String alias) throws Exception {
        MetaTypeRegistry registry = createRegistry();
        ServerConfiguration serverConfig = configParser.parseServerConfiguration(new StringReader(xml));
        variableRegistry.updateSystemVariables(serverConfig.getVariables());
        RegistryEntry entry = registry.getRegistryEntry(pid);
        return createEvaluator(registry).evaluate(serverConfig.getSingleton(pid, alias), entry);
    }

    private void assertParseRejected(String xml) throws Exception {
        try {
            configParser.parseServerConfiguration(new StringReader(xml));
            fail("The configuration must be rejected: " + xml);
        } catch (ConfigParserException e) {
            // expected: the violation is reported immediately, as a parse error
        }
    }

    // ---- id ----

    @Test
    public void testVaultVariableInIdIsRejected() throws Exception {
        assertParseRejected("<server><db id=\"${" + NAME + "}\" user=\"admin\"/></server>");
    }

    @Test
    public void testVaultVariableInNestedIdIsRejected() throws Exception {
        assertParseRejected("<server><db id=\"db1\"><nested id=\"${" + NAME + "}\"/></db></server>");
    }

    @Test
    public void testPlainVariableInIdIsNotAVaultViolation() throws Exception {
        // Ordinary variables in an id keep their existing behavior: a warning, handled by the evaluator
        assertNotNull(configParser.parseServerConfiguration(new StringReader("<server><db id=\"${someVar}\" user=\"admin\"/></server>")));
    }

    // ---- include ----

    @Test
    public void testVaultVariableInIncludeLocationIsRejected() throws Exception {
        assertParseRejected("<server><include location=\"${" + NAME + "}\"/></server>");
    }

    // ---- kernel and provider elements ----

    @Test
    public void testVaultVariableInKernelElementsIsRejected() throws Exception {
        for (String element : new String[] { "featureManager", "executor", "config", "fileset", "fileMonitor", "logging", "library" }) {
            assertParseRejected("<server><" + element + " attr=\"${" + NAME + "}\"/></server>");
        }
    }

    @Test
    public void testVaultVariableInChildOfKernelElementIsRejected() throws Exception {
        assertParseRejected("<server><featureManager><feature>${" + NAME + "}</feature></featureManager></server>");
    }

    @Test
    public void testVaultVariableInVaultElementIsRejected() throws Exception {
        assertParseRejected("<server><vault url=\"${" + NAME + "}\"/></server>");
    }

    @Test
    public void testVaultVariableInBellElementIsRejected() throws Exception {
        assertParseRejected("<server><bell id=\"b1\" libraryRef=\"${" + NAME + "}\"/></server>");
    }

    @Test
    public void testAllErrorsAreReportedNotJustTheFirst() throws Exception {
        // Both elements are rejected, and neither reaches the configuration
        try {
            configParser.parseServerConfiguration(new StringReader("<server><executor coreThreads=\"${" + NAME + "}\"/>"
                                                                   + "<vault url=\"${" + NAME + "}\"/></server>"));
            fail("Expected the configuration to be rejected");
        } catch (ConfigParserException e) {
            assertTrue(outputMgr.checkForMessages("CWWKG0115E.*executor"));
            assertTrue(outputMgr.checkForMessages("CWWKG0115E.*vault"));
        }
    }

    @Test
    public void testOtherElementsMayUseVaultVariables() throws Exception {
        ServerConfiguration config = configParser.parseServerConfiguration(new StringReader("<server><db id=\"db1\" password=\"${" + NAME + "}\"/></server>"));
        assertNotNull(config.getFactoryInstance("com.ibm.ws.test.db", "db", "db1"));
    }

    @Test
    public void testVariableElementMayUseVaultVariable() throws Exception {
        ServerConfiguration config = configParser.parseServerConfiguration(new StringReader("<server><variable name=\"pw\" value=\"${" + NAME + "}\"/></server>"));
        assertEquals("${" + NAME + "}", config.getVariables().get("pw").getValue());
    }

    @Test
    public void testVaultVariableReachingKernelElementThroughVariableIsRejectedWhenEvaluated() throws Exception {
        // A <variable> may hold the reference, but an element that must not use one cannot refer to that variable.
        try {
            evaluateSingleton("<server><variable name=\"threads\" value=\"${" + NAME + "}\"/><executor coreThreads=\"${threads}\"/></server>",
                              "com.ibm.ws.test.executor", "executor");
            fail("The executor must not be allowed to use a vault variable through a variable");
        } catch (ConfigEvaluatorException e) {
            assertFalse("This is an error, not a request to wait for the variable",
                        e instanceof VaultVariableEvaluationException && ((VaultVariableEvaluationException) e).isUnavailable());
            assertTrue(outputMgr.checkForMessages("CWWKG0115E") || e.getMessage().contains("CWWKG0115E"));
            assertFalse(e.getMessage().contains(SECRET));
        }
    }

    @Test
    public void testVaultVariableReachingVaultElementThroughVariableIsRejectedWhenEvaluated() throws Exception {
        try {
            evaluateSingleton("<server><variable name=\"u\" value=\"${" + NAME + "}\"/><vault url=\"${u}\"/></server>",
                              "com.ibm.ws.test.vault", "vault");
            fail("The vault element must not be allowed to use a vault variable through a variable");
        } catch (ConfigEvaluatorException e) {
            assertTrue(e.getMessage().contains("CWWKG0115E"));
        }
    }

    // ---- sources other than XML ----

    @Test
    public void testVaultVariableFromBootstrapPropertyIsRejected() throws Exception {
        // bootstrap properties are loaded into the symbol registry, not defined in XML
        symbolRegistry.addStringSymbol("fromBootstrap", "${" + NAME + "}");

        try {
            evaluateDb("<server><db id=\"db1\" password=\"${fromBootstrap}\"/></server>");
            fail("A vault variable from a bootstrap property must be rejected");
        } catch (ConfigEvaluatorException e) {
            assertTrue(e.getMessage().contains("CWWKG0118E"));
            assertTrue(e.getMessage().contains("fromBootstrap"));
            assertFalse(e.getMessage().contains(SECRET));
        }
    }

    @Test
    public void testVaultVariableFromCommandLineIsRejected() throws Exception {
        variableRegistry = new ConfigVariableRegistry(new VariableRegistryHelper(symbolRegistry), new String[] { "--fromCommandLine=${" + NAME + "}" }, null, wsLocation);
        variableRegistry.getVaultVariableSupport().addProvider(new TestProvider());

        try {
            evaluateDb("<server><db id=\"db1\" password=\"${fromCommandLine}\"/></server>");
            fail("A vault variable from the command line must be rejected");
        } catch (ConfigEvaluatorException e) {
            assertTrue(e.getMessage().contains("CWWKG0118E"));
        }
    }

    @Test
    public void testCommandLineOverrideOfAnXmlVariableIsRejected() throws Exception {
        // The command line wins over server.xml, so the vault reference is no longer the one from XML.
        variableRegistry = new ConfigVariableRegistry(new VariableRegistryHelper(symbolRegistry), new String[] { "--pw=${" + NAME + "}" }, null, wsLocation);
        variableRegistry.getVaultVariableSupport().addProvider(new TestProvider());

        try {
            evaluateDb("<server><variable name=\"pw\" value=\"plain\"/><db id=\"db1\" password=\"${pw}\"/></server>");
            fail("A vault variable from the command line must be rejected even when server.xml defines the same name");
        } catch (ConfigEvaluatorException e) {
            assertTrue(e.getMessage().contains("CWWKG0118E"));
        }
    }

    @Test
    public void testVaultVariableDefinedInXmlStillResolves() throws Exception {
        EvaluationResult result = evaluateDb("<server><variable name=\"pw\" value=\"${" + NAME + "}\"/><db id=\"db1\" password=\"${pw}\"/></server>");

        assertEquals(SECRET, result.getProperties().get("password"));
    }

    @Test
    public void testDefaultValueOfXmlVariableMayUseVaultVariable() throws Exception {
        EvaluationResult result = evaluateDb("<server><variable name=\"pw\" defaultValue=\"${" + NAME + "}\"/><db id=\"db1\" password=\"${pw}\"/></server>");

        assertEquals(SECRET, result.getProperties().get("password"));
    }

    @Test
    public void testIsRestrictedElement() {
        for (String name : new String[] { "featureManager", "executor", "config", "fileset", "include", "fileMonitor", "logging", "library", "bell", "vault" }) {
            assertTrue(name, VaultVariableSupport.isRestrictedElement(name));
        }
        assertFalse(VaultVariableSupport.isRestrictedElement("variable"));
        assertFalse(VaultVariableSupport.isRestrictedElement("dataSource"));
        assertFalse(VaultVariableSupport.isRestrictedElement(null));
    }

    private EvaluationResult evaluateDb(String xml) throws Exception {
        MetaTypeRegistry registry = createRegistry();
        ServerConfiguration serverConfig = configParser.parseServerConfiguration(new StringReader(xml));
        variableRegistry.updateSystemVariables(serverConfig.getVariables());
        RegistryEntry entry = registry.getRegistryEntry("com.ibm.ws.test.db");
        return createEvaluator(registry).evaluate(serverConfig.getFactoryInstance("com.ibm.ws.test.db", "db", "db1"), entry);
    }
}
