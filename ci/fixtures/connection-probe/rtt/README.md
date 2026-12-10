# Paired TCP_INFO / Minecraft Keep-Alive benchmark

This fixture runs Connection Guard draft #102 unmodified and compares its timer-based `getPing()` probe with a lab-only Velocity observer. The observer timestamps actual outbound and inbound protocol-774 PLAY Keep-Alive packets by packet ID and reads Linux `TCP_INFO` from that same front socket at the reply. It sends no packets of its own, changes no keep-alives, and affects no admission decision. The observer is not part of Connection Guard's plugin build.

## Reproduce

Use a Linux Docker engine with `sch_netem` (Docker Desktop's Linux VM also works), `javac`/`jar` from JDK 25 on the host, Python and the existing `mc-antivpn-bench` runtime image. Pin Velocity 3.5.1 build 615 and build the plugin with `./gradlew shadowJar` on JDK 21 (`b8998fd` for the unchanged draft plugin).

```sh
docker build -t cg-intel-rtt:local ci/fixtures/connection-probe/rtt
python3 ci/fixtures/connection-probe/rtt/benchmark.py \
  --velocity /absolute/velocity-3.5.1-615.jar \
  --plugin build/libs/connection-guard-0.6.2-SNAPSHOT-all.jar \
  --harness /absolute/mc-antivpn-bench/harness --out /absolute/new-result-dir
python3 -m unittest discover -s ci/fixtures/connection-probe/rtt
```

The driver creates only run-specific containers and one Docker `--internal` network, with no published ports. `NET_ADMIN` is limited to the namespaces used for traffic shaping, not the host. Everything is destroyed on exit. Cloud, DNS probe, journal and Intel/Tor refresh are off. The harness uses synthetic offline clients, not real players or external proxies. The relay is an ordinary bidirectional TCP byte forwarder with separate sockets, not a SOCKS service.

## Design

- Keep total network delay comparable at 60 ms across direct and three relay placements (client→relay / relay→Velocity: 0/60, 30/30, 60/0). Direct 0 and 120 ms and other relay delays provide additional controls. Netem adds delay to one egress per leg; values are **added RTT**, not symmetric per-direction delay.
- Direct connections include netem jitter and both intermittent and continuous delay before a client's Keep-Alive reply. TCP acknowledgements are not deliberately delayed by the application stall.
- Three rounds, four independent connections per cohort per round by default. Within a session, packet-level samples are repeated measures, not separate classification cases. Report medians by session, then cohort. Missing samples and non-ALLOW sessions fail the fixture instead of counting as negatives.
- Compare the existing 40 ms rule with minimum and median *paired* gaps (`Keep-Alive RTT − immediately sampled kernel SRTT`) and report a fixed 15/25/40/60/80 ms threshold grid. Kernel RTT is smoothed, not the RTT of an individual acknowledgement.

The absolute numbers depend on the lab setup. This tests the mechanism, not the real-world prevalence of proxies, VPNs or false positives. Linux epoll and this Velocity version only; not a Paper/Bungee, IPv6, transparent-NAT, VPN or real-player validation. The default results cannot validate a blocking or Intel classification threshold.

The comparison belongs on the public Minecraft edge, where the front TCP socket and Minecraft session are both visible, not on a backend behind Velocity. Client reply processing and RTT beyond the TCP peer both contribute to the same gap. Unsupported transport or missing matched replies must be marked unavailable, never treated as a negative match.

`result.json` includes the input JAR and image digests, the actual runtime, the selected scenarios, per-session measurements, retransmission counters, the original probe result and the threshold grid. `velocity.log` carries the original local log, not needed when analysing the numeric results. Use `--cases df ds pd pc --rounds 1 --sessions 1` for a quick four-scenario smoke run.
