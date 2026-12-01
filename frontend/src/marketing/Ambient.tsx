import { useEffect, useRef } from 'react';

/**
 * Decorative animated background for landing sections: drifting glows, a faint grid and rising sparks.
 * Animations run only while the section is on screen, so a long page stays smooth.
 */
export default function Ambient({ variant = 'a' }: { variant?: 'a' | 'b' | 'c' }) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = ref.current;
    if (!el || typeof IntersectionObserver === 'undefined') { el?.classList.add('on'); return; }
    const io = new IntersectionObserver(([e]) => el.classList.toggle('on', e.isIntersecting), { rootMargin: '100px 0px' });
    io.observe(el);
    return () => io.disconnect();
  }, []);
  return (
    <div ref={ref} className={`l-ambient l-ambient-${variant}`} aria-hidden="true">
      <span className="l-orb o1" />
      <span className="l-orb o2" />
      <span className="l-orb o3" />
      <span className="l-grid" />
      <span className="l-sparks">{Array.from({ length: 5 }, (_, i) => <i key={i} />)}</span>
    </div>
  );
}
