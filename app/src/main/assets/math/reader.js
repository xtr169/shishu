(() => {
    'use strict';
    const content = document.getElementById('content');
    const entries = Array.from(content.querySelectorAll('.formula .tex'), source => ({
        box: source.parentElement, tex: source.textContent
    }));
    const edition = Number(document.body.dataset.edition);
    const nodeLimit = 4096, widthLimit = 32768, heightLimit = 8192;
    let generation = edition, wave = 0, timer, animation, physicalWidth, physicalFont, userMoved = false;

    function element(tag, className, text) {
        const result = document.createElement(tag);
        result.className = className;
        if (text !== undefined) result.textContent = text;
        return result;
    }

    function unavailable(entry, reason, retryable) {
        entry.box.textContent = '';
        entry.box.classList.remove('wide');
        entry.box.dataset.state = 'unavailable';
        entry.box.appendChild(element('span', 'notice', `${reason}（${entry.box.dataset.raw}）`));
        entry.math = null;
        entry.retryable = retryable;
        if (retryable) {
            const retry = element('button', 'retry', '本地重排');
            retry.onclick = () => layout(edition, generation, physicalWidth, physicalFont, anchor());
            entry.box.appendChild(retry);
        }
    }

    function typeset(entry) {
        const math = element('span', 'math');
        if (!window.katex) { unavailable(entry, '本地排版资源未就绪', true); return; }
        try {
            katex.render(entry.tex, math, { displayMode: entry.box.classList.contains('display'),
                throwOnError: true, trust: false, strict: 'warn', maxExpand: 512 });
        } catch (error) {
            const budget = String(error.message).includes('expansions');
            unavailable(entry, budget ? '公式超过展开预算' : '公式语法无法排版', false);
            return;
        }
        const walker = document.createTreeWalker(math, NodeFilter.SHOW_ALL);
        let nodes = 0;
        while (walker.nextNode()) {
            if (++nodes > nodeLimit) { unavailable(entry, '公式超过节点预算', false); return; }
        }
        entry.box.textContent = '';
        const track = element('span', 'track'), sheet = element('span', 'sheet');
        const edge = element('button', 'edge', '到式尾');
        edge.hidden = true;
        edge.onclick = () => { track.scrollLeft = atEnd() ? 0 : track.scrollWidth; updateEdge(); };
        function atEnd() { return track.scrollLeft + track.clientWidth >= track.scrollWidth - 1; }
        function updateEdge() { edge.textContent = atEnd() ? '回到式首' : '到式尾'; }
        track.addEventListener('scroll', updateEdge, { passive: true });
        sheet.appendChild(math); track.appendChild(sheet); entry.box.appendChild(track); entry.box.appendChild(edge);
        Object.assign(entry, { math, track, sheet, edge });
    }

    function ink(math) {
        const base = math.getBoundingClientRect();
        let left = base.left, right = base.right, top = base.top, bottom = base.bottom;
        const fonts = new Set(), glyph = document.createRange();
        function visit(node, clip) {
            let rect;
            if (node.nodeType === Node.TEXT_NODE) {
                glyph.selectNodeContents(node); rect = glyph.getBoundingClientRect();
            } else if (node.nodeType === Node.ELEMENT_NODE) rect = node.getBoundingClientRect();
            else return;
            const x1 = Math.max(clip.left, rect.left), x2 = Math.min(clip.right, rect.right);
            const y1 = Math.max(clip.top, rect.top), y2 = Math.min(clip.bottom, rect.bottom);
            if (x2 >= x1 && y2 >= y1) {
                left = Math.min(left, x1); right = Math.max(right, x2);
                top = Math.min(top, y1); bottom = Math.max(bottom, y2);
            }
            if (node.nodeType === Node.TEXT_NODE) {
                const style = getComputedStyle(node.parentElement);
                fonts.add(`${style.fontStyle} ${style.fontWeight} ${style.fontSize} ${style.fontFamily}`);
                return;
            }
            if (node.namespaceURI === 'http://www.w3.org/2000/svg') return;
            const style = getComputedStyle(node);
            const childClip = {
                left: style.overflowX === 'visible' ? clip.left : x1, right: style.overflowX === 'visible' ? clip.right : x2,
                top: style.overflowY === 'visible' ? clip.top : y1, bottom: style.overflowY === 'visible' ? clip.bottom : y2
            };
            for (const child of node.childNodes) visit(child, childClip);
        }
        visit(math.querySelector('.katex-html'), { left: -Infinity, right: Infinity, top: -Infinity, bottom: Infinity });
        return { width: right - left, height: bottom - top, fonts,
            inset: [base.top - top, right - base.right, bottom - base.bottom, base.left - left] };
    }

    function measure(entry, available) {
        const bounds = ink(entry.math);
        if (bounds.width > widthLimit || bounds.height > heightLimit) {
            unavailable(entry, bounds.width > widthLimit ? '公式超过排版宽度预算' : '公式超过排版高度预算', true);
            return;
        }
        const padding = bounds.inset.map(value => Math.ceil(value) + 2);
        const signature = [bounds.width, bounds.height, ...padding, available].join('/');
        entry.sheet.style.padding = padding.map(value => `${value}px`).join(' ');
        const wide = bounds.width + 4 > available;
        entry.box.classList.toggle('wide', wide); entry.edge.hidden = !wide;
        const loaded = document.fonts && [...bounds.fonts].every(font => document.fonts.check(font));
        if (loaded && signature === entry.last) entry.box.dataset.state = 'verified';
        entry.last = loaded ? signature : null;
    }

    function charRect(node, index) {
        const text = node.firstChild;
        const range = document.createRange();
        const start = Math.max(0, Math.min(index, text.length - 1));
        range.setStart(text, start); range.setEnd(text, start + 1);
        return range.getBoundingClientRect();
    }

    function anchor() {
        for (const node of content.children) {
            if (node.getBoundingClientRect().bottom <= 0) continue;
            const start = Number(node.dataset.start);
            if (!node.classList.contains('plain') || node.getBoundingClientRect().top >= 0) return start;
            let low = 0, high = node.firstChild.length - 1;
            while (low < high) {
                const middle = (low + high) >>> 1;
                if (charRect(node, middle).bottom <= 0) low = middle + 1; else high = middle;
            }
            return start + low;
        }
        return content.lastElementChild ? Number(content.lastElementChild.dataset.end) - 1 : 0;
    }

    function restore(offset) {
        if (!content.firstElementChild || offset <= Number(content.firstElementChild.dataset.start)) { window.scrollTo(0, 0); return; }
        for (const node of content.children) {
            if (Number(node.dataset.end) <= offset) continue;
            const rect = node.classList.contains('plain') ? charRect(node, offset - Number(node.dataset.start)) : node.getBoundingClientRect();
            window.scrollBy(0, Math.floor(rect.top) - 2); break;
        }
    }

    function layout(expected, ticket, width, font, offset) {
        if (expected !== edition || ticket < generation || !(width > 0 && font > 0)) return false;
        generation = ticket; physicalWidth = width; physicalFont = font;
        const current = ++wave;
        clearTimeout(timer); cancelAnimationFrame(animation);
        document.body.style.fontSize = `${font * window.innerWidth / width}px`;
        document.body.dataset.state = 'measuring'; userMoved = false;
        for (const entry of entries) {
            if (!entry.math && entry.retryable !== false) typeset(entry);
            if (entry.math) { entry.last = null; entry.box.dataset.state = 'measuring'; }
        }
        function settle() {
            if (current !== wave) return;
            clearTimeout(timer); cancelAnimationFrame(animation);
            if (!userMoved) restore(offset);
            document.body.dataset.state = 'settled';
        }
        function step() {
            if (current !== wave) return;
            const style = getComputedStyle(content);
            const available = content.clientWidth - parseFloat(style.paddingLeft) - parseFloat(style.paddingRight);
            for (const entry of entries) if (entry.box.dataset.state === 'measuring') measure(entry, available);
            if (entries.some(entry => entry.box.dataset.state === 'measuring')) animation = requestAnimationFrame(step);
            else settle();
        }
        timer = setTimeout(() => {
            if (current !== wave) return;
            for (const entry of entries) if (entry.box.dataset.state === 'measuring') unavailable(entry, '排版未核验', true);
            settle();
        }, 2000);
        animation = requestAnimationFrame(step);
        return true;
    }

    window.readerLayout = layout;
    window.readerOffset = ticket => ticket === generation && document.body.dataset.state === 'settled' ? anchor() : -1;
    const body = document.body.dataset;
    layout(edition, generation, Number(body.width), Number(body.font), Number(body.anchor));
    for (const event of ['wheel', 'touchstart', 'pointerdown', 'keydown']) {
        window.addEventListener(event, () => { userMoved = true; }, { passive: true });
    }
    window.addEventListener('resize', () => layout(edition, generation, physicalWidth, physicalFont, anchor()));
    window.addEventListener('pagehide', () => { wave++; clearTimeout(timer); cancelAnimationFrame(animation); });
})();
