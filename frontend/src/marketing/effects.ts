import { useEffect } from 'react';

/** True when the device has a mouse-like pointer and the user has not asked for less motion. */
function richPointer() {
  return window.matchMedia('(hover: hover) and (pointer: fine)').matches
    && !window.matchMedia('(prefers-reduced-motion: reduce)').matches;
}

/**
 * 3D tilt with a light glare that follows the cursor. Only transform and CSS variables change,
 * once per animation frame, so it stays smooth.
 */
export function useTilt(selector: string, maxDeg = 6) {
  useEffect(() => {
    if (!richPointer()) return;
    const els = Array.from(document.querySelectorAll<HTMLElement>(selector));
    const cleanups = els.map((el) => {
      el.classList.add('tilt');
      let frame = 0;
      let leaveTimer = 0;
      const move = (e: PointerEvent) => {
        cancelAnimationFrame(frame);
        frame = requestAnimationFrame(() => {
          const r = el.getBoundingClientRect();
          const x = (e.clientX - r.left) / r.width;
          const y = (e.clientY - r.top) / r.height;
          el.style.setProperty('--rx', `${((0.5 - y) * maxDeg * 2).toFixed(2)}deg`);
          el.style.setProperty('--ry', `${((x - 0.5) * maxDeg * 2).toFixed(2)}deg`);
          el.style.setProperty('--mx', `${(x * 100).toFixed(1)}%`);
          el.style.setProperty('--my', `${(y * 100).toFixed(1)}%`);
        });
      };
      const enter = () => { window.clearTimeout(leaveTimer); el.classList.remove('tilt-out'); el.classList.add('tilting'); };
      const leave = () => {
        cancelAnimationFrame(frame);
        el.style.setProperty('--rx', '0deg');
        el.style.setProperty('--ry', '0deg');
        el.classList.add('tilt-out');
        leaveTimer = window.setTimeout(() => el.classList.remove('tilting', 'tilt-out'), 550);
      };
      el.addEventListener('pointerenter', enter);
      el.addEventListener('pointermove', move);
      el.addEventListener('pointerleave', leave);
      return () => {
        cancelAnimationFrame(frame);
        window.clearTimeout(leaveTimer);
        el.removeEventListener('pointerenter', enter);
        el.removeEventListener('pointermove', move);
        el.removeEventListener('pointerleave', leave);
        el.classList.remove('tilt', 'tilting', 'tilt-out');
      };
    });
    return () => cleanups.forEach((c) => c());
  }, [selector, maxDeg]);
}

/** A soft light that follows the cursor across an element (used to light up grid borders). */
export function useSpotlight(selector: string) {
  useEffect(() => {
    if (!richPointer()) return;
    const els = Array.from(document.querySelectorAll<HTMLElement>(selector));
    const cleanups = els.map((el) => {
      let frame = 0;
      const move = (e: PointerEvent) => {
        cancelAnimationFrame(frame);
        frame = requestAnimationFrame(() => {
          const r = el.getBoundingClientRect();
          el.style.setProperty('--sx', `${Math.round(e.clientX - r.left)}px`);
          el.style.setProperty('--sy', `${Math.round(e.clientY - r.top)}px`);
        });
      };
      const leave = () => { cancelAnimationFrame(frame); el.style.setProperty('--sx', '-9999px'); el.style.setProperty('--sy', '-9999px'); };
      el.addEventListener('pointermove', move);
      el.addEventListener('pointerleave', leave);
      return () => { cancelAnimationFrame(frame); el.removeEventListener('pointermove', move); el.removeEventListener('pointerleave', leave); };
    });
    return () => cleanups.forEach((c) => c());
  }, [selector]);
}

const GLYPHS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789#$%&*<>/';

/** Section labels decode from random characters into their text the first time they scroll into view. */
export function useScramble(selector: string) {
  useEffect(() => {
    if (typeof IntersectionObserver === 'undefined') return;
    if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    const els = Array.from(document.querySelectorAll<HTMLElement>(selector));
    const timers: number[] = [];
    const io = new IntersectionObserver((entries) => {
      for (const e of entries) {
        if (!e.isIntersecting) continue;
        const el = e.target as HTMLElement;
        io.unobserve(el);
        const text = el.dataset.text || el.textContent || '';
        el.dataset.text = text;
        el.setAttribute('aria-label', text);
        const start = performance.now();
        const duration = 700;
        const tick = (now: number) => {
          const p = Math.min(1, (now - start) / duration);
          const fixed = Math.floor(p * text.length);
          let out = text.slice(0, fixed);
          for (let i = fixed; i < text.length; i++) out += text[i] === ' ' ? ' ' : GLYPHS[(Math.random() * GLYPHS.length) | 0];
          el.textContent = out;
          if (p < 1) timers.push(requestAnimationFrame(tick));
        };
        timers.push(requestAnimationFrame(tick));
      }
    }, { threshold: 0.6 });
    els.forEach((el) => io.observe(el));
    return () => {
      io.disconnect();
      timers.forEach(cancelAnimationFrame);
      els.forEach((el) => { if (el.dataset.text) el.textContent = el.dataset.text; });
    };
  }, [selector]);
}
