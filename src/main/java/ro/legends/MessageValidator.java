package ro.legends;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Set;
import java.util.regex.Pattern;

public class MessageValidator {
    public static final int HOST = 0;
    public static final int GUEST = 1;

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final double WORLD_W = 640, WORLD_H = 360;

    private static final Pattern ROOM_PATTERN = Pattern.compile("^[A-Z0-9-]{1,16}$");
    private static final Pattern PIN_PATTERN = Pattern.compile("^\\d{6}$");

    private static final Set<String> EV_ACTIONS = Set.of("act", "enter");
    private static final Set<String> CTL_ACTIONS = Set.of("open", "flip", "start", "afterwin", "tobook", "home");

    private MessageValidator() {}

    public static JsonNode parse(String raw) {
        try {
            JsonNode node = JSON.readTree(raw);
            if (node == null || !node.isObject() || !node.path("t").isTextual()) return null;
            return node;
        } catch (Exception e) {
            return null;
        }
    }

    public static String type(JsonNode msg) {
        return msg.path("t").asText();
    }

    public static boolean isValidRoom(String room) {
        return room != null && ROOM_PATTERN.matcher(room).matches();
    }

    public static boolean isValidPinFormat(String pin) {
        return pin != null && PIN_PATTERN.matcher(pin).matches();
    }

    public static String sanitizeForRelay(JsonNode msg, String raw, int senderSlot) {
        return switch (type(msg)) {
            case "cfg"  -> cfg(msg, senderSlot);
            case "pos"  -> senderSlot == GUEST ? pos(msg) : null;
            case "ev"   -> senderSlot == GUEST ? ev(msg) : null;
            case "ctl"  -> senderSlot == HOST ? ctl(msg) : null;
            case "snap" -> senderSlot == HOST ? snap(msg, raw) : null;
            default     -> null;
        };
    }

    private static String cfg(JsonNode msg, int senderSlot) {
        if (intIn(msg, "i", 0, 1) == null || msg.get("i").asInt() != senderSlot) return null;
        JsonNode c = msg.path("cfg");
        if (!c.isObject()) return null;

        String name = c.path("name").asText("");
        name = name.replaceAll("\\p{Cntrl}", "").trim(); // no control characters
        if (name.isEmpty() || name.length() > 10) return null;

        String tpl = c.path("tpl").asText("");
        if (!tpl.equals("G") && !tpl.equals("B")) return null;

        Integer hair = intIn(c, "hair", 0, 5), cloth = intIn(c, "cloth", 0, 5),
                acc = intIn(c, "acc", 0, 5), skin = intIn(c, "skin", 0, 3);
        if (hair == null || cloth == null || acc == null || skin == null) return null;

        ObjectNode clean = JSON.createObjectNode();
        clean.put("name", name).put("tpl", tpl)
                .put("hair", hair).put("cloth", cloth).put("acc", acc).put("skin", skin);

        ObjectNode out = JSON.createObjectNode();
        out.put("t", "cfg").put("i", senderSlot).set("cfg", clean);
        return out.toString();
    }

    private static String pos(JsonNode msg) {
        Double x = numIn(msg, "x", 0, WORLD_W), y = numIn(msg, "y", 0, WORLD_H);
        Double fx = numIn(msg, "fx", -1, 1), fy = numIn(msg, "fy", -1, 1);
        Integer f = intIn(msg, "f", -1, 1), a = intIn(msg, "a", 0, 1);
        if (x == null || y == null || fx == null || fy == null || f == null || a == null || f == 0) return null;

        ObjectNode out = JSON.createObjectNode();
        out.put("t", "pos").put("x", x).put("y", y).put("f", f)
                .put("fx", fx).put("fy", fy).put("a", a);
        return out.toString();
    }

    private static String ev(JsonNode msg) {
        String a = msg.path("a").asText("");
        if (!EV_ACTIONS.contains(a)) return null;
        ObjectNode out = JSON.createObjectNode();
        out.put("t", "ev").put("a", a);
        return out.toString();
    }

    private static String ctl(JsonNode msg) {
        String a = msg.path("a").asText("");
        if (!CTL_ACTIONS.contains(a)) return null;

        ObjectNode out = JSON.createObjectNode();
        out.put("t", "ctl").put("a", a);

        switch (a) {
            case "start" -> {
                Integer n = intIn(msg, "n", 1, 4);
                if (n == null) return null;
                out.put("n", n);
            }
            case "flip" -> {
                Integer dir = intIn(msg, "dir", -1, 1);
                if (dir == null || dir == 0) return null;
                out.put("dir", dir);
            }
            case "open" -> {
                if (msg.has("spread")) {
                    Integer s = intIn(msg, "spread", 0, 5);
                    if (s == null) return null;
                    out.put("spread", s);
                }
            }
            default -> { /* afterwin, tobook, home have no other parameters */ }
        }
        return out.toString();
    }

    private static String snap(JsonNode msg, String raw) {
        if (!msg.path("st").isTextual() || !msg.path("ps").isArray() || msg.path("ps").size() != 2) return null;
        return raw;
    }

    private static Double numIn(JsonNode node, String field, double min, double max) {
        JsonNode v = node.get(field);
        if (v == null || !v.isNumber()) return null;
        double d = v.asDouble();
        if (!Double.isFinite(d) || d < min || d > max) return null;
        return d;
    }

    private static Integer intIn(JsonNode node, String field, int min, int max) {
        JsonNode v = node.get(field);
        if (v == null || !v.isIntegralNumber()) return null;
        long l = v.asLong();
        if (l < min || l > max) return null;
        return (int) l;
    }
}
