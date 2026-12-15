package com.library.test;

/**
 * Master runner executing all automated unit, security, concurrency, persistence, and E2E CLI tests.
 */
public final class TestSuiteRunner {
    private TestSuiteRunner() {
    }

    public static void main(String[] args) {
        String[] names = {
                "ModelAndEncapsulationTest",
                "SecurityAndIntegrityTest",
                "BookAndStudentServiceTest",
                "CirculationAndConcurrencyTest",
                "PersistenceAndRollbackTest",
                "StartupInitializerTest",
                "EndToEndCliTest",
                "WebServerApiTest"
        };
        TestGroup[] groups = {
                ModelAndEncapsulationTest::runAll,
                SecurityAndIntegrityTest::runAll,
                BookAndStudentServiceTest::runAll,
                CirculationAndConcurrencyTest::runAll,
                PersistenceAndRollbackTest::runAll,
                StartupInitializerTest::runAll,
                EndToEndCliTest::runAll,
                WebServerApiTest::runAll
        };

        int passed = 0;
        for (int i = 0; i < groups.length; i++) {
            long start = System.currentTimeMillis();
            try {
                groups[i].run();
                long elapsed = System.currentTimeMillis() - start;
                System.out.println("[PASS] " + names[i] + " (" + elapsed + " ms)");
                passed++;
            } catch (Throwable ex) {
                System.err.println("[FAIL] " + names[i] + ": " + ex.getMessage());
                ex.printStackTrace(System.err);
                System.exit(1);
            }
        }
        System.out.println("ALL " + passed + "/" + groups.length + " TEST SUITES PASSED.");
    }

    @FunctionalInterface
    private interface TestGroup {
        void run() throws Exception;
    }
}
