import { useState } from 'react';
import { Icon } from '../components/Icon';

/** FAQ: one question open at a time, answers glide open, plus a direct line to the developer. */
export default function Faq({ items }: { items: { q: string; a: string }[] }) {
  const [open, setOpen] = useState<number | null>(0);
  return (
    <section id="faq" className="l-section">
      <div className="l-container l-faq-wrap">
        <div className="l-faq-side">
          <div className="l-section-head left">
            <span className="l-kicker">FAQ</span>
            <h2>Questions, answered</h2>
            <p>Everything teams ask before they connect PulseAgent to production.</p>
          </div>
          <div className="l-faq-help">
            <div className="l-faq-help-icon"><Icon name="message" size={18} /></div>
            <div>
              <h3>Still have a question?</h3>
              <p>Write to the developer directly. Replies usually within a day.</p>
              <a className="btn btn-sm btn-primary" href="mailto:shreyas.mante@gmail.com?subject=PulseAgent question"><Icon name="mail" size={14} />Email us</a>
            </div>
          </div>
        </div>
        <div className="l-faq">
          {items.map((f, i) => {
            const isOpen = open === i;
            return (
              <div key={f.q} className={`l-faq-item ${isOpen ? 'open' : ''}`}>
                <h3>
                  <button id={`faq-q-${i}`} aria-expanded={isOpen} aria-controls={`faq-a-${i}`} onClick={() => setOpen(isOpen ? null : i)}>
                    <span className="l-faq-num">{String(i + 1).padStart(2, '0')}</span>
                    <span className="l-faq-q">{f.q}</span>
                    <span className="l-faq-toggle" aria-hidden="true"><i /><i /></span>
                  </button>
                </h3>
                <div id={`faq-a-${i}`} role="region" aria-labelledby={`faq-q-${i}`} className="l-faq-a" inert={!isOpen}>
                  <div><p>{f.a}</p></div>
                </div>
              </div>
            );
          })}
        </div>
      </div>
    </section>
  );
}
