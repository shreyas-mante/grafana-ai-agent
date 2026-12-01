import { useState, type FormEvent } from 'react';
import { useFeedback } from '../../components/Feedback';
import { Alert, Button, Card, CardHeader, PageHeader, TextInput } from '../../components/ui';
import { api } from '../../lib/api';
import { useDocumentTitle } from '../../lib/hooks';
import type { Me } from '../../lib/types';

/** The signed-in person's own account: change password. Available to every member, not just owners. */
export default function Account({ me }: { me: Me }) {
  useDocumentTitle('Account');
  const { toast } = useFeedback();
  const viaKey = me.name.startsWith('API key:');
  const firstPassword = me.hasPassword === false; // signed up with Google, no password yet
  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const [confirmNext, setConfirmNext] = useState('');
  const [errors, setErrors] = useState<{ current?: string; next?: string; confirm?: string; form?: string }>({});
  const [saving, setSaving] = useState(false);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const err: typeof errors = {};
    if (!current && !firstPassword) err.current = 'Enter your current password';
    if (next.length < 12) err.next = 'Use at least 12 characters';
    else if (next === current) err.next = 'Choose a password different from your current one';
    if (confirmNext !== next) err.confirm = "The passwords don't match";
    setErrors(err);
    if (Object.keys(err).length) return;
    setSaving(true);
    try {
      await api('/api/auth/password', 'POST', { currentPassword: firstPassword ? null : current, newPassword: next });
      setCurrent(''); setNext(''); setConfirmNext('');
      toast(firstPassword ? 'Password set. You can now also sign in with your email.' : 'Password changed. Other sessions were signed out.');
      if (firstPassword) window.setTimeout(() => window.location.reload(), 1200);
    } catch (ex: any) {
      const msg: string = ex.message || 'Could not change the password';
      setErrors(msg.startsWith('Your current password') ? { current: msg } : { form: msg });
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="page fade-in">
      <PageHeader title="Account" description={`Signed in as ${me.name}`} />
      <Card as="form" onSubmit={submit} noValidate style={{ maxWidth: 560 }}>
        <CardHeader title={firstPassword ? 'Set a password' : 'Change password'} icon="lock"
                    subtitle={firstPassword ? 'You sign in with Google. Add a password to also sign in with your email.' : 'Signs you out everywhere else. This browser stays signed in.'} />
        <div className="card-body form-grid">
          {viaKey ? (
            <Alert tone="info">You're signed in with an API key, which has no password. Sign in with your email to change your password.</Alert>
          ) : (
            <>
              {errors.form && <Alert tone="bad">{errors.form}</Alert>}
              {!firstPassword && (
                <TextInput label="Current password" type="password" icon="lock" autoComplete="current-password" maxLength={128}
                           value={current} error={errors.current} onChange={(e) => { setCurrent(e.target.value); setErrors({}); }} />
              )}
              <TextInput label="New password" type="password" icon="key" autoComplete="new-password" maxLength={128}
                         hint="At least 12 characters. A few random words with a number is strong and easy to remember."
                         value={next} error={errors.next} onChange={(e) => { setNext(e.target.value); setErrors({}); }} />
              <TextInput label="Confirm new password" type="password" icon="key" autoComplete="new-password" maxLength={128}
                         value={confirmNext} error={errors.confirm} onChange={(e) => { setConfirmNext(e.target.value); setErrors({}); }} />
            </>
          )}
        </div>
        {!viaKey && (
          <div className="card-footer row"><span className="spacer" /><Button type="submit" variant="primary" icon="lock" loading={saving}>{firstPassword ? 'Set password' : 'Change password'}</Button></div>
        )}
      </Card>
    </div>
  );
}
