package ro.legends;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.javalin.websocket.WsCloseContext;
import io.javalin.websocket.WsConfig;
import io.javalin.websocket.WsContext;
import io.javalin.websocket.WsErrorContext;
import io.javalin.websocket.WsMessageContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;


public final class GameSocket {

    private static final Logger log = LoggerFactory.getLogger(GameSocket.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final int MAX_ROOMS = 20;
    private static final int MAX_INVALID = 20;
    private static final int MAX_PIN_FAILS = 5;
    private static final long LOCK_MILLIS = 60_000;

    private static final class PinFails {
        int count;
        long lockedUntil;
    }

    private final String pin;
    private final Map<String, Room> rooms = new HashMap<>();
    private final Map<String, Room.Player> players = new ConcurrentHashMap<>();
    private final Map<String, PinFails> pinFails = new ConcurrentHashMap<>();

    public GameSocket(String pin) {
        this.pin = pin;
    }

    public void configure(WsConfig ws) {
        ws.onMessage(this::onMessage);
        ws.onClose(this::onClose);
        ws.onError(this::onError);
    }

    private void onMessage(WsMessageContext ctx) {
        String raw = ctx.message();
        JsonNode msg = MessageValidator.parse(raw);
        Room.Player p = players.get(ctx.sessionId());

        if (p == null) {
            if (msg != null && "join".equals(MessageValidator.type(msg))) {
                handleJoin(ctx, msg);
            } else {
                closeCtx(ctx, 1008, "Must join first");
            }
            return;
        }

        if (!p.limiter.tryAcquire()) return;

        // 3) Invalid JSON → warning.
        if (msg == null) {
            strike(p, "invalid JSON");
            return;
        }

        String type = MessageValidator.type(msg);

        if ("ping".equals(type)) {
            JsonNode ts = msg.get("ts");
            if (ts == null || !ts.isNumber()) {
                strike(p, "invalid ping");
                return;
            }
            ObjectNode pong = JSON.createObjectNode();
            pong.put("t", "pong").put("ts", ts.asDouble());
            p.send(pong.toString());
            return;
        }

        String out = MessageValidator.sanitizeForRelay(msg, raw, p.slot);
        if (out == null) {
            strike(p, "message rejected: " + type);
            return;
        }
        Room.Player other = p.room.other(p);
        if (other != null) {
            other.send(out);
        }
    }


    private void handleJoin(WsContext ctx, JsonNode msg) {
        String ip = remoteIp(ctx);

        if (isLocked(ip)) {
            deny(ctx, "locked");
            return;
        }

        String roomName = msg.path("room").asText("");
        String pinTry = msg.path("pin").asText("");

        if (!MessageValidator.isValidRoom(roomName)) {
            deny(ctx, "room");
            return;
        }
        if (!MessageValidator.isValidPinFormat(pinTry) || !pinMatches(pinTry)) {
            registerPinFail(ip);
            deny(ctx, "pin");
            return;
        }
        pinFails.remove(ip);

        Room room;
        Room.Player p;
        synchronized (rooms) {
            room = rooms.get(roomName);
            if (room == null) {
                if (rooms.size() >= MAX_ROOMS) {
                    deny(ctx, "busy");
                    return;
                }
                room = new Room(roomName);
                rooms.put(roomName, room);
            }
            p = room.join(ctx);
        }

        if (p == null) {
            sendCtx(ctx, "{\"t\":\"full\"}");
            closeCtx(ctx, 1000, "Room full");
            return;
        }
        players.put(ctx.sessionId(), p);

        Room.Player other = room.other(p);
        ObjectNode welcome = JSON.createObjectNode();
        welcome.put("t", "welcome").put("slot", p.slot).put("room", roomName).put("peer", other != null);
        p.send(welcome.toString());
        if (other != null) {
            other.send("{\"t\":\"peer\"}");
        }

        log.info("{} joined room {} as {} (IP {})",
                p.isHost() ? "Host" : "Guest", roomName, p.isHost() ? "slot 0" : "slot 1", ip);
    }

    private boolean pinMatches(String pinTry) {
        return MessageDigest.isEqual(
                pin.getBytes(StandardCharsets.UTF_8),
                pinTry.getBytes(StandardCharsets.UTF_8));
    }

    private boolean isLocked(String ip) {
        PinFails f = pinFails.get(ip);
        if (f == null) return false;
        synchronized (f) {
            return System.currentTimeMillis() < f.lockedUntil;
        }
    }

    private void registerPinFail(String ip) {
        PinFails f = pinFails.computeIfAbsent(ip, k -> new PinFails());
        synchronized (f) {
            f.count++;
            log.warn("Wrong PIN from {} (attempt {}/{})", ip, f.count, MAX_PIN_FAILS);
            if (f.count >= MAX_PIN_FAILS) {
                f.count = 0;
                f.lockedUntil = System.currentTimeMillis() + LOCK_MILLIS;
                log.warn("IP {} is blocked for {} seconds", ip, LOCK_MILLIS / 1000);
            }
        }
    }

    private void deny(WsContext ctx, String reason) {
        sendCtx(ctx, "{\"t\":\"denied\",\"reason\":\"" + reason + "\"}");
        closeCtx(ctx, 1008, "Access denied");
    }

    private void onClose(WsCloseContext ctx) {
        cleanup(ctx);
    }

    private void onError(WsErrorContext ctx) {
        log.debug("WebSocket error: {}", ctx.error() == null ? "?" : ctx.error().getMessage());
        cleanup(ctx);
    }

    private void cleanup(WsContext ctx) {
        Room.Player p = players.remove(ctx.sessionId());
        if (p == null) return;

        Room.Player other;
        synchronized (rooms) {
            other = p.room.other(p);
            p.room.leave(p);
            if (p.room.isEmpty()) {
                rooms.remove(p.room.name());
            }
        }

        if (other != null) {
            if (p.isHost()) {
                other.close(1000, "The host left the game");
            } else {
                other.send("{\"t\":\"left\",\"slot\":" + p.slot + "}");
            }
        }
        log.info("{} left room {}", p.isHost() ? "Host" : "Guest", p.room.name());
    }


    private void strike(Room.Player p, String why) {
        p.invalidCount++;
        if (p.invalidCount == 1 || p.invalidCount % 10 == 0) {
            log.warn("Slot {} in room {}: {} ({} warnings)", p.slot, p.room.name(), why, p.invalidCount);
        }
        if (p.invalidCount >= MAX_INVALID) {
            log.warn("Slot {} in room {} disconnected: too many invalid messages", p.slot, p.room.name());
            p.close(1008, "Too many invalid messages");
        }
    }

    private static String remoteIp(WsContext ctx) {
        SocketAddress addr = ctx.session.getRemoteAddress();
        if (addr instanceof InetSocketAddress inet && inet.getAddress() != null) {
            return inet.getAddress().getHostAddress();
        }
        return String.valueOf(addr);
    }

    private static void sendCtx(WsContext ctx, String text) {
        try {
            ctx.send(text);
        } catch (Exception ignored) { }
    }

    private static void closeCtx(WsContext ctx, int code, String reason) {
        try {
            ctx.closeSession(code, reason);
        } catch (Exception ignored) { }
    }
}