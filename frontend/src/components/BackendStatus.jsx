import { Check, CircleAlert, LoaderCircle, RefreshCw } from 'lucide-react'

const statusContent = {
  checking: { icon: LoaderCircle, label: 'Checking backend connection…' },
  connected: { icon: Check, label: 'Backend connected' },
  unavailable: { icon: CircleAlert, label: 'Backend unavailable' },
}

export default function BackendStatus({ status, onRetry }) {
  const { icon: Icon, label } = statusContent[status]

  return (
    <div className="connection">
      <div className="connection-message" role="status" aria-atomic="true">
        <span className={`connection-icon connection-icon--${status}`} aria-hidden="true">
          <Icon
            className={status === 'checking' ? 'motion-safe:animate-spin' : undefined}
            size={16}
            strokeWidth={2}
          />
        </span>
        <span>{label}</span>
      </div>
      {status === 'unavailable' && (
        <button type="button" className="retry-button" onClick={onRetry}>
          <RefreshCw size={14} aria-hidden="true" />
          Retry connection
        </button>
      )}
    </div>
  )
}
