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
package com.ibm.ws.config.xml.internal.variables;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

import org.junit.Test;

import com.ibm.ws.config.xml.VaultVariableException;
import com.ibm.ws.config.xml.VaultVariableProvider;
import com.ibm.ws.config.xml.LibertyVariable;
import com.ibm.ws.config.xml.internal.ConfigComparator.DeltaType;
import com.ibm.ws.config.xml.internal.XMLConfigParser.MergeBehavior;

public class VaultVariableSupportTest {

    private static class TestProvider implements VaultVariableProvider {
        private final Map<String, String> values = new HashMap<String, String>();
        final java.util.Set<String> asked = new HashSet<String>();

        @Override
        public boolean isAvailable(String variableName) {
            asked.add(variableName);
            return values.containsKey(variableName);
        }

        @Override
        public String resolve(String variableName) throws VaultVariableException {
            String value = values.get(variableName);
            if (value == null) {
                throw new VaultVariableException("no such secret " + variableName);
            }
            return value;
        }
    }

    private static Map<String, LibertyVariable> variables(String... nameValuePairs) {
        Map<String, LibertyVariable> map = new HashMap<String, LibertyVariable>();
        for (int i = 0; i < nameValuePairs.length; i += 2) {
            map.put(nameValuePairs[i], new ConfigVariable(nameValuePairs[i], nameValuePairs[i + 1], null, MergeBehavior.REPLACE, "server.xml", false));
        }
        return map;
    }

    @Test
    public void testIsVaultName() {
        assertTrue(VaultVariableSupport.isVaultName("vault::myVault/secret/app.password"));
        assertFalse(VaultVariableSupport.isVaultName("myVariable"));
        assertFalse(VaultVariableSupport.isVaultName("env.vault::x"));
        assertFalse(VaultVariableSupport.isVaultName(null));
    }

    @Test
    public void testContainsVaultReference() {
        assertTrue(VaultVariableSupport.containsVaultReference("${vault::v/a.b}"));
        assertTrue(VaultVariableSupport.containsVaultReference("jdbc:db://host/${vault::v/a.b}?x=${other}"));
        assertFalse(VaultVariableSupport.containsVaultReference("${other}"));
        assertFalse(VaultVariableSupport.containsVaultReference("plain vault:: text"));
        assertFalse(VaultVariableSupport.containsVaultReference(null));
    }

    @Test
    public void testNoProviderMeansUnavailable() {
        VaultVariableSupport support = new VaultVariableSupport();
        assertFalse(support.isAvailable("vault::v/a.b"));
        try {
            support.resolve("vault::v/a.b");
            fail("Expected an exception when no provider is registered");
        } catch (VaultVariableException expected) {
            // expected
        }
    }

    @Test
    public void testResolveUsesProviderThatHasTheName() throws Exception {
        VaultVariableSupport support = new VaultVariableSupport();
        TestProvider notReady = new TestProvider();
        TestProvider ready = new TestProvider();
        ready.values.put("vault::v/a.b", "s3cret");
        support.addProvider(notReady);
        support.addProvider(ready);

        assertTrue(support.isAvailable("vault::v/a.b"));
        assertEquals("s3cret", support.resolve("vault::v/a.b"));
        assertTrue("A provider that is not ready must still be told about the name", notReady.asked.contains("vault::v/a.b"));
    }

    @Test
    public void testUnavailableNameIsStillReportedToProviders() {
        VaultVariableSupport support = new VaultVariableSupport();
        TestProvider provider = new TestProvider();
        support.addProvider(provider);

        assertFalse(support.isAvailable("vault::v/a.b"));
        assertTrue(provider.asked.contains("vault::v/a.b"));
    }

    @Test
    public void testNamesAskedBeforeProviderRegistersAreReplayedToIt() {
        VaultVariableSupport support = new VaultVariableSupport();
        // First evaluation of server.xml: no provider exists yet.
        assertFalse(support.isAvailable("vault::v/a.b"));
        assertFalse(support.isAvailable("vault::v/c.d"));

        TestProvider late = new TestProvider();
        support.addProvider(late);

        assertTrue(late.asked.contains("vault::v/a.b"));
        assertTrue(late.asked.contains("vault::v/c.d"));
    }

    @Test
    public void testRemovedProviderIsNotUsed() {
        VaultVariableSupport support = new VaultVariableSupport();
        TestProvider provider = new TestProvider();
        provider.values.put("vault::v/a.b", "x");
        support.addProvider(provider);
        support.removeProvider(provider);

        assertFalse(support.isAvailable("vault::v/a.b"));
    }

    @Test
    public void testBuildDeltaDirect() {
        Map<String, DeltaType> delta = VaultVariableSupport.buildDelta(Collections.singleton("vault::v/a.b"), variables("unrelated", "x"));

        assertEquals(Collections.singleton("vault::v/a.b"), delta.keySet());
        assertEquals(DeltaType.MODIFIED, delta.get("vault::v/a.b"));
    }

    @Test
    public void testBuildDeltaIncludesVariablesThatReferenceTheName() {
        Map<String, LibertyVariable> configVariables = variables("dbPassword", "${vault::v/db.password}",
                                                                 "unrelated", "plain");

        Map<String, DeltaType> delta = VaultVariableSupport.buildDelta(Collections.singleton("vault::v/db.password"), configVariables);

        assertEquals(new HashSet<String>(Arrays.asList("vault::v/db.password", "dbPassword")), delta.keySet());
    }

    @Test
    public void testBuildDeltaIsTransitive() {
        Map<String, LibertyVariable> configVariables = variables("a", "${vault::v/s.k}",
                                                                 "b", "prefix-${a}",
                                                                 "c", "${b}!",
                                                                 "d", "unrelated");

        Map<String, DeltaType> delta = VaultVariableSupport.buildDelta(Collections.singleton("vault::v/s.k"), configVariables);

        assertEquals(new HashSet<String>(Arrays.asList("vault::v/s.k", "a", "b", "c")), delta.keySet());
    }

    @Test
    public void testBuildDeltaTerminatesOnCycle() {
        Map<String, LibertyVariable> configVariables = variables("a", "${b}${vault::v/s.k}",
                                                                 "b", "${a}");

        Map<String, DeltaType> delta = VaultVariableSupport.buildDelta(Collections.singleton("vault::v/s.k"), configVariables);

        assertEquals(new HashSet<String>(Arrays.asList("vault::v/s.k", "a", "b")), delta.keySet());
    }
}
