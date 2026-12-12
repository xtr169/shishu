#!/usr/bin/env python3
"""Exercise production Kotlin HTML and bundled fonts in an isolated, loopback-only Chromium."""
import contextlib
import fcntl
import http.server
import json
import os
from pathlib import Path
import select
import shutil
import signal
import subprocess
import tempfile
import threading
import time
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[1]
FIXTURE = ROOT / 'core/build/tmp/long-reader-fixture'
ASSETS = ROOT / 'app/src/main/assets/math'
WORK = ROOT / '.orchestration/i12/only06/runs/06-reader/work'


def require(result, message):
    if not result:
        raise RuntimeError(message)


@contextlib.contextmanager
def serve(cases):
    files = {row['file']: FIXTURE / row['file'] for pages in cases.values() for row in pages}
    for name in ('reader.js', 'katex.min.js', 'reader.css', 'katex.min.css'):
        files[name] = ASSETS / name
    files.update({f'fonts/{font.name}': font for font in (ASSETS / 'fonts').glob('KaTeX_*.woff2')})
    fonts = set()

    class Handler(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            path = files.get(urlsplit(self.path).path[1:])
            if path is None:
                self.send_error(404)
                return
            if path.suffix == '.woff2':
                fonts.add(path.name)
            data = path.read_bytes()
            self.send_response(200)
            self.send_header('Content-Type', {'.js': 'text/javascript', '.css': 'text/css', '.woff2': 'font/woff2',
                                              '.html': 'text/html; charset=utf-8'}[path.suffix])
            self.send_header('Content-Length', str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def log_message(self, *args):
            pass

    with http.server.ThreadingHTTPServer(('127.0.0.1', 0), Handler) as server:
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            yield f'http://127.0.0.1:{server.server_port}/', fonts
        finally:
            server.shutdown()
            thread.join()


class DevTools:
    def __init__(self, writer, reader):
        self.writer, self.reader = writer, reader
        self.pending = b''
        self.serial = 0
        self.tab = None

    def call(self, method, **params):
        self.serial += 1
        message = dict(id=self.serial, method=method, params=params)
        if self.tab and not method.startswith(('Target.', 'Browser.')):
            message['sessionId'] = self.tab
        self.writer.write(json.dumps(message).encode() + b'\x00')
        self.writer.flush()
        deadline = time.monotonic() + 25
        while True:
            while b'\x00' not in self.pending:
                ready = select.select([self.reader], [], [], max(0, deadline - time.monotonic()))[0]
                require(ready, f'Chromium 未在时限内回应 {method}')
                data = os.read(self.reader.fileno(), 65536)
                require(data, f'Chromium 在 {method} 期间退出')
                self.pending += data
            raw, self.pending = self.pending.split(b'\x00', 1)
            reply = json.loads(raw)
            if reply.get('id') == self.serial:
                require('error' not in reply, f'{method}: {reply.get("error")}')
                return reply['result']

    def js(self, expression):
        reply = self.call('Runtime.evaluate', expression=expression, returnByValue=True, awaitPromise=True)
        if 'exceptionDetails' in reply:
            raise RuntimeError(reply['exceptionDetails'].get('exception', {}).get('description', 'DOM assertion failed'))
        return reply['result'].get('value')

    def viewport(self, width):
        self.call('Emulation.setDeviceMetricsOverride', width=width, height=480, deviceScaleFactor=2, mobile=True)

    def settled(self, url):
        deadline = time.monotonic() + 12
        while time.monotonic() < deadline:
            if self.js(f'location.href === {json.dumps(url)} && document.body?.dataset.state === "settled"'):
                return
            time.sleep(.05)
        raise RuntimeError('生产页未完成排版：' + url.rsplit('/', 1)[-1])


@contextlib.contextmanager
def browser(home, ipc):
    executable = shutil.which('chromium') or shutil.which('chromium-browser')
    require(executable, '未找到 Chromium，不能验证桌面 DOM')
    args = [executable, '--headless', '--remote-debugging-pipe', '--no-first-run', '--disable-sync', '--disable-gpu',
            '--disable-dev-shm-usage', '--disable-background-networking', '--disable-background-timer-throttling',
            '--disable-renderer-backgrounding', '--disable-backgrounding-occluded-windows', '--no-default-browser-check',
            '--disable-crash-reporter', '--disable-breakpad', '--proxy-server=http://127.0.0.1:9',
            '--proxy-bypass-list=127.0.0.1', '--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1', f'--user-data-dir={home}/profile']
    if os.getuid() == 0:
        args.append('--no-sandbox')
    args.append('about:blank')
    env = dict(PATH=os.defpath + ':/usr/local/bin', LANG='C.UTF-8', HOME=str(home), TMPDIR=ipc,
               XDG_CONFIG_HOME=str(home / 'config'), XDG_CACHE_HOME=str(home / 'cache'), XDG_RUNTIME_DIR=ipc)
    child_read, writer = os.pipe()
    reader, child_write = os.pipe()
    with os.fdopen(writer, 'wb') as outgoing, os.fdopen(reader, 'rb') as incoming, (home / 'chromium.stderr').open('wb') as stderr:
        inputs = [fcntl.fcntl(fd, fcntl.F_DUPFD_CLOEXEC, 10) for fd in (child_read, child_write)]
        try:
            actions = [(os.POSIX_SPAWN_DUP2, inputs[0], 3), (os.POSIX_SPAWN_DUP2, inputs[1], 4),
                       (os.POSIX_SPAWN_DUP2, stderr.fileno(), 2), (os.POSIX_SPAWN_OPEN, 1, os.devnull, os.O_WRONLY, 0)]
            pid = os.posix_spawn(executable, args, env, file_actions=actions, setpgroup=0)
        finally:
            for fd in [child_read, child_write, *inputs]:
                os.close(fd)
        dev = DevTools(outgoing, incoming)
        try:
            print('桌面引擎:', dev.call('Browser.getVersion')['product'], flush=True)
            target = dev.call('Target.createTarget', url='about:blank')['targetId']
            dev.tab = dev.call('Target.attachToTarget', targetId=target, flatten=True)['sessionId']
            dev.call('Page.enable'); dev.call('Page.bringToFront')
            yield dev
        finally:
            with contextlib.suppress(ProcessLookupError):
                os.killpg(pid, signal.SIGTERM)
            os.waitpid(pid, 0)


def verify(dev, cases, base):
    geometry = (ROOT / 'tools/reader_geometry.js').read_text()

    def open_page(name, index=0):
        row = cases[name][index]
        url = base + row['file']
        response = dev.call('Page.navigate', url=url)
        require(not response.get('errorText'), f'本机合成页加载失败：{response.get("errorText")}'); dev.settled(url)
        dev.js(geometry)
        return url

    dev.viewport(320)
    url = open_page('mixed')
    for width, font, change in [(320, 16, None), (320, 37, 'narrowLarge'), (720, 37, 'wideLarge'), (720, 16, 'wideNormal')]:
        if change:
            dev.viewport(width)
            require(dev.js(cases['mixed'][0][change]), '生产视口更新未被接收'); dev.settled(url)
        result = dev.js(f'probeMixed({width},{font})')
        print(f'{width}×480 CSS px，字号 {font}px：' + json.dumps(result, ensure_ascii=False), flush=True)
    require(not dev.js(cases['mixed'][0]['narrowLarge']), '旧字号回报不应覆盖新代')
    dev.js('probeUnstable()')
    print('单式持续变高：两秒未核验；相邻正常式仍排版，本地重排恢复。', flush=True)

    dev.viewport(320)
    for index, page in enumerate(cases['cross']):
        open_page('cross', index)
        dev.js(f'probeCross({index})')
        print(f'跨页 {index + 1}：源区间 [{page["start"]}, {page["end"]})，首/末边界可达。', flush=True)
    open_page('errors'); dev.js('probeErrors()')
    open_page('streaming'); dev.js('probeNotice("公式接收中", "流式首记")')
    open_page('final'); dev.js('probeTerminal()')
    open_page('oversized', 1); dev.js('probeNotice("公式超过单式排版长度", "原文第 1–9 页")')
    open_page('oversized', 2); dev.js('probeTerminal("巨式末记", 1)')
    print('语法、展开、节点、宽、高和源长预算逐式提示；流式闭合及巨式后末行可见。', flush=True)
    open_page('tower')
    print(f'高于视口的多行式 {dev.js("probeTower()")} CSS px：文档纵滚分别看全首行与最后一个分母。', flush=True)


def probe_fixture():
    cases = json.loads((FIXTURE / 'manifest.json').read_text())
    WORK.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='dom-', dir=WORK) as folder, \
            tempfile.TemporaryDirectory(dir=FIXTURE.parent) as ipc, serve(cases) as (base, fonts), browser(Path(folder), ipc) as dev:
        verify(dev, cases, base)
        require(len(fonts) >= 3, '未实际加载内置 KaTeX 字体')
    print(f'PASS：实际请求 {len(fonts)} 种内置字体。仅离线桌面 DOM，不代表 Android WebView 或触控。')


if __name__ == '__main__':
    subprocess.run([str(ROOT / 'tools/build.sh'), '--offline', ':core:longReaderFixture'], cwd=ROOT, check=True)
    probe_fixture()
