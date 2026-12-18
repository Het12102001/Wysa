import { createContext, useContext, useEffect, useState, useSyncExternalStore } from 'react'
import { createAuthSession } from './authSession.js'

const AuthContext = createContext(null)

export function AuthProvider({ children, session: suppliedSession }) {
  const [session] = useState(() => suppliedSession ?? createAuthSession())

  useEffect(() => {
    const disconnect = session.connectTabs()
    session.initialize()
    return disconnect
  }, [session])

  return <AuthContext.Provider value={session}>{children}</AuthContext.Provider>
}

export function useAuth() {
  const session = useContext(AuthContext)
  const state = useSyncExternalStore(session.subscribe, session.getSnapshot)
  return { ...state, login: session.login, logout: session.logout, deleteAccount: session.deleteAccount,
    refresh: session.refresh, client: session.client }
}
