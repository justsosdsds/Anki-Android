/* SPDX-License-Identifier: MIT (foliate-js integration) */
import './view.js';

const view = document.getElementById('view');
const status = document.getElementById('status');
const params = new URLSearchParams(location.search);
const bookUrl = params.get('book');
const savedCfi = params.get('cfi') || '';

const styleState = { night: false, font: 100, flow: params.get('flow') || 'paginated' };
const actionBar = document.getElementById('action-bar');

function applyFlow() {
    try {
        view.renderer?.setAttribute('flow', styleState.flow);
    } catch (e) { /* ignore */ }
}

function currentSelection() {
    const contents = view.renderer?.getContents?.() || [];
    for (const { index, doc } of contents) {
        const selection = doc.defaultView?.getSelection?.();
        if (!selection || !selection.rangeCount || selection.isCollapsed) continue;
        const text = selection.toString().trim();
        if (!text) continue;
        const range = selection.getRangeAt(0);
        const rect = range.getBoundingClientRect();
        let offsetX = 0;
        let offsetY = 0;
        const frame = doc.defaultView?.frameElement;
        if (frame) {
            const fr = frame.getBoundingClientRect();
            offsetX = fr.left;
            offsetY = fr.top;
        }
        return {
            cfi: view.getCFI(index, range),
            text,
            rect: {
                left: rect.left + offsetX,
                top: rect.top + offsetY,
                right: rect.right + offsetX,
                bottom: rect.bottom + offsetY,
                width: rect.width,
                height: rect.height,
            },
        };
    }
    return null;
}

function updateActionBar() {
    const info = currentSelection();
    if (!info) {
        actionBar.style.display = 'none';
        return;
    }
    document.getElementById('sel-count').textContent =
        (info.text.length > 999 ? '999+' : info.text.length) + ' 字';
    actionBar.style.display = 'flex';
    const bw = actionBar.offsetWidth;
    const bh = actionBar.offsetHeight;
    let left = info.rect.left + info.rect.width / 2 - bw / 2;
    left = Math.max(8, Math.min(left, window.innerWidth - bw - 8));
    let top = info.rect.top - bh - 10;
    if (top < 8) top = info.rect.bottom + 10;
    actionBar.style.left = left + 'px';
    actionBar.style.top = top + 'px';
}

function bindSelection(doc) {
    doc.addEventListener('selectionchange', () => setTimeout(updateActionBar, 60));
    doc.addEventListener('touchend', () => setTimeout(updateActionBar, 150), { passive: true });
    doc.addEventListener('mousedown', () => { actionBar.style.display = 'none'; });
}

function splitSentences(text) {
    const parts = [];
    const re = /[^。！？!?；;]+[。！？!?；;]+[”’"')）】」』]*|[^。！？!?；;]+$/g;
    let match;
    while ((match = re.exec(text)) !== null) {
        if (match[0].trim().length > 0) parts.push(match[0]);
    }
    return parts.length ? parts : [text];
}

function sentenceize(doc) {
    if (!doc || !doc.body || doc.body.dataset.kosSent) return;
    doc.body.dataset.kosSent = '1';
    const style = doc.createElement('style');
    style.textContent =
        '.s{-webkit-tap-highlight-color:transparent}.s.sel{background:rgba(88,166,255,.28);border-radius:3px}';
    (doc.head || doc.documentElement).appendChild(style);
    const walker = doc.createTreeWalker(doc.body, NodeFilter.SHOW_TEXT, {
        acceptNode(node) {
            if (!node.nodeValue || !node.nodeValue.trim()) return NodeFilter.FILTER_REJECT;
            let parent = node.parentNode;
            while (parent && parent !== doc.body) {
                const tag = parent.tagName ? parent.tagName.toLowerCase() : '';
                if (tag === 'script' || tag === 'style' || tag === 'noscript') return NodeFilter.FILTER_REJECT;
                if (parent.classList && parent.classList.contains('s')) return NodeFilter.FILTER_REJECT;
                parent = parent.parentNode;
            }
            return NodeFilter.FILTER_ACCEPT;
        },
    });
    const nodes = [];
    while (walker.nextNode()) nodes.push(walker.currentNode);
    let index = 0;
    nodes.forEach(function (node) {
        const sentences = splitSentences(node.nodeValue);
        if (!sentences.length) return;
        const fragment = doc.createDocumentFragment();
        sentences.forEach(function (sentence) {
            const span = doc.createElement('span');
            span.className = 's';
            span.dataset.i = String(index++);
            span.textContent = sentence;
            fragment.appendChild(span);
        });
        if (node.parentNode) node.parentNode.replaceChild(fragment, node);
    });
}

let pickedSentence = null;

function bindSentenceClick(doc, index) {
    if (!doc || doc.kosSentBound) return;
    doc.kosSentBound = true;
    doc.addEventListener('click', function (e) {
        const sentence = e.target.closest ? e.target.closest('.s') : null;
        if (!sentence) return;
        doc.querySelectorAll('.s.sel').forEach(function (el) { el.classList.remove('sel'); });
        sentence.classList.add('sel');
        pickedSentence = { text: sentence.textContent.trim(), ref: 's:' + (index || 0) + ':' + sentence.dataset.i };
        const rect = sentence.getBoundingClientRect();
        const frame = doc.defaultView ? doc.defaultView.frameElement : null;
        const frameRect = frame ? frame.getBoundingClientRect() : { left: 0, top: 0 };
        const bw = actionBar.offsetWidth;
        const bh = actionBar.offsetHeight;
        let left = rect.left + frameRect.left + rect.width / 2 - bw / 2;
        left = Math.max(8, Math.min(left, window.innerWidth - bw - 8));
        let top = rect.top + frameRect.top - bh - 10;
        if (top < 8) top = rect.bottom + frameRect.top + 10;
        actionBar.style.left = left + 'px';
        actionBar.style.top = top + 'px';
        actionBar.style.display = 'flex';
        try { KOS.tick(); } catch (err) { /* ignore */ }
    });
}

document.getElementById('btn-extract').addEventListener('click', () => {
    if (pickedSentence && pickedSentence.text) {
        const sentence = pickedSentence;
        pickedSentence = null;
        actionBar.style.display = 'none';
        try {
            KOS.extractSentence(sentence.text, sentence.ref);
        } catch (e) { /* ignore */ }
        return;
    }
    const info = currentSelection();
    actionBar.style.display = 'none';
    if (!info) return;
    try {
        KOS.extract(info.cfi, info.text);
    } catch (e) { /* ignore */ }
});

function css() {
    const light = !styleState.night;
    return `
        html { color-scheme: ${light ? 'light' : 'dark'}; }
        body {
            background: ${light ? '#ffffff' : '#0d1117'} !important;
            color: ${light ? '#1f2328' : '#e6edf3'} !important;
            font-size: ${styleState.font}% !important;
        }
        a { color: ${light ? '#0969da' : '#58a6ff'}; }
        img, svg { max-width: 100% !important; height: auto !important; }
    `;
}

function applyStyles() {
    try {
        view.renderer.setStyles?.(css());
    } catch (e) { /* ignore */ }
}

let lastAdvanceTime = 0;

async function boot() {
    console.log('KOS boot', location.href);
    view.addEventListener('relocate', (e) => {
        const detail = e.detail || {};
        actionBar.style.display = 'none';
        try {
            KOS.saveProgress(detail.cfi || '', detail.fraction || 0);
        } catch (err) { /* ignore */ }
        if (styleState.flow === 'scrolled') {
            const fraction = typeof detail.fraction === 'number' ? detail.fraction : 0;
            if (fraction >= 0.99 && Date.now() - lastAdvanceTime > 1500) {
                lastAdvanceTime = Date.now();
                Promise.resolve(view.next()).catch(() => {});
            }
        }
    });
    view.addEventListener('load', (e) => {
        applyStyles();
        if (e.detail && e.detail.doc) {
            bindSelection(e.detail.doc);
            sentenceize(e.detail.doc);
            bindSentenceClick(e.detail.doc, e.detail.index);
        }
    });

    const response = await fetch(bookUrl);
    console.log('KOS fetch', response.status, bookUrl);
    if (!response.ok) throw new Error('无法读取书籍文件');
    const blob = await response.blob();
    console.log('KOS blob', blob.size);
    const file = new File([blob], 'book.epub', { type: 'application/epub+zip' });
    await view.open(file);
    console.log('KOS opened', view.book && view.book.sections ? view.book.sections.length : 'no-sections');
    applyFlow();
    applyStyles();
    status.style.display = 'none';
    if (savedCfi) {
        try {
            await view.goTo(savedCfi);
        } catch (e) { /* ignore */ }
    } else {
        try {
            await view.renderer.next();
        } catch (e) { /* ignore */ }
    }
}

window.kosToc = () => {
    const items = [];
    const walk = (list, depth) => {
        (list || []).forEach((item) => {
            items.push({
                label: item.label || '',
                href: typeof item.href === 'string' ? item.href : '',
                depth,
            });
            walk(item.subitems, depth + 1);
        });
    };
    walk(view.book?.toc, 0);
    return items;
};

window.kosGoTo = async (href) => {
    try {
        await view.goTo(href);
    } catch (e) { /* ignore */ }
};

window.kosNext = () => view.next();
window.kosPrev = () => view.prev();
window.kosSetFlow = (flow) => {
    styleState.flow = flow || 'paginated';
    applyFlow();
};

window.kosSetFont = (percent) => {
    styleState.font = percent;
    applyStyles();
};
window.kosSetNight = (night) => {
    styleState.night = !!night;
    document.documentElement.classList.toggle('night', !!night);
    applyStyles();
};

window.kosSelection = () => {
    const contents = view.renderer?.getContents?.() || [];
    for (const { index, doc } of contents) {
        const selection = doc.defaultView?.getSelection?.();
        if (!selection || !selection.rangeCount || selection.isCollapsed) continue;
        const text = selection.toString().trim();
        if (!text) continue;
        return {
            cfi: view.getCFI(index, selection.getRangeAt(0)),
            text,
        };
    }
    return null;
};

boot().catch((error) => {
    status.style.display = 'none';
    const pre = document.createElement('pre');
    pre.style.cssText = 'padding:16px;white-space:pre-wrap;color:#c00';
    pre.textContent = '打开失败：' + (error && error.message ? error.message : String(error));
    document.body.appendChild(pre);
});
