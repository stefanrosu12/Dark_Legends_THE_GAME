package ro.legends;

import io.javalin.websocket.WsContext;


public final class Room {

    public static final class Player {
        final WsContext ctx;
        final int slot;
        final Room room;

        final RateLimiter limiter = new RateLimiter(160, 80);

        int invalidCount = 0;

        Player(WsContext ctx, int slot, Room room) {
            this.ctx = ctx;
            this.slot = slot;
            this.room = room;
        }

        boolean isHost() {
            return slot == MessageValidator.HOST;
        }

        void send(String text) {
            synchronized (this) {
                if (ctx.session.isOpen()) {
                    ctx.send(text);
                }
            }
        }

        void close(int code, String reason) {
            try {
                ctx.closeSession(code, reason);
            } catch (Exception ignored) {
            }
        }
    }

    private final String name;
    private final Player[] slots = new Player[2];

    public Room(String name) {
        this.name = name;
    }

    public String name() {
        return name;
    }

    public synchronized Player join(WsContext ctx) {
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] == null) {
                slots[i] = new Player(ctx, i, this);
                return slots[i];
            }
        }
        return null;
    }

    public synchronized Player other(Player p) {
        return slots[1 - p.slot];
    }

    public synchronized void leave(Player p) {
        if (slots[p.slot] == p) {
            slots[p.slot] = null;
        }
    }

    public synchronized boolean isEmpty() {
        return slots[0] == null && slots[1] == null;
    }
}