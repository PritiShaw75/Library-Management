package com.library.app;

import com.library.cli.ConsoleIO;
import com.library.cli.LibraryCliApp;
import com.library.service.LibrarySystemFacade;
import com.library.util.LibraryConfig;
import com.library.web.LibraryWebServer;

import java.awt.Desktop;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;

/**
 * Application entry point supporting IDE startup checks/prompts, CLI mode (--cli), and Web Portal mode (--web).
 */
public final class Main {
    private Main() {
    }

    public static void main(String[] args) {
        Path baseDir = Path.of("").toAbsolutePath().normalize();
        boolean explicitWeb = false;
        boolean explicitCli = false;
        boolean openBrowser = false;
        int port = 8080;

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if ("--help".equals(arg) || "-h".equals(arg)) {
                printUsage();
                return;
            } else if ("--web".equals(arg)) {
                explicitWeb = true;
            } else if ("--cli".equals(arg)) {
                explicitCli = true;
            } else if ("--open".equals(arg)) {
                openBrowser = true;
            } else if ("--port".equals(arg)) {
                if (i + 1 >= args.length) {
                    System.err.println("Missing port number after --port");
                    System.exit(2);
                    return;
                }
                try {
                    port = Integer.parseInt(args[++i]);
                    if (port < 0 || port > 65535) {
                        throw new NumberFormatException("Out of range");
                    }
                } catch (NumberFormatException ex) {
                    System.err.println("Invalid --port number. Expected 0-65535.");
                    System.exit(2);
                    return;
                }
            } else if ("--base-dir".equals(arg)) {
                if (i + 1 >= args.length) {
                    System.err.println("Missing path argument after --base-dir");
                    System.exit(2);
                    return;
                }
                try {
                    baseDir = Path.of(args[++i]).toAbsolutePath().normalize();
                } catch (InvalidPathException ex) {
                    System.err.println("Invalid --base-dir path.");
                    System.exit(2);
                    return;
                }
            } else {
                System.err.println("Unknown option: " + arg);
                printUsage();
                System.exit(2);
                return;
            }
        }

        if (explicitWeb && explicitCli) {
            System.err.println("Cannot specify both --web and --cli.");
            System.exit(2);
            return;
        }

        LibraryConfig config = LibraryConfig.defaultConfig(baseDir);
        LibrarySystemFacade facade = new LibrarySystemFacade(config);
        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        PrintWriter out = new PrintWriter(System.out, true, StandardCharsets.UTF_8);

        try {
            // When run directly (e.g., from an IDE with no --web/--cli flag) or via --cli,
            // check for missing project files and prompt to initialize them cleanly.
            boolean interactiveCheck = !explicitWeb;
            if (!StartupInitializer.prepareWorkspace(facade, config, interactiveCheck, reader, out)) {
                return;
            }

            boolean runWeb = explicitWeb;
            if (!explicitWeb && !explicitCli) {
                StartupInitializer.LaunchChoice choice = StartupInitializer.promptLaunchMode(reader, out);
                if (choice == StartupInitializer.LaunchChoice.EXIT) {
                    out.println("Goodbye.");
                    return;
                }
                runWeb = (choice == StartupInitializer.LaunchChoice.WEB);
                if (runWeb) {
                    openBrowser = true;
                }
            }

            if (runWeb) {
                runWebServer(facade, port, openBrowser);
                return;
            }

            LibraryCliApp app = new LibraryCliApp(facade, new ConsoleIO(reader, out, System.console()));
            int exitCode = app.run();
            if (exitCode != 0) {
                System.exit(exitCode);
            }
        } catch (Exception ex) {
            System.err.println("[CRITICAL ERROR] Unable to start LibraBooks: " + ex.getMessage());
            System.exit(1);
        }
    }

    private static void runWebServer(LibrarySystemFacade facade, int port, boolean openBrowser) {
        LibraryWebServer webServer = new LibraryWebServer(facade, port);
        CountDownLatch shutdownLatch = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            webServer.stop();
            shutdownLatch.countDown();
        }, "lms-web-shutdown"));

        try {
            webServer.start();
            String url = webServer.getBaseUrl();
            System.out.println("====================================================================");
            System.out.println("  LibraBooks Web Portal is running continuously!");
            System.out.println("  Open in browser: " + url);
            System.out.println("  Press Ctrl+C to stop the server cleanly.");
            System.out.println("====================================================================");
            if (openBrowser && Desktop.isDesktopSupported()
                    && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                try {
                    Desktop.getDesktop().browse(URI.create(url));
                } catch (Exception ignored) {
                    // Browser launch is best-effort; URL is printed above.
                }
            }
            shutdownLatch.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            webServer.stop();
        } catch (Exception ex) {
            System.err.println("[CRITICAL ERROR] Unable to start web portal: " + ex.getMessage());
            webServer.stop();
            System.exit(1);
        }
    }

    private static void printUsage() {
        System.out.println("Enterprise Library Management System");
        System.out.println("Usage: java -cp out\\main com.library.app.Main [--web | --cli] [--port <port>] [--open] [--base-dir <directory>] [--help]");
    }
}
