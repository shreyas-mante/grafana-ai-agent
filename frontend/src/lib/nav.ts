import type { IconName } from '../components/Icon';
import { routes } from './router';

export interface NavTab { label: string; path: string; owner?: boolean }
export interface NavSection { id: string; label: string; icon: IconName; path: string; tabs: NavTab[] }

/** The whole app in four places. Each section's pages share one tab bar. */
export const SECTIONS: NavSection[] = [
  { id: 'home', label: 'Home', icon: 'home', path: routes.app, tabs: [] },
  {
    id: 'incidents', label: 'Incidents', icon: 'alert', path: routes.investigations,
    tabs: [
      { label: 'Investigations', path: routes.investigations },
      { label: 'Errors', path: routes.errors },
      { label: 'Deploys', path: routes.deploys },
      { label: 'Approvals', path: routes.actions },
      { label: 'Schedules', path: routes.schedules },
    ],
  },
  {
    id: 'connect', label: 'Connect', icon: 'plug', path: routes.connect,
    tabs: [
      { label: 'Connections', path: routes.connect },
      { label: 'Add to your app', path: routes.integrate },
      { label: 'Runbooks', path: routes.knowledge },
    ],
  },
  {
    id: 'settings', label: 'Settings', icon: 'settings', path: routes.plan,
    tabs: [
      { label: 'Plan & usage', path: routes.plan },
      { label: 'Team', path: routes.team, owner: true },
      { label: 'Account', path: routes.account },
      { label: 'Advanced', path: routes.settings, owner: true },
    ],
  },
];

export function sectionFor(path: string): NavSection | undefined {
  if (path.startsWith('/app/inv/')) return SECTIONS[1];
  return SECTIONS.find((s) => s.path === path || s.tabs.some((t) => t.path === path));
}
