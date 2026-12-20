import { useEffect, useRef, useState } from 'react'
import { Link, useLocation, useNavigate } from 'react-router-dom'

import DeleteAccountDialog from '../account/DeleteAccountDialog.jsx'
import { useAuth } from '../auth/AuthProvider.jsx'
import PreferencesFields from '../preferences/PreferencesFields.jsx'
import { optionalConsents } from '../privacy/consentChoices.js'
import PrivacyNotice from '../privacy/PrivacyNotice.jsx'
import { saveConsent, savePreferences, saveTimezone } from '../privacy/privacyApi.js'
import { usePrivacyData } from '../privacy/usePrivacyData.js'
import WorkspaceLayout, { LoadingPanel } from '../privacy/WorkspaceLayout.jsx'
import NotificationSettings from '../notifications/NotificationSettings.jsx'
import AnalyticsChoice from './AnalyticsChoice.jsx'
import EmailVerificationStatus from '../verification/EmailVerificationStatus.jsx'

function SettingsContent({ data, client, logout, deleteAccount }) {
  const navigate = useNavigate()
  const { hash } = useLocation()
  const [preferences, setPreferences] = useState(data.preferences)
  const [savedTimezone, setSavedTimezone] = useState(data.preferences.timezone)
  const [consent, setConsent] = useState(data.consent)
  const [operation, setOperation] = useState(null)
  const [message, setMessage] = useState(null)
  const [deleting, setDeleting] = useState(false)
  const active = useRef(false)
  const deleteButton = useRef(null)

  async function act(name, action, successMessage) {
    if (active.current) return
    active.current = true
    setOperation(name)
    setMessage(null)
    try {
      await action()
      if (successMessage) setMessage({ text: successMessage })
    } catch (failure) {
      setMessage({ error: true, text: failure.response?.data?.fieldErrors?.timezone
        ?? failure.response?.data?.fieldErrors?.policyVersion
        ?? 'We could not save this change. Check your connection and try again.' })
    } finally {
      active.current = false
      setOperation(null)
    }
  }

  function updatePreferences(event) {
    event.preventDefault()
    void act('preferences', async () => {
      const saved = privacyAccepted ? await saveTimezone(client, preferences.timezone) : await savePreferences(client, preferences)
      setPreferences(saved)
      setSavedTimezone(saved.timezone)
    }, 'Preferences saved.')
  }

  function updateConsent(type, granted, title) {
    void act(type, async () => setConsent(await saveConsent(client, type, granted, consent.policyVersion)),
      granted ? title + ' permission granted.' : title + ' permission withdrawn.')
  }

  function closeDeleteDialog() {
    setDeleting(false)
    requestAnimationFrame(() => deleteButton.current?.focus())
  }

  const privacyAccepted = consent.consents.PRIVACY_POLICY.currentVersionAccepted

  useEffect(() => {
    if (hash === '#notification-preferences' || hash === '#email-verification') {
      document.getElementById(hash.slice(1))?.scrollIntoView?.()
    }
  }, [hash, privacyAccepted])

  return (
    <>
      <header className="app-page-heading">
        <h1>Settings</h1>
        <p>Manage your profile, reminders, and privacy preferences.</p>
      </header>
      {message && <p className="workspace-message" role={message.error ? 'alert' : 'status'}>{message.text}</p>}
      <section className="workspace-card">
        <h2>Profile</h2>
        <dl className="workspace-profile">
          <div><dt>Name</dt><dd>{data.profile.name}</dd></div>
          <div><dt>Email</dt><dd>{data.profile.email}</dd></div>
          <div><dt>Account created</dt>
            <dd><time dateTime={data.profile.createdAt}>{new Date(data.profile.createdAt).toLocaleDateString()}</time></dd></div>
        </dl>
        <EmailVerificationStatus client={client} />
      </section>
      <section className="workspace-card">
        <h2>Preferences</h2>
        <form onSubmit={updatePreferences} aria-busy={operation === 'preferences'}>
          <PreferencesFields value={preferences} onChange={setPreferences} disabled={Boolean(operation)} showReminders={!privacyAccepted} />
          <button type="submit" className="workspace-action" disabled={Boolean(operation)}>
            {operation === 'preferences' ? 'Saving…' : 'Save preferences'}
          </button>
        </form>
      </section>
      {privacyAccepted && <NotificationSettings client={client} timezone={savedTimezone}
        onSaved={choices => setPreferences(current => ({ ...current, weeklyReportEnabled: choices.weekly,
          monthlyReportEnabled: choices.monthly, notificationsEnabled: choices.inApp }))} />}
      <section className="workspace-card">
        <h2>Privacy and consent</h2>
        <p>Privacy notice version {consent.policyVersion} · {privacyAccepted ? 'Acknowledged' : 'Acknowledgement required'}</p>
        <PrivacyNotice version={consent.policyVersion} />
        {!privacyAccepted && <Link to="/onboarding" className="workspace-text-button">Review privacy and finish setup</Link>}
        {privacyAccepted && <AnalyticsChoice client={client} />}
        {optionalConsents.map(({ type, title, description, disabled }) => {
          const granted = consent.consents[type].granted
          const action = granted ? 'Withdraw ' : 'Grant '
          return (
            <div key={type} className="workspace-consent-choice">
              <h3>{title} · {granted ? 'Granted' : 'Off'}</h3>
              <p className="workspace-hint">{description}</p>
              {!granted && <p className="workspace-hint">{disabled}</p>}
              <button type="button" className="workspace-text-button mt-2" disabled={Boolean(operation)}
                onClick={() => updateConsent(type, !granted, title)}>{action + title}</button>
            </div>
          )
        })}
      </section>
      <section className="workspace-card">
        <h2>Account management</h2>
        <div className="workspace-actions">
          <button type="button" className="workspace-text-button" disabled={Boolean(operation)}
            onClick={() => { void act('logout', logout) }}>{operation === 'logout' ? 'Signing out…' : 'Sign out'}</button>
          <button type="button" ref={deleteButton} className="workspace-text-button workspace-danger" disabled={Boolean(operation)}
            onClick={() => setDeleting(true)}>Delete account</button>
        </div>
      </section>
      {deleting && <DeleteAccountDialog onCancel={closeDeleteDialog} onDelete={async (credentials) => {
        await deleteAccount(credentials)
        navigate('/', { replace: true })
      }} />}
    </>
  )
}

export default function SettingsPage() {
  const { client, logout, deleteAccount } = useAuth()
  const data = usePrivacyData(client, true)

  return (
    <WorkspaceLayout title="Settings" notifications={data.status === 'ready' && data.consent.consents.PRIVACY_POLICY.currentVersionAccepted}>
      {data.status === 'ready' ? <SettingsContent data={data} client={client} logout={logout} deleteAccount={deleteAccount} />
        : <LoadingPanel loading={data.status === 'loading'} retry={data.reload} />}
    </WorkspaceLayout>
  )
}
