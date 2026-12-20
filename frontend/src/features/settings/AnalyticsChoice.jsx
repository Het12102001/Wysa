import { useCallback, useEffect, useState } from 'react'

const path = '/api/v1/users/me/analytics-preference'

export default function AnalyticsChoice({ client }) {
  const [enabled, setEnabled] = useState(null)
  const [failed, setFailed] = useState(false)
  const [saving, setSaving] = useState(false)
  const [notice, setNotice] = useState('')
  const read = useCallback((signal) => {
    setFailed(false)
    client.get(path, { signal }).then(({ data }) => {
      if (!signal?.aborted) setEnabled(data.enabled)
    }).catch(() => {
      if (!signal?.aborted) setFailed(true)
    })
  }, [client])

  useEffect(() => {
    const request = new AbortController()
    read(request.signal)
    return () => request.abort()
  }, [read])

  async function change() {
    setSaving(true)
    setNotice('')
    try {
      const { data } = await client.put(path, { enabled: !enabled })
      setEnabled(data.enabled)
      setNotice(data.enabled ? 'Product measurement enabled.' : 'Product measurement disabled and linked measurement records cleared.')
    } catch {
      setNotice('Could not update product measurement. Try again.')
    } finally {
      setSaving(false)
    }
  }

  return <div className="workspace-consent-choice">
    <h3>Optional product measurement</h3>
    <p className="workspace-hint">Allow aggregate usage measurement. The app stores a pseudonymous activity key and action dates. Your conversations, mood scores, and report text stay out of these records.</p>
    {enabled != null && <button type="button" className="workspace-text-button mt-2" disabled={saving} onClick={change}>
      {enabled ? 'Disable product measurement' : 'Enable product measurement'}
    </button>}
    {failed && <button type="button" className="workspace-text-button mt-2" onClick={() => read()}>Retry product measurement settings</button>}
    {notice && <p role="status" className="workspace-hint">{notice}</p>}
  </div>
}
