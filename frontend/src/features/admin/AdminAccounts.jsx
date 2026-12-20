import { useCallback, useEffect, useRef, useState } from 'react'
import { ResourceState } from './AdminVisuals.jsx'
import useAdminResource from './useAdminResource.js'

const reasons = {
  SECURITY: 'Account security',
  USER_REQUEST: 'Account holder request',
  POLICY: 'Policy enforcement',
  ACCOUNT_RESTORED: 'Access restored after review',
  OTHER: 'Other operational reason',
}
const utc = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short', timeZone: 'UTC' })
export const utcTime = value => utc.format(new Date(value))

export function PageButtons({ page, hasNext, onChange }) {
  return <div className="admin-pagination">
    <button className="admin-btn" type="button" onClick={() => onChange(page - 1)} disabled={page === 0}>Previous</button>
    <span>Page {page + 1}</span>
    <button className="admin-btn" type="button" onClick={() => onChange(page + 1)} disabled={!hasNext}>Next</button>
  </div>
}

function StatusDialog({ account, api, onClose, onSaved }) {
  const dialog = useRef(null)
  const [reason, setReason] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const active = account.status !== 'ACTIVE'
  const verb = active ? 'Reactivate' : 'Suspend'
  useEffect(() => { dialog.current?.showModal() }, [])

  async function submit(event) {
    event.preventDefault()
    if (!reason || busy) return
    setBusy(true)
    setError('')
    try {
      const updated = await api.changeStatus(account.id, { active, reason })
      onSaved(updated)
    } catch (failure) {
      setError(failure.response?.data?.message ?? 'Could not save the account status. Try again.')
      setBusy(false)
    }
  }

  return <dialog ref={dialog} className="admin-dialog" aria-labelledby="admin-dialog-title" onCancel={event => {
    event.preventDefault()
    if (!busy) onClose()
  }}>
    <h2 id="admin-dialog-title">{verb} account?</h2>
    <p>{account.name} · {account.email}</p>
    <p className="admin-muted">{active ? 'The account holder can sign in again.' : 'Access stops and active sessions are revoked.'}</p>
    <form onSubmit={submit} className="admin-dialog-form">
      <label>Administrative reason
        <select required value={reason} onChange={event => setReason(event.target.value)} disabled={busy}>
          <option value="">Choose a reason</option>
          {Object.entries(reasons).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </select>
      </label>
      {error && <p role="alert" className="admin-error">{error}</p>}
      <div className="admin-actions">
        <button type="button" className="admin-btn" onClick={onClose} disabled={busy}>Cancel</button>
        <button className="admin-btn admin-primary" type="submit" disabled={busy || !reason}>{busy ? 'Saving…' : verb + ' account'}</button>
      </div>
    </form>
  </dialog>
}

function AccountDetail({ api, id, self, onChange, onClose }) {
  const load = useCallback(signal => api.user(id, signal), [api, id])
  const account = useAdminResource(load)
  const record = account.data
  return <section className="admin-panel admin-account-detail" aria-label="Account details">
    <div className="admin-panel-heading"><h2>Account details</h2><button className="admin-btn" onClick={onClose}>Close</button></div>
    <ResourceState resource={account} label="account details" />
    {record && <>
      <dl className="admin-account-fields">
        <div><dt>Name</dt><dd>{record.name}</dd></div><div><dt>Email</dt><dd>{record.email}</dd></div>
        <div><dt>Account ID</dt><dd><code>{record.id}</code></dd></div>
        <div><dt>Registered (UTC)</dt><dd>{utcTime(record.createdAt)}</dd></div>
        <div><dt>Status</dt><dd>{record.status === 'ACTIVE' ? 'Active' : 'Suspended'}</dd></div>
        <div><dt>Role</dt><dd>{record.role}</dd></div>
      </dl>
      {record.id !== self && <button className="admin-btn" onClick={event => onChange(record, event.currentTarget)}>
        {record.status === 'ACTIVE' ? 'Suspend account' : 'Reactivate account'}
      </button>}
      {record.id === self && <p className="admin-muted">This is your current account.</p>}
    </>}
  </section>
}

export default function AdminAccounts({ api, self }) {
  const [term, setTerm] = useState('')
  const [search, setSearch] = useState('')
  const [status, setStatus] = useState('ALL')
  const [page, setPage] = useState(0)
  const [selected, setSelected] = useState(null)
  const [version, setVersion] = useState(0)
  const [pending, setPending] = useState(null)
  const [notice, setNotice] = useState('')
  const trigger = useRef(null)
  const load = useCallback(signal => api.users({ search, status, page, size: 20 }, signal), [api, page, search, status])
  const resource = useAdminResource(load)

  function close() {
    setPending(null)
    requestAnimationFrame(() => trigger.current?.focus())
  }

  return <>
    <section className="admin-panel">
      <form className="admin-search" onSubmit={event => {
        event.preventDefault()
        setPage(0)
        setSearch(term.trim())
        setSelected(null)
      }}>
        <label>Search accounts<input value={term} onChange={event => setTerm(event.target.value)} maxLength={120} placeholder="Name, email, or account ID" /></label>
        <label>Account status<select value={status} onChange={event => {
          setPage(0)
          setSelected(null)
          setStatus(event.target.value)
        }}><option value="ALL">All statuses</option><option value="ACTIVE">Active</option><option value="SUSPENDED">Suspended</option></select></label>
        <button type="submit" className="admin-btn admin-primary">Search</button>
      </form>
      {notice && <p role="status" className="admin-notice">{notice}</p>}
      <ResourceState resource={resource} label="accounts" />
      {resource.data?.items?.length === 0 && <p className="admin-empty">No accounts match these filters.</p>}
      {resource.data?.items?.length > 0 && <>
        <div className="admin-table-wrap" aria-label="Account list" tabIndex={0}><table className="admin-table">
          <thead><tr><th scope="col">Account</th><th scope="col">Status</th><th scope="col">Role</th><th scope="col">Joined (UTC)</th><th scope="col">Action</th></tr></thead>
          <tbody>{resource.data.items.map(record => <tr key={record.id}>
            <th scope="row">{record.name}<small>{record.email}</small></th>
            <td><span className={'admin-tag ' + (record.status === 'ACTIVE' ? 'admin-healthy' : 'admin-degraded')}>{record.status === 'ACTIVE' ? 'Active' : 'Suspended'}</span></td>
            <td>{record.role}</td><td>{utcTime(record.createdAt)}</td>
            <td><button className="admin-link-button" aria-label={'View details for ' + record.name} onClick={() => setSelected(record.id)}>View details</button></td>
          </tr>)}</tbody>
        </table></div>
        <PageButtons page={page} hasNext={resource.data.hasNext} onChange={value => { setSelected(null); setPage(value) }} />
      </>}
    </section>
    {selected && <AccountDetail key={selected + '/' + version} api={api} id={selected} self={self} onClose={() => setSelected(null)}
      onChange={(record, control) => { trigger.current = control; setPending(record) }} />}
    {pending && <StatusDialog account={pending} api={api} onClose={close} onSaved={updated => {
      setNotice(updated.name + (updated.status === 'ACTIVE' ? ' was reactivated.' : ' was suspended.'))
      setVersion(value => value + 1)
      resource.retry()
      close()
    }} />}
  </>
}

export function AuditHistory({ api }) {
  const [page, setPage] = useState(0)
  const load = useCallback(signal => api.audit(page, signal), [api, page])
  const resource = useAdminResource(load)
  return <section className="admin-panel">
    <h2>Account status changes</h2>
    <ResourceState resource={resource} label="audit history" />
    {resource.data?.items?.length === 0 && <p className="admin-empty">No admin actions have been recorded.</p>}
    {resource.data?.items?.length > 0 && <>
      <div className="admin-table-wrap" tabIndex={0} aria-label="Audit record list"><table className="admin-table">
        <thead><tr><th scope="col">Action</th><th scope="col">Time (UTC)</th><th scope="col">Actor ID</th><th scope="col">Target ID</th><th scope="col">Reason</th><th scope="col">Outcome</th></tr></thead>
        <tbody>{resource.data.items.map(item => <tr key={item.id}>
          <th scope="row">{item.action === 'SUSPEND' ? 'Suspension' : 'Reactivation'}</th>
          <td>{utcTime(item.occurredAt)}</td><td><code>{item.actorId ?? 'Unavailable'}</code></td>
          <td><code>{item.targetId ?? 'Unavailable'}</code></td><td>{reasons[item.reason] ?? item.reason}</td>
          <td>{item.outcome.replaceAll('_', ' ').toLowerCase()}</td>
        </tr>)}</tbody>
      </table></div>
      <PageButtons page={page} hasNext={resource.data.hasNext} onChange={setPage} />
    </>}
  </section>
}
