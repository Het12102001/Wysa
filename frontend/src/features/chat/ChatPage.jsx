import { useEffect, useMemo, useRef, useState } from 'react'
import { Archive, ArrowRight, Menu, MessageCircle, Plus, Sprout } from 'lucide-react'
import { Link, useNavigate, useParams } from 'react-router-dom'

import { useAuth } from '../auth/AuthProvider.jsx'
import AppFrame from '../../components/AppFrame.jsx'
import { getConsent } from '../privacy/privacyApi.js'
import { conversationApi } from './chatApi.js'
import ConversationThread from './ConversationThread.jsx'
import ChatStarters from './ChatStarters.jsx'

const emptyList = { items: [], hasNext: false }

export default function ChatPage() {
  const { client } = useAuth()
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

  async function create(starter) {
    if (createPending.current) return
    createPending.current = true
    setCreating(true)
    setListError('')
    try {
      const conversation = await api.create()
      if (starter) drafts.current.set(conversation.id, { content: starter, attempt: null })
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
    <AppFrame title="AI Chat" contentClass="chat-shell">
      <div className="chat-mobile-tools">
        <button type="button" className="chat-outline" aria-expanded={drawerOpen} aria-controls="chat-sidebar"
          onClick={() => setDrawerOpen(!drawerOpen)}><Menu size={17} aria-hidden="true" /> Conversations</button>
        <button type="button" className="chat-primary" disabled={creating} onClick={() => create()}>
          <Plus size={17} aria-hidden="true" /> New chat
        </button>
      </div>
      <div className="chat-workspace">
        <aside id="chat-sidebar" className={drawerOpen ? 'chat-sidebar chat-drawer-open' : 'chat-sidebar'}>
          <div className="chat-sidebar-heading"><h2>Conversations</h2></div>
          <button type="button" className="chat-primary chat-new" disabled={creating} onClick={() => create()}>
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
          {!loading && !listError && listing.items.length === 0 && <div className="chat-history-empty">
            {filter === 'ACTIVE' ? <MessageCircle size={19} aria-hidden="true" /> : <Archive size={19} aria-hidden="true" />}
            <p>No {filter.toLowerCase()} conversations.</p>
          </div>}
          <ul className="chat-list" aria-label="Conversation history">
            {listing.items.map((item) => (
              <li key={item.id}>
                <Link to={'/chat/' + item.id} onClick={() => setDrawerOpen(false)}
                  aria-current={item.id === conversationId ? 'page' : undefined}>
                  <MessageCircle size={16} strokeWidth={1.7} aria-hidden="true" /><span>{item.title}</span>
                </Link>
              </li>
            ))}
          </ul>
          {listing.hasNext && <button type="button" className="chat-outline" disabled={loading} onClick={loadMore}>More conversations</button>}
        </aside>
        {conversationId ? <ConversationThread key={conversationId} id={conversationId} api={api} permission={permission}
          drafts={drafts.current} onPermissionRejected={() => setPermission('blocked')} onChanged={reload}
          onRemoved={() => { drafts.current.delete(conversationId); reload(); navigate('/chat', { replace: true }) }} />
          : <section className="chat-empty" aria-labelledby="chat-empty-title">
            <div className="chat-empty-inner">
              <div className="chat-hero">
                <span className="chat-hero-mark"><Sprout size={24} strokeWidth={1.7} aria-hidden="true" /></span>
                <h1 id="chat-empty-title">Make space to reflect</h1>
                <p>Explore what’s on your mind, one conversation at a time.</p>
                <button type="button" className="chat-start" disabled={creating} onClick={() => create()}>
                  Start a conversation <ArrowRight size={17} aria-hidden="true" />
                </button>
              </div>
              <h2 className="chat-starters-heading">Start with a prompt</h2>
              <ChatStarters disabled={creating} onChoose={create} />
            </div>
          </section>}
      </div>
    </AppFrame>
  )
}
