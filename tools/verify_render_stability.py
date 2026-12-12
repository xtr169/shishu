#!/usr/bin/env python3
"""Round-trip real KaTeX viewport pixels through the production reader shelf, using synthetic data only."""
import base64
import contextlib
import hashlib
import http.server
import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
import threading
import time

from PIL import Image, ImageDraw
from verify_long_reader import ASSETS, ROOT, browser, require


@contextlib.contextmanager
def fixture_server():
    shell = '''<!doctype html><meta charset="utf-8"><style>*{box-sizing:border-box}body,figure{margin:0}main{position:relative;
    height:410px;overflow:auto;scrollbar-width:none}section{height:216px;margin-bottom:8px}article{font:16px/1.5 sans-serif}
    nav{padding:4px 0}button{font:inherit}figure,canvas,iframe{display:block;width:100%;height:148px;border:0}</style><main></main>'''
    files = {name: (ASSETS / name) for name in ('reader.js', 'reader.css', 'katex.min.js', 'katex.min.css')}
    files.update({f'fonts/{path.name}': path for path in (ASSETS / 'fonts').glob('KaTeX_*.woff2')})
    pages, hits = {}, []

    class Handler(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            name = self.path[1:]
            if name in files:
                data = files[name].read_bytes(); mime = {'.js': 'text/javascript', '.css': 'text/css', '.woff2': 'font/woff2'}[files[name].suffix]
            elif name in pages or name == 'list':
                data = (shell if name == 'list' else pages[name]).encode(); mime = 'text/html; charset=utf-8'
                if name != 'list': hits.append(name)
            else:
                self.send_error(404); return
            self.send_response(200); self.send_header('Content-Type', mime); self.send_header('Content-Length', str(len(data)))
            self.end_headers(); self.wfile.write(data)

        def log_message(self, *args):
            pass

    with http.server.ThreadingHTTPServer(('127.0.0.1', 0), Handler) as server:
        thread = threading.Thread(target=server.serve_forever, daemon=True); thread.start()
        try:
            yield f'http://127.0.0.1:{server.server_port}/', pages, hits
        finally:
            server.shutdown(); thread.join()


def verify(dev, address, pages, hits, driver):
    def command(op, **params):
        driver.stdin.write(json.dumps(dict(op=op, **params)) + '\n'); driver.stdin.flush()
        result = driver.stdout.readline(); require(result, 'JVM 合成读者提前退出'); return json.loads(result)

    def script(name, *args):
        return dev.js(f'{name}(' + ','.join(json.dumps(arg) for arg in args) + ')')

    def crop(geometry, ratio):
        clip = dict(x=geometry['x'], y=geometry['top'], width=geometry['w'], height=geometry['h'], scale=1)
        data = dev.call('Page.captureScreenshot', format='png', clip=clip, captureBeyondViewport=False)['data']
        image = Image.open(io.BytesIO(base64.b64decode(data))).convert('RGB')
        require(image.size == (clip['width'] * ratio, clip['height'] * ratio), '首呈裁图并非原像素尺寸')
        return data, hashlib.sha256(image.tobytes()).hexdigest(), image

    dev.call('Emulation.setDeviceMetricsOverride', width=420, height=480, deviceScaleFactor=1, mobile=False)
    dev.call('Page.navigate', url=address + 'list')
    for attempt in range(100):
        if dev.js('Boolean(document.querySelector("main"))'): break
        time.sleep(.02)
    dev.js((ROOT / 'tools/stability_viewport.js').read_text())
    remembers = {}; warm = cold = waves = 0; previous = None

    def visit(index, kind, slow=False, width=360, font=16, dark=0, variant=0, anchor=0, ratio=1):
        nonlocal warm, cold, waves, previous
        row = command('open', id=index, width=width, font=font, dark=dark, variant=variant, anchor=anchor, ratio=ratio)
        key = (index, width, font, dark, variant, anchor, ratio); prior_hits = len(hits)
        require(row['kind'] == kind, f'资料 {index} 应为 {kind} 而非 {row["kind"]}')
        if kind == 'pixels':
            warm += 1
            for count in ('loads', 'views', 'layouts', 'indices', 'captures', 'releases'):
                require(row[count] == previous[count], '热返回不应新增 ' + count)
            old, saved, bounds, box, glyph_digest = remembers[key]
            visible = script('install', index, width, font, row['background'], row['height'] / ratio, None, row['png'], slow, [coord // ratio for coord in box])
            require(crop(visible, ratio)[1] == glyph_digest, '首次进入视口的公式字形与冷排不相同')
            geometry = script('finishReturn')
            _, checksum, _ = crop(geometry, ratio)
            require(geometry['anchor'] == saved['anchor'] == [index, 11] and geometry['height'] == saved['height'] and geometry['top'] == saved['top'] and geometry['next'] == saved['next'], '返回挤走锚点或相邻行')
            require(checksum == old and (row['first'], row['end']) == bounds and not dev.js('!!document.querySelector("iframe")'), '返回首呈不是离开前那一幅')
            require(len(hits) == prior_hits, '热返回重新获取文档'); previous = row; return
        cold += 1; name = f'render-{cold}.html'; pages.clear(); pages[name] = row['html']
        geometry = script('install', index, width, font, row['background'], None, address + name, None, slow)
        deadline = time.monotonic() + 10; checked = None
        while time.monotonic() < deadline and not checked:
            checked = script('proof', row['edition'], row['ticket'], row['offset'], width * ratio, 148 * ratio)
            if not checked: time.sleep(.04)
        require(checked, '未得到本资料字体、源段及公式字形视口证明')
        proof = checked['proof']; waves += proof[0]
        require(('Z' if anchor else chr(65 + index)) in checked['glyphs'] and len(hits) == prior_hits + 1, '初次真实公式／文档获取不符')
        png, checksum, image = crop(geometry, ratio)
        require(image.size == (width * ratio, 148 * ratio), '不是完整的预览视口')
        if cold == 1:
            erased = image.copy(); left, top, right, bottom = proof[-1][-1]
            ImageDraw.Draw(erased).rectangle((left, top, right - 1, bottom - 1), fill='white')
            output = io.BytesIO(); erased.save(output, format='PNG')
            require(not command('capture', height=geometry['height'], proof=proof, png=base64.b64encode(output.getvalue()).decode())['accepted'], '抹去公式字形但保留标题的假图不应通过')
        result = command('capture', height=geometry['height'] * ratio, proof=proof, png=png); require(result['accepted'], '生产墨迹校验未通过')
        after = script('promote', result['png'], result['height'] / ratio); require(after == geometry and crop(after, ratio)[1] == checksum, '首次转为终态图改变像素、卡高或列表位置')
        if key in remembers: require(remembers[key][0] == checksum, '同一配置冷重载的像素与旧页不一致')
        box = [((value + (ratio - 1 if at > 1 else 0)) // ratio) * ratio for at, value in enumerate(proof[-1][-1])]
        glyph = image.crop(box); require(len(glyph.getcolors(glyph.width * glyph.height)) >= 2, '字形裁图没有墨迹')
        remembers[key] = (checksum, geometry, (proof[1], proof[2]), box, hashlib.sha256(glyph.tobytes()).hexdigest()); previous = result

    for index in range(5): visit(index, 'live')
    for index in (0, 3, 1, 2, 4, 0, 4, 2, 1, 0): visit(index, 'pixels', slow=index % 2 == 1)
    require(len({value[0] for value in remembers.values()}) == 5, '不同来源的五个真实视口不应相同')
    for index in range(5, 14): visit(index, 'live')
    require(previous['pictures'] == 8 and previous['bytes'] == 8 * 360 * 148 * 4, '小图应触发八张条数淘汰')
    visit(0, 'live'); visit(13, 'pixels'); visit(0, 'pixels')
    visit(0, 'live', width=300, font=22, dark=1); visit(0, 'live', width=300, font=22, dark=1, variant=1)
    visit(0, 'live', anchor=1); visit(1, 'live'); visit(0, 'pixels', anchor=1)
    command('reset'); visit(0, 'live', anchor=1)
    command('reset'); dev.call('Emulation.setDeviceMetricsOverride', width=420, height=480, deviceScaleFactor=4, mobile=False)
    for index in range(7): visit(index, 'live', width=400, ratio=4)
    require(previous['pictures'] == 6 and previous['bytes'] == 6 * 1600 * 592 * 4, '第七张应先触发字节淘汰，而非条数淘汰')
    visit(1, 'pixels', width=400, ratio=4); visit(0, 'live', width=400, ratio=4); visit(6, 'pixels', width=400, ratio=4)
    require(previous['indices'] == previous['views'] == previous['releases'] == previous['loads'] == previous['captures'] == len(hits) == cold, '冷热对照计数不闭合')
    print(f'PASS：{cold} 次冷取/建页/加载/真图接管，{warm} 次热回绑的四项增量均为零；'
          f'实际 HTML GET {len(hits)}，冷 DOM 排版波次 {waves}，显式重布局 {previous["layouts"]}。')
    print('5 个不同来源首呈逐 RGB 像素相等，整块高度', remembers[(0, 360, 16, 0, 0, 0, 1)][1]['height'],
          'CSS px；原首项内偏移 11px。1600×592 真实图在第七张触发字节淘汰，驻留', previous['bytes'],
          '字节；淘汰项多载一次、相邻热项不载。仅桌面 Chromium，不是 Android 合成帧或触控。')


def main():
    work = Path(os.environ.get('SHISHU_VERIFY_WORK', ROOT / '.orchestration/i12/only08/runs/08-stability/work')).resolve()
    work.mkdir(parents=True, exist_ok=True)
    subprocess.run([str(ROOT / 'tools/build.sh'), '--offline', ':core:renderStabilityClasspath'], cwd=ROOT, check=True)
    temp = ROOT / 'core/build/tmp'; classpath = (temp / 'render-stability-classpath.txt').read_text()
    with tempfile.TemporaryDirectory(prefix='stability-', dir=work) as home, tempfile.TemporaryDirectory(dir=temp) as ipc, \
            fixture_server() as (address, pages, hits), browser(Path(home), ipc) as dev, \
            subprocess.Popen(['java', '-Xmx128m', '-Djava.awt.headless=true', '-cp', classpath, 'cn.shishu.core.RenderStabilityProbe'],
                             cwd=home, env=dict(PATH=os.defpath, HOME=home, LANG='C.UTF-8'), stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as driver:
        try:
            verify(dev, address, pages, hits, driver)
        finally:
            driver.stdin.close()
        require(driver.wait() == 0, 'JVM 探针退出异常')


if __name__ == '__main__':
    main()
