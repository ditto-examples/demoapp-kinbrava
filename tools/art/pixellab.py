"""Minimal client for PixelLab's hosted MCP server (https://api.pixellab.ai/mcp).

Token: $PIXELLAB_API_TOKEN, else the `pixellab` server in ~/.claude.json (added with
`claude mcp add pixellab ... -s user`). The token is never printed or written anywhere.
Trial accounts run one job at a time, so `pixen()` waits for a free slot.
"""
import base64, json, os, re, time, urllib.request

URL = 'https://api.pixellab.ai/mcp'


def _auth() -> str:
    token = os.environ.get('PIXELLAB_API_TOKEN')
    if token:
        return f'Bearer {token}'
    cfg = json.load(open(os.path.expanduser('~/.claude.json')))
    return cfg['mcpServers']['pixellab']['headers']['Authorization']


class PixelLab:
    def __init__(self):
        self.auth = _auth()
        self.sid = None
        self._post({'jsonrpc': '2.0', 'id': 1, 'method': 'initialize', 'params': {
            'protocolVersion': '2025-06-18', 'capabilities': {}, 'clientInfo': {'name': 'runeraid-art', 'version': '1'}}})
        self._post({'jsonrpc': '2.0', 'method': 'notifications/initialized'})

    def _post(self, payload):
        headers = {'Authorization': self.auth, 'Content-Type': 'application/json', 'Accept': 'application/json, text/event-stream'}
        if self.sid:
            headers['Mcp-Session-Id'] = self.sid
        req = urllib.request.Request(URL, data=json.dumps(payload).encode(), headers=headers)
        with urllib.request.urlopen(req, timeout=300) as r:
            body = r.read().decode()
            self.sid = r.headers.get('Mcp-Session-Id') or self.sid
        if 'data:' in body[:40]:
            body = '\n'.join(line[5:].strip() for line in body.splitlines() if line.startswith('data:'))
        return json.loads(body) if body.strip() else None

    def call(self, name, args):
        return self._post({'jsonrpc': '2.0', 'id': 2, 'method': 'tools/call', 'params': {'name': name, 'arguments': args}})['result']

    @staticmethod
    def text(result):
        return ' '.join(c.get('text', '') for c in result['content'] if c['type'] == 'text')

    def balance(self) -> str:
        return self.text(self.call('get_balance', {}))

    def wait_image(self, job, out, tries=90):
        for _ in range(tries):
            g = self.call('get_image', {'job_id': job})
            images = [c for c in g['content'] if c['type'] == 'image']
            if images:
                with open(out, 'wb') as f:
                    f.write(base64.b64decode(images[0]['data']))
                return True
            if 'fail' in self.text(g).lower():
                print('  failed:', self.text(g)[:200])
                return False
            time.sleep(5)
        return False

    def pixen(self, description, out, **kw) -> bool:
        """create_image_pixen (1 generation): submit, wait for the result, save the PNG."""
        args = {'description': description}
        args.update(kw)
        for _ in range(40):
            t = self.text(self.call('create_image_pixen', args))
            m = re.search(r'job_id: (\S+)', t)
            if m:
                self.last_job = m.group(1)
                return self.wait_image(m.group(1), out)
            if any(w in t.lower() for w in ('concurrent', 'busy', 'too many', 'slot')):
                time.sleep(8)
                continue
            print('  refused:', t[:200])
            return False
        return False
