import { useEffect, useMemo, useRef, useState } from 'react'
import { Menu, Plus, Sprout } from 'lucide-react'
import { Link, useNavigate, useParams } from 'react-router-dom'

import { useAuth } from '../auth/AuthProvider.jsx'
import { Brand } from '../auth/AuthLayout.jsx'
import NotificationBell from '../notifications/NotificationBell.jsx'
import { getConsent } from '../privacy/privacyApi.js'
import { conversationApi } from './chatApi.js'
import ConversationThread from './ConversationThread.jsx'
import './chat.css'

const emptyList = { items: [], hasNext: false }

export default function ChatPage() {
  const { client, user } = useAuth()
  const { conversationId } = useParams()
  const navigate = useNavigate()
  const api = useMemo(() => conversationApi(client), [client])
  const [listing, setListing] = useState(emptyList)
  const [filter, setFilter] = useState('ACTIVE')
  const [page, setPage] = useState(0)
  const [loading, setLoading] = useState(true)
  const [listError, setListError] = useState('')
  const [version, setVersion] = useState(0)
  const [permission, setPermission] = useState('checking')
  const [drawerOpen, setDrawerOpen] = useState(false)
  const [creating, setCreating] = useState(false)
  const createPending = useRef(false)
  const listingRequest = useRef(null)
  const drafts = useRef(new Map())

  useEffect(() => {
    const controller = new AbortController()
    listingRequest.current = controller
    setLoading(true)
    setListError('')
    setPage(0)
    api.list(0, filter, controller.signal).then((result) => {
      if (!controller.signal.aborted) setListing(result)
    }).catch(() => {
      if (!controller.signal.aborted) { setListError('Could not load conversations.'); setListing(emptyList) }
    }).finally(() => {
      if (!controller.signal.aborted) setLoading(false)
    })
    return () => controller.abort()
  }, [api, filter, version])

  useEffect(() => {
    let request
    function refresh() {
      request?.abort()
      request = new AbortController()
      const { signal } = request
      getConsent(client, signal).then(({ consents }) => {
        if (!signal.aborted) {
          setPermission(consents.PRIVACY_POLICY.currentVersionAccepted && consents.AI_PROCESSING.granted ? 'granted' : 'blocked')
        }
      }).catch(() => { if (!signal.aborted) setPermission('error') })
    }
    refresh()
    window.addEventListener('focus', refresh)
    return () => {
      request?.abort()
      window.removeEventListener('focus', refresh)
    }
  }, [client, conversationId])

  function reload() {
    setVersion((current) => current + 1)
  }

  async function loadMore() {
    const request = listingRequest.current
    setLoading(true)
    try {
      const result = await api.list(page + 1, filter, request.signal)
      if (!request.signal.aborted) {
        setListing((current) => ({ ...result,
          items: [...current.items, ...result.items.filter((item) => !current.items.some((row) => row.id === item.id))],
        }))
        setPage((current) => current + 1)
      }
    } catch {
      if (!request.signal.aborted) setListError('Could not load more conversations.')
    } finally {
      if (!request.signal.aborted) setLoading(false)
    }
  }

  async function create() {
    if (createPending.current) return
    createPending.current = true
    setCreating(true)
    setListError('')
    try {
      const conversation = await api.create()
      setFilter('ACTIVE')
      setDrawerOpen(false)
      reload()
      navigate('/chat/' + conversation.id)
    } catch {
      setListError('Could not create a conversation. Try again.')
      setDrawerOpen(true)
    } finally {
      createPending.current = false
      setCreating(false)
    }
  }

  return (
    <div className="chat-shell">
      <div className="chat-top">
        <Brand />
        <nav aria-label="Account"><span>{user.name}</span><Link to="/settings">Settings</Link><Link to="/dashboard">Dashboard</Link><NotificationBell /></nav>
      </div>
      <div className="chat-mobile-tools">
        <button type="button" className="chat-outline" aria-expanded={drawerOpen} aria-controls="chat-sidebar"
          onClick={() => setDrawerOpen(!drawerOpen)}><Menu size={17} aria-hidden="true" /> Conversations</button>
      </div>
      <main className="chat-workspace">
        <aside id="chat-sidebar" className={drawerOpen ? 'chat-sidebar chat-drawer-open' : 'chat-sidebar'}>
          <button type="button" className="chat-primary" disabled={creating} onClick={create}>
            <Plus size={18} aria-hidden="true" /> {creating ? 'Creating…' : 'New conversation'}
          </button>
          <div className="chat-filter" role="group" aria-label="Conversation status">
            {['ACTIVE', 'ARCHIVED'].map((choice) => (
              <button type="button" key={choice} aria-pressed={filter === choice}
                onClick={() => { if (choice !== filter) { setListing(emptyList); setFilter(choice) } }}>
                {choice === 'ACTIVE' ? 'Active' : 'Archived'}
              </button>
            ))}
          </div>
          {listError && <div className="chat-error" role="alert">{listError}{' '}
            <button type="button" className="chat-link" onClick={reload}>Retry list</button></div>}
          {loading && listing.items.length === 0 && <p role="status">Loading conversations…</p>}
          {!loading && !listError && listing.items.length === 0 && <p className="chat-hint">No {filter.toLowerCase()} conversations.</p>}
          <ul className="chat-list" aria-label="Conversation history">
            {listing.items.map((item) => (
              <li key={item.id}>
                <Link to={'/chat/' + item.id} onClick={() => setDrawerOpen(false)}
                  aria-current={item.id === conversationId ? 'page' : undefined}>{item.title}</Link>
              </li>
            ))}
          </ul>
          {listing.hasNext && <button type="button" className="chat-outline" disabled={loading} onClick={loadMore}>More conversations</button>}
        </aside>
        {conversationId ? <ConversationThread key={conversationId} id={conversationId} api={api} permission={permission}
          drafts={drafts.current} onPermissionRejected={() => setPermission('blocked')} onChanged={reload}
          onRemoved={() => { drafts.current.delete(conversationId); reload(); navigate('/chat', { replace: true }) }} />
          : <section className="chat-placeholder">
            <span className="brand-mark"><Sprout size={22} aria-hidden="true" /></span>
            <h1>Make space to reflect</h1>
            <p>Start a conversation or revisit one from your history.</p>
            <button type="button" className="chat-primary chat-start" disabled={creating} onClick={create}>Start a conversation</button>
          </section>}
      </main>
    </div>
  )
}
