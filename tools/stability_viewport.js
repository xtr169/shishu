(() => {
    const list = document.querySelector('main');
    for (let index = 0; index < 16; index++) list.appendChild(document.createElement('section'));
    let selected = -1;
    const cell = () => list.children[selected];
    const slot = () => cell().querySelector('figure');
    const tick = () => new Promise(resolve => requestAnimationFrame(resolve));
    function anchor() {
        const index = [...list.children].findIndex(row => row.getBoundingClientRect().bottom > 0);
        return [index, Math.round(-list.children[index].getBoundingClientRect().top)];
    }
    async function pixels(png) {
        const image = new Image(); image.src = 'data:image/png;base64,' + png; await image.decode();
        const canvas = document.createElement('canvas'); canvas.width = image.width; canvas.height = image.height;
        canvas.getContext('2d').drawImage(image, 0, 0); return canvas;
    }
    window.install = async (id, width, font, background, height, url, png, slow, ink) => {
        const output = png ? await pixels(png) : document.createElement('iframe');
        if (url) { output.setAttribute('scrolling', 'no'); output.src = url; }
        const previous = anchor(), previousScroll = list.scrollTop;
        if (selected !== -1) {
            const prior = cell(); prior.style.height = prior.offsetHeight + 'px'; prior.replaceChildren();
        }
        selected = id;
        const article = document.createElement('article'); article.style.width = width + 'px'; article.style.fontSize = font + 'px';
        if (height !== null) article.style.height = height + 'px';
        const label = document.createElement('header'); label.textContent = `分析消息 ${id} · 排版预览`;
        const controls = document.createElement('nav');
        for (const text of ['排版全文', '查看原文']) { const button = document.createElement('button'); button.textContent = text; controls.appendChild(button); }
        const frame = document.createElement('figure'); frame.style.backgroundColor = '#' + background.toString(16).padStart(6, '0');
        frame.appendChild(output); article.append(label, controls, frame); cell().replaceChildren(article); cell().style.height = 'auto';
        if (png && (String(anchor()) !== String(previous) || list.scrollTop !== previousScroll)) throw Error('回绑本身推移了当前列表锚点');
        const goal = cell().offsetTop + 11;
        if (!png) return window.finishReturn();
        function stripe() {
            const rect = slot().getBoundingClientRect();
            return {x: rect.left + ink[0], top: rect.top + ink[1], w: ink[2] - ink[0], h: ink[3] - ink[1]};
        }
        if (slow) while (Math.abs(list.scrollTop - goal) > 60) {
            list.scrollTop += 60 * Math.sign(goal - list.scrollTop); await tick();
            const seen = stripe(); if (seen.top >= 0 && seen.top + seen.h <= list.clientHeight) return seen;
        }
        list.scrollTop = goal; return stripe();
    };
    window.finishReturn = () => { list.scrollTop = cell().offsetTop + 11; return window.geometry(); };
    window.geometry = () => {
        const rect = slot().getBoundingClientRect(), next = cell().nextElementSibling.getBoundingClientRect();
        if (rect.top < 0 || rect.bottom > list.clientHeight) throw Error('合成视口未完整进入可视区');
        return {height: cell().offsetHeight, next: next.top, scroll: list.scrollTop, anchor: anchor(), top: rect.top, x: rect.left, w: rect.width, h: rect.height};
    };
    window.promote = async (png, height) => {
        const canvas = await pixels(png); cell().firstChild.style.height = height + 'px'; slot().replaceChildren(canvas); return window.geometry();
    };
    window.proof = (edition, ticket, anchor, width, height) => {
        const reader = slot().firstChild.contentWindow;
        const proof = reader.readerPreview?.(edition, ticket, anchor, width, height);
        if (!proof) return null;
        if (reader.readerPreview(edition, ticket - 1, anchor, width, height) || !reader.readerStill(edition, ticket, anchor, proof[0], proof[3], proof[4])) throw Error('陈旧票据或滚动锚点失配');
        const formula = [...reader.document.querySelectorAll('.formula[data-state="verified"] .katex-html')].find(math => {
            const rect = math.getBoundingClientRect(); return rect.top >= 0 && rect.bottom <= reader.innerHeight;
        });
        if (!formula || !formula.querySelector('svg')) throw Error('应见分式及根号而非 TeX 原串');
        return {proof, glyphs: formula.textContent};
    };
})();
