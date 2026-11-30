/* SPDX-License-Identifier: GPL-3.0-or-later */
(function () {
    "use strict";

    var current = { id: 0, title: "", format: "", scroll: 0 };
    var inFrame = false;
    var zoomPercent = 100;
    var frameEl = document.getElementById("doc-frame");

    function applyZoomToDocs() {
        try {
            document.body.style.zoom = zoomPercent / 100;
        } catch (e) { /* ignore */ }
        var doc = frameDoc();
        if (doc && doc.body) {
            try {
                doc.body.style.zoom = zoomPercent / 100;
            } catch (e) { /* ignore */ }
        }
    }

    window.setNightMode = function (night) {
        document.documentElement.classList.toggle("night", !!night);
    };

    window.setReaderZoom = function (percent) {
        zoomPercent = percent || 100;
        applyZoomToDocs();
    };

    function bridge() {
        return (typeof KOS !== "undefined") ? KOS : null;
    }

    function toast(msg) {
        var el = document.getElementById("toast");
        if (!el) return;
        el.textContent = msg;
        el.classList.add("show");
        clearTimeout(toast._t);
        toast._t = setTimeout(function () { el.classList.remove("show"); }, 1600);
    }

    function fmtDate(ms) {
        try {
            var d = new Date(ms);
            var p = function (n) { return (n < 10 ? "0" : "") + n; };
            return d.getFullYear() + "-" + p(d.getMonth() + 1) + "-" + p(d.getDate());
        } catch (e) {
            return "";
        }
    }

    function frameDoc() {
        try {
            return (inFrame && frameEl) ? frameEl.contentDocument : null;
        } catch (e) {
            return null;
        }
    }

    function activeDoc() {
        return frameDoc() || document;
    }

    function activeWin() {
        var d = frameDoc();
        return d ? d.defaultView : window;
    }

    function hideSelBar() {
        var bar = document.getElementById("sel-bar");
        if (bar) bar.style.display = "none";
    }

    function hideFrame() {
        inFrame = false;
        if (frameEl) {
            frameEl.style.display = "none";
            frameEl.srcdoc = "";
        }
    }

    function showTopicsView() {
        document.getElementById("library").style.display = "block";
        document.getElementById("topic-view").style.display = "none";
        document.getElementById("wrap").style.display = "none";
        hideFrame();
        window.scrollTo(0, 0);
    }

    function showTopicView() {
        document.getElementById("library").style.display = "none";
        document.getElementById("topic-view").style.display = "block";
        document.getElementById("wrap").style.display = "none";
        hideFrame();
        window.scrollTo(0, 0);
    }

    function buildRow(titleText, subText, onOpen, onDelete) {
        var item = document.createElement("div");
        item.className = "lib-item";

        var main = document.createElement("div");
        main.className = "lib-main";
        var title = document.createElement("div");
        title.className = "lib-title";
        title.textContent = titleText;
        var sub = document.createElement("div");
        sub.className = "lib-sub";
        sub.textContent = subText;
        main.appendChild(title);
        main.appendChild(sub);
        main.addEventListener("click", onOpen);

        item.appendChild(main);
        if (onDelete) {
            var del = document.createElement("button");
            del.className = "lib-del";
            del.textContent = "删除";
            del.addEventListener("click", function (e) {
                e.stopPropagation();
                onDelete();
            });
            item.appendChild(del);
        }
        return item;
    }

    function renderTopics(items) {
        var list = document.getElementById("lib-list");
        list.innerHTML = "";
        document.getElementById("lib-count").textContent = items.length + " 个主题";
        document.getElementById("lib-empty").style.display = items.length ? "none" : "block";

        items.forEach(function (topic) {
            var row = buildRow(
                topic.title || "未分类",
                (topic.count || 0) + " 篇",
                function () {
                    var b = bridge();
                    if (b && typeof b.openTopic === "function") b.openTopic(topic.id);
                },
                topic.id === 0
                    ? null
                    : function () {
                        var b = bridge();
                        if (b && typeof b.deleteTopic === "function") b.deleteTopic(topic.id);
                    }
            );
            list.appendChild(row);
        });
    }

    function renderDocs(docs) {
        var box = document.getElementById("topic-docs");
        box.innerHTML = "";
        document.getElementById("topic-count").textContent = docs.length + " 篇";
        document.getElementById("topic-empty").style.display = docs.length ? "none" : "block";

        docs.forEach(function (doc) {
            var row = buildRow(
                doc.name || "未命名",
                (doc.format || "").toUpperCase() + " · " + fmtDate(doc.added),
                function () {
                    var b = bridge();
                    if (b && typeof b.openDoc === "function") b.openDoc(doc.id);
                },
                function () {
                    var b = bridge();
                    if (b && typeof b.deleteDoc === "function") b.deleteDoc(doc.id);
                }
            );
            box.appendChild(row);
        });
    }

    window.showTopics = function (payload) {
        current = { id: 0, title: "", format: "", scroll: 0 };
        var topics = (payload && payload.topics) || [];
        var items = [{ id: 0, title: "未分类", count: (payload && payload.unfiled) || 0 }].concat(topics);
        renderTopics(items);
        showTopicsView();
        hideSelBar();
    };

    window.showTopic = function (payload) {
        current = { id: 0, title: "", format: "", scroll: 0 };
        renderDocs((payload && payload.docs) || []);
        showTopicView();
        hideSelBar();
    };

    function selectMark(mark) {
        var doc = activeDoc();
        var win = activeWin();
        var range = doc.createRange();
        range.selectNodeContents(mark);
        var sel = win.getSelection();
        if (!sel) return;
        sel.removeAllRanges();
        sel.addRange(range);
        showFromSelection();
    }

    function bindMark(mark) {
        if (!mark || mark.__kosBound) return;
        mark.__kosBound = true;
        mark.addEventListener("click", function (e) {
            e.stopPropagation();
            selectMark(mark);
        });
    }

    function escapeHtml(text) {
        return text.replace(/[&<>"']/g, function (c) {
            return ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c];
        });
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

    function renderSentences(text) {
        const sentences = splitSentences(text);
        let html = "";
        for (let i = 0; i < sentences.length; i++) {
            html += '<span class="s" data-i="' + i + '">' + escapeHtml(sentences[i]) + "</span>";
        }
        return html;
    }

    let currentSentence = null;

    function clearSentenceSelection() {
        document.querySelectorAll(".s.sel").forEach(function (el) { el.classList.remove("sel"); });
        var doc = frameDoc();
        if (doc) doc.querySelectorAll(".s.sel").forEach(function (el) { el.classList.remove("sel"); });
    }

    function hideSentenceBar() {
        const bar = document.getElementById("sent-bar");
        if (bar) bar.style.display = "none";
        currentSentence = null;
    }

    function showSentenceMenu(sentence, x, y) {
        const bar = document.getElementById("sent-bar");
        currentSentence = sentence;
        clearSentenceSelection();
        sentence.classList.add("sel");
        bar.style.display = "flex";
        const bw = bar.offsetWidth;
        const bh = bar.offsetHeight;
        let left = Math.max(8, Math.min(x - bw / 2, window.innerWidth - bw - 8));
        let top = y - bh - 12;
        if (top < 8) top = y + 16;
        bar.style.left = left + "px";
        bar.style.top = top + "px";
    }

    function sentenceize(doc) {
        if (!doc || !doc.body || doc.body.dataset.kosSent) return;
        doc.body.dataset.kosSent = "1";
        const style = doc.createElement("style");
        style.textContent =
            ".s{-webkit-tap-highlight-color:transparent}.s.sel{background:rgba(88,166,255,.28);border-radius:3px}";
        (doc.head || doc.documentElement).appendChild(style);
        const walker = doc.createTreeWalker(doc.body, NodeFilter.SHOW_TEXT, {
            acceptNode(node) {
                if (!node.nodeValue || !node.nodeValue.trim()) return NodeFilter.FILTER_REJECT;
                let parent = node.parentNode;
                while (parent && parent !== doc.body) {
                    const tag = parent.tagName ? parent.tagName.toLowerCase() : "";
                    if (tag === "script" || tag === "style" || tag === "noscript") return NodeFilter.FILTER_REJECT;
                    if (parent.classList && parent.classList.contains("s")) return NodeFilter.FILTER_REJECT;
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
                const span = doc.createElement("span");
                span.className = "s";
                span.dataset.i = String(index++);
                span.textContent = sentence;
                fragment.appendChild(span);
            });
            if (node.parentNode) node.parentNode.replaceChild(fragment, node);
        });
        console.log("KOS sentenceize", index);
    }

    function bindSentenceClick(doc) {
        if (!doc || doc.kosSentBound) return;
        doc.kosSentBound = true;
        doc.addEventListener("click", function (e) {
            const sentence = e.target.closest ? e.target.closest(".s") : null;
            if (!sentence) return;
            console.log("KOS sentence click", sentence.dataset.i);
            const frame = frameEl;
            let offsetX = 0;
            let offsetY = 0;
            if (frame) {
                const rect = frame.getBoundingClientRect();
                offsetX = rect.left;
                offsetY = rect.top;
            }
            const b = bridge();
            if (b && typeof b.tick === "function") b.tick();
            showSentenceMenu(sentence, e.clientX + offsetX, e.clientY + offsetY);
        });
    }

    function bindContentSentences(doc) {
        sentenceize(doc);
        bindSentenceClick(doc);
    }

    document.getElementById("content").addEventListener("click", function (e) {
        if (inFrame) return;
        const sentence = e.target.closest ? e.target.closest(".s") : null;
        if (!sentence) {
            hideSentenceBar();
            return;
        }
        const b = bridge();
        if (b && typeof b.tick === "function") b.tick();
        clearSentenceSelection();
        showSentenceMenu(sentence, e.clientX, e.clientY);
    });

    document.getElementById("btn-sent-cancel").addEventListener("click", function () {
        clearSentenceSelection();
        hideSentenceBar();
    });

    document.getElementById("btn-sent-extract").addEventListener("click", function () {
        const sentence = currentSentence;
        if (!sentence || !current.id) return;
        const text = sentence.textContent.trim();
        const ref = "s:" + sentence.dataset.i;
        const b = bridge();
        if (b && typeof b.extractSentence === "function") {
            b.extractSentence(current.id, text, ref);
        }
        clearSentenceSelection();
        hideSentenceBar();
    });

    function markText(needle) {
        var doc = activeDoc();
        needle = (needle || "").trim();
        if (!needle) return false;
        var root = doc.getElementById("content") || doc.body;
        if (!root) return false;
        var walker = doc.createTreeWalker(root, NodeFilter.SHOW_TEXT);
        var nodes = [];
        while (walker.nextNode()) nodes.push(walker.currentNode);
        for (var i = 0; i < nodes.length; i++) {
            var idx = nodes[i].nodeValue.indexOf(needle);
            if (idx < 0) continue;
            var range = doc.createRange();
            range.setStart(nodes[i], idx);
            range.setEnd(nodes[i], idx + needle.length);
            var mark = doc.createElement("mark");
            mark.className = "hl";
            try {
                range.surroundContents(mark);
                bindMark(mark);
                return true;
            } catch (e) {
                return false;
            }
        }
        return false;
    }

    function restoreHighlights() {
        var b = bridge();
        if (!b || typeof b.getHighlights !== "function" || !current.id) return;
        try {
            var list = JSON.parse(b.getHighlights(current.id) || "[]");
            (list || []).forEach(function (needle) { markText(needle); });
        } catch (e) { /* ignore */ }
    }

    function selectedMark() {
        var win = activeWin();
        var sel = win.getSelection ? win.getSelection() : null;
        if (!sel || sel.rangeCount === 0) return null;
        var range = sel.getRangeAt(0);
        var nodes = [range.startContainer, range.endContainer];
        for (var i = 0; i < nodes.length; i++) {
            var node = nodes[i];
            if (!node) continue;
            var el = node.nodeType === 3 ? node.parentNode : node;
            if (el && el.closest) {
                var mark = el.closest("mark.hl");
                if (mark) return mark;
            }
        }
        return null;
    }

    function selectionInfo() {
        var win = activeWin();
        var sel = win.getSelection ? win.getSelection() : null;
        if (!sel || sel.isCollapsed || sel.rangeCount === 0) return null;
        var text = sel.toString();
        if (!text || !text.trim()) return null;
        var range = sel.getRangeAt(0);
        var container = activeDoc().createElement("div");
        container.appendChild(range.cloneContents());
        var r = range.getBoundingClientRect();
        var rect = { left: r.left, top: r.top, right: r.right, bottom: r.bottom, width: r.width, height: r.height };
        if (inFrame && frameEl) {
            var fr = frameEl.getBoundingClientRect();
            rect = {
                left: r.left + fr.left,
                top: r.top + fr.top,
                right: r.right + fr.left,
                bottom: r.bottom + fr.top,
                width: r.width,
                height: r.height
            };
        }
        return { text: text.trim(), html: container.innerHTML, rect: rect, mark: selectedMark(), range: range };
    }

    function positionSelBar(info) {
        var bar = document.getElementById("sel-bar");
        if (!bar || !info.rect) return;
        document.getElementById("sel-count").textContent =
            (info.text.length > 999 ? "999+" : info.text.length) + " 字";
        bar.style.display = "flex";
        var bw = bar.offsetWidth;
        var bh = bar.offsetHeight;
        var left = info.rect.left + info.rect.width / 2 - bw / 2;
        left = Math.max(8, Math.min(left, window.innerWidth - bw - 8));
        var top = info.rect.top - bh - 10;
        if (top < 8) top = info.rect.bottom + 10;
        bar.style.left = left + "px";
        bar.style.top = top + "px";
    }

    function showFromSelection() {
        var info = selectionInfo();
        if (!info) {
            hideSelBar();
            return;
        }
        var delBtn = document.getElementById("btn-del");
        if (delBtn) delBtn.style.display = "inline-block";
        window.__kosSel = info;
        positionSelBar(info);
    }

    function scheduleSel() {
        setTimeout(showFromSelection, 60);
    }

    function onFrameLoad() {
        var doc = frameDoc();
        if (!doc) return;
        bindContentSentences(doc);
        doc.addEventListener("selectionchange", scheduleSel);
        doc.addEventListener("touchend", function () {
            setTimeout(showFromSelection, 150);
        }, { passive: true });
        doc.addEventListener("scroll", function () {
            hideSelBar();
            queueSaveScroll();
        }, { passive: true });
        try {
            doc.defaultView.scrollTo(0, current.scroll);
        } catch (e) { /* ignore */ }
        applyZoomToDocs();
        restoreHighlights();
    }

    window.showReader = function (payload) {
        if (!payload) return;
        current.id = payload.id || 0;
        current.title = payload.title || "";
        current.format = (payload.format || "").toLowerCase();
        current.scroll = payload.scroll || 0;

        hideSelBar();
        hideSentenceBar();
        document.getElementById("doc-title").textContent = current.title || "未命名";
        document.getElementById("doc-meta").textContent = current.format ? current.format.toUpperCase() : "";

        var isHtml = current.format === "html" || current.format === "htm";
        if (isHtml) {
            inFrame = true;
            document.getElementById("library").style.display = "none";
            document.getElementById("topic-view").style.display = "none";
            document.getElementById("wrap").style.display = "none";
            frameEl.style.display = "block";
            frameEl.onload = onFrameLoad;
            frameEl.srcdoc = payload.content || "";
            return;
        }

        inFrame = false;
        if (frameEl) {
            frameEl.style.display = "none";
            frameEl.srcdoc = "";
        }
        document.getElementById("library").style.display = "none";
        document.getElementById("topic-view").style.display = "none";
        document.getElementById("wrap").style.display = "block";

        var contentEl = document.getElementById("content");
        contentEl.className =
            (current.format === "md" || current.format === "markdown" || current.format === "txt") ? "txt" : "";
        var raw = payload.content || "";
        if (raw.indexOf("kos-drawer") >= 0) {
            contentEl.innerHTML = raw;
        } else {
            contentEl.innerHTML = renderSentences(raw);
        }
        document.getElementById("empty").style.display = payload.content ? "none" : "block";

        setTimeout(function () {
            window.scrollTo(0, current.scroll);
            applyZoomToDocs();
            restoreHighlights();
        }, 30);
    };

    var saveTimer = null;
    function queueSaveScroll() {
        clearTimeout(saveTimer);
        saveTimer = setTimeout(function () {
            var b = bridge();
            if (b && typeof b.saveScroll === "function" && current.id) {
                b.saveScroll(current.id, Math.round(activeWin().scrollY || 0));
            }
        }, 250);
    }

    function unwrapMarks(root) {
        var marks = root.querySelectorAll ? root.querySelectorAll("mark.hl") : [];
        for (var i = 0; i < marks.length; i++) {
            var m = marks[i];
            var p = m.parentNode;
            if (!p) continue;
            while (m.firstChild) p.insertBefore(m.firstChild, m);
            p.removeChild(m);
        }
    }

    function currentContentForSave() {
        if (inFrame) {
            var doc = frameDoc();
            if (!doc || !doc.documentElement) return null;
            var clone = doc.documentElement.cloneNode(true);
            unwrapMarks(clone);
            return "<!DOCTYPE html>\n" + clone.outerHTML;
        }
        var el = document.getElementById("content");
        return el ? el.innerHTML : null;
    }

    function takeSelection() {
        var info = window.__kosSel;
        window.__kosSel = null;
        if (!info) info = selectionInfo();
        return info;
    }

    document.addEventListener("selectionchange", scheduleSel);
    document.addEventListener("touchend", function () {
        setTimeout(showFromSelection, 150);
    }, { passive: true });
    window.addEventListener("scroll", function () {
        hideSelBar();
        queueSaveScroll();
    }, { passive: true });
    window.addEventListener("pagehide", queueSaveScroll);

    document.getElementById("btn-del").addEventListener("click", function () {
        var info = takeSelection();
        if (!info) { toast("先选中一段文字"); return; }
        var b = bridge();
        if (info.mark) {
            var mark = info.mark;
            var parent = mark.parentNode;
            if (parent) {
                while (mark.firstChild) parent.insertBefore(mark.firstChild, mark);
                parent.removeChild(mark);
            }
            if (b && typeof b.removeHighlight === "function" && current.id) {
                b.removeHighlight(current.id, info.text);
            }
            hideSelBar();
            toast("已删除高亮");
            return;
        }
        var range = info.range;
        if (!range) { toast("无法删除"); return; }
        range.deleteContents();
        var content = currentContentForSave();
        if (b && typeof b.saveContent === "function" && current.id && content != null) {
            b.saveContent(current.id, content);
        }
        var win = activeWin();
        if (win.getSelection) win.getSelection().removeAllRanges();
        hideSelBar();
        toast("已删除选中内容");
    });

    window.applyRefine = function (name) {
        var info = window.__kosRefine;
        if (!info || !info.range) {
            window.__kosRefine = null;
            return;
        }
        var doc = activeDoc();
        var details = doc.createElement("details");
        details.className = "kos-drawer";
        details.setAttribute(
            "style",
            "border:1px solid rgba(128,128,128,.35);border-radius:8px;padding:6px 10px;margin:8px 0;background:rgba(128,128,128,.08)"
        );
        var summary = doc.createElement("summary");
        summary.textContent = name || "精炼";
        summary.setAttribute("style", "cursor:pointer;font-weight:600;outline:none");
        var body = doc.createElement("div");
        body.setAttribute("style", "margin-top:6px;white-space:pre-wrap");
        body.innerHTML = info.html || "";
        details.appendChild(summary);
        details.appendChild(body);
        try {
            info.range.deleteContents();
            info.range.insertNode(details);
        } catch (e) {
            window.__kosRefine = null;
            return;
        }
        var content = currentContentForSave();
        var b = bridge();
        if (b && typeof b.saveContent === "function" && current.id && content != null) {
            b.saveContent(current.id, content);
        }
        window.__kosRefine = null;
        var win = activeWin();
        if (win.getSelection) win.getSelection().removeAllRanges();
        hideSelBar();
        toast("已精炼为抽屉");
    };

    document.getElementById("btn-refine").addEventListener("click", function () {
        var info = takeSelection();
        if (!info) { toast("先选中一段文字"); return; }
        window.__kosRefine = info;
        var b = bridge();
        if (b && typeof b.refine === "function" && current.id) {
            b.refine(current.id, info.text, info.html);
        }
        hideSelBar();
    });

    document.getElementById("btn-cloze").addEventListener("click", function () {
        var info = takeSelection();
        if (!info) { toast("先选中一段文字"); return; }
        var b = bridge();
        if (b && typeof b.createCloze === "function" && current.id) {
            b.createCloze(current.id, info.text);
            toast("已发送制卡");
        }
        hideSelBar();
    });

    document.getElementById("btn-hl").addEventListener("click", function () {
        var info = takeSelection();
        if (!info) { toast("先选中一段文字"); return; }
        markText(info.text);
        var b = bridge();
        if (b && typeof b.addHighlight === "function" && current.id) {
            b.addHighlight(current.id, info.text);
        }
        hideSelBar();
        toast("已高亮");
    });
})();
