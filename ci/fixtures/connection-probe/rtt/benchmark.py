"""Controlled TCP_INFO / Minecraft PLAY Keep-Alive paired measurement on Velocity."""
import argparse
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
import contextlib
import hashlib
import json
from pathlib import Path
import re
import secrets
import statistics
import subprocess
import time

HERE = Path(__file__).resolve().parent
THRESHOLDS = (15, 25, 40, 60, 80)
SAMPLE = re.compile(r'RTT_SAMPLE (rtb[a-z]{2}\d{4}) (\d+) (\d+) (\d+) (\d+)')
LEGACY = re.compile(r'Connection probe (rtb[a-z]{2}\d{4}): peerMSS=\d+ \([^)]+\) '
                    r'tcpRTT=([\d.]+)ms minPing=(\d+)ms gap=(-?\d+)ms pings=(\d+)(.*)')


def case(label, client=0, edge=0, *, relay=False, jitter=0, reply=0, every=1):
    return dict(label=label, tcp_terminated=relay, client_egress_ms=client, relay_to_server_ms=edge,
                client_egress_jitter_ms=jitter, client_reply_delay_ms=reply, delay_every_nth_reply=every)


CASES = {
    'dn': case('direct near'),
    'df': case('direct 60', 60),
    'dl': case('direct 120', 120),
    'dj': case('direct 60 with jitter', 60, jitter=20),
    'di': case('direct 60 with intermittent client lag', 60, reply=65, every=3),
    'ds': case('direct 60 with sustained client lag', 60, reply=55),
    'pa': case('relay 15 + 0', 15, relay=True),
    'pb': case('relay 30 + 30', 30, 30, relay=True),
    'pc': case('relay 0 + 60', 0, 60, relay=True),
    'pd': case('relay 60 + 0', 60, relay=True),
    'pe': case('relay 100 + 20', 100, 20, relay=True),
}


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def action(*args, timeout=120):
    process = subprocess.run(args, text=True, capture_output=True, timeout=timeout)
    if process.returncode:
        raise RuntimeError(f'{args}: {process.stderr.strip()}\n{process.stdout.strip()}')
    return process.stdout.strip()


def docker(*args, **kwargs):
    return action('docker', *args, **kwargs)


def wait_until(check, seconds, error):
    stop = time.monotonic() + seconds
    while time.monotonic() < stop:
        if check():
            return
        time.sleep(0.5)
    raise RuntimeError(error)


def shape(container, delay, jitter=0, *, target=None):
    if not delay:
        return
    prefix = ('tc', 'qdisc', 'add', 'dev', 'eth0')
    if target:
        # On a relay, only outbound traffic to Velocity is the server-side leg.
        docker('exec', container, *prefix, 'root', 'handle', '1:', 'prio', 'bands', '3',
               'priomap', *(['0'] * 16))
        docker('exec', container, 'tc', 'filter', 'add', 'dev', 'eth0', 'protocol', 'ip',
               'parent', '1:', 'prio', '1', 'u32', 'match', 'ip', 'dst', target + '/32', 'flowid', '1:3')
        prefix += ('parent', '1:3', 'handle', '30:')
    else:
        prefix += ('root',)
    args = [f'{delay}ms', f'{jitter}ms'] if jitter else [f'{delay}ms']
    # No PRNG seed switch on iproute2 6.1. Round order is reproducible, jitter draws are intentionally not.
    docker('exec', container, *prefix, 'netem', 'delay', *args)


def compile_tap(velocity, out):
    classes = out / 'classes'
    classes.mkdir()
    action('javac', '--release', '21', '-proc:none', '-classpath', str(velocity), '-d', str(classes),
           str(HERE / 'RttWire.java'))
    jar = out / 'rtt-wire.jar'
    action('jar', '--create', '--file', str(jar), '--date=2026-11-22T00:00:00Z',
           '-C', str(classes), '.', '-C', str(HERE), 'velocity-plugin.json')
    return jar


def read_rows(log, clients):
    wire, legacy = defaultdict(list), {}
    for name, ka, tcp, var, retrans in SAMPLE.findall(log):
        wire[name].append(dict(keepalive_us=int(ka), tcp_rtt_us=int(tcp), tcp_rttvar_us=int(var),
                               total_retrans=int(retrans)))
    for name, tcp, ping, gap, n, marker in LEGACY.findall(log):
        if name in legacy:
            raise ValueError(f'duplicate legacy probe: {name}')
        legacy[name] = dict(tcp_rtt_ms=float(tcp), min_ping_ms=int(ping), gap_ms=int(gap),
                            timer_reads=int(n), flagged='proxy suspected' in marker)
    expected = {row['name'] for row in clients}
    if len(expected) != len(clients):
        raise ValueError('duplicate synthetic client name')
    if set(wire) != expected or set(legacy) != expected:
        raise ValueError(f'probe coverage mismatch: paired missing {sorted(expected - wire.keys())}, '
                         f'paired unexpected {sorted(wire.keys() - expected)}, '
                         f'legacy missing {sorted(expected - legacy.keys())}, '
                         f'legacy unexpected {sorted(legacy.keys() - expected)}')
    for client in sorted(clients, key=lambda r: r['name']):
        name = client['name']
        if client['outcome'] != 'ALLOW' or len(wire[name]) < 5:
            raise ValueError(f'incomplete session {name}: {client["outcome"]}, {len(wire[name])} matched pairs')
        pairs = wire[name]
        gaps = [(row['keepalive_us'] - row['tcp_rtt_us']) / 1000 for row in pairs]
        yield dict(name=name, scenario=name[3:5], outcome=client['outcome'], pairs=pairs, legacy=legacy[name],
                   keepalive_ms=statistics.median(row['keepalive_us'] for row in pairs) / 1000,
                   tcp_rtt_ms=statistics.median(row['tcp_rtt_us'] for row in pairs) / 1000,
                   gap_min_ms=min(gaps), gap_median_ms=statistics.median(gaps))


def summarize(rows, codes):
    summary = {}
    for code in codes:
        cohort = [r for r in rows if r['scenario'] == code]
        summary[code] = dict(sessions=len(cohort), pairs=sum(len(r['pairs']) for r in cohort),
                             legacy_flagged_40ms=sum(r['legacy']['flagged'] for r in cohort),
                             paired_min_flags={str(t): sum(r['gap_min_ms'] >= t for r in cohort) for t in THRESHOLDS},
                             paired_median_flags={str(t): sum(r['gap_median_ms'] >= t for r in cohort) for t in THRESHOLDS},
                             **{f: round(statistics.median(r[f] for r in cohort), 3)
                                for f in ('keepalive_ms', 'tcp_rtt_ms', 'gap_min_ms', 'gap_median_ms')})
    return summary


def run(args):
    image = docker('image', 'inspect', '--format', '{{.Id}}', args.image)
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=False)
    tap = compile_tap(args.velocity, out)
    run_key = 'cg-rtt-' + secrets.token_hex(5)
    server = run_key + '-server'
    codes = tuple(args.cases)
    mounts = ('-v', f'{HERE.parent}:/fixture:ro', '-v', f'{args.harness}:/bench:ro')
    print(f'{run_key}: {len(codes)} scenarios, {args.rounds} rounds, {args.sessions} sessions per cell', flush=True)

    with contextlib.ExitStack() as clean:
        docker('network', 'create', '--internal', run_key)
        clean.callback(docker, 'network', 'rm', run_key)

        def start(name, entry, *cmd, options=()):
            docker('run', '--detach', '--pull', 'never', '--name', name, '--network', run_key, *mounts,
                   *options, '--entrypoint', entry, image, *cmd)
            clean.callback(docker, 'rm', '-f', name)

        start(server, 'python3', '/fixture/server.py',
              options=('-v', f'{args.velocity}:/velocity.jar:ro', '-v', f'{args.plugin}:/plugin.jar:ro',
                       '-v', f'{tap}:/rtt-wire.jar:ro', '-e', 'KEEPALIVE_S=8', '-e', 'CG_LAB_PTR=false',
                       '-e', 'CG_LAB_JOURNAL=false', '-e', 'GAP_THRESHOLD_MS=40'))
        server_ip = docker('inspect', '-f', f'{{{{(index .NetworkSettings.Networks "{run_key}").IPAddress}}}}', server)
        targets, nets = {}, {}
        for code in codes:
            spec = CASES[code]
            client = run_key + '-client-' + code
            target = server
            if spec['tcp_terminated']:
                target = run_key + '-relay-' + code
                start(target, 'python3', '/fixture/relay.py', server, '25577', options=('--cap-add', 'NET_ADMIN'))
                shape(target, spec['relay_to_server_ms'], target=server_ip)
            start(client, 'sleep', 'infinity', options=('--cap-add', 'NET_ADMIN'))
            shape(client, spec['client_egress_ms'], spec['client_egress_jitter_ms'])
            targets[code] = (client, target)
        try:
            def ready():
                logs = docker('logs', server)
                return (any('Done (' in line and '[first start]' not in line for line in logs.splitlines())
                        and 'Experimental connection probe on (observe only' in logs and 'rtt-wire-lab' in logs)

            wait_until(ready, 70, 'Velocity, probe or lab observer did not start')
            runtime = docker('exec', server, 'sh', '-c', 'uname -smr && java -version 2>&1')
            for client, target in targets.values():
                nets[client] = docker('exec', client, 'tc', 'qdisc', 'show', 'dev', 'eth0')
                if target != server:
                    nets[target] = docker('exec', target, 'tc', 'qdisc', 'show', 'dev', 'eth0')
            clients = []
            with ThreadPoolExecutor(max_workers=len(codes)) as pool:
                for round_no in range(args.rounds):
                    def join(code):
                        client, target = targets[code]
                        spec = CASES[code]
                        names = [f'rtb{code}{round_no * 100 + i:04}' for i in range(args.sessions)]
                        return json.loads(docker('exec', client, 'python3', '/fixture/rtt/client.py', target, str(args.observe),
                                                 str(spec['client_reply_delay_ms']), str(spec['delay_every_nth_reply']),
                                                 *names, timeout=args.observe + 45))

                    for cohort in pool.map(join, codes):
                        clients.extend(cohort)
                    print(f'round {round_no + 1}/{args.rounds}: {len(clients)} sessions completed', flush=True)
        finally:
            (out / 'velocity.log').write_text(docker('logs', server) + '\n')

    rows = list(read_rows((out / 'velocity.log').read_text(), clients))
    report = dict(schema=1, source_plugin_commit=action('git', '-C', str(HERE), 'rev-parse', 'HEAD'),
                  digests=dict(velocity_sha256=digest(args.velocity), plugin_sha256=digest(args.plugin), lab_sha256=digest(tap),
                               mcclient_sha256=digest(args.harness / 'bench' / 'mcclient.py'), image_id=image),
                  runtime=runtime, rounds=args.rounds, sessions_per_cell=args.sessions, observe_s=args.observe,
                  backend_keepalive_interval_s=8, thresholds_ms=list(THRESHOLDS),
                  scenarios={code: CASES[code] for code in codes}, netem=nets)
    report.update(rows=rows, summary=summarize(rows, codes))
    (out / 'result.json').write_text(json.dumps(report, indent=2) + '\n')
    print(json.dumps(report['summary'], indent=2), flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('velocity', 'plugin', 'harness', 'out'):
        parser.add_argument(f'--{name}', required=True, type=lambda path: Path(path).resolve())
    parser.add_argument('--image', default='cg-intel-rtt:local')
    parser.add_argument('--rounds', type=int, default=3)
    parser.add_argument('--sessions', type=int, default=4, help='sessions per scenario per round')
    parser.add_argument('--observe', type=int, default=68)
    parser.add_argument('--cases', nargs='+', choices=CASES, default=list(CASES))
    args = parser.parse_args()
    if not (1 <= args.rounds <= 10 and 1 <= args.sessions <= 16 and 65 <= args.observe <= 150):
        parser.error('rounds must be 1–10, sessions 1–16, and observation time 65–150 seconds')
    if len(args.cases) != len(set(args.cases)):
        parser.error('scenarios must be distinct')
    run(args)
