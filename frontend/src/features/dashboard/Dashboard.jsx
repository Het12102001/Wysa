import { useEffect, useState } from 'react'
import { LogOut } from 'lucide-react'
import { useAuth } from '../auth/AuthProvider.jsx'
import { Brand } from '../auth/AuthLayout.jsx'

export default function Dashboard() {
  const { user, logout, client } = useAuth()
  const [profile, setProfile] = useState(null)
  const [notice, setNotice] = useState('')
  const [pending, setPending] = useState(false)

  useEffect(() => {
    const controller = new AbortController()
    client.get('/api/v1/users/me', { signal: controller.signal })
      .then(({ data }) => setProfile(data))
      .catch(() => {
        if (!controller.signal.aborted) setNotice('Your account details could not be refreshed.')
      })
    return () => controller.abort()
  }, [client, user.id])

  async function signOut() {
    setPending(true)
    setNotice('')
    try {
      await logout()
    } catch {
      setNotice('We could not sign you out. Check your connection and try again.')
      setPending(false)
    }
  }

  return (
    <div className="registration-shell mx-auto w-full max-w-[88rem] px-6 sm:px-12 lg:px-16">
      <Brand />
      <main className="mx-auto my-10 max-w-3xl rounded-3xl border border-[#dedfd2] bg-[#fbfaf5] p-7 sm:p-12">
        <h1 className="break-words font-serif text-4xl tracking-tight">Welcome, {profile?.name ?? user.name}</h1>
        <p className="mt-4 leading-relaxed text-[#48584e]">Chat, mood tracking, and reports will be available in future milestones.</p>
        {notice && <p role="alert" className="registration-notice mt-5">{notice}</p>}
        <button type="button" className="registration-home" onClick={signOut} disabled={pending}>
          <LogOut size={17} aria-hidden="true" /> {pending ? 'Signing out…' : 'Sign out'}
        </button>
      </main>
    </div>
  )
}
