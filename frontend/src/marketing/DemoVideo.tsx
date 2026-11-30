import { useEffect, useRef, useState } from 'react';
import { Icon } from '../components/Icon';

/** The product tour video. Nothing is downloaded until someone presses play. */
export default function DemoVideo() {
  const video = useRef<HTMLVideoElement>(null);
  const box = useRef<HTMLDivElement>(null);
  const [started, setStarted] = useState(false);
  const [preload, setPreload] = useState<'none' | 'metadata' | 'auto'>('none');

  // Fetch the small header when the player comes near the screen, so playback starts instantly.
  useEffect(() => {
    const el = box.current;
    if (!el || typeof IntersectionObserver === 'undefined') { setPreload('metadata'); return; }
    const io = new IntersectionObserver((es) => { if (es.some((e) => e.isIntersecting)) { setPreload((p) => (p === 'none' ? 'metadata' : p)); io.disconnect(); } }, { rootMargin: '800px 0px' });
    io.observe(el);
    return () => io.disconnect();
  }, []);

  const play = () => {
    const v = video.current;
    if (!v) return;
    setStarted(true);
    v.play().catch(() => { /* the browser may need another tap; controls are shown */ });
  };

  useEffect(() => {
    const onRequest = () => play();
    window.addEventListener('pa-play-demo', onRequest);
    return () => window.removeEventListener('pa-play-demo', onRequest);
  }, []);

  return (
    <div ref={box} className={`l-video ${started ? 'started' : ''}`} onPointerEnter={() => setPreload('auto')}>
      <video
        ref={video}
        controls={started}
        preload={preload}
        playsInline
        poster="/media/pulseagent-demo-poster.jpg"
        aria-label="PulseAgent product tour: from a failing API to the exact line, author, commit and fix"
        onPlay={() => setStarted(true)}
      >
        <source src="/media/pulseagent-demo.mp4" type="video/mp4" />
      </video>
      {!started && (
        <button className="l-video-play" onClick={play} aria-label="Play the product tour (1 minute 33 seconds, with narration)">
          <span className="l-video-play-icon"><Icon name="play" size={30} /></span>
          <span className="l-video-play-text">Watch the tour <em>1:33</em></span>
        </button>
      )}
    </div>
  );
}
