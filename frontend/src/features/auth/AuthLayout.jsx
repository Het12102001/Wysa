import { Sprout } from 'lucide-react'
import { Link } from 'react-router-dom'
import './auth.css'

export function Brand() {
  return (
    <header className="site-header">
      <Link to="/" aria-label="MindReflect AI home" className="registration-brand">
        <span className="brand-mark"><Sprout size={22} strokeWidth={1.65} aria-hidden="true" /></span>
        <span className="brand-name">MindReflect <span>AI</span></span>
      </Link>
    </header>
  )
}

export default function AuthLayout({ children }) {
  return (
    <div className="registration-shell mx-auto w-full max-w-[88rem] px-6 sm:px-12 lg:px-16">
      <Brand />
      <main className="registration-layout">
        <div className="registration-photo" aria-hidden="true" />
        <div className="registration-panel">{children}</div>
      </main>
    </div>
  )
}
