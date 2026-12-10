package me.ash.reader.ui.component.webview

/**
 * Photo strips in the WebView reader: two or more photos in a row (no text between them) become one
 * horizontally scrolling strip, so a run of photos takes the height of one. Scrolling is the
 * WebView's own, snapping to each photo. Tapping a photo opens it as before. Photos are never
 * hidden: the folded 图片 block of an earlier test build is unwrapped.
 */
object WebViewGallery {

    const val STYLE: String = """
/* Photo strips (see WebViewGallery) */
.ry-gallery {
    position: relative;
    margin: 1em calc(0px - var(--text-margin)) !important;
}
.ry-gallery .ry-strip {
    display: flex;
    gap: 8px;
    height: min(72vw, 360px);
    padding: 0 var(--text-margin);
    overflow-x: auto;
    overflow-y: hidden;
    scroll-snap-type: x mandatory;
    scroll-padding: 0 var(--text-margin);
    -webkit-overflow-scrolling: touch;
    scrollbar-width: none;
}
.ry-gallery .ry-strip::-webkit-scrollbar {
    display: none;
}
.ry-gallery .ry-slide {
    position: relative;
    flex: 0 0 auto;
    height: 100%;
    max-width: 85%;
    scroll-snap-align: center;
    border-radius: 12px;
    overflow: hidden;
    background: rgba(127, 127, 127, 0.12);
}
.ry-gallery .ry-slide img {
    display: block;
    width: auto !important;
    min-width: 40vw;
    height: 100% !important;
    max-width: 100% !important;
    margin: 0 !important;
    border: 0 !important;
    border-radius: 0 !important;
    object-fit: cover;
}
.ry-gallery .ry-caption {
    position: absolute;
    left: 0;
    right: 0;
    bottom: 0;
    padding: 16px 10px 6px;
    color: #fff !important;
    font-size: 12px !important;
    line-height: 1.4 !important;
    background: linear-gradient(transparent, rgba(0, 0, 0, 0.6));
}
.ry-gallery .ry-counter {
    position: absolute;
    top: 8px;
    right: calc(var(--text-margin) + 8px);
    z-index: 2;
    padding: 1px 8px;
    border-radius: 10px;
    color: #fff !important;
    font-size: 12px !important;
    line-height: 1.6 !important;
    background: rgba(0, 0, 0, 0.5);
    pointer-events: none;
}
"""

    const val SCRIPT: String = """
// Photo strips: two or more photos in a row become one horizontally scrolling strip, so they take
// the height of one photo. Scrolling is the WebView's own, with snapping to each photo.
(function() {
    var article = document.querySelector('article') || document.body;

    // Zhihu items fetched by an earlier test build folded their photos into a <details> block.
    // Photos are never hidden: show them as plain photos.
    Array.prototype.slice.call(article.querySelectorAll('details.zhihu-photos')).forEach(function(d) {
        var summary = d.querySelector('summary');
        if (summary) d.removeChild(summary);
        while (d.firstChild) d.parentNode.insertBefore(d.firstChild, d);
        d.parentNode.removeChild(d);
    });
    var BLOCK_TAGS = ['P', 'FIGURE', 'A', 'DIV', 'SPAN', 'PICTURE', 'CENTER'];

    function isSmall(img) {
        var w = parseInt(img.getAttribute('width') || '0', 10);
        var h = parseInt(img.getAttribute('height') || '0', 10);
        return (w > 0 && w < 120) || (h > 0 && h < 120);
    }

    // The photo this node shows on its own (an <img>, or a paragraph/figure/link around just one
    // <img> and maybe a caption), or null.
    function photoOf(node) {
        if (node.nodeType !== 1) return null;
        var img;
        if (node.tagName === 'IMG') {
            img = node;
        } else {
            if (BLOCK_TAGS.indexOf(node.tagName) < 0) return null;
            var imgs = node.getElementsByTagName('img');
            if (imgs.length !== 1) return null;
            if (node.querySelector('video, audio, iframe, table, ul, ol, h1, h2, h3, h4, h5, h6')) return null;
            img = imgs[0];
            var cap = node.querySelector('figcaption');
            var text = (node.textContent || '').replace(/\s+/g, '');
            var capText = cap ? (cap.textContent || '').replace(/\s+/g, '') : '';
            if (text.length !== capText.length) return null;
        }
        if (isSmall(img)) return null;
        return img;
    }

    function isGap(node) {
        return (node.nodeType === 3 && !/\S/.test(node.nodeValue)) ||
            (node.nodeType === 1 && node.tagName === 'BR') ||
            node.nodeType === 8;
    }

    function findRuns() {
        var runs = [];
        var parents = [article].concat(Array.prototype.slice.call(article.querySelectorAll('*')));
        parents.forEach(function(parent) {
            if (parent.tagName === 'IMG' || parent.closest('.ry-gallery')) return;
            var run = [];
            var gaps = [];
            function flush() {
                if (run.length >= 2) runs.push({ blocks: run, gaps: gaps });
                run = [];
                gaps = [];
            }
            Array.prototype.forEach.call(parent.childNodes, function(child) {
                if (isGap(child)) {
                    if (run.length) gaps.push(child);
                    return;
                }
                var img = photoOf(child);
                if (img) run.push({ node: child, img: img });
                else flush();
            });
            flush();
        });
        return runs;
    }

    function build(run) {
        var first = run.blocks[0].node;
        var gallery = document.createElement('div');
        gallery.className = 'ry-gallery';
        var strip = document.createElement('div');
        strip.className = 'ry-strip';
        gallery.appendChild(strip);
        first.parentNode.insertBefore(gallery, first);
        run.blocks.forEach(function(block) {
            var slide = document.createElement('div');
            slide.className = 'ry-slide';
            var cap = block.node.nodeType === 1 && block.node.tagName !== 'IMG' ?
                block.node.querySelector('figcaption') : null;
            slide.appendChild(block.img);
            if (cap && /\S/.test(cap.textContent)) {
                var label = document.createElement('div');
                label.className = 'ry-caption';
                label.textContent = cap.textContent.trim();
                slide.appendChild(label);
            }
            strip.appendChild(slide);
            if (block.node !== block.img && block.node.parentNode) block.node.parentNode.removeChild(block.node);
        });
        run.gaps.forEach(function(gap) {
            if (gap.parentNode && gap.parentNode !== strip) gap.parentNode.removeChild(gap);
        });
        var counter = document.createElement('div');
        counter.className = 'ry-counter';
        gallery.appendChild(counter);
        wire(gallery);
    }

    function wire(gallery) {
        var slides = Array.prototype.slice.call(gallery.querySelectorAll('.ry-slide'));
        var counter = gallery.querySelector('.ry-counter');
        var strip = gallery.querySelector('.ry-strip');
        function update() {
            var mid = strip.scrollLeft + strip.clientWidth / 2;
            var best = 0, bestDist = Infinity;
            slides.forEach(function(slide, i) {
                var c = slide.offsetLeft + slide.offsetWidth / 2;
                var dist = Math.abs(c - mid);
                if (dist < bestDist) { bestDist = dist; best = i; }
            });
            // Nothing to scroll: every photo is already on screen.
            counter.style.display = strip.scrollWidth <= strip.clientWidth + 2 ? 'none' : '';
            if (strip.scrollLeft <= 2) best = 0;
            if (strip.scrollLeft + strip.clientWidth >= strip.scrollWidth - 2) best = slides.length - 1;
            counter.textContent = (best + 1) + ' / ' + slides.length;
        }
        strip.addEventListener('scroll', update, { passive: true });
        window.addEventListener('resize', update);
        slides.forEach(function(slide) {
            var img = slide.querySelector('img');
            if (img && !img.complete) img.addEventListener('load', update);
        });
        update();
    }

    try {
        findRuns().forEach(build);
    } catch (err) {
        console.error('Photo stack failed:', err);
    }
})();
"""
}
