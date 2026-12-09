import { Icon, type IconName } from '../components/Icon';
import { href, routes } from '../lib/router';

/** Public pricing. Numbers mirror backend billing/Plan.java. */
const PLANS: { id: string; name: string; price: string; tagline: string; cta: string; popular?: boolean; points: [IconName, string][] }[] = [
  {
    id: 'free', name: 'Free', price: '₹0', tagline: 'Try Linecause on a side project.', cta: 'Start free',
    points: [['sparkles', 'About 5 AI investigations a month'], ['search', '30 investigations a month'], ['user', '1 member'], ['check', 'Core features'], ['shield', 'Bring your own AI key for unlimited AI']],
  },
  {
    id: 'pro', name: 'Pro', price: '₹899', tagline: 'Everything, for a growing team.', cta: 'Start with Pro', popular: true,
    points: [['sparkles', 'About 100 AI investigations a month'], ['search', '500 investigations a month'], ['users', 'Up to 5 members'], ['check', 'Every feature included'], ['bell', 'Slack alerts and scheduled checks']],
  },
  {
    id: 'team', name: 'Team', price: '₹2,499', tagline: 'For teams running many services.', cta: 'Start with Team',
    points: [['sparkles', 'About 500 AI investigations a month'], ['search', '3,000 investigations a month'], ['users', 'Up to 50 members'], ['check', 'Every feature included'], ['mail', 'Priority email support']],
  },
];

export default function Pricing({ signedIn }: { signedIn: boolean }) {
  return (
    <section id="pricing" className="l-section">
      <div className="l-container">
        <div className="l-section-head">
          <span className="l-kicker">Pricing</span>
          <h2>Simple pricing. Every feature on every paid plan.</h2>
          <p>Start free in a minute with Google. Upgrade with UPI when you need more AI and teammates. Prices are per workspace, per month.</p>
        </div>
        <p className="l-swipe-note" aria-hidden="true">Swipe to see more<Icon name="arrowRight" size={13} /></p>
        <div className="l-pricing">
          {PLANS.map((p) => (
            <div key={p.id} className={`l-price ${p.popular ? 'popular' : ''}`}>
              {p.popular && <span className="plan-ribbon">Most popular</span>}
              <h3>{p.name}</h3>
              <p className="l-price-tag">{p.tagline}</p>
              <div className="plan-price"><b>{p.price}</b><span>/month</span></div>
              <ul className="plan-list">
                {p.points.map(([icon, text]) => <li key={text}><Icon name={icon} size={15} />{text}</li>)}
              </ul>
              <a className={`btn btn-lg btn-block ${p.popular ? 'btn-primary' : ''}`} href={href(signedIn ? routes.plan : routes.signup)}>{signedIn ? 'Choose plan' : p.cta}</a>
            </div>
          ))}
        </div>
        <p className="l-price-note">Pay by UPI (GPay, PhonePe, Paytm, BHIM). Plans run for 30 days; renew anytime. Questions? <a href="mailto:shreyas.mante@gmail.com?subject=Linecause pricing">Email us</a>.</p>
      </div>
    </section>
  );
}
