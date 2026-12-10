package me.ash.reader.ui.component.webview

/**
 * Photo strips in the WebView reader: two or more photos in a row (no text between them) become one
 * strip that pages sideways, so a run of photos takes the height of one. Each photo keeps its full
 * width and proportions, like any other photo. Photos are never hidden: the folded 图片 block of
 * an earlier test build is unwrapped.
 */
object WebViewGallery {

    const val STYLE: String = """
/* Photo strips (see WebViewGallery) */
.ry-gallery {
    position: relative;
    margin: 0.5em calc(0px - var(--text-margin) + var(--img-margin)) 0 !important;
}
.ry-gallery .ry-strip {
    display: flex;
    align-items: flex-start;
    gap: 8px;
    overflow: hidden;
    touch-action: pan-y;
    transition: height 0.25s ease;
}
.ry-gallery .ry-slide {
    position: relative;
    flex: 0 0 100%;
    width: 100%;
    border-radius: var(--img-border-radius);
    overflow: hidden;
}
.ry-gallery .ry-slide img {
    display: block;
    width: 100% !important;
    height: auto !important;
    max-width: 100% !important;
    margin: 0 !important;
    border: 0 !important;
    border-radius: 0 !important;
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
    right: 8px;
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
// Photo strips: two or more photos in a row become one horizontal strip, so they take the height of
// one photo. Each photo is shown full width at its own proportions, like any other photo; the strip
// takes the height of the photo on screen. A sideways swipe moves to the next or previous photo, like a pager: a short flick is
// enough. While a finger moves sideways on a strip, the app is told not to take the gesture for
// scrolling the page (window.RYGallery).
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

    function hold(active) {
        try {
            if (window.RYGallery) window.RYGallery.hold(active);
        } catch (err) {}
    }

    function wire(gallery) {
        var slides = Array.prototype.slice.call(gallery.querySelectorAll('.ry-slide'));
        var counter = gallery.querySelector('.ry-counter');
        var strip = gallery.querySelector('.ry-strip');
        var index = 0;
        var startX = 0, startY = 0, startTime = 0, startScroll = 0, startIndex = 0;
        var dx = 0, mode = null, moved = false;

        function maxScroll() {
            return Math.max(0, strip.scrollWidth - strip.clientWidth);
        }

        function leftFor(i) {
            var slide = slides[i];
            var left = slide.offsetLeft - (strip.clientWidth - slide.offsetWidth) / 2;
            return Math.max(0, Math.min(maxScroll(), left));
        }

        function nearest() {
            var best = 0, bestDist = Infinity;
            slides.forEach(function(slide, i) {
                var dist = Math.abs(leftFor(i) - strip.scrollLeft);
                if (dist < bestDist) { bestDist = dist; best = i; }
            });
            return best;
        }

        function update() {
            var h = slides[index].offsetHeight;
            if (h > 0) strip.style.height = h + 'px';
            counter.style.display = maxScroll() <= 2 ? 'none' : '';
            counter.textContent = (index + 1) + ' / ' + slides.length;
        }

        function go(i, smooth) {
            index = Math.max(0, Math.min(slides.length - 1, i));
            var left = leftFor(index);
            if (smooth && strip.scrollTo) strip.scrollTo({ left: left, behavior: 'smooth' });
            else strip.scrollLeft = left;
            update();
        }

        strip.addEventListener('touchstart', function(e) {
            if (e.touches.length !== 1) return;
            startX = e.touches[0].clientX;
            startY = e.touches[0].clientY;
            startTime = Date.now();
            startScroll = strip.scrollLeft;
            startIndex = nearest();
            dx = 0;
            mode = null;
            moved = false;
            hold(true);
        }, { passive: true });

        strip.addEventListener('touchmove', function(e) {
            if (e.touches.length !== 1) return;
            var mx = e.touches[0].clientX - startX;
            var my = e.touches[0].clientY - startY;
            if (mode === null && (Math.abs(mx) > 6 || Math.abs(my) > 6)) {
                mode = Math.abs(mx) >= Math.abs(my) ? 'x' : 'y';
                if (mode === 'y') hold(false);
            }
            if (mode !== 'x') return;
            e.preventDefault();
            moved = true;
            dx = mx;
            strip.scrollLeft = startScroll - dx;
        }, { passive: false });

        function end() {
            if (mode === 'x') {
                var dt = Math.max(1, Date.now() - startTime);
                var fast = Math.abs(dx) / dt > 0.25;
                var target = startIndex;
                if (Math.abs(dx) > 30 || (fast && Math.abs(dx) > 10)) target = startIndex + (dx < 0 ? 1 : -1);
                go(target, true);
            }
            mode = null;
            hold(false);
        }
        strip.addEventListener('touchend', end);
        strip.addEventListener('touchcancel', end);

        // A swipe never opens a photo.
        strip.addEventListener('click', function(e) {
            if (moved) {
                e.preventDefault();
                e.stopPropagation();
                moved = false;
            }
        }, true);

        window.addEventListener('resize', function() { go(index, false); });
        slides.forEach(function(slide) {
            var img = slide.querySelector('img');
            if (img && !img.complete) img.addEventListener('load', function() { go(index, false); });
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
