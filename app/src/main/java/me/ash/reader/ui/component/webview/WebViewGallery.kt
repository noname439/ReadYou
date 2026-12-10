package me.ash.reader.ui.component.webview

/**
 * Photo stacks in the WebView reader: two or more photos in a row (no text between them) become one
 * swipeable stack of cards, the next and previous photos peeking out behind the current one, so a
 * run of photos takes the height of one. Tapping the front photo opens it as before.
 */
object WebViewGallery {

    const val STYLE: String = """
/* Photo stacks (see WebViewGallery) */
.ry-gallery {
    position: relative;
    height: min(72vw, 360px);
    margin: 1em calc(0px - var(--text-margin) + var(--img-margin)) !important;
    overflow: hidden;
    touch-action: pan-y;
    user-select: none;
    -webkit-user-select: none;
}
.ry-gallery .ry-slide {
    position: absolute;
    top: 3%;
    bottom: 3%;
    left: 15%;
    right: 15%;
    border-radius: 14px;
    overflow: hidden;
    background: rgba(127, 127, 127, 0.15);
    box-shadow: 0 2px 10px rgba(0, 0, 0, 0.2);
    will-change: transform;
}
.ry-gallery .ry-slide img {
    display: block;
    width: 100% !important;
    height: 100% !important;
    max-width: none !important;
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
    top: 6%;
    right: 17%;
    z-index: 1000;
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
// Photo stacks: two or more photos in a row become one swipeable stack of cards, with the
// neighbouring photos peeking out behind the current one, so they take little vertical space.
(function() {
    var article = document.querySelector('article') || document.body;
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
            gallery.appendChild(slide);
            if (block.node !== block.img && block.node.parentNode) block.node.parentNode.removeChild(block.node);
        });
        run.gaps.forEach(function(gap) {
            if (gap.parentNode && gap.parentNode !== gallery) gap.parentNode.removeChild(gap);
        });
        var counter = document.createElement('div');
        counter.className = 'ry-counter';
        gallery.appendChild(counter);
        wire(gallery);
    }

    function wire(gallery) {
        var slides = Array.prototype.slice.call(gallery.querySelectorAll('.ry-slide'));
        var counter = gallery.querySelector('.ry-counter');
        var index = 0;
        var startX = 0, startY = 0, dx = 0, mode = null, moved = false;

        function layout(pos, animate) {
            var w = gallery.clientWidth || 1;
            slides.forEach(function(slide, i) {
                var d = i - pos;
                var ad = Math.abs(d);
                var sign = d < 0 ? -1 : 1;
                var tx = sign * (Math.min(ad, 1) * w * 0.15 + Math.max(0, ad - 1) * w * 0.04);
                var scale = 1 - 0.1 * Math.min(ad, 2);
                slide.style.transition = animate ? 'transform 0.25s ease, opacity 0.25s ease' : 'none';
                slide.style.transform = 'translateX(' + tx + 'px) scale(' + scale + ')';
                slide.style.zIndex = String(100 - Math.round(ad * 10));
                slide.style.opacity = ad > 2.2 ? '0' : String(1 - 0.15 * Math.min(ad, 2));
                slide.style.visibility = ad > 2.5 ? 'hidden' : 'visible';
            });
            counter.textContent = (Math.round(Math.max(0, Math.min(slides.length - 1, pos))) + 1) + ' / ' + slides.length;
        }

        function go(i) {
            index = Math.max(0, Math.min(slides.length - 1, i));
            layout(index, true);
        }

        gallery.addEventListener('touchstart', function(e) {
            if (e.touches.length !== 1) return;
            startX = e.touches[0].clientX;
            startY = e.touches[0].clientY;
            dx = 0;
            mode = null;
            moved = false;
        }, { passive: true });

        gallery.addEventListener('touchmove', function(e) {
            if (e.touches.length !== 1) return;
            var mx = e.touches[0].clientX - startX;
            var my = e.touches[0].clientY - startY;
            if (mode === null && (Math.abs(mx) > 8 || Math.abs(my) > 8)) {
                mode = Math.abs(mx) > Math.abs(my) ? 'x' : 'y';
            }
            if (mode !== 'x') return;
            e.preventDefault();
            moved = true;
            dx = mx;
            var w = gallery.clientWidth * 0.6 || 1;
            var pos = index - dx / w;
            // Resist past the ends.
            if (pos < 0) pos = pos / 3;
            if (pos > slides.length - 1) pos = slides.length - 1 + (pos - slides.length + 1) / 3;
            layout(pos, false);
        }, { passive: false });

        gallery.addEventListener('touchend', function() {
            if (mode === 'x') {
                var w = gallery.clientWidth * 0.6 || 1;
                var steps = Math.round(dx / w);
                if (steps === 0 && Math.abs(dx) > 40) steps = dx < 0 ? -1 : 1;
                go(index - steps);
            }
            mode = null;
        });

        // A tap on a photo behind the front one brings it forward instead of opening it; a swipe
        // never opens a photo.
        gallery.addEventListener('click', function(e) {
            var slide = e.target.closest ? e.target.closest('.ry-slide') : null;
            var i = slides.indexOf(slide);
            if (moved || (i >= 0 && i !== index)) {
                e.preventDefault();
                e.stopPropagation();
                if (!moved && i >= 0) go(i);
                moved = false;
            }
        }, true);

        window.addEventListener('resize', function() { layout(index, false); });
        layout(0, false);
    }

    try {
        findRuns().forEach(build);
    } catch (err) {
        console.error('Photo stack failed:', err);
    }
})();
"""
}
