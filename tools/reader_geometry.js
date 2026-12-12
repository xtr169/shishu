(() => {
    const all = selector => Array.from(document.querySelectorAll(selector));
    const check = (value, reason) => { if (!value) throw Error(reason); };
    const tick = () => new Promise(resolve => requestAnimationFrame(resolve));
    const viewport = () => ({ left: 0, top: 0, right: document.documentElement.clientWidth, bottom: innerHeight });
    function inside(rect, bounds, label) {
        check(rect.width > 0 && rect.height > 0 && rect.left >= bounds.left - 1 && rect.right <= bounds.right + 1 &&
            rect.top >= bounds.top - 1 && rect.bottom <= bounds.bottom + 1,
            `${label}: ${JSON.stringify(rect)} 不在 ${JSON.stringify(bounds)} 内`);
    }
    function glyph(root, label, last = false) {
        const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
        let found, index;
        while (walker.nextNode()) {
            const node = walker.currentNode;
            const match = last ? node.data.lastIndexOf(label) : node.data.indexOf(label);
            if (match >= 0) { found = node; index = match; if (!last) break; }
        }
        check(found, '没有找到可测的文字：' + label);
        const range = document.createRange();
        range.setStart(found, index); range.setEnd(found, index + label.length);
        return range.getBoundingClientRect();
    }
    async function endLine(label, bottom, last = false) {
        scrollTo(0, bottom ? document.documentElement.scrollHeight : 0); await tick();
        inside(glyph(document.getElementById('content'), label, last), viewport(), label);
    }
    async function stable() {
        const start = performance.now();
        while (document.body.dataset.state !== 'settled' && performance.now() - start < 4500) await tick();
        check(document.body.dataset.state === 'settled', '重测未结束');
    }

    window.probeMixed = async (width, font) => {
        check(innerWidth === width && Math.abs(parseFloat(getComputedStyle(document.body).fontSize) - font) < .1, '视口或字体换算错误');
        const root = document.documentElement;
        check(root.scrollHeight - innerHeight > 600 && root.scrollWidth <= root.clientWidth + 1, '不是单一的纵向长页');
        check(all('.formula[data-state="verified"]').length === 2, '两条正常式未稳定排版');
        await endLine('首行标记甲', false); await endLine('末行标记乙', true);
        const verticalTravel = scrollY;
        const ticket = width === 320 ? (font === 16 ? 1 : 2) : (font === 37 ? 3 : 4);
        check(readerOffset(ticket) >= Number(document.querySelector('#content > :last-child').dataset.start) &&
            readerOffset(ticket - 1) === -1, '末段可见源位置或代次隔离错误');
        const inline = document.querySelector('.formula.wide:not(.display)'), track = inline.querySelector('.track');
        const edge = inline.querySelector('.edge'), math = inline.querySelector('.katex-html');
        inline.scrollIntoView({ block: 'center' }); await tick();
        track.scrollLeft = 0; await tick();
        const port = () => track.getBoundingClientRect();
        inside(glyph(math, 'α'), port(), '公式左端'); inside(glyph(math, 'α'), viewport(), '左端在视口');
        check(glyph(math, 'Ω').right > port().right && !edge.hidden && edge.offsetHeight >= 48, '缺少可操作的式尾入口');
        edge.focus({ preventScroll: true }); check(document.activeElement === edge, '式尾按钮不能聚焦');
        edge.click(); await tick();
        inside(glyph(math, 'Ω'), port(), '横滚后的式尾 Ω'); inside(glyph(math, 'Ω'), viewport(), '式尾在视口');
        const horizontalTravel = track.scrollLeft;
        check(track.scrollHeight <= track.clientHeight + 1, '宽式在内部产生了第二条纵滚');
        edge.click(); await tick(); inside(glyph(math, 'α'), port(), '回到式首');
        const tall = document.querySelector('.formula.display .track');
        tall.scrollIntoView({ block: 'center' }); await tick();
        const rendered = tall.querySelector('.katex-html'), bounds = tall.getBoundingClientRect();
        check(rendered.querySelectorAll('svg').length >= 2 && bounds.height > 3 * font, '高式未真正排出根号与多行');
        for (const label of ['A', 'p', 'q', 'B', 'r', 's']) {
            const rect = glyph(rendered, label); inside(rect, bounds, '高式 ' + label); inside(rect, viewport(), '高式视口 ' + label);
        }
        for (const svg of rendered.querySelectorAll('svg')) {
            const rect = svg.getBoundingClientRect();
            check(rect.top >= bounds.top - 1 && rect.bottom <= bounds.bottom + 1, '根号上下沿被裁');
        }
        await endLine('末行标记乙', true);
        return { '纵向实滚': verticalTravel, '到式尾实滚': horizontalTravel, '高式高度': +bounds.height.toFixed(1), '末行及Ω': '完整进入视口' };
    };

    window.probeUnstable = async () => {
        const style = document.createElement('style');
        style.textContent = '@keyframes changing {from{padding-bottom:0}to{padding-bottom:100px}} .formula.display .math{animation: changing 1s linear infinite alternate}';
        document.head.appendChild(style);
        check(readerLayout(1, 5, 1440, 32, 0), '重排代次未生效'); await stable();
        const entry = document.querySelector('.formula.display');
        check(entry.textContent.includes('排版未核验') && all('.formula[data-state="verified"]').length === 1, '未隔离不稳定的单式');
        style.remove(); entry.querySelector('.retry').click(); await stable();
        check(all('.formula[data-state="verified"]').length === 2, '本地重排未恢复');
    };

    window.probeCross = async index => {
        if (index === 0) {
            check(all('.formula').length === 0, '跨页前半不应冒充完整公式');
            await endLine('跨页首记', false); await endLine('甲', true, true);
        } else {
            check(all('.formula[data-state="verified"]').length === 1, '整式没有随格式页移动');
            const track = document.querySelector('.track');
            track.scrollIntoView({ block: 'center' }); document.querySelector('.edge').click(); await tick();
            inside(glyph(track.querySelector('.katex-html'), 'Ω'), viewport(), '跨页的式尾');
            await endLine('跨页末记', true);
        }
    };
    window.probeErrors = async () => {
        const warnings = all('.notice').map(node => node.textContent);
        for (const reason of ['语法', '展开', '节点', '宽度', '高度']) {
            check(warnings.some(warning => warning.includes(reason) && warning.includes('原文第')), '缺少逐式说明：' + reason + '; ' + warnings.join('、'));
        }
        check(all('.formula[data-state="verified"]').length === 1 && all('.katex-html').length === 1, '错误波及正常式或未卸下超预算树');
        await endLine('错误首记', false); await endLine('错误末记', true);
    };
    window.probeNotice = async (notice, marker) => {
        const note = all('.notice').find(node => node.textContent.includes(notice));
        check(note, '缺少说明：' + notice);
        note.scrollIntoView({ block: 'center' }); await tick(); inside(glyph(note, notice), viewport(), notice);
        await endLine(marker, false);
    };
    window.probeTerminal = async (last = '终态末记', count = 2) => {
        check(all('.formula[data-state="verified"]').length === count, '后续正常公式不可读'); await endLine(last, true);
    };
    window.probeTower = async () => {
        const track = document.querySelector('.formula[data-state="verified"] .track'), math = track.querySelector('.katex-html');
        const height = track.getBoundingClientRect().height;
        check(height > innerHeight && track.scrollHeight <= track.clientHeight + 1, '高于视口的公式应由文档纵滚');
        await endLine('高式首记', false);
        track.scrollIntoView({ block: 'start' }); await tick(); inside(glyph(math, 'T'), viewport(), '高式首行');
        check(glyph(math, 'v').top > innerHeight, '首末行没有分处两个视口');
        track.scrollIntoView({ block: 'end' }); await tick(); inside(glyph(math, 'v'), viewport(), '高式最后一个分母');
        await endLine('高式末记', true);
        return Math.round(height);
    };
})();
