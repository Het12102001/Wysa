import { useEffect, useState } from 'react'
import { checkBackendHealth } from '../services/health.js'

export function useBackendHealth() {
  const [status, setStatus] = useState('checking')
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    const controller = new AbortController()

    async function check() {
      try {
        const isUp = await checkBackendHealth(controller.signal)
        if (!controller.signal.aborted) {
          setStatus(isUp ? 'connected' : 'unavailable')
        }
      } catch {
        if (!controller.signal.aborted) {
          setStatus('unavailable')
        }
      }
    }

    void check()
    return () => controller.abort()
  }, [attempt])

  function retry() {
    setStatus('checking')
    setAttempt((previous) => previous + 1)
  }

  return { status, retry }
}
