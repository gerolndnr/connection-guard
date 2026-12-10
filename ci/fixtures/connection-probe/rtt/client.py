"""Run synthetic 1.21.11 sessions, optionally slowing replies (not the TCP connection)."""
import argparse
import asyncio
import json
import os
import sys

sys.path.insert(0, os.environ.get('BENCH_HARNESS', '/bench'))
from bench import mcclient  # noqa: E402


async def run(host, observe, reply_ms, every, names):
    class LabConnection(mcclient.Connection):
        in_play = False
        keepalives = 0

        async def read_packet(self):
            packet, data = await super().read_packet()
            if packet == mcclient.PLAY_LOGIN:
                self.in_play = True
            if self.in_play and packet == mcclient.PLAY_KEEP_ALIVE and len(data) == 8:
                self.keepalives += 1
                if reply_ms and self.keepalives % every == 0:
                    await asyncio.sleep(reply_ms / 1000)
            return packet, data

    connection = mcclient.Connection
    mcclient.Connection = LabConnection
    try:
        rows = await asyncio.gather(*(mcclient.admit(25577, None, name, host=host, proxy=False,
                                      observe_s=observe, deadline_s=observe + 25) for name in names))
        print(json.dumps(rows))
    finally:
        mcclient.Connection = connection


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('host')
    p.add_argument('observe', type=float)
    p.add_argument('reply_ms', type=float)
    p.add_argument('every', type=int)
    p.add_argument('names', nargs='+')
    a = p.parse_args()
    asyncio.run(run(a.host, a.observe, a.reply_ms, a.every, a.names))
