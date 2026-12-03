#!/usr/bin/env python3
"""The release list: source rules, immutability of published releases, rebuild and download checks, and signing."""
import copy
import datetime
import hashlib
import io
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parent))
import release_index as ri  # noqa: E402


def jar(version, padding=b''):
    data = io.BytesIO()
    with zipfile.ZipFile(data, 'w') as archive:
        archive.writestr('plugin.yml', "name: ConnectionGuard\nversion: '%s'\n" % version)
        archive.writestr('padding.bin', padding or hashlib.sha256(version.encode()).digest() * 64)
    return data.getvalue()


def entry(version, data, **extra):
    name = 'connection-guard-%s-all.jar' % version
    release = {
        'version': version, 'channel': 'stable' if '-' not in version else 'beta', 'published': '2026-12-01',
        'severity': 'normal', 'min_java': 8,
        'jar': {'name': name, 'size': len(data), 'sha256': hashlib.sha256(data).hexdigest(),
                'urls': ['https://github.com/%s/releases/download/%s/%s' % (ri.REPOSITORY, version, name)]},
        'notes': {'en': ['Note for '+version], 'de': ['Hinweis zu '+version]},
    }
    release.update(extra)
    return release


def keypair(directory, name):
    private = Path(directory)/(name+'.pem')
    subprocess.run(['openssl', 'genpkey', '-algorithm', 'EC', '-pkeyopt', 'ec_paramgen_curve:P-256', '-out', str(private)],
                   check=True, capture_output=True)
    public = subprocess.run(['openssl', 'pkey', '-in', str(private), '-pubout'], check=True, capture_output=True).stdout.decode()
    return private.read_text(), public


class Fixture:
    def __init__(self):
        self.jars = {v: jar(v) for v in ('0.6.2', '0.6.3', '0.7.0-beta.1')}
        self.source = {'schema': 1, 'releases': [entry(v, d) for v, d in self.jars.items()]}
        self.files = {r['jar']['urls'][0]: self.jars[r['version']] for r in self.source['releases']}

    def fetcher(self, url, limit, accept=None):
        if url not in self.files:
            raise ri.ListError('download failed: '+url)
        return self.files[url]


class SourceRules(unittest.TestCase):
    def setUp(self):
        self.fixture = Fixture()

    def rejected(self, change, phrase):
        source = copy.deepcopy(self.fixture.source)
        change(source)
        with self.assertRaises(ri.ListError) as caught:
            ri.validate(source, today=datetime.date(2026, 12, 10))
        self.assertIn(phrase, str(caught.exception))

    def test_the_committed_source_is_valid(self):
        versions = ri.validate(ri.load(ri.SOURCE))
        self.assertIn('0.6.2', versions)

    def test_a_valid_list_passes(self):
        self.assertEqual(['0.6.2', '0.6.3', '0.7.0-beta.1'], list(ri.validate(self.fixture.source, today=datetime.date(2026, 12, 10))))

    def test_text_that_would_print_badly_or_unfinished_is_rejected(self):
        for bad, phrase in (('§kRainbow', 'U+00A7'), ('line\nbreak', 'U+000A'), ('\u202eevil', 'U+202E'), ('\u2067isolate', 'U+2067'),
                            ('TODO: write me', 'placeholder'), (' padded', 'spaces'), ('x' * 201, '1 to 200')):
            self.rejected(lambda s, bad=bad: s['releases'][1]['notes'].__setitem__('en', [bad]), phrase)

    def test_structure_rules(self):
        self.rejected(lambda s: s['releases'].reverse(), 'oldest first')
        self.rejected(lambda s: s['releases'].append(copy.deepcopy(s['releases'][0])), 'listed twice')
        self.rejected(lambda s: s['releases'][1].__setitem__('channel', 'beta'), 'stable is for final releases')
        self.rejected(lambda s: s['releases'][2].__setitem__('channel', 'stable'), 'stable is for final releases')
        self.rejected(lambda s: s['releases'][1].__setitem__('severity', 'urgent'), 'severity')
        self.rejected(lambda s: s['releases'][1].__setitem__('published', '2027-01-01'), 'not in the future')
        self.rejected(lambda s: s['releases'][1].__setitem__('min_java', 7), 'min_java')
        self.rejected(lambda s: s['releases'][1].__setitem__('rollback_safe_to', '0.6.3'), 'older version')
        self.rejected(lambda s: s['releases'][1].__setitem__('notez', {}), 'unknown field notez')
        self.rejected(lambda s: s['releases'][1]['notes'].pop('en'), '"en"')
        self.rejected(lambda s: s['releases'][1]['notes'].__setitem__('en', ['a'] * 7), '1 to 6 lines')
        self.rejected(lambda s: s['releases'][1]['jar'].__setitem__('name', '../evil.jar'), 'jar.name')
        self.rejected(lambda s: s['releases'][1]['jar'].__setitem__('sha256', 'ABC'), 'hex')
        self.rejected(lambda s: s['releases'][1]['jar']['urls'].__setitem__(0, 'https://example.com/x.jar'), 'GitHub release asset')
        self.rejected(lambda s: s['releases'][1]['jar']['urls'].append('https://cdn.modrinth.com/data/OTHER123/versions/abcdefgh/connection-guard-0.6.3-all.jar'),
                      'only the GitHub asset')
        self.rejected(lambda s: s['releases'][1].__setitem__('config', [{'key': 'Bad Key', 'default': '1'}]), 'option path')

    def test_modrinth_file_of_this_project_is_allowed(self):
        source = copy.deepcopy(self.fixture.source)
        source['releases'][1]['jar']['urls'].append(
            'https://cdn.modrinth.com/data/%s/versions/AbCdEf12/connection-guard-0.6.3-all.jar' % ri.MODRINTH_PROJECT)
        ri.validate(source, today=datetime.date(2026, 12, 10))

    def test_withdrawal_names_a_usable_replacement(self):
        reason = {'en': 'Logins failed on Folia.'}
        self.rejected(lambda s: s['releases'][1].__setitem__('withdrawn', {'reason': reason, 'use': '0.6.9'}), 'another listed release')
        self.rejected(lambda s: s['releases'][1].__setitem__('withdrawn', {'reason': reason, 'use': '0.7.0-beta.1'}), 'replaced by a stable one')
        self.rejected(lambda s: s['releases'][1].__setitem__('withdrawn', {'use': '0.6.2'}), '"en"')
        source = copy.deepcopy(self.fixture.source)
        source['releases'][1]['withdrawn'] = {'reason': reason, 'use': '0.6.2'}
        ri.validate(source, today=datetime.date(2026, 12, 10))


class PublishedReleasesStay(unittest.TestCase):
    def setUp(self):
        self.fixture = Fixture()
        self.published = dict(copy.deepcopy(self.fixture.source), issued='2026-12-05T10:00:00Z')
        self.published['releases'] = self.published['releases'][:2]

    def test_new_versions_are_those_not_yet_published(self):
        self.assertEqual(['0.7.0-beta.1'], ri.new_versions(self.published, self.fixture.source))
        self.assertEqual(['0.6.2', '0.6.3', '0.7.0-beta.1'], ri.new_versions(None, self.fixture.source))

    def test_a_published_release_cannot_change_its_jar_or_disappear(self):
        changed = copy.deepcopy(self.fixture.source)
        changed['releases'][1]['jar']['sha256'] = '0' * 64
        with self.assertRaisesRegex(ri.ListError, 'publish a new version'):
            ri.unchanged(self.published, changed)
        removed = copy.deepcopy(self.fixture.source)
        del removed['releases'][0]
        with self.assertRaisesRegex(ri.ListError, 'withdrawn instead'):
            ri.unchanged(self.published, removed)
        redated = copy.deepcopy(self.fixture.source)
        redated['releases'][0]['published'] = '2026-12-02'
        with self.assertRaisesRegex(ri.ListError, 'cannot change'):
            ri.unchanged(self.published, redated)

    def test_notes_severity_withdrawal_and_mirrors_may_change(self):
        changed = copy.deepcopy(self.fixture.source)
        changed['releases'][1]['severity'] = 'security'
        changed['releases'][1]['notes']['en'] = ['Also fixes a crash.']
        changed['releases'][1]['jar']['urls'].append('https://cdn.modrinth.com/data/%s/versions/AbCdEf12/x.jar' % ri.MODRINTH_PROJECT)
        changed['releases'][0]['withdrawn'] = {'reason': {'en': 'Broken.'}, 'use': '0.6.3'}
        ri.unchanged(self.published, changed)


class Signing(unittest.TestCase):
    def setUp(self):
        self.fixture = Fixture()
        self.temp = tempfile.TemporaryDirectory(prefix='cg-release-index-test-')
        self.dir = Path(self.temp.name)
        self.private, self.public = keypair(self.dir, 'current')
        self.rebuilt = self.dir/'rebuilt'
        self.rebuilt.mkdir()
        for version, data in self.fixture.jars.items():
            (self.rebuilt/('connection-guard-%s-all.jar' % version)).write_bytes(data)

    def tearDown(self):
        self.temp.cleanup()

    def build(self, published=None, keys=None, now=datetime.datetime(2026, 12, 10, 12, 0, 0, tzinfo=datetime.timezone.utc)):
        return ri.build(self.fixture.source, published, self.rebuilt, self.dir/'out', self.private, keys or [self.public],
                        fetcher=self.fixture.fetcher, github_api=False, now=now)

    def test_the_list_is_signed_verifiably_and_stamped(self):
        fresh, key, issued = self.build()
        self.assertEqual((['0.6.2', '0.6.3', '0.7.0-beta.1'], 0, '2026-12-10T12:00:00Z'), (fresh, key, issued))
        data = (self.dir/'out'/'releases.json').read_bytes()
        signature = (self.dir/'out'/'releases.json.sig').read_text()
        self.assertEqual(0, ri.verified_by(data, signature, [self.public]))
        self.assertIsNone(ri.verified_by(data.replace(b'0.6.3', b'0.6.4'), signature, [self.public]))
        listed = json.loads(data)
        self.assertEqual(['schema', 'issued', 'releases'], list(listed))
        ri.validate(listed, published=True)

    def test_the_second_pinned_key_also_verifies(self):
        _, other = keypair(self.dir, 'other')
        self.assertEqual(1, self.build(keys=[other, self.public])[1])

    def test_a_key_that_is_not_pinned_signs_nothing(self):
        _, other = keypair(self.dir, 'other')
        with self.assertRaisesRegex(ri.ListError, 'does not match a key pinned'):
            self.build(keys=[other])
        self.assertFalse((self.dir/'out'/'releases.json').exists())

    def test_issued_moves_forward(self):
        published = dict(copy.deepcopy(self.fixture.source), issued='2026-12-11T00:00:00Z')
        with self.assertRaisesRegex(ri.ListError, 'clock is behind'):
            self.build(published=published)

    def test_a_release_that_was_not_rebuilt_identically_is_not_signed(self):
        (self.rebuilt/'connection-guard-0.7.0-beta.1-all.jar').write_bytes(jar('0.7.0-beta.1', b'different'))
        with self.assertRaisesRegex(ri.ListError, 'differs from the published one'):
            self.build()
        (self.rebuilt/'connection-guard-0.7.0-beta.1-all.jar').unlink()
        with self.assertRaisesRegex(ri.ListError, 'was not rebuilt'):
            self.build()
        published = dict(copy.deepcopy(self.fixture.source), issued='2026-12-05T10:00:00Z')
        self.build(published=published)  # only new releases are rebuilt

    def test_every_url_must_deliver_the_listed_jar(self):
        url = self.fixture.source['releases'][1]['jar']['urls'][0]
        self.fixture.files[url] = jar('0.6.3', b'tampered')
        with self.assertRaisesRegex(ri.ListError, 'not the listed JAR'):
            self.build()

    def test_a_jar_must_carry_its_own_version(self):
        data = jar('0.6.2')
        self.fixture.source['releases'][1]['jar'].update(size=len(data), sha256=hashlib.sha256(data).hexdigest())
        self.fixture.files[self.fixture.source['releases'][1]['jar']['urls'][0]] = data
        (self.rebuilt/'connection-guard-0.6.3-all.jar').write_bytes(data)
        with self.assertRaisesRegex(ri.ListError, 'does not carry version 0.6.3'):
            self.build()


if __name__ == '__main__':
    unittest.main(verbosity=1)
