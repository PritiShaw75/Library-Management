package com.library.test;

import com.library.app.StartupInitializer;
import com.library.service.LibrarySystemFacade;
import com.library.util.LibraryConfig;

import java.io.BufferedReader;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

/**
 * Verifies startup detection and interactive creation of missing runtime directories and HMAC-signed stores.
 */
public final class StartupInitializerTest {
    public static void runAll() throws Exception {
        testDeclinedInitializationLeavesCleanFolder();
        testConfirmedInitializationCreatesAllSignedStores();
        testLaunchModePromptParsing();
    }

    private static void testDeclinedInitializationLeavesCleanFolder() throws Exception {
        Path temp = TestHarness.createTempWorkspace("startup-decline");
        try {
            LibraryConfig config = LibraryConfig.defaultConfig(temp);
            List<String> missing = StartupInitializer.findMissingRuntimeItems(config);
            Assert.assertTrue(missing.size() >= 8, "Fresh workspace must report missing folders and stores");

            LibrarySystemFacade facade = new LibrarySystemFacade(
                    config, new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z")));
            StringWriter outBuf = new StringWriter();
            boolean proceed = StartupInitializer.prepareWorkspace(
                    facade, config, true, new BufferedReader(new StringReader("n\n")), new PrintWriter(outBuf, true));
            Assert.assertFalse(proceed, "Declining prompt must return false");
            Assert.assertFalse(Files.exists(config.getDataDirectory()), "Data dir must not be created when declined");
        } finally {
            TestHarness.deleteDirectoryQuietly(temp);
        }
    }

    private static void testConfirmedInitializationCreatesAllSignedStores() throws Exception {
        Path temp = TestHarness.createTempWorkspace("startup-accept");
        try {
            LibraryConfig config = LibraryConfig.defaultConfig(temp);
            LibrarySystemFacade facade = new LibrarySystemFacade(
                    config, new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z")));

            StringWriter outBuf = new StringWriter();
            boolean proceed = StartupInitializer.prepareWorkspace(
                    facade, config, true, new BufferedReader(new StringReader("y\n")), new PrintWriter(outBuf, true));
            Assert.assertTrue(proceed, "Confirming prompt must initialize workspace");

            String console = outBuf.toString();
            Assert.assertTrue(console.contains("[ADDED]"), "Output must confirm added files");
            Assert.assertEquals(0, StartupInitializer.findMissingRuntimeItems(config).size(),
                    "No runtime items should remain missing after initialization");
            Assert.assertTrue(facade.auth().needsInitialSetup(),
                    "Empty staff store must still require initial admin creation");

            // Reload into a fresh facade to verify HMAC tags of newly created empty stores
            LibrarySystemFacade reloaded = new LibrarySystemFacade(
                    config, new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z")));
            reloaded.initialize();
            Assert.assertTrue(reloaded.auth().needsInitialSetup(), "Reloaded empty stores must verify cleanly");
        } finally {
            TestHarness.deleteDirectoryQuietly(temp);
        }
    }

    private static void testLaunchModePromptParsing() throws Exception {
        StringWriter out = new StringWriter();
        Assert.assertEquals(StartupInitializer.LaunchChoice.WEB,
                StartupInitializer.promptLaunchMode(new BufferedReader(new StringReader("\n")), new PrintWriter(out)),
                "Blank input should default to WEB");
        Assert.assertEquals(StartupInitializer.LaunchChoice.CLI,
                StartupInitializer.promptLaunchMode(new BufferedReader(new StringReader("2\n")), new PrintWriter(out)),
                "Option 2 should select CLI");
        Assert.assertEquals(StartupInitializer.LaunchChoice.EXIT,
                StartupInitializer.promptLaunchMode(new BufferedReader(new StringReader("0\n")), new PrintWriter(out)),
                "Option 0 should exit");
    }
}
