# tootouch.app

Static site for Too-Touch (en, uk, ru), published by GitHub Pages from this branch.

Rebuild: edit `_build/site_text.py` (copy) or `_build/build_site2.py` (layout), then from a checkout of `main`
(for PRIVACY.md and docs/play/graphics):

    python3 _build/build_site2.py <path-to-main-checkout> _build <out-dir>

and copy `<out-dir>` over this branch, keeping `_build/`.
