/** Decorative animated background for landing sections: drifting glows, a faint grid and rising sparks. */
export default function Ambient({ variant = 'a' }: { variant?: 'a' | 'b' | 'c' }) {
  return (
    <div className={`l-ambient l-ambient-${variant}`} aria-hidden="true">
      <span className="l-orb o1" />
      <span className="l-orb o2" />
      <span className="l-orb o3" />
      <span className="l-grid" />
      <span className="l-sparks">{Array.from({ length: 10 }, (_, i) => <i key={i} />)}</span>
    </div>
  );
}
