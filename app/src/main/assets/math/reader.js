(() => {
    'use strict';
    const content = document.getElementById('content');
    const entries = Array.from(content.querySelectorAll('.formula .tex'), source => ({
        box: source.parentElement, tex: source.textContent
    }));
    const edition = Number(document.body.dataset.edition);
    const nodeLimit = 4096, widthLimit = 32768, heightLimit = 8192;
    let generation = edition, wave = 0, timer, animation, physicalWidth, physicalFont, requestedOffset, userMoved = false;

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
        if (!window.katex || typeof katex.__renderToDomTree !== 'function' || !document.fonts ||
                !Array.from(document.fonts).some(face => face.family === 'KaTeX_Main')) {
            unavailable(entry, '本地排版资源未就绪', true); return;
        }
        try {
            const tree = katex.__renderToDomTree(entry.tex, { displayMode: entry.box.classList.contains('display'),
                throwOnError: true, trust: false, strict: 'warn', maxExpand: 512 });
            const stack = [tree];
            let count = 0;
            while (stack.length) {
                const node = stack.pop(), children = node.children || [];
                if (++count + stack.length + children.length > nodeLimit) {
                    unavailable(entry, '公式超过节点预算', false); return;
                }
                for (const child of children) stack.push(child);
            }
            math.appendChild(tree.toNode());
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
        let left = base.left, right = Math.max(base.right, base.left + math.scrollWidth), top = base.top;
        let bottom = Math.max(base.bottom, base.top + math.scrollHeight);
        const fonts = new Set(), glyph = document.createRange();
        function visit(node, clip) {
            let rect, style;
            const svg = node.namespaceURI === 'http://www.w3.org/2000/svg';
            if (node.nodeType === Node.TEXT_NODE) {
                if (!node.data.replace(/[\s\u200b]/g, '')) return;
                glyph.selectNodeContents(node); rect = glyph.getBoundingClientRect();
            } else if (node.nodeType === Node.ELEMENT_NODE) { rect = node.getBoundingClientRect(); style = getComputedStyle(node); }
            else return;
            const x1 = Math.max(clip.left, rect.left), x2 = Math.min(clip.right, rect.right);
            const y1 = Math.max(clip.top, rect.top), y2 = Math.min(clip.bottom, rect.bottom);
            const painted = !style || svg || style.backgroundColor !== 'rgba(0, 0, 0, 0)' ||
                [style.borderTopStyle, style.borderRightStyle, style.borderBottomStyle, style.borderLeftStyle].some(value => value !== 'none');
            if (painted && x2 > x1 && y2 > y1) {
                left = Math.min(left, x1); right = Math.max(right, x2);
                top = Math.min(top, y1); bottom = Math.max(bottom, y2);
            }
            if (node.nodeType === Node.TEXT_NODE) {
                const style = getComputedStyle(node.parentElement);
                fonts.add(`${style.fontStyle} ${style.fontWeight} ${style.fontSize} ${style.fontFamily}`);
                return;
            }
            if (svg) return;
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
        const padding = bounds.inset.map(value => Math.ceil(value) + 2);
        const signature = [bounds.width, bounds.height, ...padding, available].join('/');
        const loaded = [...bounds.fonts].every(font => document.fonts.check(font));
        const stable = loaded && signature === entry.last;
        entry.last = loaded ? signature : null;
        if (bounds.width > widthLimit || bounds.height > heightLimit) {
            if (stable) unavailable(entry, bounds.width > widthLimit ? '公式超过排版宽度预算' : '公式超过排版高度预算', true);
            return;
        }
        entry.sheet.style.padding = padding.map(value => `${value}px`).join(' ');
        const wide = entry.sheet.getBoundingClientRect().width > available;
        entry.box.classList.toggle('wide', wide); entry.edge.hidden = !wide;
        if (stable) entry.box.dataset.state = 'verified';
    }

    function charRect(node, index) {
        const text = node.firstChild;
        const range = document.createRange();
        let start = Math.max(0, Math.min(index, text.length - 1));
        const value = text.data.charCodeAt(start);
        if (value >= 0xdc00 && value <= 0xdfff && start > 0) start--;
        const units = text.data.codePointAt(start) > 0xffff ? 2 : 1;
        range.setStart(text, start); range.setEnd(text, start + units);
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
        generation = ticket; physicalWidth = width; physicalFont = font; requestedOffset = offset;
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
            for (const entry of entries) if (entry.box.dataset.state === 'measuring') {
                try { measure(entry, available); } catch (_) { unavailable(entry, '排版边界未核验', true); }
            }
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
    function ready(expected, ticket, offset) {
        return edition === expected && ticket === generation && requestedOffset === offset && !userMoved &&
            document.body.dataset.state === 'settled' && document.fonts?.status === 'loaded';
    }
    window.readerStill = (expected, ticket, offset, stamp, left, top) => ready(expected, ticket, offset) &&
        wave === stamp && scrollX === left && scrollY === top;
    window.readerPreview = (expected, ticket, offset, width, height) => {
        if (!ready(expected, ticket, offset) || width !== physicalWidth || !innerWidth || !innerHeight ||
                Math.abs(innerHeight - height * innerWidth / width) > 1.1) return null;
        const boxes = [], cut = (rect, clip) => ({ left: Math.max(0, rect.left, clip.left), top: Math.max(0, rect.top, clip.top),
            right: Math.min(innerWidth, rect.right, clip.right), bottom: Math.min(innerHeight, rect.bottom, clip.bottom) });
        function probe(node, low, high, clip) {
            const range = document.createRange();
            for (let at = low; at < high;) {
                const char = String.fromCodePoint(node.data.codePointAt(at));
                range.setStart(node, at); at += char.length; range.setEnd(node, at);
                if (!char.trim() || char === '\u200b') continue;
                const rect = cut(range.getBoundingClientRect(), clip);
                if (rect.right - rect.left < 1 || rect.bottom - rect.top < 1) continue;
                return [Math.floor(rect.left * width / innerWidth), Math.floor(rect.top * height / innerHeight),
                    Math.ceil(rect.right * width / innerWidth), Math.ceil(rect.bottom * height / innerHeight)];
            }
            return null;
        }
        const first = anchor(); let end = first;
        for (const node of content.children) {
            const bounds = node.getBoundingClientRect();
            if (bounds.bottom <= 0 || bounds.top >= innerHeight) continue;
            const start = Number(node.dataset.start), limit = Number(node.dataset.end);
            if (node.classList.contains('plain')) {
                let low = Math.max(0, first - start), high = limit - start;
                while (low < high) {
                    const middle = (low + high) >>> 1;
                    if (charRect(node, middle).top < innerHeight) low = middle + 1; else high = middle;
                }
                end = Math.max(end, start + low);
                if (!boxes.length) {
                    const box = probe(node.firstChild, Math.max(0, first - start), low, bounds);
                    if (box) boxes.push(box);
                }
            } else {
                if (node.dataset.state !== 'verified') return null;
                const track = node.querySelector('.track').getBoundingClientRect();
                if (track.bottom <= 0 || track.top >= innerHeight) continue;
                const walker = document.createTreeWalker(node.querySelector('.katex-html'), NodeFilter.SHOW_TEXT);
                let box;
                while (!box && walker.nextNode()) box = probe(walker.currentNode, 0, walker.currentNode.length, track);
                if (!box) return null;
                boxes.push(box); end = Math.max(end, limit);
            }
        }
        return boxes.length && offset >= first && offset < end ? [wave, first, end, scrollX, scrollY, boxes] : null;
    };
    const body = document.body.dataset;
    layout(edition, generation, Number(body.width), Number(body.font), Number(body.anchor));
    for (const event of ['wheel', 'touchstart', 'pointerdown', 'keydown']) {
        window.addEventListener(event, () => { userMoved = true; }, { passive: true });
    }
    window.addEventListener('resize', () => layout(edition, generation, physicalWidth, physicalFont,
        userMoved || body.full === 'true' && body.state === 'settled' ? anchor() : requestedOffset));
    window.addEventListener('pagehide', () => { wave++; clearTimeout(timer); cancelAnimationFrame(animation); });
})();
