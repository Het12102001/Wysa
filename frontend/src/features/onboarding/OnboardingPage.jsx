import { useRef, useState } from 'react'
import { ArrowRight, Check } from 'lucide-react'
import { Link, Navigate } from 'react-router-dom'

import { useAuth } from '../auth/AuthProvider.jsx'
import PreferencesFields from '../preferences/PreferencesFields.jsx'
import { optionalConsents } from '../privacy/consentChoices.js'
import PrivacyNotice from '../privacy/PrivacyNotice.jsx'
import { saveConsent, savePreferences } from '../privacy/privacyApi.js'
import { usePrivacyData } from '../privacy/usePrivacyData.js'
import WorkspaceLayout, { LoadingPanel } from '../privacy/WorkspaceLayout.jsx'

function OnboardingSteps({ client, initialPreferences, initialConsent }) {
  const [step, setStep] = useState(1)
  const [acknowledged, setAcknowledged] = useState(false)
  const [selected, setSelected] = useState(() => Object.fromEntries(
    optionalConsents.map(({ type }) => [type, initialConsent.consents[type].granted]),
  ))
  const [values, setValues] = useState(initialPreferences)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const saving = useRef(false)
  const consent = useRef(initialConsent)
  const heading = useRef(null)

  function changeStep(next) {
    setError('')
    setStep(next)
    requestAnimationFrame(() => heading.current?.focus())
  }

  async function finish(event) {
    event.preventDefault()
    if (saving.current) return
    saving.current = true
    setBusy(true)
    setError('')
    try {
      await savePreferences(client, values)
      for (const { type } of optionalConsents) {
        if (selected[type] !== consent.current.consents[type].granted) {
          consent.current = await saveConsent(client, type, selected[type], consent.current.policyVersion)
        }
      }
      await saveConsent(client, 'PRIVACY_POLICY', true, consent.current.policyVersion)
      changeStep(4)
    } catch (failure) {
      setError(failure.response?.data?.fieldErrors?.timezone
        ?? failure.response?.data?.fieldErrors?.policyVersion
        ?? 'We could not save onboarding. Your choices are still here. Try again.')
    } finally {
      saving.current = false
      setBusy(false)
    }
  }

  return (
    <section className="workspace-card">
      {step < 4 && <p className="workspace-hint">Setup · Step {step} of 3</p>}
      {step === 1 && (
        <>
          <h1 ref={heading} tabIndex={-1}>Welcome to MindReflect AI</h1>
          <p>Set up a space to reflect on your conversations and moods as features become available.</p>
          <p className="workspace-hint">This wellness prototype offers space for reflection. For diagnosis, treatment,
            or urgent help, turn to qualified professionals or local emergency services.</p>
          <div className="workspace-actions">
            <button type="button" className="workspace-action" onClick={() => changeStep(2)}>Continue <ArrowRight size={17} /></button>
          </div>
        </>
      )}
      {step === 2 && (
        <>
          <h1 ref={heading} tabIndex={-1}>Privacy and consent</h1>
          <PrivacyNotice version={initialConsent.policyVersion} />
          <label className="workspace-check">
            <input type="checkbox" checked={acknowledged} onChange={(event) => setAcknowledged(event.target.checked)} />
            <span>I acknowledge the privacy notice</span>
          </label>
          <h2>Optional AI permissions</h2>
          {optionalConsents.map(({ type, title, description }) => (
            <div key={type} className="workspace-consent-choice">
              <label className="workspace-check">
                <input type="checkbox" checked={selected[type]}
                  onChange={(event) => setSelected((current) => ({ ...current, [type]: event.target.checked }))} />
                <span>{title}</span>
              </label>
              <p className="workspace-hint">{description}</p>
            </div>
          ))}
          <p className="workspace-hint">You can continue with all optional permissions off.</p>
          {error && <p role="alert" className="workspace-message">{error}</p>}
          <div className="workspace-actions">
            <button type="button" className="workspace-text-button" onClick={() => changeStep(1)}>Back</button>
            <button type="button" className="workspace-action" onClick={() => {
              if (acknowledged) changeStep(3)
              else setError('Acknowledge the privacy notice to continue.')
            }}>Continue</button>
          </div>
        </>
      )}
      {step === 3 && (
        <>
          <h1 ref={heading} tabIndex={-1}>Personalise your experience</h1>
          <form onSubmit={finish} aria-busy={busy}>
            <PreferencesFields value={values} onChange={setValues} disabled={busy} />
            {error && <p role="alert" className="workspace-message">{error}</p>}
            <div className="workspace-actions">
              <button type="button" className="workspace-text-button" disabled={busy} onClick={() => changeStep(2)}>Back</button>
              <button type="submit" className="workspace-action" disabled={busy}>{busy ? 'Saving…' : 'Finish setup'}</button>
            </div>
          </form>
        </>
      )}
      {step === 4 && (
        <>
          <span className="registration-check"><Check size={24} aria-hidden="true" /></span>
          <h1 ref={heading} tabIndex={-1}>Your setup is complete</h1>
          <p>You can revisit your preferences and consent choices any time in Settings.</p>
          <Link to="/dashboard" className="workspace-action">Go to dashboard</Link>
        </>
      )}
    </section>
  )
}

export default function OnboardingPage() {
  const { client } = useAuth()
  const data = usePrivacyData(client)

  if (data.status === 'ready' && data.consent.consents.PRIVACY_POLICY.currentVersionAccepted) {
    return <Navigate to="/dashboard" replace />
  }

  return (
    <WorkspaceLayout>
      {data.status === 'ready'
        ? <OnboardingSteps client={client} initialPreferences={data.preferences} initialConsent={data.consent} />
        : <LoadingPanel loading={data.status === 'loading'} retry={data.reload} />}
    </WorkspaceLayout>
  )
}
