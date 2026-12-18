import { useEffect, useState } from 'react'
import { getConsent, privacyPaths } from './privacyApi.js'

export function usePrivacyData(client, includeProfile = false) {
  const [version, setVersion] = useState(0)
  const [result, setResult] = useState({ status: 'loading' })

  useEffect(() => {
    const controller = new AbortController()
    const { signal } = controller
    setResult({ status: 'loading' })
    Promise.all([
      client.get(privacyPaths.preferences, { signal }),
      getConsent(client, signal),
      includeProfile ? client.get(privacyPaths.profile, { signal }) : null,
    ]).then(([preferences, consent, profile]) => {
      if (!signal.aborted) setResult({ status: 'ready', preferences: preferences.data, consent, profile: profile?.data })
    }).catch(() => {
      if (!signal.aborted) setResult({ status: 'error' })
    })
    return () => controller.abort()
  }, [client, includeProfile, version])

  return { ...result, reload: () => setVersion((number) => number + 1) }
}
