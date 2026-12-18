import { useCallback, useEffect, useRef, useState } from 'react'

export default function useMoodResource(load) {
  const [result, setResult] = useState(null)
  const [revision, setRevision] = useState(0)
  const active = useRef(null)

  const reload = useCallback(() => setRevision((value) => value + 1), [])
  const replace = useCallback((data) => {
    active.current?.abort()
    setResult({ load, revision, data })
  }, [load, revision])

  useEffect(() => {
    const controller = new AbortController()
    active.current = controller
    load(controller.signal).then((data) => {
      if (!controller.signal.aborted) setResult({ load, revision, data })
    }).catch(() => {
      if (!controller.signal.aborted) setResult({ load, revision, failed: true })
    })
    return () => controller.abort()
  }, [load, revision])

  const current = result?.load === load && result.revision === revision ? result : null
  return { data: current?.data, failed: current?.failed, loading: !current, reload, replace }
}
