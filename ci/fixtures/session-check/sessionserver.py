"""A stand-in for Mojang's session server: the client registers its join, Velocity and the probe ask hasJoined.

Each join is stored with the address it came from. A client may name another address (test hook "join_ip"), which
stands for a launcher on another network than the game connection. Names starting with "Once" are answered once only,
as if Mojang used a join up on the first hasJoined. Every request is printed as one JSON line.
"""
import json
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

joins, answered, lock = {}, set(), threading.Lock()


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, status, body=None):
        data = b'' if body is None else json.dumps(body).encode()
        self.send_response(status)
        if data:
            self.send_header('Content-Type', 'application/json')
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        with lock:
            joins[body['serverId']] = (body['name'], body['selectedProfile'], body.get('join_ip') or self.client_address[0])
        print(json.dumps({'join': body['name'], 'from': joins[body['serverId']][2]}), flush=True)
        self.reply(204)

    def do_GET(self):
        url = urlparse(self.path)
        q = {k: v[0] for k, v in parse_qs(url.query).items()}
        with lock:
            join = joins.get(q.get('serverId'))
            ok = join is not None and join[0] == q.get('username') and ('ip' not in q or q['ip'] == join[2])
            if ok and join[0].startswith('Once'):
                ok = q['serverId'] not in answered
                answered.add(q['serverId'])
        print(json.dumps({'hasJoined': q.get('username'), 'ip': q.get('ip'), 'agent': self.headers.get('User-Agent'),
                          'status': 200 if ok else 204}), flush=True)
        if ok:
            self.reply(200, {'id': join[1], 'name': join[0], 'properties': []})
        else:
            self.reply(204)


ThreadingHTTPServer(('127.0.0.1', int(sys.argv[1])), Handler).serve_forever()
