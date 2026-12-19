import { useEffect, useState } from 'react';

/** Minimal hash router: the server serves one page, so deep links never hit the backend. */
export function currentPath(): string {
  const h = window.location.hash.replace(/^#/, '');
  // "#contact" style anchors are sections of the home page, not app routes.
  return h.startsWith('/') ? h : '/';
}

export function useRoute(): string {
  const [path, setPath] = useState(currentPath());
  useEffect(() => {
    const on = () => {
      setPath(currentPath());
      if (window.location.hash.startsWith('#/')) window.scrollTo({ top: 0 });
    };
    window.addEventListener('hashchange', on);
    return () => window.removeEventListener('hashchange', on);
  }, []);
  return path;
}

export function navigate(path: string, replace = false) {
  const url = '#' + path;
  if (replace) window.location.replace(url);
  else window.location.hash = path;
}

export function match(pattern: RegExp, path: string): string[] | null {
  const m = path.match(pattern);
  return m ? m.slice(1) : null;
}

export const routes = {
  home: '/',
  login: '/login',
  signup: '/signup',
  app: '/app',
  investigations: '/app/investigations',
  investigation: (id: string) => `/app/inv/${id}`,
  errors: '/app/errors',
  deploys: '/app/deploys',
  knowledge: '/app/knowledge',
  schedules: '/app/schedules',
  actions: '/app/actions',
  integrate: '/app/integrate',
  settings: '/app/settings',
  account: '/app/account',
  connect: '/app/connect',
  plan: '/app/plan',
  team: '/app/team',
  admin: '/app/admin',
};

export const href = (path: string) => '#' + path;
