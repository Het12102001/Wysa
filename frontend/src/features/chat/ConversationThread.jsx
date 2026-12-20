import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { Archive, ArchiveRestore, ArrowUp, MessageCircle, Pencil, Sprout, Trash2 } from 'lucide-react'
import { Link } from 'react-router-dom'

import ConversationDialog from './ConversationDialog.jsx'
import ConversationInsight from './ConversationInsight.jsx'
import ChatStarters from './ChatStarters.jsx'
const failureMessages = {
  AI_SERVICE_UNAVAILABLE: 'MindReflect AI is temporarily unavailable. Your message is still here.',
  AI_SERVICE_TIMEOUT: 'The reply took too long. Your message is still here.',
  INVALID_AI_RESPONSE: 'MindReflect AI could not provide a reply. You can try again.',
  CHAT_IN_PROGRESS: 'A reply is already in progress for this conversation.',
  CONVERSATION_CHANGED: 'This conversation changed while the reply was being prepared. Try again.',
  IDEMPOTENCY_CONFLICT: 'This send was already used with different text. Edit the message before trying again.',
}

export default function ConversationThread({ id, api, permission, drafts, onPermissionRejected, onChanged, onRemoved }) {
  const [conversation, setConversation] = useState(null)
  const [history, setHistory] = useState({ items: [], nextCursor: null })
  const [revision, setRevision] = useState(0)
  const [analysisVersion, setAnalysisVersion] = useState(0)
  const [status, setStatus] = useState('loading')
  const [draft, setDraft] = useState(() => drafts.get(id)?.content ?? '')
  const [pending, setPending] = useState(false)
  const [failed, setFailed] = useState(false)
  const [notice, setNotice] = useState('')
  const [older, setOlder] = useState(false)
  const [action, setAction] = useState(null)
  const submitting = useRef(false)
  const fetchingOlder = useRef(false)
  const currentAttempt = useRef(drafts.get(id)?.attempt ?? null)
  const scroller = useRef(null)
  const prependAnchor = useRef(null)
  const composer = useRef(null)
  const length = Array.from(draft).length

  useEffect(() => {
    const controller = new AbortController()
    setStatus('loading')
    Promise.all([api.get(id, controller.signal), api.history(id, null, controller.signal)])
      .then(([record, page]) => {
        if (controller.signal.aborted) return
        setConversation(record)
        setHistory(page)
        setStatus('ready')
      }).catch((error) => {
        if (controller.signal.aborted) return
        setStatus(error.response?.status === 404 ? 'missing' : 'error')
      })
    return () => controller.abort()
  }, [api, id, revision])

  useLayoutEffect(() => {
    const pane = scroller.current
    if (!pane) return
    if (prependAnchor.current) {
      const { height, top } = prependAnchor.current
      pane.scrollTop = pane.scrollHeight - height + top
      prependAnchor.current = null
    } else {
      pane.scrollTop = pane.scrollHeight
    }
  }, [history.items, pending])

  async function loadOlder() {
    if (fetchingOlder.current || !history.nextCursor) return
    fetchingOlder.current = true
    setOlder(true)
    try {
      const page = await api.history(id, history.nextCursor)
      const pane = scroller.current
      if (pane) prependAnchor.current = { height: pane.scrollHeight, top: pane.scrollTop }
      setHistory((current) => ({
        items: [...page.items.filter((message) => !current.items.some((item) => item.id === message.id)), ...current.items],
        nextCursor: page.nextCursor,
      }))
    } catch {
      setNotice('Older messages could not be loaded. Try again.')
    } finally {
      fetchingOlder.current = false
      setOlder(false)
    }
  }

  function changeDraft(value) {
    setDraft(value)
    saveDraft(value)
    setNotice('')
    setFailed(false)
  }

  function saveDraft(content) {
    if (!content) {
      drafts.delete(id)
      return
    }
    drafts.delete(id)
    drafts.set(id, { content, attempt: currentAttempt.current })
    if (drafts.size > 30) drafts.delete(drafts.keys().next().value)
  }

  async function send(event) {
    event?.preventDefault()
    if (submitting.current || !draft.trim() || length > 4000 || permission !== 'granted' || conversation.status !== 'ACTIVE') return
    submitting.current = true
    setPending(true)
    setNotice('')
    setFailed(false)
    if (!currentAttempt.current || currentAttempt.current.content !== draft) {
      currentAttempt.current = { content: draft, key: crypto.randomUUID() }
    }
    saveDraft(draft)
    const { content, key } = currentAttempt.current
    try {
      const turn = await api.send(id, content, key)
      setHistory((current) => ({
        ...current,
        items: [...current.items, ...[turn.userMessage, turn.assistantMessage]
          .filter((message) => !current.items.some((item) => item.id === message.id))],
      }))
      setDraft('')
      if (drafts.get(id)?.content === content && drafts.get(id)?.attempt?.key === key) drafts.delete(id)
      currentAttempt.current = null
      setAnalysisVersion((version) => version + 1)
      onChanged()
      // Refresh metadata after the first turn may have generated a title.
      void api.get(id).then(setConversation).catch(() => {})
    } catch (error) {
      const response = error.response
      const code = response?.data?.code
      if (code === 'CONSENT_REQUIRED') {
        onPermissionRejected()
        setNotice('AI processing consent is required to send messages. Your draft is still here.')
      } else if (code === 'CONVERSATION_ARCHIVED') {
        setConversation((value) => ({ ...value, status: 'ARCHIVED' }))
        setNotice('Restore this conversation before sending.')
      } else if (response?.status === 404) {
        setStatus('missing')
      } else {
        const retryAfter = Number(response?.headers?.['retry-after'])
        const limit = retryAfter >= 120 ? Math.ceil(retryAfter / 60) + ' minutes' : retryAfter + ' seconds'
        setNotice(response?.status === 429
          ? (retryAfter > 0 ? 'Try again in ' + limit + '.' : 'Too many requests. Try again shortly.')
          : failureMessages[code] ?? 'Your message could not be sent. Check your connection and try again.')
      }
      setFailed(true)
    } finally {
      submitting.current = false
      setPending(false)
    }
  }

  async function toggleArchive() {
    setNotice('')
    try {
      const next = conversation.status === 'ACTIVE' ? 'ARCHIVED' : 'ACTIVE'
      setConversation(await api.update(id, { status: next }))
      onChanged()
    } catch {
      setNotice('Conversation status could not be changed. Try again.')
    }
  }

  if (status === 'loading') return <p className="chat-placeholder" role="status">Loading conversation…</p>
  if (status === 'missing') return <p className="chat-placeholder" role="alert">Conversation not found.</p>
  if (status === 'error') return <div className="chat-placeholder"><p role="alert">Conversation could not be loaded.</p>
    <button type="button" className="chat-outline" onClick={() => setRevision((value) => value + 1)}>Try again</button></div>

  const archived = conversation.status === 'ARCHIVED'
  const canSend = !archived && permission === 'granted' && !pending && Boolean(draft.trim()) && length <= 4000
  const ArchiveIcon = archived ? ArchiveRestore : Archive

  return (
    <section className="chat-thread" aria-label="Conversation">
      <div className="chat-thread-header">
        <div className="chat-thread-title">
          <span className="chat-thread-icon"><MessageCircle size={20} aria-hidden="true" /></span>
          <h1>{conversation.title}</h1>
        </div>
        <div className="chat-controls chat-thread-actions">
          <button type="button" className="chat-outline" disabled={pending} onClick={() => setAction('rename')}>
            <Pencil size={15} aria-hidden="true" /> Rename
          </button>
          <button type="button" className="chat-outline" disabled={pending} onClick={toggleArchive}>
            <ArchiveIcon size={15} aria-hidden="true" /> {archived ? 'Restore' : 'Archive'}
          </button>
          <button type="button" className="chat-outline chat-remove" onClick={() => setAction('delete')}>
            <Trash2 size={15} aria-hidden="true" /> Delete
          </button>
        </div>
      </div>
      <div className="chat-scroll" ref={scroller}>
        {history.nextCursor && (
          <button type="button" disabled={older} className="chat-outline chat-older" onClick={loadOlder}>
            <ArrowUp size={15} aria-hidden="true" /> {older ? 'Loading…' : 'Load older messages'}
          </button>
        )}
        {history.items.length === 0 && (
          <div className="chat-welcome">
            <span className="brand-mark"><Sprout size={22} aria-hidden="true" /></span>
            <h2>What’s on your mind today?</h2>
            <p>Write a message below or choose a prompt to get started.</p>
            {!archived && <ChatStarters disabled={pending} onChoose={(starter) => {
              changeDraft(starter)
              composer.current?.focus()
            }} />}
          </div>
        )}
        <ol className="chat-messages" aria-label="Messages">
          {history.items.map(({ id: messageId, sender, content }) => (
            <li key={messageId} className={sender === 'USER' ? 'chat-message chat-user' : 'chat-message'}>
              {sender !== 'USER' && <span className="chat-avatar"><Sprout size={18} strokeWidth={1.75} aria-hidden="true" /></span>}
              <div className="chat-message-body"><span>{sender === 'USER' ? 'You' : 'MindReflect AI'}</span><p>{content}</p></div>
            </li>
          ))}
        </ol>
        <ConversationInsight api={api} id={id} version={analysisVersion} />
        {pending && <p role="status" className="chat-pending"><span aria-hidden="true" />MindReflect AI is preparing a reply…</p>}
      </div>
      <form className="chat-composer" onSubmit={send} aria-busy={pending}>
        {archived && <p className="chat-notice">This conversation is archived. Restore it to send a message.</p>}
        {permission === 'blocked' && <p className="chat-notice">Sending requires current privacy acknowledgement and AI processing consent.{' '}
          <Link to="/settings" className="chat-link">Manage consent in Settings</Link>. You can still read your conversations.</p>}
        {permission === 'error' && <p className="chat-notice">Consent settings could not be checked. Reload to try again.</p>}
        {notice && <p role="alert" className="chat-error">{notice}</p>}
        <label className="sr-only" htmlFor="chat-draft">Message</label>
        <div className="chat-input-row">
          <textarea id="chat-draft" ref={composer} rows={2} value={draft} onChange={(event) => changeDraft(event.target.value)}
            readOnly={pending || archived} placeholder="Write a message…"
            onKeyDown={(event) => {
              if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing && event.keyCode !== 229) {
                event.preventDefault()
                if (canSend) void send()
              }
            }} />
          <button type="submit" className="chat-primary" disabled={!canSend}>
            <ArrowUp size={18} aria-hidden="true" /> {failed ? 'Retry message' : 'Send'}
          </button>
        </div>
        {length >= 3600 && <span className={length > 4000 ? 'chat-error' : 'chat-hint'}>{length} / 4000 characters</span>}
        <p className="chat-hint chat-composer-help">MindReflect AI is a wellness companion. For therapy, contact a licensed professional.
          For emergencies, contact your local emergency services.</p>
      </form>
      {action && <ConversationDialog action={action} title={conversation.title} onClose={() => setAction(null)}
        onConfirm={async (title) => {
          if (action === 'rename') {
            setConversation(await api.update(id, { title }))
            setAction(null)
            onChanged()
          } else {
            await api.remove(id)
            onRemoved()
          }
        }} />}
    </section>
  )
}
