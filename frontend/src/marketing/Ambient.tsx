import { useEffect, useRef } from 'react';

/**
 * Decorative animated background: drifting glows and rising sparks.
 * `fixed` renders one seamless layer behind the whole page (no section seams);
 * otherwise it fills its parent and animates only while on screen.
 */
export default function Ambient({ variant = 'a', fixed = false }: { variant?: 'a' | 'b' | 'c'; fixed?: boolean }) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    if (fixed || typeof IntersectionObserver === 'undefined') { el.classList.add('on'); return; }
    const io = new IntersectionObserver(([e]) => el.classList.toggle('on', e.isIntersecting), { rootMargin: '100px 0px' });
    io.observe(el);
    return () => io.disconnect();
  }, [fixed]);
  return (
    <div ref={ref} className={`l-ambient l-ambient-${variant} ${fixed ? 'l-ambient-fixed' : ''}`} aria-hidden="true">
      <span className="l-orb o1" />
      <span className="l-orb o2" />
      <span className="l-orb o3" />
      <span className="l-sparks">{Array.from({ length: 5 }, (_, i) => <i key={i} />)}</span>
    </div>
  );
}
