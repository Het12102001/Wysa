import { ArrowRight, Sprout } from 'lucide-react'
import { Link } from 'react-router-dom'
import BackendStatus from '../components/BackendStatus.jsx'
import { useBackendHealth } from '../hooks/useBackendHealth.js'

export default function LandingPage() {
  const { status, retry } = useBackendHealth()

  return (
    <div className="mx-auto flex min-h-svh w-full max-w-[88rem] flex-col px-6 sm:px-12 lg:px-16">
      <header className="site-header">
        <span className="brand-mark"><Sprout size={22} strokeWidth={1.65} aria-hidden="true" /></span>
        <span className="brand-name">MindReflect <span>AI</span></span>
      </header>

      <main className="hero grid flex-1 items-center gap-10 lg:grid-cols-[1fr_0.95fr] lg:gap-14">
        <div className="hero-copy">
          <h1>Make room<br />to <em>reflect.</em></h1>
          <p className="intro">
            MindReflect AI is a quiet space for everyday reflection and emotional awareness.
            Take a moment to notice how you feel.
          </p>
          <Link
            to="/register"
            className="mt-7 inline-flex min-h-12 items-center gap-2 rounded-xl bg-[#30543f] px-4 font-semibold text-[#fffef6] hover:bg-[#244333] focus-visible:outline-2 focus-visible:outline-offset-4"
          >
            Create an account <ArrowRight size={18} aria-hidden="true" />
          </Link>
          <Link to="/login" className="ml-4 inline-flex min-h-12 items-center font-semibold underline underline-offset-4">
            Sign in
          </Link>
          <BackendStatus status={status} onRetry={retry} />
        </div>

        <div className="reflection-art" aria-hidden="true">
          <div className="reflection-ripple" />
        </div>
      </main>
    </div>
  )
}
