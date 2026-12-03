#!/usr/bin/env python3
"""The signed release list behind update notices and /cg update.

release-index/releases.json is the reviewed source. The workflow release-index.yml (environment `release`, the owner
approves each run) rebuilds every new release from its tag, verifies every JAR against its URLs, refuses to change a
published release, adds `issued`, signs the list with RELEASE_SIGNING_KEY and publishes it to the branch
`release-index`. intel.connectionguard.net serves that branch as /releases.json and /releases.json.sig.

  check                         validate the source (no network; part of the normal build)
  add VERSION [--severity ...]  add a published GitHub release to the source, with placeholder notes to fill in
  new --published FILE          print the versions that FILE (the list now published) does not have yet
  build --published FILE --rebuilt DIR --out DIR
                                verify, sign with RELEASE_SIGNING_KEY from the environment and write the list
"""
import argparse
import base64
import datetime
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT/'release-index'/'releases.json'
KEYS = ROOT/'core'/'src'/'main'/'resources'/'connectionguard-release-keys.pem'
REPOSITORY = 'gerolndnr/connection-guard'
MODRINTH_PROJECT = 'Zaz0XyvF'
MAX_LIST = 262144           # ReleaseIndex.MAX_BYTES
MAX_JAR = 64*1024*1024      # UpdateDownloader.MAX_BYTES
VERSION = re.compile(r'([0-9]{1,4})\.([0-9]{1,4})\.([0-9]{1,4})(?:-(beta|rc)\.([0-9]{1,3}))?')
CHANNELS = ('stable', 'beta')
SEVERITIES = ('normal', 'recommended', 'security', 'critical')
LANGUAGE = re.compile(r'[a-z]{2}')
CONFIG_KEY = re.compile(r'[a-z0-9-]+(?:\.[a-z0-9-]+)*')
RELEASE_KEYS = {'version', 'channel', 'published', 'severity', 'min_java', 'jar', 'rollback_safe_to', 'withdrawn', 'notes', 'config'}
# Printed in consoles and chat: no colour codes, control, line-separator or bidirectional formatting characters.
FORBIDDEN = set(range(0x20)) | set(range(0x7f, 0xa0)) | {ord('§'), 0x200e, 0x200f, 0x2028, 0x2029} \
    | set(range(0x202a, 0x202f)) | set(range(0x2066, 0x206a))
PLACEHOLDER = 'TODO:'
USER_AGENT = 'connection-guard-release-index/1'


class ListError(ValueError):
    pass


def fail(where, problem):
    raise ListError(where+': '+problem)


def version_key(text):
    match = VERSION.fullmatch(text) if isinstance(text, str) else None
    if match is None:
        raise ListError('not a release version: '+repr(text))
    stage = {'beta': 1, 'rc': 2, None: 3}[match.group(4)]
    return int(match.group(1)), int(match.group(2)), int(match.group(3)), stage, int(match.group(5) or 0)


def text(value, limit, where):
    if not isinstance(value, str) or not value or len(value) > limit:
        fail(where, 'must be text of 1 to %d characters' % limit)
    if value != value.strip():
        fail(where, 'has leading or trailing spaces')
    bad = [c for c in value if ord(c) in FORBIDDEN]
    if bad:
        fail(where, 'contains a character that must not be printed: U+%04X' % ord(bad[0]))
    if value.startswith(PLACEHOLDER):
        fail(where, 'still holds the placeholder; write the text')
    return value


def languages(value, limit, where, lines=False):
    if not isinstance(value, dict) or 'en' not in value:
        fail(where, 'needs at least an "en" entry')
    for language, entry in value.items():
        if not LANGUAGE.fullmatch(language):
            fail(where, 'language codes are two lower-case letters, not '+repr(language))
        if lines:
            if not isinstance(entry, list) or not 1 <= len(entry) <= 6:
                fail(where+'.'+language, 'needs 1 to 6 lines')
            for number, line in enumerate(entry):
                text(line, 200, '%s.%s[%d]' % (where, language, number))
        else:
            text(entry, limit, where+'.'+language)


def validate(index, published=False, today=None):
    """Checks a list against what every Connection Guard with the updater accepts, plus the source rules."""
    allowed = {'schema', 'releases'} | ({'issued'} if published else set())
    if not isinstance(index, dict) or set(index) - allowed or index.get('schema') != 1:
        fail('list', 'needs exactly "schema": 1 and "releases"'+(' and "issued"' if published else ''))
    if published:
        try:
            datetime.datetime.strptime(index.get('issued', ''), '%Y-%m-%dT%H:%M:%SZ')
        except (TypeError, ValueError):
            fail('list.issued', 'must be UTC time like 2026-12-10T12:00:00Z')
    releases = index.get('releases')
    if not isinstance(releases, list) or len(releases) > 500:
        fail('list.releases', 'must be a list of at most 500 releases')
    today = today or datetime.datetime.now(datetime.timezone.utc).date()
    versions = {}
    previous = None
    for position, release in enumerate(releases):
        where = 'releases[%d]' % position
        if not isinstance(release, dict):
            fail(where, 'must be an object')
        unknown = set(release) - RELEASE_KEYS
        if unknown:
            fail(where, 'unknown field '+sorted(unknown)[0])
        version = release.get('version')
        key = version_key(version)
        where = 'release '+version
        if version in versions:
            fail(where, 'is listed twice')
        if previous is not None and key <= previous:
            fail(where, 'must come after the releases before it (oldest first)')
        previous = key
        versions[version] = release
        channel = release.get('channel')
        if channel not in CHANNELS:
            fail(where+'.channel', 'must be stable or beta')
        if (channel == 'stable') != (key[3] == 3):
            fail(where+'.channel', 'stable is for final releases, beta for -beta.N and -rc.N')
        try:
            day = datetime.date.fromisoformat(release.get('published', ''))
        except (TypeError, ValueError):
            fail(where+'.published', 'must be a date like 2026-12-10')
        if not re.fullmatch(r'20[0-9]{2}-[01][0-9]-[0-3][0-9]', release['published']) or day > today + datetime.timedelta(days=1):
            fail(where+'.published', 'must be a real date, not in the future')
        if release.get('severity') not in SEVERITIES:
            fail(where+'.severity', 'must be one of '+', '.join(SEVERITIES))
        min_java = release.get('min_java')
        if type(min_java) is not int or not 8 <= min_java <= 99:
            fail(where+'.min_java', 'must be a whole number from 8 to 99')
        jar = release.get('jar')
        if not isinstance(jar, dict) or set(jar) != {'name', 'size', 'sha256', 'urls'}:
            fail(where+'.jar', 'needs exactly name, size, sha256 and urls')
        name = 'connection-guard-'+version+'-all.jar'
        if jar['name'] != name:
            fail(where+'.jar.name', 'must be '+name)
        if type(jar['size']) is not int or not 1024 <= jar['size'] <= MAX_JAR:
            fail(where+'.jar.size', 'must be the size in bytes')
        if not isinstance(jar['sha256'], str) or not re.fullmatch(r'[0-9a-f]{64}', jar['sha256']):
            fail(where+'.jar.sha256', 'must be 64 lower-case hex digits')
        urls = jar['urls']
        if not isinstance(urls, list) or not 1 <= len(urls) <= 4 or len(set(urls)) != len(urls):
            fail(where+'.jar.urls', 'needs 1 to 4 different URLs')
        github = 'https://github.com/%s/releases/download/%s/%s' % (REPOSITORY, version, name)
        if urls[0] != github:
            fail(where+'.jar.urls', 'must start with the GitHub release asset '+github)
        modrinth = re.compile(r'https://cdn\.modrinth\.com/data/%s/versions/[A-Za-z0-9]{8}/%s' % (MODRINTH_PROJECT, re.escape(name)))
        for url in urls[1:]:
            if not modrinth.fullmatch(text(url, 400, where+'.jar.urls')):
                fail(where+'.jar.urls', 'only the GitHub asset and the Modrinth file of this project are allowed: '+url)
        if 'rollback_safe_to' in release and version_key(release['rollback_safe_to']) >= key:
            fail(where+'.rollback_safe_to', 'must be an older version')
        languages(release.get('notes'), 200, where+'.notes', lines=True)
        config = release.get('config', [])
        if not isinstance(config, list) or len(config) > 12:
            fail(where+'.config', 'must be a list of at most 12 options')
        for number, change in enumerate(config):
            spot = '%s.config[%d]' % (where, number)
            if not isinstance(change, dict) or set(change) - {'key', 'default', 'note'} or 'key' not in change or 'default' not in change:
                fail(spot, 'needs key and default, and may have note')
            if not CONFIG_KEY.fullmatch(text(change['key'], 120, spot+'.key')):
                fail(spot+'.key', 'must be a dotted lower-case option path')
            text(change['default'], 60, spot+'.default')
            if 'note' in change:
                languages(change['note'], 200, spot+'.note')
    for version, release in versions.items():
        withdrawn = release.get('withdrawn')
        if withdrawn is None:
            continue
        where = 'release '+version+'.withdrawn'
        if not isinstance(withdrawn, dict) or set(withdrawn) - {'reason', 'use'}:
            fail(where, 'needs reason and may have use')
        languages(withdrawn.get('reason'), 240, where+'.reason')
        if 'use' in withdrawn:
            use = versions.get(withdrawn['use'])
            if use is None or use is release or 'withdrawn' in use:
                fail(where+'.use', 'must name another listed release that is not withdrawn')
            if release['channel'] == 'stable' and use['channel'] != 'stable':
                fail(where+'.use', 'a stable release is replaced by a stable one')
    if len(render(dict(index, issued='2026-01-01T00:00:00Z'))) > MAX_LIST:
        fail('list', 'is larger than the %d bytes a server accepts' % MAX_LIST)
    return versions


def render(index):
    ordered = {'schema': index['schema']}
    if 'issued' in index:
        ordered['issued'] = index['issued']
    ordered['releases'] = index['releases']
    return (json.dumps(ordered, ensure_ascii=False, indent=2)+'\n').encode('utf-8')


def load(path):
    try:
        return json.loads(Path(path).read_text(encoding='utf-8'))
    except (OSError, ValueError) as problem:
        raise ListError('%s cannot be read as JSON: %s' % (path, problem)) from None


def load_published(path):
    """The list now on the branch release-index; an empty file means nothing was published yet."""
    if path is None or not Path(path).is_file() or not Path(path).read_bytes().strip():
        return None
    published = load(path)
    validate(published, published=True)
    return published


def unchanged(published, source):
    """A published release keeps its version, channel, date and JAR forever; a bad one is withdrawn, not removed."""
    if published is None:
        return
    current = {release['version']: release for release in source['releases']}
    for old in published['releases']:
        new = current.get(old['version'])
        where = 'release '+old['version']
        if new is None:
            fail(where, 'was published and cannot be removed; mark it withdrawn instead')
        for field in ('channel', 'published'):
            if new[field] != old[field]:
                fail(where+'.'+field, 'was published as %r and cannot change' % old[field])
        for field in ('name', 'size', 'sha256'):
            if new['jar'][field] != old['jar'][field]:
                fail(where+'.jar.'+field, 'was published and cannot change; publish a new version instead')


def new_versions(published, source):
    known = set() if published is None else {release['version'] for release in published['releases']}
    return [release['version'] for release in source['releases'] if release['version'] not in known]


def fetch(url, limit, accept=None):
    if not url.startswith('https://'):
        raise ListError('refusing a non-HTTPS URL: '+url)
    headers = {'User-Agent': USER_AGENT}
    if accept:
        headers['Accept'] = accept
    token = os.environ.get('GITHUB_TOKEN')
    if token and url.startswith('https://api.github.com/'):
        headers['Authorization'] = 'Bearer '+token
    request = urllib.request.Request(url, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            data = response.read(limit+1)
    except (urllib.error.URLError, OSError) as problem:
        raise ListError('download failed: %s (%s)' % (url, getattr(problem, 'reason', problem))) from None
    if len(data) > limit:
        raise ListError('larger than expected: '+url)
    return data


def plugin_version(data):
    """The version inside a Connection Guard JAR, from plugin.yml."""
    with tempfile.TemporaryFile() as handle:
        handle.write(data)
        handle.seek(0)
        try:
            with zipfile.ZipFile(handle) as jar:
                descriptor = jar.read('plugin.yml').decode('utf-8')
        except (zipfile.BadZipFile, KeyError):
            return None
    match = re.search(r"^version:\s*['\"]?([^'\"\s]+)", descriptor, re.MULTILINE)
    return match.group(1) if match else None


def verify_jars(source, fetcher=fetch, github_api=True):
    """Every URL must deliver exactly the listed bytes, and the JAR must say it is that version."""
    for release in source['releases']:
        jar, version = release['jar'], release['version']
        for url in jar['urls']:
            data = fetcher(url, MAX_JAR)
            if len(data) != jar['size'] or hashlib.sha256(data).hexdigest() != jar['sha256']:
                fail('release '+version, 'the file at %s is not the listed JAR (size or SHA-256 differs)' % url)
            if plugin_version(data) != version:
                fail('release '+version, 'the JAR at %s does not carry version %s in plugin.yml' % (url, version))
        if github_api:
            asset = github_asset(version, jar['name'], fetcher)
            if asset.get('size') != jar['size'] or asset.get('digest') not in (None, 'sha256:'+jar['sha256']):
                fail('release '+version, 'GitHub reports a different size or digest for '+jar['name'])


def github_asset(version, name, fetcher=fetch):
    release = json.loads(fetcher('https://api.github.com/repos/%s/releases/tags/%s' % (REPOSITORY, version), 1 << 20,
                                 accept='application/vnd.github+json'))
    if release.get('draft') or (release.get('prerelease') and VERSION.fullmatch(version).group(4) is None):
        fail('release '+version, 'is a draft or marked pre-release on GitHub')
    for asset in release.get('assets', []):
        if asset.get('name') == name:
            asset['published_at'] = release.get('published_at')
            return asset
    fail('release '+version, 'GitHub release has no asset '+name)


def verify_rebuilt(source, versions, rebuilt):
    """Each new release must be rebuilt from its tag to exactly the listed bytes before it is signed."""
    for version in versions:
        release = next(r for r in source['releases'] if r['version'] == version)
        path = Path(rebuilt)/release['jar']['name']
        if not path.is_file():
            fail('release '+version, 'was not rebuilt from its tag (%s missing)' % path)
        if hashlib.sha256(path.read_bytes()).hexdigest() != release['jar']['sha256']:
            fail('release '+version, 'the JAR rebuilt from tag %s differs from the published one; nothing was signed' % version)


def pinned_keys(path=KEYS):
    blocks = re.findall(r'-----BEGIN PUBLIC KEY-----[A-Za-z0-9+/=\s]+-----END PUBLIC KEY-----', Path(path).read_text())
    if not 1 <= len(blocks) <= 4:
        raise ListError('the pinned key file must hold 1 to 4 public keys')
    return [block+'\n' for block in blocks]


def openssl(*args, data=None):
    result = subprocess.run(['openssl', *args], input=data, capture_output=True, timeout=30)
    if result.returncode:
        raise ListError('openssl %s failed' % args[0])
    return result.stdout


def sign(data, private_pem):
    """ECDSA P-256 over SHA-256, base64 DER: what ReleaseTrust verifies. The key goes to openssl on stdin only."""
    with tempfile.TemporaryDirectory(prefix='cg-release-index-') as temp:
        listed = Path(temp)/'releases.json'
        listed.write_bytes(data)
        signature = openssl('dgst', '-sha256', '-sign', '/dev/stdin', str(listed), data=private_pem.encode('ascii'))
    return base64.b64encode(signature).decode('ascii')+'\n'


def verified_by(data, signature, keys):
    """Index of the pinned key that verifies the signature, or None."""
    with tempfile.TemporaryDirectory(prefix='cg-release-index-') as temp:
        listed, signed = Path(temp)/'releases.json', Path(temp)/'releases.json.der'
        listed.write_bytes(data)
        signed.write_bytes(base64.b64decode(signature))
        for number, key in enumerate(keys):
            public = Path(temp)/('key%d.pem' % number)
            public.write_text(key)
            result = subprocess.run(['openssl', 'dgst', '-sha256', '-verify', str(public), '-signature', str(signed), str(listed)],
                                    capture_output=True, timeout=30)
            if result.returncode == 0:
                return number
    return None


def build(source, published, rebuilt, out, private_pem, keys, fetcher=fetch, github_api=True, now=None):
    validate(source)
    unchanged(published, source)
    fresh = new_versions(published, source)
    verify_rebuilt(source, fresh, rebuilt)
    verify_jars(source, fetcher, github_api)
    now = (now or datetime.datetime.now(datetime.timezone.utc)).replace(microsecond=0)
    issued = now.strftime('%Y-%m-%dT%H:%M:%SZ')
    if published is not None and issued <= published['issued']:
        raise ListError('the clock is behind the published list (%s); servers would refuse this list' % published['issued'])
    index = dict(source, issued=issued)
    validate(index, published=True)
    data = render(index)
    signature = sign(data, private_pem)
    key = verified_by(data, signature, keys)
    if key is None:
        raise ListError('RELEASE_SIGNING_KEY does not match a key pinned in '+KEYS.name+'; nothing was written')
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    (out/'releases.json').write_bytes(data)
    (out/'releases.json.sig').write_text(signature)
    return fresh, key, issued


def add(source, version, severity, channel, min_java, fetcher=fetch):
    if any(release['version'] == version for release in source['releases']):
        raise ListError('release %s is already listed' % version)
    name = 'connection-guard-'+version+'-all.jar'
    asset = github_asset(version, name, fetcher)
    data = fetcher(asset['browser_download_url'], MAX_JAR)
    if plugin_version(data) != version:
        raise ListError('the GitHub asset does not carry version %s in plugin.yml' % version)
    urls = ['https://github.com/%s/releases/download/%s/%s' % (REPOSITORY, version, name)]
    try:
        sha512 = hashlib.sha512(data).hexdigest()
        found = json.loads(fetcher('https://api.modrinth.com/v2/version_file/%s?algorithm=sha512' % sha512, 1 << 20))
        if found.get('project_id') == MODRINTH_PROJECT:
            urls += [f['url'] for f in found.get('files', []) if f.get('hashes', {}).get('sha512') == sha512][:1]
    except (ListError, ValueError):
        print('Modrinth has no file with this content (or is unreachable); only the GitHub URL is listed.', file=sys.stderr)
    entry = {
        'version': version, 'channel': channel, 'published': (asset.get('published_at') or '')[:10], 'severity': severity,
        'min_java': min_java,
        'jar': {'name': name, 'size': len(data), 'sha256': hashlib.sha256(data).hexdigest(), 'urls': urls},
        'notes': {language: [PLACEHOLDER+' what changed for operators, one line each, at most six'] for language in ('en', 'de', 'es')},
    }
    source['releases'].append(entry)
    source['releases'].sort(key=lambda release: version_key(release['version']))
    return entry


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    parser.add_argument('--source', default=str(SOURCE))
    commands = parser.add_subparsers(dest='command', required=True)
    commands.add_parser('check')
    adding = commands.add_parser('add')
    adding.add_argument('version')
    adding.add_argument('--severity', choices=SEVERITIES, default='normal')
    adding.add_argument('--channel', choices=CHANNELS)
    adding.add_argument('--min-java', type=int, default=8)
    newer = commands.add_parser('new')
    newer.add_argument('--published', required=True)
    building = commands.add_parser('build')
    building.add_argument('--published', required=True)
    building.add_argument('--rebuilt', required=True)
    building.add_argument('--out', required=True)
    args = parser.parse_args(argv)
    try:
        source = load(args.source)
        if args.command == 'check':
            versions = validate(source)
            stable = [v for v, r in versions.items() if r['channel'] == 'stable' and 'withdrawn' not in r]
            print('release-index: %d releases, newest stable %s' % (len(versions), stable[-1] if stable else 'none'))
        elif args.command == 'add':
            channel = args.channel or ('stable' if version_key(args.version)[3] == 3 else 'beta')
            entry = add(source, args.version, args.severity, channel, args.min_java)
            Path(args.source).write_bytes(render(source))
            print('Added %s (%d bytes, sha256 %s). Write its notes in %s, then run check.'
                  % (args.version, entry['jar']['size'], entry['jar']['sha256'], args.source))
        elif args.command == 'new':
            validate(source)
            for version in new_versions(load_published(args.published), source):
                print(version)
        else:
            private_pem = os.environ.get('RELEASE_SIGNING_KEY', '')
            if 'PRIVATE KEY' not in private_pem:
                raise ListError('RELEASE_SIGNING_KEY is not set')
            fresh, key, issued = build(source, load_published(args.published), args.rebuilt, args.out, private_pem, pinned_keys())
            print('Signed the release list issued %s with pinned key %d; new: %s' % (issued, key + 1, ', '.join(fresh) or 'none'))
    except ListError as problem:
        print('release-index: '+str(problem), file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
