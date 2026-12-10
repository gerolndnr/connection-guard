import unittest

from benchmark import read_rows, summarize


class BenchmarkParserTest(unittest.TestCase):
    name = 'rtbdf0000'
    legacy = (f'Connection probe {name}: peerMSS=1460 (standard) tcpRTT=54.0ms '
              'minPing=62ms gap=8ms pings=12\n')

    def events(self, gap_us):
        return '\n'.join(f'RTT_SAMPLE {self.name} {60000 + gap} 60000 300 0' for gap in gap_us) + '\n'

    def parse(self, log, outcome='ALLOW'):
        return list(read_rows(log, [{'name': self.name, 'outcome': outcome}]))

    def test_gaps_are_paired_before_session_aggregation(self):
        events = self.events([1000, 50000, 55000, 60000, 61000])
        rows = self.parse(events + self.legacy)
        result = summarize(rows, ['df'])['df']
        self.assertEqual(result['pairs'], 5)
        self.assertEqual(result['gap_min_ms'], 1)
        self.assertEqual(result['gap_median_ms'], 55)
        self.assertEqual(result['legacy_flagged_40ms'], 0)
        self.assertEqual(result['paired_min_flags']['40'], 0)
        self.assertEqual(result['paired_median_flags']['40'], 1)

    def test_missing_or_unjoined_sessions_are_not_negatives(self):
        with self.assertRaisesRegex(ValueError, 'coverage mismatch'):
            self.parse(self.legacy)
        with self.assertRaisesRegex(ValueError, 'incomplete session'):
            self.parse(self.events([1000] * 4) + self.legacy)
        with self.assertRaisesRegex(ValueError, 'incomplete session'):
            self.parse(self.events([1000] * 5) + self.legacy, 'DENY_PLAY')

    def test_duplicate_clients_are_rejected(self):
        with self.assertRaisesRegex(ValueError, 'duplicate synthetic'):
            list(read_rows('', [{'name': self.name}] * 2))


if __name__ == '__main__':
    unittest.main()
