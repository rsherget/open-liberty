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
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.StringReader;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.jmock.Expectations;
import org.jmock.Mockery;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.osgi.framework.BundleContext;
import org.osgi.service.metatype.AttributeDefinition;

import com.ibm.ws.config.admin.ExtendedConfiguration;
import com.ibm.ws.config.admin.SystemConfigSupport;
import com.ibm.ws.config.xml.VaultVariableException;
import com.ibm.ws.config.xml.VaultVariableProvider;
import com.ibm.ws.config.xml.internal.MetaTypeRegistry.RegistryEntry;
import com.ibm.ws.config.xml.internal.variables.ConfigVariableRegistry;
import com.ibm.ws.kernel.service.location.internal.SymbolRegistry;
import com.ibm.ws.kernel.service.location.internal.VariableRegistryHelper;
import com.ibm.wsspi.kernel.service.location.WsLocationAdmin;

import test.common.SharedLocationManager;
import test.common.SharedOutputManager;
import test.utils.SharedConstants;

/**
 * Tests that when one element of a PID refers to a {@code ${vault::...}} variable that is not
 * available, every element of that PID is held back, and that they are all applied together
 * once the variable is available.
 */
public class ConfigUpdaterCohesionTest {

    private static final String DB_PID = "com.ibm.ws.test.db";
    private static final String CACHE_PID = "com.ibm.ws.test.cache";
    private static final String NAME = "vault::myVault/secret/db.password";

    private static SharedOutputManager outputMgr;

    private WsLocationAdmin wsLocation;
    private XMLConfigParser configParser;
    private ConfigVariableRegistry variableRegistry;
    private MetaTypeRegistry metatypeRegistry;
    private ConfigUpdater updater;
    private TestProvider provider;
    private final Map<String, StubConfiguration> configurations = new HashMap<String, StubConfiguration>();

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
        boolean ready;

        @Override
        public boolean isAvailable(String variableName) {
            return ready;
        }

        @Override
        public String resolve(String variableName) throws VaultVariableException {
            return "s3cr3t";
        }
    }

    /** Stands in for a configuration in config admin and remembers what was done to it. */
    private static class StubConfiguration implements InvocationHandler {
        int updates;
        boolean lastTransient;

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            String name = method.getName();
            if ("updateCache".equals(name)) {
                updates++;
            } else if ("setTransient".equals(name)) {
                lastTransient = (Boolean) args[0];
            } else if ("getReferences".equals(name)) {
                return Collections.emptySet();
            } else if ("getPid".equals(name)) {
                return "stub";
            }
            Class<?> type = method.getReturnType();
            return type == boolean.class ? Boolean.FALSE : null;
        }
    }

    @Before
    public void setUp() throws Exception {
        SharedLocationManager.createDefaultLocations(SharedConstants.SERVER_XML_INSTALL_ROOT, "default");
        wsLocation = (WsLocationAdmin) SharedLocationManager.getLocationInstance();

        File cache = File.createTempFile("variableCache", ".bin");
        cache.deleteOnExit();
        variableRegistry = new ConfigVariableRegistry(new VariableRegistryHelper(new SymbolRegistry()), new String[0], cache, wsLocation);
        configParser = new XMLConfigParser(wsLocation, variableRegistry);

        provider = new TestProvider();
        variableRegistry.getVaultVariableSupport().addProvider(provider);

        metatypeRegistry = createRegistry();
        ConfigEvaluator evaluator = createEvaluator(metatypeRegistry);
        SystemConfigSupport caSupport = (SystemConfigSupport) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { SystemConfigSupport.class },
                                                                                       new StubConfiguration());
        updater = new ConfigUpdater(evaluator, caSupport, variableRegistry, metatypeRegistry, new ExtendedMetatypeManager(metatypeRegistry, null));
    }

    private MetaTypeRegistry createRegistry() {
        MockBundle bundle = new MockBundle();
        MockMetaTypeInformation metatype = new MockMetaTypeInformation(bundle);
        metatype.add(DB_PID, true, ocd("db"));
        metatype.add(CACHE_PID, true, ocd("cache"));

        MetaTypeRegistry registry = new MetaTypeRegistry();
        assertFalse("The registry should be updated", registry.addMetaType(metatype).isEmpty());
        return registry;
    }

    private MockObjectClassDefinition ocd(String alias) {
        MockObjectClassDefinition ocd = new MockObjectClassDefinition(alias);
        ocd.addAttributeDefinition(new MockAttributeDefinition("user", AttributeDefinition.STRING, 0, new String[] { "default" }));
        ocd.addAttributeDefinition(new MockAttributeDefinition("password", AttributeDefinition.STRING, 0, new String[] { "default" }));
        ocd.setAlias(alias);
        return ocd;
    }

    private ConfigEvaluator createEvaluator(MetaTypeRegistry registry) throws Exception {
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

    private ServerConfiguration parse(String body) throws Exception {
        ServerConfiguration serverConfig = configParser.parseServerConfiguration(new StringReader("<server>" + body + "</server>"));
        variableRegistry.updateSystemVariables(serverConfig.getVariables());
        return serverConfig;
    }

    private ConfigurationInfo info(ServerConfiguration serverConfig, String pid, String alias, String id) throws Exception {
        RegistryEntry entry = metatypeRegistry.getRegistryEntry(pid);
        StubConfiguration handler = configurations.get(alias + id);
        if (handler == null) {
            handler = new StubConfiguration();
            configurations.put(alias + id, handler);
        }
        ExtendedConfiguration config = (ExtendedConfiguration) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { ExtendedConfiguration.class }, handler);
        return new ConfigurationInfo(serverConfig.getFactoryInstance(pid, alias, id), config, entry, false);
    }

    private int updates(String alias, String id) {
        return configurations.get(alias + id).updates;
    }

    private void update(ConfigurationInfo... infos) throws Exception {
        List<ConfigurationInfo> list = new ArrayList<ConfigurationInfo>(Arrays.asList(infos));
        updater.update(false, list);
    }

    @Test
    public void testElementsAreAppliedWhenNothingIsUnavailable() throws Exception {
        provider.ready = true;
        ServerConfiguration config = parse("<db id=\"a\" password=\"${" + NAME + "}\"/><db id=\"b\" user=\"plain\"/>");

        update(info(config, DB_PID, "db", "a"), info(config, DB_PID, "db", "b"));

        assertEquals(1, updates("db", "a"));
        assertEquals(1, updates("db", "b"));
    }

    @Test
    public void testSiblingsOfAnUnavailableElementAreHeldBack() throws Exception {
        provider.ready = false;
        ServerConfiguration config = parse("<db id=\"a\" password=\"${" + NAME + "}\"/><db id=\"b\" user=\"plain\"/>");

        update(info(config, DB_PID, "db", "a"), info(config, DB_PID, "db", "b"));

        assertEquals("The element that uses the variable waits", 0, updates("db", "a"));
        assertEquals("The other element of the same PID waits too", 0, updates("db", "b"));
    }

    @Test
    public void testHoldBackDoesNotDependOnOrder() throws Exception {
        provider.ready = false;
        ServerConfiguration config = parse("<db id=\"a\" user=\"plain\"/><db id=\"b\" password=\"${" + NAME + "}\"/><db id=\"c\" user=\"plain\"/>");

        update(info(config, DB_PID, "db", "a"), info(config, DB_PID, "db", "b"), info(config, DB_PID, "db", "c"));

        assertEquals(0, updates("db", "a"));
        assertEquals(0, updates("db", "b"));
        assertEquals(0, updates("db", "c"));
    }

    @Test
    public void testOtherPidsAreNotHeldBack() throws Exception {
        provider.ready = false;
        ServerConfiguration config = parse("<db id=\"a\" password=\"${" + NAME + "}\"/><cache id=\"c1\" user=\"plain\"/>");

        update(info(config, DB_PID, "db", "a"), info(config, CACHE_PID, "cache", "c1"));

        assertEquals(0, updates("db", "a"));
        assertEquals("An element of a different PID is not affected", 1, updates("cache", "c1"));
    }

    @Test
    public void testReachingTheVariableThroughAVariableElementAlsoHoldsBackTheRest() throws Exception {
        provider.ready = false;
        ServerConfiguration config = parse("<variable name=\"pw\" value=\"${" + NAME + "}\"/>"
                                           + "<db id=\"a\" password=\"${pw}\"/><db id=\"b\" user=\"plain\"/>");

        update(info(config, DB_PID, "db", "b"), info(config, DB_PID, "db", "a"));

        assertEquals(0, updates("db", "a"));
        assertEquals(0, updates("db", "b"));
    }

    @Test
    public void testAllElementsAreAppliedTogetherWhenTheVariableBecomesAvailable() throws Exception {
        provider.ready = false;
        ServerConfiguration config = parse("<db id=\"a\" password=\"${" + NAME + "}\"/><db id=\"b\" user=\"plain\"/>");
        ConfigurationInfo a = info(config, DB_PID, "db", "a");
        ConfigurationInfo b = info(config, DB_PID, "db", "b");
        update(a, b);
        assertEquals(0, updates("db", "a"));
        assertEquals(0, updates("db", "b"));

        // The provider asks for a refresh of the elements that use the variable, which is only 'a'
        provider.ready = true;
        update(a);

        assertEquals(1, updates("db", "a"));
        assertEquals("The element that does not use the variable is released with its PID", 1, updates("db", "b"));
    }

    @Test
    public void testElementsAreNotReleasedWhileAnotherInTheSamePidIsStillUnavailable() throws Exception {
        provider.ready = false;
        ServerConfiguration config = parse("<variable name=\"x\" value=\"${vault::other/path.key}\"/>"
                                           + "<db id=\"a\" password=\"${" + NAME + "}\"/><db id=\"b\" password=\"${x}\"/><db id=\"c\" user=\"plain\"/>");
        ConfigurationInfo a = info(config, DB_PID, "db", "a");
        ConfigurationInfo b = info(config, DB_PID, "db", "b");
        ConfigurationInfo c = info(config, DB_PID, "db", "c");
        update(a, b, c);

        // Only the variable that 'a' uses becomes available
        variableRegistry.getVaultVariableSupport().removeProvider(provider);
        final String available = NAME;
        VaultVariableProvider partial = new VaultVariableProvider() {
            @Override
            public boolean isAvailable(String variableName) {
                return available.equals(variableName);
            }

            @Override
            public String resolve(String variableName) {
                return "s3cr3t";
            }
        };
        variableRegistry.getVaultVariableSupport().addProvider(partial);
        update(a);

        assertEquals("'b' still waits for its variable, so the PID cannot be applied", 0, updates("db", "a"));
        assertEquals(0, updates("db", "b"));
        assertEquals(0, updates("db", "c"));
    }

    @Test
    public void testHeldBackElementsAreNotMarkedForPersistence() throws Exception {
        provider.ready = true;
        ServerConfiguration config = parse("<db id=\"a\" password=\"${" + NAME + "}\"/><db id=\"b\" user=\"plain\"/>");

        update(info(config, DB_PID, "db", "a"), info(config, DB_PID, "db", "b"));

        assertTrue("An element with a resolved secret is transient", configurations.get("dba").lastTransient);
        assertFalse("An element without one is not", configurations.get("dbb").lastTransient);
    }

    @Test
    public void testCohesionHoldBackIsReportedOnce() throws Exception {
        provider.ready = false;
        ServerConfiguration config = parse("<db id=\"a\" password=\"${" + NAME + "}\"/><db id=\"b\" user=\"plain\"/>");
        ConfigurationInfo a = info(config, DB_PID, "db", "a");
        ConfigurationInfo b = info(config, DB_PID, "db", "b");

        update(a, b);
        update(a, b);

        assertTrue(outputMgr.checkForMessages("CWWKG0114I.*db.*b"));
        assertTrue("The element that uses the variable gets CWWKG0112I", outputMgr.checkForMessages("CWWKG0112I.*db.*a"));
    }

    @Test
    public void testNoVaultVariablesMeansNothingIsHeldBack() throws Exception {
        provider.ready = false;
        ServerConfiguration config = parse("<db id=\"a\" user=\"one\"/><db id=\"b\" user=\"two\"/>");

        update(info(config, DB_PID, "db", "a"), info(config, DB_PID, "db", "b"));

        assertEquals(1, updates("db", "a"));
        assertEquals(1, updates("db", "b"));
    }
}
