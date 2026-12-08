# Dark Legends

A two-player cooperative horror game inspired by Romanian folklore, played in the browser by two people on two computers connected to the same Wi-Fi network. A small Java server (Javalin) hosts the game and relays messages between the players over WebSockets.

The game is a storybook with four chapters:

| Chapter | Legend | Goal |
|---|---|---|
| I | Muma Pădurii, the Forest Mother | Cross the forest to the chapel while strigoi and a pricolici chase you |
| II | The Iele | Cross the glade to the well without looking at the dancing Iele |
| III | The Strigoi | Collect 3 candles to open the graveyard gate |
| IV | The Fortress on the Mountain | Weaken the Vampire Voivode with garlic, then open the windows to let in the dawn |

## Requirements

- Java 21
- Maven (IntelliJ IDEA includes it)
- Two computers on the same local network, each with a modern browser

## Running the server

**From IntelliJ:** open the project folder, let Maven load the dependencies, then right-click `Main.java` and choose **Run 'Main.main()'**.

**From the command line:**

```
mvn package
java -jar target/legends-server.jar
```

The server listens on port `8080` by default. To use another port, pass it as an argument:

```
java -jar target/legends-server.jar 8081
```

On startup the console shows the addresses the other player can use and a 6-digit PIN, and the game opens in the host's browser:

```
==============================================================
   DARK LEGENDS - the server has started
==============================================================
   On this computer:   http://localhost:8080
   Your friend opens one of these addresses:
        http://192.168.0.105:8080

   PIN:  202572
==============================================================
```

A new PIN is generated every time the server starts.

## Playing together

1. **Host** (the computer running the server): click **Open the online gate**. The PIN is filled in automatically on this computer.
2. **Guest**: open the address shown in the console (for example `http://192.168.0.105:8080`), enter the PIN, keep the same room code (`ROOM-1` by default), and click **Open the online gate**.
3. **Host**: click **Discover the legends of Romanian folklore**. The book opens on both computers.

The first player to join a room becomes the host, so the computer running the server should connect first. If the guest leaves, the host keeps playing and a bot takes over the second character. If the host leaves, the guest is disconnected.

**Controls (online):** arrows or W A S D to move, Shift or Space for the chapter's action (throw garlic, close your eyes, open a window).

**Local mode:** without connecting, both players can share one keyboard. Player 1 uses the arrows and Right Shift or `/`, Player 2 uses W A S D and Left Shift or Space. If Player 2 is idle, a bot plays for them.

### Finding the right address

The console may list several addresses, because virtual network adapters (VirtualBox, VMware, Docker, WSL, Hyper-V, VPNs) get addresses too. Only the Wi-Fi one works:

- Run `ipconfig` and look for **Wireless LAN adapter Wi-Fi → IPv4 Address**.
- The correct address shares its first three numbers with the other player's address.
- Addresses ending in `.1` (such as `192.168.56.1`) usually belong to virtual adapters.

### Troubleshooting

| Problem | Fix |
|---|---|
| The guest's browser cannot load the page | Allow Java through Windows Firewall on **private networks** (the prompt appears on the first run) |
| It works at home but not at the university | Public and campus Wi-Fi networks often isolate devices from each other. Use a phone hotspot that both computers join |
| "Wrong PIN" | Check the PIN in the server console. It changes every time the server restarts |
| "Too many wrong attempts" | Your IP is blocked for one minute after 5 wrong PINs |
| "Cannot start the server on port 8080" | The server is already running, or another program uses the port. Close it or start on another port |

## Architecture

```
 Browser (host)  ──WebSocket /ws──▶  Java server  ◀──WebSocket /ws──  Browser (guest)
  runs the game                     validates and                    sends its input,
  simulation                        relays messages                  draws the snapshots
```

The game uses a **host-authoritative** model:

- The **host's browser** runs the whole simulation (enemies, collisions, chapter logic) and sends a snapshot of the game state about 33 times per second.
- The **guest's browser** sends only its own position and actions about 30 times per second, and draws the world from the snapshots it receives, interpolating between them for smooth movement.
- The **server** does not simulate the game. It manages rooms, checks every message, and forwards it to the other player.

The server also serves the game page itself, so both players load it from the same address.

### Protocol

All messages are JSON objects with a `t` (type) field.

| Type | Direction | Sent by | Purpose |
|---|---|---|---|
| `join` | client → server | both | Join a room: `{room, pin}` |
| `welcome` | server → client | server | Assigned slot (0 = host, 1 = guest) and whether the other player is present |
| `peer` / `left` | server → client | server | The other player joined or left |
| `full` / `denied` | server → client | server | Room full, or access refused (`pin`, `locked`, `room`, `busy`) |
| `ping` / `pong` | both ways | both / server | Latency measurement, every 2 seconds |
| `cfg` | relayed | both | The player's own character (name, type, colors) |
| `pos` | relayed | guest only | Guest position and facing direction |
| `ev` | relayed | guest only | Guest action (`act`, `enter`) |
| `ctl` | relayed | host only | Book and chapter commands (`open`, `flip`, `start`, `afterwin`, `tobook`, `home`) |
| `snap` | relayed | host only | Full game state snapshot |

### Project structure

```
src/main/java/ro/legends/
  Main.java              starts the server, PIN, Origin check, /api/info, console banner
  GameSocket.java        WebSocket logic: join, PIN lockout, relaying, disconnects
  Room.java              a room with two slots (host and guest)
  MessageValidator.java  checks and rebuilds every incoming message
  RateLimiter.java       token-bucket limit on messages per second
src/main/resources/public/
  index.html             the game (HTML, CSS and JavaScript in one file)
```

## Security

The server treats every client as untrusted. These measures keep strangers on the same network out and stop a modified client from breaking the game or the server.

1. **Room PIN.** A random 6-digit PIN is generated with `SecureRandom` at startup and is required to join. PINs are compared in constant time (`MessageDigest.isEqual`), so response timing reveals nothing about the correct PIN.
2. **Brute-force lockout.** After 5 wrong PINs, the IP address is blocked for 60 seconds. At that rate, guessing one PIN out of a million takes about 70 days on average.
3. **Roles enforced by the server.** Only the host may send `snap` and `ctl`, and only the guest may send `pos` and `ev`. Each player may change only their own character. A guest cannot start chapters or rewrite the game state, even with a modified client.
4. **Message validation.** Only known message types are accepted. Every field is checked for type and range (positions inside the 640×360 world, color indexes inside the palette, names of at most 10 characters without control characters). For the small message types, the server builds a fresh message from the validated fields instead of forwarding the original text, so any extra fields are dropped.
5. **Size limits.** Text messages are capped at 64 KB and binary messages at 1 KB.
6. **Rate limiting.** Each connection may send about 80 messages per second on average, with bursts of up to 160 (token bucket). Extra messages are dropped, and a client that sends 20 invalid messages is disconnected.
7. **Origin check.** WebSocket connections are accepted only from pages served by this server, which blocks Cross-Site WebSocket Hijacking: another website open in a player's browser cannot connect to the game.
8. **PIN visible only on the host.** `/api/info` returns the PIN only to requests from the server's own computer (loopback). Other devices on the network must be told the PIN.
9. **Client-side checks.** The browser also validates incoming character data, copying only known fields within valid ranges. Player names are inserted as escaped text, never as HTML.
10. **Resource limits and headers.** At most 20 rooms of 2 players each. Idle connections are closed after 20 seconds. Pages are served with `X-Content-Type-Options`, `X-Frame-Options` and `Referrer-Policy` headers.

### Known limitations

- **No encryption (HTTP and WS, not HTTPS and WSS).** Someone capturing traffic on the same Wi-Fi network could read the messages, including the PIN. This is an accepted trade-off for a game on a trusted local network. Adding TLS (for example with a `mkcert` certificate) would remove it.
- **Snapshots are checked only structurally.** The `snap` message is large and complex, so the server verifies its basic shape and size and forwards it as is. The host is the authority of the game anyway.
- **One PIN per server run.** All rooms on the same server share the PIN.
- **Local network only.** Do not expose the server to the internet (for example with port forwarding).

## The "IoT" sliders

The panel under the game simulates the sensors the book "feels":

- **The light in your room:** a larger lantern radius, and faster-opening windows in chapter IV.
- **Heartbeat:** faster enemies, faster Iele and a flickering lantern.
- **The fog between worlds** and **Whispers lost in the fog:** in local mode, simulated latency and packet loss show what the other player sees under bad network conditions.

The host's slider values are sent to the guest inside the snapshots, so both players play with the same values.

## Credits

The creatures and places come from Romanian folklore and history: Muma Pădurii, the Iele, strigoi, pricolici, Vlad Țepeș and the Poenari fortress. The Vampire Voivode is a fictional character. Fonts: Cinzel Decorative and IM Fell English, from Google Fonts.
