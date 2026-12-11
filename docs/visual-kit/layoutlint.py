#!/usr/bin/env python3
# 사용법: python3 docs/visual-kit/layoutlint.py docs/notes/<주제>/visual.html — SPEC 8-1절 레이아웃 검사
import re,sys,collections
KIT=r'(main|figure|figcaption|\.multiples|\.reveal|details|summary|pre|\.wide|\.controls|\.result|\.cost|button|\.chip|table|th|td|h1|h2|h3|\.legend|\.choices|\.big|\.step|\.stepper|\.hbars|ol\.log|\.seg|canvas|\.cover|\.lede)\b'
PROPS=r'(margin|padding|width|max-width|min-width|font-size|border-radius|line-height|font-family)\s*:'
for f in sys.argv[1:]:
    s=open(f).read(); out=[]
    styles=re.findall(r'<style>(.*?)</style>',s,re.S)
    for css in styles:
        for sel,body in re.findall(r'([^{}]+)\{([^{}]*)\}',css):
            sel=sel.strip()
            if sel.startswith('@'): continue
            if re.search(KIT,sel) and re.search(PROPS,body):
                out.append(f'STYLE-OVERRIDE  {sel[:60]} {{ {body.strip()[:70]} }}')
        for m in re.findall(r'#[0-9a-fA-F]{3,8}\b',css): out.append(f'HEX-IN-STYLE {m}')
    inl=collections.Counter()
    for m in re.finditer(r'style="([^"]*)"',s):
        v=m.group(1)
        if re.search(r'(margin|padding|max-width|font-size|border-radius|#[0-9a-f]{3,6}\b|rgb\()',v): inl[v[:60]]+=1
    for v,c in inl.most_common(): out.append(f'INLINE x{c}  style="{v}"')
    w=len(re.findall(r'class="[^"]*\bwide\b',s))
    if w: out.append(f'WIDE-CLASS x{w} (이제 무의미 — 제거)')
    js=re.findall(r'<script>(.*?)</script>',s,re.S)
    hexjs=set(re.findall(r"['\"]#[0-9a-fA-F]{3,8}['\"]",''.join(js)))
    if hexjs: out.append(f'HEX-IN-JS {sorted(hexjs)[:8]}')
    print(f'## {f}  ({len(out)})'); print('\n'.join('  '+o for o in out[:40]))
