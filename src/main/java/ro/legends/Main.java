package ro.legends;

import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.ForbiddenResponse;
import io.javalin.http.staticfiles.Location;

import java.awt.Desktop;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URI;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Scanner;


public final class Main {

    private static final int DEFAULT_PORT = 8080;
    private static final int MAX_MESSAGE_BYTES = 64 * 1024;
    private static final Duration IDLE_TIMEOUT = Duration.ofSeconds(20);

    public static void main(String[] args) {
        System.setProperty("org.slf4j.simpleLogger.showDateTime", "true");
        System.setProperty("org.slf4j.simpleLogger.dateTimeFormat", "HH:mm:ss");
        System.setProperty("org.slf4j.simpleLogger.showThreadName", "false");
        System.setProperty("org.slf4j.simpleLogger.showLogName", "false");
        System.setProperty("org.slf4j.simpleLogger.log.org.eclipse.jetty", "warn");
        System.setProperty("org.slf4j.simpleLogger.log.io.javalin", "warn");

        int port = parsePort(args);
        String pin = generatePin();
        GameSocket gameSocket = new GameSocket(pin);

        Javalin app = Javalin.create(config -> {
            config.showJavalinBanner = false;
            config.staticFiles.add("/public", Location.CLASSPATH);
            config.jetty.modifyWebSocketServletFactory(factory -> {
                factory.setMaxTextMessageSize(MAX_MESSAGE_BYTES);
                factory.setMaxBinaryMessageSize(1024);
                factory.setIdleTimeout(IDLE_TIMEOUT);
            });
        });

        app.before(ctx -> {
            ctx.header("X-Content-Type-Options", "nosniff");
            ctx.header("X-Frame-Options", "DENY");
            ctx.header("Referrer-Policy", "no-referrer");
        });

        app.wsBeforeUpgrade("/ws", ctx -> {
            if (!sameOrigin(ctx.header("Origin"), ctx.header("Host"))) {
                System.out.println("[!] Connection refused: Origin not allowed (" + ctx.header("Origin") + ") from " + ctx.ip());
                throw new ForbiddenResponse("Origin not allowed");
            }
        });
        app.ws("/ws", gameSocket::configure);

        app.get("/api/info", ctx -> {
            boolean local = isLoopback(ctx);
            ctx.json(Map.of(
                    "addresses", lanUrls(port),
                    "pin", local ? pin : ""
            ));
        });

        try {
            app.start("0.0.0.0", port);
        } catch (Exception e) {
            System.out.println();
            System.out.println("Cannot start the server on port " + port + ".");
            System.out.println("The port is probably already in use (is the server already running?).");
            System.out.println("You can try another port:  legends-server.jar 8081");
            waitForEnter();
            System.exit(1);
        }

        printBanner(port, pin);
        openBrowser("http://localhost:" + port);
    }


    private static String generatePin() {
        return String.format("%06d", new SecureRandom().nextInt(1_000_000));
    }

    static boolean sameOrigin(String origin, String host) {
        if (origin == null || host == null) return false;
        try {
            URI uri = URI.create(origin);
            if (uri.getHost() == null) return false;
            String originHost = uri.getHost() + (uri.getPort() == -1 ? "" : ":" + uri.getPort());
            return originHost.equalsIgnoreCase(host);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean isLoopback(Context ctx) {
        try {
            return InetAddress.getByName(ctx.ip()).isLoopbackAddress();
        } catch (Exception e) {
            return false;
        }
    }

    private static List<String> lanUrls(int port) {
        List<String> urls = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
                    if (addr instanceof Inet4Address && addr.isSiteLocalAddress()) {
                        urls.add("http://" + addr.getHostAddress() + ":" + port);
                    }
                }
            }
        } catch (Exception ignored) { }
        return urls;
    }


    private static void printBanner(int port, String pin) {
        List<String> urls = lanUrls(port);
        System.out.println();
        System.out.println("==============================================================");
        System.out.println("   DARK LEGENDS - the server has started");
        System.out.println("==============================================================");
        System.out.println("   On this computer:   http://localhost:" + port);
        if (urls.isEmpty()) {
            System.out.println("   (no local network address found - are you connected to Wi-Fi?)");
        } else {
            System.out.println("   Your friend opens one of these addresses:");
            urls.forEach(u -> System.out.println("        " + u));
        }
        System.out.println();
        System.out.println("   PIN:  " + pin);
        System.out.println();
        System.out.println("   Close this window to stop the server.");
        System.out.println("==============================================================");
        System.out.println();
    }

    private static void openBrowser(String url) {
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(url));
            }
        } catch (Exception ignored) {
        }
    }

    private static int parsePort(String[] args) {
        if (args.length > 0) {
            try {
                int p = Integer.parseInt(args[0]);
                if (p >= 1024 && p <= 65535) return p;
            } catch (NumberFormatException ignored) { }
            System.out.println("Invalid port: " + args[0] + " - using " + DEFAULT_PORT);
        }
        return DEFAULT_PORT;
    }

    private static void waitForEnter() {
        System.out.println("Press Enter to close...");
        try {
            new Scanner(System.in).nextLine();
        } catch (Exception ignored) { }
    }
}