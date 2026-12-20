import { useEffect, useState } from 'react'

export default function useAdminResource(load) {
  const [result, setResult] = useState(null)
  const [revision, setRevision] = useState(0)

  useEffect(() => {
    const request = new AbortController()
    load(request.signal)
      .then(data => { if (!request.signal.aborted) setResult({ load, revision, data }) })
      .catch(failure => {
        if (!request.signal.aborted) setResult({ load, revision, error: failure.response?.status ?? 'network' })
      })
    return () => request.abort()
  }, [load, revision])

  const current = result?.load === load && result?.revision === revision ? result : null
  return { ...current, loading: !current, retry: () => setRevision(value => value + 1) }
}
