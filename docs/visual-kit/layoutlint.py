#!/usr/bin/env python3
# 사용법: python3 docs/visual-kit/layoutlint.py docs/notes/<주제>/visual.html — SPEC 8-1절 레이아웃 검사 (0건이 아니면 종료 코드 1)
import re,sys,collections
from html.parser import HTMLParser
VOID={'br','img','input','meta','link','hr','wbr','source','col','area','embed','param','track'}
class Warn(HTMLParser):
    """경고(WARN) 검사 — 0건 기준에는 세지 않아요.
    ① ol.steps > li · .legend.row > span 안에 요소가 2개 이상: 예전 킷(flex)에서 좁은 폭이면 글이 칸으로 쪼개졌어요.
       지금 킷은 block · inline-block 이라 괜찮지만, 같은 부품을 flex 로 바꾸면 다시 깨지니 확인용으로 남겨요.
    ② SVG viewBox 폭 > 400: 휴대폰 본문 폭(약 330px)에 넣으면 글자가 0.8배 아래로 줄어요(13px → 10px 안팎)."""
    def __init__(s):
        super().__init__(); s.stack=[]; s.out=[]
    def handle_starttag(s,tag,attrs):
        a=dict(attrs); cls=(a.get('class') or '').split()
        if tag=='svg' and a.get('viewbox'):
            v=a['viewbox'].replace(',',' ').split()
            if len(v)==4 and float(v[2])>400: s.out.append(f'WARN-SVG-VIEWBOX 폭 {v[2]} > 400  {(a.get("id") or a.get("class") or "")[:30]} (휴대폰에서 글자가 {330/float(v[2]):.2f}배)')
        if s.stack:
            top=s.stack[-1]
            if top['watch']: top['kids']+=1
        par=s.stack[-1] if s.stack else None
        watch=(tag=='li' and par is not None and par['tag']=='ol' and 'steps' in par['cls']) or \
              (tag=='span' and par is not None and 'legend' in par['cls'] and 'row' in par['cls'])
        if tag in VOID: return
        s.stack.append({'tag':tag,'cls':cls,'watch':watch,'kids':0,'line':s.getpos()[0]})
    def handle_endtag(s,tag):
        while s.stack:
            n=s.stack.pop()
            if n['watch'] and n['kids']>=2:
                what='ol.steps > li' if n['tag']=='li' else '.legend.row > span'
                s.out.append(f'WARN-MIXED-INLINE {what} 안 요소 {n["kids"]}개 ({n["line"]}행)')
            if n['tag']==tag: break
KIT=r'(main|figure|figcaption|\.multiples|\.reveal|details|summary|pre|\.wide|\.controls|\.result|\.cost|button|\.chip|table|th|td|h1|h2|h3|\.legend|\.choices|\.big|\.step|\.stepper|\.hbars|ol\.log|\.seg|canvas|\.cover|\.lede)\b'
PROPS=r'(margin|padding|width|max-width|min-width|font-size|border-radius|line-height|font-family)\s*:'
total=0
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
    w=Warn(); w.feed(s); warns=w.out
    total+=len(out)
    print(f'## {f}  ({len(out)})' + (f'  경고 {len(warns)}' if warns else '')); print('\n'.join('  '+o for o in out[:40]+warns[:20]))
# 0건 기준에 드는 것(경고 말고)이 하나라도 있으면 종료 코드 1 — docs/tools/notecheck.py · CI가 이걸 본다
sys.exit(1 if total else 0)
