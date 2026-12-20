import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'

const reasons = {
  PROVIDER_RATE_LIMIT: 'The AI service is busy. Give it a moment before trying again.',
  PROVIDER_TIMEOUT: 'The analysis took too long. You can try again.',
  INVALID_PROVIDER_OUTPUT: 'The AI service did not return an insight we could use. You can try again.',
  INTERRUPTED: 'The analysis was interrupted. You can start it again.',
}

const groups = [
  ['themes', 'Themes'],
  ['positiveMoments', 'Positive moments'],
  ['challenges', 'Challenges'],
  ['copingStrategies', 'Coping strategies you mentioned'],
  ['goals', 'Goals you mentioned'],
]

function label(value) {
  return value.toLowerCase().replaceAll('_', ' ')
}

function Insight({ view }) {
  const { insight, inputComplete } = view
  return (
    <div className="chat-insight-result">
      {inputComplete === false && <p className="chat-hint">This insight covers a limited selection of your messages.</p>}
      <p>{insight.summary}</p>
      {insight.emotionalSignals.length > 0 && (
        <div><h3>Possible emotions</h3><ul>{insight.emotionalSignals.map(({ emotion, intensity }) => (
          <li key={emotion}>{label(emotion)}{intensity !== 'UNKNOWN' && ' · ' + label(intensity)}</li>
        ))}</ul></div>
      )}
      {groups.map(([field, title]) => insight[field].length > 0 && (
        <div key={field}><h3>{title}</h3><ul>{insight[field].map((value) => <li key={value}>{value}</li>)}</ul></div>
      ))}
      <p className="chat-hint">Detail in the messages · {label(insight.evidenceQuality)}</p>
    </div>
  )
}

export default function ConversationInsight({ api, id, version }) {
  const [open, setOpen] = useState(false)
  const [snapshot, setSnapshot] = useState(null)
  const [requesting, setRequesting] = useState(false)
  const [notice, setNotice] = useState('')
  const [refreshCount, setRefreshCount] = useState(0)
  const sending = useRef(false)
  const view = snapshot?.version === version ? snapshot.view : null

  useEffect(() => {
    if (!open || requesting) return undefined
    let timer
    let request
    function refresh(clear = false) {
      clearTimeout(timer)
      if (document.visibilityState === 'hidden') return
      request?.abort()
      request = new AbortController()
      const { signal } = request
      if (clear) setSnapshot(null)
      api.analysis(id, signal).then((result) => {
        if (signal.aborted) return
        setSnapshot({ version, view: result })
        if (result.status === 'PROCESSING' || result.status === 'COMPLETED') {
          timer = setTimeout(refresh, result.status === 'PROCESSING' ? 1250 : 15000)
        }
      }).catch((failure) => {
        if (signal.aborted) return
        const status = failure.response?.status
        setSnapshot({ version, view: { status: status === 401 || status === 403 || status === 404 ? 'UNAVAILABLE' : 'ERROR' } })
      })
    }
    function onFocus() { refresh(true) }
    refresh(true)
    window.addEventListener('focus', onFocus)
    document.addEventListener('visibilitychange', onFocus)
    return () => {
      request?.abort()
      clearTimeout(timer)
      window.removeEventListener('focus', onFocus)
      document.removeEventListener('visibilitychange', onFocus)
    }
  }, [api, id, open, requesting, version, refreshCount])

  async function requestAnalysis() {
    if (sending.current) return
    sending.current = true
    setRequesting(true)
    setNotice('')
    try {
      const result = await api.requestAnalysis(id)
      setSnapshot({ version, view: result })
    } catch (failure) {
      const status = failure.response?.status
      const retryAfter = Math.ceil(Number(failure.response?.headers?.['retry-after']))
      if (failure.response?.data?.code === 'ANALYSIS_CONSENT_REQUIRED') {
        setSnapshot({ version, view: { status: 'SKIPPED', reason: 'CONSENT_REQUIRED' } })
      } else if (status === 429) {
        setNotice(retryAfter > 0 ? 'Try again in ' + retryAfter + ' seconds.' : 'Analysis is busy. Try again shortly.')
      } else {
        setNotice('Could not request analysis. Try again shortly.')
      }
    } finally {
      sending.current = false
      setRequesting(false)
    }
  }

  return (
    <details className="chat-insight" onToggle={(event) => setOpen(event.currentTarget.open)}>
      <summary>Reflection insights</summary>
      {open && <div className="chat-insight-body">
        <p className="chat-hint">AI-generated observations can be incomplete or mistaken.</p>
        {!view && !requesting && <p role="status">Checking analysis status…</p>}
        {(requesting || view?.status === 'PROCESSING') && <p role="status">Preparing your insight…</p>}
        {view?.status === 'SKIPPED' && (view.reason === 'CONSENT_REQUIRED' ? (
          <p>To analyze this conversation, enable AI processing and conversation analysis in{' '}
            <Link to="/settings" className="chat-link">Settings</Link>.</p>
        ) : <p>A little more detail in your own messages is needed for an insight.</p>)}
        {view?.status === 'UNAVAILABLE' && <p role="alert">Analysis is unavailable for this conversation.</p>}
        {view?.status === 'ERROR' && <p role="alert">Could not load the analysis status.{' '}
          <button type="button" className="chat-link" onClick={() => setRefreshCount((value) => value + 1)}>Check again</button></p>}
        {view?.status === 'FAILED' && <p role="alert">{reasons[view.reason] ?? 'The insight could not be prepared. You can try again.'}</p>}
        {view?.status === 'COMPLETED' && view.insight && <Insight view={view} />}
        {!requesting && (view?.status === 'READY' || view?.status === 'FAILED') && (
          <button type="button" className="chat-outline" onClick={requestAnalysis}>
            {view.status === 'READY' ? 'Analyze conversation' : 'Try analysis again'}
          </button>
        )}
        {notice && <p role="alert">{notice}</p>}
      </div>}
    </details>
  )
}
