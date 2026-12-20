import { Activity, ArrowRight, CalendarRange, MessageCircle, Sprout } from 'lucide-react'
import { Link } from 'react-router-dom'
import BackendStatus from '../components/BackendStatus.jsx'
import { useBackendHealth } from '../hooks/useBackendHealth.js'

export default function LandingPage() {
  const { status, retry } = useBackendHealth()

  return (
    <div className="landing-shell">
      <header className="landing-top">
        <div className="landing-brand"><span className="brand-mark"><Sprout size={22} strokeWidth={1.7} aria-hidden="true" /></span>
          <span className="brand-name">MindReflect <span>AI</span></span></div>
        <Link to="/login" className="landing-sign-in">Sign in <ArrowRight size={16} aria-hidden="true" /></Link>
      </header>

      <main>
        <section className="landing-hero" aria-labelledby="landing-heading">
          <div>
            <h1 id="landing-heading">Make room<br />to <em>reflect.</em></h1>
            <p>Talk through your day, track how you feel, and revisit what matters with weekly and monthly reflections.</p>
            <Link to="/register" className="landing-primary">Create an account <ArrowRight size={18} aria-hidden="true" /></Link>
          </div>
          <div className="landing-photo" aria-hidden="true" />
        </section>
        <ul className="landing-features" aria-label="What you can do in MindReflect">
          <li><span><MessageCircle size={21} aria-hidden="true" /></span><div><h2>AI conversations</h2><p>Explore what’s on your mind.</p></div></li>
          <li><span><Activity size={21} aria-hidden="true" /></span><div><h2>Mood tracking</h2><p>Build a record of how you feel.</p></div></li>
          <li><span><CalendarRange size={21} aria-hidden="true" /></span><div><h2>Wellness reports</h2><p>Revisit your weeks and months.</p></div></li>
        </ul>
      </main>
      <footer className="landing-footer"><BackendStatus status={status} onRetry={retry} /></footer>
    </div>
  )
}
