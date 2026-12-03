# Session check end to end

The connection probe's session check (`core/.../probe/SessionCheck.java`, wired in `velocity/.../ConnectionProbeListener.java`) asks Mojang's session server once more after Velocity has authenticated a player, this time with the player's address, and counts whether the join was registered from the same network as the game connection. This fixture runs it against a real Velocity in online mode, without Docker and without Mojang:

```
VELOCITY=/abs/velocity-3.5.1-615.jar PLUGIN=/abs/connection-guard-*-all.jar python3 run.py [workdir]
PREVENT=1 VELOCITY=... PLUGIN=... python3 run.py [workdir]
```

- `sessionserver.py` stands in for Mojang: the client registers its join, `hasJoined` answers with a profile when name, server hash and (if sent) address match. Velocity and the probe both read `-Dmojang.sessionserver`, so both ask it.
- `Client.java` (run as a source file, JDK 11+) logs in like a real client: handshake, login start, RSA-encrypted shared secret, join at the session server, AES/CFB8, login success.
- No backend runs, so every player is disconnected right after the login ("unable to connect to server lobby"); the probe still writes a journal line per player.

Expected, and the result on Velocity 3.5.1-615 and 3.4.0-566 (28 Nov 2026):

| Player | Join registered from | Velocity's request | Probe's requests | Journal |
|---|---|---|---|---|
| Match1 | 127.0.0.1 | 200 | with address: 200 | `match` |
| Mismatch1 | 198.51.100.7 (another network) | 200 | with address: 204, without: 200 | `mismatch` |
| OnceUsed | 127.0.0.1, answered once only | 200 | with address: 204, without: 204 | `unknown` |

With `PREVENT=1` (`prevent-client-proxy-connections = true`) Velocity sends the address itself: Mismatch1 is refused by Velocity, the other two are `enforced`, and the probe sends no request. Every login succeeded in all runs: the capture in front of Velocity's handler passes each packet on unchanged and removes itself.

Open questions only real data answers: whether Mojang answers a second `hasJoined` for the same join at all (if not, every result is `unknown`), and whether it compares exact addresses (as [WEB-6830](https://bugs.mojang.com/browse/WEB-6830) describes) or networks (as Paper's documentation of `prevent-proxy-connections` says).
