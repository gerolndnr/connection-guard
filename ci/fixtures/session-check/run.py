"""Session check end to end, without Docker: Velocity in online mode against a stand-in session server, three logins.

  VELOCITY=/abs/velocity-3.5.1-615.jar PLUGIN=/abs/connection-guard-*-all.jar python3 run.py [workdir]

Velocity reads -Dmojang.sessionserver, and so does the probe, so both talk to sessionserver.py. Expected:
Match1 -> session "match"; Mismatch1 (joined from 198.51.100.7, connects from 127.0.0.1) -> "mismatch";
OnceUsed (the stand-in answers each join once) -> "unknown". Every login must still succeed.
With PREVENT=1, Velocity checks the address itself: Mismatch1 is refused by Velocity and the others are "enforced",
with no request from the probe.
"""
import glob
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import time

import yaml

HERE = os.path.dirname(os.path.abspath(__file__))
WORK = sys.argv[1] if len(sys.argv) > 1 else tempfile.mkdtemp(prefix='cg-session-')
SESSION_PORT, PROXY_PORT = 8099, 25577
PREVENT = os.environ.get('PREVENT') == '1'
JAVA = os.path.join(os.environ.get('JAVA_HOME', '/usr'), 'bin', 'java')
shutil.rmtree(WORK, ignore_errors=True)
os.makedirs(f'{WORK}/plugins/bStats')
shutil.copy(os.environ['VELOCITY'], f'{WORK}/velocity.jar')
shutil.copy(os.environ['PLUGIN'], f'{WORK}/plugins/connection-guard.jar')
open(f'{WORK}/plugins/bStats/config.txt', 'w').write(
    'enabled=false\nserver-uuid=00000000-0000-4000-8000-000000000000\nlog-errors=false\nlog-sent-data=false\nlog-response-status-text=false\n')
env = dict(os.environ, CONNECTIONGUARD_CLOUD='false')
session_url = f'http://127.0.0.1:{SESSION_PORT}'
session_log = open(f'{WORK}/sessionserver.log', 'w')
session = subprocess.Popen([sys.executable, f'{HERE}/sessionserver.py', str(SESSION_PORT)], stdout=session_log, stderr=subprocess.STDOUT)


def velocity(args, until):
    process = subprocess.Popen([JAVA, '-Xmx512M', *args, '-jar', 'velocity.jar'], cwd=WORK, env=env, stdin=subprocess.PIPE,
                               stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    lines, ready = [], threading.Event()

    def pump():
        for line in process.stdout:
            lines.append(line)
            if re.search(until, line):
                ready.set()
    threading.Thread(target=pump, daemon=True).start()
    if not ready.wait(120):
        process.kill()
        sys.exit('Velocity did not start:\n' + ''.join(lines[-40:]))
    return process, lines


first, _ = velocity([], r'Done \(')
first.stdin.write('shutdown\n'); first.stdin.flush(); first.wait(60)
toml = open(f'{WORK}/velocity.toml').read()
for pattern, value in {r'^bind = .*$': f'bind = "127.0.0.1:{PROXY_PORT}"', r'^online-mode = .*$': 'online-mode = true',
                       r'^force-key-authentication = .*$': 'force-key-authentication = false',
                       r'^prevent-client-proxy-connections = .*$': f'prevent-client-proxy-connections = {"true" if PREVENT else "false"}',
                       r'^player-info-forwarding-mode = .*$': 'player-info-forwarding-mode = "none"',
                       r'^login-ratelimit = .*$': 'login-ratelimit = 0'}.items():
    toml, count = re.subn(pattern, value, toml, flags=re.M)
    assert count == 1, pattern
toml = re.sub(r'(?ms)^\[servers\].*?(?=^\[forced-hosts\])', '[servers]\nlobby = "127.0.0.1:25566"\ntry = ["lobby"]\n\n', toml)
toml = re.sub(r'(?ms)^\[forced-hosts\].*?(?=^\[advanced\])', '[forced-hosts]\n\n', toml)
open(f'{WORK}/velocity.toml', 'w').write(toml)
config_path = next(p for p in glob.glob(f'{WORK}/plugins/*/config.yml'))
config = yaml.safe_load(open(config_path))
config.setdefault('lookup', {})['api-policy'] = 'LOCAL_ONLY'
config['experimental'] = {'connection-probe': {'enabled': True, 'journal': True, 'reverse-dns': False, 'session-check': True}}
yaml.safe_dump(config, open(config_path, 'w'), sort_keys=False)

proxy, log = velocity([f'-Dmojang.sessionserver={session_url}/session/minecraft/hasJoined'], r'Done \(')
outcomes = []
for name, join_ip in (('Match1', None), ('Mismatch1', '198.51.100.7'), ('OnceUsed', None)):
    result = subprocess.run([JAVA, f'{HERE}/Client.java', '127.0.0.1', str(PROXY_PORT), session_url, name] + ([join_ip] if join_ip else []),
                            capture_output=True, text=True, timeout=60)
    outcomes.append((result.stdout + result.stderr).strip())
time.sleep(4)
proxy.stdin.write('cg probe\n'); proxy.stdin.flush()
time.sleep(2)
proxy.stdin.write('shutdown\n'); proxy.stdin.flush()
proxy.wait(60)
session.kill()

journal = []
for path in sorted(glob.glob(f'{WORK}/plugins/*/experiments/connection-probe-*.jsonl')):
    journal += [json.loads(line) for line in open(path)]
report = {
    'clients': outcomes,
    'session_server': [json.loads(line) for line in open(f'{WORK}/sessionserver.log') if line.startswith('{')],
    'journal': [{'joined': j.get('joined'), 'session': j.get('session')} for j in journal],
    'probe': [line.strip() for line in log if 'Session check' in line or 'Connection probe' in line],
    # There is no backend, so each player is disconnected after the login with "unable to connect to server lobby".
    'errors': [line.strip() for line in log if re.search(r'ERROR|Exception', line)
               and not re.search(r'unable to connect to server lobby|Connection refused|ConnectException', line)],
}
print(json.dumps(report, indent=1))
sessions = sorted(j['session'] for j in report['journal'] if j['session'])
probe_requests = [e for e in report['session_server'] if 'ConnectionGuard' in (e.get('agent') or '')]
if PREVENT:
    ok = (['logged in' in o for o in outcomes] == [True, False, True] and sessions == ['enforced', 'enforced']
          and not probe_requests and not report['errors'])
else:
    ok = all('logged in' in o for o in outcomes) and sessions == ['match', 'mismatch', 'unknown'] and not report['errors']
print('PASS' if ok else 'FAIL')
sys.exit(0 if ok else 1)
