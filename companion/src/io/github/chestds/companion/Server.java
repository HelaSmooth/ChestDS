package io.github.chestds.companion;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * A loopback-only socket for ChestDS. Its port and a random token go into the app's private
 * cache folder (java.io.tmpdir in ChestDS), which other apps can't read; a client must send the
 * token first. Then one JSON request per line, one JSON answer per line.
 */
final class Server {
    static final String FILE_NAME = "chestds-companion.json";

    private Server() {}

    static void start() {
        Thread t = new Thread(Server::run, "ChestDS companion");
        t.setDaemon(true);
        t.start();
    }

    private static void run() {
        try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getLoopbackAddress())) {
            byte[] raw = new byte[24];
            new SecureRandom().nextBytes(raw);
            String token = HexFormat.of().formatHex(raw);
            publish(server.getLocalPort(), token);
            while (true) {
                Socket s = server.accept();
                Thread c = new Thread(() -> serve(s, token), "ChestDS companion client");
                c.setDaemon(true);
                c.start();
            }
        } catch (Exception e) {
            System.err.println("[ChestDS companion] stopped: " + e);
        }
    }

    private static void publish(int port, String token) throws Exception {
        File dir = new File(System.getProperty("java.io.tmpdir"));
        JsonObject o = new JsonObject();
        o.addProperty("port", port);
        o.addProperty("token", token);
        o.addProperty("version", 1);
        File tmp = new File(dir, FILE_NAME + ".tmp");
        Files.writeString(tmp.toPath(), o.toString());
        Files.move(tmp.toPath(), new File(dir, FILE_NAME).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static void serve(Socket s, String token) {
        try (s;
             BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
             Writer out = new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8)) {
            s.setSoTimeout(0);
            String hello = in.readLine();
            if (hello == null || !token.equals(JsonParser.parseString(hello).getAsJsonObject().get("token").getAsString())) return;
            out.write("{\"ok\":true}\n");
            out.flush();
            String line;
            while ((line = in.readLine()) != null) {
                JsonObject req = JsonParser.parseString(line).getAsJsonObject();
                JsonObject res;
                try {
                    res = Ops.handle(req);
                } catch (Throwable e) {
                    res = new JsonObject();
                    res.addProperty("error", String.valueOf(e));
                }
                if (req.has("id")) res.add("id", req.get("id"));
                out.write(res.toString());
                out.write('\n');
                out.flush();
            }
        } catch (Exception ignored) {
            // ChestDS went away; it reconnects when it needs to
        }
    }
}
