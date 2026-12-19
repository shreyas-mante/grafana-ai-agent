import { useLayoutEffect, useRef, useState } from 'react';
import { CopyButton } from '../components/ui';

export interface Snippet { label: string; file: string; code: string }

/**
 * Tabbed code examples: a sliding tab indicator, a panel whose height glides between
 * snippets, and lines that cascade in, so switching tabs feels continuous rather than a jump.
 */
export default function DevCode({ snippets }: { snippets: Snippet[] }) {
  const [active, setActive] = useState(0);
  const tabs = useRef<(HTMLButtonElement | null)[]>([]);
  const [pill, setPill] = useState({ x: 0, y: 0, w: 0, h: 0 });
  const inner = useRef<HTMLDivElement>(null);
  const [height, setHeight] = useState<number | undefined>(undefined);

  // Slide the indicator under the active tab (and follow layout changes).
  useLayoutEffect(() => {
    const place = () => {
      const b = tabs.current[active];
      if (b) setPill({ x: b.offsetLeft, y: b.offsetTop, w: b.offsetWidth, h: b.offsetHeight });
    };
    place();
    window.addEventListener('resize', place);
    return () => window.removeEventListener('resize', place);
  }, [active]);

  // Animate the panel height to the new snippet's height.
  useLayoutEffect(() => {
    const el = inner.current;
    if (!el) return;
    setHeight(el.offsetHeight);
    if (typeof ResizeObserver === 'undefined') return;
    const ro = new ResizeObserver(() => setHeight(el.offsetHeight));
    ro.observe(el);
    return () => ro.disconnect();
  }, [active]);

  const s = snippets[active];
  const lines = s.code.split('\n');
  return (
    <div className="dev-code">
      <div className="dev-tabs" role="tablist" aria-label="Integration examples">
        <span className="dev-pill" aria-hidden="true" style={{ transform: `translate(${pill.x}px, ${pill.y}px)`, width: pill.w, height: pill.h }} />
        {snippets.map((x, i) => (
          <button key={x.label} ref={(el) => { tabs.current[i] = el; }} role="tab" id={`dev-tab-${i}`} aria-selected={i === active}
                  aria-controls="dev-panel" tabIndex={i === active ? 0 : -1} onClick={() => setActive(i)}
                  onKeyDown={(e) => {
                    if (e.key !== 'ArrowRight' && e.key !== 'ArrowLeft') return;
                    const n = (active + (e.key === 'ArrowRight' ? 1 : snippets.length - 1)) % snippets.length;
                    setActive(n);
                    tabs.current[n]?.focus();
                  }}>{x.label}</button>
        ))}
      </div>
      <div className="dev-window" id="dev-panel" role="tabpanel" aria-labelledby={`dev-tab-${active}`}>
        <div className="dev-window-bar">
          <span className="dev-dots" aria-hidden="true"><i /><i /><i /></span>
          <span key={s.file} className="dev-file">{s.file}</span>
          <CopyButton text={s.code} />
        </div>
        <div className="dev-body" style={{ height }}>
          <div ref={inner} key={active} className="dev-inner">
            <pre><code>{lines.map((l, i) => (
              <span key={i} className={`dev-line ${/^\s*(#|<!--|\/\/)/.test(l) ? 'cmt' : ''}`} style={{ '--i': Math.min(i, 24) } as React.CSSProperties}>{l || ' '}{'\n'}</span>
            ))}</code></pre>
          </div>
        </div>
      </div>
    </div>
  );
}
